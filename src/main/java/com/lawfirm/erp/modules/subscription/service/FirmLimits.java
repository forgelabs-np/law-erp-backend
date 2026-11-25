package com.lawfirm.erp.modules.subscription.service;

import com.lawfirm.erp.common.enums.UserType;
import com.lawfirm.erp.common.exception.BusinessRuleException;
import com.lawfirm.erp.common.repository.UserRepository;
import com.lawfirm.erp.common.storage.StorageQuotaService;
import com.lawfirm.erp.common.storage.StorageUsageView;
import com.lawfirm.erp.modules.casemanagement.enums.MatterStatus;
import com.lawfirm.erp.modules.casemanagement.repository.MatterRepository;
import com.lawfirm.erp.modules.subscription.entity.FirmSubscription;
import com.lawfirm.erp.modules.subscription.repository.FirmSubscriptionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * The only place that answers "is this firm still within its plan?".
 *
 * <p>Limits come from the subscription row (snapshotted at sale time), never from the plan, so editing a
 * plan cannot change what a live firm already bought. A firm with no subscription row is unlimited —
 * that is how Super Admin-created firms without a plan behave, and it keeps this change from locking
 * anybody out of work they can do today.
 *
 * <p>Rows are counted the same way everywhere: <b>active</b> staff users and <b>active</b> matters
 * consume a slot; deactivating a user or closing a matter frees it. Creation is the only thing a limit
 * blocks — nothing is ever deactivated, downgraded or deleted behind the user's back.
 */
@Service
@RequiredArgsConstructor
@Slf4j
@Transactional(readOnly = true)
public class FirmLimits {

    private final FirmSubscriptionRepository subscriptionRepository;
    private final UserRepository userRepository;
    private final MatterRepository matterRepository;
    private final StorageQuotaService storageQuotaService;

    /** The firm's snapshotted limits. Null means unlimited. */
    public record Limits(Integer maxUsers, Integer maxCases, Long maxStorageBytes) {

        static Limits unlimited() {
            return new Limits(null, null, null);
        }

        public boolean unlimitedUsers() {
            return maxUsers == null;
        }

        public boolean unlimitedCases() {
            return maxCases == null;
        }
    }

    /** Limits plus what is used right now — what a firm-side "your plan" screen reads. */
    public record Usage(Limits limits, long activeUsers, long activeCases, StorageUsageView storage) {
    }

    public Usage usage(UUID firmId) {
        return new Usage(
                limitsOf(firmId),
                userRepository.countActiveStaffByFirmId(firmId, UserType.CLIENT),
                matterRepository.countByFirmIdAndStatus(firmId, MatterStatus.ACTIVE),
                storageQuotaService.usage(firmId));
    }

    public Limits limitsOf(UUID firmId) {
        return subscriptionRepository.findByFirmId(firmId)
                .map(FirmLimits::toLimits)
                .orElseGet(Limits::unlimited);
    }

    public void assertCanAddEmployee(UUID firmId) {
        Integer max = limitsOf(firmId).maxUsers();
        if (max == null) {
            return;
        }
        long activeStaff = userRepository.countActiveStaffByFirmId(firmId, UserType.CLIENT);
        if (activeStaff >= max) {
            throw new BusinessRuleException(String.format(
                    "Seat limit reached: %d of %d active users. Deactivate a user or upgrade the plan.",
                    activeStaff, max));
        }
    }

    public void assertCanAddMatter(UUID firmId) {
        Integer max = limitsOf(firmId).maxCases();
        if (max == null) {
            return;
        }
        long activeCases = matterRepository.countByFirmIdAndStatus(firmId, MatterStatus.ACTIVE);
        if (activeCases >= max) {
            throw new BusinessRuleException(String.format(
                    "Case limit reached: %d of %d active cases. Close a matter or upgrade the plan.",
                    activeCases, max));
        }
    }

    private static Limits toLimits(FirmSubscription subscription) {
        return new Limits(subscription.getMaxUsers(), subscription.getMaxCases(),
                subscription.getMaxStorageBytes());
    }
}
