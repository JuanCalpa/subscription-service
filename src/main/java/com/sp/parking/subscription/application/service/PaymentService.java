package com.sp.parking.subscription.application.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sp.parking.subscription.domain.model.MovementStatus;
import com.sp.parking.subscription.domain.model.MovementType;
import com.sp.parking.subscription.domain.model.SubscriptionAccount;
import com.sp.parking.subscription.domain.model.SubscriptionMovement;
import com.sp.parking.subscription.domain.repository.SubscriptionAccountRepository;
import com.sp.parking.subscription.domain.repository.SubscriptionMovementRepository;
import com.sp.parking.subscription.infraestructure.payment.SpPagosClient;
import com.sp.parking.subscription.infraestructure.payment.SpPagosClient.Checkout;
import com.sp.parking.subscription.infraestructure.payment.SpPagosClient.CheckoutState;
import com.sp.parking.subscription.infraestructure.payment.SpPagosClient.Customer;
import com.sp.parking.subscription.infraestructure.payment.SpPagosSignature;
import com.sp.parking.subscription.web.dto.SubscriptionDtos.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Locale;
import java.util.UUID;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.HttpStatus.UNAUTHORIZED;

/**
 * Recargas pagadas en linea con SP-Pagos (checkout externo).
 * Solo el estado APPROVED (confirmado por el webhook firmado o por la consulta oficial) suma las entradas,
 * y lo hace una sola vez aunque lleguen los dos avisos.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentService {
  public static final String STATUS_CHANGED_EVENT = "checkout.status_changed";
  public static final String REFERENCE_PREFIX = "SPP-";
  private static final ZoneId BOGOTA = ZoneId.of("America/Bogota");

  private final AccountService accountService;
  private final SubscriptionMovementRepository movementRepository;
  private final SubscriptionAccountRepository accountRepository;
  private final SpPagosClient client;
  private final ObjectMapper objectMapper;

  public enum WebhookResult { PROCESSED, IGNORED_EVENT, UNKNOWN_REFERENCE }

  /** Crea la recarga pendiente y su cobro en SP-Pagos. Si SP-Pagos falla no queda nada guardado. */
  @Transactional
  public CheckoutStartResponse start(UUID tenantId, CheckoutRequest request, AccountService.Actor actor) {
    // La cuenta bloqueada hace que dos clics (o dos pestañas) al mismo tiempo no creen dos cobros.
    accountRepository.lockByTenantId(tenantId);
    boolean inProgress = movementRepository.findByTenantIdAndStatus(tenantId, MovementStatus.PENDING).stream()
      .anyMatch(m -> m.getType() == MovementType.RECHARGE && m.getCheckoutReference() != null);
    if (inProgress) throw new ResponseStatusException(CONFLICT, "Ya tienes un pago en proceso. Continúalo o elimínalo antes de iniciar otro.");
    MovementResponse created = accountService.requestPurchase(tenantId, new PurchaseRequest(request.rechargeUuid(), request.discountCode()), actor);
    BillingData customer = request.customer();
    saveBilling(tenantId, customer);
    // Descuento del 100%: la recarga ya se aplico y no hay nada que cobrar.
    if (created.status() == MovementStatus.COMPLETED) return new CheckoutStartResponse(created, null, null, true);

    SubscriptionMovement movement = movementRepository.findByUuid(created.uuid()).orElseThrow();
    String reference = REFERENCE_PREFIX + movement.getUuid();
    long amount = movement.getAmount().setScale(0, RoundingMode.HALF_UP).longValueExact();
    String description = trim("SP Parqueaderos - " + movement.getItemName() + " (" + movement.getEntriesDelta() + " entradas)", 200);
    Checkout checkout = client.create(reference, amount, description, new Customer(
      customer.document().trim().toUpperCase(Locale.ROOT), customer.documentType(), customer.name().trim(),
      customer.email().trim(), customer.phone().trim(), customer.address().trim(), customer.city().trim()));

    movement.setCheckoutReference(reference);
    movement.setCheckoutUrl(trim(checkout.checkoutUrl(), 500));
    movement.setCheckoutStatus(normalizeStatus(checkout.status(), "PENDING"));
    movement.setCheckoutExpiresAt(parseInstant(checkout.expiresAt()));
    accountService.auditRequested(movement, actor, "pago en línea con SP-Pagos (pendiente de pago)");
    return new CheckoutStartResponse(AccountService.toResponse(movement), checkout.checkoutUrl(), reference, false);
  }

  /**
   * Solo un pago en proceso por parqueadero. Antes de rechazar se actualiza cada cobro pendiente con el estado
   * oficial de SP-Pagos (pudo aprobarse, rechazarse o vencer sin que llegara el aviso). Si SP-Pagos no responde,
   * un cobro cuyo plazo ya paso se da por vencido. Transaccion propia: los estados actualizados se guardan
   * aunque despues se rechace el nuevo pago. Devuelve el motivo para no iniciar otro, o null.
   */
  @Transactional
  public String paymentInProgress(UUID tenantId) {
    for (SubscriptionMovement pending : movementRepository.findByTenantIdAndStatus(tenantId, MovementStatus.PENDING)) {
      if (pending.getType() != MovementType.RECHARGE || pending.getCheckoutReference() == null) continue;
      SubscriptionMovement current;
      try {
        CheckoutState state = client.status(pending.getCheckoutReference());
        current = applyState(pending.getCheckoutReference(), state.status(), state.amount(), state.transactionId(), state.paymentMethod());
      } catch (ResponseStatusException ex) {
        boolean expired = pending.getCheckoutExpiresAt() != null && pending.getCheckoutExpiresAt().isBefore(Instant.now());
        current = expired ? applyState(pending.getCheckoutReference(), "EXPIRED", null, null, null) : pending;
      }
      if (current != null && current.getStatus() == MovementStatus.PENDING) {
        return "PROCESSING".equals(current.getCheckoutStatus())
          ? "SP-Pagos está procesando tu pago de " + current.getItemName() + ". Espera la confirmación antes de iniciar otro."
          : "Ya tienes un pago en proceso (" + current.getItemName() + " por $" + String.format(Locale.ROOT, "%,d", current.getAmount().longValue()).replace(',', '.')
            + "). Continúalo o elimínalo antes de iniciar otro.";
      }
    }
    return null;
  }

  /** Datos de facturacion del ultimo pago, para proponerlos en el formulario. */
  @Transactional(readOnly = true)
  public BillingData billing(UUID tenantId) {
    return accountRepository.findByTenantId(tenantId)
      .map(a -> new BillingData(a.getBillingDocumentType(), a.getBillingDocument(), a.getBillingName(), a.getBillingEmail(),
        a.getBillingPhone(), a.getBillingAddress(), a.getBillingCity()))
      .orElse(new BillingData(null, null, null, null, null, null, null));
  }

  /** Consulta el estado oficial en SP-Pagos (vista de retorno) y lo aplica. */
  @Transactional
  public PaymentStatusResponse refresh(UUID tenantId, String reference) {
    SubscriptionMovement found = movementRepository.findByCheckoutReference(reference)
      .filter(m -> m.getTenantId().equals(tenantId))
      .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "No encontramos ese pago en este parqueadero"));
    CheckoutState state = client.status(found.getCheckoutReference());
    SubscriptionMovement movement = applyState(found.getCheckoutReference(), state.status(), state.amount(), state.transactionId(), state.paymentMethod());
    return new PaymentStatusResponse(reference, normalizeStatus(state.status(), movement.getCheckoutStatus()), state.message(),
      state.paymentMethod(), AccountService.toResponse(movement));
  }

  /**
   * Elimina una solicitud de pago pendiente (el usuario salio del checkout y quiere volver a empezar).
   * Antes se consulta el estado oficial: si ya se aprobo se aplica en lugar de eliminarla, y si SP-Pagos lo
   * esta procesando se deja pendiente. Si despues llega un APPROVED del enlace anterior, applyState igual
   * suma las entradas: el dinero se recibio.
   */
  @Transactional
  public MovementResponse cancel(UUID tenantId, String reference, AccountService.Actor actor) {
    SubscriptionMovement found = movementRepository.findByCheckoutReference(reference)
      .filter(m -> m.getTenantId().equals(tenantId))
      .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "No encontramos ese pago en este parqueadero"));
    if (found.getStatus() != MovementStatus.PENDING) return AccountService.toResponse(found);
    CheckoutState state = null;
    try {
      state = client.status(found.getCheckoutReference());
    } catch (ResponseStatusException ex) {
      // SP-Pagos no responde o no conoce el cobro: se elimina igual (un pago posterior se aplica de todas formas).
      log.warn("No se pudo consultar {} antes de eliminarlo: {}", reference, ex.getReason());
    }
    SubscriptionMovement movement = state == null ? movementRepository.lockByCheckoutReference(reference).orElseThrow()
      : applyState(found.getCheckoutReference(), state.status(), state.amount(), state.transactionId(), state.paymentMethod());
    if (movement.getStatus() != MovementStatus.PENDING || "PROCESSING".equals(movement.getCheckoutStatus())) {
      return AccountService.toResponse(movement);
    }
    movement.setStatus(MovementStatus.REJECTED);
    movement.setCheckoutStatus("CANCELLED");
    movement.setResolvedByName(actor.name());
    movement.setResolvedAt(Instant.now());
    appendNote(movement, "Solicitud de pago eliminada por el usuario");
    accountService.auditRejected(movement, actor.name(), "El usuario eliminó la solicitud de pago");
    return AccountService.toResponse(movement);
  }

  /**
   * Webhook de SP-Pagos. Verifica la firma sobre el cuerpo crudo antes de leerlo;
   * con firma invalida responde 401 y no toca nada.
   */
  @Transactional
  public WebhookResult webhook(byte[] rawBody, String signature, String event) {
    if (!SpPagosSignature.isValid(rawBody, signature, client.apiKey())) {
      log.warn("Webhook de SP-Pagos con firma invalida (evento {})", event);
      throw new ResponseStatusException(UNAUTHORIZED, "Firma inválida");
    }
    if (!STATUS_CHANGED_EVENT.equals(event == null ? null : event.trim())) return WebhookResult.IGNORED_EVENT;
    JsonNode data;
    try {
      data = objectMapper.readTree(rawBody).path("data");
    } catch (Exception ex) {
      throw new ResponseStatusException(BAD_REQUEST, "Cuerpo inválido");
    }
    String reference = text(data, "reference");
    if (reference == null) throw new ResponseStatusException(BAD_REQUEST, "Falta data.reference");
    BigDecimal amount = data.path("amount").isNumber() || data.path("amount").isTextual() ? decimal(data.path("amount").asText()) : null;
    SubscriptionMovement movement = applyState(reference, text(data, "status"), amount, text(data, "transactionId"), text(data, "paymentMethod"));
    if (movement == null) {
      log.warn("Webhook de SP-Pagos para una referencia desconocida: {}", reference);
      return WebhookResult.UNKNOWN_REFERENCE;
    }
    return WebhookResult.PROCESSED;
  }

  /**
   * Aplica un estado de SP-Pagos al movimiento (bloqueado para que dos avisos simultaneos no sumen dos veces).
   * - APPROVED: suma las entradas una sola vez. Si el monto pagado no coincide, queda pendiente para revisar a mano.
   * - REJECTED / EXPIRED: la recarga pendiente pasa a rechazada (un APPROVED posterior igual la aplica: el dinero se recibio).
   * - PENDING / PROCESSING: solo se guarda el estado.
   */
  @Transactional
  public SubscriptionMovement applyState(String reference, String rawStatus, BigDecimal paidAmount, String transactionId, String paymentMethod) {
    SubscriptionMovement movement = movementRepository.lockByCheckoutReference(reference).orElse(null);
    if (movement == null) return null;
    String status = normalizeStatus(rawStatus, null);
    if (status == null) return movement;
    if (paymentMethod != null && !paymentMethod.isBlank()) movement.setPaymentMethod(trim(paymentMethod, 40));
    if (movement.getStatus() == MovementStatus.COMPLETED) return movement;
    movement.setCheckoutStatus(status);

    switch (status) {
      case "APPROVED" -> {
        if (paidAmount != null && movement.getAmount() != null && paidAmount.compareTo(movement.getAmount()) != 0) {
          log.error("SP-Pagos aprobo {} por {} pero la recarga vale {}: queda pendiente para revision", reference, paidAmount, movement.getAmount());
          appendNote(movement, "Monto pagado (" + paidAmount.toPlainString() + ") distinto al de la recarga: revisar");
          return movement;
        }
        accountService.applyPaid(movement, transactionId == null || transactionId.isBlank() ? reference : transactionId);
      }
      case "REJECTED", "EXPIRED" -> {
        if (movement.getStatus() == MovementStatus.PENDING) {
          movement.setStatus(MovementStatus.REJECTED);
          movement.setResolvedByName("SP-Pagos");
          movement.setResolvedAt(Instant.now());
          appendNote(movement, "REJECTED".equals(status) ? "Pago rechazado en SP-Pagos" : "Pago vencido en SP-Pagos");
          accountService.auditRejected(movement, "SP-Pagos",
            "REJECTED".equals(status) ? "SP-Pagos rechazó el pago" : "El pago venció sin completarse en SP-Pagos");
        }
      }
      default -> { /* PENDING o PROCESSING: sigue esperando */ }
    }
    return movement;
  }

  private void saveBilling(UUID tenantId, BillingData customer) {
    accountRepository.findByTenantId(tenantId).ifPresent((SubscriptionAccount account) -> {
      account.setBillingDocumentType(customer.documentType());
      account.setBillingDocument(customer.document().trim().toUpperCase(Locale.ROOT));
      account.setBillingName(customer.name().trim());
      account.setBillingEmail(customer.email().trim());
      account.setBillingPhone(customer.phone().trim());
      account.setBillingAddress(customer.address().trim());
      account.setBillingCity(customer.city().trim());
    });
  }

  private static void appendNote(SubscriptionMovement movement, String note) {
    String current = movement.getDescription() == null ? "" : movement.getDescription();
    if (!current.contains(note)) movement.setDescription(trim(current.isEmpty() ? note : current + " · " + note, 200));
  }

  static String normalizeStatus(String status, String fallback) {
    return status == null || status.isBlank() ? fallback : status.trim().toUpperCase(Locale.ROOT);
  }

  /** Acepta fechas con zona (2026-01-01T10:00:00Z / -05:00) o sin ella (se asume hora de Colombia). */
  static Instant parseInstant(String value) {
    if (value == null || value.isBlank()) return null;
    try { return OffsetDateTime.parse(value).toInstant(); } catch (Exception ignored) { /* siguiente formato */ }
    try { return LocalDateTime.parse(value).atZone(BOGOTA).toInstant(); } catch (Exception ignored) { /* formato desconocido */ }
    return null;
  }

  private static BigDecimal decimal(String value) {
    try { return value == null ? null : new BigDecimal(value.trim()); } catch (NumberFormatException ex) { return null; }
  }

  private static String text(JsonNode node, String field) {
    JsonNode value = node.path(field);
    return value.isMissingNode() || value.isNull() || value.asText().isBlank() ? null : value.asText();
  }

  private static String trim(String value, int max) {
    if (value == null) return null;
    String text = value.trim();
    return text.length() > max ? text.substring(0, max) : text;
  }
}
