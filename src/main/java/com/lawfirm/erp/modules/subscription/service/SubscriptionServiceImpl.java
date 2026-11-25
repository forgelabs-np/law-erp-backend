package com.lawfirm.erp.modules.subscription.service;

import com.lawfirm.erp.common.enums.AuditAction;
import com.lawfirm.erp.common.enums.AuditEntity;
import com.lawfirm.erp.common.enums.FirmStatus;
import com.lawfirm.erp.common.exception.BusinessRuleException;
import com.lawfirm.erp.common.exception.ResourceNotFoundException;
import com.lawfirm.erp.common.service.SystemConfigService;
import com.lawfirm.erp.common.storage.StorageQuotaService;
import com.lawfirm.erp.firm.entity.Firm;
import com.lawfirm.erp.firm.repository.FirmRepository;
import com.lawfirm.erp.firm.service.FirmModuleService;
import com.lawfirm.erp.firm.service.FirmService;
import com.lawfirm.erp.modules.audit.service.AuditService;
import com.lawfirm.erp.modules.subscription.dto.request.ConvertSubscriptionRequest;
import com.lawfirm.erp.modules.subscription.dto.request.StartTrialRequest;
import com.lawfirm.erp.modules.subscription.dto.response.TrialResponse;
import com.lawfirm.erp.modules.subscription.entity.FirmSubscription;
import com.lawfirm.erp.modules.subscription.entity.Plan;
import com.lawfirm.erp.modules.subscription.entity.SubscriptionStatus;
import com.lawfirm.erp.modules.subscription.repository.FirmSubscriptionRepository;
import com.lawfirm.erp.modules.subscription.repository.PlanRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class SubscriptionServiceImpl implements SubscriptionService {

    private final FirmRepository firmRepository;
    private final PlanRepository planRepository;
    private final FirmSubscriptionRepository subscriptionRepository;
    private final FirmModuleService firmModuleService;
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
        subscription.snapshotFrom(plan);
        subscription.setStatus(SubscriptionStatus.TRIAL);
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
        subscription.snapshotFrom(plan);
        subscription.setStatus(SubscriptionStatus.ACTIVE);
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

    /**
     * Grants the firm everything a plan grants: every module it currently has, and its storage quota.
     * Modules are no longer a commercial dimension, so the plan never narrows the module set — a firm
     * that was sold a bigger plan keeps its modules and the Super Admin can still switch one off by hand.
     */
    private void applyEntitlements(Firm firm, Plan plan, boolean trial) {
        firmModuleService.enableAllForFirm(firm.getId(), trial);
        storageQuotaService.setQuota(firm.getId(), storageQuota(plan));
    }

    /** Null in the plan means unlimited; the quota service spells unlimited as 0, never the 5 GiB default. */
    private static long storageQuota(Plan plan) {
        return plan.getMaxStorageBytes() == null ? StorageQuotaService.UNLIMITED : plan.getMaxStorageBytes();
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
                .planName(subscription.getPlan() == null ? null : subscription.getPlan().getName())
                .status(subscription.getStatus())
                .trialDays(subscription.getTrialDays())
                .trialStartedAt(subscription.getTrialStartedAt())
                .trialEndsAt(trialEndsAt)
                .graceEndsAt(graceEndsAt)
                .endsAt(subscription.getEndsAt())
                .daysRemaining(daysRemaining)
                // Snapshotted at sale time: a later plan edit must not move an existing firm's limits.
                .maxUsers(subscription.getMaxUsers())
                .maxCases(subscription.getMaxCases())
                .maxStorageBytes(subscription.getMaxStorageBytes())
                .currency(subscription.getCurrency())
                .monthlyPrice(subscription.getMonthlyPrice())
                .yearlyPrice(subscription.getYearlyPrice())
                .build();
    }
}
