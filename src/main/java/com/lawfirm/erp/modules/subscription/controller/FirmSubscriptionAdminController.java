package com.lawfirm.erp.modules.subscription.controller;

import com.lawfirm.erp.common.dto.ApiRequest;
import com.lawfirm.erp.common.dto.ApiResponse;
import com.lawfirm.erp.common.exception.ResponseHandler;
import com.lawfirm.erp.modules.subscription.dto.request.ConvertSubscriptionRequest;
import com.lawfirm.erp.modules.subscription.dto.request.StartTrialRequest;
import com.lawfirm.erp.modules.subscription.dto.response.TrialResponse;
import com.lawfirm.erp.modules.subscription.service.SubscriptionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/super-admin/firms/{firmId}")
@RequiredArgsConstructor
@Tag(name = "Super Admin - Firm Subscription",
        description = "Start a trial for any number of days, inspect it, and convert it to a paid plan")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class FirmSubscriptionAdminController {

    private final SubscriptionService subscriptionService;
    private final ResponseHandler responseHandler;

    @PostMapping("/trial")
    @Operation(summary = "Start a trial",
            description = "Grants the configured trial plan for the requested number of days "
                    + "(defaults to TRIAL_DEFAULT_DAYS, bounded by TRIAL_MIN_DAYS/TRIAL_MAX_DAYS)")
    public ResponseEntity<ApiResponse<TrialResponse>> startTrial(
            @PathVariable UUID firmId,
            @Valid @RequestBody ApiRequest<StartTrialRequest> request) {
        return responseHandler.ok(
                subscriptionService.startTrial(firmId, request.getData()),
                "Trial started successfully");
    }

    @GetMapping("/trial")
    @Operation(summary = "Get the firm's trial or subscription")
    public ResponseEntity<ApiResponse<TrialResponse>> getTrial(@PathVariable UUID firmId) {
        return responseHandler.ok(
                subscriptionService.getTrial(firmId),
                "Subscription fetched successfully");
    }

    @PostMapping("/subscription/convert")
    @Operation(summary = "Convert the trial to a paid plan",
            description = "Activates the plan and starts a monthly or yearly period")
    public ResponseEntity<ApiResponse<TrialResponse>> convert(
            @PathVariable UUID firmId,
            @Valid @RequestBody ApiRequest<ConvertSubscriptionRequest> request) {
        return responseHandler.ok(
                subscriptionService.convert(firmId, request.getData()),
                "Subscription activated successfully");
    }
}
