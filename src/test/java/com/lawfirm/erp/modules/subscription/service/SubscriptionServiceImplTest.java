package com.lawfirm.erp.modules.subscription.service;

import com.lawfirm.erp.common.enums.FirmStatus;
import com.lawfirm.erp.common.exception.BusinessRuleException;
import com.lawfirm.erp.common.exception.ResourceNotFoundException;
import com.lawfirm.erp.common.service.SystemConfigService;
import com.lawfirm.erp.common.storage.StorageQuotaService;
import com.lawfirm.erp.firm.entity.Firm;
import com.lawfirm.erp.firm.entity.FirmModule;
import com.lawfirm.erp.firm.repository.FirmModuleRepository;
import com.lawfirm.erp.firm.repository.FirmRepository;
import com.lawfirm.erp.firm.service.FirmService;
import com.lawfirm.erp.modules.audit.service.AuditService;
import com.lawfirm.erp.modules.subscription.dto.request.ConvertSubscriptionRequest;
import com.lawfirm.erp.modules.subscription.dto.request.StartTrialRequest;
import com.lawfirm.erp.modules.subscription.dto.response.TrialResponse;
import com.lawfirm.erp.modules.subscription.entity.FirmSubscription;
import com.lawfirm.erp.modules.subscription.entity.Plan;
import com.lawfirm.erp.modules.subscription.entity.PlanModule;
import com.lawfirm.erp.modules.subscription.entity.SubscriptionStatus;
import com.lawfirm.erp.modules.subscription.repository.FirmSubscriptionRepository;
import com.lawfirm.erp.modules.subscription.repository.PlanRepository;
import com.lawfirm.erp.rbac.entity.Module;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SubscriptionServiceImplTest {

    private static final UUID FIRM_ID = UUID.randomUUID();

    @Mock private FirmRepository firmRepository;
    @Mock private PlanRepository planRepository;
    @Mock private FirmSubscriptionRepository subscriptionRepository;
    @Mock private FirmModuleRepository firmModuleRepository;
    @Mock private StorageQuotaService storageQuotaService;
    @Mock private SystemConfigService systemConfigService;
    @Mock private FirmService firmService;
    @Mock private AuditService auditService;

    @InjectMocks private SubscriptionServiceImpl subscriptionService;

    private Firm firm;
    private Plan plan;
    private Module module;

    @BeforeEach
    void setUp() {
        firm = Firm.builder().lawFirmCode("FIRM1").name("Firm One").build();
        firm.setId(FIRM_ID);

        module = Module.builder().code("CASE_MANAGEMENT").name("Case Management").build();
        module.setId(UUID.randomUUID());

        PlanModule planModule = PlanModule.builder().module(module).build();
        plan = Plan.builder()
                .code("STARTER")
                .name("Starter")
                .currency("NPR")
                .monthlyPrice(new BigDecimal("2499.00"))
                .maxUsers(10)
                .build();
        plan.setId(UUID.randomUUID());
        plan.setActive(true);
        plan.setModules(new ArrayList<>(List.of(planModule)));

        lenient().when(firmRepository.findById(FIRM_ID)).thenReturn(Optional.of(firm));
        lenient().when(planRepository.findByCode("STARTER")).thenReturn(Optional.of(plan));
        lenient().when(subscriptionRepository.save(any(FirmSubscription.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(subscriptionRepository.findByFirmId(FIRM_ID)).thenReturn(Optional.empty());
        lenient().when(firmModuleRepository.findByFirmId(FIRM_ID)).thenReturn(List.of());
        lenient().when(firmModuleRepository.save(any(FirmModule.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(firmRepository.save(any(Firm.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(systemConfigService.trialDefaultDays()).thenReturn(14);
        lenient().when(systemConfigService.trialMinDays()).thenReturn(1);
        lenient().when(systemConfigService.trialMaxDays()).thenReturn(365);
        lenient().when(systemConfigService.trialGraceDays()).thenReturn(3);
        lenient().when(systemConfigService.trialPlanCode()).thenReturn("STARTER");
    }

    @ParameterizedTest
    @ValueSource(ints = {7, 15, 30, 60})
    void startTrialAcceptsAnyLengthInsideTheConfiguredBounds(int days) {
        StartTrialRequest request = new StartTrialRequest();
        request.setDays(days);

        TrialResponse response = subscriptionService.startTrial(FIRM_ID, request);

        assertEquals(days, response.getTrialDays());
        assertEquals(SubscriptionStatus.TRIAL, response.getStatus());
        assertEquals(plan.getCode(), response.getPlanCode());
        assertTrue(response.getDaysRemaining() >= days - 1);

        assertEquals(FirmStatus.TRIAL, firm.getStatus());
        assertTrue(firm.getIsTrial());
        assertEquals(days, firm.getTrialDays());
        assertNotNull(firm.getTrialStartedAt());
        assertEquals(firm.getTrialExpiresAt(), firm.getTrialStartedAt().plusDays(days + 3));
    }

    @Test
    void startTrialFallsBackToTheDefaultLength() {
        TrialResponse response = subscriptionService.startTrial(FIRM_ID, new StartTrialRequest());

        assertEquals(14, response.getTrialDays());
    }

    @Test
    void startTrialRejectsALengthBelowTheMinimum() {
        when(systemConfigService.trialMinDays()).thenReturn(7);
        StartTrialRequest request = new StartTrialRequest();
        request.setDays(3);

        assertThrows(BusinessRuleException.class, () -> subscriptionService.startTrial(FIRM_ID, request));
        verify(subscriptionRepository, never()).save(any(FirmSubscription.class));
    }

    @Test
    void startTrialRejectsALengthAboveTheMaximum() {
        when(systemConfigService.trialMaxDays()).thenReturn(60);
        StartTrialRequest request = new StartTrialRequest();
        request.setDays(90);

        assertThrows(BusinessRuleException.class, () -> subscriptionService.startTrial(FIRM_ID, request));
        verify(subscriptionRepository, never()).save(any(FirmSubscription.class));
    }

    @Test
    void startTrialRejectsAnOngoingSubscription() {
        FirmSubscription ongoing = FirmSubscription.builder()
                .firm(firm)
                .plan(plan)
                .planCode("STARTER")
                .status(SubscriptionStatus.ACTIVE)
                .currency("NPR")
                .startedAt(LocalDateTime.now())
                .build();
        when(subscriptionRepository.findByFirmId(FIRM_ID)).thenReturn(Optional.of(ongoing));

        assertThrows(BusinessRuleException.class,
                () -> subscriptionService.startTrial(FIRM_ID, new StartTrialRequest()));
    }

    @Test
    void startTrialUsesTheConfiguredTrialPlanWhenNoneIsGiven() {
        when(systemConfigService.trialPlanCode()).thenReturn("STARTER");

        subscriptionService.startTrial(FIRM_ID, new StartTrialRequest());

        verify(planRepository).findByCode("STARTER");
    }

    @Test
    void startTrialAppliesThePlansModulesAndUnlimitedQuota() {
        StartTrialRequest request = new StartTrialRequest();
        request.setDays(30);

        subscriptionService.startTrial(FIRM_ID, request);

        verify(firmModuleRepository).save(any(FirmModule.class));
        verify(storageQuotaService).setQuota(eq(FIRM_ID), eq(StorageQuotaService.UNLIMITED));
    }

    @Test
    void startTrialWritesThePlansStorageLimitWhenItHasOne() {
        plan.setMaxStorageBytes(25L * 1024 * 1024 * 1024);

        subscriptionService.startTrial(FIRM_ID, new StartTrialRequest());

        verify(storageQuotaService).setQuota(FIRM_ID, 25L * 1024 * 1024 * 1024);
    }

    @Test
    void startTrialRejectsAnUnknownPlan() {
        StartTrialRequest request = new StartTrialRequest();
        request.setPlanCode("GOLD");
        when(planRepository.findByCode("GOLD")).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> subscriptionService.startTrial(FIRM_ID, request));
    }

    @Test
    void startTrialRejectsAnInactivePlan() {
        plan.setActive(false);
        StartTrialRequest request = new StartTrialRequest();
        request.setPlanCode("STARTER");

        assertThrows(BusinessRuleException.class, () -> subscriptionService.startTrial(FIRM_ID, request));
    }

    @Test
    void convertActivatesThePlanAndEndsTheTrialFlags() {
        FirmSubscription trial = FirmSubscription.builder()
                .firm(firm)
                .plan(plan)
                .planCode("STARTER")
                .status(SubscriptionStatus.TRIAL)
                .currency("NPR")
                .trialDays(30)
                .trialStartedAt(LocalDateTime.now().minusDays(5))
                .trialEndsAt(LocalDateTime.now().plusDays(25))
                .startedAt(LocalDateTime.now().minusDays(5))
                .build();
        when(subscriptionRepository.findByFirmId(FIRM_ID)).thenReturn(Optional.of(trial));

        ConvertSubscriptionRequest request = new ConvertSubscriptionRequest();
        request.setPlanCode("STARTER");
        request.setBillingCycle("MONTHLY");

        TrialResponse response = subscriptionService.convert(FIRM_ID, request);

        assertEquals(SubscriptionStatus.ACTIVE, response.getStatus());
        assertEquals(FirmStatus.ACTIVE, firm.getStatus());
        assertFalse(firm.getIsTrial());
        assertNull(firm.getTrialExpiresAt());
        assertNotNull(trial.getEndsAt());
        assertTrue(trial.getEndsAt().isAfter(LocalDateTime.now()));
        verify(auditService).log(eq(com.lawfirm.erp.common.enums.AuditAction.SUBSCRIPTION_ACTIVATED),
                any(), any(), any());
    }

    @Test
    void convertRejectsAnUnknownBillingCycle() {
        FirmSubscription trial = FirmSubscription.builder()
                .firm(firm)
                .plan(plan)
                .planCode("STARTER")
                .status(SubscriptionStatus.TRIAL)
                .currency("NPR")
                .startedAt(LocalDateTime.now())
                .build();
        when(subscriptionRepository.findByFirmId(FIRM_ID)).thenReturn(Optional.of(trial));

        ConvertSubscriptionRequest request = new ConvertSubscriptionRequest();
        request.setPlanCode("STARTER");
        request.setBillingCycle("WEEKLY");

        assertThrows(BusinessRuleException.class, () -> subscriptionService.convert(FIRM_ID, request));
    }

    @Test
    void convertRequiresAnExistingSubscription() {
        assertThrows(ResourceNotFoundException.class,
                () -> subscriptionService.convert(FIRM_ID, new ConvertSubscriptionRequest()));
    }

    @Test
    void getTrialReturnsNotFoundWithoutASubscription() {
        assertThrows(ResourceNotFoundException.class, () -> subscriptionService.getTrial(FIRM_ID));
    }

    @Test
    void extendingMovesBothTheSubscriptionAndTheFirmDates() {
        Firm firmOnTrial = firm;
        firmOnTrial.setIsTrial(true);
        firmOnTrial.setStatus(FirmStatus.TRIAL);
        firmOnTrial.setTrialExpiresAt(LocalDateTime.now().plusDays(4));

        FirmSubscription trial = FirmSubscription.builder()
                .firm(firm)
                .plan(plan)
                .planCode("STARTER")
                .status(SubscriptionStatus.TRIAL)
                .currency("NPR")
                .trialDays(14)
                .trialEndsAt(LocalDateTime.now().plusDays(1))
                .startedAt(LocalDateTime.now().minusDays(13))
                .build();
        when(subscriptionRepository.findByFirmId(FIRM_ID)).thenReturn(Optional.of(trial));

        subscriptionService.extendTrial(FIRM_ID, 15);

        verify(firmService).extendTrial(FIRM_ID, 15);
        assertEquals(29, trial.getTrialDays());
        assertTrue(trial.getTrialEndsAt().isAfter(LocalDateTime.now().plusDays(15)));
        verify(subscriptionRepository).save(trial);
    }
}
