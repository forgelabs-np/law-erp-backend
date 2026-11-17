package com.lawfirm.erp.modules.subscription.repository;

import com.lawfirm.erp.modules.subscription.entity.PlanModule;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface PlanModuleRepository extends JpaRepository<PlanModule, UUID> {

    List<PlanModule> findByPlanId(UUID planId);

    long countByPlanId(UUID planId);

    boolean existsByModuleId(UUID moduleId);
}
