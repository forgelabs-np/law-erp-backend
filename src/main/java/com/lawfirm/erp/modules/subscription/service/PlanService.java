package com.lawfirm.erp.modules.subscription.service;

import com.lawfirm.erp.modules.subscription.dto.request.CreatePlanRequest;
import com.lawfirm.erp.modules.subscription.dto.request.UpdatePlanRequest;
import com.lawfirm.erp.modules.subscription.dto.response.PlanResponse;

import java.util.List;
import java.util.UUID;

public interface PlanService {

    PlanResponse create(CreatePlanRequest request);

    List<PlanResponse> getAll();

    PlanResponse getById(UUID planId);

    PlanResponse update(UUID planId, UpdatePlanRequest request);

    PlanResponse setActive(UUID planId, boolean active);

    void delete(UUID planId);

    /** Catalogue for the public pricing page: active AND public plans only. */
    List<PlanResponse> getPublicPlans();
}
