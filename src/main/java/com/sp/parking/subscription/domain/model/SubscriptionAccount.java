package com.sp.parking.subscription.domain.model;

import jakarta.persistence.*;
import lombok.*;
import java.time.Instant;
import java.util.UUID;

/**
 * Saldo de un parqueadero en el modelo de recargas. La unidad es la "entrada":
 * - cada recarga suma entradas;
 * - cada vehiculo que entra (sin mensualidad) descuenta 1, sin importar cuanto tiempo se quede; la salida va incluida;
 * - cada mes de mensualidad vendido o renovado descuenta lo que fije el super administrador.
 */
@Entity
@Getter @Setter @Builder @NoArgsConstructor @AllArgsConstructor
public class SubscriptionAccount {
  @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;
  @Column(nullable = false, unique = true, updatable = false)
  private UUID tenantId;
  /** Entradas disponibles. */
  private int entryCredits;
  /** Entradas de vehiculos registradas en total, para estadisticas del super administrador. */
  private long entriesUsed;
  /** Meses de mensualidad cobrados en total. */
  private long monthlyMonthsCharged;
  /** Suspendida por el super administrador: no puede registrar entradas ni vender mensualidades. */
  private boolean suspended;
  @Column(length = 300)
  private String adminNotes;
  /** Datos de facturacion del ultimo pago en SP-Pagos: se proponen en el siguiente para no escribirlos otra vez. */
  @Column(length = 5)
  private String billingDocumentType;
  @Column(length = 15)
  private String billingDocument;
  @Column(length = 200)
  private String billingName;
  @Column(length = 160)
  private String billingEmail;
  @Column(length = 10)
  private String billingPhone;
  @Column(length = 200)
  private String billingAddress;
  @Column(length = 100)
  private String billingCity;
  private Instant createdAt;
  private Instant updatedAt;

  @PrePersist
  void prePersist() {
    if (createdAt == null) createdAt = Instant.now();
    updatedAt = createdAt;
  }
}
