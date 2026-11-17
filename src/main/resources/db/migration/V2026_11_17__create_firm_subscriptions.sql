-- Trials and paid subscriptions: one row per firm, holding the plan that was actually sold
-- (code, price and currency are snapshotted so a later plan edit cannot change what a firm agreed to).
-- Hibernate ddl-auto=update creates this on dev; run it first where DDL_AUTO is validate/none.

CREATE TABLE IF NOT EXISTS firm_subscriptions (
    id               uuid          NOT NULL,
    uuid             uuid          NOT NULL,
    created_at       timestamp(6),
    created_by       uuid,
    updated_at       timestamp(6),
    updated_by       uuid,
    firm_id          uuid          NOT NULL,
    plan_id          uuid          NOT NULL,
    plan_code        varchar(30)   NOT NULL,
    status           varchar(20)   NOT NULL,
    currency         varchar(3)    NOT NULL,
    monthly_price    numeric(12,2),
    yearly_price     numeric(12,2),
    trial_days       integer,
    trial_started_at timestamp(6),
    trial_ends_at    timestamp(6),
    started_at       timestamp(6)  NOT NULL,
    ends_at          timestamp(6),
    cancelled_at     timestamp(6),
    CONSTRAINT pk_firm_subscriptions PRIMARY KEY (id),
    CONSTRAINT uk_firm_subscriptions_uuid UNIQUE (uuid),
    CONSTRAINT uk_firm_subscriptions_firm UNIQUE (firm_id),
    CONSTRAINT fk_firm_subscriptions_firm FOREIGN KEY (firm_id) REFERENCES firms (id),
    CONSTRAINT fk_firm_subscriptions_plan FOREIGN KEY (plan_id) REFERENCES plans (id)
);

CREATE INDEX IF NOT EXISTS idx_firm_subscriptions_status ON firm_subscriptions (status);

-- Trial length is now decided per firm when the trial starts (TRIAL_DEFAULT_DAYS + TRIAL_MIN/MAX_DAYS,
-- grace from TRIAL_GRACE_DAYS), so a plan no longer carries its own trial length.
ALTER TABLE plans DROP COLUMN IF EXISTS trial_days;

-- Hibernate writes CHECK constraints for enum columns but ddl-auto=update never alters them, so the
-- new audit values would be rejected on a database created before them.
ALTER TABLE audit_logs DROP CONSTRAINT IF EXISTS audit_logs_action_check;
ALTER TABLE audit_logs DROP CONSTRAINT IF EXISTS audit_logs_entity_type_check;
