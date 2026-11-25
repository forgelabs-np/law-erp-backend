# Plan limits — frontend guide

A plan sells exactly three things: **active seats**, **active cases** and **storage**. Every plan grants
every module, so there is no module entitlement to show and nothing to unlock by upgrading except these
three numbers.

Read this together with [`Pricing.md`](./Pricing.md) (plans, trials, creating a firm on a plan).

**Base URL:** `http://localhost:6969` in dev. Paths below are relative to `/api/v1`.
Every POST/PUT/PATCH body is wrapped in `data`; every response is `{ success, message, responseCode, data }`.

---

## 1. The three limits

| Limit | Field | Counted as | Freed by |
|---|---|---|---|
| Seats | `maxUsers` | **Active staff users of the firm, the firm admin included.** Clients never count. | Deactivating a user |
| Cases | `maxCases` | **Matters with status `ACTIVE`.** Court cases filed under a matter (appeals, transfers) never count. | Closing (`CLOSED`) or shelving (`DORMANT`) a matter |
| Storage | `maxStorageBytes` / `quotaBytes` | Bytes actually stored. | Deleting documents |

`null` means **unlimited** on all three. Never render `null` as `0` — render "Unlimited".

## 2. Counting rules, precisely

- **Seats** = `count(users where firm = this firm, active = true, userType != CLIENT)`. That is the firm
  admin (`FIRM`) plus every employee (`FIRM_USER`). A 5-seat plan therefore holds the admin **plus four**
  employees. Deactivating an employee frees the seat; the row stays.
- **Cases** = `count(matters where firm = this firm, status = ACTIVE)`. `DORMANT` and `CLOSED` matters
  occupy nothing. A matter is the client engagement — filing an appeal adds a court case inside it and
  costs no slot. That is deliberate: firms must never be discouraged from recording appeals.
- **Storage** is the quota that is actually enforced, which is normally the plan's number but can be set
  by hand by the platform admin. Always show the value from the API, not the plan row.

## 3. Where the numbers come from

Limits are **snapshotted onto the subscription at sale time** (`firm_subscriptions`), next to the price.

- **Editing a plan changes nothing for existing firms.** New sales only.
- **A firm with no subscription is unlimited** — that is how internal/unbilled firms created without a
  plan behave.
- **Converting a firm to a plan re-snapshots price and limits.** That is the upgrade path.
- There is no per-firm limit override today; an upgrade is the only way to raise a live firm's limits.

## 4. What is blocked, and what never is

Only **creating** is guarded. There are two guards in the backend:

- creating an employee (`POST /firm/employees`) — seat limit
- creating a matter (`POST /firm/matters`) — case limit

Storage is guarded at upload by the existing quota check.

**Never blocked:** closing a matter, reopening a matter, deactivating/reactivating a user, editing
anything, adding a court case to an existing matter, reading, exporting. A downgraded firm keeps every
row it already has — nothing is deleted or deactivated behind the user's back. Reactivating an employee
while the firm is at its cap is allowed; the next *create* is what fails.

## 5. Error contract

Both limit errors are `400` with a human message. Match the **prefix**, not the whole string, because the
numbers change:

| HTTP | `message` |
|---|---|
| 400 | `Seat limit reached: 3 of 3 active users. Deactivate a user or upgrade the plan.` |
| 400 | `Case limit reached: 2 of 2 active cases. Close a matter or upgrade the plan.` |
| 400 | `Storage allocation exceeded: 4 GB of 5 GB used, this file needs 300 MB. Ask your platform administrator for more space.` |

Recommended handling:

1. If `message` starts with `Seat limit reached` or `Case limit reached`, show a **limit banner** with an
   "Upgrade plan" action, not a generic form error. Nothing is wrong with what the user typed.
2. If it starts with `Storage allocation exceeded`, show the numbers and the "contact your platform
   administrator / free space" path.
3. Every other `400` is a validation problem — show it inline on the field.
4. Do **not** pre-block the button client-side from a stale count. The server is the source of truth;
   a stale client will either block a legitimate action or let the user fill a form that 400s.

## 6. Reading limits and usage

### `GET /firm/limits` — firm staff only

The firm's own limits plus live usage. A client-portal token gets `403`; a token with no firm context
gets `403`.

```json
{
  "success": true,
  "message": "Plan limits fetched successfully",
  "responseCode": 200,
  "data": {
    "maxUsers": 5,
    "maxCases": 100,
    "activeUsers": 3,
    "activeCases": 42,
    "quotaBytes": 5368709120,
    "usedBytes": 2147483648,
    "availableBytes": 3221225472,
    "storageUsedPercent": 40.0,
    "unlimitedUsers": false,
    "unlimitedCases": false,
    "unlimitedStorage": false
  }
}
```

| Field | Use |
|---|---|
| `maxUsers` / `maxCases` | The limit. `null` = unlimited. |
| `activeUsers` / `activeCases` | What is consumed right now, counted exactly as §2. |
| `quotaBytes` | Storage allocation in **bytes**. **`0` means unlimited here** (that is the storage service's convention — note it differs from the plan's `null`). Prefer the `unlimitedStorage` flag. |
| `usedBytes` / `availableBytes` / `storageUsedPercent` | Ready for a progress bar. On an unlimited firm, `availableBytes` is `0` and `storageUsedPercent` is `0` — read `unlimitedStorage` and show "2.0 GB used, no limit". |
| `unlimitedUsers` / `unlimitedCases` / `unlimitedStorage` | Booleans so you never have to test `null` / `0` in the view. |

Suggested rendering:

- Seats: `3 of 5 users used` + a bar; hide the bar and show `Unlimited users` when `unlimitedUsers`.
- Cases: `42 of 100 active cases`.
- Storage: `2.0 GB of 5.0 GB` (divide bytes by `1073741824` for GB, `1048576` for MB).
- Warn at ≥ 80%, hard-banner at 100%.

There is no firm-facing "change my plan" endpoint — upgrades are done by the platform admin (see
`Pricing.md` §6). Make the CTA "Contact support / ask for an upgrade" unless you also build the request
flow.

## 7. Firm creation and upgrades (Super Admin side)

Creating a firm with a plan is a single call, `POST /super-admin/firms` with `planCode` (optionally
`billingCycle`) — the backend writes the firm, roles, modules, subscription, snapshot and quota in one
transaction. Full payload, field rules and errors are in `Pricing.md` §5.

Upgrading a live firm is `POST /super-admin/firms/{firmId}/subscription/convert` with the new plan. That
refreshes the snapshot, enables every module and re-applies the storage quota — the firm's
`GET /firm/limits` immediately reports the bigger numbers. It does not take a payment.

Plan editor rule: **changes are not retroactive.** Put that in the UI — "Applies to new sales only;
existing firms keep what they bought."

## 8. Edge cases the UI must not get wrong

| Situation | Correct behaviour |
|---|---|
| Firm downgraded below current usage (20 users on a 10-seat plan) | Show "10 of 20 — over limit" honestly; blocks only new creates. Never suggest deleting people. |
| Matter closed, then reopened | Reopening is allowed; the firm can end up over the case limit and new cases are refused until one is closed. |
| Appeal / transfer filed on an existing matter | Never a limit error — it does not consume a case slot. |
| `maxUsers: null`, `maxCases: null` | "Unlimited", never "0 of 0". |
| Storage `quotaBytes: 0` | Unlimited. Do not render "0 bytes". |
| Trial just started | Limits are already live from the sold plan — the same guards apply during the trial. |
| Admin counted as a seat | A 1-seat plan has **no** room for employees. Say so in the plan copy. |
| Limit reached, user deactivates someone | Next create succeeds — refetch `GET /firm/limits` after the action, do not cache the count. |
| Client-portal user opening `/firm/limits` | `403` by design; the portal does not see billing data. |

## 9. Checklist

- [ ] Plan editor: three number inputs + "Unlimited" toggle per limit → sends `null`.
- [ ] Plan editor: no module picker anywhere.
- [ ] Plan cards: show seats / cases / storage, "Unlimited" for null.
- [ ] Create-firm form: plan dropdown (active plans only), trial/paid switch, `trialDays` (1–365,
      default 14) on trial, `billingCycle` on paid.
- [ ] Create-employee and create-matter submit handlers: recognise the two limit prefixes → banner +
      upgrade CTA, keep the filled form.
- [ ] A "Your plan" section for firm staff using `GET /firm/limits`, refetched after every create and
      every deactivation/close.
- [ ] Never derive, cache or hard-code the limits from the plan catalogue.

## 10. Known gaps

1. **No self-serve upgrade** for firm admins — only the platform admin can convert a firm.
2. **No per-firm override** — the plan is the only lever.
3. **No warning notifications** near a limit; only the hard 400 at create time.
4. **Limits are not in `/me`**, so the sidebar cannot show "2 seats left" without calling
   `GET /firm/limits`.
