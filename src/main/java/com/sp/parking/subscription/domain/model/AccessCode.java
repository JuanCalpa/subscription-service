package com.sp.parking.subscription.domain.model;

import jakarta.persistence.*;
import lombok.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Codigo que entrega el super administrador:
 * - ENTRIES: suma N entradas (como una recarga gratis).
 * - DISCOUNT_PERCENT: N% de descuento al comprar una recarga.
 * Cada parqueadero puede usar un mismo codigo una sola vez.
 */
@Entity
@Getter @Setter @Builder @NoArgsConstructor @AllArgsConstructor
public class AccessCode {
  @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;
  @Column(nullable = false, unique = true, updatable = false)
  private UUID uuid;
  /** Siempre en mayusculas y sin espacios. */
  @Column(nullable = false, unique = true, length = 40)
  private String code;
  @Column(length = 200)
  private String description;
  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 20)
  private CodeKind kind;
  /** Entradas o porcentaje segun el tipo. */
  private int value;
  /** Usos totales permitidos entre todos los parqueaderos; null = sin limite. */
  private Integer maxRedemptions;
  private int redemptions;
  /** Ultimo dia en que se puede usar (inclusive); null = no vence. */
  private LocalDate validUntil;
  private boolean active;
  private Instant createdAt;
  private Instant updatedAt;

  @PrePersist
  void prePersist() {
    if (uuid == null) uuid = UUID.randomUUID();
    if (createdAt == null) createdAt = Instant.now();
    updatedAt = createdAt;
  }
}
