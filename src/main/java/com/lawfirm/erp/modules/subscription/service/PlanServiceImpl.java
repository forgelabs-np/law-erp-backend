package com.lawfirm.erp.modules.subscription.service;

import com.lawfirm.erp.common.enums.AuditAction;
import com.lawfirm.erp.common.enums.AuditEntity;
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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class PlanServiceImpl implements PlanService {

    private final PlanRepository planRepository;
    private final FirmSubscriptionRepository subscriptionRepository;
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
                .maxCases(request.getMaxCases())
                .maxStorageBytes(request.getMaxStorageBytes())
                .badge(request.getBadge())
                .sortOrder(request.getSortOrder() != null ? request.getSortOrder() : 0)
                .isPublic(request.getIsPublic() == null || request.getIsPublic())
                .build();

        plan.setActive(request.getIsActive() == null || request.getIsActive());

        Plan saved = planRepository.save(plan);
        log.info("Plan created: {} ({})", saved.getCode(), describeLimits(saved));

        auditService.log(AuditAction.PLAN_CREATED, AuditEntity.PLAN, saved.getId(),
                "Created plan: " + saved.getCode() + " at " + saved.getMonthlyPrice() + " " + saved.getCurrency()
                        + "/month with " + describeLimits(saved));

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
        plan.setMaxCases(request.getMaxCases());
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

        Plan saved = planRepository.save(plan);
        log.info("Plan updated: {} ({})", saved.getCode(), describeLimits(saved));

        auditService.log(AuditAction.PLAN_UPDATED, AuditEntity.PLAN, saved.getId(),
                "Updated plan: " + saved.getCode() + " — " + saved.getMonthlyPrice() + " "
                        + saved.getCurrency() + "/month, " + describeLimits(saved));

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

        // The FK would refuse this anyway; a clear 400 beats a 500 that leaks a constraint name.
        if (subscriptionRepository.existsByPlanId(planId)) {
            throw new BusinessRuleException("Plan '" + code
                    + "' is in use by at least one firm — deactivate it instead of deleting it");
        }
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

    private String normalizeCode(String code) {
        return code == null ? null : code.trim().toUpperCase();
    }

    private String currencyOrDefault(String currency) {
        return currency == null || currency.isBlank() ? "NPR" : currency.trim().toUpperCase();
    }

    private String describeLimits(Plan plan) {
        String users = plan.getMaxUsers() == null ? "unlimited users" : plan.getMaxUsers() + " users";
        String cases = plan.getMaxCases() == null ? "unlimited cases" : plan.getMaxCases() + " cases";
        String storage = plan.getMaxStorageBytes() == null
                ? "unlimited storage"
                : (plan.getMaxStorageBytes() / (1024L * 1024L * 1024L)) + " GB";
        return users + ", " + cases + ", " + storage;
    }
}
