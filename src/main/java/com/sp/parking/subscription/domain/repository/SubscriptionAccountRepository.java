package com.sp.parking.subscription.domain.repository;

import com.sp.parking.subscription.domain.model.SubscriptionAccount;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SubscriptionAccountRepository extends JpaRepository<SubscriptionAccount, Long> {
  Optional<SubscriptionAccount> findByTenantId(UUID tenantId);

  /** Bloquea la fila para descontar entradas sin carreras entre dos cajeros al mismo tiempo. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select a from SubscriptionAccount a where a.tenantId = :tenantId")
  Optional<SubscriptionAccount> lockByTenantId(UUID tenantId);

  List<SubscriptionAccount> findAllByOrderByCreatedAtDesc();
}
