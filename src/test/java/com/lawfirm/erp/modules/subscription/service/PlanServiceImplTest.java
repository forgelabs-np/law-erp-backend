package com.lawfirm.erp.modules.subscription.service;

import com.lawfirm.erp.common.exception.DuplicateResourceException;
import com.lawfirm.erp.common.exception.ResourceNotFoundException;
import com.lawfirm.erp.modules.audit.service.AuditService;
import com.lawfirm.erp.modules.subscription.dto.request.CreatePlanRequest;
import com.lawfirm.erp.modules.subscription.dto.request.UpdatePlanRequest;
import com.lawfirm.erp.modules.subscription.dto.response.PlanResponse;
import com.lawfirm.erp.modules.subscription.entity.Plan;
import com.lawfirm.erp.modules.subscription.entity.PlanModule;
import com.lawfirm.erp.modules.subscription.mapper.PlanMapper;
import com.lawfirm.erp.modules.subscription.repository.PlanRepository;
import com.lawfirm.erp.rbac.entity.Module;
import com.lawfirm.erp.rbac.repository.ModuleRepository;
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
    private ModuleRepository moduleRepository;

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
                () -> planService.create(createRequest("starter", List.of())));

        assertTrue(ex.getMessage().contains("STARTER"));
        verify(planRepository, never()).save(any());
    }

    @Test
    void createNormalisesCodeAndAttachesModules() {
        when(planRepository.existsByCode("STARTER")).thenReturn(false);
        Module module = module("CASE_MANAGEMENT", "Case Management", 1);
        when(moduleRepository.findById(module.getId())).thenReturn(Optional.of(module));

        PlanResponse response = planService.create(createRequest("starter", List.of(module.getId())));

        assertEquals("STARTER", response.getCode());
        assertEquals(new BigDecimal("2499.00"), response.getMonthlyPrice());
        assertEquals(5, response.getMaxUsers().intValue());
        assertEquals(1, response.getModules().size());
        assertEquals("CASE_MANAGEMENT", response.getModules().get(0).getModuleCode());
        assertTrue(response.getIsActive());
        assertEquals("NPR", response.getCurrency());
    }

    @Test
    void createRejectsUnknownModuleId() {
        UUID unknown = UUID.randomUUID();
        when(planRepository.existsByCode("STARTER")).thenReturn(false);
        when(moduleRepository.findById(unknown)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class,
                () -> planService.create(createRequest("STARTER", List.of(unknown))));

        verify(planRepository, never()).save(any());
    }

    @Test
    void updateReplacesModulesAndClearsNullableFields() {
        Module oldModule = module("CALENDAR", "Calendar", 5);
        Module newModule = module("BILLING", "Billing", 4);

        Plan plan = existingPlan();
        plan.getModules().add(PlanModule.builder().plan(plan).module(oldModule).build());

        when(planRepository.findById(plan.getId())).thenReturn(Optional.of(plan));
        when(moduleRepository.findById(newModule.getId())).thenReturn(Optional.of(newModule));

        UpdatePlanRequest request = new UpdatePlanRequest();
        request.setName("Professional");
        request.setMonthlyPrice(new BigDecimal("4999.00"));
        request.setYearlyPrice(null);
        request.setTagline(null);
        request.setMaxUsers(15);
        request.setModuleIds(List.of(newModule.getId()));

        PlanResponse response = planService.update(plan.getId(), request);

        assertEquals("Professional", response.getName());
        assertNull(response.getYearlyPrice());
        assertNull(response.getTagline());
        assertEquals(1, response.getModules().size());
        assertEquals("BILLING", response.getModules().get(0).getModuleCode());
        assertEquals("STARTER", response.getCode(), "code must stay immutable");
    }

    @Test
    void updateWithoutModuleIdsKeepsExistingModules() {
        Module module = module("CALENDAR", "Calendar", 5);
        Plan plan = existingPlan();
        plan.getModules().add(PlanModule.builder().plan(plan).module(module).build());

        when(planRepository.findById(plan.getId())).thenReturn(Optional.of(plan));

        UpdatePlanRequest request = new UpdatePlanRequest();
        request.setName("Starter");
        request.setMonthlyPrice(new BigDecimal("2299.00"));

        PlanResponse response = planService.update(plan.getId(), request);

        assertEquals(1, response.getModules().size());
        assertEquals("CALENDAR", response.getModules().get(0).getModuleCode());
        verify(moduleRepository, never()).findById(any());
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
    void deleteRemovesThePlan() {
        Plan plan = existingPlan();
        when(planRepository.findById(plan.getId())).thenReturn(Optional.of(plan));

        planService.delete(plan.getId());

        verify(planRepository).delete(plan);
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

    private CreatePlanRequest createRequest(String code, List<UUID> moduleIds) {
        CreatePlanRequest request = new CreatePlanRequest();
        request.setCode(code);
        request.setName("Starter");
        request.setMonthlyPrice(new BigDecimal("2499.00"));
        request.setYearlyPrice(new BigDecimal("24990.00"));
        request.setMaxUsers(5);
        request.setMaxStorageBytes(5368709120L);
        request.setModuleIds(moduleIds);
        return request;
    }

    private Plan existingPlan() {
        Plan plan = Plan.builder()
                .code("STARTER")
                .name("Starter")
                .monthlyPrice(new BigDecimal("2499.00"))
                .yearlyPrice(new BigDecimal("24990.00"))
                .maxUsers(5)
                .sortOrder(10)
                .build();
        plan.setId(UUID.randomUUID());
        plan.setActive(true);
        return plan;
    }

    private Module module(String code, String name, int displayOrder) {
        Module module = new Module();
        module.setId(UUID.randomUUID());
        module.setCode(code);
        module.setName(name);
        module.setDisplayOrder(displayOrder);
        module.setActive(true);
        return module;
    }
}
