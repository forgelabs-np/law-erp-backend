package com.lawfirm.erp.modules.subscription.service;

import com.lawfirm.erp.common.exception.BusinessRuleException;
import com.lawfirm.erp.common.exception.DuplicateResourceException;
import com.lawfirm.erp.common.exception.ResourceNotFoundException;
import com.lawfirm.erp.modules.audit.service.AuditService;
import com.lawfirm.erp.modules.subscription.dto.request.CreatePlanRequest;
import com.lawfirm.erp.modules.subscription.dto.request.UpdatePlanRequest;
import com.lawfirm.erp.modules.subscription.dto.response.PlanResponse;
import com.lawfirm.erp.modules.subscription.entity.Plan;
import com.lawfirm.erp.modules.subscription.mapper.PlanMapper;
import com.lawfirm.erp.modules.subscription.repository.FirmSubscriptionRepository;
import com.lawfirm.erp.modules.subscription.repository.PlanRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PlanServiceImplTest {

    @Mock
    private PlanRepository planRepository;

    @Mock
    private FirmSubscriptionRepository subscriptionRepository;

    @Mock
    private AuditService auditService;

    @Spy
    private PlanMapper planMapper = new PlanMapper();

    @InjectMocks
    private PlanServiceImpl planService;

    @BeforeEach
    void stubSave() {
        lenient().when(planRepository.save(any(Plan.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void createRejectsDuplicateCode() {
        when(planRepository.existsByCode("STARTER")).thenReturn(true);

        DuplicateResourceException ex = assertThrows(DuplicateResourceException.class,
                () -> planService.create(createRequest("starter")));

        assertTrue(ex.getMessage().contains("STARTER"));
        verify(planRepository, never()).save(any());
    }

    @Test
    void createNormalisesCodeAndKeepsTheThreeLimits() {
        when(planRepository.existsByCode("STARTER")).thenReturn(false);

        PlanResponse response = planService.create(createRequest("starter"));

        assertEquals("STARTER", response.getCode());
        assertEquals(new BigDecimal("2499.00"), response.getMonthlyPrice());
        assertEquals(5, response.getMaxUsers().intValue());
        assertEquals(25, response.getMaxCases().intValue());
        assertEquals(5368709120L, response.getMaxStorageBytes().longValue());
        assertTrue(response.getIsActive());
        assertEquals("NPR", response.getCurrency());
    }

    @Test
    void updateReplacesLimitsAndClearsNullableFields() {
        Plan plan = existingPlan();
        when(planRepository.findById(plan.getId())).thenReturn(Optional.of(plan));

        UpdatePlanRequest request = new UpdatePlanRequest();
        request.setName("Professional");
        request.setMonthlyPrice(new BigDecimal("4999.00"));
        request.setYearlyPrice(null);
        request.setTagline(null);
        request.setMaxUsers(15);
        request.setMaxCases(100);
        request.setMaxStorageBytes(null);

        PlanResponse response = planService.update(plan.getId(), request);

        assertEquals("Professional", response.getName());
        assertNull(response.getYearlyPrice());
        assertNull(response.getTagline());
        assertEquals(15, response.getMaxUsers().intValue());
        assertEquals(100, response.getMaxCases().intValue());
        assertNull(response.getMaxStorageBytes(), "null means unlimited");
        assertEquals("STARTER", response.getCode(), "code must stay immutable");
    }

    @Test
    void setActiveTogglesTheFlagAndKeepsThePlan() {
        Plan plan = existingPlan();
        when(planRepository.findById(plan.getId())).thenReturn(Optional.of(plan));

        PlanResponse response = planService.setActive(plan.getId(), false);

        assertFalse(response.getIsActive());
        verify(planRepository, never()).delete(any());
    }

    @Test
    void deleteRemovesAnUnusedPlan() {
        Plan plan = existingPlan();
        when(planRepository.findById(plan.getId())).thenReturn(Optional.of(plan));
        when(subscriptionRepository.existsByPlanId(plan.getId())).thenReturn(false);

        planService.delete(plan.getId());

        verify(planRepository).delete(plan);
    }

    @Test
    void deleteRefusesAPlanAFirmIsSubscribedTo() {
        Plan plan = existingPlan();
        when(planRepository.findById(plan.getId())).thenReturn(Optional.of(plan));
        when(subscriptionRepository.existsByPlanId(plan.getId())).thenReturn(true);

        BusinessRuleException ex = assertThrows(BusinessRuleException.class,
                () -> planService.delete(plan.getId()));

        assertTrue(ex.getMessage().contains("in use"));
        verify(planRepository, never()).delete(any());
    }

    @Test
    void getPublicPlansReturnsOnlyWhatTheRepositoryExposes() {
        Plan starter = existingPlan();
        Plan enterprise = existingPlan();
        enterprise.setCode("ENTERPRISE");
        when(planRepository.findByActiveTrueAndIsPublicTrueOrderBySortOrderAscMonthlyPriceAsc())
                .thenReturn(List.of(starter, enterprise));

        List<PlanResponse> plans = planService.getPublicPlans();

        assertEquals(2, plans.size());
        assertEquals("STARTER", plans.get(0).getCode());
        assertEquals("ENTERPRISE", plans.get(1).getCode());
    }

    @Test
    void getByIdThrowsWhenMissing() {
        UUID missing = UUID.randomUUID();
        when(planRepository.findById(missing)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> planService.getById(missing));
    }

    private CreatePlanRequest createRequest(String code) {
        CreatePlanRequest request = new CreatePlanRequest();
        request.setCode(code);
        request.setName("Starter");
        request.setMonthlyPrice(new BigDecimal("2499.00"));
        request.setYearlyPrice(new BigDecimal("24990.00"));
        request.setMaxUsers(5);
        request.setMaxCases(25);
        request.setMaxStorageBytes(5368709120L);
        return request;
    }

    private Plan existingPlan() {
        Plan plan = Plan.builder()
                .code("STARTER")
                .name("Starter")
                .monthlyPrice(new BigDecimal("2499.00"))
                .yearlyPrice(new BigDecimal("24990.00"))
                .maxUsers(5)
                .maxCases(25)
                .sortOrder(10)
                .build();
        plan.setId(UUID.randomUUID());
        plan.setActive(true);
        return plan;
    }
}
