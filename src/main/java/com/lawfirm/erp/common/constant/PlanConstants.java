package com.lawfirm.erp.common.constant;

public final class PlanConstants {

    private PlanConstants() {
    }

    public static final String CREATE_PLAN_SUMMARY = "Create a subscription plan";
    public static final String CREATE_PLAN_DESCRIPTION =
            "Creates a sellable plan. A plan sells three limits only — active seats, active cases and "
                    + "storage — plus its prices: every plan grants every module, so modules are not part of a "
                    + "plan. 'code' is immutable after creation.";

    public static final String GET_ALL_PLANS_SUMMARY = "Get all plans (Super Admin)";
    public static final String GET_ALL_PLANS_DESCRIPTION =
            "Returns every plan, including inactive and hidden ones, ordered by sortOrder.";

    public static final String GET_PLAN_BY_ID_SUMMARY = "Get a plan by id";

    public static final String UPDATE_PLAN_SUMMARY = "Update a plan (full replace)";
    public static final String UPDATE_PLAN_DESCRIPTION =
            "Replaces the plan's editable fields. Nullable fields (tagline, description, yearlyPrice, "
                    + "maxUsers, maxCases, maxStorageBytes, badge) are cleared by sending null; null means "
                    + "unlimited. 'code' cannot be changed. Limits are snapshotted onto each firm at sale time, "
                    + "so editing a plan never retroactively changes an existing firm.";

    public static final String SET_PLAN_STATUS_SUMMARY = "Activate or deactivate a plan";
    public static final String SET_PLAN_STATUS_DESCRIPTION =
            "A deactivated plan disappears from the public pricing page but is never deleted, so existing "
                    + "firms keep their history.";

    public static final String DELETE_PLAN_SUMMARY = "Delete a plan";
    public static final String DELETE_PLAN_DESCRIPTION =
            "Permanently removes the plan. Prefer deactivating a plan that has been sold — a firm whose plan "
                    + "row is gone loses its price reference, though its snapshotted limits keep working.";

    public static final String GET_PUBLIC_PLANS_SUMMARY = "Get the public plan catalogue";
    public static final String GET_PUBLIC_PLANS_DESCRIPTION =
            "Unauthenticated endpoint for the pricing page. Returns only active plans marked as public, "
                    + "ordered for display. Prices are in the plan's currency; vatIncluded tells the client "
                    + "whether 13% VAT still needs to be added.";
}
