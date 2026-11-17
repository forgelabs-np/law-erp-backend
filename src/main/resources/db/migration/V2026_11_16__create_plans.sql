-- Subscription plans: the sellable catalogue (price, seats, storage, modules, trial length).
--
-- A plan is a template. Assigning it to a firm is what materialises entitlements into firm_modules and
-- the storage quota; nothing here is read on a per-request path. `code` is immutable after creation
-- (STARTER / PROFESSIONAL / ENTERPRISE) because integrations and reports key off it.
--
-- Hibernate ddl-auto=update creates these tables on dev automatically. Run this script first on any
-- database where DDL_AUTO is validate/none.

CREATE TABLE IF NOT EXISTS plans (
    id                uuid         NOT NULL,
    uuid              uuid         NOT NULL,
    created_at        timestamp(6),
    created_by        uuid,
    updated_at        timestamp(6),
    updated_by        uuid,
    is_active         boolean      DEFAULT true,
    code              varchar(30)  NOT NULL,
    name              varchar(60)  NOT NULL,
    tagline           varchar(200),
    description       text,
    monthly_price     numeric(12,2) NOT NULL,
    yearly_price      numeric(12,2),
    currency          varchar(3)   NOT NULL,
    vat_included      boolean      NOT NULL DEFAULT false,
    max_users         integer,
    max_storage_bytes bigint,
    trial_days        integer      NOT NULL DEFAULT 14,
    badge             varchar(40),
    sort_order        integer      NOT NULL DEFAULT 0,
    is_public         boolean      NOT NULL DEFAULT true,
    CONSTRAINT pk_plans PRIMARY KEY (id),
    CONSTRAINT uk_plans_uuid UNIQUE (uuid),
    CONSTRAINT uk_plans_code UNIQUE (code)
);

CREATE TABLE IF NOT EXISTS plan_modules (
    id         uuid        NOT NULL,
    uuid       uuid        NOT NULL,
    created_at timestamp(6),
    created_by uuid,
    updated_at timestamp(6),
    updated_by uuid,
    plan_id    uuid        NOT NULL,
    module_id  uuid        NOT NULL,
    CONSTRAINT pk_plan_modules PRIMARY KEY (id),
    CONSTRAINT uk_plan_modules_uuid UNIQUE (uuid),
    CONSTRAINT uk_plan_modules_plan_module UNIQUE (plan_id, module_id),
    CONSTRAINT fk_plan_modules_plan FOREIGN KEY (plan_id) REFERENCES plans (id),
    CONSTRAINT fk_plan_modules_module FOREIGN KEY (module_id) REFERENCES modules (id)
);

CREATE INDEX IF NOT EXISTS idx_plan_modules_plan_id ON plan_modules (plan_id);
CREATE INDEX IF NOT EXISTS idx_plan_modules_module_id ON plan_modules (module_id);

-- The pricing page filters on both flags every time it is opened.
CREATE INDEX IF NOT EXISTS idx_plans_public_active ON plans (is_public, is_active, sort_order);
