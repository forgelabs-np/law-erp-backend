package com.lawfirm.erp.modules.subscription.repository;

import com.lawfirm.erp.modules.subscription.entity.FirmSubscription;
import com.lawfirm.erp.modules.subscription.entity.SubscriptionStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface FirmSubscriptionRepository extends JpaRepository<FirmSubscription, UUID> {

    Optional<FirmSubscription> findByFirmId(UUID firmId);

    List<FirmSubscription> findByStatus(SubscriptionStatus status);

    /** A sold plan cannot be deleted: firms keep a snapshot of it and the FK keeps the row alive. */
    boolean existsByPlanId(UUID planId);
}
