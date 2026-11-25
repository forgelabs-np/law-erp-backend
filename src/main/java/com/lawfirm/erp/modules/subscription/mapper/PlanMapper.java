package com.lawfirm.erp.modules.subscription.mapper;

import com.lawfirm.erp.modules.subscription.dto.response.PlanResponse;
import com.lawfirm.erp.modules.subscription.entity.Plan;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.stream.Collectors;

@Component
public class PlanMapper {

    public PlanResponse toResponse(Plan plan) {
        return PlanResponse.builder()
                .id(plan.getId())
                .code(plan.getCode())
                .name(plan.getName())
                .tagline(plan.getTagline())
                .description(plan.getDescription())
                .monthlyPrice(plan.getMonthlyPrice())
                .yearlyPrice(plan.getYearlyPrice())
                .currency(plan.getCurrency())
                .vatIncluded(plan.getVatIncluded())
                .maxUsers(plan.getMaxUsers())
                .maxCases(plan.getMaxCases())
                .maxStorageBytes(plan.getMaxStorageBytes())
                .badge(plan.getBadge())
                .sortOrder(plan.getSortOrder())
                .isPublic(plan.getIsPublic())
                .isActive(plan.isActive())
                .createdAt(plan.getCreatedAt())
                .updatedAt(plan.getUpdatedAt())
                .build();
    }

    public List<PlanResponse> toResponses(List<Plan> plans) {
        return plans.stream().map(this::toResponse).collect(Collectors.toList());
    }
}
