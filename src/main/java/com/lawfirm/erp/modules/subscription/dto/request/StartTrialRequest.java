package com.lawfirm.erp.modules.subscription.dto.request;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class StartTrialRequest {

    @Size(max = 30)
    private String planCode;

    @Min(1)
    private Integer days;
}
