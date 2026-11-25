package com.lawfirm.erp.modules.subscription.entity;

import com.lawfirm.erp.entity.base.AuditableEntity;
import com.lawfirm.erp.firm.entity.Firm;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "firm_subscriptions", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"firm_id"})
})
@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class FirmSubscription extends AuditableEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "firm_id", nullable = false)
    private Firm firm;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "plan_id", nullable = false)
    private Plan plan;

    @Column(name = "plan_code", nullable = false, length = 30)
    private String planCode;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private SubscriptionStatus status;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(name = "monthly_price", precision = 12, scale = 2)
    private BigDecimal monthlyPrice;

    @Column(name = "yearly_price", precision = 12, scale = 2)
    private BigDecimal yearlyPrice;

    /**
     * Limits snapshotted from the plan at sale time. Null means unlimited in all three; they are kept
     * here (and not read live from the plan) so that editing a plan never retroactively changes what an
     * existing firm was sold.
     */
    @Column(name = "max_users")
    private Integer maxUsers;

    @Column(name = "max_cases")
    private Integer maxCases;

    @Column(name = "max_storage_bytes")
    private Long maxStorageBytes;

    @Column(name = "trial_days")
    private Integer trialDays;

    @Column(name = "trial_started_at")
    private LocalDateTime trialStartedAt;

    @Column(name = "trial_ends_at")
    private LocalDateTime trialEndsAt;

    @Column(name = "started_at", nullable = false)
    private LocalDateTime startedAt;

    @Column(name = "ends_at")
    private LocalDateTime endsAt;

    @Column(name = "cancelled_at")
    private LocalDateTime cancelledAt;

    /**
     * Copies everything the firm is buying from the plan: identity, money and the three limits. Call it
     * whenever a subscription is created or its plan is changed — never read limits live from the plan,
     * or a catalogue edit silently re-prices existing firms.
     */
    public void snapshotFrom(Plan plan) {
        this.plan = plan;
        this.planCode = plan.getCode();
        this.currency = plan.getCurrency();
        this.monthlyPrice = plan.getMonthlyPrice();
        this.yearlyPrice = plan.getYearlyPrice();
        this.maxUsers = plan.getMaxUsers();
        this.maxCases = plan.getMaxCases();
        this.maxStorageBytes = plan.getMaxStorageBytes();
    }
}
