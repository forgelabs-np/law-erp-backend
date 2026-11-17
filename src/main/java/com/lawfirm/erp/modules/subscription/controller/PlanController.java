package com.lawfirm.erp.modules.subscription.controller;

import com.lawfirm.erp.common.constant.PlanConstants;
import com.lawfirm.erp.common.dto.ApiResponse;
import com.lawfirm.erp.common.exception.ResponseHandler;
import com.lawfirm.erp.modules.subscription.dto.response.PlanResponse;
import com.lawfirm.erp.modules.subscription.service.PlanService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Public, unauthenticated plan catalogue used by the pricing page. Only active plans marked as public
 * are exposed — deactivated or internal plans never leak here.
 */
@RestController
@RequestMapping("/api/v1/plans")
@RequiredArgsConstructor
@Tag(name = "Plans", description = "Public subscription plan catalogue")
public class PlanController {

    private final PlanService planService;
    private final ResponseHandler responseHandler;

    @GetMapping
    @Operation(summary = PlanConstants.GET_PUBLIC_PLANS_SUMMARY,
            description = PlanConstants.GET_PUBLIC_PLANS_DESCRIPTION)
    public ResponseEntity<ApiResponse<List<PlanResponse>>> getPublicPlans() {
        return responseHandler.ok(planService.getPublicPlans(), "Plans fetched successfully");
    }
}
