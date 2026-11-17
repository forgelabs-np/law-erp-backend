package com.lawfirm.erp.modules.subscription.repository;

import com.lawfirm.erp.modules.subscription.entity.Plan;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface PlanRepository extends JpaRepository<Plan, UUID> {

    Optional<Plan> findByCode(String code);

    boolean existsByCode(String code);

    /** Everything, including inactive and hidden plans — Super Admin view. */
    List<Plan> findAllByOrderBySortOrderAscMonthlyPriceAsc();

    /** Only what the pricing page is allowed to show. */
    List<Plan> findByActiveTrueAndIsPublicTrueOrderBySortOrderAscMonthlyPriceAsc();
}
