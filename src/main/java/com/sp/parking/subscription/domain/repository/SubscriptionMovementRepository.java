package com.sp.parking.subscription.domain.repository;

import com.sp.parking.subscription.domain.model.MovementStatus;
import com.sp.parking.subscription.domain.model.MovementType;
import com.sp.parking.subscription.domain.model.SubscriptionMovement;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SubscriptionMovementRepository extends JpaRepository<SubscriptionMovement, Long> {
  /** Historial visible (sin el detalle de cada entrada descontada). */
  List<SubscriptionMovement> findTop100ByTenantIdAndTypeNotOrderByCreatedAtDesc(UUID tenantId, MovementType excluded);
  List<SubscriptionMovement> findByStatusOrderByCreatedAtAsc(MovementStatus status);
  List<SubscriptionMovement> findTop200ByTypeNotOrderByCreatedAtDesc(MovementType excluded);
  List<SubscriptionMovement> findByTenantIdAndStatus(UUID tenantId, MovementStatus status);
  Optional<SubscriptionMovement> findByUuid(UUID uuid);
  /** Un parqueadero puede canjear cada codigo una sola vez. */
  boolean existsByTenantIdAndTypeAndItemUuidAndStatusNot(UUID tenantId, MovementType type, UUID itemUuid, MovementStatus status);
  /** Un codigo de descuento tambien se usa una sola vez por parqueadero (salvo compras rechazadas). */
  boolean existsByTenantIdAndDiscountCodeIgnoreCaseAndStatusNot(UUID tenantId, String discountCode, MovementStatus status);
  /** Mismo ticket o mensualidad ya descontado (reintentos): no se cobra dos veces. */
  Optional<SubscriptionMovement> findFirstByTenantIdAndTypeAndReference(UUID tenantId, MovementType type, String reference);
  long countByTenantIdAndStatus(UUID tenantId, MovementStatus status);
}
