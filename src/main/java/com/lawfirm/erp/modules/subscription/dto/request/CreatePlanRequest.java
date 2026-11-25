package com.lawfirm.erp.modules.subscription.dto.request;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class CreatePlanRequest {

    @NotBlank
    @Size(max = 30)
    /** Stored upper case; the service normalises whatever case is sent. */
    @Pattern(regexp = "^[A-Za-z][A-Za-z0-9_]*$",
            message = "code must start with a letter and contain only letters, digits or underscores")
    private String code;

    @NotBlank
    @Size(max = 60)
    private String name;

    @Size(max = 200)
    private String tagline;

    private String description;

    @NotNull
    @DecimalMin(value = "0.00", message = "monthlyPrice cannot be negative")
    private BigDecimal monthlyPrice;

    /** Null means this plan is monthly-only. */
    @DecimalMin(value = "0.00", message = "yearlyPrice cannot be negative")
    private BigDecimal yearlyPrice;

    @Size(min = 3, max = 3)
    private String currency;

    private Boolean vatIncluded;

    /** Null means unlimited staff seats (active staff users, clients excluded). */
    @Min(1)
    private Integer maxUsers;

    /** Null means unlimited cases (active matters; the court cases under a matter never count). */
    @Min(1)
    private Integer maxCases;

    /** Null means unlimited storage. */
    @Min(1)
    private Long maxStorageBytes;

    @Size(max = 40)
    private String badge;

    private Integer sortOrder;

    private Boolean isPublic;

    private Boolean isActive;
}
