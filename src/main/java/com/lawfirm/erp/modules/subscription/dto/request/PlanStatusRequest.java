package com.lawfirm.erp.modules.subscription.dto.request;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class PlanStatusRequest {

    @NotNull
    private Boolean isActive;
}
