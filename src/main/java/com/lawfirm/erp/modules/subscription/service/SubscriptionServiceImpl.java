package com.lawfirm.erp.modules.subscription.service;

import com.lawfirm.erp.common.enums.AuditAction;
import com.lawfirm.erp.common.enums.AuditEntity;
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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class SubscriptionServiceImpl implements SubscriptionService {

    private final FirmRepository firmRepository;
    private final PlanRepository planRepository;
    private final FirmSubscriptionRepository subscriptionRepository;
    private final FirmModuleRepository firmModuleRepository;
    private final StorageQuotaService storageQuotaService;
    private final SystemConfigService systemConfigService;
    private final FirmService firmService;
    private final AuditService auditService;

    @Override
    public TrialResponse startTrial(UUID firmId, StartTrialRequest request) {
        Firm firm = requireFirm(firmId);
        FirmSubscription existing = subscriptionRepository.findByFirmId(firmId).orElse(null);
        if (existing != null && (existing.getStatus() == SubscriptionStatus.TRIAL
                || existing.getStatus() == SubscriptionStatus.ACTIVE)) {
            throw new BusinessRuleException(
                    "Firm already has an ongoing trial or subscription; extend it instead");
        }

        int days = resolveTrialDays(request.getDays());
        String planCode = request.getPlanCode() == null || request.getPlanCode().isBlank()
                ? systemConfigService.trialPlanCode()
                : request.getPlanCode();
        Plan plan = resolvePlan(planCode);

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime trialEndsAt = now.plusDays(days);

        FirmSubscription subscription = existing != null
                ? existing
                : FirmSubscription.builder().firm(firm).build();
        subscription.setPlan(plan);
        subscription.setPlanCode(plan.getCode());
        subscription.setStatus(SubscriptionStatus.TRIAL);
        subscription.setCurrency(plan.getCurrency());
        subscription.setMonthlyPrice(plan.getMonthlyPrice());
        subscription.setYearlyPrice(plan.getYearlyPrice());
        subscription.setTrialDays(days);
        subscription.setTrialStartedAt(now);
        subscription.setTrialEndsAt(trialEndsAt);
        subscription.setStartedAt(now);
        subscription.setEndsAt(null);
        subscription.setCancelledAt(null);
        subscriptionRepository.save(subscription);

        applyEntitlements(firm, plan, true);

        firm.setStatus(FirmStatus.TRIAL);
        firm.setIsTrial(true);
        firm.setTrialDays(days);
        firm.setTrialStartedAt(now);
        firm.setTrialExpiresAt(trialEndsAt.plusDays(systemConfigService.trialGraceDays()));
        firmRepository.save(firm);

        log.info("Trial started for firm {} on plan {} for {} day(s)",
                firm.getLawFirmCode(), plan.getCode(), days);
        auditService.log(AuditAction.TRIAL_STARTED, AuditEntity.SUBSCRIPTION, subscription.getId(),
                "Trial started: " + firm.getLawFirmCode() + " on " + plan.getCode()
                        + " for " + days + " day(s)");

        return toResponse(firm, subscription);
    }

    @Override
    @Transactional(readOnly = true)
    public TrialResponse getTrial(UUID firmId) {
        Firm firm = requireFirm(firmId);
        FirmSubscription subscription = subscriptionRepository.findByFirmId(firmId)
                .orElseThrow(() -> new ResourceNotFoundException("No trial or subscription for this firm"));
        return toResponse(firm, subscription);
    }

    @Override
    public void extendTrial(UUID firmId, int additionalDays) {
        firmService.extendTrial(firmId, additionalDays);
        subscriptionRepository.findByFirmId(firmId).ifPresent(subscription -> {
            boolean running = subscription.getStatus() == SubscriptionStatus.TRIAL
                    && subscription.getTrialEndsAt() != null
                    && subscription.getTrialEndsAt().isAfter(LocalDateTime.now());
            LocalDateTime base = running ? subscription.getTrialEndsAt() : LocalDateTime.now();
            subscription.setTrialEndsAt(base.plusDays(additionalDays));
            subscription.setTrialDays((subscription.getTrialDays() == null ? 0 : subscription.getTrialDays())
                    + additionalDays);
            if (subscription.getStatus() == SubscriptionStatus.EXPIRED) {
                subscription.setStatus(SubscriptionStatus.TRIAL);
            }
            subscriptionRepository.save(subscription);
        });
    }

    @Override
    public TrialResponse convert(UUID firmId, ConvertSubscriptionRequest request) {
        Firm firm = requireFirm(firmId);
        FirmSubscription subscription = subscriptionRepository.findByFirmId(firmId)
                .orElseThrow(() -> new ResourceNotFoundException("No trial or subscription for this firm"));
        Plan plan = resolvePlan(request.getPlanCode());
        boolean yearly = isYearly(request.getBillingCycle());

        LocalDateTime now = LocalDateTime.now();
        subscription.setPlan(plan);
        subscription.setPlanCode(plan.getCode());
        subscription.setStatus(SubscriptionStatus.ACTIVE);
        subscription.setCurrency(plan.getCurrency());
        subscription.setMonthlyPrice(plan.getMonthlyPrice());
        subscription.setYearlyPrice(plan.getYearlyPrice());
        subscription.setStartedAt(now);
        subscription.setEndsAt(yearly ? now.plusYears(1) : now.plusMonths(1));
        subscription.setCancelledAt(null);
        subscriptionRepository.save(subscription);

        applyEntitlements(firm, plan, false);

        firm.setStatus(FirmStatus.ACTIVE);
        firm.setIsTrial(false);
        firm.setTrialExpiresAt(null);
        firmRepository.save(firm);

        log.info("Subscription activated for firm {} on plan {} ({})",
                firm.getLawFirmCode(), plan.getCode(), yearly ? "YEARLY" : "MONTHLY");
        auditService.log(AuditAction.SUBSCRIPTION_ACTIVATED, AuditEntity.SUBSCRIPTION, subscription.getId(),
                "Subscription activated: " + firm.getLawFirmCode() + " on " + plan.getCode()
                        + " (" + (yearly ? "YEARLY" : "MONTHLY") + ")");

        return toResponse(firm, subscription);
    }

    private void applyEntitlements(Firm firm, Plan plan, boolean trial) {
        LocalDateTime now = LocalDateTime.now();

        Map<UUID, FirmModule> existing = new HashMap<>();
        for (FirmModule row : firmModuleRepository.findByFirmId(firm.getId())) {
            existing.put(row.getModule().getId(), row);
        }

        Map<UUID, Module> included = new LinkedHashMap<>();
        for (PlanModule planModule : plan.getModules()) {
            collectSubtree(planModule.getModule(), included);
        }

        for (Module module : included.values()) {
            FirmModule row = existing.get(module.getId());
            if (row == null) {
                row = FirmModule.builder()
                        .firm(firm)
                        .module(module)
                        .isEnabled(true)
                        .enabledAt(now)
                        .isTrial(trial)
                        .build();
            } else {
                if (!Boolean.TRUE.equals(row.getIsEnabled())) {
                    row.setEnabledAt(now);
                }
                row.setIsEnabled(true);
                row.setIsTrial(trial);
                row.setExpiresAt(null);
            }
            firmModuleRepository.save(row);
        }

        for (FirmModule row : existing.values()) {
            if (!included.containsKey(row.getModule().getId())
                    && Boolean.TRUE.equals(row.getIsEnabled())) {
                row.setIsEnabled(false);
                row.setExpiresAt(null);
                firmModuleRepository.save(row);
            }
        }

        long quota = plan.getMaxStorageBytes() == null ? StorageQuotaService.UNLIMITED : plan.getMaxStorageBytes();
        storageQuotaService.setQuota(firm.getId(), quota);
    }

    private void collectSubtree(Module module, Map<UUID, Module> collected) {
        if (module == null || collected.containsKey(module.getId())) {
            return;
        }
        collected.put(module.getId(), module);
        if (module.getSubModules() != null) {
            for (Module child : module.getSubModules()) {
                collectSubtree(child, collected);
            }
        }
    }

    private int resolveTrialDays(Integer requested) {
        int days = requested != null ? requested : systemConfigService.trialDefaultDays();
        int min = systemConfigService.trialMinDays();
        int max = systemConfigService.trialMaxDays();
        if (days < min || days > max) {
            throw new BusinessRuleException(
                    "Trial length must be between " + min + " and " + max + " days");
        }
        return days;
    }

    private Plan resolvePlan(String planCode) {
        if (planCode == null || planCode.isBlank()) {
            throw new BusinessRuleException("A plan code is required");
        }
        Plan plan = planRepository.findByCode(planCode.trim().toUpperCase())
                .orElseThrow(() -> new ResourceNotFoundException("Plan not found: " + planCode));
        if (!plan.isActive()) {
            throw new BusinessRuleException("Plan '" + plan.getCode() + "' is not active");
        }
        return plan;
    }

    private boolean isYearly(String billingCycle) {
        if (billingCycle == null || billingCycle.isBlank()) {
            return false;
        }
        if (!billingCycle.equalsIgnoreCase("MONTHLY") && !billingCycle.equalsIgnoreCase("YEARLY")) {
            throw new BusinessRuleException("billingCycle must be MONTHLY or YEARLY");
        }
        return billingCycle.equalsIgnoreCase("YEARLY");
    }

    private Firm requireFirm(UUID firmId) {
        return firmRepository.findById(firmId)
                .orElseThrow(() -> new ResourceNotFoundException("Firm not found"));
    }

    private TrialResponse toResponse(Firm firm, FirmSubscription subscription) {
        Plan plan = subscription.getPlan();
        LocalDateTime trialEndsAt = subscription.getTrialEndsAt();
        LocalDateTime graceEndsAt = trialEndsAt == null
                ? null
                : trialEndsAt.plusDays(systemConfigService.trialGraceDays());
        long daysRemaining = trialEndsAt == null
                ? 0
                : Math.max(0, ChronoUnit.DAYS.between(LocalDateTime.now(), trialEndsAt));

        return TrialResponse.builder()
                .firmId(firm.getId())
                .planCode(subscription.getPlanCode())
                .planName(plan == null ? null : plan.getName())
                .status(subscription.getStatus())
                .trialDays(subscription.getTrialDays())
                .trialStartedAt(subscription.getTrialStartedAt())
                .trialEndsAt(trialEndsAt)
                .graceEndsAt(graceEndsAt)
                .endsAt(subscription.getEndsAt())
                .daysRemaining(daysRemaining)
                .maxUsers(plan == null ? null : plan.getMaxUsers())
                .maxStorageBytes(plan == null ? null : plan.getMaxStorageBytes())
                .currency(subscription.getCurrency())
                .monthlyPrice(subscription.getMonthlyPrice())
                .yearlyPrice(subscription.getYearlyPrice())
                .build();
    }
}
