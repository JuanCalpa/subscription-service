package com.sp.parking.subscription.domain.model;

import jakarta.persistence.*;
import lombok.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Recarga: por un precio, el parqueadero recibe una cantidad de entradas que se gastan una por vehiculo. */
@Entity
@Getter @Setter @Builder @NoArgsConstructor @AllArgsConstructor
public class RechargePackage {
  @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;
  @Column(nullable = false, unique = true, updatable = false)
  private UUID uuid;
  @Column(nullable = false, length = 60)
  private String name;
  @Column(length = 300)
  private String description;
  /** Entradas de vehiculos que suma la recarga (cada entrada incluye su salida). */
  private int entries;
  @Column(nullable = false)
  private BigDecimal price;
  private boolean active;
  private int sortOrder;
  private Instant createdAt;
  private Instant updatedAt;

  @PrePersist
  void prePersist() {
    if (uuid == null) uuid = UUID.randomUUID();
    if (createdAt == null) createdAt = Instant.now();
    updatedAt = createdAt;
  }
}
