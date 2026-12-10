package com.sp.parking.subscription.application.service;

import com.sp.parking.subscription.domain.model.AccessCode;
import com.sp.parking.subscription.domain.model.CodeKind;
import com.sp.parking.subscription.domain.model.PlatformSettings;
import com.sp.parking.subscription.domain.model.RechargePackage;
import com.sp.parking.subscription.domain.repository.AccessCodeRepository;
import com.sp.parking.subscription.domain.repository.PlatformSettingsRepository;
import com.sp.parking.subscription.domain.repository.RechargePackageRepository;
import com.sp.parking.subscription.web.dto.SubscriptionDtos.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.NOT_FOUND;

/** Recargas, codigos y valores del modelo que define el super administrador. Nada se borra: se desactiva. */
@Service
public class CatalogService {
  private final RechargePackageRepository rechargeRepository;
  private final AccessCodeRepository codeRepository;
  private final PlatformSettingsRepository settingsRepository;

  public CatalogService(RechargePackageRepository rechargeRepository, AccessCodeRepository codeRepository,
                        PlatformSettingsRepository settingsRepository) {
    this.rechargeRepository = rechargeRepository;
    this.codeRepository = codeRepository;
    this.settingsRepository = settingsRepository;
  }

  /** Lo que el dueño de un parqueadero puede comprar hoy y cuanto cuesta una mensualidad. */
  @Transactional(readOnly = true)
  public CatalogResponse activeCatalog() {
    return new CatalogResponse(
      rechargeRepository.findByActiveTrueOrderBySortOrderAscEntriesAsc().stream().map(CatalogService::toResponse).toList(),
      settings().getMonthlyCostEntries()
    );
  }

  // ---------- Valores del modelo ----------

  /** La fila de valores; la crea el CatalogSeeder al arrancar. */
  @Transactional(readOnly = true)
  public PlatformSettings settings() {
    return settingsRepository.findById(PlatformSettings.SINGLETON_ID)
      .orElseGet(() -> PlatformSettings.builder().id(PlatformSettings.SINGLETON_ID).build());
  }

  @Transactional(readOnly = true)
  public SettingsResponse settingsResponse() {
    return toResponse(settings());
  }

  @Transactional
  public SettingsResponse saveSettings(SettingsRequest request, String updatedBy) {
    PlatformSettings settings = settingsRepository.findById(PlatformSettings.SINGLETON_ID)
      .orElseGet(() -> PlatformSettings.builder().id(PlatformSettings.SINGLETON_ID).build());
    settings.setMonthlyCostEntries(request.monthlyCostEntries());
    settings.setWelcomeEntries(request.welcomeEntries());
    settings.setLowBalanceThreshold(request.lowBalanceThreshold());
    settings.setUpdatedAt(Instant.now());
    settings.setUpdatedBy(updatedBy);
    return toResponse(settingsRepository.save(settings));
  }

  // ---------- Recargas ----------

  @Transactional(readOnly = true)
  public List<RechargeResponse> recharges() {
    return rechargeRepository.findAllByOrderBySortOrderAscEntriesAsc().stream().map(CatalogService::toResponse).toList();
  }

  @Transactional
  public RechargeResponse saveRecharge(UUID uuid, RechargeRequest request) {
    RechargePackage item = uuid == null ? new RechargePackage() : recharge(uuid);
    item.setName(request.name().trim());
    item.setDescription(blankToNull(request.description()));
    item.setEntries(request.entries());
    item.setPrice(money(request.price()));
    item.setActive(request.active() == null || request.active());
    item.setSortOrder(request.sortOrder() == null ? 0 : request.sortOrder());
    item.setUpdatedAt(Instant.now());
    return toResponse(rechargeRepository.save(item));
  }

  @Transactional
  public void deleteRecharge(UUID uuid) {
    rechargeRepository.delete(recharge(uuid));
  }

  public RechargePackage recharge(UUID uuid) {
    return rechargeRepository.findByUuid(uuid).orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Recarga no encontrada"));
  }

  // ---------- Codigos ----------

  @Transactional(readOnly = true)
  public List<CodeResponse> codes() {
    return codeRepository.findAllByOrderByCreatedAtDesc().stream().map(CatalogService::toResponse).toList();
  }

  @Transactional
  public CodeResponse saveCode(UUID uuid, CodeRequest request) {
    String code = normalizeCode(request.code());
    AccessCode item = uuid == null ? new AccessCode() : codeRepository.findByUuid(uuid)
      .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Código no encontrado"));
    codeRepository.findByCodeIgnoreCase(code)
      .filter(existing -> !existing.getUuid().equals(item.getUuid()))
      .ifPresent(existing -> { throw new ResponseStatusException(CONFLICT, "Ya existe el código " + code); });
    if (request.kind() == CodeKind.DISCOUNT_PERCENT && request.value() > 100) {
      throw new ResponseStatusException(CONFLICT, "El descuento no puede ser mayor al 100%");
    }
    item.setCode(code);
    item.setDescription(blankToNull(request.description()));
    item.setKind(request.kind());
    item.setValue(request.value());
    item.setMaxRedemptions(request.maxRedemptions());
    item.setValidUntil(request.validUntil());
    item.setActive(request.active() == null || request.active());
    item.setUpdatedAt(Instant.now());
    return toResponse(codeRepository.save(item));
  }

  /** Codigos sin espacios y en mayusculas: "bienvenida 2027" -> BIENVENIDA2027. */
  public static String normalizeCode(String code) {
    return code == null ? "" : code.trim().toUpperCase(Locale.ROOT).replaceAll("\\s+", "");
  }

  // ---------- Conversion ----------

  private SettingsResponse toResponse(PlatformSettings settings) {
    return new SettingsResponse(settings.getMonthlyCostEntries(), settings.getWelcomeEntries(), settings.getLowBalanceThreshold(),
      settings.getUpdatedAt(), settings.getUpdatedBy());
  }

  static RechargeResponse toResponse(RechargePackage item) {
    return new RechargeResponse(item.getUuid(), item.getName(), item.getDescription(), item.getEntries(), item.getPrice(), item.isActive(), item.getSortOrder());
  }

  static CodeResponse toResponse(AccessCode code) {
    return new CodeResponse(code.getUuid(), code.getCode(), code.getDescription(), code.getKind(), code.getValue(), code.getMaxRedemptions(),
      code.getRedemptions(), code.getValidUntil(), code.isActive(), code.getCreatedAt());
  }

  static BigDecimal money(BigDecimal value) {
    return value == null ? BigDecimal.ZERO : value.setScale(0, RoundingMode.HALF_UP);
  }

  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value.trim();
  }
}
