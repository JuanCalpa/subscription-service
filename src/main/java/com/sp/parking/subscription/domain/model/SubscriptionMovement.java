package com.sp.parking.subscription.domain.model;

import jakarta.persistence.*;
import lombok.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Historial del saldo: entradas de bienvenida, recargas (pendientes hasta que se confirma el pago),
 * codigos canjeados, entradas y mensualidades descontadas y ajustes del super administrador.
 */
@Entity
@Table(indexes = @Index(name = "idx_movement_tenant_created", columnList = "tenantId, createdAt"))
@Getter @Setter @Builder @NoArgsConstructor @AllArgsConstructor
public class SubscriptionMovement {
  @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;
  @Column(nullable = false, unique = true, updatable = false)
  private UUID uuid;
  @Column(nullable = false)
  private UUID tenantId;
  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 20)
  private MovementType type;
  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 20)
  private MovementStatus status;
  @Column(length = 200)
  private String description;
  /** Recarga o codigo de origen (uuid y nombre al momento del movimiento). */
  private UUID itemUuid;
  @Column(length = 60)
  private String itemName;
  /** Codigo de descuento usado en la compra, si hubo. */
  @Column(length = 40)
  private String discountCode;
  private Integer discountPercent;
  /** Precio de lista y valor a pagar (con descuento). */
  private BigDecimal listPrice;
  private BigDecimal amount;
  /** Entradas que suma (positivo) o descuenta (negativo). */
  private Integer entriesDelta;
  /** Meses de mensualidad cobrados (solo MONTHLY_CHARGE). */
  private Integer monthlyMonths;
  /** Saldo de entradas despues de aplicar el movimiento. */
  private Integer balanceAfter;
  @Column(length = 80)
  private String paymentReference;
  /** Referencia externa (ticket o mensualidad): evita descontar dos veces la misma operacion. */
  @Column(length = 80)
  private String reference;
  /** Cobro en SP-Pagos (solo recargas pagadas en linea): referencia unica, estado oficial y enlace del checkout. */
  @Column(length = 100, unique = true)
  private String checkoutReference;
  @Column(length = 20)
  private String checkoutStatus;
  @Column(length = 500)
  private String checkoutUrl;
  private Instant checkoutExpiresAt;
  @Column(length = 40)
  private String paymentMethod;
  private UUID requestedByUuid;
  @Column(length = 120)
  private String requestedByName;
  @Column(length = 120)
  private String resolvedByName;
  private Instant createdAt;
  private Instant resolvedAt;

  @PrePersist
  void prePersist() {
    if (uuid == null) uuid = UUID.randomUUID();
    if (createdAt == null) createdAt = Instant.now();
  }
}
