package com.lawfirm.erp.modules.subscription.service;

import com.lawfirm.erp.common.enums.UserType;
import com.lawfirm.erp.common.exception.BusinessRuleException;
import com.lawfirm.erp.common.repository.UserRepository;
import com.lawfirm.erp.modules.casemanagement.enums.MatterStatus;
import com.lawfirm.erp.modules.casemanagement.repository.MatterRepository;
import com.lawfirm.erp.modules.subscription.entity.FirmSubscription;
import com.lawfirm.erp.modules.subscription.repository.FirmSubscriptionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FirmLimitsTest {

    private static final UUID FIRM_ID = UUID.randomUUID();

    @Mock private FirmSubscriptionRepository subscriptionRepository;
    @Mock private UserRepository userRepository;
    @Mock private MatterRepository matterRepository;

    @InjectMocks private FirmLimits firmLimits;

    @Test
    void aFirmWithoutASubscriptionIsUnlimited() {
        when(subscriptionRepository.findByFirmId(FIRM_ID)).thenReturn(Optional.empty());

        FirmLimits.Limits limits = firmLimits.limitsOf(FIRM_ID);

        assertNull(limits.maxUsers());
        assertNull(limits.maxCases());
        assertNull(limits.maxStorageBytes());
        assertTrue(limits.unlimitedUsers());
        assertDoesNotThrow(() -> firmLimits.assertCanAddEmployee(FIRM_ID));
        assertDoesNotThrow(() -> firmLimits.assertCanAddMatter(FIRM_ID));
    }

    @Test
    void seedingIsBlockedOnlyWhenTheLimitIsReached() {
        subscription(2, 100);
        lenient().when(userRepository.countActiveStaffByFirmId(FIRM_ID, UserType.CLIENT)).thenReturn(1L);

        assertDoesNotThrow(() -> firmLimits.assertCanAddEmployee(FIRM_ID));

        when(userRepository.countActiveStaffByFirmId(FIRM_ID, UserType.CLIENT)).thenReturn(2L);

        BusinessRuleException ex = assertThrows(BusinessRuleException.class,
                () -> firmLimits.assertCanAddEmployee(FIRM_ID));
        assertTrue(ex.getMessage().contains("2 of 2"));
    }

    @Test
    void casesAreBlockedOnlyWhenTheLimitIsReached() {
        subscription(null, 3);
        lenient().when(matterRepository.countByFirmIdAndStatus(FIRM_ID, MatterStatus.ACTIVE)).thenReturn(2L);

        assertDoesNotThrow(() -> firmLimits.assertCanAddMatter(FIRM_ID));

        when(matterRepository.countByFirmIdAndStatus(FIRM_ID, MatterStatus.ACTIVE)).thenReturn(3L);

        BusinessRuleException ex = assertThrows(BusinessRuleException.class,
                () -> firmLimits.assertCanAddMatter(FIRM_ID));
        assertTrue(ex.getMessage().contains("3 of 3"));
    }

    @Test
    void oneUnlimitedLimitDoesNotMakeTheOtherOnesUnlimited() {
        subscription(null, 1);
        when(matterRepository.countByFirmIdAndStatus(FIRM_ID, MatterStatus.ACTIVE)).thenReturn(1L);

        FirmLimits.Limits limits = firmLimits.limitsOf(FIRM_ID);
        assertTrue(limits.unlimitedUsers());
        assertFalse(limits.unlimitedCases());
        assertDoesNotThrow(() -> firmLimits.assertCanAddEmployee(FIRM_ID));
        assertThrows(BusinessRuleException.class, () -> firmLimits.assertCanAddMatter(FIRM_ID));
    }

    private void subscription(Integer maxUsers, int maxCases) {
        FirmSubscription subscription = FirmSubscription.builder()
                .maxUsers(maxUsers)
                .maxCases(maxCases)
                .build();
        when(subscriptionRepository.findByFirmId(FIRM_ID)).thenReturn(Optional.of(subscription));
    }
}
