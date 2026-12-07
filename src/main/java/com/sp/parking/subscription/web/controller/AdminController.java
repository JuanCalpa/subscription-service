package com.sp.parking.subscription.web.controller;

import com.sp.parking.subscription.application.service.AccountService;
import com.sp.parking.subscription.application.service.CatalogService;
import com.sp.parking.subscription.web.dto.SubscriptionDtos.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.UUID;

/** Panel del super administrador de la plataforma (AccessFilter ya verifico que lo sea). */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminController {
  private final CatalogService catalogService;
  private final AccountService accountService;

  // ---------- Valores del modelo de recargas ----------

  @GetMapping("/settings")
  public SettingsResponse settings() { return catalogService.settingsResponse(); }

  @PutMapping("/settings")
  public SettingsResponse saveSettings(@Valid @RequestBody SettingsRequest request, HttpServletRequest http) {
    return catalogService.saveSettings(request, SubscriptionController.actor(http).name());
  }

  // ---------- Recargas ----------

  @GetMapping("/recharges")
  public List<RechargeResponse> recharges() { return catalogService.recharges(); }

  @PostMapping("/recharges")
  public RechargeResponse createRecharge(@Valid @RequestBody RechargeRequest request) { return catalogService.saveRecharge(null, request); }

  @PutMapping("/recharges/{uuid}")
  public RechargeResponse updateRecharge(@PathVariable("uuid") UUID uuid, @Valid @RequestBody RechargeRequest request) { return catalogService.saveRecharge(uuid, request); }

  // ---------- Codigos ----------

  @GetMapping("/codes")
  public List<CodeResponse> codes() { return catalogService.codes(); }

  @PostMapping("/codes")
  public CodeResponse createCode(@Valid @RequestBody CodeRequest request) { return catalogService.saveCode(null, request); }

  @PutMapping("/codes/{uuid}")
  public CodeResponse updateCode(@PathVariable("uuid") UUID uuid, @Valid @RequestBody CodeRequest request) { return catalogService.saveCode(uuid, request); }

  // ---------- Suscripciones de los parqueaderos ----------

  @GetMapping("/accounts")
  public List<AccountResponse> accounts() { return accountService.accounts(); }

  @PutMapping("/accounts/{tenantId}")
  public AccountResponse updateAccount(@PathVariable("tenantId") UUID tenantId, @Valid @RequestBody AccountUpdateRequest request, HttpServletRequest http) {
    return accountService.update(tenantId, request, SubscriptionController.actor(http));
  }

  /** Asignar una recarga sin pago. */
  @PostMapping("/accounts/{tenantId}/grants")
  public MovementResponse grant(@PathVariable("tenantId") UUID tenantId, @Valid @RequestBody GrantRequest request, HttpServletRequest http) {
    return accountService.grant(tenantId, request, SubscriptionController.actor(http));
  }

  /** Movimientos: ?pending=true solo recargas por confirmar; ?tenantId=... historial de un parqueadero. */
  @GetMapping("/movements")
  public List<MovementResponse> movements(@RequestParam(name = "pending", defaultValue = "false") boolean pending,
                                          @RequestParam(name = "tenantId", required = false) UUID tenantId) {
    return accountService.adminMovements(pending, tenantId);
  }

  @PostMapping("/movements/{uuid}/approve")
  public MovementResponse approve(@PathVariable("uuid") UUID uuid, @Valid @RequestBody(required = false) ResolveRequest request, HttpServletRequest http) {
    return accountService.approve(uuid, request, SubscriptionController.actor(http));
  }

  @PostMapping("/movements/{uuid}/reject")
  public MovementResponse reject(@PathVariable("uuid") UUID uuid, @Valid @RequestBody(required = false) ResolveRequest request, HttpServletRequest http) {
    return accountService.reject(uuid, request, SubscriptionController.actor(http));
  }
}
