# Subscription Plans & Pricing Module

_Generated: 16 November 2026 · Status: Phase 1 shipped (plan catalogue) · Enforcement, subscriptions and coupons not built yet_

## Summary

This module owns the **sellable catalogue**: three plans (Starter / Professional / Enterprise), what each one
costs per month and per year, how many staff seats and how much storage it allows, and exactly which product
modules it includes.

It is deliberately only a catalogue. Nothing in the application reads a plan today — a firm's actual access is
still whatever rows exist in `firm_modules`. That separation is the central design decision of the module and is
explained below.

**What exists now**

| Capability | Status |
|---|---|
| `plans` + `plan_modules` tables | ✅ |
| Super Admin CRUD (price, seats, storage, modules, wording, visibility) | ✅ |
| Public, unauthenticated plan catalogue for the pricing page | ✅ |
| Activate / deactivate a plan (never delete history) | ✅ |
| Seed the three launch plans on first boot | ✅ |
| Audit trail for every plan change | ✅ |
| Assigning a plan to a firm (materialising entitlements) | ❌ not built |
| Seat / storage / module enforcement against a plan | ❌ not built |
| Subscriptions, renewals, grace periods | ❌ not built |
| Coupons, holiday offers, negotiated price overrides | ❌ not built |

The pricing decision document (three tiers, VAT treatment, add-ons, launch offer) lives separately in
`docs/subscription-plans.pdf`.

## Why this approach

### A plan is a template, not a runtime calculator

The obvious design is to store a plan on the firm and check the plan on every request: "what is this firm's
plan, what does it allow, may this user create an employee?" That approach was rejected.

Every request would pay for a plan lookup, every screen would depend on the plan being resolvable, and any bug
in that path breaks the whole product at once. Worse, it creates **two sources of truth** for access — the plan
and `firm_modules` — which will inevitably disagree after the first manual override.

Instead:

- `firm_modules` (existing table) stays the single runtime truth for module access. `ModuleAccessResolver`,
  `PermissionEvaluator` and the `@RequiresModule` aspect are untouched.
- The plan is applied **once**, at the moment it is assigned to a firm, by writing `firm_modules` rows,
  the storage quota, and the firm's role permissions.
- Editing a plan afterwards never touches a live request path.

This keeps the hot path unchanged, makes the module cheap to build, and means a plan is never "half applied".

### `code` is immutable, everything else is data

`code` (`STARTER`, `PROFESSIONAL`, `ENTERPRISE`) is the stable identifier — reports, integrations and support
scripts key off it, so it cannot be renamed. The display `name`, tagline, prices, VAT treatment, limits, badge,
sort order and module set are all editable at runtime from the Super Admin API.

That is the whole point of the module: changing the Starter price must never require a deployment.

### Unlimited is `null`, not `0` or `-1`

`max_users` and `max_storage_bytes` are nullable, and `null` means unlimited. Sentinel values (`0`, `-1`,
`999999`) always end up being interpreted differently in two places; a nullable column cannot be misread.

### `moduleIds: null` on update means "leave the modules alone"

A price edit must not be able to wipe a plan's module list just because the client did not resend it. Only an
explicit array replaces the module set — an empty array means "no modules", which is a deliberate action.

### VAT is stored as data

`vat_included` on the plan records whether the stored prices already contain the 13% VAT. Nepal's rate is a
constant in the business sense, but whether a given plan's price is quoted gross or net is not — it is a
commercial decision that the team may want to flip per plan. Storing the flag avoids having to explain later
why an invoice total does not match the price list.

### Deactivate, do not delete, once a plan has been sold

`DELETE` exists, but `PATCH /status` is the intended way to retire a plan. A deactivated plan disappears from
the public catalogue and keeps its history intact; a deleted plan loses its `plan_modules` link for good.

## Backend implementation

Package: `com.lawfirm.erp.modules.subscription`

```
entity/Plan.java                     plan record (price, limits, wording, visibility)
entity/PlanModule.java               plan ↔ module, presence = included
repository/PlanRepository.java       lookup by code, ordered listings
repository/PlanModuleRepository.java  module links per plan
dto/request/CreatePlanRequest.java    create body
dto/request/UpdatePlanRequest.java    full-replace body (no `code`)
dto/request/PlanStatusRequest.java    {"isActive": true|false}
dto/response/PlanResponse.java        plan + its modules
dto/response/PlanModuleResponse.java  one module entry
mapper/PlanMapper.java               entity → response, modules sorted by displayOrder
service/PlanService.java             interface
service/PlanServiceImpl.java         CRUD, module sync, audit
controller/PlanAdminController.java  /api/v1/super-admin/plans   (SUPER_ADMIN only)
controller/PlanController.java       /api/v1/plans               (public)
```

Supporting changes:

| File | Change |
|---|---|
| `common/constant/PlanConstants.java` | Swagger summaries/descriptions, matching the `*Constants` convention |
| `common/enums/AuditAction.java` | `PLAN_CREATED`, `PLAN_UPDATED`, `PLAN_ACTIVATED`, `PLAN_DEACTIVATED`, `PLAN_DELETED` |
| `common/enums/AuditEntity.java` | `PLAN` |
| `config/DataInitializer.java` | `seedDefaultPlans()` — inserts the three plans if their codes are missing |
| `config/SecurityConfig.java` | `GET /api/v1/plans` is `permitAll` (the pricing page loads before login) |
| `resources/db/migration/V2026_11_16__create_plans.sql` | hand-run DDL for databases where `DDL_AUTO` is `validate`/`none` |

### Data model

**`plans`**

| Column | Type | Notes |
|---|---|---|
| `id` / `uuid` | uuid | from `AuditableEntity`; `uuid` is the external id |
| `created_at`, `created_by`, `updated_at`, `updated_by` | | auditing, filled by `JpaAuditingConfig` |
| `is_active` | boolean | plan is usable; deactivated plans are hidden from the public list |
| `code` | varchar(30) | **unique, immutable**, upper case, `^[A-Z][A-Z0-9_]*$` |
| `name` | varchar(60) | display name, editable |
| `tagline` | varchar(200) | one-line pitch on the pricing page |
| `description` | text | long-form copy |
| `monthly_price` | numeric(12,2) | required, never negative |
| `yearly_price` | numeric(12,2) | nullable — `null` means monthly-only |
| `currency` | varchar(3) | defaults to `NPR` |
| `vat_included` | boolean | whether the stored prices already contain 13% VAT |
| `max_users` | integer | staff seats; **`null` = unlimited**; clients are never counted |
| `max_storage_bytes` | bigint | **`null` = unlimited**; bytes because that is what the quota service uses |
| `trial_days` | integer | trial length offered with this plan |
| `badge` | varchar(40) | e.g. "Most popular" |
| `sort_order` | integer | display order on the pricing page |
| `is_public` | boolean | appears on the public pricing page (independent of `is_active`) |

**`plan_modules`**

| Column | Type | Notes |
|---|---|---|
| `plan_id` | uuid FK → `plans.id` | |
| `module_id` | uuid FK → `modules.id` | |
| — | unique `(plan_id, module_id)` | a module appears on a plan at most once |

There is no `is_enabled` column on purpose: a row exists ⇒ the module is included. Removing a module is a
delete, which is unambiguous and cannot be forgotten.

### Seeded plans

`DataInitializer.seedDefaultPlans()` runs after modules and permissions are seeded, and only inserts plans whose
`code` does not already exist — so a Super Admin's edits always survive a restart.

| | Starter | Professional | Enterprise |
|---|---|---|---|
| Code | `STARTER` | `PROFESSIONAL` | `ENTERPRISE` |
| Monthly | 2,499.00 | 4,999.00 | 9,999.00 |
| Yearly | 24,990.00 | 49,990.00 | 99,990.00 |
| Staff seats | 5 | 15 | 50 |
| Storage | 5 GiB | 25 GiB | 100 GiB |
| Badge | — | Most popular | — |
| Trial days | from `system_config` (`trialDefaultDays()`) | same | same |
| VAT included | false | false | false |

**Seeded plans have no modules.** That is deliberate: the product's module list keeps growing, and a
hardcoded set inside `DataInitializer` would silently go stale the moment a module is added. Modules are
attached by a Super Admin through the plan API, using ids read from the module API — data, not code. Adding
module number 19 to the product therefore needs no deployment to make it attachable.

The intended tier matrix (from `docs/subscription-plans.pdf`) is applied by hand after the first boot:

- **Starter (8):** `CASE_MANAGEMENT`, `CLIENT_MANAGEMENT`, `CALENDAR`, `DOCUMENT_MANAGEMENT`, `EMPLOYEE`,
  `DASHBOARD_MANAGEMENT`, `NOTIFICATION_MANAGEMENT`, `FIRM_MANAGEMENT`
- **Professional (14):** all of Starter plus `BILLING`, `REPORTS`, `PROJECT_MANAGEMENT`, `ROLE_MANAGEMENT`,
  `SCRAPER_MANAGEMENT`, `AUDIT`
- **Enterprise (18):** all of Professional plus `MENU_MANAGEMENT`, `PERMISSION_MANAGEMENT`, `USER_MANAGEMENT`,
  `CONFIGURATION`

### Assigning modules to a plan

Two calls, no code change:

```bash
# 1. read the module ids (needs MENU_MANAGEMENT:VIEW)
curl -H "Authorization: Bearer $TOKEN" http://localhost:6969/api/v1/admin/modules

# 2. PUT the whole module set onto the plan
curl -X PUT http://localhost:6969/api/v1/super-admin/plans/$PLAN_ID \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"data":{"name":"Starter","monthlyPrice":2499.00,"maxUsers":5,
        "moduleIds":["<case-id>","<billing-id>"]}}'
```

The PUT replaces the entire set, so send every module the plan should have. Omitting `moduleIds`
leaves the current set alone — that is what makes a price-only edit safe.

The same thing is scripted in `docs/postman/Plans-and-Pricing.postman_collection.json` (folder 0 captures the
module ids, folder 4 attaches them).

### Business rules enforced in the service

| Rule | Behaviour |
|---|---|
| Duplicate `code` | `DuplicateResourceException` → **409** |
| `code` case/format | any case accepted and stored upper case; must start with a letter, then letters/digits/underscores (400 from validation) |
| Unknown `moduleId` | `ResourceNotFoundException` → **404** — never silently dropped |
| Duplicate ids in `moduleIds` | de-duplicated, order preserved |
| `code` on update | not accepted — immutability is enforced by the DTO, not by a check |
| `moduleIds` omitted on update | existing module set is left untouched |
| `moduleIds: []` on update | module set is cleared |
| Deleting a plan | module links removed first, then the plan; audit row kept |
| Every create/update/activate/deactivate/delete | written to the audit log with a human-readable summary |

## API / contract changes

All responses use the standard envelope `{success, message, responseCode, data}`. All bodies use
`{"data": {...}}`.

### Super Admin — `/api/v1/super-admin/plans`

Requires `Authorization: Bearer <token>` with the `SUPER_ADMIN` role.

| Method | Path | Purpose |
|---|---|---|
| `POST` | `/api/v1/super-admin/plans` | create |
| `GET` | `/api/v1/super-admin/plans` | list all, including inactive/hidden |
| `GET` | `/api/v1/super-admin/plans/{planId}` | one plan |
| `PUT` | `/api/v1/super-admin/plans/{planId}` | full replace of editable fields |
| `PATCH` | `/api/v1/super-admin/plans/{planId}/status` | activate / deactivate |
| `DELETE` | `/api/v1/super-admin/plans/{planId}` | permanent delete |

### Public — `/api/v1/plans`

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/api/v1/plans` | active **and** public plans only, ordered by `sortOrder`, then `monthlyPrice` |

No token required. This is the only place a plan is exposed outside Super Admin.

### Create

```bash
curl -X POST http://localhost:6969/api/v1/super-admin/plans \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{
    "data": {
      "code": "STARTER",
      "name": "Starter",
      "tagline": "Your practice, properly organised.",
      "monthlyPrice": 2499.00,
      "yearlyPrice": 24990.00,
      "currency": "NPR",
      "vatIncluded": false,
      "maxUsers": 5,
      "maxStorageBytes": 5368709120,
      "trialDays": 14,
      "sortOrder": 10,
      "isPublic": true,
      "moduleIds": ["<uuid>", "<uuid>"]
    }
  }'
```

`maxUsers: null` and `maxStorageBytes: null` both mean unlimited. `moduleIds` may be omitted for an empty plan.

### Update

`PUT` is a **full replace** of the editable fields. Because several fields are nullable by design, sending
`null` clears them — which is why this is a replace and not a patch:

| Field | Send `null` to… |
|---|---|
| `tagline`, `description`, `badge`, `yearlyPrice` | clear it |
| `maxUsers`, `maxStorageBytes` | make it unlimited |
| `moduleIds` | **keep the current modules** (only an array replaces them) |
| `currency`, `vatIncluded`, `trialDays`, `sortOrder`, `isPublic`, `isActive` | keep the current value |

`code` is not part of the update body; sending it has no effect.

### Response

```json
{
  "success": true,
  "message": "Plan fetched successfully",
  "responseCode": 0,
  "data": {
    "id": "0f0e…",
    "code": "PROFESSIONAL",
    "name": "Professional",
    "tagline": "Everything a growing firm needs, including automatic court hearing sync.",
    "description": null,
    "monthlyPrice": 4999.00,
    "yearlyPrice": 49990.00,
    "currency": "NPR",
    "vatIncluded": false,
    "maxUsers": 15,
    "maxStorageBytes": 26843545600,
    "trialDays": 14,
    "badge": "Most popular",
    "sortOrder": 20,
    "isPublic": true,
    "isActive": true,
    "modules": [
      { "moduleId": "…", "moduleCode": "CASE_MANAGEMENT", "moduleName": "Case Management" }
    ],
    "createdAt": "2026-11-16T18:40:00",
    "updatedAt": "2026-11-16T18:40:00"
  }
}
```

### Errors

| Situation | HTTP | `responseCode` |
|---|---|---|
| Validation failure (missing price, bad `code` format, negative limit) | 400 | `BAD_REQUEST` |
| Unknown plan id, unknown module id | 404 | `NOT_FOUND` |
| Duplicate `code` | 409 | `BAD_REQUEST` |
| Missing/invalid token on a Super Admin route | 401/403 | — |

## Operations runbook

**Change a price** — `PUT` the plan with the new `monthlyPrice` (and `yearlyPrice`). Firms already on the plan
are unaffected until a subscription model exists; today nothing bills automatically.

**Add a module to a plan** — `PUT` with the full `moduleIds` array including the new module. Existing firms are
**not** updated: `firm_modules` is still managed through
`POST /api/v1/super-admin/firms/{firmId}/modules`. Automatic propagation is part of the unbuilt assignment flow.

**Fill in the seeded plans on a fresh database** — they start with zero modules, so read the ids from
`GET /api/v1/admin/modules` and `PUT` each plan with its matrix from the section above. A plan that already
exists in the database is never re-seeded, so plans created before this change keep whatever modules they had.

**Remove a module from a plan** — `PUT` with the array minus that module. Deliberately no cascade.

**Retire a plan** — `PATCH /status` with `{"data":{"isActive":false}}`. It vanishes from `/api/v1/plans` and
stays readable via the Super Admin routes.

**Hide a plan from the pricing page without retiring it** — `PUT` with `isPublic: false`.

**Run a holiday offer today** — there is no coupon table yet. The workaround is to negotiate the price per firm
when the assignment flow exists, or to publish a temporary plan variant. Coupons are the next slice.

## Testing & edge cases

`src/test/java/com/lawfirm/erp/modules/subscription/service/PlanServiceImplTest.java` — 9 tests, all passing:

- duplicate `code` rejected (409 path) and nothing saved
- `code` normalised to upper case; modules attached; defaults applied (currency `NPR`, active)
- unknown module id rejected rather than silently dropped
- update replaces modules, clears nullable fields, and leaves `code` untouched
- update with `moduleIds: null` keeps existing modules (the price-edit safety rule)
- deactivate toggles the flag without deleting
- delete removes the plan
- public listing returns only what the repository exposes, in repository order
- missing plan id → `ResourceNotFoundException`

`src/test/java/com/lawfirm/erp/integration/PlanE2ETest.java` — 13 tests through the real HTTP layer (security
filters included, H2, `BaseIntegrationTest`):

- the public catalogue answers **without a token**, exposes the three seeded plans, and every entry is active
  and public
- the seeded plans carry **zero modules**, proving the hardcoded module list is gone
- no token on an admin route is 401, a firm-admin token is 403, a Super Admin token is 200
- create without `moduleIds` gives an empty plan; a later `PUT` attaches modules by id; a price-only `PUT`
  keeps them; `moduleIds: []` clears them
- duplicate module ids in one payload collapse to one link
- duplicate `code` is 409 and the stored plan is unchanged
- unknown module id is 404 **and nothing is persisted** (the same code can be created immediately after)
- bad bodies are 400: missing price, negative price, code starting with a digit, zero seats, 4-letter currency,
  missing name
- a lowercase code is stored upper case; a `code` sent on update does not change the stored code
- deactivating removes the plan from the public catalogue and keeps it readable by Super Admin; reactivating
  restores it
- `isPublic: false` hides a plan from the catalogue while keeping it in the admin list
- delete → `GET` 404 → second delete 404
- `vatIncluded` and unlimited (`null`) seats/storage round-trip, including through a full replace

Verified with:

```
./mvnw -o test -Dtest='PlanServiceImplTest,PlanE2ETest,ErpApplicationTests'
Tests run: 23, Failures: 0, Errors: 0
```

Also verified: `docs/postman/Plans-and-Pricing.postman_collection.json` parses as Postman v2.1 — 7 folders,
25 requests, unique names, an assertion script on every request.

Not covered by tests: the hand-run SQL script in `db/migration/` (the tests create tables from the entities) and
the behaviour against PostgreSQL specifically. Both are exercised only by deploying.

### Postman collection

`docs/postman/Plans-and-Pricing.postman_collection.json` — import it, set `saUsername` / `saPassword`, and run
the folders top to bottom. Variables (`saToken`, `planId`, `planCode`, module ids) are captured by the test
scripts, so the folders must run in order. The public-catalogue folder uses `noauth` on purpose, so it proves
the endpoint works without a token rather than passing because a token happened to be attached.

## Follow-ups / known limitations

1. **Nothing enforces a plan yet.** A firm's modules still come exclusively from `firm_modules`, and only 5
   controllers carry `@RequiresModule` (`ClientController`, `EmployeeController`, `CalendarController`,
   `CourtCaseController`, `MatterController`). Documents, invoices, projects, scraper, RBAC, user management and
   audit are ungated — so the tier matrix is currently advisory, not contractual.

2. **Assigning a plan to a firm does not exist.** This is the next slice, and it must do four things in one
   transaction: write the subscription row, sync `firm_modules`, set the storage quota, and grant the firm's
   admin the permissions the plan's modules require. Without the permission step, a firm can have `BILLING`
   enabled and still see nothing, because roles are cloned empty on firm creation (QA findings F-12 / NEW-3).

3. **No subscription table.** Trials, renewal dates, grace periods and negotiated price overrides all need
   `firm_subscriptions`. The planned shape is documented in `docs/subscription-plans.pdf`, section 4.

4. **No coupons or promotions.** Planned tables: `promotions` (code, percent/flat, plan scope, date window,
   redemption caps) and `promotion_redemptions`. The discount must be snapshotted onto the subscription at
   signup so a later edit cannot change what a firm already agreed to pay.

5. **No firm-facing view of its own plan.** Once subscriptions exist, the firm profile should expose the plan
   name, renewal date and remaining seats/storage.

6. **VAT rate is not stored anywhere.** It is currently a business fact (13%), not configuration. If the rate
   ever changes, it needs a config key rather than a schema change.

7. **`DELETE` has no usage guard.** It is safe today because nothing references a plan. Once
   `firm_subscriptions` exists, deleting a plan that firms are on must be blocked.
