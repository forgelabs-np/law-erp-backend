package com.lawfirm.erp.modules.subscription.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class ConvertSubscriptionRequest {

    @NotBlank
    @Size(max = 30)
    private String planCode;

    private String billingCycle;
}
