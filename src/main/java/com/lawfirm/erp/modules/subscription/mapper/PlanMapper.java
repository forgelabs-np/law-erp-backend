package com.lawfirm.erp.modules.subscription.mapper;

import com.lawfirm.erp.modules.subscription.dto.response.PlanModuleResponse;
import com.lawfirm.erp.modules.subscription.dto.response.PlanResponse;
import com.lawfirm.erp.modules.subscription.entity.Plan;
import com.lawfirm.erp.modules.subscription.entity.PlanModule;
import org.springframework.stereotype.Component;

import java.util.Comparator;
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
                .maxStorageBytes(plan.getMaxStorageBytes())
                .badge(plan.getBadge())
                .sortOrder(plan.getSortOrder())
                .isPublic(plan.getIsPublic())
                .isActive(plan.isActive())
                .modules(toModuleResponses(plan.getModules()))
                .createdAt(plan.getCreatedAt())
                .updatedAt(plan.getUpdatedAt())
                .build();
    }

    public List<PlanResponse> toResponses(List<Plan> plans) {
        return plans.stream().map(this::toResponse).collect(Collectors.toList());
    }

    private List<PlanModuleResponse> toModuleResponses(List<PlanModule> planModules) {
        if (planModules == null) {
            return List.of();
        }
        return planModules.stream()
                .filter(pm -> pm.getModule() != null)
                .sorted(Comparator.comparing(
                        (PlanModule pm) -> pm.getModule().getDisplayOrder(),
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .map(pm -> PlanModuleResponse.builder()
                        .moduleId(pm.getModule().getId())
                        .moduleCode(pm.getModule().getCode())
                        .moduleName(pm.getModule().getName())
                        .build())
                .collect(Collectors.toList());
    }
}
