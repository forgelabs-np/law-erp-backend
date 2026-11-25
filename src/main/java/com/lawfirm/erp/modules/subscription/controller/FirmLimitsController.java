package com.lawfirm.erp.modules.subscription.controller;

import com.lawfirm.erp.auth.security.CurrentUserResolver;
import com.lawfirm.erp.auth.security.ReadScopeGuard;
import com.lawfirm.erp.common.dto.ApiResponse;
import com.lawfirm.erp.common.exception.ForbiddenException;
import com.lawfirm.erp.modules.subscription.service.FirmLimits;
import com.lawfirm.erp.modules.subscription.service.FirmLimits.Usage;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/firm/limits")
@RequiredArgsConstructor
@Tag(name = "Firm - Plan limits", description = "The seats, cases and storage this firm bought, and what it uses")
public class FirmLimitsController {

    private final FirmLimits firmLimits;
    private final CurrentUserResolver currentUserResolver;
    private final ReadScopeGuard readScopeGuard;

    @GetMapping
    @Operation(summary = "Current plan limits and usage",
            description = "Null limit means unlimited. Counts are active staff users and active cases only — "
                    + "deactivating a user or closing a matter frees a slot. Storage is reported from the "
                    + "quota that is actually enforced, which may have been set by hand by the platform admin.")
    public ApiResponse<LimitsResponse> getLimits() {
        if (readScopeGuard.isClientScope()) {
            throw new ForbiddenException("This endpoint is for firm staff, not the client portal");
        }
        UUID firmId = currentUserResolver.getCurrentFirmId();
        if (firmId == null) {
            throw new ForbiddenException("This action requires a firm context");
        }

        Usage usage = firmLimits.usage(firmId);
        FirmLimits.Limits limits = usage.limits();

        return ApiResponse.success("Plan limits fetched successfully", new LimitsResponse(
                limits.maxUsers(),
                limits.maxCases(),
                usage.activeUsers(),
                usage.activeCases(),
                usage.storage().quotaBytes(),
                usage.storage().usedBytes(),
                usage.storage().availableBytes(),
                usage.storage().usedPercent(),
                limits.unlimitedUsers(),
                limits.unlimitedCases(),
                usage.storage().unlimited()));
    }

    /** Null limits mean unlimited — never render them as 0. */
    public record LimitsResponse(
            Integer maxUsers,
            Integer maxCases,
            long activeUsers,
            long activeCases,
            long quotaBytes,
            long usedBytes,
            long availableBytes,
            double storageUsedPercent,
            boolean unlimitedUsers,
            boolean unlimitedCases,
            boolean unlimitedStorage) {
    }
}
