package com.sp.parking.subscription.domain.repository;

import com.sp.parking.subscription.domain.model.AccessCode;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AccessCodeRepository extends JpaRepository<AccessCode, Long> {
  List<AccessCode> findAllByOrderByCreatedAtDesc();
  Optional<AccessCode> findByCodeIgnoreCase(String code);
  Optional<AccessCode> findByUuid(UUID uuid);
}
