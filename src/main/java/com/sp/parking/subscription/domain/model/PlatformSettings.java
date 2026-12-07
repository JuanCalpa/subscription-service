package com.sp.parking.subscription.domain.model;

import jakarta.persistence.*;
import lombok.*;
import java.time.Instant;

/** Valores del modelo de recargas que fija el super administrador. Hay una sola fila (id = 1). */
@Entity
@Getter @Setter @Builder @NoArgsConstructor @AllArgsConstructor
public class PlatformSettings {
  public static final long SINGLETON_ID = 1L;

  @Id
  private Long id;
  /** Entradas que se descuentan del saldo por cada mes de mensualidad vendido o renovado. */
  private int monthlyCostEntries;
  /** Entradas de regalo con las que arranca un parqueadero nuevo. */
  private int welcomeEntries;
  /** Con el saldo en este valor o menos se avisa al parqueadero que debe recargar. */
  private int lowBalanceThreshold;
  private Instant updatedAt;
  @Column(length = 120)
  private String updatedBy;
}
