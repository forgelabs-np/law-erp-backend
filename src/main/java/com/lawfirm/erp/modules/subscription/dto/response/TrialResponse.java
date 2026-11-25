package com.lawfirm.erp.modules.subscription.dto.response;

import com.lawfirm.erp.modules.subscription.entity.SubscriptionStatus;
import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Data
@Builder
public class TrialResponse {
    private UUID firmId;
    private String planCode;
    private String planName;
    private SubscriptionStatus status;
    private Integer trialDays;
    private LocalDateTime trialStartedAt;
    private LocalDateTime trialEndsAt;
    private LocalDateTime graceEndsAt;
    private LocalDateTime endsAt;
    private long daysRemaining;
    private Integer maxUsers;
    private Integer maxCases;
    private Long maxStorageBytes;
    private String currency;
    private BigDecimal monthlyPrice;
    private BigDecimal yearlyPrice;
}
