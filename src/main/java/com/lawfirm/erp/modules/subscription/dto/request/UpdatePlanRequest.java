package com.lawfirm.erp.modules.subscription.dto.request;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * PUT body — a full replacement of the plan's editable fields. Fields that are nullable by design
 * (tagline, description, yearlyPrice, maxUsers, maxStorageBytes, badge) are cleared by sending null,
 * which is why this is a replace and not a patch.
 *
 * <p>{@code code} is intentionally absent: it is immutable after creation.
 */
@Data
public class UpdatePlanRequest {

    @NotBlank
    @Size(max = 60)
    private String name;

    @Size(max = 200)
    private String tagline;

    private String description;

    @NotNull
    @DecimalMin(value = "0.00", message = "monthlyPrice cannot be negative")
    private BigDecimal monthlyPrice;

    @DecimalMin(value = "0.00", message = "yearlyPrice cannot be negative")
    private BigDecimal yearlyPrice;

    @Size(min = 3, max = 3)
    private String currency;

    private Boolean vatIncluded;

    @Min(1)
    private Integer maxUsers;

    @Min(1)
    private Long maxStorageBytes;

    @Size(max = 40)
    private String badge;

    private Integer sortOrder;

    private Boolean isPublic;

    private Boolean isActive;

    /** Replaces the whole module set. Null leaves the current modules untouched. */
    private List<UUID> moduleIds;
}
