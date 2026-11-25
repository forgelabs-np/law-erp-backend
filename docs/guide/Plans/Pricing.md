# Plans, Pricing & Trials — frontend guide

Everything the frontend needs for the pricing page, the Super Admin plan editor, creating a firm on a
plan, and the trial flow. For the seat/case/storage enforcement behaviour see
[`Limits.md`](./Limits.md) — that is the piece users actually bump into.

**Base URL:** `http://localhost:6969` in dev, the API host in production. All paths below are relative to
`/api/v1`.

---

## 1. What changed (read this first)

A plan now sells **three limits** and nothing else. Every plan grants **every module**.

| | Before | Now |
|---|---|---|
| What a plan sells | price + seats + storage + **a module list** | price + **active seats, active cases, storage** |
| `plan.modules` / `moduleIds` | required for the module picker | **Gone.** Every plan includes every module |
| Limits are read from | the plan, live | the **subscription snapshot** taken at sale time |
| Creating a firm on a plan | create firm, then `POST .../trial`, then maybe convert | `POST /super-admin/firms` with `planCode` — one call |
| Where modules come from | the plan, applied at trial start | seeded on the firm at creation; Super Admin can still switch one off per firm |
| A trial firm's roles | cloned with **no permissions** → every action 403'd | cloned **with** the system role's permissions → usable on day one |

Practical consequences:

- Remove the module checkbox tree from the plan editor. There is no `moduleIds` field any more.
- A plan payload has no `modules` key. If your code reads `plan.modules`, it is `undefined` now.
- The "what's included" list on a pricing card is the same for every plan — fetch it from
  `GET /admin/modules/active` once, or keep it as static copy. Only the limits differ.
- `maxCases` is new: `null` means unlimited, exactly like `maxUsers` and `maxStorageBytes`.
- Editing a plan does **not** change existing firms. Their limits were snapshotted when they bought.

---

## 2. Response envelope and errors

Every response is wrapped.

Success:

```json
{ "success": true, "message": "Plans fetched successfully", "responseCode": 200, "data": { } }
```

Error (same shape, `data` absent, real HTTP status set):

```json
{ "success": false, "message": "Plan 'STARTER' is not active", "responseCode": 400 }
```

- `responseCode` mirrors the HTTP status: `200`, `400`, `401`, `403`, `404`, `409`.
- Show `message` directly — it is written for humans.
- **Every POST / PUT / PATCH body must be wrapped in `data`:** `{ "data": { ... } }`. GET has no body.
- Auth: `Authorization: Bearer <token>`. `401` = not logged in, `403` = logged in but not allowed.
- Timestamps are ISO-8601 without an offset (`2026-12-01T09:00:00`), server-local time.

Two limit errors are special — they mean "upgrade", not "fix your form". See `Limits.md` §5:

| HTTP | `message` starts with |
|---|---|
| 400 | `Seat limit reached:` |
| 400 | `Case limit reached:` |

---

## 3. Public pricing page

### `GET /plans` — no auth

The only endpoint the pricing page needs. Public on purpose (whitelisted in Spring Security). Returns
**active and public** plans, already sorted by `sortOrder`, then monthly price.

```json
{
  "success": true,
  "message": "Plans fetched successfully",
  "responseCode": 200,
  "data": [
    {
      "id": "8f1c0e2a-...",
      "code": "STARTER",
      "name": "Starter",
      "tagline": "Your practice, properly organised.",
      "description": null,
      "monthlyPrice": 2499.00,
      "yearlyPrice": 24990.00,
      "currency": "NPR",
      "vatIncluded": false,
      "maxUsers": 5,
      "maxCases": null,
      "maxStorageBytes": 5368709120,
      "badge": null,
      "sortOrder": 10,
      "isPublic": true,
      "isActive": true,
      "createdAt": "2026-11-16T10:12:31",
      "updatedAt": "2026-11-16T10:12:31"
    }
  ]
}
```

Field rules:

| Field | Meaning |
|---|---|
| `monthlyPrice` / `yearlyPrice` | Plain numbers in `currency`. `yearlyPrice` is the **total for a year**, not a monthly equivalent. |
| `yearlyPrice: null` | Monthly-only plan — hide or disable the monthly/yearly toggle. |
| `vatIncluded: false` | Price excludes VAT — add the VAT line in checkout copy. |
| `maxUsers: null` | Unlimited seats. Show "Unlimited users", never `0`. |
| `maxCases: null` | Unlimited cases. Show "Unlimited cases", never `0`. |
| `maxStorageBytes: null` | Unlimited storage. Otherwise **bytes** — divide by `1073741824` for GB (`5368709120` → `5 GB`). |
| `badge` | Ready-made ribbon text ("Most popular"). |
| `isPublic` / `isActive` | Always `true` here (filtered server-side). Ignore them. |

Seed data on a fresh database: `STARTER` 2499/24990 (5 users, 5 GB, unlimited cases), `PROFESSIONAL`
4999/49990 (15 users, 25 GB), `ENTERPRISE` 9999/99990 (50 users, 100 GB), all NPR. **No seeded plan has a
case limit** — set one in the plan editor if the pricing page should advertise it.

There is no "compare plans" endpoint; compare the plans from this call.

### "What's included"

Every plan includes every module, so this list is plan-independent:

`GET /admin/modules/active` (needs `MENU_MANAGEMENT:VIEW`, which a Super Admin has)

```json
{
  "success": true,
  "data": [
    {
      "id": "2b7d...",
      "code": "CASE_MANAGEMENT",
      "name": "Case Management",
      "description": "Cases, hearings, documents",
      "parentId": null,
      "subModules": [],
      "level": 0,
      "displayOrder": 20,
      "icon": "BriefcaseIcon",
      "path": "/cases",
      "isActive": true,
      "permissions": []
    }
  ]
}
```

Fetch once, cache it, render it on every card. Module codes on a fresh database: `CASE_MANAGEMENT`,
`DOCUMENT_MANAGEMENT`, `CLIENT_MANAGEMENT`, `BILLING`, `CALENDAR`, `EMPLOYEE`, `REPORTS`, `AUDIT`,
`PROJECT_MANAGEMENT`, `ROLE_MANAGEMENT`, `FIRM_MANAGEMENT`, `MENU_MANAGEMENT`, `PERMISSION_MANAGEMENT`,
`SCRAPER_MANAGEMENT`, `USER_MANAGEMENT`, `DASHBOARD_MANAGEMENT`, `NOTIFICATION_MANAGEMENT`,
`CONFIGURATION`.

---

## 4. Super Admin — plan management

All of these require a `SUPER_ADMIN` token.

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/super-admin/plans` | All plans, including inactive and private |
| `GET` | `/super-admin/plans/{planId}` | One plan |
| `POST` | `/super-admin/plans` | Create |
| `PUT` | `/super-admin/plans/{planId}` | Update (full replace) |
| `PATCH` | `/super-admin/plans/{planId}/status` | Activate / deactivate |
| `DELETE` | `/super-admin/plans/{planId}` | Delete — refused if a firm is on it |

### Create

```json
{
  "data": {
    "code": "PROFESSIONAL",
    "name": "Professional",
    "tagline": "Everything a growing firm needs.",
    "description": "Long copy for the pricing page.",
    "monthlyPrice": 4999.00,
    "yearlyPrice": 49990.00,
    "currency": "NPR",
    "vatIncluded": false,
    "maxUsers": 15,
    "maxCases": 100,
    "maxStorageBytes": 26843545600,
    "badge": "Most popular",
    "sortOrder": 20,
    "isPublic": true,
    "isActive": true
  }
}
```

Validation, so the form can pre-check instead of waiting for a 400:

- `code` — required, max 30, starts with a letter, letters/digits/underscore only. Stored **uppercase**;
  duplicates are `409`. **Immutable after creation** — do not put it in the edit form.
- `name` — required, max 60, trimmed.
- `monthlyPrice` — required, ≥ 0. `yearlyPrice` — optional, ≥ 0, `null` = monthly-only.
- `currency` — optional, exactly 3 chars, defaults `NPR`, stored uppercase.
- `maxUsers` — optional, **≥ 1**. `null` = unlimited.
- `maxCases` — optional, **≥ 1**. `null` = unlimited.
- `maxStorageBytes` — optional, **≥ 1**. `null` = unlimited. **Bytes** — take GB in the UI and multiply.
- `0` is a 400 for all three limits (`must be greater than or equal to 1`). Unlimited is `null`, never `0`.

`isPublic` / `isActive` default to `true`, `sortOrder` to `0`, `vatIncluded` to `false`.

### Update — it is a PUT, and that matters

A **full replacement** of the editable fields. Send the whole form every time. Nullable fields
(`tagline`, `description`, `yearlyPrice`, `maxUsers`, `maxCases`, `maxStorageBytes`, `badge`) are
**cleared by sending `null`** — an empty input must become `null`, not be omitted.

- `code` is not accepted; it stays as it was.
- `currency: null`, `vatIncluded: null`, `isPublic: null`, `isActive: null`, `sortOrder: null` = leave
  unchanged. Only the three limits really mean "unlimited" when `null`.

**Editing a plan never changes an existing firm.** Limits and prices are snapshotted onto the
subscription at sale time. If a firm should move to the new numbers, convert it to the plan again (see
§6) — the snapshot is refreshed on every convert.

### Activate / deactivate

`PATCH /super-admin/plans/{planId}/status` → `{ "data": { "isActive": false } }`

Deactivating hides the plan from the public catalogue and blocks trials/conversions onto it
(`Plan 'X' is not active`), but existing firms keep working. This is the safe way to retire a plan.

### Delete

`DELETE /super-admin/plans/{planId}`

Deleting a plan a firm is subscribed to is refused with `400`: *"Plan 'X' is in use by at least one firm
— deactivate it instead of deleting it"*. Show that as a warning, not a crash.

---

## 5. Creating a firm on a plan

`POST /super-admin/firms` — one call now creates the firm, its admin, its roles (with permissions), every
module, the subscription and the storage quota, all in one transaction. A failure leaves nothing behind.

```json
{
  "data": {
    "lawFirmCode": "ACHHAM_LAW",
    "name": "Achham Law Chambers",
    "firmType": "FIRM",
    "email": "office@achhamlaw.com",
    "phone": "0912345678",
    "address": "Mangalsen, Achham",
    "jurisdiction": "Sudurpashchim",
    "adminUsername": "achham_admin",
    "adminEmail": "admin@achhamlaw.com",
    "adminMobileNo": "9812345678",
    "adminPassword": "AdminPass123!",
    "adminFullName": "Bishnu Sharma",
    "isTrial": true,
    "trialDays": 14,
    "planCode": "STARTER",
    "billingCycle": "MONTHLY"
  }
}
```

| Field | Rule |
|---|---|
| `lawFirmCode` | Required, uppercase letters/digits/underscore, 3–30. Duplicate → `409`. |
| `name` | Required, 2–100. |
| `adminUsername` / `adminEmail` / `adminMobileNo` | Required, unique platform-wide. Mobile is exactly 10 digits. |
| `adminPassword` | Required, 6–50. The admin is forced to change it at first login. |
| `isTrial` | Defaults to `false`. `true` starts the trial immediately. |
| `trialDays` | Only with `isTrial`. Omit for the platform default (14). Must be within `TRIAL_MIN_DAYS`–`TRIAL_MAX_DAYS` (1–365), otherwise `400`. |
| `planCode` | Optional. **On a trial**, omit to use the platform trial plan (`STARTER`). **On a paid firm**, omit to create the firm with no subscription, and therefore unlimited everything (useful only for internal/unbilled firms). |
| `billingCycle` | `MONTHLY` (default) or `YEARLY`. Anything else → `400`. Only meaningful with a plan. |

Response:

```json
{
  "success": true,
  "message": "Firm created successfully",
  "responseCode": 200,
  "data": {
    "firmId": "44da5ecd-...",
    "lawFirmCode": "ACHHAM_LAW",
    "firmName": "Achham Law Chambers",
    "adminUserId": "9b31...",
    "adminUsername": "achham_admin",
    "message": "Firm created successfully. Share lawFirmCode and credentials with admin."
  }
}
```

The response does **not** include the subscription — read it with `GET /super-admin/firms/{firmId}/trial`
if the next screen needs the trial dates or limits.

What the backend does, so you do not have to orchestrate it:

1. Creates the firm (`TRIAL` or `ACTIVE`), the admin user, and clones the four firm roles **with the
   system role's permissions** (CLIENT excepted — the portal authorises by role).
2. Resolves the plan (must exist and be active).
3. Writes the subscription with plan, price and the **three limits snapshotted**, plus the trial dates.
4. Enables **every active module** for the firm (marked as trial rows during a trial).
5. Sets the storage quota from the plan (`null` → unlimited, not the 5 GB default).

Errors worth handling explicitly:

| HTTP | `message` | When |
|---|---|---|
| 400 | `Plan 'X' is not active` | Plan deactivated between loading the picker and submitting |
| 400 | `billingCycle must be MONTHLY or YEARLY` | Bad cycle |
| 400 | `Trial length must be between 1 and 365 days` | `trialDays` out of range |
| 404 | `Plan not found: X` | Unknown `planCode` |
| 409 | `Firm code 'X' already exists` / `Admin username already exists` / `Admin email already exists` / `Admin mobile number already exists` | Duplicates |

---

## 6. Trials and conversion

### Start a trial on an existing firm

`POST /super-admin/firms/{firmId}/trial` → `{ "data": { "planCode": "STARTER", "days": 45 } }`

Both optional (`days` defaults to 14, `planCode` to the configured trial plan). Same 1–365 rule, values
are rejected, never clamped. Refused with `400` if the firm already has a running trial or an active
subscription — extend or convert instead.

Side effects: subscription row in `TRIAL` with the limits snapshotted, **every module enabled**, storage
quota from the plan, firm flagged as a trial.

### Read

`GET /super-admin/firms/{firmId}/trial` — `404` when the firm has no subscription.

```json
{
  "success": true,
  "data": {
    "firmId": "44da5ecd-...",
    "planCode": "STARTER",
    "planName": "Starter",
    "status": "TRIAL",
    "trialDays": 45,
    "trialStartedAt": "2026-11-17T12:40:00",
    "trialEndsAt": "2027-01-01T12:40:00",
    "graceEndsAt": "2027-01-04T12:40:00",
    "endsAt": null,
    "daysRemaining": 45,
    "maxUsers": 5,
    "maxCases": null,
    "maxStorageBytes": 5368709120,
    "currency": "NPR",
    "monthlyPrice": 2499.00,
    "yearlyPrice": 24990.00
  }
}
```

- `status` — `TRIAL`, `ACTIVE`, `EXPIRED`, `CANCELLED`.
- The three limits are **what this firm bought**, not the current plan row. Show these, never re-derive
  them from `GET /super-admin/plans`.
- `daysRemaining` is whole days rounded down, floored at 0 — use `trialEndsAt` / `graceEndsAt` for
  anything a human reads.

### Extend

`PUT /super-admin/firms/{firmId}/extend-trial` → `{ "data": { "additionalDays": 15 } }`

Adds to the current end date if the trial is running, otherwise to today. Accumulates `trialDays`
(total granted). Response `data` is `null` — re-fetch.

### Convert to a paid plan

`POST /super-admin/firms/{firmId}/subscription/convert`
→ `{ "data": { "planCode": "PROFESSIONAL", "billingCycle": "YEARLY" } }`

- Requires an existing subscription (`404` otherwise).
- `billingCycle`: `MONTHLY` (default) or `YEARLY`.
- **This is the upgrade path.** It re-snapshots price **and limits** from the new plan, enables every
  module, re-applies the storage quota, sets `endsAt` (today + 1 month/year) and marks the firm `ACTIVE`.
  The next create after an upgrade is allowed if the new limit is higher — existing over-limit rows are
  never deleted or deactivated.
- It records the subscription only; **it does not take a payment**.

---

## 7. Firm-facing data and the grace period

There is still **no** `GET /firm/subscription` for firm users. What you have today from the firm payloads:
`status` (`TRIAL`/`ACTIVE`/`SUSPENDED`/`EXPIRED`), `isTrial`, `trialDays`, `trialExpiresAt`.

`firm.trialExpiresAt` is **trial end + grace**, not the trial end. The subscription has the truth:
`trialEndsAt` ("trial ends 1 Jan") and `graceEndsAt` ("you can still use everything until 4 Jan").

Suspension runs as a **daily 09:00 job**, so `daysRemaining === 0` does not mean locked out — the lock
lands at the next run.

---

## 8. Screens to build

**Pricing page (public)** — `GET /plans`. Cards from `name` / `tagline` / `badge` / prices, the three
limits with "Unlimited" for `null`, and the shared module list from `/admin/modules/active`. Monthly-yearly
toggle only when `yearlyPrice` is not null.

**Super Admin → Plans list** — `GET /super-admin/plans`, inactive plans greyed out, toggle wired to
`PATCH .../status`.

**Super Admin → Plan editor** — create `POST`, edit `PUT`. Three number inputs plus an "Unlimited"
switch per limit (switch on → send `null`). No module picker. Show a note: "Changes apply to new sales
only; existing firms keep their snapshot."

**Super Admin → Create firm** — the form in §5. Plan dropdown from `GET /super-admin/plans` filtered to
`isActive`, a trial/paid switch, `trialDays` when trial (default 14, hint "1–365"), billing cycle when
paid. After success, route to the firm and read `GET .../trial` for dates and limits.

**Super Admin → Firm → Trial panel** — `GET .../trial` (404 = no subscription → show the start form),
extend button, convert dialog. Re-fetch after every action; never compute dates client-side.

**Firm-side limit UX** — seat/case limit banners, upgrade CTA and the exact error messages: see
[`Limits.md`](./Limits.md).

---

## 9. Quick end-to-end check (curl)

```bash
BASE=http://localhost:6969/api/v1
SA="Authorization: Bearer <super-admin-token>"

# public catalogue (no token)
curl "$BASE/plans"

# what every plan includes
curl -H "$SA" "$BASE/admin/modules/active"

# a plan with a case limit
curl -X POST -H "$SA" -H "Content-Type: application/json" \
  -d '{"data":{"code":"TRIAL_FLOW","name":"Trial Flow","monthlyPrice":1000.00,"maxUsers":3,"maxCases":2,"maxStorageBytes":1073741824}}' \
  "$BASE/super-admin/plans"

# firm on that plan, 14-day trial
curl -X POST -H "$SA" -H "Content-Type: application/json" \
  -d '{"data":{"lawFirmCode":"ACHHAM_LAW","name":"Achham Law","adminUsername":"achham_admin","adminEmail":"admin@achhamlaw.com","adminMobileNo":"9812345678","adminPassword":"AdminPass123!","adminFullName":"Bishnu Sharma","isTrial":true,"trialDays":14,"planCode":"TRIAL_FLOW"}}' \
  "$BASE/super-admin/firms"

# its snapshot
curl -H "$SA" "$BASE/super-admin/firms/<firmId>/trial"

# upgrade / convert
curl -X POST -H "$SA" -H "Content-Type: application/json" \
  -d '{"data":{"planCode":"PROFESSIONAL","billingCycle":"YEARLY"}}' \
  "$BASE/super-admin/firms/<firmId>/subscription/convert"
```

---

## 10. Known gaps — do not build on these yet

1. **No `GET /firm/limits`** (usage vs limit for seats/cases). Derive counts from the list endpoints for
   now, or ask for the endpoint — see `Limits.md` §6.
2. **No firm-facing subscription endpoint** (§7).
3. **No per-firm limit override.** The only way to change a live firm's limits is to convert it to a plan
   with different numbers.
4. **No auto-expiry on the subscription row.** The scheduler suspends the *firm*; the row stays `TRIAL`
   until someone converts or extends. Use `GET .../trial` + `graceEndsAt`.
5. **No payment.** Converting records the plan and period only.
