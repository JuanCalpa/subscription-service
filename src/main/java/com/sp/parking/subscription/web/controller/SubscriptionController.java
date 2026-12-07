package com.sp.parking.subscription.web.controller;

import com.sp.parking.subscription.application.service.AccountService;
import com.sp.parking.subscription.application.service.CatalogService;
import com.sp.parking.subscription.infraestructure.security.AccessFilter;
import com.sp.parking.subscription.web.dto.SubscriptionDtos.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import static org.springframework.http.HttpStatus.FORBIDDEN;

/** Suscripcion del parqueadero del encabezado X-Tenant-Id. */
@RestController
@RequestMapping("/api/subscription")
@RequiredArgsConstructor
public class SubscriptionController {
  private static final Set<String> MANAGERS = Set.of("OWNER", "ADMIN");

  private final AccountService accountService;
  private final CatalogService catalogService;

  /** Saldo de entradas, cuanto descuenta una mensualidad y si puede registrar entradas o vender mensualidades. */
  @GetMapping("/status")
  public StatusResponse status(@RequestHeader("X-Tenant-Id") UUID tenantId) {
    return accountService.status(tenantId);
  }

  /** Recargas que se pueden comprar hoy y el valor de la mensualidad en entradas. */
  @GetMapping("/catalog")
  public CatalogResponse catalog() {
    return catalogService.activeCatalog();
  }

  @GetMapping("/movements")
  public List<MovementResponse> movements(@RequestHeader("X-Tenant-Id") UUID tenantId) {
    return accountService.movements(tenantId);
  }

  /** Comprar una recarga: queda pendiente hasta que se confirme el pago. Propietario o administrador. */
  @PostMapping("/purchases")
  public MovementResponse purchase(@RequestHeader("X-Tenant-Id") UUID tenantId, @Valid @RequestBody PurchaseRequest request, HttpServletRequest http) {
    requireManager(http, "comprar recargas");
    return accountService.requestPurchase(tenantId, request, actor(http));
  }

  /** Canjear un codigo de entradas. Propietario o administrador. */
  @PostMapping("/redeem")
  public StatusResponse redeem(@RequestHeader("X-Tenant-Id") UUID tenantId, @Valid @RequestBody RedeemRequest request, HttpServletRequest http) {
    requireManager(http, "canjear códigos");
    return accountService.redeem(tenantId, request.code(), actor(http));
  }

  /** Lo llama parking-operation-service al registrar la entrada de un vehiculo sin mensualidad (con la sesion del cajero). */
  @PostMapping("/consume")
  public ConsumeResponse consume(@RequestHeader("X-Tenant-Id") UUID tenantId, @Valid @RequestBody(required = false) ConsumeRequest request) {
    return accountService.consume(tenantId, request == null ? null : request.reference(), request == null ? null : request.plate());
  }

  /** Lo llama parking-operation-service al vender o renovar una mensualidad. */
  @PostMapping("/monthly-charge")
  public ConsumeResponse monthlyCharge(@RequestHeader("X-Tenant-Id") UUID tenantId, @Valid @RequestBody MonthlyChargeRequest request) {
    return accountService.chargeMonthly(tenantId, request);
  }

  static AccountService.Actor actor(HttpServletRequest http) {
    return new AccountService.Actor((UUID) http.getAttribute(AccessFilter.USER_ATTRIBUTE), (String) http.getAttribute(AccessFilter.USER_NAME_ATTRIBUTE));
  }

  private static void requireManager(HttpServletRequest http, String action) {
    if (!MANAGERS.contains(String.valueOf(http.getAttribute(AccessFilter.ROLE_ATTRIBUTE)))) {
      throw new ResponseStatusException(FORBIDDEN, "Solo el propietario o un administrador pueden " + action);
    }
  }
}
