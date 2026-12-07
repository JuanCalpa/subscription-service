package com.sp.parking.subscription.domain.repository;

import com.sp.parking.subscription.domain.model.RechargePackage;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RechargePackageRepository extends JpaRepository<RechargePackage, Long> {
  List<RechargePackage> findAllByOrderBySortOrderAscEntriesAsc();
  List<RechargePackage> findByActiveTrueOrderBySortOrderAscEntriesAsc();
  Optional<RechargePackage> findByUuid(UUID uuid);
}
