package com.staffbook;

import static org.junit.jupiter.api.Assertions.*;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Base64;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Runs against the throwaway test database that run.sh creates. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"spring.datasource.url=jdbc:mysql://127.0.0.1:${DB_PORT:33307}/staffbook_test?allowPublicKeyRetrieval=true",
        "spring.data.redis.database=1", "app.backup.dir=target/test-backups", "app.selfie.dir=target/test-selfies"})
class ApiTest {
  static final String PASSWORD = "test-only-password";
  static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");
  static Instant now;

  /** Lets a test say what time it is. */
  @TestConfiguration
  static class TestClock {
    @Bean
    @Primary
    Clock testClock() {
      return new Clock() {
        public ZoneId getZone() { return ZONE; }
        public Clock withZone(ZoneId zone) { return this; }
        public Instant instant() { return now; }
      };
    }
  }

  static final LocalDate TODAY = LocalDate.of(2026, 12, 21); // a Monday

  static void time(int hour, int minute) {
    now = TODAY.atTime(hour, minute).atZone(ZONE).toInstant();
  }

  @LocalServerPort int port;
  @Autowired JdbcClient db;
  @Autowired StringRedisTemplate redis;

  @BeforeEach
  void clean() {
    time(9, 30);
    for (String t : new String[] {"memberships", "devices", "users", "staff", "branch", "shift", "holiday", "settings", "audit_log", "tenants"}) db.sql("DELETE FROM " + t).update();
    redis.getConnectionFactory().getConnection().serverCommands().flushDb();
  }

  class Client {
    final CookieManager cookies = new CookieManager();
    final HttpClient http = HttpClient.newBuilder().cookieHandler(cookies).build();

    HttpResponse<String> send(String method, String path, String body) throws Exception {
      var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
          .header("Content-Type", "application/json")
          .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
      cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("XSRF-TOKEN"))
          .forEach(c -> request.header("X-XSRF-TOKEN", c.getValue()));
      return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    int status(String method, String path, String body) throws Exception {
      return send(method, path, body).statusCode();
    }

    Client open() throws Exception {
      send("GET", "/api/session", null);
      return this;
    }

    int login(String path, String name, String password) throws Exception {
      int status = status("POST", path, "{\"username\":\"" + name + "\",\"password\":\"" + password + "\"}");
      send("GET", "/api/session", null);
      return status;
    }
  }

  private String role(String username) {
    return db.sql("SELECT m.role FROM memberships m JOIN users u ON u.id = m.user_id WHERE u.username = ?")
        .param(username).query(String.class).single();
  }

  private java.util.List<Long> branchesOf(String username) {
    return db.sql("""
        SELECT b.branch_id FROM membership_branches b JOIN memberships m ON m.id = b.membership_id
        JOIN users u ON u.id = m.user_id WHERE u.username = ?""").param(username).query(Long.class).list();
  }

  private int count(String from) {
    return db.sql("SELECT COUNT(*) FROM " + from).query(Integer.class).single();
  }

  private static String find(String body, String pattern) {
    var m = java.util.regex.Pattern.compile(pattern).matcher(body);
    assertTrue(m.find(), pattern + " in " + body);
    return m.group(1);
  }

  /** Adds an employee with a login named after them and returns their id. */
  private String hire(Client owner, String name, String branch) throws Exception {
    var added = owner.send("POST", "/api/staff",
        "{\"details\":{\"name\":\"" + name + "\",\"job\":\"Helper\",\"branchId\":" + branch + "},\"pay\":{\"type\":\"monthly\",\"rate\":15000}}");
    assertEquals(200, added.statusCode(), added.body());
    String id = find(added.body(), "^\\{\"id\":(\\d+)");
    assertEquals(200, owner.status("PUT", "/api/staff/" + id + "/login",
        "{\"username\":\"" + name.toLowerCase() + "\",\"password\":\"" + PASSWORD + "\"}"));
    return id;
  }

  @Test
  void statutoryDeductions() throws Exception {
    var owner = new Client().open();
    assertEquals(200, owner.login("/api/setup", "owner", PASSWORD));
    String rules = "{\"pfRate\":12,\"pfCeiling\":15000,\"esiRate\":0.75,\"esiEmployerRate\":3.25,\"esiCeiling\":21000,\"ptAmount\":200,\"ptAbove\":10000}";
    assertEquals(200, owner.status("PUT", "/api/settings/statutory", rules));
    String id = hire(owner, "Kiran", "null");
    String run = "/api/payroll/2026-12";
    assertTrue(owner.send("GET", run, null).body().contains("\"net\":14800"), "only professional tax until PF and ESI are switched on");
    String details = "{\"pf\":true,\"esi\":true,\"uan\":\"100200300400\",\"bankAccount\":\"1234567890\",\"ifsc\":\"TEST0123456\",\"upi\":\"\"}";
    assertEquals(400, owner.status("PUT", "/api/staff/" + id + "/payroll-details", details.replace("TEST0123456", "bad")));
    assertEquals(200, owner.status("PUT", "/api/staff/" + id + "/payroll-details", details));
    String draft = owner.send("GET", run, null).body();
    assertTrue(draft.contains("\"pf\":1800") && draft.contains("\"esi\":113") && draft.contains("\"pt\":200") && draft.contains("\"net\":12887"), draft);
    assertTrue(draft.contains("\"employerPf\":1800") && draft.contains("\"employerEsi\":488") && draft.contains("\"ifsc\":\"TEST0123456\""), draft);
    assertEquals(200, owner.status("POST", run + "/finalise", null));
    assertEquals(200, owner.status("PUT", "/api/settings/statutory", rules.replace("\"pfRate\":12", "\"pfRate\":10")));
    assertTrue(owner.send("GET", run, null).body().contains("\"pf\":1800"), "finalised figures stay");
    assertTrue(owner.send("GET", run + "/payslips/" + id, null).body().contains("Provident fund"));
    assertFalse(owner.send("GET", "/api/audit", null).body().contains("1234567890"), "account numbers stay out of the history");
    var staff = new Client().open();
    assertEquals(200, staff.login("/api/login", "kiran", PASSWORD));
    assertEquals(403, staff.status("GET", "/api/staff/" + id, null));
  }

  @Test
  void managersStayInsideTheirBranch() throws Exception {
    var owner = new Client().open();
    assertEquals(200, owner.login("/api/setup", "owner", PASSWORD));
    assertEquals(200, owner.status("POST", "/api/branches", "{\"name\":\"North\"}"));
    assertEquals(200, owner.status("POST", "/api/branches", "{\"name\":\"South\"}"));
    assertEquals(400, owner.status("POST", "/api/branches", "{\"name\":\"north\"}"));
    String branches = owner.send("GET", "/api/branches", null).body();
    String north = find(branches, "\"id\":(\\d+),\"name\":\"North\""), south = find(branches, "\"id\":(\\d+),\"name\":\"South\"");
    String meena = hire(owner, "Meena", north), ravi = hire(owner, "Ravi", north), sunil = hire(owner, "Sunil", south);
    assertEquals(409, owner.status("DELETE", "/api/branches/" + north, null), "a branch with staff stays");

    var manager = new Client().open();
    assertEquals(200, manager.login("/api/login", "meena", PASSWORD));
    assertEquals(403, manager.status("GET", "/api/attendance/" + TODAY, null), "not a manager yet");
    assertEquals(200, owner.status("PUT", "/api/staff/" + meena + "/manager", "{\"manager\":true}"));
    assertEquals(401, manager.status("GET", "/api/me", null), "the change applies from the next login");
    assertEquals(200, manager.login("/api/login", "meena", PASSWORD));
    assertEquals("MANAGER", role("meena"));
    assertEquals(java.util.List.of(Long.parseLong(north)), branchesOf("meena"));
    assertEquals("STAFF", role("ravi"));

    String meenaAt = "{\"name\":\"Meena\",\"job\":\"Helper\",\"branchId\":";
    assertEquals(200, owner.status("PUT", "/api/staff/" + meena, meenaAt + south + "}"));
    assertEquals(java.util.List.of(Long.parseLong(south)), branchesOf("meena"), "follows the staff record");
    assertEquals(200, owner.status("PUT", "/api/staff/" + meena, meenaAt + north + "}"));
    assertEquals(200, owner.status("PUT", "/api/staff/" + meena + "/login",
        "{\"username\":\"meena\",\"password\":\"" + PASSWORD + "\"}"));
    assertEquals("MANAGER", role("meena"), "a replaced login keeps the role");
    assertEquals(java.util.List.of(Long.parseLong(north)), branchesOf("meena"));
    assertEquals(200, manager.login("/api/login", "meena", PASSWORD));

    String team = manager.send("GET", "/api/attendance/" + TODAY, null).body();
    assertTrue(team.contains("Ravi") && !team.contains("Sunil") && !team.contains("Meena"), team);
    for (String path : new String[] {"/api/home", "/api/payroll/2026-12", "/api/staff/" + ravi, "/api/settings"})
      assertEquals(403, manager.status("GET", path, null), path);
    String present = "{\"status\":\"P\",\"otHours\":0}";
    assertEquals(200, manager.status("PUT", "/api/attendance/" + TODAY + "/" + ravi, present));
    assertEquals(403, manager.status("PUT", "/api/attendance/" + TODAY + "/" + sunil, present));
    assertEquals(403, manager.status("PUT", "/api/attendance/" + TODAY + "/" + meena, present), "not their own");

    var worker = new Client().open();
    assertEquals(200, worker.login("/api/login", "ravi", PASSWORD));
    assertEquals(403, worker.status("GET", "/api/approvals", null));
    String leave = "{\"from\":\"2026-12-22\",\"to\":\"2026-12-23\",\"reason\":\"Family\"}";
    assertEquals(400, worker.status("POST", "/api/me/leave", "{\"from\":\"2026-12-20\",\"to\":\"2026-12-23\",\"reason\":\"Late\"}"));
    assertEquals(200, worker.status("POST", "/api/me/leave", leave));
    assertEquals(409, worker.status("POST", "/api/me/leave", leave), "same dates twice");
    var other = new Client().open();
    assertEquals(200, other.login("/api/login", "sunil", PASSWORD));
    assertEquals(200, other.status("POST", "/api/me/leave", leave));
    assertEquals(200, manager.status("POST", "/api/me/leave", leave));

    String waiting = manager.send("GET", "/api/approvals", null).body();
    assertTrue(waiting.contains("Ravi") && !waiting.contains("Sunil") && !waiting.contains("Meena"), waiting);
    String all = owner.send("GET", "/api/approvals", null).body();
    String ravis = find(all, "\"id\":(\\d+),\"staffId\":" + ravi + ","), sunils = find(all, "\"id\":(\\d+),\"staffId\":" + sunil + ",");
    String meenas = find(all, "\"id\":(\\d+),\"staffId\":" + meena + ",");
    assertEquals(403, manager.status("POST", "/api/leave/" + sunils + "/approve", null));
    assertEquals(403, manager.status("POST", "/api/leave/" + meenas + "/approve", null), "not their own");
    assertEquals(200, manager.status("POST", "/api/leave/" + ravis + "/approve", null));
    assertEquals(409, manager.status("POST", "/api/leave/" + ravis + "/reject", null));
    assertEquals("meena", db.sql("SELECT decided_by FROM leave_request WHERE id = ?").param(ravis).query(String.class).single());
    assertEquals("meena", db.sql("SELECT username FROM audit_log WHERE action = 'leave.approved'").query(String.class).single());
    assertTrue(owner.send("GET", "/api/attendance/2026-12-23", null).body().contains("\"status\":\"V\""));
    String me = worker.send("GET", "/api/me", null).body();
    assertTrue(me.contains("LEAVE_APPROVED") && me.contains("\"used\":2") && me.contains("\"status\":\"APPROVED\""), me);
    assertEquals(200, owner.status("POST", "/api/leave/" + sunils + "/reject", null));
    assertFalse(owner.send("GET", "/api/attendance/2026-12-22", null).body().contains("Sunil\",\"off\":null,\"selfie\":false,\"shift\":null,\"mark\":{\"status\":\"V\""));
    assertEquals(200, manager.status("DELETE", "/api/me/leave/" + meenas, null));

    assertEquals(200, owner.status("PUT", "/api/staff/" + meena + "/manager", "{\"manager\":false}"));
    assertEquals(401, manager.status("GET", "/api/attendance/" + TODAY, null));
    assertEquals(200, manager.login("/api/login", "meena", PASSWORD));
    assertEquals(403, manager.status("GET", "/api/attendance/" + TODAY, null));
    assertEquals("STAFF", role("meena"));
    assertEquals(java.util.List.of(), branchesOf("meena"));

    db.sql("DELETE FROM memberships WHERE user_id = (SELECT id FROM users WHERE username = 'meena')").update();
    assertEquals(401, manager.status("GET", "/api/me", null), "no business, no session");
    var outsider = manager.send("POST", "/api/login", "{\"username\":\"meena\",\"password\":\"" + PASSWORD + "\"}");
    assertEquals(401, outsider.statusCode());
    assertTrue(outsider.body().contains("Wrong username or password"), outsider.body());
  }

  @Test
  void aRemovedMembershipEndsTheSession() throws Exception {
    var owner = new Client().open();
    assertEquals(200, owner.login("/api/setup", "owner", PASSWORD));
    assertEquals(200, owner.status("GET", "/api/home", null));
    db.sql("DELETE FROM memberships WHERE user_id = (SELECT id FROM users WHERE username = 'owner')").update();
    assertEquals(401, owner.status("GET", "/api/home", null));
    String session = owner.send("GET", "/api/session", null).body();
    assertTrue(session.contains("\"user\":null"), session);
  }

  private long insert(String sql) {
    var key = new org.springframework.jdbc.support.GeneratedKeyHolder();
    db.sql(sql).update(key);
    return key.getKey().longValue();
  }

  private String settingsOf(long tenant) {
    return db.sql("SELECT * FROM settings WHERE tenant_id = " + tenant).query().singleRow().toString();
  }

  /** Everything this business has, to compare before and after. */
  private String rowsOf(long tenant) {
    var out = new StringBuilder();
    for (String table : new java.util.TreeSet<>(com.staffbook.tenancy.SqlGuard.BUSINESS_TABLES))
      out.append(table).append(db.sql("SELECT * FROM " + table + " WHERE tenant_id = " + tenant + " ORDER BY 1, 2, 3").query().listOfRows()).append('\n');
    return out.toString();
  }

  @Test
  void anotherBusinessIsInvisible() throws Exception {
    var owner = new Client().open();
    assertEquals(200, owner.login("/api/setup", "owner", PASSWORD));
    String mine = hire(owner, "Amit", "null");
    long web = db.sql("SELECT id FROM tenants").query(Long.class).single();
    long b = insert("INSERT INTO tenants (name, created_at) VALUES ('Other', UTC_TIMESTAMP())");
    long shift = insert("INSERT INTO shift (tenant_id, name, start_time, end_time) VALUES (" + b + ", 'Bshift', '09:00', '18:00')");
    long branch = insert("INSERT INTO branch (tenant_id, name) VALUES (" + b + ", 'Bbranch')");
    long staff = insert("INSERT INTO staff (tenant_id, name, job, pay_type, rate, advance_balance, installment, shift_id, branch_id) VALUES ("
        + b + ", 'Bstaff', 'Helper', 'monthly', 9000, 500, 70, " + shift + ", " + branch + ")");
    String row = " (tenant_id, staff_id, ", at = ") VALUES (" + b + ", " + staff + ", ";
    db.sql("INSERT INTO holiday (tenant_id, day, name) VALUES (" + b + ", '2026-12-21', 'Bday')").update();
    db.sql("INSERT INTO attendance" + row + "work_date, status, check_in" + at + "'2026-12-21', 'P', '09:00')").update();
    db.sql("INSERT INTO payslips" + row + "pay_month, base, overtime, fine, advance, net, present, late, half, absent, leave_days, ot_hours, status"
        + at + "'2026-12', 9000, 0, 0, 70, 8930, 1, 0, 0, 0, 0, 0, 'FINALISED')").update();
    db.sql("INSERT INTO settings (tenant_id, late_fine, radius, shop_lat, shop_lng, selfie_days, leave_days, pf_rate, pt_amount) VALUES ("
        + b + ", 77, 777, 7.5, 7.5, 77, 7, 7, 77)").update();
    long leave = insert("INSERT INTO leave_request" + row + "from_date, to_date, reason, created_at" + at + "'2026-12-22', '2026-12-22', 'Breason', UTC_TIMESTAMP())");
    long bonus = insert("INSERT INTO adjustment" + row + "pay_month, kind, amount, reason" + at + "'2026-12', 'BONUS', 5, 'Bbonus')");
    long raise = insert("INSERT INTO salary_revision" + row + "effective_month, pay_type, rate, reason" + at + "'2027-01', 'monthly', 9500, 'Braise')");
    insert("INSERT INTO audit_log (tenant_id, at, username, action, subject, details) VALUES (" + b + ", UTC_TIMESTAMP(), 'x', 'x', 'Baudit', '')");

    String theirs = rowsOf(b);

    for (String path : new String[] {"/api/home", "/api/payroll/2026-12", "/api/shifts", "/api/holidays", "/api/branches",
        "/api/approvals", "/api/attendance/" + TODAY, "/api/audit"}) {
      var seen = owner.send("GET", path, null);
      assertEquals(200, seen.statusCode(), path);
      for (String name : new String[] {"Bstaff", "Bshift", "Bbranch", "Bday", "Breason", "Bbonus", "Baudit"})
        assertFalse(seen.body().contains(name), path + ": " + seen.body());
    }
    assertTrue(owner.send("GET", "/api/home", null).body().contains("\"present\":0,\"absent\""));
    assertFalse(owner.send("GET", "/api/attendance/" + TODAY, null).body().contains("Holiday"), "their holiday is not ours");
    assertNotNull(redis.opsForValue().get("t:" + web + ":cache:home"));

    String details = "{\"name\":\"Amit\",\"job\":\"Helper\",";
    for (String[] call : new String[][] {
        {"GET", "/api/staff/" + staff, null}, {"PUT", "/api/staff/" + staff, details + "\"phone\":\"\"}"},
        {"POST", "/api/staff/" + staff + "/advances", "{\"amount\":1,\"installment\":1}"},
        {"DELETE", "/api/staff/" + mine + "/salary/" + raise, null}, {"DELETE", "/api/staff/" + staff + "/salary/" + raise, null},
        {"PUT", "/api/staff/" + mine, details + "\"shiftId\":" + shift + "}"},
        {"PUT", "/api/staff/" + mine, details + "\"branchId\":" + branch + "}"},
        {"GET", "/api/payroll/2026-12/payslips/" + staff, null}, {"DELETE", "/api/payroll/adjustments/" + bonus, null},
        {"PUT", "/api/attendance/" + TODAY + "/" + staff, "{\"status\":\"A\",\"otHours\":0}"},
        {"POST", "/api/checkins/" + staff + "/approve", null}, {"POST", "/api/leave/" + leave + "/approve", null},
        {"PUT", "/api/branches/" + branch + "/location", "{\"lat\":1,\"lng\":1}"}, {"DELETE", "/api/branches/" + branch, null},
        {"DELETE", "/api/shifts/" + shift, null}, {"DELETE", "/api/holidays/2026-12-21", null}})
      assertEquals(404, owner.status(call[0], call[1], call[2]), call[0] + " " + call[1]);

    // These change many rows at once, or a row that has no id.
    for (String step : new String[] {"finalise", "reopen", "finalise", "pay"}) {
      assertEquals(200, owner.status("POST", "/api/payroll/2026-12/" + step, null), step);
      assertEquals(1, count("payslips WHERE tenant_id = " + b + " AND status = 'FINALISED' AND paid_on IS NULL"), "their payslip after our " + step);
      assertEquals(1, count("staff WHERE tenant_id = " + b + " AND advance_balance = 500"), "their advance after our " + step);
    }
    for (String[] put : new String[][] {
        {"/api/settings", "{\"lateFine\":1,\"radius\":11,\"selfieDays\":1,\"leaveDays\":1}"},
        {"/api/settings/statutory", "{\"pfRate\":1,\"pfCeiling\":1,\"esiRate\":1,\"esiEmployerRate\":1,\"esiCeiling\":1,\"ptAmount\":1,\"ptAbove\":1}"},
        {"/api/settings/shop", "{\"lat\":1,\"lng\":1}"}}) {
      String before = settingsOf(b);
      assertEquals(200, owner.status("PUT", put[0], put[1]), put[0]);
      assertEquals(before, settingsOf(b), "their settings after our " + put[0]);
    }
    assertEquals(200, owner.status("POST", "/api/attendance/" + TODAY + "/all-present", null));
    assertEquals(theirs, rowsOf(b), "every row of theirs is as it was");
    assertEquals(200, owner.status("POST", "/api/shifts",
        "{\"name\":\"Bshift\",\"start\":\"09:00\",\"end\":\"18:00\",\"graceMinutes\":10,\"weeklyOff\":null}"), "names are unique per business");

    assertThrows(org.springframework.dao.DataIntegrityViolationException.class, () -> db.sql(
        "INSERT INTO advances (tenant_id, staff_id, amount, installment, given_on) VALUES (" + web + ", " + staff + ", 1, 1, '2026-12-21')").update(),
        "the database refuses a child of another business's staff");
  }

  @Test
  void settingsStartWithTheDefaultsAndHistoryKnowsTheUser() throws Exception {
    var owner = new Client().open();
    assertEquals(200, owner.login("/api/setup", "owner", PASSWORD));
    assertEquals(0, count("settings"));
    assertEquals(200, owner.status("PUT", "/api/settings/shop", "{\"lat\":12.5,\"lng\":77.5}"), "before anyone read them");
    String settings = owner.send("GET", "/api/settings", null).body();
    assertTrue(settings.contains("\"lateFine\":50,\"radius\":100,\"shopLat\":12.5"), settings);
    assertTrue(settings.contains("\"selfieDays\":90,\"leaveDays\":12,\"pfRate\":12.0,\"pfCeiling\":15000"), settings);
    assertEquals(1, count("audit_log a JOIN users u ON u.id = a.user_id JOIN tenants t ON t.id = a.tenant_id WHERE a.action = 'settings.changed'"));
  }

  @Test
  void aRemovedShiftLeavesItsStaffWithoutOne() throws Exception {
    var owner = new Client().open();
    assertEquals(200, owner.login("/api/setup", "owner", PASSWORD));
    assertEquals(200, owner.status("POST", "/api/shifts",
        "{\"name\":\"Day\",\"start\":\"09:00\",\"end\":\"18:00\",\"graceMinutes\":10,\"weeklyOff\":7}"));
    String shift = find(owner.send("GET", "/api/shifts", null).body(), "\"id\":(\\d+)");
    String id = hire(owner, "Amit", "null");
    assertEquals(200, owner.status("PUT", "/api/staff/" + id, "{\"name\":\"Amit\",\"job\":\"Helper\",\"shiftId\":" + shift + "}"));
    assertEquals(200, owner.status("DELETE", "/api/shifts/" + shift, null));
    assertTrue(owner.send("GET", "/api/staff/" + id, null).body().contains("\"shiftId\":null"));
  }

  @Test
  void theRoleIsReadOnEveryRequest() throws Exception {
    var owner = new Client().open();
    assertEquals(200, owner.login("/api/setup", "owner", PASSWORD));
    assertEquals(200, owner.status("GET", "/api/home", null));
    db.sql("UPDATE memberships SET role = 'STAFF'").update();
    assertEquals(403, owner.status("GET", "/api/home", null), "no longer the owner");
    String session = owner.send("GET", "/api/session", null).body();
    assertTrue(session.contains("\"username\":\"owner\"") && session.contains("\"role\":\"staff\""), session);
    db.sql("UPDATE memberships SET role = 'OWNER'").update();
    assertEquals(200, owner.status("GET", "/api/home", null), "the session itself is untouched");
  }

  @Test
  void aManagerWithoutABranchHandlesStaffWithoutABranch() throws Exception {
    var owner = new Client().open();
    assertEquals(200, owner.login("/api/setup", "owner", PASSWORD));
    assertEquals(200, owner.status("POST", "/api/branches", "{\"name\":\"North\"}"));
    String north = find(owner.send("GET", "/api/branches", null).body(), "\"id\":(\\d+)");
    String meena = hire(owner, "Meena", "null");
    hire(owner, "Ravi", "null");
    hire(owner, "Sunil", north);
    assertEquals(200, owner.status("PUT", "/api/staff/" + meena + "/manager", "{\"manager\":true}"));
    var manager = new Client().open();
    assertEquals(200, manager.login("/api/login", "meena", PASSWORD));
    String team = manager.send("GET", "/api/attendance/" + TODAY, null).body();
    assertTrue(team.contains("Ravi") && !team.contains("Sunil") && !team.contains("Meena"), team);
  }

  @Test
  void wholeFlow() throws Exception {
    var nobody = new Client().open();
    assertEquals(401, nobody.status("GET", "/api/home", null));

    var owner = new Client().open();
    assertEquals(400, owner.login("/api/setup", "owner", "short"));
    assertEquals(200, owner.login("/api/setup", "owner", PASSWORD));
    assertEquals(1, db.sql("SELECT COUNT(*) FROM tenants WHERE web_login").query(Integer.class).single());
    assertEquals("OWNER", db.sql("SELECT role FROM memberships").query(String.class).single());
    assertEquals(403, nobody.login("/api/setup", "other", PASSWORD));

    assertEquals(200, owner.status("POST", "/api/shifts",
        "{\"name\":\"Day\",\"start\":\"09:00\",\"end\":\"18:00\",\"graceMinutes\":10,\"weeklyOff\":7}"));
    String shift = owner.send("GET", "/api/shifts", null).body().replaceAll(".*\"id\":(\\d+).*", "$1");
    var added = owner.send("POST", "/api/staff", "{\"details\":{\"name\":\"Amit\",\"job\":\"Helper\",\"phone\":\"98765 43210\",\"shiftId\":" + shift + "},\"pay\":{\"type\":\"daily\",\"rate\":500}}");
    assertEquals(200, added.statusCode(), added.body());
    String id = added.body().replaceAll(".*\"id\":(\\d+).*", "$1");
    assertEquals(200, owner.status("PUT", "/api/staff/" + id + "/login", "{\"username\":\"amit\",\"password\":\"" + PASSWORD + "\"}"));
    assertEquals(200, owner.status("POST", "/api/staff/" + id + "/advances", "{\"amount\":200,\"installment\":100}"));

    var staff = new Client().open();
    assertEquals(200, staff.login("/api/login", "amit", PASSWORD));
    assertEquals(403, staff.status("GET", "/api/home", null));
    String selfie = "{\"selfie\":\"" + Base64.getEncoder().encodeToString(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1, 2}) + "\"}";
    assertEquals(409, staff.status("POST", "/api/me/checkin", selfie), "consent comes first");
    assertEquals(200, staff.status("POST", "/api/me/consent", null));
    assertEquals(400, staff.status("POST", "/api/me/checkin", "{\"selfie\":\"aGVsbG8=\"}"), "not a photo");
    assertEquals(400, staff.status("POST", "/api/me/checkin", "{}"), "selfie is required");
    var checked = staff.send("POST", "/api/me/checkin", selfie);
    assertEquals(200, owner.status("GET", "/api/attendance/" + TODAY + "/" + id + "/selfie", null));
    assertEquals(403, staff.status("GET", "/api/attendance/" + TODAY + "/" + id + "/selfie", null));
    assertTrue(checked.body().contains("location not verified"), checked.body());
    assertEquals(409, staff.status("POST", "/api/me/checkin", "{}"));
    assertTrue(owner.send("GET", "/api/approvals", null).body().contains("location not verified"));
    assertEquals(200, owner.status("POST", "/api/checkins/" + id + "/approve", null));
    assertTrue(owner.send("GET", "/api/home", null).body().contains("\"present\":1"), "cache must be dropped");
    assertTrue(owner.send("GET", "/api/home", null).body().contains("\"late\":1"), "09:30 is late for a 09:00 shift");
    String live = owner.send("GET", "/api/home", null).body();
    assertTrue(live.contains("\"since\":\"09:30\""), "checked in and not out yet: " + live);
    assertTrue(live.contains("{\"date\":\"" + TODAY + "\",\"present\":1}") || live.contains("{\"present\":1,\"date\":\"" + TODAY + "\"}"), live);
    time(11, 0);
    var out = staff.send("POST", "/api/me/checkout", "{}");
    assertEquals(200, out.statusCode(), out.body());
    assertTrue(out.body().contains("\"workedMinutes\":90") && out.body().contains("\"status\":\"H\""), out.body());
    assertEquals(409, staff.status("POST", "/api/me/checkout", "{}"));
    String day = "/api/attendance/" + TODAY + "/" + id;
    String fix = "{\"status\":\"P\",\"otHours\":0,\"checkIn\":\"09:00\",\"checkOut\":\"18:00\"";
    assertEquals(400, owner.status("PUT", day, fix + "}"), "a correction needs a reason");
    assertEquals(200, owner.status("PUT", day, fix + ",\"reason\":\"Phone was off\"}"));
    assertTrue(owner.send("GET", "/api/attendance/" + TODAY, null).body().contains("\"workedMinutes\":540"));
    assertEquals(200, owner.status("PUT", "/api/staff/" + id, "{\"name\":\"Amit K\",\"job\":\"Cashier\",\"shiftId\":" + shift + "}"));

    String month = YearMonth.from(TODAY).toString();
    String payUrl = "/api/staff/" + id + "/salary";
    assertEquals(200, owner.status("POST", payUrl, "{\"month\":\"2027-01\",\"type\":\"daily\",\"rate\":900,\"reason\":\"raise\"}"));
    assertTrue(owner.send("GET", "/api/staff/" + id, null).body().contains("\"rate\":500"), "a future raise does not apply yet");
    assertTrue(owner.send("GET", "/api/payroll/2027-01", null).body().contains("Amit K"));
    assertEquals(200, owner.status("POST", payUrl, "{\"month\":\"" + month + "\",\"type\":\"daily\",\"rate\":600,\"reason\":\"raise\"}"));
    assertTrue(owner.send("GET", "/api/payroll/" + month, null).body().contains("\"base\":600"));
    String adjust = "/api/payroll/" + month + "/adjustments";
    assertEquals(400, owner.status("POST", adjust, "{\"staffId\":" + id + ",\"kind\":\"BONUS\",\"amount\":50,\"reason\":\" \"}"));
    assertEquals(200, owner.status("POST", adjust, "{\"staffId\":" + id + ",\"kind\":\"BONUS\",\"amount\":50,\"reason\":\"festival\"}"));
    assertEquals(200, owner.status("POST", adjust, "{\"staffId\":" + id + ",\"kind\":\"DEDUCTION\",\"amount\":20,\"reason\":\"uniform\"}"));
    assertEquals(403, staff.status("POST", adjust, "{}"));
    // 600 + 50 bonus - 20 deduction - 100 advance
    assertTrue(owner.send("GET", "/api/payroll/" + month, null).body().contains("\"net\":530"));
    String run = "/api/payroll/" + month;
    assertEquals(409, owner.status("POST", run + "/pay", null), "nothing finalised yet");
    assertEquals(409, owner.status("GET", run + "/payslips/" + id, null), "a draft has no payslip");
    assertEquals(200, owner.status("POST", run + "/finalise", null));
    assertEquals(200, owner.status("POST", run + "/finalise", null));
    assertTrue(owner.send("GET", "/api/staff/" + id, null).body().contains("\"advance\":100"), "recovered once only");
    assertFalse(staff.send("GET", "/api/me", null).body().contains("\"bonus\":50"), "staff see paid payslips only");
    assertEquals(409, staff.status("GET", "/api/me/payslips/" + month, null));
    assertEquals(200, owner.status("POST", run + "/reopen", null));
    assertTrue(owner.send("GET", "/api/staff/" + id, null).body().contains("\"advance\":200"), "reopening returns the recovery");
    assertTrue(owner.send("GET", run, null).body().contains("\"status\":\"DRAFT\""));
    assertEquals(200, owner.status("POST", run + "/finalise", null));
    assertTrue(owner.send("GET", run + "/payslips/" + id, null).body().startsWith("%PDF-1.4"));
    assertEquals(200, owner.status("POST", run + "/pay", null));
    assertEquals(409, owner.status("POST", run + "/pay", null));
    assertEquals(409, owner.status("POST", run + "/reopen", null), "paid stays locked");
    assertTrue(owner.send("GET", run, null).body().contains("\"paidOn\":\"" + TODAY + "\""));
    assertTrue(staff.send("GET", "/api/me/payslips/" + month, null).body().contains("Net pay"));
    assertEquals(200, owner.status("POST", "/api/staff",
        "{\"details\":{\"name\":\"Hema\",\"job\":\"Packer\"},\"pay\":{\"type\":\"hourly\",\"rate\":100}}"));
    assertTrue(owner.send("GET", "/api/staff/" + id, null).body().contains("\"advance\":100"));
    assertEquals(409, owner.status("POST", adjust, "{\"staffId\":" + id + ",\"kind\":\"BONUS\",\"amount\":50,\"reason\":\"late\"}"));
    assertEquals(409, owner.status("POST", payUrl, "{\"month\":\"" + month + "\",\"type\":\"daily\",\"rate\":700,\"reason\":\"x\"}"));
    assertEquals(200, owner.status("PUT", "/api/staff/" + id + "/login", "{\"username\":\"amit\",\"password\":\"" + PASSWORD + "\"}"));
    assertEquals(401, staff.status("GET", "/api/me", null), "a replaced login ends its old sessions");
    assertEquals(200, staff.login("/api/login", "amit", PASSWORD));
    assertTrue(staff.send("GET", "/api/me", null).body().contains("\"bonus\":50"));
    assertEquals(409, owner.status("PUT", "/api/attendance/" + TODAY + "/" + id, "{\"status\":\"A\",\"otHours\":0}"));

    assertEquals(200, owner.status("POST", "/api/staff/" + id + "/deactivate", "{}"));
    assertEquals(401, staff.status("GET", "/api/me", null), "leaving removes the login");
    assertEquals(0, count("users WHERE username = 'amit'"), "no user is left without a business");
    assertTrue(owner.send("GET", "/api/payroll/" + month, null).body().contains("Amit K"), "history stays");
    assertTrue(owner.send("GET", "/api/audit", null).body().contains("staff.deactivated"));
    assertFalse(owner.send("GET", "/api/audit", null).body().contains(PASSWORD));

    assertEquals(404, owner.status("GET", "/api/backup", null), "no whole-database download from the web app");
    assertEquals(404, owner.status("POST", "/api/restore", "{}"), "no restore from the web app");

    var owner2 = new Client().open();
    assertEquals(200, owner2.login("/api/login", "owner", PASSWORD));
    assertEquals(400, owner.status("POST", "/api/password", "{\"current\":\"wrong-password\",\"next\":\"another-test-password\"}"));
    assertEquals(200, owner.status("POST", "/api/password", "{\"current\":\"" + PASSWORD + "\",\"next\":\"another-test-password\"}"));
    assertEquals(200, owner.status("GET", "/api/home", null), "the session that changed it stays");
    assertEquals(401, owner2.status("GET", "/api/home", null), "other sessions end");
    assertEquals(401, owner2.login("/api/login", "owner", PASSWORD));
    for (int i = 0; i < 4; i++) assertEquals(401, nobody.login("/api/login", "owner", "wrong-password")); // five with the one above
    assertEquals(429, nobody.login("/api/login", "owner", "another-test-password"));
    assertEquals(204, owner.status("POST", "/api/logout", null));
    assertEquals(401, owner.status("GET", "/api/home", null));
  }
}
