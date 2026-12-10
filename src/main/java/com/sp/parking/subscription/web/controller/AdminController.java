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

  /** Elimina un plan de recarga. El historial y los pagos en curso no se afectan (guardan nombre, entradas y valor). */
  @DeleteMapping("/recharges/{uuid}")
  @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
  public void deleteRecharge(@PathVariable("uuid") UUID uuid) { catalogService.deleteRecharge(uuid); }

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

  /**
   * Movimientos: ?recharges=true ultimas recargas de todos los parqueaderos (pagos en linea, solo lectura);
   * ?tenantId=... historial de un parqueadero. Las recargas se aprueban solas cuando SP-Pagos confirma el pago.
   */
  @GetMapping("/movements")
  public List<MovementResponse> movements(@RequestParam(name = "recharges", defaultValue = "false") boolean recharges,
                                          @RequestParam(name = "tenantId", required = false) UUID tenantId) {
    return accountService.adminMovements(recharges, tenantId);
  }
}
