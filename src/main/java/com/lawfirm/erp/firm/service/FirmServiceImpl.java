package com.lawfirm.erp.firm.service;

import com.lawfirm.erp.common.constant.RoleCode;
import com.lawfirm.erp.common.service.SystemConfigService;
import com.lawfirm.erp.common.storage.StorageQuotaService;
import com.lawfirm.erp.modules.audit.service.AuditService;
import com.lawfirm.erp.modules.subscription.entity.FirmSubscription;
import com.lawfirm.erp.modules.subscription.entity.Plan;
import com.lawfirm.erp.modules.subscription.entity.SubscriptionStatus;
import com.lawfirm.erp.modules.subscription.repository.FirmSubscriptionRepository;
import com.lawfirm.erp.modules.subscription.repository.PlanRepository;
import com.lawfirm.erp.modules.email.service.EmailService;
import com.lawfirm.erp.common.enums.AuditAction;
import com.lawfirm.erp.common.enums.AuditEntity;
import com.lawfirm.erp.common.enums.FirmStatus;
import com.lawfirm.erp.common.enums.UserType;
import com.lawfirm.erp.common.exception.BusinessRuleException;
import com.lawfirm.erp.common.exception.DuplicateResourceException;
import com.lawfirm.erp.common.exception.ResourceNotFoundException;
import com.lawfirm.erp.common.repository.UserRepository;
import com.lawfirm.erp.dto.firm.request.CreateFirmRequest;
import com.lawfirm.erp.dto.firm.request.UpdateFirmRequest;
import com.lawfirm.erp.dto.firm.response.FirmCreationResponse;
import com.lawfirm.erp.dto.firm.response.FirmListResponse;
import com.lawfirm.erp.entity.User;
import com.lawfirm.erp.firm.entity.Firm;
import com.lawfirm.erp.firm.repository.FirmRepository;
import com.lawfirm.erp.rbac.entity.Role;
import com.lawfirm.erp.rbac.entity.RolePermission;
import com.lawfirm.erp.rbac.entity.UserRole;
import com.lawfirm.erp.rbac.repository.RoleRepository;
import com.lawfirm.erp.rbac.repository.UserRoleRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class FirmServiceImpl implements FirmService {

    private final FirmRepository firmRepository;
    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final UserRoleRepository userRoleRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;
    private final EmailService emailService;
    private final SystemConfigService systemConfigService;
    private final PlanRepository planRepository;
    private final FirmSubscriptionRepository subscriptionRepository;
    private final FirmModuleService firmModuleService;
    private final StorageQuotaService storageQuotaService;

    @Transactional
    public FirmCreationResponse createFirm(CreateFirmRequest request) {

        String firmCode = request.getLawFirmCode().toUpperCase().trim();
        if (firmRepository.existsByLawFirmCode(firmCode)) {
            throw new DuplicateResourceException("Firm code '" + firmCode + "' already exists");
        }
        if (userRepository.existsByUsernameAndFirmId(request.getAdminUsername(), null)) {
            throw new DuplicateResourceException("Admin username already exists");
        }
        if (userRepository.existsByEmailAndFirmId(request.getAdminEmail(), null)) {
            throw new DuplicateResourceException("Admin email already exists");
        }
        if (userRepository.existsByMobileNoAndFirmId(request.getAdminMobileNo(), null)) {
            throw new DuplicateResourceException("Admin mobile number already exists");
        }

        boolean isTrial = Boolean.TRUE.equals(request.getIsTrial());
        Plan plan = resolvePlanForNewFirm(request.getPlanCode(), isTrial);
        boolean yearly = isYearlyBilling(request.getBillingCycle());
        int trialDays = isTrial ? resolveTrialDays(request.getTrialDays()) : 0;
        LocalDateTime now = LocalDateTime.now();

        Firm firm = Firm.builder()
                .lawFirmCode(firmCode)
                .name(request.getName())
                .firmType(request.getFirmType())
                .status(isTrial ? FirmStatus.TRIAL : FirmStatus.ACTIVE)
                .email(request.getEmail())
                .phone(request.getPhone())
                .address(request.getAddress())
                .jurisdiction(request.getJurisdiction())
                .isTrial(isTrial)
                .build();

        if (isTrial) {
            firm.setTrialDays(trialDays);
            firm.setTrialStartedAt(now);
            // Same grace window as POST /firms/{id}/trial, so both entry points agree on expiry.
            firm.setTrialExpiresAt(now.plusDays(trialDays).plusDays(systemConfigService.trialGraceDays()));
        }
        firm = firmRepository.save(firm);
        log.info("Firm created: {}", firm.getLawFirmCode());

        if (plan != null) {
            FirmSubscription subscription = FirmSubscription.builder()
                    .firm(firm)
                    .status(isTrial ? SubscriptionStatus.TRIAL : SubscriptionStatus.ACTIVE)
                    .startedAt(now)
                    .endsAt(isTrial ? null : (yearly ? now.plusYears(1) : now.plusMonths(1)))
                    .trialDays(isTrial ? trialDays : null)
                    .trialStartedAt(isTrial ? now : null)
                    .trialEndsAt(isTrial ? now.plusDays(trialDays) : null)
                    .build();
            subscription.snapshotFrom(plan);
            subscriptionRepository.save(subscription);

            // Every plan grants every module; the plan only decides limits and quota.
            firmModuleService.enableAllForFirm(firm.getId(), isTrial);
            storageQuotaService.setQuota(firm.getId(), plan.getMaxStorageBytes() == null
                    ? StorageQuotaService.UNLIMITED
                    : plan.getMaxStorageBytes());
        }

        // FIX: previously FIRM_ADMIN was skipped here, then looked up below -> 404
        cloneSystemRolesForFirm(firm);

        Role firmScopedAdminRole = roleRepository
                .findByFirmIdAndRoleCode(firm.getId(), "FIRM_ADMIN")
                .orElseThrow(() -> new BusinessRuleException(
                        "Firm-scoped " + RoleCode.FIRM_ADMIN + " role not found after cloning — check DataInitializer seeded " + RoleCode.FIRM_ADMIN + " system role"));

        boolean adminMfaRequired = systemConfigService.isMfaEnabled()
                && systemConfigService.mfaRequiredRoleCodes().contains(RoleCode.FIRM_ADMIN);

        User admin = User.builder()
                .username(request.getAdminUsername())
                .email(request.getAdminEmail())
                .mobileNo(request.getAdminMobileNo())
                .password(passwordEncoder.encode(request.getAdminPassword()))
                .fullName(request.getAdminFullName())
                .firm(firm)
                .role(firmScopedAdminRole)
                .userType(UserType.FIRM)
                .isEmailVerified(true)
                .isMobileVerified(true)
                .isBlocked(false)
                .loginAttempts(0)
                .mustChangePassword(true)
                .mfaEnabled(adminMfaRequired)
                .build();
        admin.setActive(true);
        admin = userRepository.save(admin);

        UserRole userRole = UserRole.builder()
                .user(admin)
                .role(firmScopedAdminRole)
                .build();
        userRoleRepository.save(userRole);

        log.info("Firm '{}' created with admin '{}'", firm.getLawFirmCode(), admin.getUsername());

        emailService.sendWelcomeFirmAdmin(
                firm.getId(),
                admin.getId(),
                admin.getEmail(),
                admin.getFullName(),
                admin.getUsername(),
                request.getAdminPassword(),
                firm.getName(),
                firm.getLawFirmCode()
        );

        auditService.logExplicit(
                null,
                admin.getId(),
                "S",
                AuditAction.FIRM_CREATED,
                AuditEntity.FIRM,
                firm.getId(),
                "Firm created: " + firm.getLawFirmCode() + " (" + firm.getName() + ")",
                null
        );
        auditService.logExplicit(
                firm.getId(),
                admin.getId(),
                "S",
                AuditAction.USER_CREATED,
                AuditEntity.USER,
                admin.getId(),
                "Firm Admin created: " + admin.getUsername() + " for firm: " + firm.getLawFirmCode(),
                null
        );

        return FirmCreationResponse.builder()
                .firmId(firm.getId())
                .lawFirmCode(firm.getLawFirmCode())
                .firmName(firm.getName())
                .adminUserId(admin.getId())
                .adminUsername(admin.getUsername())
                .message("Firm created successfully. Share lawFirmCode and credentials with admin.")
                .build();
    }

    @Override
    public List<FirmListResponse> getAllFirms() {
        return firmRepository.findAll().stream()
                .map(this::toListResponse)
                .collect(Collectors.toList());
    }

    @Override
    @Transactional
    public FirmListResponse updateFirm(UUID firmId, UpdateFirmRequest request) {
        Firm firm = firmRepository.findById(firmId)
                .orElseThrow(() -> new ResourceNotFoundException("Firm not found"));

        User admin = primaryFirmAdmin(firmId);
        rejectImmutableChanges(firm, admin, request);

        if (hasText(request.getName())) firm.setName(request.getName().trim());
        if (request.getFirmType() != null) firm.setFirmType(request.getFirmType());
        if (request.getEmail() != null) firm.setEmail(trimToNull(request.getEmail()));
        if (request.getPhone() != null) firm.setPhone(trimToNull(request.getPhone()));
        if (request.getAddress() != null) firm.setAddress(trimToNull(request.getAddress()));
        if (request.getJurisdiction() != null) firm.setJurisdiction(trimToNull(request.getJurisdiction()));
        if (request.getLogoUrl() != null) firm.setLogoUrl(trimToNull(request.getLogoUrl()));
        firmRepository.save(firm);

        applyAdminDetails(firm, admin, request);

        auditService.logExplicit(
                firm.getId(),
                admin != null ? admin.getId() : null,
                "S",
                AuditAction.FIRM_UPDATED,
                AuditEntity.FIRM,
                firm.getId(),
                "Firm updated: " + firm.getLawFirmCode() + " (" + firm.getName() + ")",
                null
        );
        log.info("Firm {} updated", firm.getLawFirmCode());

        return toListResponse(firm);
    }

    private void rejectImmutableChanges(Firm firm, User admin, UpdateFirmRequest request) {
        if (hasText(request.getLawFirmCode())
                && !firm.getLawFirmCode().equalsIgnoreCase(request.getLawFirmCode().trim())) {
            throw new BusinessRuleException(
                    "Law firm code cannot be changed after creation (current: " + firm.getLawFirmCode() + ")");
        }
        if (hasText(request.getAdminUsername()) && admin != null
                && !admin.getUsername().equalsIgnoreCase(request.getAdminUsername().trim())) {
            throw new BusinessRuleException(
                    "Firm admin username cannot be changed after creation (current: " + admin.getUsername() + ")");
        }
        if (hasText(request.getAdminPassword())) {
            throw new BusinessRuleException(
                    "The firm admin password cannot be changed here — use "
                            + "POST /api/v1/super-admin/users/{userId}/reset-password");
        }
    }

    private void applyAdminDetails(Firm firm, User admin, UpdateFirmRequest request) {
        boolean detailsSent = hasText(request.getAdminFullName())
                || hasText(request.getAdminEmail())
                || hasText(request.getAdminMobileNo());
        if (!detailsSent) {
            return;
        }
        if (admin == null) {
            throw new BusinessRuleException("No " + RoleCode.FIRM_ADMIN
                    + " account exists for firm '" + firm.getLawFirmCode()
                    + "' — admin details cannot be updated");
        }

        if (hasText(request.getAdminFullName())) {
            admin.setFullName(request.getAdminFullName().trim());
        }
        if (hasText(request.getAdminEmail())) {
            String email = request.getAdminEmail().trim();
            if (!email.equalsIgnoreCase(admin.getEmail())) {
                // when the value actually changes (otherwise an unchanged email collides with itself).
                if (userRepository.existsByEmailAndFirmId(email, admin.getFirmId())) {
                    throw new DuplicateResourceException("Admin email already exists in this firm");
                }
                admin.setEmail(email);
            }
        }
        if (hasText(request.getAdminMobileNo())) {
            String mobileNo = request.getAdminMobileNo().trim();
            if (!mobileNo.equals(admin.getMobileNo())) {
                if (userRepository.existsByMobileNoAndFirmId(mobileNo, admin.getFirmId())) {
                    throw new DuplicateResourceException("Admin mobile number already exists in this firm");
                }
                admin.setMobileNo(mobileNo);
            }
        }

        userRepository.save(admin);
        log.info("Firm admin {} contact details updated", admin.getUsername());
    }

    private User primaryFirmAdmin(UUID firmId) {
        return userRepository.findFirmAdminsByFirmId(firmId).stream()
                .min(Comparator.comparing(User::getCreatedAt,
                                Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(User::getId))
                .orElse(null);
    }

    private FirmListResponse toListResponse(Firm firm) {
        return FirmListResponse.builder()
                .id(firm.getId())
                .lawFirmCode(firm.getLawFirmCode())
                .name(firm.getName())
                .firmType(firm.getFirmType())
                .status(firm.getStatus())
                .email(firm.getEmail())
                .phone(firm.getPhone())
                .address(firm.getAddress())
                .jurisdiction(firm.getJurisdiction())
                .isTrial(Boolean.TRUE.equals(firm.getIsTrial()))
                .trialDays(firm.getTrialDays())
                .trialExpiresAt(firm.getTrialExpiresAt())
                .createdAt(firm.getCreatedAt())
                .build();
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private String trimToNull(String value) {
        String trimmed = value == null ? null : value.trim();
        return trimmed == null || trimmed.isEmpty() ? null : trimmed;
    }

    @Override
    @Transactional
    public void suspendFirm(UUID firmId) {
        Firm firm = firmRepository.findById(firmId)
                .orElseThrow(() -> new ResourceNotFoundException("Firm not found"));
        firm.setStatus(FirmStatus.SUSPENDED);
        firmRepository.save(firm);
        auditService.logExplicit(
                firmId, null, "S",
                AuditAction.FIRM_SUSPENDED, AuditEntity.FIRM, firmId,
                "Firm suspended: " + firm.getLawFirmCode(), null
        );
        log.info("Firm {} suspended", firm.getLawFirmCode());
    }

    @Override
    @Transactional
    public void activateFirm(UUID firmId) {
        Firm firm = firmRepository.findById(firmId)
                .orElseThrow(() -> new ResourceNotFoundException("Firm not found"));
        if (Boolean.TRUE.equals(firm.getIsTrial()) && firm.getTrialExpiresAt() != null
                && firm.getTrialExpiresAt().isAfter(LocalDateTime.now())) {
            firm.setStatus(FirmStatus.TRIAL);
        } else {
            firm.setStatus(FirmStatus.ACTIVE);
        }
        firmRepository.save(firm);
        auditService.logExplicit(
                firmId, null, "S",
                AuditAction.FIRM_ACTIVATED, AuditEntity.FIRM, firmId,
                "Firm activated: " + firm.getLawFirmCode(), null
        );
        log.info("Firm {} activated", firm.getLawFirmCode());
    }

    @Override
    @Transactional
    public void extendTrial(UUID firmId, int additionalDays) {
        if (additionalDays <= 0) {
            throw new BusinessRuleException("additionalDays must be positive");
        }
        Firm firm = firmRepository.findById(firmId)
                .orElseThrow(() -> new ResourceNotFoundException("Firm not found"));
        if (!Boolean.TRUE.equals(firm.getIsTrial())) {
            throw new BusinessRuleException("Firm '" + firm.getLawFirmCode() + "' is not on trial");
        }
        LocalDateTime newExpiry = (firm.getTrialExpiresAt() != null && firm.getTrialExpiresAt().isAfter(LocalDateTime.now()))
                ? firm.getTrialExpiresAt().plusDays(additionalDays)
                : LocalDateTime.now().plusDays(additionalDays);
        firm.setTrialExpiresAt(newExpiry);
        firm.setTrialDays((firm.getTrialDays() != null ? firm.getTrialDays() : 0) + additionalDays);
        if (firm.getStatus() == FirmStatus.SUSPENDED || firm.getStatus() == FirmStatus.EXPIRED) {
            firm.setStatus(FirmStatus.TRIAL);
        }
        firmRepository.save(firm);
        auditService.logExplicit(
                firmId, null, "S",
                AuditAction.FIRM_TRIAL_EXTENDED, AuditEntity.FIRM, firmId,
                "Trial extended by " + additionalDays + " days for firm: " + firm.getLawFirmCode()
                        + " (new expiry: " + newExpiry + ")", null
        );
        log.info("Trial for firm {} extended by {} days, new expiry: {}", firm.getLawFirmCode(), additionalDays, newExpiry);
    }

    @Override
    @Transactional
    public void convertToPermanent(UUID firmId) {
        Firm firm = firmRepository.findById(firmId)
                .orElseThrow(() -> new ResourceNotFoundException("Firm not found"));
        firm.setIsTrial(false);
        firm.setTrialExpiresAt(null);
        firm.setStatus(FirmStatus.ACTIVE);
        firmRepository.save(firm);
        auditService.logExplicit(
                firmId, null, "S",
                AuditAction.FIRM_CONVERTED_PERMANENT, AuditEntity.FIRM, firmId,
                "Firm converted to permanent: " + firm.getLawFirmCode(), null
        );
        log.info("Firm {} converted to permanent", firm.getLawFirmCode());
    }

    private void cloneSystemRolesForFirm(Firm firm) {
        List<Role> systemRoles = roleRepository.findByFirmIsNullAndIsSystemTrue();

        if (systemRoles.isEmpty()) {
            log.warn("No system roles found to clone for firm {}. " +
                    "Run DataInitializer or check seeding.", firm.getLawFirmCode());
            return;
        }

        for (Role systemRole : systemRoles) {
            if (RoleCode.SUPER_ADMIN.equals(systemRole.getRoleCode())) {
                log.debug("Skipping SUPER_ADMIN clone for firm {} — super admin is platform-level only",
                        firm.getLawFirmCode());
                continue;
            }

            Role firmRole = new Role();
            firmRole.setFirm(firm);
            firmRole.setRoleName(systemRole.getRoleName());
            firmRole.setRoleCode(systemRole.getRoleCode());
            firmRole.setDescription(systemRole.getDescription());
            firmRole.setIsSystem(false);
            firmRole.setApplicableTo(systemRole.getApplicableTo());
            firmRole.setActive(true);

            // A cloned role without permissions is a role that can do nothing: the firm would get every
            // module and still 403 on every permission-gated action. Copying the system role's grants is
            // what makes a new or trial firm usable on day one; the SA can still override per firm.
            //
            // CLIENT is the exception: the portal authorises by role plus own-record scope, so it needs no
            // staff permission codes — and granting them would open firm-side endpoints (projects, for one)
            // that check the same codes without a client-scope guard.
            if (!RoleCode.CLIENT.equals(systemRole.getRoleCode())) {
                for (RolePermission systemPermission : systemRole.getPermissions()) {
                    RolePermission copy = RolePermission.builder()
                            .role(firmRole)
                            .permission(systemPermission.getPermission())
                            .build();
                    copy.setActive(systemPermission.isActive());
                    firmRole.getPermissions().add(copy);
                }
            }
            roleRepository.save(firmRole);

            log.info("Cloned role '{}' for firm '{}' with {} permission(s)",
                    systemRole.getRoleCode(), firm.getLawFirmCode(), firmRole.getPermissions().size());
        }
    }

    private Plan resolvePlanForNewFirm(String planCode, boolean isTrial) {
        String code = planCode == null || planCode.isBlank()
                ? (isTrial ? systemConfigService.trialPlanCode() : null)
                : planCode.trim().toUpperCase();
        if (code == null) {
            return null;
        }

        Plan plan = planRepository.findByCode(code)
                .orElseThrow(() -> new ResourceNotFoundException("Plan not found: " + code));
        if (!plan.isActive()) {
            throw new BusinessRuleException("Plan '" + plan.getCode() + "' is not active");
        }
        return plan;
    }

    private boolean isYearlyBilling(String billingCycle) {
        if (billingCycle == null || billingCycle.isBlank()) {
            return false;
        }
        if (!billingCycle.equalsIgnoreCase("MONTHLY") && !billingCycle.equalsIgnoreCase("YEARLY")) {
            throw new BusinessRuleException("billingCycle must be MONTHLY or YEARLY");
        }
        return billingCycle.equalsIgnoreCase("YEARLY");
    }

    private int resolveTrialDays(Integer requested) {
        int days = requested != null && requested > 0 ? requested : systemConfigService.trialDefaultDays();
        int min = systemConfigService.trialMinDays();
        int max = systemConfigService.trialMaxDays();
        if (days < min || days > max) {
            throw new BusinessRuleException(
                    "Trial length must be between " + min + " and " + max + " days");
        }
        return days;
    }
}