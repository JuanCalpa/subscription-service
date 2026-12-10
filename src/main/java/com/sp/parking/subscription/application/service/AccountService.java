package com.sp.parking.subscription.application.service;

import com.sp.parking.subscription.domain.model.*;
import com.sp.parking.subscription.domain.repository.AccessCodeRepository;
import com.sp.parking.subscription.domain.repository.SubscriptionAccountRepository;
import com.sp.parking.subscription.domain.repository.SubscriptionMovementRepository;
import com.sp.parking.subscription.infraestructure.client.AuditClient;
import com.sp.parking.subscription.web.dto.SubscriptionDtos.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import static org.springframework.http.HttpStatus.*;

/**
 * Saldo de entradas de cada parqueadero (modelo de recargas).
 * Reglas:
 * - El parqueadero compra recargas (dinero -> entradas); quedan pendientes hasta que el super administrador confirma el pago.
 * - Cada vehiculo que entra descuenta 1 entrada sin importar cuanto tiempo se quede (la salida va incluida). Los vehiculos con mensualidad no descuentan.
 * - Cada mes de mensualidad vendido o renovado descuenta las entradas que fije el super administrador.
 * - Sin saldo suficiente (o con la cuenta suspendida) la operacion se rechaza: nunca se descuenta parcial ni se deja en negativo.
 * - Los descuentos usan la referencia del ticket o de la mensualidad: un reintento no cobra dos veces.
 */
@Service
public class AccountService {
  private static final ZoneId BOGOTA = ZoneId.of("America/Bogota");

  private final SubscriptionAccountRepository accountRepository;
  private final SubscriptionMovementRepository movementRepository;
  private final AccessCodeRepository codeRepository;
  private final CatalogService catalogService;
  private final AuditClient auditClient;

  public AccountService(
    SubscriptionAccountRepository accountRepository,
    SubscriptionMovementRepository movementRepository,
    AccessCodeRepository codeRepository,
    CatalogService catalogService,
    AuditClient auditClient
  ) {
    this.accountRepository = accountRepository;
    this.movementRepository = movementRepository;
    this.codeRepository = codeRepository;
    this.catalogService = catalogService;
    this.auditClient = auditClient;
  }

  /** Quien hace la accion (para el historial). */
  public record Actor(UUID uuid, String name) {}

  // ---------- Parqueadero ----------

  @Transactional
  public StatusResponse status(UUID tenantId) {
    return toStatus(account(tenantId));
  }

  @Transactional(readOnly = true)
  public List<MovementResponse> movements(UUID tenantId) {
    return movementRepository.findTop100ByTenantIdAndTypeNotOrderByCreatedAtDesc(tenantId, MovementType.ENTRY_CONSUMED)
      .stream().map(AccountService::toResponse).toList();
  }

  /** Entrada de un vehiculo sin mensualidad: descuenta 1 entrada del saldo (sin importar el tiempo que se quede). */
  @Transactional
  public ConsumeResponse consume(UUID tenantId, String reference, String plate) {
    SubscriptionAccount account = locked(tenantId);
    String ref = trim(reference, 80);
    if (ref != null && movementRepository.findFirstByTenantIdAndTypeAndReference(tenantId, MovementType.ENTRY_CONSUMED, ref).isPresent()) {
      return new ConsumeResponse(true, mode(account), account.getEntryCredits(), 0, null);
    }
    if (account.isSuspended()) {
      return new ConsumeResponse(false, "SUSPENDED", account.getEntryCredits(), 0, "La cuenta de este parqueadero está suspendida. Comunícate con SP Parqueaderos");
    }
    if (account.getEntryCredits() < 1) {
      return new ConsumeResponse(false, "EMPTY", 0, 0, "El parqueadero no tiene saldo de entradas. El propietario debe hacer una recarga para seguir registrando vehículos");
    }
    int charged = 1;
    account.setEntryCredits(account.getEntryCredits() - charged);
    account.setEntriesUsed(account.getEntriesUsed() + 1);
    account.setUpdatedAt(Instant.now());
    movementRepository.save(SubscriptionMovement.builder()
      .tenantId(tenantId).type(MovementType.ENTRY_CONSUMED).status(MovementStatus.COMPLETED)
      .description("Entrada de vehículo" + (plate == null || plate.isBlank() ? "" : " " + plate.trim().toUpperCase()))
      .entriesDelta(-charged).balanceAfter(account.getEntryCredits()).reference(ref).resolvedAt(Instant.now())
      .build());
    return new ConsumeResponse(true, mode(account), account.getEntryCredits(), charged, lowBalanceWarning(account));
  }

  /** Venta o renovacion de una mensualidad: descuenta (entradas por mes x meses) del saldo. */
  @Transactional
  public ConsumeResponse chargeMonthly(UUID tenantId, MonthlyChargeRequest request) {
    SubscriptionAccount account = locked(tenantId);
    String ref = trim(request.reference(), 80);
    if (ref != null && movementRepository.findFirstByTenantIdAndTypeAndReference(tenantId, MovementType.MONTHLY_CHARGE, ref).isPresent()) {
      return new ConsumeResponse(true, mode(account), account.getEntryCredits(), 0, null);
    }
    int months = request.months();
    int cost = catalogService.settings().getMonthlyCostEntries() * months;
    if (account.isSuspended()) {
      return new ConsumeResponse(false, "SUSPENDED", account.getEntryCredits(), 0, "La cuenta de este parqueadero está suspendida. Comunícate con SP Parqueaderos");
    }
    if (account.getEntryCredits() < cost) {
      return new ConsumeResponse(false, mode(account), account.getEntryCredits(), 0,
        "Saldo insuficiente: " + (months == 1 ? "esta mensualidad" : "esta mensualidad de " + months + " meses") + " necesita " + cost + " entradas y el saldo es de " + account.getEntryCredits() + ". El propietario debe hacer una recarga");
    }
    int charged = cost;
    account.setEntryCredits(account.getEntryCredits() - charged);
    account.setMonthlyMonthsCharged(account.getMonthlyMonthsCharged() + months);
    account.setUpdatedAt(Instant.now());
    String plate = request.plate() == null || request.plate().isBlank() ? "" : " " + request.plate().trim().toUpperCase();
    movementRepository.save(SubscriptionMovement.builder()
      .tenantId(tenantId).type(MovementType.MONTHLY_CHARGE).status(MovementStatus.COMPLETED)
      .description(trim("Mensualidad" + plate + " (" + months + (months == 1 ? " mes)" : " meses)"), 200))
      .entriesDelta(-charged).monthlyMonths(months).balanceAfter(account.getEntryCredits()).reference(ref).resolvedAt(Instant.now())
      .build());
    return new ConsumeResponse(true, mode(account), account.getEntryCredits(), charged, lowBalanceWarning(account));
  }

  /** Canjea un codigo de entradas. Los de descuento se usan al comprar una recarga. */
  @Transactional
  public StatusResponse redeem(UUID tenantId, String rawCode, Actor actor) {
    AccessCode code = usableCode(rawCode);
    if (code.getKind() == CodeKind.DISCOUNT_PERCENT) {
      throw new ResponseStatusException(BAD_REQUEST, "Este es un código de descuento: úsalo al comprar una recarga");
    }
    if (movementRepository.existsByTenantIdAndTypeAndItemUuidAndStatusNot(tenantId, MovementType.CODE_REDEMPTION, code.getUuid(), MovementStatus.REJECTED)) {
      throw new ResponseStatusException(CONFLICT, "Este parqueadero ya usó el código " + code.getCode());
    }
    SubscriptionAccount account = locked(tenantId);
    account.setEntryCredits(account.getEntryCredits() + code.getValue());
    account.setUpdatedAt(Instant.now());
    code.setRedemptions(code.getRedemptions() + 1);
    movementRepository.save(SubscriptionMovement.builder()
      .tenantId(tenantId).type(MovementType.CODE_REDEMPTION).status(MovementStatus.COMPLETED)
      .itemUuid(code.getUuid()).itemName(code.getCode()).listPrice(BigDecimal.ZERO).amount(BigDecimal.ZERO)
      .description("Código " + code.getCode() + ": " + code.getValue() + " entradas")
      .entriesDelta(code.getValue()).balanceAfter(account.getEntryCredits())
      .requestedByUuid(actor.uuid()).requestedByName(actor.name()).resolvedByName(actor.name()).resolvedAt(Instant.now())
      .build());
    auditClient.record(tenantId, actor.uuid(), actor.name(), AuditClient.CODE_REDEEM, code.getCode(),
      "Código " + code.getCode() + ": +" + code.getValue() + " entradas · saldo " + account.getEntryCredits() + " entradas");
    return toStatus(account);
  }

  /** El dueño pide una recarga. Queda pendiente de pago, salvo que un descuento del 100% la deje en $0. */
  @Transactional
  public MovementResponse requestPurchase(UUID tenantId, PurchaseRequest request, Actor actor) {
    account(tenantId);
    RechargePackage recharge = catalogService.recharge(request.rechargeUuid());
    if (!recharge.isActive()) throw new ResponseStatusException(CONFLICT, "Esta recarga ya no está disponible");
    SubscriptionMovement movement = SubscriptionMovement.builder()
      .tenantId(tenantId).type(MovementType.RECHARGE).status(MovementStatus.PENDING)
      .itemUuid(recharge.getUuid()).itemName(recharge.getName())
      .description(recharge.getName())
      .entriesDelta(recharge.getEntries()).listPrice(recharge.getPrice()).amount(recharge.getPrice())
      .requestedByUuid(actor.uuid()).requestedByName(actor.name())
      .build();
    if (request.discountCode() != null && !request.discountCode().isBlank()) {
      AccessCode code = usableCode(request.discountCode());
      if (code.getKind() != CodeKind.DISCOUNT_PERCENT) {
        throw new ResponseStatusException(BAD_REQUEST, "Este código no es de descuento: canjéalo en la opción \"Tengo un código\"");
      }
      if (movementRepository.existsByTenantIdAndDiscountCodeIgnoreCaseAndStatusNot(tenantId, code.getCode(), MovementStatus.REJECTED)) {
        throw new ResponseStatusException(CONFLICT, "Este parqueadero ya usó el código " + code.getCode());
      }
      movement.setDiscountCode(code.getCode());
      movement.setDiscountPercent(code.getValue());
      movement.setAmount(recharge.getPrice().multiply(BigDecimal.valueOf(100 - code.getValue())).divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP));
    }
    movementRepository.save(movement);
    // Sin nada que pagar (recarga gratis o descuento total) se aplica de una vez.
    if (movement.getAmount().signum() == 0) apply(movement, actor.name(), null);
    return toResponse(movement);
  }

  // ---------- Super administrador ----------

  @Transactional(readOnly = true)
  public List<AccountResponse> accounts() {
    int threshold = catalogService.settings().getLowBalanceThreshold();
    return accountRepository.findAllByOrderByCreatedAtDesc().stream().map(account -> toAccount(account, threshold)).toList();
  }

  /** Ultimas recargas de todos los parqueaderos, o el historial de uno (sin el detalle de cada entrada de vehiculo). */
  @Transactional(readOnly = true)
  public List<MovementResponse> adminMovements(boolean onlyRecharges, UUID tenantId) {
    List<SubscriptionMovement> items = tenantId != null
      ? movementRepository.findTop100ByTenantIdAndTypeNotOrderByCreatedAtDesc(tenantId, MovementType.ENTRY_CONSUMED)
      : onlyRecharges ? movementRepository.findTop50ByTypeOrderByCreatedAtDesc(MovementType.RECHARGE)
      : movementRepository.findTop200ByTypeNotOrderByCreatedAtDesc(MovementType.ENTRY_CONSUMED);
    return items.stream().map(AccountService::toResponse).toList();
  }

  /** Asigna una recarga sin pago (cortesia, convenio, pago por fuera...). */
  @Transactional
  public MovementResponse grant(UUID tenantId, GrantRequest request, Actor actor) {
    MovementResponse created = requestPurchase(tenantId, new PurchaseRequest(request.rechargeUuid(), null), actor);
    SubscriptionMovement movement = movementRepository.findByUuid(created.uuid()).orElseThrow();
    movement.setAmount(BigDecimal.ZERO);
    movement.setDescription(trim(movement.getDescription() + " · Asignada sin costo" + (request.note() == null || request.note().isBlank() ? "" : ": " + request.note().trim()), 200));
    // Si la recarga ya costaba $0, requestPurchase la aplico: no se aplica dos veces.
    if (movement.getStatus() == MovementStatus.PENDING) apply(movement, actor.name(), null);
    return toResponse(movement);
  }

  /** Ajuste manual: saldo, suspension y notas. Queda en el historial. */
  @Transactional
  public AccountResponse update(UUID tenantId, AccountUpdateRequest request, Actor actor) {
    SubscriptionAccount account = locked(tenantId);
    List<String> changes = new ArrayList<>();
    Integer entriesDelta = null;
    if (request.entryCredits() != null && request.entryCredits() != account.getEntryCredits()) {
      entriesDelta = request.entryCredits() - account.getEntryCredits();
      changes.add("saldo " + account.getEntryCredits() + " → " + request.entryCredits() + " entradas");
      account.setEntryCredits(request.entryCredits());
    }
    if (request.suspended() != null && request.suspended() != account.isSuspended()) {
      changes.add(request.suspended() ? "cuenta suspendida" : "cuenta reactivada");
      account.setSuspended(request.suspended());
    }
    if (request.adminNotes() != null) account.setAdminNotes(request.adminNotes().isBlank() ? null : request.adminNotes().trim());
    account.setUpdatedAt(Instant.now());
    if (!changes.isEmpty()) {
      movementRepository.save(SubscriptionMovement.builder()
        .tenantId(tenantId).type(MovementType.ADMIN_ADJUSTMENT).status(MovementStatus.COMPLETED)
        .description(trim("Ajuste del administrador: " + String.join(", ", changes), 200))
        .entriesDelta(entriesDelta).balanceAfter(account.getEntryCredits())
        .requestedByUuid(actor.uuid()).requestedByName(actor.name()).resolvedByName(actor.name()).resolvedAt(Instant.now())
        .build());
      auditClient.record(tenantId, null, actor.name(), AuditClient.BALANCE_ADJUST, "Saldo",
        "Ajuste del super administrador: " + String.join(", ", changes));
    }
    return toAccount(account, catalogService.settings().getLowBalanceThreshold());
  }

  // ---------- Reglas internas ----------

  /** La cuenta del parqueadero; la primera vez se crea con las entradas de bienvenida. */
  private SubscriptionAccount account(UUID tenantId) {
    return accountRepository.findByTenantId(tenantId).orElseGet(() -> createWithWelcome(tenantId));
  }

  /** La cuenta bloqueada para cambiar el saldo sin carreras entre dos cajeros al mismo tiempo. */
  private SubscriptionAccount locked(UUID tenantId) {
    account(tenantId);
    return accountRepository.lockByTenantId(tenantId).orElseThrow();
  }

  private SubscriptionAccount createWithWelcome(UUID tenantId) {
    int welcome = Math.max(0, catalogService.settings().getWelcomeEntries());
    SubscriptionAccount account = SubscriptionAccount.builder().tenantId(tenantId).entryCredits(welcome).build();
    try {
      accountRepository.saveAndFlush(account);
    } catch (DataIntegrityViolationException ex) {
      // Dos peticiones a la vez crearon la cuenta: se usa la que quedo.
      return accountRepository.findByTenantId(tenantId).orElseThrow(() -> ex);
    }
    if (welcome > 0) {
      movementRepository.save(SubscriptionMovement.builder()
        .tenantId(tenantId).type(MovementType.WELCOME).status(MovementStatus.COMPLETED)
        .description(welcome + " entradas de bienvenida").entriesDelta(welcome).balanceAfter(welcome)
        .listPrice(BigDecimal.ZERO).amount(BigDecimal.ZERO).resolvedAt(Instant.now())
        .build());
    }
    return account;
  }

  /**
   * Pago aprobado en SP-Pagos: suma las entradas de la recarga. Lo usa PaymentService con el movimiento ya bloqueado;
   * si ya estaba aplicada no hace nada (el webhook y la consulta de estado pueden llegar los dos).
   */
  @Transactional
  public boolean applyPaid(SubscriptionMovement movement, String paymentReference) {
    if (movement.getStatus() == MovementStatus.COMPLETED) return false;
    apply(movement, "SP-Pagos", paymentReference);
    return true;
  }

  /** Aplica una recarga: suma sus entradas al saldo. */
  private void apply(SubscriptionMovement movement, String resolvedBy, String paymentReference) {
    SubscriptionAccount account = locked(movement.getTenantId());
    account.setEntryCredits(account.getEntryCredits() + movement.getEntriesDelta());
    account.setUpdatedAt(Instant.now());
    if (movement.getDiscountCode() != null) {
      codeRepository.findByCodeIgnoreCase(movement.getDiscountCode()).ifPresent(code -> code.setRedemptions(code.getRedemptions() + 1));
    }
    movement.setStatus(MovementStatus.COMPLETED);
    movement.setBalanceAfter(account.getEntryCredits());
    movement.setPaymentReference(trim(paymentReference, 80));
    movement.setResolvedByName(resolvedBy);
    movement.setResolvedAt(Instant.now());
    auditClient.record(movement.getTenantId(), null, resolvedBy, AuditClient.RECHARGE_APPROVED, auditRef(movement), approvalDetails(movement));
  }

  /** Recarga rechazada (por el super administrador o porque SP-Pagos la rechazo o vencio). */
  public void auditRejected(SubscriptionMovement movement, String actorName, String reason) {
    auditClient.record(movement.getTenantId(), null, actorName, AuditClient.RECHARGE_REJECTED, auditRef(movement),
      movement.getItemName() + " (" + movement.getEntriesDelta() + " entradas) por " + AuditClient.money(movement.getAmount())
        + " · " + reason + ". No se sumaron entradas");
  }

  /** Recarga pedida por el usuario: queda pendiente hasta que se pague. */
  public void auditRequested(SubscriptionMovement movement, Actor actor, String channel) {
    StringBuilder details = new StringBuilder(movement.getItemName() + " (" + movement.getEntriesDelta() + " entradas) por "
      + AuditClient.money(movement.getAmount()));
    if (movement.getDiscountCode() != null) details.append(" · código ").append(movement.getDiscountCode()).append(" (-").append(movement.getDiscountPercent()).append("%)");
    details.append(" · ").append(channel);
    auditClient.record(movement.getTenantId(), actor.uuid(), actor.name(), AuditClient.RECHARGE_REQUEST, auditRef(movement), details.toString());
  }

  static String auditRef(SubscriptionMovement movement) {
    return movement.getCheckoutReference() != null ? movement.getCheckoutReference() : movement.getItemName();
  }

  /** "Recarga 500: +500 entradas · saldo 550 · pagada $40.000 con NEQUI en SP-Pagos (transacción TX-1)". */
  private static String approvalDetails(SubscriptionMovement m) {
    StringBuilder details = new StringBuilder(m.getItemName() + ": +" + m.getEntriesDelta() + " entradas · saldo " + m.getBalanceAfter() + " entradas · ");
    boolean free = m.getAmount() == null || m.getAmount().signum() == 0;
    if (free && m.getDescription() != null && m.getDescription().contains("sin costo")) {
      details.append("asignada sin costo por el super administrador");
    } else if (free) {
      details.append("sin costo").append(m.getDiscountCode() != null ? " (código " + m.getDiscountCode() + " -" + m.getDiscountPercent() + "%)" : "");
    } else if ("SP-Pagos".equals(m.getResolvedByName())) {
      details.append("pagada ").append(AuditClient.money(m.getAmount()));
      if (m.getPaymentMethod() != null) details.append(" con ").append(m.getPaymentMethod());
      details.append(" en SP-Pagos");
      if (m.getPaymentReference() != null && !m.getPaymentReference().equals(m.getCheckoutReference())) details.append(" (transacción ").append(m.getPaymentReference()).append(")");
    } else {
      details.append("pago de ").append(AuditClient.money(m.getAmount())).append(" confirmado por el super administrador");
      if (m.getPaymentReference() != null) details.append(" (ref. ").append(m.getPaymentReference()).append(")");
    }
    return details.toString();
  }

  /** Codigo existente, activo, sin vencer y con usos disponibles. */
  private AccessCode usableCode(String rawCode) {
    String normalized = CatalogService.normalizeCode(rawCode);
    AccessCode code = codeRepository.findByCodeIgnoreCase(normalized)
      .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "El código " + normalized + " no existe"));
    if (!code.isActive()) throw new ResponseStatusException(CONFLICT, "El código " + code.getCode() + " ya no está activo");
    if (code.getValidUntil() != null && code.getValidUntil().isBefore(LocalDate.now(BOGOTA))) throw new ResponseStatusException(CONFLICT, "El código " + code.getCode() + " venció");
    if (code.getMaxRedemptions() != null && code.getRedemptions() >= code.getMaxRedemptions()) {
      throw new ResponseStatusException(CONFLICT, "El código " + code.getCode() + " ya alcanzó su límite de usos");
    }
    return code;
  }

  private static String mode(SubscriptionAccount account) {
    if (account.isSuspended()) return "SUSPENDED";
    return account.getEntryCredits() > 0 ? "ACTIVE" : "EMPTY";
  }

  private String lowBalanceWarning(SubscriptionAccount account) {
    int threshold = catalogService.settings().getLowBalanceThreshold();
    if (account.getEntryCredits() == 0) return "El saldo de entradas se agotó. Haz una recarga";
    return account.getEntryCredits() <= threshold ? "Quedan " + account.getEntryCredits() + " entradas de saldo" : null;
  }

  private StatusResponse toStatus(SubscriptionAccount account) {
    PlatformSettings settings = catalogService.settings();
    boolean open = !account.isSuspended();
    return new StatusResponse(
      account.getTenantId(), mode(account), account.getEntryCredits(), account.getEntriesUsed(), account.getMonthlyMonthsCharged(),
      settings.getMonthlyCostEntries(), settings.getLowBalanceThreshold(), account.getEntryCredits() <= settings.getLowBalanceThreshold(),
      account.isSuspended(),
      open && account.getEntryCredits() > 0,
      open && account.getEntryCredits() >= settings.getMonthlyCostEntries(),
      movementRepository.countByTenantIdAndStatus(account.getTenantId(), MovementStatus.PENDING)
    );
  }

  private AccountResponse toAccount(SubscriptionAccount account, int threshold) {
    return new AccountResponse(account.getTenantId(), mode(account), account.getEntryCredits(), account.getEntriesUsed(),
      account.getMonthlyMonthsCharged(), account.getEntryCredits() <= threshold, account.isSuspended(), account.getAdminNotes(),
      movementRepository.countByTenantIdAndStatus(account.getTenantId(), MovementStatus.PENDING),
      account.getCreatedAt(), account.getUpdatedAt());
  }

  static MovementResponse toResponse(SubscriptionMovement m) {
    return new MovementResponse(m.getUuid(), m.getTenantId(), m.getType(), m.getStatus(), m.getDescription(), m.getItemName(),
      m.getDiscountCode(), m.getDiscountPercent(), m.getListPrice(), m.getAmount(), m.getEntriesDelta(), m.getMonthlyMonths(),
      m.getBalanceAfter(), m.getReference(), m.getPaymentReference(), m.getRequestedByName(), m.getResolvedByName(),
      m.getCreatedAt(), m.getResolvedAt(),
      m.getCheckoutReference(), m.getCheckoutStatus(), m.getCheckoutUrl(), m.getCheckoutExpiresAt(), m.getPaymentMethod());
  }

  private static String trim(String value, int max) {
    if (value == null || value.isBlank()) return null;
    String clean = value.trim();
    return clean.length() > max ? clean.substring(0, max) : clean;
  }
}
