package com.lawfirm.erp.modules.subscription.entity;

import com.lawfirm.erp.entity.base.AuditableEntity;
import com.lawfirm.erp.rbac.entity.Module;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * One module included in a plan. Presence of the row means "included" — there is deliberately no
 * enabled flag, so removing a module from a plan is an intentional delete rather than a forgotten
 * boolean.
 */
@Entity
@Table(name = "plan_modules", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"plan_id", "module_id"})
})
@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class PlanModule extends AuditableEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "plan_id", nullable = false)
    private Plan plan;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "module_id", nullable = false)
    private Module module;
}
