package com.lawfirm.erp.modules.subscription.dto.response;

import lombok.Builder;
import lombok.Data;

import java.util.UUID;

@Data
@Builder
public class PlanModuleResponse {
    private UUID moduleId;
    private String moduleCode;
    private String moduleName;
}
