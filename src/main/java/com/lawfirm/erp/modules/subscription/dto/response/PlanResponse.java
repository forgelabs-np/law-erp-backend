package com.lawfirm.erp.modules.subscription.dto.response;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Data
@Builder
public class PlanResponse {
    private UUID id;
    private String code;
    private String name;
    private String tagline;
    private String description;
    private BigDecimal monthlyPrice;
    private BigDecimal yearlyPrice;
    private String currency;
    private Boolean vatIncluded;
    private Integer maxUsers;
    private Long maxStorageBytes;
    private String badge;
    private Integer sortOrder;
    private Boolean isPublic;
    private Boolean isActive;
    private List<PlanModuleResponse> modules;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
