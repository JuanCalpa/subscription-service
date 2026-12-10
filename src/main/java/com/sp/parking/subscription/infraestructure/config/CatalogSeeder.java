package com.sp.parking.subscription.infraestructure.config;

import com.sp.parking.subscription.domain.model.PlatformSettings;
import com.sp.parking.subscription.domain.model.RechargePackage;
import com.sp.parking.subscription.domain.repository.PlatformSettingsRepository;
import com.sp.parking.subscription.domain.repository.RechargePackageRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * Recargas y valores iniciales con VALORES DE EJEMPLO, solo si no existen. El super administrador los cambia
 * desde su panel; nunca se sobrescriben al reiniciar.
 */
@Component
@RequiredArgsConstructor
public class CatalogSeeder implements CommandLineRunner {
  private final RechargePackageRepository rechargeRepository;
  private final PlatformSettingsRepository settingsRepository;

  @Override
  @Transactional
  public void run(String... args) {
    // Solo en la primera instalacion: si el super administrador borra todas las recargas no se vuelven a crear.
    boolean firstRun = !settingsRepository.existsById(PlatformSettings.SINGLETON_ID);
    if (firstRun && rechargeRepository.count() == 0) {
      recharge("Recarga 500 entradas", 500, 40_000, 1);
      recharge("Recarga 1.000 entradas", 1_000, 70_000, 2);
      recharge("Recarga 3.000 entradas", 3_000, 180_000, 3);
    }
    if (firstRun) {
      settingsRepository.save(PlatformSettings.builder()
        .id(PlatformSettings.SINGLETON_ID)
        .monthlyCostEntries(30)
        .welcomeEntries(50)
        .lowBalanceThreshold(50)
        .updatedAt(Instant.now())
        .updatedBy("Valores de ejemplo")
        .build());
    }
  }

  private void recharge(String name, int entries, int price, int order) {
    rechargeRepository.save(RechargePackage.builder().name(name).entries(entries).price(BigDecimal.valueOf(price))
      .description("Cada vehículo que entra descuenta una entrada, sin importar cuánto tiempo se quede (su salida va incluida)")
      .active(true).sortOrder(order).build());
  }
}
