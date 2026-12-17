package com.sp.parking.subscription.web.controller;

import com.sp.parking.subscription.application.service.PaymentService;
import com.sp.parking.subscription.infraestructure.security.AccessFilter;
import com.sp.parking.subscription.web.dto.SubscriptionDtos.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.FORBIDDEN;

/** Recargas pagadas en linea con SP-Pagos. */
@RestController
@RequiredArgsConstructor
public class PaymentController {
  /** Ruta publica (sin sesion): la protege la firma HMAC. Expuesta como /api/subscription/api/payments/sp-pagos/webhook. */
  public static final String WEBHOOK_PATH = "/api/payments/sp-pagos/webhook";
  private static final Set<String> MANAGERS = Set.of("OWNER", "ADMIN");

  private final PaymentService paymentService;

  /** Inicia el pago de una recarga y devuelve el checkoutUrl de SP-Pagos. Propietario o administrador. */
  @PostMapping("/api/subscription/checkout")
  public CheckoutStartResponse checkout(@RequestHeader("X-Tenant-Id") UUID tenantId, @Valid @RequestBody CheckoutRequest request, HttpServletRequest http) {
    requireManager(http);
    // Un solo pago en proceso por parqueadero (se verifica con el estado actual de SP-Pagos).
    String inProgress = paymentService.paymentInProgress(tenantId);
    if (inProgress != null) throw new ResponseStatusException(CONFLICT, inProgress);
    return paymentService.start(tenantId, request, SubscriptionController.actor(http));
  }

  /** Estado oficial del cobro (consulta SP-Pagos). Lo usa la vista /pagos/resultado. */
  @GetMapping("/api/subscription/checkout/{reference}")
  public PaymentStatusResponse status(@RequestHeader("X-Tenant-Id") UUID tenantId, @PathVariable String reference) {
    return paymentService.refresh(tenantId, reference);
  }

  /**
   * Elimina una solicitud de pago pendiente para poder empezar otra. Devuelve el movimiento: REJECTED si se
   * elimino, COMPLETED si SP-Pagos ya lo habia aprobado, o PENDING si lo esta procesando.
   */
  @PostMapping("/api/subscription/checkout/{reference}/cancel")
  public MovementResponse cancel(@RequestHeader("X-Tenant-Id") UUID tenantId, @PathVariable String reference, HttpServletRequest http) {
    requireManager(http);
    return paymentService.cancel(tenantId, reference, SubscriptionController.actor(http));
  }

  /** Datos de facturacion del ultimo pago para prellenar el formulario. */
  @GetMapping("/api/subscription/billing")
  public BillingData billing(@RequestHeader("X-Tenant-Id") UUID tenantId, HttpServletRequest http) {
    requireManager(http);
    return paymentService.billing(tenantId);
  }

  /** Aviso de SP-Pagos (checkout.status_changed). Se lee el cuerpo crudo para verificar la firma byte a byte. */
  @PostMapping(WEBHOOK_PATH)
  public Map<String, Object> webhook(
    @RequestBody(required = false) byte[] rawBody,
    @RequestHeader(value = "X-SP-Pagos-Signature", required = false) String signature,
    @RequestHeader(value = "X-SP-Pagos-Event", required = false) String event
  ) {
    PaymentService.WebhookResult result = paymentService.webhook(rawBody == null ? new byte[0] : rawBody, signature, event);
    return Map.of("received", true, "result", result.name());
  }

  private static void requireManager(HttpServletRequest http) {
    if (!MANAGERS.contains(String.valueOf(http.getAttribute(AccessFilter.ROLE_ATTRIBUTE)))) {
      throw new ResponseStatusException(FORBIDDEN, "Solo el propietario o un administrador pueden pagar recargas");
    }
  }
}
