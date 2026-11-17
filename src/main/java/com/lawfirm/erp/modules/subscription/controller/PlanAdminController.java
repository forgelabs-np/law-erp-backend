package com.lawfirm.erp.modules.subscription.controller;

import com.lawfirm.erp.common.constant.PlanConstants;
import com.lawfirm.erp.common.dto.ApiRequest;
import com.lawfirm.erp.common.dto.ApiResponse;
import com.lawfirm.erp.common.exception.ResponseHandler;
import com.lawfirm.erp.modules.subscription.dto.request.CreatePlanRequest;
import com.lawfirm.erp.modules.subscription.dto.request.PlanStatusRequest;
import com.lawfirm.erp.modules.subscription.dto.request.UpdatePlanRequest;
import com.lawfirm.erp.modules.subscription.dto.response.PlanResponse;
import com.lawfirm.erp.modules.subscription.service.PlanService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/super-admin/plans")
@RequiredArgsConstructor
@Tag(name = "Super Admin - Plans", description = "Create and maintain subscription plans (prices, seats, storage, modules)")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class PlanAdminController {

    private final PlanService planService;
    private final ResponseHandler responseHandler;

    @PostMapping
    @Operation(summary = PlanConstants.CREATE_PLAN_SUMMARY, description = PlanConstants.CREATE_PLAN_DESCRIPTION)
    public ResponseEntity<ApiResponse<PlanResponse>> create(
            @Valid @RequestBody ApiRequest<CreatePlanRequest> request) {
        return responseHandler.ok(planService.create(request.getData()), "Plan created successfully");
    }

    @GetMapping
    @Operation(summary = PlanConstants.GET_ALL_PLANS_SUMMARY, description = PlanConstants.GET_ALL_PLANS_DESCRIPTION)
    public ResponseEntity<ApiResponse<List<PlanResponse>>> getAll() {
        return responseHandler.ok(planService.getAll(), "Plans fetched successfully");
    }

    @GetMapping("/{planId}")
    @Operation(summary = PlanConstants.GET_PLAN_BY_ID_SUMMARY)
    public ResponseEntity<ApiResponse<PlanResponse>> getById(@PathVariable UUID planId) {
        return responseHandler.ok(planService.getById(planId), "Plan fetched successfully");
    }

    @PutMapping("/{planId}")
    @Operation(summary = PlanConstants.UPDATE_PLAN_SUMMARY, description = PlanConstants.UPDATE_PLAN_DESCRIPTION)
    public ResponseEntity<ApiResponse<PlanResponse>> update(
            @PathVariable UUID planId,
            @Valid @RequestBody ApiRequest<UpdatePlanRequest> request) {
        return responseHandler.ok(planService.update(planId, request.getData()), "Plan updated successfully");
    }

    @PatchMapping("/{planId}/status")
    @Operation(summary = PlanConstants.SET_PLAN_STATUS_SUMMARY, description = PlanConstants.SET_PLAN_STATUS_DESCRIPTION)
    public ResponseEntity<ApiResponse<PlanResponse>> setStatus(
            @PathVariable UUID planId,
            @Valid @RequestBody ApiRequest<PlanStatusRequest> request) {
        boolean active = Boolean.TRUE.equals(request.getData().getIsActive());
        return responseHandler.ok(
                planService.setActive(planId, active),
                active ? "Plan activated successfully" : "Plan deactivated successfully");
    }

    @DeleteMapping("/{planId}")
    @Operation(summary = PlanConstants.DELETE_PLAN_SUMMARY, description = PlanConstants.DELETE_PLAN_DESCRIPTION)
    public ResponseEntity<ApiResponse<Void>> delete(@PathVariable UUID planId) {
        planService.delete(planId);
        return responseHandler.ok(null, "Plan deleted successfully");
    }
}
