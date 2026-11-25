-- A plan now sells exactly three things: active staff seats, active cases and stored documents.
-- Every plan grants every module, so module availability is no longer a commercial dimension:
-- `firm_modules` is the Super Admin's per-firm switch and `role_permissions` decides what a role may
-- do inside a module. Retiring plan_modules also removes the fk_plan_modules_module foreign key that
-- made DELETE /modules/{id} fail once any plan referenced the module.
--
-- Hibernate ddl-auto=update creates the new columns on dev automatically; run this script first where
-- DDL_AUTO is validate/none.

ALTER TABLE plans ADD COLUMN IF NOT EXISTS max_cases integer;

-- Limits are snapshotted next to price, so editing a plan never retroactively changes what an existing
-- firm was sold. Null means unlimited, in all three columns.
ALTER TABLE firm_subscriptions ADD COLUMN IF NOT EXISTS max_users integer;
ALTER TABLE firm_subscriptions ADD COLUMN IF NOT EXISTS max_cases integer;
ALTER TABLE firm_subscriptions ADD COLUMN IF NOT EXISTS max_storage_bytes bigint;

DROP TABLE IF EXISTS plan_modules;
