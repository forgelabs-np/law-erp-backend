# Subscription Plans — limits-only design

**Status:** implemented on `devA` (2026-11-25). Supersedes the earlier "plan carries modules" design.

---

## Summary

A plan is a **price plus three limits**: active seats, active cases and storage. Everything else is not
commercial:

- **Modules** — every plan grants every module. Availability is a per-firm switch (`firm_modules`), owned
  by the Super Admin, and independent of billing.
- **Permissions** — owned by RBAC (`role_permissions`). A plan never grants a permission.
- **Trial length** — per firm (`firm_subscriptions.trial_days`), not a plan column.

Limits are **snapshotted onto the subscription at sale time** and enforced at exactly two create points
(employee, matter) plus the existing storage quota check.

---

## Why this shape

1. **Plans never granted permissions.** Permissions come from `role_permissions`; a plan only ever
   materialised `firm_modules` rows. Treating "plan" and "entitlement" as the same thing made the RBAC
   model look bigger than it is.
2. **The module matrix was the expensive part.** It needed `plan_modules`, a recursive descendant walk on
   apply, a disable-outside-plan pass, a module picker in the plan editor, and it made
   `DELETE /modules/{id}` fail on the `fk_plan_modules_module` foreign key. Removing it deleted ~120 lines
   and left `firm_modules` doing the only job it ever did: the SA's manual switch.
3. **Limits are what firms are actually charged for.** Three counters, one service, two guards. No
   reservation system, no entitlement framework.
4. **The snapshot is the contract.** A firm bought something specific. Editing a catalogue row must not
   silently re-price or re-limit an existing customer.

---

## Data model

| Table | Holds | Read on a request path? |
|---|---|---|
| `plans` | `code` (immutable), name, prices, `vat_included`, **`max_users`, `max_cases`, `max_storage_bytes`** (all nullable = unlimited), badge, ordering, public/active | **No** — catalogue only |
| `firm_subscriptions` | firm, plan reference, `plan_code`, prices, **`max_users`, `max_cases`, `max_storage_bytes`** (snapshot), `status`, trial dates, period dates | Yes — limits and trial state |
| `firm_modules` | one row per (firm, module) with `is_enabled`, `expires_at`, `is_trial`, per-module file cap | Yes — `@RequiresModule` |
| `role_permissions` | role → permission grants | Yes — `PermissionEvaluator` |

`plan_modules` is **dropped** (`V2026_11_25__plans_limits_only.sql`). That migration also adds
`plans.max_cases` and the three snapshot columns; Hibernate's `ddl-auto=update` creates them on dev, the
script exists for `validate`/`none` environments.

Conventions:

- **`null` = unlimited** in `plans` and in the snapshot.
- **`0` = unlimited** in `firm_storage_usage.quota_bytes` (the storage service's convention). The mapping
  happens in one place: `SubscriptionServiceImpl.storageQuota()` / `FirmServiceImpl` when the plan is
  applied. A plan's `null` must never become the 5 GiB default quota.
- Deactivate, don't delete, a plan that has been sold. `DELETE` refuses an in-use plan with a 400; the FK
  is the last line of defence.

---

## Enforcement

`FirmLimits` is the single place that answers "is this firm still within its plan?".

| Counter | Query | Consumed by |
|---|---|---|
| Seats | `countActiveStaffByFirmId(firmId, CLIENT)` (active, non-client) | `EmployeeServiceImpl.createEmployee` |
| Cases | `countByFirmIdAndStatus(firmId, ACTIVE)` | `MatterServiceImpl.createMatter` |
| Storage | `StorageQuotaService.reserve` (existing) | document upload |

Rules:

- **Active rows only.** Deactivated users and `DORMANT`/`CLOSED` matters free their slot; nothing is
  deleted or deactivated to enforce a limit.
- **Create is the only guarded operation.** Reactivating a user, reopening a matter, editing, reading and
  filing an appeal inside an existing matter are never blocked.
- **No subscription row = unlimited.** That preserves the behaviour of SA-created firms that were never
  sold a plan.
- **Errors reuse `BusinessRuleException`** with stable prefixes (`Seat limit reached:` /
  `Case limit reached:`). No new exception type, no new HTTP status; the frontend matches the prefix.
- **Count-then-insert can overshoot by one** under concurrent creates. Deliberate: this is a soft guard,
  not an accounting system.

`GET /api/v1/firm/limits` exposes the snapshot plus live usage for firm staff (client-portal tokens are
refused).

---

## Firm creation with a plan

`POST /super-admin/firms` now accepts `planCode`, `billingCycle` and the existing `isTrial` / `trialDays`,
and does everything in one transaction:

1. firm row (`TRIAL` or `ACTIVE`), admin user, four firm roles cloned **with the system role's
   permissions** (CLIENT excepted — the portal authorises by role + own-record scope, and staff
   permission codes would open firm-side endpoints that check the same codes without a client-scope
   guard),
2. plan resolution (must exist and be active),
3. subscription row with price **and limits snapshotted**, trial dates when trial,
4. every active module enabled for the firm (marked `is_trial` during a trial),
5. storage quota from the plan.

`planCode` omitted: on a trial → the configured trial plan; on a paid firm → no subscription, unlimited
limits (internal/unbilled firms only).

Trials on an existing firm still use `POST /firms/{id}/trial`; conversion and upgrades use
`POST /firms/{id}/subscription/convert`, which re-snapshots price and limits from the new plan.

---

## API surface

| Method | Path | Notes |
|---|---|---|
| `GET` | `/api/v1/plans` | Public catalogue; no modules in the payload; includes `maxCases` |
| `GET/POST/PUT/PATCH/DELETE` | `/api/v1/super-admin/plans[/{id}]` | No `moduleIds`; `DELETE` refuses an in-use plan |
| `POST` | `/api/v1/super-admin/firms` | Accepts `planCode`, `billingCycle`, `isTrial`, `trialDays` |
| `POST/GET` | `/api/v1/super-admin/firms/{id}/trial` | Start / read; response carries the snapshotted limits |
| `PUT` | `/api/v1/super-admin/firms/{id}/extend-trial` | Moves subscription and firm dates |
| `POST` | `/api/v1/super-admin/firms/{id}/subscription/convert` | Activation and upgrade; re-snapshots |
| `GET` | `/api/v1/firm/limits` | Firm staff: limits + live usage |

Errors: `400` for an inactive plan, out-of-range trial days, bad billing cycle, a limit reached, or
deleting an in-use plan; `404` for an unknown plan or a firm with no subscription; `409` for duplicate
plan codes and duplicate firm/admin identities.

---

## Operations

- **Dev database:** run `V2026_11_25__plans_limits_only.sql` (or let `ddl-auto=update` add the columns).
  `V2026_11_17__create_firm_subscriptions.sql` still owes the `plans.trial_days` drop and the two
  `audit_logs` CHECK drops on environments created before it.
- **Editing a plan** affects new sales only. To move a live firm, convert it to the plan again.
- **Storage override:** `PUT /super-admin/firms/{id}/storage-quota` still works and wins over the plan's
  number — it is reported as `quotaBytes` by `/firm/limits`.
- **Suspension** is a daily scheduler run against `firm.trialExpiresAt` (trial end + grace); the
  subscription row is not auto-expired.

---

## Testing

`FirmLimitsTest` covers the guard rules (unlimited, at the limit, one-limit-unlimited). `PlanLimitE2ETest`
drives the whole chain over HTTP: create firm on a plan (trial and yearly, limits snapshotted, every
module seeded, quota applied), the admin using a gated + permission-gated endpoint immediately, case limit
blocking/freeing (close and dormant), appeals not consuming slots, seat limit counting the admin and
freeing on deactivation, `/firm/limits` usage, no-subscription = unlimited, bad plan/billing/trial input
leaving no rows behind, snapshot-not-plan semantics, and the delete guard. `PlanE2ETest` and
`TrialE2ETest` were rewritten for the module-free contract; `FirmAdminE2ETest`, `SuperAdminQaTest`,
`RolePermissionE2ETest`, `SimplifiedRbacE2ETest`, `CaseManagementQaTest`, `ProjectManagementQaTest` and
`FirmRoleMatrixQaTest` were updated to the new role-clone contract.

Suite: **767 tests, 0 failures** (`./mvnw -o test`).

---

## Known limitations

1. No per-firm limit override — a plan is the only lever.
2. No self-serve upgrade for firm admins; conversion is a Super Admin action.
3. No payment integration; conversion records the plan and period only.
4. No warning notifications as a firm approaches a limit; only the hard 400 at create time.
5. Count-then-insert races can overshoot a limit by one under concurrency.
