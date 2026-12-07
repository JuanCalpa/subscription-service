package com.sp.parking.subscription.domain.repository;

import com.sp.parking.subscription.domain.model.PlatformSettings;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PlatformSettingsRepository extends JpaRepository<PlatformSettings, Long> {}
