# StaffBook: multi-business mobile product — design

Date: 24 Dec 2026. Status: waiting for owner approval. Nothing is built until approved.

Source of requirements: the product spec the owner pasted on 23 Dec 2026 (referred to below as "the spec"). This document does not repeat the spec's screen lists, salary formulas, attendance rules, subscription states, design system or table list. Those stand as written and the builder must read them there. This document records how the spec is fitted onto the existing StaffBook project, what was decided, and what is left open.

Lines marked **(my call)** were chosen by the designer, not the owner. The owner can overrule any of them.

## 1. Intent

StaffBook today is a single-business web app (Angular + Spring Boot + MySQL + Redis) for staff attendance and salary. The owner wants to turn it into a product he can sell to many small Indian businesses:

- one Flutter mobile app for everybody, Android first;
- he, as super admin, onboards businesses, sets plans and records payments, from the same app;
- each business owner runs staff, attendance and salary for their own business only;
- managers and staff get smaller, role-based screens;
- one mobile number can belong to several businesses with a different role in each.

Why: small shops and workshops want a phone app, not a website, and the owner wants recurring subscription income from many of them rather than a tool for one.

## 2. Goals, non-goals, anti-goals

Goals

- Everything in the spec, built in the spec's seven phases, stopping after each phase for the owner to say "next".
- The existing server is converted in place: the same project, the same server, the same database, existing tables changed rather than replaced.
- The existing web app keeps working, for one business only, until the mobile app covers the same jobs. Then the web app and password login are removed.
- App name stays **StaffBook**.

Non-goals

- A web portal for customers. The web app is a temporary leftover, gets no new features and no redesign.
- In-app purchase, payment links, payment gateway (spec: version 1 records payments made outside the app).
- PF, ESI, TDS and bank payouts as standard features of version 1 (see 6.6 for what happens to the existing ones).
- iOS release. The code must stay iOS-ready (no Android-only plugins without an iOS path), but only Android is built and tested.
- Background location tracking, ever.
- Docker. It is not installed on the owner's machine; the project keeps `run.sh`. **(my call)**

Anti-goals: the product has failed, even if it otherwise works, when any of these happen

- Business A can read, change or export anything of Business B.
- A staff member can see another person's salary.
- The super admin can see staff salaries or selfies.
- A salary figure is wrong by even one rupee against the spec's formulas, or changes after its month is locked.
- Suspending or expiring a business deletes its data.
- Secrets or personal data appear in source code or logs.

## 3. Constraints

- Owner's machine: macOS, Flutter 3.47.7, Android SDK and adb present, Java 21, Node, MySQL 8.4 on private port 33307, Redis on 63800, app on 8080. Ports 3307 and 8081 belong to other programs and must not be touched.
- Existing stack stays: Spring Boot 4.1.4 (spec says 3; staying on 4 avoids a downgrade), Spring Security, Flyway, `JdbcClient`, Spring Session on Redis, Maven. **(my call)**
- Data access stays on `JdbcClient` with SQL; JPA is **not** introduced, although the spec lists it. Reason: every existing query is SQL, converting in place to JPA would be a rewrite with no user-visible gain, and the spec's rule "enforce tenant filtering centrally, including for native queries" has to be solved for SQL either way. **(my call — a deviation from the spec's stack list)**
- The real database `staffbook` is empty (no owner, no staff). The test copy `staffbook_test` holds demo data only. So migrations do not need to preserve real business data, but they must still run cleanly on a database that has rows.
- Flutter side follows the spec's stack: Riverpod, go_router, Dio, Drift, flutter_secure_storage.
- Flutter app follows the spec's design system exactly (flat, Material 3, #1F4FD8, no gradients, no glass). The web app keeps its current gradient look; it is going away.
- The spec's working rules apply: no TODOs, no fake success responses, external services behind an interface with a clearly marked local development version, tests run and shown after each phase, unclear rules are asked before coding.

## 4. Approaches considered

1. **New beside old, same server.** New tables and new server code for the product inside the same project; the old web app and its tables frozen and deleted at parity. Safest for tenant isolation (tenant column designed in from the start), nothing breaks while building; cost is two salary calculators for a while. This was the designer's recommendation.
2. **Convert old tables in place.** Add the tenant column to every existing table, rewrite existing server code to the spec's rules, one set of tables throughout. Cost: every existing query must be made tenant-safe (one miss is a data leak), and the web app is affected from phase 1.
3. **Convert gradually, feature by feature.** Each phase moves one area from old to new. Never two calculators, but the most total work.

**Picked by the owner: 2, convert in place.**

Follow-up decision, also the owner's: the web app is **kept alive with password login** beside OTP login until the mobile app catches up, rather than removed in phase 1. The designer recommended removing it; the owner chose to keep it. Section 6.2 limits the extra risk this brings.

## 5. What exists today (so the builder knows what "in place" touches)

- Server: about 2,300 lines in `backend/src/main/java/com/staffbook/{common,identity,employee,time,payroll,admin}`. One shared query class `common/Store.java`; branch scoping for managers in `common/Scope.java`; URL-pattern role rules in `identity/Security.java`.
- Tables (migrations V1–V7): `staff`, `users` (keyed by `username`, roles OWNER/STAFF plus a `manager` flag), `attendance` (key `staff_id, work_date`), `punch`, `advances`, `payslips`, `salary_revision`, `adjustment`, `settings` (single row, id 1), `shift`, `holiday`, `branch`, `leave_request`, `notice`, `audit_log`.
- Money is stored as integers. Monthly pay uses salary ÷ 30. Pay run states are DRAFT, FINALISED (can be reopened), PAID. PF, ESI, professional tax, a compliance report and a bank payout file exist.
- Login is username + password, session cookie in Redis, CSRF protection, lockout. The first owner is created by a setup call allowed only from localhost.
- A Redis cache key `cache:home` and the single `settings` row are global, i.e. written on the assumption of one business.
- The owner can download an encrypted backup of the whole database from the web app.
- Tests: 17 passing (API flow, payroll, PDF, work time, backup encryption).

## 6. Decisions

### 6.1 Tenancy

- A business is a row in `tenants`. Every business-owned table gets `tenant_id BIGINT NOT NULL`, and every index and unique key on those tables starts with `tenant_id` (spec).
- Platform tables without `tenant_id`: `users`, `plans`, `devices`, refresh tokens, OTP records, platform `audit_logs` entries made by the super admin.
- Child tables reference parents with composite foreign keys `(tenant_id, parent_id)`, so the database itself refuses a row that points at another business's staff, branch or shift. **(my call)**
- The single-row `settings` table becomes one row per tenant. Unique names (for example branch name) become unique per tenant.
- The tenant always comes from the verified login (token or session), never from the request body or URL (spec). Ids in URLs are only ever looked up together with the caller's tenant; a row of another tenant answers 404, the same as a row that does not exist.
- Central enforcement: one request-scoped `Caller` (user id, tenant id, role, allowed branch ids) is built by the security layer. All business SQL goes through one tenant-aware gateway that binds the tenant from `Caller`; controllers and services cannot pass a tenant in. How the gateway is shaped is the builder's choice (section 8), but two safety nets are required:
  1. an automated test that fails the build when any SQL statement touching a business-owned table lacks a `tenant_id` condition;
  2. a cross-tenant test for every endpoint: Business A's login tries to read, change and export Business B's rows and must fail.
- Redis keys that hold business data are prefixed with the tenant id. `cache:home` becomes per tenant.
- All `tenant_id` columns are added in **phase 1**, to every existing table, even those whose features are reworked in later phases. Isolation is not phased. Renaming and reshaping tables towards the spec's table list (for example `payslips` into `payroll_runs` / `payroll_items`, `salary_revision` into `salary_structures`, `notice` into `notifications`) happens in the phase that owns that feature, with the web app patched in the same phase. **(my call)**

### 6.2 Identity and login

- `users` becomes a person: numeric id, mobile number (unique), name; `username` and `password_hash` stay as optional columns used only by the web app until it is removed.
- `memberships` joins a user to a tenant with a role: OWNER, MANAGER or STAFF, plus the staff record for MANAGER and STAFF. A manager's assigned branches live in a small join table `membership_branches` (not in the spec's table list; needed because the spec says "assigned branches", plural). **(my call)**
- SUPER_ADMIN is a flag on the user, not a membership. The first super admin is created from the server machine with `./run.sh super-admin <mobile>`, in the same style as today's `./run.sh owner-password`. There is no API to create one. **(my call)**
- Mobile login: mobile number, OTP, then the list of the user's businesses (business switcher). Tokens:
  - access token: short-lived (15 minutes), signed, carries user id, tenant id, role, device id; **(my call on the lifetime)**
  - refresh token: random, stored hashed, one per device, rotated on every use, 30 days; reuse of an old refresh token revokes that device's tokens; **(my call on the lifetime and the reuse rule)**
  - switching business issues a new access token for the other membership after the server checks it exists;
  - device logout deletes that device's refresh token; role, membership and suspension are re-checked on refresh, so a removed person loses access within 15 minutes at most.
- OTP as in the spec: stored hashed, 5-minute expiry, 5 attempts, rate limited per mobile number and per IP address. An unknown mobile number gets the same answer as a known one, so the API does not reveal who is registered. **(my call)**
- Web login (temporary): username + password + session cookie as today, with these limits **(my call)**:
  - it works for exactly one tenant, the one marked as the web business. That tenant is created by the existing localhost-only setup call if no web business exists yet. It gets an ACTIVE subscription with no expiry, because it is the product owner's own business;
  - a web session produces the same `Caller` as a mobile token and passes through the same tenant gateway and the same role checks. There is no second data path;
  - web users are also rows in `users` and `memberships`; the mobile number is optional for them until they move to the app;
  - the owner-facing "download backup" screen is removed from the web app in phase 1, because a whole-database backup would contain other businesses' data. Backups stay available on the server machine through `run.sh`.
- Super admin extras from the spec: app unlock by PIN or biometric on the device, and a server-verified PIN (stored hashed, locked after repeated failures) required for suspend, plan change and payment entry.
- Super admin endpoints return business and plan data only. No endpoint reachable by the super admin returns salaries, attendance details or selfies; a test proves it.

### 6.3 External services

Each sits behind an interface with a local development version that is clearly named as such and refuses to start when the server runs in production mode. **(my call on the refusal)**

- SMS (OTP, invite link): development version prints the code in the server log. This is the one allowed exception to "no personal data in logs" and exists only in development mode. A real provider needs a paid account and DLT registration, which is the owner's job before go-live.
- File storage (selfies, documents, payslip PDFs): development version stores on local disk (today's selfie folder) and hands out short-lived signed links served by the app itself. Production version: S3-compatible storage with signed URLs.
- Push notifications: development version only writes the in-app `notifications` rows. Production version: FCM.

Scope **(my call)**: phases 1 to 6 build only the interface and the development version of each service. The production versions are a named item in phase 7 and each needs something only the owner can supply first: an SMS provider account with DLT-registered OTP and invite templates, an S3-compatible bucket with keys, and a Firebase project with `google-services.json` for `com.staffbook.app`. Until those exist the server cannot run in production mode; phase 7 asks the owner for them before the adapters are written. Phase 6 notifications work in-app (list and badge) without Firebase; push delivery arrives with the phase 7 adapter.

### 6.4 Mobile app

- New folder `mobile/` in the same repository. Android application id `com.staffbook.app` — it cannot be changed after the first Play Store release. **(my call on the id)**
- All text comes from localisation files from phase 1 (English only at first). Hindi and Marathi are added in phase 6, as in the spec's build order.
- Offline: Drift holds the local copy; attendance entries carry a client-generated UUID so syncing twice creates one record (spec). Built in phase 4.
- In development the phone reaches the server through `adb reverse`, so the server can keep listening on 127.0.0.1 only. **(my call)**

### 6.5 Where the spec overrides today's behaviour

The spec wins wherever it differs, for the web app too, since there is one server and one salary engine:

- per-day basis becomes the owner's choice of calendar days, 30 or 26 (today: always 30);
- mid-month joining, leaving and salary change are calculated per period;
- piece rate is added as a fourth salary type;
- a locked month cannot be reopened; corrections go into the next month as adjustments (today: FINALISED can be reopened);
- money columns become DECIMAL and calculation uses BigDecimal, rounding only the final net to the nearest rupee (today: integers);
- every attendance edit stores old value, new value, user, time and reason.

### 6.6 Existing extras the spec does not ask for

PF, ESI, professional tax, the compliance report and the bank payout file are kept as per-business options, **off by default**, and carried into the new salary engine in phase 5 as configurable deduction components (the spec says deduction components stay configurable). **(my call)** If this turns out to cost much more than expected in phase 5, the builder stops and asks rather than dropping or half-keeping them.

### 6.7 Phases

The spec's build order, with the in-place work each phase carries:

1. **Setup, database, OTP login, roles, tenant isolation, app theme.** Tenant column and composite keys on every existing table; `users` reshaped; `tenants`, `memberships`, `membership_branches`, `devices`, `consents`, OTP and refresh-token storage; `Caller` and the tenant gateway; every existing endpoint moved onto them; web app patched to keep working for the web business; backup screen removed. Flutter project with theme, splash, language choice (English only so far), mobile number, OTP, business switcher, profile, logout, and an empty role-based home for each of the four roles.
2. **Super admin:** businesses, plans, subscriptions, payments, PIN, audit log; subscription states enforced on the server for every request, including the web business.
3. **Owner:** branches (geofence), shifts, staff, managers; plan limits on staff and branches.
4. **Attendance, offline sync, leave.**
5. **Salary, advances, payslips.** Old PF/ESI/payout carried over as options.
6. **Reports, notifications, shop phone mode, Hindi and Marathi.**
7. **Security review, tests, deployment guide.** When the mobile app covers everything the web app does, the web app, password login and the Angular folder are removed here, after the owner confirms.

Per phase, as the spec says: first show folder structure, database schema and API list; then the complete code; then run the tests, show the results and the run steps; then wait for "next".

### 6.8 Tests

The spec's required tests are all mandatory. In addition **(my call)**: the SQL scan from 6.1, a test that the super admin cannot reach salary or selfie data, refresh-token reuse, OTP expiry / attempts / rate limit, and the existing 17 tests kept passing (adapted where the spec changes a rule).

## 7. Risks the owner accepted

- Converting in place means every existing query has to be made tenant-safe. The two safety nets in 6.1 are there because of this.
- Keeping password login means two ways in until phase 7. It is limited to one business and uses the same checks, but it is still extra surface, and the web app needs patching in every phase.

## 8. Left to the builder

- Shape of the tenant gateway (wrapper around `JdbcClient`, repository classes, or another form), as long as 6.1's rules and both safety nets hold.
- Token format and signing details, key storage outside the source tree (today's `data/env` pattern).
- Exact Flyway migration split, column types and index names.
- Flutter folder layout, state and routing structure inside the spec's chosen libraries.
- How the web app is patched each phase, as long as it keeps doing what it does today for the web business.
- Server package layout for the new areas (tenancy, subscription, platform admin).

## 9. To be asked at the start of the phase that needs it

The spec says unclear rules are asked before coding. Known ones, not blocking phase 1:

- Phase 2: what exactly a plan holds besides staff and branch limits and price; whether GRACE starts automatically at expiry.
- Phase 4: the rule for "late" (grace minutes exist today per shift) and whether late still carries a fine.
- Phase 5: overtime rate; how "approved hours" for hourly staff are approved.
- Phase 7: where the server will be hosted.
