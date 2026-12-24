# StaffBook Phase 1 (tenancy, OTP login, roles, app shell) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Turn the single-business StaffBook server into a multi-business one (tenant on every table, enforced centrally), add mobile-number + OTP login with tokens beside the existing web password login, and deliver a Flutter app that logs in, switches business and shows an empty role-based home.

**Architecture:** Every request resolves to one `Caller` (user, tenant, role, branches), whether it arrived with a web session or a mobile bearer token. All business SQL goes through `TenantDb`, which binds `:tenant` from the `Caller` and refuses SQL that does not filter by tenant; composite foreign keys back this up in the database. The Flutter app in `mobile/` talks to the same `/api` with Dio, keeps tokens in secure storage and routes by role with go_router.

**Tech Stack:** Java 21, Spring Boot 4.1.4, Spring Security, `JdbcClient`, Flyway, MySQL 8.4, Redis, Nimbus JOSE (via `spring-security-oauth2-jose`); Flutter 3.47.7, flutter_riverpod, go_router, dio, flutter_secure_storage, flutter_localizations/intl; Angular 22 web app (patched only).

**Spec:** `docs/superpowers/specs/2026-12-24-multi-tenant-staffbook-design.md` (the design) and the owner's product spec of 23 Dec 2026 that it refers to. Executors read the design first.

This plan covers **phase 1 only**. Phases 2 to 7 each get their own plan after the owner says "next".

## Global Constraints

- No JPA, no Docker, Spring Boot stays 4.1.4. Server started only through `./run.sh`; tests through `./run.sh test`.
- Ports: MySQL 33307, Redis 63800, app 8080. Never touch 3307 or 8081.
- Tenant comes from the verified token or session, never from request body or URL. A row of another tenant answers **404**.
- Every business-owned table: `tenant_id BIGINT NOT NULL`; every index and unique key on it starts with `tenant_id`; children reference parents by `(tenant_id, parent_id)`.
- OTP: 6 digits, stored hashed, 5-minute expiry, 5 attempts, rate limited.
- Access token 15 minutes; refresh token 30 days, one per device, rotated on every use.
- No secrets or personal data in source code or logs. Secrets live in `data/env` (git-ignored). The only exception: the development SMS sender prints the OTP, and it must refuse to exist when `APP_MODE=prod`.
- No TODOs, no fake success responses, no placeholder logic.
- Mobile: application id `com.staffbook.app`; all user-visible text from localisation files; design system values exactly as in the spec (primary `#1F4FD8`, primary light `#E8EEFC`, background `#F6F7F9`, surface `#FFFFFF`, border `#E2E5EA`, text `#171A21`, secondary text `#596170`, success `#15803D`, warning `#B45309`, error `#B91C1C`; sizes title 22, section 18, body 16, caption 13, key numbers 28; spacing 4/8/12/16/24/32; screen padding 16; card corners 12, button and input corners 10; buttons 52 high; touch targets at least 48; no gradients, glass or illustrations; rupees as `₹1,25,000`; dates as `23 Dec 2026`). Every screen has loading, empty, error, offline and no-permission states. No Android-only plugin without an iOS path.
- Web app: only the changes needed to keep it working. No new features.
- Commits: one per task, local only, on branch `feat/multi-tenant-phase-1`. Never push; the owner asks for pushes.
- One deviation from the design: the `consents` table is created in phase 4 with the selfie flow that uses it, not in phase 1.

## Review Focus

1. Mobile number typed as `+91 98765 43210`, `09876543210` or with spaces: accepted and treated as `9876543210`. Test in Task 5.
2. App killed after the server rotated the refresh token but before the phone saved the new one: the next refresh with the old token must still work (once, within 2 minutes), not log the person out. Test in Task 6.
3. Same person logged in on two phones: logging out on one leaves the other working. Test in Task 6.
4. Phone has no network at app start while a login is stored: app shows the offline state and keeps the login; it does not fall back to the login screen. Test in Task 10.
5. Person removed from a business (or business deleted from their list) while the app is open: next request fails cleanly and the app returns to the business switcher, not a crash or a blank screen. Tests in Tasks 6 and 11.

## Folder structure after phase 1

```
backend/src/main/java/com/staffbook/
  tenancy/      Caller, Role, CallerFilter, CallerArgumentResolver, TenantDb, SqlGuard   (new)
  identity/     Security, AuthController (web), WebSetup, Mobile, OtpService, SmsSender,
                DevSmsSender, OtpController, TokenService, TokenController, Members,
                SuperAdminCommand, DemoCommand, OwnerPassword
  common/       Store, Scope, Audit, Notices, Errors, ClockConfig          (converted)
  employee/ time/ payroll/ admin/                                           (converted)
backend/src/main/resources/db/migration/
  V8__tenants_and_identity.sql   V9__tenant_columns.sql                     (new)
backend/src/test/java/com/staffbook/
  ApiTest (adapted)  tenancy/SqlGuardTest  tenancy/ArchitectureTest
  tenancy/IsolationTest  identity/OtpTest  identity/TokenTest
mobile/                                                                     (new)
  lib/main.dart  lib/app.dart
  lib/theme/      tokens.dart  theme.dart  format.dart
  lib/l10n/       app_en.arb
  lib/api/        api_client.dart  auth_api.dart  api_error.dart
  lib/auth/       token_store.dart  session.dart  session_controller.dart
  lib/router.dart
  lib/screens/    splash.dart  language.dart  mobile_number.dart  otp.dart
                  business_switcher.dart  profile.dart  role_home.dart
  lib/widgets/    state_views.dart  primary_button.dart
  assets/fonts/   NotoSans-*.ttf  NotoSansDevanagari-*.ttf
  test/           format_test.dart  theme_test.dart  auth_flow_test.dart  api_client_test.dart
```

## Database schema (phase 1)

Platform tables (no `tenant_id`):

```sql
tenants(id BIGINT PK AUTO_INCREMENT, name VARCHAR(60) NOT NULL, web_login BOOLEAN NOT NULL DEFAULT FALSE,
        created_at DATETIME NOT NULL)
users(id BIGINT PK AUTO_INCREMENT, mobile CHAR(10) UNIQUE NULL, name VARCHAR(60) NOT NULL,
      username VARCHAR(30) UNIQUE NULL, password_hash VARCHAR(100) NULL, stamp BIGINT NOT NULL DEFAULT 0,
      super_admin BOOLEAN NOT NULL DEFAULT FALSE, created_at DATETIME NOT NULL)
memberships(id BIGINT PK AUTO_INCREMENT, tenant_id BIGINT NOT NULL, user_id BIGINT NOT NULL,
            role VARCHAR(10) NOT NULL CHECK (role IN ('OWNER','MANAGER','STAFF')), staff_id BIGINT NULL,
            UNIQUE (tenant_id, user_id), UNIQUE (tenant_id, staff_id), INDEX (user_id),
            FK tenant_id -> tenants, FK user_id -> users ON DELETE CASCADE,
            FK (tenant_id, staff_id) -> staff(tenant_id, id) ON DELETE CASCADE)
membership_branches(membership_id BIGINT, tenant_id BIGINT, branch_id BIGINT,
            PRIMARY KEY (membership_id, branch_id),
            FK membership_id -> memberships ON DELETE CASCADE, FK (tenant_id, branch_id) -> branch(tenant_id, id) ON DELETE CASCADE)
devices(id BIGINT PK AUTO_INCREMENT, user_id BIGINT NOT NULL, name VARCHAR(60) NOT NULL,
        token_hash CHAR(64) NOT NULL UNIQUE, prev_token_hash CHAR(64) NULL UNIQUE, rotated_at DATETIME NOT NULL,
        expires_at DATETIME NOT NULL, created_at DATETIME NOT NULL, FK user_id -> users ON DELETE CASCADE)
```

At most one tenant may have `web_login = TRUE` (enforced in `WebSetup`, checked by a test).

Business tables — each gains `tenant_id BIGINT NOT NULL` with `FK -> tenants`, a `UNIQUE (tenant_id, id)` where it has an `id`, and its keys re-based:

| Table | New primary / unique key | Child FKs re-pointed to |
|---|---|---|
| `staff` | PK `id`, UNIQUE `(tenant_id, id)` | `(tenant_id, shift_id) -> shift`, `(tenant_id, branch_id) -> branch` |
| `attendance` | PK `(tenant_id, staff_id, work_date)` | `(tenant_id, staff_id) -> staff` |
| `payslips` | PK `(tenant_id, staff_id, pay_month)` | `(tenant_id, staff_id) -> staff` |
| `punch`, `advances`, `salary_revision`, `adjustment`, `leave_request`, `notice` | PK `id`, INDEX `(tenant_id, staff_id, …existing index columns)` | `(tenant_id, staff_id) -> staff` |
| `shift` | PK `id`, UNIQUE `(tenant_id, id)` | — |
| `branch` | PK `id`, UNIQUE `(tenant_id, id)`, UNIQUE `(tenant_id, name)` replaces UNIQUE `(name)` | — |
| `holiday` | PK `(tenant_id, day)` | — |
| `settings` | PK `tenant_id` (column `id` dropped) | — |
| `audit_log` | `tenant_id` **NULL allowed** (platform events), `user_id BIGINT NULL` added, INDEX `(tenant_id, id)` | — |

OTP codes and rate-limit counters live in Redis, not MySQL (keys in Task 5).

## API list (phase 1)

New, all under the stateless bearer chain (no cookie, no CSRF):

| Method and path | Body | Answer |
|---|---|---|
| `POST /api/auth/otp/request` | `{mobile}` | `204` always for a well-formed number; `400` malformed; `429` rate limited |
| `POST /api/auth/otp/verify` | `{mobile, code, deviceName}` | `200 {refreshToken, user:{id,name,mobile}, superAdmin, businesses:[{tenantId,name,role}]}`; `401 "Wrong or expired code"` |
| `POST /api/auth/token` | `{refreshToken, tenantId}` (`tenantId` null = super admin context) | `200 {accessToken, expiresIn:900, refreshToken, context:{tenantId,name,role}}`; `401` bad, expired or reused token; `403` no such membership |
| `POST /api/auth/logout` | `{refreshToken}` | `204` (also when the token is unknown) |
| `GET /api/auth/me` | — (bearer) | `200 {user, superAdmin, businesses, context}` |

Removed: `GET /api/backup`, `POST /api/restore` (and the Backup card in the web Settings screen).

Unchanged in shape, now tenant-scoped and usable with a session cookie **or** a bearer token: every other existing `/api` route (`/session`, `/setup`, `/login`, `/logout`, `/password`, `/home`, `/staff/**`, `/attendance/**`, `/checkin`, `/checkout`, `/checkins/**`, `/consent`, `/me/**`, `/leave/**`, `/approvals`, `/payroll/**`, `/payslips/**`, `/settings/**`, `/shifts`, `/holidays`, `/branches/**`, `/audit`).

---

### Task 1: Identity tables and web login on the new `users` shape

**Files:**
- Create: `backend/src/main/resources/db/migration/V8__tenants_and_identity.sql`
- Create: `backend/src/main/java/com/staffbook/identity/WebSetup.java`, `identity/Members.java`
- Modify: `identity/AuthController.java`, `identity/Security.java`, `identity/StaleSessionFilter.java`, `identity/OwnerPassword.java`, `employee/EmployeeController.java` (the `/{id}/login` and `/{id}/manager` handlers), `common/Scope.java`
- Test: `backend/src/test/java/com/staffbook/ApiTest.java`

**Interfaces:**
- Produces: tables `tenants`, `users` (new shape), `memberships`, `membership_branches`, `devices` as in the schema section (in V8 the two composite FKs on `memberships.staff_id` and `membership_branches.branch_id` are plain single-column FKs; Task 3 replaces them).
- Produces: `Members` (Spring bean, uses raw `JdbcClient`):
  - `record Membership(long id, long tenantId, long userId, Role role, Long staffId, Set<Long> branchIds, String tenantName)`
  - `Optional<Membership> find(long userId, long tenantId)`
  - `List<Membership> ofUser(long userId)`
  - `long add(long tenantId, long userId, Role role, Long staffId)`
  - `void setBranches(long membershipId, long tenantId, Set<Long> branchIds)`
  - `void remove(long tenantId, long userId)`
- Produces: `WebSetup.webTenantId(): Optional<Long>` and `WebSetup.create(String businessName): long` (throws `IllegalStateException` if a web tenant already exists).

- [ ] **Step 1: Write the migration.** V8 creates `tenants`, `memberships`, `membership_branches`, `devices`; reshapes `users`: add `id` as new auto-increment primary key (old PK `username` becomes `UNIQUE NULL`), add `mobile`, `name` (backfilled from `username`), `super_admin`, `created_at`; `password_hash` becomes nullable. If `users` has any row: insert one tenant `('My business', web_login TRUE)` and one membership per user (`OWNER` for role OWNER; `MANAGER` when `manager` is true, else `STAFF`, with `staff_id`); for each manager insert a `membership_branches` row for their staff record's `branch_id` when not null. Then drop `users.role`, `users.staff_id`, `users.manager`.
- [ ] **Step 2: Adapt `ApiTest`.** `clean()` deletes from `memberships`, `devices`, `users`, `tenants` as well. Add to `wholeFlow`, right after owner setup:

```java
assertEquals(1, db.sql("SELECT COUNT(*) FROM tenants WHERE web_login").query(Integer.class).single());
assertEquals("OWNER", db.sql("SELECT role FROM memberships").query(String.class).single());
```
and after a staff login is created and made manager: `assertEquals("MANAGER", …role of that membership…)` and one `membership_branches` row equal to the staff member's branch.
- [ ] **Step 3: Run `./run.sh test`.** Expected: FAIL (columns `role`, `staff_id`, `manager` no longer exist).
- [ ] **Step 4: Convert the identity code.** `/api/setup` calls `WebSetup.create("My business")` then inserts user + OWNER membership. `needsSetup()` = no web tenant. `UserDetailsService` reads role from the web tenant's membership; authorities: OWNER → `ROLE_OWNER`; MANAGER → `ROLE_STAFF`,`ROLE_MANAGER`; STAFF → `ROLE_STAFF` (a manager is still a staff member, as today). A user without a membership in the web tenant cannot log in on the web (`401`, same message as a wrong password). Staff-login and manager handlers write `users` + `memberships` (+ `membership_branches` = the staff member's branch; kept in step when the staff member's branch changes). `Scope` reads the caller's membership instead of `users.role/manager`.
- [ ] **Step 5: Run `./run.sh test`.** Expected: all 17 existing tests pass, with the new assertions.
- [ ] **Step 6: Commit** — `feat: tenants, memberships and users keyed by id`

### Task 2: `Caller` on every request

**Files:**
- Create: `backend/src/main/java/com/staffbook/tenancy/Role.java`, `Caller.java`, `CallerFilter.java`, `CallerArgumentResolver.java`
- Modify: `identity/Security.java` (register filter; `StaleSessionFilter` logic folds into `CallerFilter`, file deleted), every controller and `common/Scope.java`, `common/Audit.java`, `common/Notices.java` that take `Authentication`
- Test: `ApiTest.java`

**Interfaces:**
- Consumes: `Members.find`, `WebSetup.webTenantId`.
- Produces:

```java
public enum Role { SUPER_ADMIN, OWNER, MANAGER, STAFF }

public record Caller(long userId, Long tenantId, Role role, Long staffId, Set<Long> branchIds, String name) {
  public long tenant();            // tenantId, or ResponseStatusException 403 "No business selected" when null
  public boolean owner();
  public boolean manager();
  public static Caller current();  // from the SecurityContext; 401 when absent
}
```
- Produces: `CallerFilter` — for a session login: loads the user by username, compares `stamp` (today's stale-session rule), loads the membership in the web tenant, and replaces the request's authentication with one whose principal is the `Caller` (not written back to the session). A missing user, changed stamp or missing membership ends the session and the request continues as a visitor. Task 6 adds the bearer branch to the same filter.
- Produces: controllers may declare a `Caller` parameter (resolved by `CallerArgumentResolver`).

- [ ] **Step 1: Add a failing test** in `ApiTest`: owner logs in, the owner's `memberships` row is deleted directly in the database, next `GET /api/home` answers `401`.
- [ ] **Step 2: Run** `./run.sh test` — FAIL (`200`).
- [ ] **Step 3: Implement** the four classes; replace every `Authentication auth` parameter in controllers, `Scope`, `Audit`, `Notices` with `Caller`. `Scope.self` uses `caller.staffId()`; manager coverage uses `caller.branchIds()` (a manager still does not handle their own records). `Audit.log` stores `caller.userId()` and `caller.name()`; `leave_request.decided_by` stores `caller.name()`.
- [ ] **Step 4: Run** `./run.sh test` — all pass.
- [ ] **Step 5: Commit** — `feat: resolve every request to a Caller`

### Task 3: Tenant column everywhere and `TenantDb`

**Files:**
- Create: `backend/src/main/resources/db/migration/V9__tenant_columns.sql`
- Create: `backend/src/main/java/com/staffbook/tenancy/TenantDb.java`, `SqlGuard.java`
- Create: `backend/src/test/java/com/staffbook/tenancy/SqlGuardTest.java`, `ArchitectureTest.java`
- Modify: `common/Store.java`, `common/Scope.java`, `common/Notices.java`, `common/Audit.java`, every class under `employee/`, `time/`, `payroll/`, `admin/` that runs SQL (about 100 statements), `admin/HomeController.java` (cache key), `ApiTest.java`

**Interfaces:**
- Consumes: `Caller.current().tenant()`.
- Produces:

```java
public final class SqlGuard {
  public static final Set<String> BUSINESS_TABLES = Set.of("staff","attendance","punch","advances","payslips",
      "salary_revision","adjustment","settings","shift","holiday","branch","leave_request","notice","audit_log");
  /** Throws IllegalArgumentException naming the table when the statement is unsafe. */
  public static void check(String sql);
}

@Component public class TenantDb {
  /** Guarded statement with named parameter "tenant" already bound to the caller's tenant. */
  public JdbcClient.StatementSpec sql(String sql);
  public long tenant();
  /** Redis key for this tenant: "t:<tenantId>:<name>". */
  public String key(String name);
}
```
- `SqlGuard.check` rule: the statement must contain `:tenant`; and the number of `tenant_id` tokens must be at least the number of business-table references (a table name from `BUSINESS_TABLES` directly after `FROM`, `JOIN`, `UPDATE`, `INTO`, case-insensitive). So joins are written `JOIN staff s ON s.tenant_id = a.tenant_id AND s.id = a.staff_id`, and sub-selects carry their own `tenant_id = :tenant`.
- Raw `JdbcClient` stays allowed only in: package `com.staffbook.identity`, package `com.staffbook.tenancy`, `common.Audit` (writes platform events with a null tenant), and the command-line mains.

- [ ] **Step 1: Write `SqlGuardTest`:**

```java
@Test void acceptsFilteredSelect() { SqlGuard.check("SELECT name FROM staff WHERE tenant_id = :tenant AND id = :id"); }
@Test void rejectsMissingTenantParam() { assertThrows(IllegalArgumentException.class, () -> SqlGuard.check("SELECT name FROM staff WHERE id = :id")); }
@Test void rejectsUnfilteredJoin() { assertThrows(IllegalArgumentException.class, () -> SqlGuard.check(
    "SELECT s.name FROM attendance a JOIN staff s ON s.id = a.staff_id WHERE a.tenant_id = :tenant")); }
@Test void rejectsUnfilteredSubselect() { assertThrows(IllegalArgumentException.class, () -> SqlGuard.check(
    "SELECT name, (SELECT COUNT(*) FROM staff) FROM branch WHERE tenant_id = :tenant")); }
@Test void acceptsInsert() { SqlGuard.check("INSERT INTO branch (tenant_id, name) VALUES (:tenant, :name)"); }
@Test void ignoresPlatformTables() { SqlGuard.check("SELECT name FROM tenants WHERE id = :tenant"); }
```
- [ ] **Step 2: Write `ArchitectureTest`:** walks `backend/src/main/java`; fails listing every file that mentions `JdbcClient` outside the allow-list above.
- [ ] **Step 3: Run** `./run.sh test` — both new tests FAIL.
- [ ] **Step 4: Write V9** as in the schema table. Backfill: if any business table has rows and no tenant exists, create `('My business', web_login TRUE)`; set `tenant_id` of every existing row to the web tenant; then `NOT NULL`, keys, composite FKs (including the two deferred from V8). `settings`: existing row gets the web tenant's id; if no tenant exists the row is deleted. Unique `(tenant_id, id)` is added to parents before children reference it.
- [ ] **Step 5: Implement `SqlGuard`, `TenantDb`;** convert every business statement to named parameters through `TenantDb` (inserts set `tenant_id = :tenant`). `Store` takes `TenantDb` instead of `JdbcClient`. A `settings` row is created for a tenant on first read with the defaults V1–V7 used. `cache:home` becomes `tenantDb.key("cache:home")`. `/api/audit` lists the caller's tenant only. Look-ups by id that find nothing answer `404`.
- [ ] **Step 6: Adapt `ApiTest.clean()`** to the new tables/keys (delete children before `tenants`).
- [ ] **Step 7: Run** `./run.sh test` — all pass. A statement that slips the guard shows up here as `IllegalArgumentException` from the endpoint that runs it.
- [ ] **Step 8: Check the migration on a database that has rows.** Before Task 1 touches anything, dump `staffbook_test` (it holds demo rows at V7) to the scratchpad. Now load that dump into a scratch database `staffbook_migrate`, start the app against it (`DB_NAME=staffbook_migrate PORT=18082`) so Flyway applies V8 and V9, and confirm: Flyway reports both applied; `tenants` has exactly one row with `web_login` true; `SELECT COUNT(DISTINCT tenant_id) FROM staff` = 1; row counts of `staff`, `attendance`, `payslips` equal the counts in the dump; the old owner can log in on port 18082. Stop that app and drop `staffbook_migrate`.
- [ ] **Step 9: Commit** — `feat: tenant column on every business table, enforced by TenantDb`

### Task 4: Remove the owner backup endpoints

**Files:**
- Modify: `backend/src/main/java/com/staffbook/admin/BackupController.java` (delete the `/api/backup` and `/api/restore` handlers; keep any server-side scheduled encrypted dump), `frontend/src/app/settings.ts` (remove the Backup card and its two methods), `README.md` (backup section points to the server machine)
- Test: `ApiTest.java`

- [ ] **Step 1: Failing test:** owner `GET /api/backup` → `404`; `POST /api/restore` → `404`. Remove existing assertions that used them.
- [ ] **Step 2: Run** — FAIL. **Step 3: Delete** handlers and UI. **Step 4: Run** `./run.sh test` and `cd frontend && npx ng build` — pass, clean build.
- [ ] **Step 5: Commit** — `feat: remove whole-database backup download from the web app`

### Task 5: OTP

**Files:**
- Create: `identity/Mobile.java`, `identity/SmsSender.java`, `identity/DevSmsSender.java`, `identity/OtpService.java`, `identity/OtpController.java`
- Modify: `backend/src/main/resources/application.properties` (`app.mode=${APP_MODE:dev}`, `app.otp.secret=${OTP_SECRET}`), `run.sh` (generate `OTP_SECRET` and `JWT_SECRET` into `data/env` when missing, 32 random bytes base64, never echoed), `identity/Security.java` (`/api/auth/**` permitted, stateless, CSRF off)
- Test: `backend/src/test/java/com/staffbook/identity/OtpTest.java`

**Interfaces:**
- Produces:

```java
public final class Mobile { /** "9876543210" from "+91 98765 43210", "09876543210", "98765-43210"; else empty. Valid: ^[6-9]\d{9}$ */
  public static Optional<String> normalise(String raw); }

public interface SmsSender { void sendOtp(String mobile, String code); }

/** LOCAL DEVELOPMENT ONLY: writes the code to the server log. Bean exists only when app.mode=dev. */
class DevSmsSender implements SmsSender { List<String[]> sent; /* readable by tests */ }

public class OtpService {
  /** Sends a code if a user with this mobile exists; silently does nothing otherwise. Throws 429 when rate limited. */
  public void request(String mobile, String ip);
  /** The user id when the code is right; empty when wrong, expired, used, or attempts exhausted. */
  public Optional<Long> verify(String mobile, String code);
}
```
- Redis keys: `otp:<mobile>` = hash `{h: HMAC-SHA256(secret, mobile + ":" + code) hex, n: attempts}` TTL 300 s, deleted on success or at the 5th wrong attempt; `otp:gap:<mobile>` TTL 30 s (resend gap); `otp:m:<mobile>` counter, max 3 per 15 min; `otp:ip:<ip>` counter, max 20 per hour. Codes from `SecureRandom`. The gap and both counters apply to unknown numbers too, so the answers never reveal who is registered.
- With `app.mode=prod` and no `SmsSender` bean the application fails to start with the message `No SMS provider configured for production mode`.

- [ ] **Step 1: Write `OtpTest`** (same `@SpringBootTest` set-up and test clock as `ApiTest`; reads the code from `DevSmsSender.sent`):

```java
normalisesNumbers():   "+91 98765 43210", "09876543210", "98765-43210" -> request 204 and a code sent to "9876543210"; "12345" -> 400
unknownNumber():       request -> 204, nothing sent; verify any code -> 401 "Wrong or expired code"
rightCode():           verify -> 200; verifying the same code again -> 401
wrongFiveTimes():      5 wrong codes -> each 401; then the right code -> 401
expires():             clock + 5 min 1 s -> right code -> 401
resendGapAndLimit():   2nd request within 30 s -> 429; 4th request within 15 min (clock moved 31 s between) -> 429
storedHashed():        the Redis value for otp:<mobile> does not contain the code
prodNeedsProvider():   new SpringApplicationBuilder(App.class).properties("app.mode=prod", …).run() throws, message contains "No SMS provider"
```
- [ ] **Step 2: Run** — FAIL. **Step 3: Implement.** `OtpController` holds only `POST /api/auth/otp/request`; `verify` is called by Task 6's controller (until then the test's verify cases call `OtpService.verify` directly; Task 6 switches them to HTTP). **Step 4: Run** — pass.
- [ ] **Step 5: Commit** — `feat: mobile OTP with hashing, expiry, attempt and rate limits`

### Task 6: Tokens, devices and the bearer chain

**Files:**
- Modify: `backend/pom.xml` (add `org.springframework.security:spring-security-oauth2-jose`)
- Create: `identity/TokenService.java`, `identity/TokenController.java`
- Modify: `identity/Security.java` (second `SecurityFilterChain`, ordered first, matching `/api/auth/**` or any request with an `Authorization: Bearer` header: stateless, no CSRF, same URL role rules as the session chain), `tenancy/CallerFilter.java` (bearer branch), `application.properties` (`app.jwt.secret=${JWT_SECRET}`)
- Test: `backend/src/test/java/com/staffbook/identity/TokenTest.java`, `OtpTest.java` (verify over HTTP)

**Interfaces:**
- Consumes: `OtpService.verify`, `Members.ofUser/find`, `Caller`.
- Produces:

```java
public class TokenService {
  record Issued(String accessToken, int expiresIn, String refreshToken, Long tenantId, String tenantName, Role role) {}
  /** New device row; returns the raw refresh token (32 random bytes, base64url). Only its SHA-256 is stored. */
  String newDevice(long userId, String deviceName);
  /** Rotates the refresh token and issues an access token for that context. tenantId null = super admin context. */
  Issued issue(String refreshToken, Long tenantId);   // 401 invalid/expired/reused, 403 no membership / not super admin
  void logout(String refreshToken);
  /** user id, tenant id (nullable), device id from a valid access token; empty otherwise. */
  Optional<Claims> read(String accessToken);
}
```
- Access token: HS256 JWT, claims `sub` = user id, `tid` = tenant id (absent for the super admin context), `did` = device id, `exp` = now + 900 s. Role is **not** in the token.
- Refresh rules: presenting `token_hash` rotates (old hash moves to `prev_token_hash`, `rotated_at` = now, `expires_at` = now + 30 days). Presenting `prev_token_hash` within 120 s of `rotated_at` is treated as a retry and rotates again; after 120 s it deletes the device row (`401`).
- `CallerFilter` bearer branch, per request: token valid → device row still exists for that user → for a tenant context `Members.find(userId, tenantId)` must exist (role, staff, branches come from it); for the super admin context `users.super_admin` must be true → `Caller`. Any failure → `401`.
- Authorities for URL rules: as Task 1, plus `ROLE_SUPER_ADMIN` for the super admin context (which matches none of the existing business routes).

- [ ] **Step 1: Write `TokenTest`** (two tenants A and B and users inserted directly; helper `login(mobile)` does request + verify over HTTP):

```java
loginListsBusinesses():    user in A (OWNER) and B (STAFF) -> verify returns both, superAdmin false
ownerUsesExistingApi():    token for A -> GET /api/home 200; POST /api/staff 200 without any CSRF header
switchBusiness():          POST /api/auth/token with tenantId B -> context.role "STAFF"; GET /api/home -> 403
notAMember():              POST /api/auth/token with a tenant the user is not in -> 403
accessExpires():           clock + 15 min 1 s -> 401; refresh -> new token works
refreshRotates():          old refresh token used again after 121 s -> 401, and the newest one is now 401 too
killedAppRetry():          old refresh token used again within 120 s -> 200            (Review Focus 2)
twoPhones():               same user logs in twice; logout phone 1 -> phone 1 access token 401, phone 2 still 200   (Review Focus 3)
removedMember():           delete the membership row -> next request with the old access token 401; POST /api/auth/token for that tenant -> 403; a new login no longer lists the business   (Review Focus 5)
superAdminSeesNoBusinessData(): super admin context -> GET /api/home, /api/staff, /api/payroll/2026-12, /api/audit each 403
cookieAndBearerSeparate(): a bearer request sets no session cookie; a web session call without CSRF header on POST still 403
```
- [ ] **Step 2: Run** — FAIL. **Step 3: Implement.** **Step 4: Run** `./run.sh test` — all pass.
- [ ] **Step 5: Commit** — `feat: access and rotating refresh tokens, device logout, bearer login for the API`

### Task 7: Isolation and role test suite over every endpoint

**Files:**
- Create: `backend/src/test/java/com/staffbook/tenancy/IsolationTest.java`

**Interfaces:**
- Consumes: bearer login helper from `TokenTest` (move it to a shared `TestSupport` class in `src/test/java/com/staffbook`).

- [ ] **Step 1: Write the test.** Seed tenants A and B through the API as their owners (branch, shift, holiday, two staff each, attendance, an advance, a salary revision, an adjustment, a leave request, a finalised pay run), plus a manager in A limited to one branch and a staff login in A.
  - `ownerACannotReadB()`: A's owner requests every `GET` route with B's ids → `404`; list routes contain none of B's names or ids.
  - `ownerACannotChangeB()`: every `PUT`/`POST`/`DELETE` route with B's ids → `404`, and B's rows are byte-for-byte unchanged (compare a `SELECT` of the row before and after).
  - `ownerACannotExportB()`: payslip PDF and every CSV/report route for B's staff or month → `404`, or a file with none of B's names.
  - `staffCannotSeeOthersSalary()`: A's staff login → `/api/payroll/**`, `/api/staff/**`, another person's payslip → `403`; `/api/me/**` contains only their own figures.
  - `managerLimitedToBranch()`: A's manager cannot read or mark staff of A's other branch (`403`), and gets `403` on salary routes.
  - `everyRouteIsCovered()`: read all mappings from `RequestMappingHandlerMapping`; fail listing any `/api` route not exercised by the cases above (the test keeps a set of `METHOD path-pattern` it has called).
  - `oneWebTenantOnly()`: `WebSetup.create` a second time throws; a user of tenant B with a password set cannot log in on the web (`401`).
- [ ] **Step 2: Run** `./run.sh test`. Expected: PASS if Tasks 3 and 6 are right. Every failure is a real leak: fix the endpoint, not the test.
- [ ] **Step 3: Commit** — `test: cross-business and role isolation over every API route`

### Task 8: Server commands for the first super admin and demo data

**Files:**
- Create: `identity/SuperAdminCommand.java`, `identity/DemoCommand.java`
- Modify: `run.sh` (cases `super-admin <mobile>` and `demo <owner-mobile> <manager-mobile> <staff-mobile>`, same launcher pattern as `owner-password`; usage line), `README.md`
- Test: `backend/src/test/java/com/staffbook/identity/CommandTest.java`

**Interfaces:**
- `SuperAdminCommand.run(String mobile)`: creates the user if missing (name `Super admin`) and sets `super_admin`; prints one line without the full number (last 4 digits only).
- `DemoCommand.run(owner, manager, staff)`: refuses unless `app.mode=dev`; creates tenants `Demo Traders` and `Demo Textiles`; owner is OWNER of both; manager is MANAGER in Demo Traders with one branch `Main shop`; staff is STAFF in Demo Traders; staff records for manager and staff. Running it twice changes nothing.

- [ ] **Step 1: `CommandTest`:** super admin created and flag set; second run leaves one user; demo creates exactly 2 tenants, 3 users, 4 memberships, second run identical counts; demo with `app.mode=prod` throws; malformed mobile throws with message `Mobile number must be 10 digits`.
- [ ] **Step 2: Run** — FAIL. **Step 3: Implement.** **Step 4: Run** — pass.
- [ ] **Step 5: Commit** — `feat: run.sh commands for the first super admin and demo businesses`

### Task 9: Flutter project, design tokens, formats, localisation

**Files:**
- Create: `mobile/` via `flutter create --org com.staffbook --project-name staffbook --platforms android,ios mobile`
- Modify: `mobile/android/app/build.gradle*` (`applicationId` and `namespace` = `com.staffbook.app`), `mobile/pubspec.yaml`
- Create: `mobile/lib/theme/tokens.dart`, `theme.dart`, `format.dart`, `mobile/lib/l10n/app_en.arb`, `mobile/l10n.yaml`, `mobile/lib/widgets/state_views.dart`, `primary_button.dart`, `mobile/assets/fonts/` (Noto Sans and Noto Sans Devanagari, Regular / Medium / SemiBold / Bold, from Google Fonts, OFL licence file alongside), `mobile/android/app/src/debug/res/xml/network_security_config.xml` (cleartext allowed for `127.0.0.1` in debug builds only)
- Test: `mobile/test/format_test.dart`, `mobile/test/theme_test.dart`

**Interfaces:**
- Produces: `AppColors` (the ten spec colours plus `present`, `absent`, `halfDay`, `leave`), `AppSpace` (`s4 … s32`, `screen = 16`), `AppRadius` (`card = 12`, `control = 10`), `buildTheme(): ThemeData` (Material 3, font family `Noto Sans` with `Noto Sans Devanagari` fallback, text styles title 22 / section 18 / body 16 / caption 13 / keyNumber 28, filled buttons min height 52, inputs radius 10, no elevation tint, dividers `#E2E5EA`).
- Produces: `String formatRupees(num amount)`, `String formatDate(DateTime d)`.
- Produces: `LoadingView`, `EmptyView(message)`, `ErrorView(message, onRetry)`, `OfflineView(onRetry)`, `NoPermissionView()`; `PrimaryButton(label, onPressed, busy)`.
- Packages: `flutter_riverpod`, `go_router`, `dio`, `flutter_secure_storage`, `shared_preferences`, `intl`, `flutter_localizations`; dev: `flutter_test`, `mocktail`.

- [ ] **Step 1: Tests.**

```dart
expect(formatRupees(125000), '₹1,25,000');   expect(formatRupees(0), '₹0');
expect(formatRupees(999), '₹999');            expect(formatRupees(12345678), '₹1,23,45,678');
expect(formatRupees(-1500), '-₹1,500');       expect(formatDate(DateTime(2026, 12, 23)), '23 Dec 2026');
// theme_test
final t = buildTheme();
expect(t.colorScheme.primary, const Color(0xFF1F4FD8));   expect(t.scaffoldBackgroundColor, const Color(0xFFF6F7F9));
expect(t.textTheme.bodyLarge!.fontSize, 16);              expect(t.textTheme.titleLarge!.fontSize, 22);
// PrimaryButton pumped in a MaterialApp: tester.getSize(find.byType(FilledButton)).height == 52
// PrimaryButton with MediaQuery textScaler 2.0: no overflow exception
```
- [ ] **Step 2: Run** `cd mobile && flutter test` — FAIL. **Step 3: Implement.** **Step 4: Run** `flutter test` and `flutter analyze` — pass, no issues.
- [ ] **Step 5: Commit** — `feat: Flutter app project with StaffBook design tokens`

### Task 10: API client, token storage, session state

**Files:**
- Create: `mobile/lib/api/api_error.dart`, `api_client.dart`, `auth_api.dart`, `mobile/lib/auth/token_store.dart`, `session.dart`, `session_controller.dart`
- Test: `mobile/test/api_client_test.dart`

**Interfaces:**
- Produces:

```dart
sealed class ApiError { }  // Offline, Unauthorised, Forbidden, NotFound, RateLimited, Server(message), Invalid(message)
class Business { final int tenantId; final String name; final String role; }
class Session { final String userName; final String mobile; final bool superAdmin;
                final List<Business> businesses; final Business? current; final bool superAdminContext; }
abstract class TokenStore { Future<String?> refreshToken(); Future<void> save(String refreshToken, int? tenantId);
                            Future<int?> lastTenantId(); Future<void> clear(); }   // flutter_secure_storage
class AuthApi { Future<void> requestOtp(String mobile);
                Future<({String refreshToken, Session session})> verifyOtp(String mobile, String code, String deviceName);
                Future<({String accessToken, String refreshToken, Business? context})> token(String refreshToken, int? tenantId);
                Future<void> logout(String refreshToken); Future<Session> me(); }
// sessionControllerProvider: AsyncNotifier<Session?> with
//   restore(), requestOtp(mobile), verifyOtp(mobile, code), choose(int? tenantId), logout()
```
- Base URL from `--dart-define=API_BASE` (default `http://127.0.0.1:8080`).
- Dio interceptor: adds the bearer token; on `401` runs **one** refresh shared by all waiting requests, retries each once; if the refresh answers `401` the store is cleared and the session becomes null; if the refresh fails for lack of network, nothing is cleared and the caller gets `Offline`.

- [ ] **Step 1: Tests** (Dio with a fake `HttpClientAdapter`; `TokenStore` in memory):

```dart
'adds bearer token'                 -> request carries Authorization: Bearer <access>
'refreshes once for parallel 401s'  -> three parallel calls answering 401 cause exactly one POST /api/auth/token; all three succeed
'refresh 401 logs out'              -> store cleared, session null
'offline at start keeps login'      -> restore() with adapter throwing connection error: store still has the token, state is AsyncError(Offline)   (Review Focus 4)
'saves rotated refresh token'       -> after refresh, store holds the new token before the retried request is sent
'maps errors'                       -> 403 Forbidden, 404 NotFound, 429 RateLimited, 500 Server
```
- [ ] **Step 2: Run** — FAIL. **Step 3: Implement.** **Step 4: Run** `flutter test`, `flutter analyze` — pass.
- [ ] **Step 5: Commit** — `feat: mobile API client with token refresh and secure storage`

### Task 11: Screens and routing

**Files:**
- Create: `mobile/lib/app.dart`, `router.dart`, `screens/splash.dart`, `language.dart`, `mobile_number.dart`, `otp.dart`, `business_switcher.dart`, `profile.dart`, `role_home.dart`; fill `lib/l10n/app_en.arb`
- Modify: `mobile/lib/main.dart`
- Test: `mobile/test/auth_flow_test.dart`

**Interfaces:**
- Consumes: `sessionControllerProvider`, state views, theme.
- Routes: `/` splash → `/language` (first launch only; choice kept in `shared_preferences`; the list shows English only in phase 1) → `/login` → `/otp` → `/businesses` (skipped when the person has exactly one context) → `/home` ; `/profile`.
- `RoleHome` bottom tabs by role, labels from the spec: SUPER_ADMIN Home / Businesses / Payments / More; OWNER Home / Attendance / Staff / Salary / More; MANAGER Home / Attendance / Leave / More; STAFF Home / Attendance / Leave / Salary. In phase 1 the Home tab shows business name and role; every tab body is `EmptyView` with the text `Nothing here yet`. App bar: business name (tap opens the switcher when there is more than one context) and a profile icon.
- Business switcher lists each business with its role, and `Super admin` as an entry when `superAdmin` is true.
- Profile: name, mobile, list of businesses, Log out (confirm dialog).
- OTP screen: 6-digit field, Verify, Resend enabled after 30 s with a countdown; messages for wrong code and rate limit from the localisation file.

- [ ] **Step 1: Widget tests** (fake `AuthApi`):

```dart
'first launch asks language, then mobile number'
'mobile number: 9 digits keeps the button disabled; 10 digits enables it'
'wrong code shows "Wrong or expired code" and stays on the OTP screen'
'one business goes straight to its home with the tabs of its role'      // run for OWNER (5 tabs), MANAGER (4), STAFF (4)
'two businesses show the switcher; picking one opens its home'
'super admin entry opens the super admin tabs'
'403 on choose (removed from business) returns to the switcher with a message'   (Review Focus 5)
'no network on the OTP request shows the offline view with Retry'
'logout asks to confirm, then shows the mobile number screen'
'no hard-coded text: every Text in these screens matches a value in app_en.arb'
'text scale 2.0 on a 360x640 screen: no overflow on any of the screens'
```
- [ ] **Step 2: Run** — FAIL. **Step 3: Implement.** **Step 4: Run** `flutter test`, `flutter analyze` — pass.
- [ ] **Step 5: Commit** — `feat: login, business switcher and role-based home in the mobile app`

### Task 12: Run it end to end, write the run steps

**Files:**
- Modify: `README.md` (section "Mobile app": `./run.sh start`, `./run.sh super-admin`, `./run.sh demo`, `adb reverse tcp:8080 tcp:8080`, `cd mobile && flutter run`, where the OTP appears in development), `PLAN.md` (phase 1 of the new product marked done; pointer to the design)

- [ ] **Step 1:** `./run.sh test` — report the surefire totals. `cd mobile && flutter test && flutter analyze` — report totals. `cd frontend && npx ng build` — clean.
- [ ] **Step 2:** Start the server against the test copy (`DB_NAME=staffbook_test REDIS_DB=2 PORT=18081`), run `demo` with three test mobiles against it, and in the web app on that port: set up owner, add staff, mark attendance, open salary — the web app still works.
- [ ] **Step 3:** `flutter build apk --debug`; install on an emulator or a connected phone with `adb reverse`; log in with a demo mobile using the code from the server log; switch business; check tabs per role; log out. Take screenshots of mobile number, OTP, switcher and each role home for the owner.
- [ ] **Step 4:** Write the README section. **Step 5: Commit** — `docs: run steps for phase 1`
- [ ] **Step 6:** Report to the owner: folder structure, schema, API list (the sections above), test results, run steps, screenshots, anything not verified. Then stop and wait for "next".
