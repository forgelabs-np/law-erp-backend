# Scraper → Notification Flow (Frontend Guide)

This document describes how a court hearing for one of **our tracked cases** becomes a
notification the frontend can surface, which endpoints expose it, and what is (and is
not) wired up today. It complements `docs/scraper-module.html` (the scraper pipeline)
and `docs/notification-module.md` (the in-app bell/email system).

> Status: the scraper's notification channel is currently a **log stub**
> (`LogNotificationDispatcher`). It logs `[scraper-notify:log]` only and is **not** yet
> wired to the in-app `NotificationModule` or email channel. The frontend should read
> matches from the REST endpoints below; do not expect a bell badge or email from the
> scraper today.

---

## 1. End-to-end flow

```
1. Register a case for tracking
   POST /api/v1/scraper/admin/link-court-case
        { courtId, courtCaseNumber, caseNoInternal, clientId }
   → creates/updates a row in scraper_client_cases (status ACTIVE)
   → that court becomes "active" and gets scraped automatically

2. Scheduled scrape (or manual admin trigger)
   Daily 10:05 Mon–Fri  →  runDailyScrape() for every active court
   Weekly 10:15 Mon      →  runWeeklyScrape() for every active court
   Manual                →  POST /api/v1/scraper/admin/scrape?courtId=&mode=daily|weekly&date=
        → fetch court site → parse → upsert scraper_daily_hearings / scraper_weekly_hearings

3. Match (runs automatically at the END of a full scheduled run)
   HearingMatchingService.matchAndNotify()
        → active client cases × ingested hearings on (courtId, caseNoInternal)
        → for today/upcoming hearing dates
        → insert new rows into scraper_hearing_matches (deduped)
        → dispatchPending()  →  NotificationDispatcher.dispatch(recipient=clientCaseId, subject, body)
        → on success: HearingMatch.notified = true

4. Frontend reads
   GET /api/v1/cases/{caseNoInternal}/matches          → all matches for a case
   GET /api/v1/cases/matches/unnotified                → queue not yet dispatched
   GET /api/v1/cases/{caseNoInternal}/hearing-status   → upcoming + history from our DB
```

### Important asymmetry
- `matchAndNotify()` runs only inside the **scheduler's full** daily/weekly runs
  (`ScraperService.runDailyScrape` / `runWeeklyScrape`).
- The **admin per-court** endpoints (`runDailyScrapeForCourt` / `runWeeklyScrapeForCourt`,
  behind `POST /scraper/admin/scrape`) do **not** call `matchAndNotify()`. They ingest rows
  only. To exercise matching after a manual scrape, run the full scheduled job or wait for
  the next cron tick. (Operators can also invoke `matchAndNotify` via a manual trigger if
  one is added later.)
- A slow/failed scrape never blocks matching: matching reads whatever is already ingested.

---

## 2. Registering a tracked case

### `POST /api/v1/scraper/admin/link-court-case`
Permission: `SCRAPER_MANAGEMENT:CREATE`.

Body (bare JSON object — **not** the `{ data: {...} }` envelope):

```json
{
  "courtId": 39,
  "courtCaseNumber": "083-FN-0858",
  "caseNoInternal": "39-083-03184",
  "clientId": "132e6553-a642-4691-8c87-05fe972c0ef9"
}
```

- `courtId` — site court id (39 = Kathmandu District Court). Get the list from
  `GET /api/v1/scraper/admin/courts`.
- `courtCaseNumber` — the display form shown on the court site (e.g. `083-FN-0858`).
- `caseNoInternal` — the court-scoped form in parentheses (e.g. `39-083-03184`). This is what
  matching and all read endpoints key on.
- `clientId` — UUID of the client (firm's client record) this case belongs to.

Returns the `ClientCase` row. The case is created with status `ACTIVE`; only `ACTIVE` cases
drive which courts get scraped and which cases get matched.

If you do not yet have the internal number, fetch it first with
`GET /api/v1/cases/live-detail?courtId=39&caseNo=083-FN-0858` (returns `caseNoInternal`).

### `GET /api/v1/scraper/admin/client-cases/{clientId}`
Returns all tracked cases for a client (permission `SCRAPER_MANAGEMENT:VIEW`).

---

## 3. Reading matches (the notification surface)

### `GET /api/v1/cases/{caseNoInternal}/matches`
Returns every `HearingMatch` for that case, newest first. Permission is implicitly the same
as the hearing-status read (FIRM_ADMIN / ADVOCATE / PARALEGAL). Super admins are unscoped.

Response item shape (`HearingMatchDto`):

```json
{
  "id": 12,
  "clientCaseId": 5,
  "courtId": 39,
  "caseNoInternal": "39-080-06442",
  "hearingDateBs": "2083-08-16",
  "hearingDateAd": "2026-12-02",
  "bench": "इजलाश 3",
  "serialNo": "12",
  "judgeName": "श्री ...",
  "orderType": "पूरक",
  "subject": "लेनदेन",
  "plaintiff": "...",
  "defendant": "...",
  "caseNoBs": "080-CP-0956",
  "source": "DAILY",
  "matchedAt": "2026-12-02T10:05:12",
  "notified": true
}
```

Use `notified` to know whether the dispatcher has fired for this match. A match with
`notified=false` is still pending (dispatch failed or hasn't run yet) — it will be retried on
the next `matchAndNotify()` run.

### `GET /api/v1/cases/matches/unnotified`
Returns every `HearingMatch` in the system where `notified=false` (the queue the dispatcher
has not yet sent). Useful for an admin "pending notifications" view. Permission:
`SCRAPER_MANAGEMENT:VIEW`.

### `GET /api/v1/cases/{caseNoInternal}/hearing-status?date=`
DB-only read of upcoming + past hearings for the case (no live scrape). Optional BS date
filters to that one day. Shape: `{ caseNoInternal, caseNoBs, courtId, courtName, upcoming[], history[] }`.

---

## 4. What the notification actually is today

- `NotificationDispatcher` is an interface with a single `LogNotificationDispatcher`
  implementation that logs:
  ```
  [scraper-notify:log] to=<clientCaseId> | Hearing scheduled: <hearingDateBs> | Court <courtId> · case <caseNoInternal> (<caseNoBs>) · judge <judgeName> · <orderType>
  ```
- It is **not** connected to the in-app notification module (`NotificationModule`) nor to email.
  So:
  - No bell badge, no in-app feed row, no email is produced by the scraper today.
  - The recipient passed is the **clientCaseId as a string**, not a user id.
- Delivery is **at-least-once**: `notified` is set to `true` only after a successful dispatch.
  A broken channel never loses a match and never blocks matching; the match is retried next run.

### Wiring it to real delivery later
To make the scraper feed the in-app/email system, implement a new `NotificationDispatcher`
bean that, inside `dispatch(recipient, subject, body)`, resolves the client case → client →
firm users and publishes a `NotificationEvent` (e.g. type `HEARING_REMINDER`, referenceType
`COURT_CASE`) through `ApplicationEventPublisher`, or calls `EmailServiceImpl`. Because the
interface is the only seam, no other code changes. The log stub can remain as a fallback.

Note that the in-app `NotificationModule` already has a separate `HearingReminderServiceImpl`
(T-1, 08:00) that creates `HEARING_REMINDER` alerts for hearings stored in the case-management
tables. The scraper's matches are a distinct data source; decide whether to dedupe against
those before wiring.

---

## 5. Manual scrape triggers

### `POST /api/v1/scraper/admin/scrape`
Permission: `SCRAPER_MANAGEMENT:CREATE`.

Query params:
- `courtId` (required) — site court id.
- `mode` (optional, default `daily`) — `daily` or `weekly`.
- `date` (optional, BS `yyyy-MM-dd`, daily only; defaults to today).

Returns `{ courtId, success, rows, error }`. Ingests rows only (no match/notify).

### `POST /api/v1/scraper/admin/export`
Regenerates the weekly CSV for the previous Mon–Sun window. Returns the file name.

---

## 6. Frontend consumption checklist

1. **Register a case** via `link-court-case` (or DB seed). The court becomes active and is
   scraped on the next cron tick.
2. **Show a case's hearing status** by calling
   `GET /api/v1/cases/{caseNoInternal}/hearing-status` when a case screen opens (fast, DB-only).
3. **Show matches / "was this case on the list?"** via
   `GET /api/v1/cases/{caseNoInternal}/matches`. Poll or refresh after a scrape.
4. **Admin "pending notifications"** view via `GET /api/v1/cases/matches/unnotified`.
5. **Do not** expect a bell badge or email from the scraper today; surface matches in the case
   UI instead. When real delivery is wired, treat `notified=true` as "delivered".
6. **Super admin** can read matches for any case (including SA-created ones with no firm) —
   the read endpoints are unscoped for SA. Firm users are scoped to their firm's cases.

---

## 7. Known limitations

- No CRUD endpoint to edit/deactivate a tracked case's status (only `link-court-case`
  create/update). Deactivation is a DB operation today.
- Admin per-court scrape does not trigger matching/notify.
- Notification channel is log-only (see §4).
- `083-FN-0858`-style decided cases never produce a match: they have no future hearing, so
  they never appear on a daily/weekly cause list. Only cases with an upcoming hearing notify.
- Site lists are published around 21:00 NPT; scraping before that yields 0 rows (expected,
  not an error).