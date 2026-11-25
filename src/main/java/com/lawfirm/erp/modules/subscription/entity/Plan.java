package com.lawfirm.erp.modules.subscription.entity;

import com.lawfirm.erp.entity.base.ActiveAuditableEntity;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;

/**
 * A sellable subscription plan.
 *
 * <p>A plan sells exactly three limits — active staff seats, active cases and stored documents — and
 * every plan grants every module. Modules are therefore not a commercial dimension: availability lives
 * in {@code firm_modules} (the Super Admin's per-firm switch) and what a role may do inside a module
 * lives in {@code role_permissions}. A plan is a <b>template</b>: assigning it to a firm snapshots these
 * limits onto {@code firm_subscriptions}, and the plan itself is never read on a per-request path.
 *
 * <p>{@code code} is the stable identifier (STARTER / PROFESSIONAL / ENTERPRISE). It is immutable after
 * creation because integrations and reports key off it. Everything else — name, prices, limits, wording —
 * is editable at runtime, which is the whole point of this table.
 */
@Entity
@Table(name = "plans")
@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class Plan extends ActiveAuditableEntity {

    @Column(nullable = false, unique = true, length = 30)
    private String code;

    @Column(nullable = false, length = 60)
    private String name;

    @Column(length = 200)
    private String tagline;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "monthly_price", nullable = false, precision = 12, scale = 2)
    private BigDecimal monthlyPrice;

    /** Null means "yearly billing is not offered for this plan". */
    @Column(name = "yearly_price", precision = 12, scale = 2)
    private BigDecimal yearlyPrice;

    @Column(nullable = false, length = 3)
    @Builder.Default
    private String currency = "NPR";

    /**
     * Whether the stored prices already contain VAT. Kept as data so the team can switch presentation
     * without a release, and so nobody has to guess what an invoice total means later.
     */
    @Column(name = "vat_included", nullable = false)
    @Builder.Default
    private Boolean vatIncluded = false;

    /**
     * Null means unlimited staff seats. Counted as active staff users of the firm (the firm admin
     * included) — clients never consume a seat.
     */
    @Column(name = "max_users")
    private Integer maxUsers;

    /**
     * Null means unlimited cases. Counted as matters with status ACTIVE — dormant and closed matters
     * free their slot. A matter is one client engagement; the court cases filed under it (appeals,
     * transfers) never count separately.
     */
    @Column(name = "max_cases")
    private Integer maxCases;

    /** Null means unlimited document storage. Stored in bytes because that is what the quota service uses. */
    @Column(name = "max_storage_bytes")
    private Long maxStorageBytes;

    /** Free-text label rendered next to the plan on the pricing page, e.g. "Most popular". */
    @Column(length = 40)
    private String badge;

    @Column(name = "sort_order", nullable = false)
    @Builder.Default
    private Integer sortOrder = 0;

    /** Whether this plan appears on the public pricing page. Independent of {@link #isActive()}. */
    @Column(name = "is_public", nullable = false)
    @Builder.Default
    private Boolean isPublic = true;
}
