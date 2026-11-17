# Plans, Pricing & Trials — frontend guide

Everything the frontend needs for the pricing page, the Super Admin plan editor, and the new per-firm
trial flow.

**Base URL:** `http://localhost:6969` in dev, the API host in production. All paths below are relative to
`/api/v1`.

---

## 1. What changed (read this first)

If you built against last week's plans work, three things are different:

| | Before | Now |
|---|---|---|
| Trial length | `trialDays` was a **column on the plan** — every plan payload had it | **Gone.** A trial is per firm: Super Admin types the days when starting it (7, 15, 30, 60, anything) |
| Starting a trial | The trial was baked into firm creation | `POST /super-admin/firms/{firmId}/trial` |
| Extending a trial | Moved firm dates only | Moves the subscription **and** the firm dates |
| Converting | `convert-to-permanent` on the firm | `POST /super-admin/firms/{firmId}/subscription/convert` with a plan + billing cycle |
| Subscription state | Nowhere — only `firm.isTrial` / `firm.trialExpiresAt` | Real record: plan, price snapshot, status, dates |

Practical consequences:

- **`plan.trialDays` no longer exists.** Remove it from the plan editor form and from pricing cards. If
  your code does `plan.trialDays`, it is `undefined` now.
- Anything that says "14-day free trial" on the public pricing page is **copy**, not data — there is no
  public endpoint that returns the trial length. Keep it as static text, or ask for a public config
  endpoint if you need it dynamic.
- `firm.trialExpiresAt` now means **trial end + grace** (see §6). For "your trial ends on X" use the
  subscription endpoint, not the firm.

---

## 2. Response envelope and errors

Every response is wrapped.

Success:

```json
{
  "success": true,
  "message": "Plans fetched successfully",
  "responseCode": 200,
  "data": { }
}
```

Error (same shape, `data` is absent, real HTTP status is set):

```json
{
  "success": false,
  "message": "Trial length must be between 1 and 365 days",
  "responseCode": 400
}
```

- `responseCode` always mirrors the HTTP status: `200`, `400`, `401`, `403`, `404`, `409`.
- Show `message` directly to the user — it is written for humans ("Firm already has an ongoing trial or
  subscription; extend it instead").
- **Every POST / PUT / PATCH body must be wrapped in `data`:** `{ "data": { ... } }`. A raw body is a 400.
  GET requests have no body.
- Auth: `Authorization: Bearer <token>`. `401` = not logged in / token expired, `403` = logged in but not
  allowed.
- Timestamps are ISO-8601 **without** a timezone offset (`2026-12-01T09:00:00`), server-local time.

---

## 3. Public pricing page

### `GET /plans` — no auth

This is the only endpoint the pricing page needs. It is public on purpose (it is whitelisted in Spring
Security), so it works before anyone has an account.

Returns **active and public** plans only, already sorted by `sortOrder`, then by monthly price. You do
not need to sort or filter client-side.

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
      "maxStorageBytes": 5368709120,
      "badge": null,
      "sortOrder": 10,
      "isPublic": true,
      "isActive": true,
      "modules": [
        { "moduleId": "2b7d...", "moduleCode": "CASE_MANAGEMENT", "moduleName": "Case Management" }
      ],
      "createdAt": "2026-11-16T10:12:31",
      "updatedAt": "2026-11-16T10:12:31"
    }
  ]
}
```

Field rules for rendering:

| Field | Meaning |
|---|---|
| `monthlyPrice` / `yearlyPrice` | Plain numbers in `currency`. `yearlyPrice` is the **total for a year**, not a monthly-equivalent. |
| `yearlyPrice: null` | Monthly-only plan — hide the monthly/yearly toggle for this plan, or disable it. |
| `vatIncluded: false` | Price **excludes** VAT — add the VAT line in checkout copy. |
| `maxUsers: null` | Unlimited seats. Show "Unlimited users", never `0`. |
| `maxStorageBytes: null` | Unlimited storage. Otherwise it is **bytes** — divide by `1073741824` for GB (`5368709120` → `5 GB`). |
| `badge` | Ready-made ribbon text ("Most popular"), free to render as-is. |
| `modules` | What the plan includes — perfect for the feature list. Use `moduleName` for display, `moduleCode` if you need to map to your own icons. |
| `isPublic` / `isActive` | Always `true` here (filtered server-side). Ignore them. |

Seed data, so you know what to expect on a fresh database: `STARTER` 2499/24990, `PROFESSIONAL`
4999/49990, `ENTERPRISE` 9999/99990, all in NPR. **Seeded plans have no modules attached** — a Super
Admin assigns them. So if the feature list looks empty, that is data, not a bug.

There is no "compare plans" endpoint. Compare the plans you get from this one call.

---

## 4. Super Admin — plan management

All of these require a `SUPER_ADMIN` token. They are also visible in Swagger outside production.

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/super-admin/plans` | All plans, including inactive and private ones |
| `GET` | `/super-admin/plans/{planId}` | One plan |
| `POST` | `/super-admin/plans` | Create |
| `PUT` | `/super-admin/plans/{planId}` | Update (full replace) |
| `PATCH` | `/super-admin/plans/{planId}/status` | Activate / deactivate |
| `DELETE` | `/super-admin/plans/{planId}` | Delete |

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
    "maxStorageBytes": 26843545600,
    "badge": "Most popular",
    "sortOrder": 20,
    "isPublic": true,
    "isActive": true,
    "moduleIds": ["2b7d...", "9c1a..."]
  }
}
```

Validation, so the form can pre-check instead of waiting for a 400:

- `code` — required, max 30, must start with a letter, letters/digits/underscore only. Stored
  **uppercase**; a duplicate code is a `409` (`A plan with code 'X' already exists`). **Immutable after
  creation** — do not put it in the edit form, or send it and it will be ignored.
- `name` — required, max 60. Leading/trailing spaces are trimmed.
- `monthlyPrice` — required, ≥ 0.
- `yearlyPrice` — optional, ≥ 0. `null` = monthly-only plan.
- `currency` — optional, exactly 3 chars, defaults to `NPR`, stored uppercase.
- `maxUsers` — optional, ≥ 1. `null` = unlimited.
- `maxStorageBytes` — optional, ≥ 1. `null` = unlimited. **Bytes**, so the UI should take GB and multiply.
- `moduleIds` — optional array of module UUIDs. An unknown id returns 404 `Module not found: <id>` and
  the whole create fails — nothing is silently dropped.

`isPublic` defaults to `true`, `isActive` defaults to `true`, `sortOrder` defaults to `0`. `vatIncluded`
defaults to `false`.

### Update — it is a PUT, and that matters

This is a **full replacement** of the editable fields. Send the whole form every time. Fields that are
nullable by design (`tagline`, `description`, `yearlyPrice`, `maxUsers`, `maxStorageBytes`, `badge`) are
**cleared by sending `null`** — so an empty input must become `null`, not be omitted.

Differences from create:

- `code` is not accepted — it stays as it was.
- `moduleIds: null` (or omitted) = **leave the current modules alone**. `[]` = remove all modules. This is
  deliberate: fixing a price must not wipe entitlements.
- `currency: null`, `vatIncluded: null`, `isPublic: null`, `isActive: null`, `sortOrder: null` = leave
  unchanged (only `maxUsers` / `maxStorageBytes` really mean "unlimited" when null).

### Activate / deactivate

`PATCH /super-admin/plans/{planId}/status`

```json
{ "data": { "isActive": false } }
```

Deactivating hides the plan from the public catalogue and blocks starting a trial / converting onto it
("Plan 'X' is not active") — but **existing firms keep working**, because their modules live on the firm,
not on the plan. This is the safe way to retire a plan.

### Delete

`DELETE /super-admin/plans/{planId}` removes the plan and its module links.

**Do not delete a plan that a firm is subscribed to.** `firm_subscriptions` points at the plan, so the
database blocks it and you get a 409 "A record with this data already exists" — not a friendly message.
Deactivate instead.

### Modules for the picker

The plan editor needs the module list:

`GET /api/v1/admin/modules/active` (not under `/super-admin`, and it needs the `MENU_MANAGEMENT:VIEW`
permission — a Super Admin has it).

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

Build the checkbox tree from `parentId` / `subModules`. **You only tick top-level modules when saving** —
the backend automatically adds every child module of a ticked parent (both to the plan and, at trial
start, to the firm). `icon` and `path` come from the backend, so your plan cards can match the sidebar.

Module codes on a fresh database: `CASE_MANAGEMENT`, `DOCUMENT_MANAGEMENT`, `CLIENT_MANAGEMENT`,
`BILLING`, `CALENDAR`, `EMPLOYEE`, `REPORTS`, `AUDIT`, `PROJECT_MANAGEMENT`, `ROLE_MANAGEMENT`,
`FIRM_MANAGEMENT`, `MENU_MANAGEMENT`, `PERMISSION_MANAGEMENT`, `SCRAPER_MANAGEMENT`, `USER_MANAGEMENT`,
`DASHBOARD_MANAGEMENT`, `NOTIFICATION_MANAGEMENT`, `CONFIGURATION`.

---

## 5. Trials — the new bit

A trial is: **one firm + one plan + a number of days you choose**. It is not a plan property, and it is
not tied to firm creation.

### Start a trial

`POST /super-admin/firms/{firmId}/trial`

```json
{ "data": { "planCode": "STARTER", "days": 45 } }
```

Both fields are optional:

- `days` — omit and the server uses `TRIAL_DEFAULT_DAYS` (14 on a fresh install). Must be between
  `TRIAL_MIN_DAYS` (1) and `TRIAL_MAX_DAYS` (365). So 7, 15, 30, 60, 45, 90 all work — that is the
  point of this change. Values outside the range are a 400, **not** clamped.
- `planCode` — omit and the server uses `TRIAL_PLAN_CODE` (`STARTER` on a fresh install). This is the
  plan the firm gets during the trial, so the trial experience matches a real Starter customer.

The endpoint is on the **firm** path, because a trial always belongs to a firm. Two firms can run 7 and
60 days side by side.

What the backend does (you do not have to do any of it):

1. Creates or reuses the firm's subscription row, status `TRIAL`, with the plan's price **snapshotted**.
2. Enables the plan's modules on the firm (plus child modules) and disables anything outside the plan.
3. Sets the firm's storage quota from the plan (unlimited plan → unlimited, not 5 GB).
4. Sets the firm `status` to `TRIAL` and flags it as a trial.

Response (`TrialResponse`), which is also what `GET .../trial` returns:

```json
{
  "success": true,
  "message": "Trial started successfully",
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
    "maxStorageBytes": 5368709120,
    "currency": "NPR",
    "monthlyPrice": 2499.00,
    "yearlyPrice": 24990.00
  }
}
```

Errors you will actually hit:

| HTTP | `message` | When |
|---|---|---|
| 400 | `Firm already has an ongoing trial or subscription; extend it instead` | Firm is currently `TRIAL` or `ACTIVE`. Use extend or convert. |
| 400 | `Trial length must be between 1 and 365 days` | `days` outside the configured range |
| 400 | `Plan 'X' is not active` | Trial plan deactivated |
| 404 | `Plan not found: X` | Wrong `planCode` |
| 404 | `Firm not found` | Wrong `firmId` |
| 404 | `No trial or subscription for this firm` | `GET` on a firm that never had a trial |

### Read a firm's subscription

`GET /super-admin/firms/{firmId}/trial`

Same shape as above. `status` is one of:

- `TRIAL` — trial running (or past its end but still consuming grace)
- `ACTIVE` — on a paid plan
- `EXPIRED` — ended
- `CANCELLED` — cancelled

`daysRemaining` is whole days, rounded **down**, and floored at 0 — so it is `0` on the last day (don't
use it as "still active"; use `status`), and on the very first read after starting a trial it can be one
lower than `trialDays` because the partial current day is dropped. Use `trialEndsAt` / `graceEndsAt` for
anything the user reads.

### Extend a trial

`PUT /super-admin/firms/{firmId}/extend-trial`

```json
{ "data": { "additionalDays": 15 } }
```

- Adds days **to the current end date** if the trial is still running, otherwise **to today** (so
  extending an expired trial restarts it).
- Also accumulates `trialDays` (14 + 15 = 29), which is the total granted, not the remainder.
- An `EXPIRED` subscription goes back to `TRIAL`.
- Same validation as the old endpoint: `additionalDays` ≥ 1. `data` is `null` in the response — just
  re-fetch `GET .../trial` to show the new date.

### Convert to a paid plan

`POST /super-admin/firms/{firmId}/subscription/convert`

```json
{ "data": { "planCode": "PROFESSIONAL", "billingCycle": "YEARLY" } }
```

- `billingCycle` — optional, `MONTHLY` (default) or `YEARLY`, case-insensitive. Anything else is a 400
  `billingCycle must be MONTHLY or YEARLY`.
- The plan can be the trial plan (trial → Starter) or a bigger one (trial → Professional/Enterprise).
  Modules and quota are re-synced either way, so upgrading adds modules immediately.
- Requires an existing subscription row → 404 if the firm never had a trial.

After converting: `status` becomes `ACTIVE`, `endsAt` is set (today + 1 month or + 1 year), the firm
becomes `ACTIVE`, and the trial fields are cleared.

> Note: this records the subscription. It does **not** take a payment — billing is separate.

---

## 6. What a firm user sees, and the grace period

There is **no** "my current plan" endpoint for a firm user yet. The firm-facing data you can use today
comes from the existing firm/admin payloads:

- `firmStatus` — `TRIAL`, `ACTIVE`, `SUSPENDED`, `EXPIRED`
- `isTrial` — boolean
- `trialDays` — total days granted
- `trialExpiresAt` — **trial end + grace**, not the trial end

That last one is the trap. The subscription (`GET .../trial`) has the truth:

- `trialEndsAt` — when the trial actually ends
- `graceEndsAt` — when access stops (end + 3 days grace, configurable)

So: show "Trial ends 1 Jan" from `trialEndsAt`, and "You can still use everything until 4 Jan" from
`graceEndsAt`. Only use `firm.trialExpiresAt` if that is genuinely what you want to display.

Suspension is a **daily 09:00 job**, not a real-time cutoff:

- The scheduler measures against `firm.trialExpiresAt`, which already includes grace. With the default 3
  days grace and `TRIAL_WARNING_DAYS` = 3, the "trial expiring" warning therefore goes out on the day
  the trial ends (not 3 days before it).
- Once that date has passed, the firm is suspended and its users are blocked on every request.

So the UI cannot assume `daysRemaining === 0` means locked out — the lock lands at the next 09:00 run.

If you build the firm-facing "your plan" screen from the subscription endpoint, remember it is
`SUPER_ADMIN`-only today; a firm admin needs a new endpoint (`GET /firm/subscription`) before that screen
can work. Ask for it rather than calling the super-admin path with a firm token.

---

## 7. Screens to build

**Pricing page (public)** — `GET /plans`. Cards from `name` / `tagline` / `badge` / `monthlyPrice` /
`yearlyPrice` / `modules`; "Unlimited" for null limits; monthly-yearly toggle only when `yearlyPrice`
is not null. No auth, so it can be statically rendered and cached.

**Super Admin → Plans list** — `GET /super-admin/plans`. Show inactive plans too (grey them out) with a
toggle wired to `PATCH .../status`.

**Super Admin → Plan editor** — create via `POST`, edit via `PUT`. Module checkboxes from
`GET /admin/modules/active` (top-level only), read `moduleIds` from `plan.modules[].moduleId`. Remember:
PUT replaces the whole plan, so submit every field, and send `moduleIds: []` only when the admin really
cleared all modules.

**Super Admin → Firm → Trial panel** — `GET .../trial` on open (404 = no trial yet → show the start
form). Start form: plan dropdown from `GET /super-admin/plans` (active only), days input defaulting to 14
with the hint "1–365". Extend button with a days field. "Convert to paid" dialog: plan + monthly/yearly.
After any action, re-fetch — do not compute dates client-side.

---

## 8. Quick end-to-end check (curl)

```bash
BASE=http://localhost:6969/api/v1

# public catalogue, no token
curl "$BASE/plans"

# super admin token
SA="Authorization: Bearer <super-admin-token>"

# see the plans + a plan id
curl -H "$SA" "$BASE/super-admin/plans"

# 45-day trial on Starter
curl -X POST -H "$SA" -H "Content-Type: application/json" \
  -d '{"data":{"planCode":"STARTER","days":45}}' \
  "$BASE/super-admin/firms/<firmId>/trial"

# read it back
curl -H "$SA" "$BASE/super-admin/firms/<firmId>/trial"

# add 15 days
curl -X PUT -H "$SA" -H "Content-Type: application/json" \
  -d '{"data":{"additionalDays":15}}' \
  "$BASE/super-admin/firms/<firmId>/extend-trial"

# convert to Professional, yearly
curl -X POST -H "$SA" -H "Content-Type: application/json" \
  -d '{"data":{"planCode":"PROFESSIONAL","billingCycle":"YEARLY"}}' \
  "$BASE/super-admin/firms/<firmId>/subscription/convert"
```

---

## 9. Known gaps — do not build on these yet

1. **A trial firm can see its modules but actions 403.** New firms get their roles cloned with no
   permissions, so a trial enables the modules while every `require()`-gated action fails until role
   permissions are bootstrapped. Backend fix pending; until then, treat a trial as "modules visible,
   actions limited" and do not demo write flows on a brand-new firm.
2. **No firm-facing subscription endpoint** (see §6).
3. **No auto-expiry on the subscription row.** The scheduler suspends the *firm*; the subscription row
   stays `TRIAL` until someone converts or extends it. Use `GET .../trial` + `graceEndsAt` if you need
   to know whether the trial is really over.
4. **No payment.** Converting records the plan and period only.
