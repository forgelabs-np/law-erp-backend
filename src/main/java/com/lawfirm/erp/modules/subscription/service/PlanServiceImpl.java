package com.lawfirm.erp.modules.subscription.service;

import com.lawfirm.erp.common.enums.AuditAction;
import com.lawfirm.erp.common.enums.AuditEntity;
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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class PlanServiceImpl implements PlanService {

    private final PlanRepository planRepository;
    private final ModuleRepository moduleRepository;
    private final PlanMapper planMapper;
    private final AuditService auditService;

    @Override
    public PlanResponse create(CreatePlanRequest request) {
        String code = normalizeCode(request.getCode());
        if (planRepository.existsByCode(code)) {
            throw new DuplicateResourceException("A plan with code '" + code + "' already exists");
        }

        Plan plan = Plan.builder()
                .code(code)
                .name(request.getName().trim())
                .tagline(request.getTagline())
                .description(request.getDescription())
                .monthlyPrice(request.getMonthlyPrice())
                .yearlyPrice(request.getYearlyPrice())
                .currency(currencyOrDefault(request.getCurrency()))
                .vatIncluded(Boolean.TRUE.equals(request.getVatIncluded()))
                .maxUsers(request.getMaxUsers())
                .maxStorageBytes(request.getMaxStorageBytes())
                .badge(request.getBadge())
                .sortOrder(request.getSortOrder() != null ? request.getSortOrder() : 0)
                .isPublic(request.getIsPublic() == null || request.getIsPublic())
                .build();

        plan.setActive(request.getIsActive() == null || request.getIsActive());
        attachModules(plan, request.getModuleIds());

        Plan saved = planRepository.save(plan);
        log.info("Plan created: {} ({} modules)", saved.getCode(), saved.getModules().size());

        auditService.log(AuditAction.PLAN_CREATED, AuditEntity.PLAN, saved.getId(),
                "Created plan: " + saved.getCode() + " at " + saved.getMonthlyPrice() + " " + saved.getCurrency()
                        + "/month with " + saved.getModules().size() + " module(s)");

        return planMapper.toResponse(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public List<PlanResponse> getAll() {
        return planMapper.toResponses(planRepository.findAllByOrderBySortOrderAscMonthlyPriceAsc());
    }

    @Override
    @Transactional(readOnly = true)
    public PlanResponse getById(UUID planId) {
        return planMapper.toResponse(findPlan(planId));
    }

    @Override
    public PlanResponse update(UUID planId, UpdatePlanRequest request) {
        Plan plan = findPlan(planId);

        plan.setName(request.getName().trim());
        plan.setTagline(request.getTagline());
        plan.setDescription(request.getDescription());
        plan.setMonthlyPrice(request.getMonthlyPrice());
        plan.setYearlyPrice(request.getYearlyPrice());
        if (request.getCurrency() != null) {
            plan.setCurrency(currencyOrDefault(request.getCurrency()));
        }
        if (request.getVatIncluded() != null) {
            plan.setVatIncluded(request.getVatIncluded());
        }
        plan.setMaxUsers(request.getMaxUsers());
        plan.setMaxStorageBytes(request.getMaxStorageBytes());
        plan.setBadge(request.getBadge());
        if (request.getSortOrder() != null) {
            plan.setSortOrder(request.getSortOrder());
        }
        if (request.getIsPublic() != null) {
            plan.setIsPublic(request.getIsPublic());
        }
        if (request.getIsActive() != null) {
            plan.setActive(request.getIsActive());
        }

        // Null moduleIds means "leave the module set alone" — a price edit must not wipe entitlements.
        if (request.getModuleIds() != null) {
            replaceModules(plan, request.getModuleIds());
        }

        Plan saved = planRepository.save(plan);
        log.info("Plan updated: {} ({} modules)", saved.getCode(), saved.getModules().size());

        auditService.log(AuditAction.PLAN_UPDATED, AuditEntity.PLAN, saved.getId(),
                "Updated plan: " + saved.getCode() + " — " + saved.getMonthlyPrice() + " "
                        + saved.getCurrency() + "/month, " + describeLimits(saved)
                        + ", " + saved.getModules().size() + " module(s)");

        return planMapper.toResponse(saved);
    }

    @Override
    public PlanResponse setActive(UUID planId, boolean active) {
        Plan plan = findPlan(planId);
        plan.setActive(active);
        Plan saved = planRepository.save(plan);

        auditService.log(active ? AuditAction.PLAN_ACTIVATED : AuditAction.PLAN_DEACTIVATED,
                AuditEntity.PLAN, saved.getId(),
                (active ? "Activated" : "Deactivated") + " plan: " + saved.getCode());

        return planMapper.toResponse(saved);
    }

    @Override
    public void delete(UUID planId) {
        Plan plan = findPlan(planId);
        String code = plan.getCode();

        // Children are removed by orphanRemoval, but delete them explicitly so the intent is obvious
        // to anyone reading the SQL log.
        plan.getModules().clear();
        planRepository.delete(plan);

        log.info("Plan deleted: {}", code);
        auditService.log(AuditAction.PLAN_DELETED, AuditEntity.PLAN, planId, "Deleted plan: " + code);
    }

    @Override
    @Transactional(readOnly = true)
    public List<PlanResponse> getPublicPlans() {
        return planMapper.toResponses(
                planRepository.findByActiveTrueAndIsPublicTrueOrderBySortOrderAscMonthlyPriceAsc());
    }

    private Plan findPlan(UUID planId) {
        return planRepository.findById(planId)
                .orElseThrow(() -> new ResourceNotFoundException("Plan not found"));
    }

    private void attachModules(Plan plan, List<UUID> moduleIds) {
        for (Module module : resolveModules(moduleIds)) {
            plan.getModules().add(PlanModule.builder().plan(plan).module(module).build());
        }
    }

    private void replaceModules(Plan plan, List<UUID> moduleIds) {
        List<Module> modules = resolveModules(moduleIds);
        plan.getModules().clear();
        for (Module module : modules) {
            plan.getModules().add(PlanModule.builder().plan(plan).module(module).build());
        }
    }

    /**
     * Rejects unknown module ids instead of silently dropping them — a plan that quietly ships with
     * fewer modules than the admin ticked is far worse than a 404.
     */
    private List<Module> resolveModules(List<UUID> moduleIds) {
        if (moduleIds == null || moduleIds.isEmpty()) {
            return List.of();
        }

        List<Module> resolved = new ArrayList<>();
        for (UUID moduleId : new LinkedHashSet<>(moduleIds)) {
            Module module = moduleRepository.findById(moduleId)
                    .orElseThrow(() -> new ResourceNotFoundException("Module not found: " + moduleId));
            resolved.add(module);
        }
        return resolved;
    }

    private String normalizeCode(String code) {
        return code == null ? null : code.trim().toUpperCase();
    }

    private String currencyOrDefault(String currency) {
        return currency == null || currency.isBlank() ? "NPR" : currency.trim().toUpperCase();
    }

    private String describeLimits(Plan plan) {
        String users = plan.getMaxUsers() == null ? "unlimited users" : plan.getMaxUsers() + " users";
        String storage = plan.getMaxStorageBytes() == null
                ? "unlimited storage"
                : (plan.getMaxStorageBytes() / (1024L * 1024L * 1024L)) + " GB";
        return users + ", " + storage;
    }
}
