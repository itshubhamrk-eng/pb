package com.staffbook.tenancy;

import static org.junit.jupiter.api.Assertions.*;

import com.staffbook.TestSupport;
import com.staffbook.identity.WebSetup;
import java.net.http.HttpResponse;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.JsonNode;

/**
 * Business A can never read, change or export business B's data, and nobody without the role can see a salary. Both
 * businesses are built the same way through the API; every name of B's starts with "Bee" and every id of B's is in a
 * range of its own, so anything of B's that reaches A shows.
 */
class IsolationTest extends TestSupport {
  private static final String PASSWORD = "test-only-password";
  private static final int B_IDS = 100_000, A_IDS = 7_000_000;
  /** An id of B's under any of the names the API gives ids. */
  private static final Pattern B_ID = Pattern.compile("\"(?:id|staffId|shiftId|branchId)\":1\\d{5}\\b");
  private static final String SELFIE =
      "{\"selfie\":\"" + Base64.getEncoder().encodeToString(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1, 2}) + "\"}";
  private static final String PAID = "2026-10", FINALISED = "2026-11", DRAFT = "2026-12";
  private static final String PAST = "2026-12-18";

  /** One business and the ids of what it has. */
  private record Biz(String name, long tenant, Client owner, Client staff, long branch, long emptyBranch, long shift,
      String holiday, long staff1, long staff2, long revision, long adjustment, long leaveCancel, long leaveApprove,
      long leaveReject) {
    /** The same business, with the second person in the places where a request names a person or their records. */
    Biz colleague(long leaveOfColleague) {
      return new Biz(name, tenant, owner, staff, branch, emptyBranch, shift, holiday, staff2, staff1, revision, adjustment,
          leaveOfColleague, leaveOfColleague, leaveOfColleague);
    }
  }

  /** Values that differ between the two businesses, so that reading the other's row would show. */
  private record Settings(int lateFine, int radius, int selfieDays, int leaveDays, int pfRate, int ptAbove, double lat) {
    static Settings of(String business) {
      return business.equals("Aay") ? new Settings(11, 111, 31, 13, 11, 1111, 12.5) : new Settings(22, 222, 32, 14, 9, 2222, 13.5);
    }
  }

  /**
   * One way into the API. other is the answer A gets when it sends this with B's ids (200 for routes that name nothing of
   * anybody's, which then act on A alone); own is the answer a business gets for its own.
   */
  private record Route(String method, String pattern, int other, int own, Function<Biz, List<Object>> vars,
      Function<Biz, String> body) {
    boolean read() { return method.equals("GET"); }

    /** Hands out a file made from one person's records. */
    boolean export() { return read() && (pattern.contains("payslips") || pattern.endsWith("selfie")); }

    /** What only a staff login may call. */
    boolean self() { return pattern.equals("/api/me") || pattern.startsWith("/api/me/"); }

    /** What a manager may call, besides their own /api/me. */
    boolean handler() {
      return List.of("/api/attendance", "/api/checkins", "/api/leave/", "/api/approvals").stream().anyMatch(pattern::startsWith);
    }

    String path(Biz ids) {
      var path = pattern;
      for (Object value : vars.apply(ids)) path = path.replaceFirst("\\{\\w+}", String.valueOf(value));
      assertFalse(path.contains("{"), "unfilled: " + path);
      return path;
    }

    HttpResponse<String> send(Client client, Biz ids) throws Exception {
      return client.send(method, path(ids), body == null ? null : body.apply(ids));
    }

    @Override
    public String toString() { return method + " " + pattern; }
  }

  private static Route route(String method, String pattern, int other, int own, Function<Biz, List<Object>> vars, String body) {
    return new Route(method, pattern, other, own, vars, body == null ? null : ids -> body);
  }

  /** A route that names nothing: each business reaches only its own with it. */
  private static Route plain(String method, String pattern, String body) {
    return route(method, pattern, 200, 200, ids -> List.of(), body);
  }

  private static final Function<Biz, List<Object>> NONE = ids -> List.of();
  private static final String DETAILS = "{\"name\":\"Renamed\",\"job\":\"Helper\"}";
  private static final String NEW_STAFF = "{\"details\":{\"name\":\"Newcomer\",\"job\":\"Helper\"},\"pay\":{\"type\":\"monthly\",\"rate\":15000}}";

  /** Every route, in an order in which one business can use all of them on its own records, one after another. */
  private static List<Route> routes() {
    Function<Biz, List<Object>> staff = ids -> List.of(ids.staff1()), leaver = ids -> List.of(ids.staff2()),
        branch = ids -> List.of(ids.emptyBranch()), today = ids -> List.of(TODAY),
        todayStaff = ids -> List.of(TODAY, ids.staff1()), month = ids -> List.of(FINALISED);
    return List.of(
        plain("GET", "/api/home", null),
        plain("GET", "/api/branches", null),
        plain("GET", "/api/shifts", null),
        plain("GET", "/api/holidays", null),
        plain("GET", "/api/settings", null),
        plain("GET", "/api/audit", null),
        plain("GET", "/api/approvals", null),
        route("GET", "/api/attendance/{date}", 200, 200, today, null),
        route("GET", "/api/payroll/{month}", 200, 200, month, null),
        plain("GET", "/api/me", null),
        route("GET", "/api/staff/{id}", 404, 200, staff, null),
        route("GET", "/api/attendance/{date}/{id}/selfie", 404, 200, todayStaff, null),
        route("GET", "/api/payroll/{month}/payslips/{staffId}", 404, 200, ids -> List.of(FINALISED, ids.staff1()), null),
        route("GET", "/api/me/payslips/{month}", 200, 200, ids -> List.of(PAID), null),

        route("PUT", "/api/staff/{id}", 404, 200, staff, DETAILS),
        route("POST", "/api/staff/{id}/salary", 404, 200, staff,
            "{\"month\":\"2027-02\",\"type\":\"monthly\",\"rate\":100,\"reason\":\"change\"}"),
        route("DELETE", "/api/staff/{id}/salary/{revision}", 404, 200, ids -> List.of(ids.staff1(), ids.revision()), null),
        route("PUT", "/api/staff/{id}/payroll-details", 404, 200, staff, "{\"pf\":false,\"esi\":false,\"bankAccount\":\"222\"}"),
        route("POST", "/api/staff/{id}/advances", 404, 200, staff, "{\"amount\":5,\"installment\":5}"),
        route("PUT", "/api/staff/{id}/manager", 404, 200, staff, "{\"manager\":false}"),
        // Web logins are written on the web only: a phone gets 403 whoever it asks about.
        route("PUT", "/api/staff/{id}/login", 403, 403, staff, "{\"username\":\"someone\",\"password\":\"" + PASSWORD + "\"}"),
        plain("POST", "/api/staff", NEW_STAFF),
        plain("POST", "/api/branches", "{\"name\":\"Extra branch\"}"),
        route("PUT", "/api/branches/{id}/location", 404, 200, branch, "{\"lat\":1,\"lng\":1}"),
        route("DELETE", "/api/branches/{id}", 404, 200, branch, null),
        plain("POST", "/api/shifts", "{\"name\":\"Extra shift\",\"start\":\"10:00\",\"end\":\"19:00\",\"graceMinutes\":5}"),
        plain("POST", "/api/holidays", "{\"day\":\"2027-01-01\",\"name\":\"Extra holiday\"}"),
        route("DELETE", "/api/holidays/{day}", 404, 200, ids -> List.of(ids.holiday()), null),
        plain("PUT", "/api/settings", "{\"lateFine\":1,\"radius\":11,\"selfieDays\":1,\"leaveDays\":1}"),
        plain("PUT", "/api/settings/statutory",
            "{\"pfRate\":1,\"pfCeiling\":1,\"esiRate\":1,\"esiEmployerRate\":1,\"esiCeiling\":1,\"ptAmount\":1,\"ptAbove\":1}"),
        plain("PUT", "/api/settings/shop", "{\"lat\":1,\"lng\":1}"),
        plain("POST", "/api/me/checkout", "{}"),
        route("POST", "/api/checkins/{id}/{decision}", 404, 200, ids -> List.of(ids.staff1(), "reject"), null),
        plain("POST", "/api/me/consent", null),
        // A's person still has a check-in waiting, because A's own decisions above were about B's.
        route("POST", "/api/me/checkin", 409, 200, NONE, SELFIE),
        route("POST", "/api/checkins/{id}/{decision}", 404, 200, ids -> List.of(ids.staff1(), "approve"), null),
        route("PUT", "/api/attendance/{date}/{id}", 404, 200, todayStaff,
            "{\"status\":\"A\",\"otHours\":0,\"reason\":\"correction\"}"),
        route("POST", "/api/attendance/{date}/all-present", 200, 200, today, null),
        route("POST", "/api/leave/{id}/{decision}", 404, 200, ids -> List.of(ids.leaveApprove(), "approve"), null),
        route("POST", "/api/leave/{id}/{decision}", 404, 200, ids -> List.of(ids.leaveReject(), "reject"), null),
        plain("POST", "/api/me/leave", "{\"from\":\"2026-12-28\",\"to\":\"2026-12-28\",\"reason\":\"another\"}"),
        route("DELETE", "/api/me/leave/{id}", 404, 200, ids -> List.of(ids.leaveCancel()), null),
        plain("POST", "/api/me/notices/seen", null),
        new Route("POST", "/api/payroll/{month}/adjustments", 404, 200, ids -> List.of(DRAFT),
            ids -> "{\"staffId\":" + ids.staff1() + ",\"kind\":\"BONUS\",\"amount\":7,\"reason\":\"extra\"}"),
        route("DELETE", "/api/payroll/adjustments/{id}", 404, 200, ids -> List.of(ids.adjustment()), null),
        route("POST", "/api/payroll/{month}/reopen", 200, 200, month, null),
        route("POST", "/api/payroll/{month}/finalise", 200, 200, month, null),
        route("POST", "/api/payroll/{month}/pay", 200, 200, month, null),
        route("DELETE", "/api/shifts/{id}", 404, 200, ids -> List.of(ids.shift()), null),
        route("POST", "/api/staff/{id}/deactivate", 404, 200, leaver, "{}"),
        route("POST", "/api/staff/{id}/activate", 404, 200, leaver, null));
  }

  /**
   * Routes that name no business's record and are tested elsewhere, so the table above need not have them. A path ending
   * in ** stands for everything under it.
   */
  private static final Map<String, String> EXEMPT = Map.of(
      "/api/session", "says who the cookie belongs to (ApiTest, TokenTest)",
      "/api/setup", "creates the one web business (ApiTest, oneWebTenantOnly)",
      "/api/login", "web login by username (ApiTest, oneWebTenantOnly)",
      "/api/logout", "ends the caller's own session (ApiTest)",
      "/api/password", "changes the caller's own web password (ApiTest, TokenTest)",
      "/api/auth/**", "phone login and the caller's own account (OtpTest, TokenTest)");

  @Autowired private WebSetup web;
  @Autowired private PasswordEncoder encoder;
  @Autowired @Qualifier("requestMappingHandlerMapping") private RequestMappingHandlerMapping mappings;

  private Biz a, b;

  @BeforeEach
  void twoBusinesses() throws Exception {
    // B comes first and in the lower range: ids only grow, so whatever A creates later cannot fall into B's.
    nextIds(B_IDS);
    b = business("Bee", insert("INSERT INTO tenants (name, created_at) VALUES ('Bee Stores', UTC_TIMESTAMP())"),
        "9200000", "2026-12-26", 44444);
    nextIds(A_IDS);
    a = business("Aay", web.create("Aay Stores"), "9100000", "2026-12-25", 11111);
  }

  @AfterAll
  static void leaveNothing(@Autowired JdbcClient db, @Autowired StringRedisTemplate redis) {
    wipe(db, redis);
  }

  // ---- seeding ----

  private void nextIds(int from) {
    for (String table : List.of("staff", "branch", "shift", "leave_request", "adjustment", "salary_revision", "notice"))
      db.sql("ALTER TABLE " + table + " AUTO_INCREMENT = " + from).update();
  }

  private long insert(String sql, Object... params) {
    var key = new GeneratedKeyHolder();
    db.sql(sql).params(params).update(key);
    return key.getKey().longValue();
  }

  private long id(String sql, Object... params) {
    return db.sql(sql).params(params).query(Long.class).single();
  }

  /** There is no API yet that creates a person for the app, so they and their membership are inserted. */
  private long person(long tenant, String mobile, String name, String role, Long staffId) {
    long user = insert("INSERT INTO users (mobile, name, stamp, created_at) VALUES (?, ?, 1, UTC_TIMESTAMP())", mobile, name);
    if (role != null) insert("INSERT INTO memberships (tenant_id, user_id, role, staff_id) VALUES (?, ?, ?, ?)",
        tenant, user, role, staffId);
    return user;
  }

  private static void done(Client client, String method, String path, String body) throws Exception {
    var answer = client.send(method, path, body);
    assertEquals(200, answer.statusCode(), method + " " + path + " " + answer.body());
  }

  private long hire(Client owner, String name, long branch, long shift, int rate) throws Exception {
    return ok(owner.send("POST", "/api/staff", "{\"details\":{\"name\":\"" + name + "\",\"job\":\"Helper\",\"branchId\":"
        + branch + ",\"shiftId\":" + shift + "},\"pay\":{\"type\":\"monthly\",\"rate\":" + rate + "}}")).get("id").asLong();
  }

  private Biz business(String p, long tenant, String mobile, String holiday, int rate) throws Exception {
    person(tenant, mobile + "001", p + "Owner", "OWNER", null);
    Client owner = bearerLogin(mobile + "001", tenant);
    for (String branch : new String[] {"Main", "Second", "Empty"})
      done(owner, "POST", "/api/branches", "{\"name\":\"" + p + branch + "\"}");
    String byName = "SELECT id FROM branch WHERE tenant_id = ? AND name = ?";
    long main = id(byName, tenant, p + "Main"), second = id(byName, tenant, p + "Second"), empty = id(byName, tenant, p + "Empty");
    done(owner, "POST", "/api/shifts",
        "{\"name\":\"" + p + "Shift\",\"start\":\"09:00\",\"end\":\"18:00\",\"graceMinutes\":10}");
    long shift = id("SELECT id FROM shift WHERE tenant_id = ?", tenant);
    done(owner, "POST", "/api/holidays", "{\"day\":\"" + holiday + "\",\"name\":\"" + p + "Holiday\"}");
    Settings own = Settings.of(p);
    done(owner, "PUT", "/api/settings", "{\"lateFine\":" + own.lateFine() + ",\"radius\":" + own.radius() + ",\"selfieDays\":"
        + own.selfieDays() + ",\"leaveDays\":" + own.leaveDays() + "}");
    done(owner, "PUT", "/api/settings/statutory", "{\"pfRate\":" + own.pfRate()
        + ",\"pfCeiling\":15000,\"esiRate\":1,\"esiEmployerRate\":3,\"esiCeiling\":21000,\"ptAmount\":0,\"ptAbove\":"
        + own.ptAbove() + "}");
    done(owner, "PUT", "/api/settings/shop", "{\"lat\":" + own.lat() + ",\"lng\":77.5}");

    long one = hire(owner, p + "One", main, shift, rate), two = hire(owner, p + "Two", second, shift, rate + 11111);
    for (long staff : new long[] {one, two})
      done(owner, "PUT", "/api/staff/" + staff + "/payroll-details",
          "{\"pf\":false,\"esi\":false,\"bankAccount\":\"" + (tenant * 1000 + staff) + "\"}");
    person(tenant, mobile + "002", p + "One", "STAFF", one);
    person(tenant, mobile + "003", p + "Two", "STAFF", two);
    Client first = bearerLogin(mobile + "002", tenant), other = bearerLogin(mobile + "003", tenant);

    done(owner, "POST", "/api/staff/" + one + "/advances", "{\"amount\":300,\"installment\":100}");
    done(owner, "POST", "/api/staff/" + one + "/salary",
        "{\"month\":\"2027-01\",\"type\":\"monthly\",\"rate\":" + (rate + 5) + ",\"reason\":\"" + p + "Raise\"}");
    for (String month : new String[] {PAID, FINALISED, DRAFT}) {
      done(owner, "POST", "/api/payroll/" + month + "/adjustments",
          "{\"staffId\":" + one + ",\"kind\":\"BONUS\",\"amount\":50,\"reason\":\"" + p + "Bonus\"}");
      if (month.equals(DRAFT)) break;
      done(owner, "POST", "/api/payroll/" + month + "/finalise", null);
      if (month.equals(PAID)) done(owner, "POST", "/api/payroll/" + month + "/pay", null);
    }

    for (long staff : new long[] {one, two})
      done(owner, "PUT", "/api/attendance/" + PAST + "/" + staff, "{\"status\":\"P\",\"otHours\":0}");
    for (Client person : List.of(first, other)) {
      done(person, "POST", "/api/me/consent", null);
      done(person, "POST", "/api/me/checkin", SELFIE);
    }
    done(first, "POST", "/api/me/leave", "{\"from\":\"2026-12-23\",\"to\":\"2026-12-23\",\"reason\":\"" + p + "Cancel\"}");
    done(first, "POST", "/api/me/leave", "{\"from\":\"2026-12-24\",\"to\":\"2026-12-24\",\"reason\":\"" + p + "Approve\"}");
    done(first, "POST", "/api/me/leave", "{\"from\":\"2026-12-22\",\"to\":\"2026-12-22\",\"reason\":\"" + p + "Reject\"}");
    done(other, "POST", "/api/me/leave", "{\"from\":\"2026-12-23\",\"to\":\"2026-12-23\",\"reason\":\"" + p + "Colleague\"}");

    String byReason = "SELECT id FROM leave_request WHERE tenant_id = ? AND reason = ?";
    return new Biz(p, tenant, owner, first, main, empty, shift, holiday, one, two,
        id("SELECT id FROM salary_revision WHERE tenant_id = ?", tenant),
        id("SELECT id FROM adjustment WHERE tenant_id = ? AND pay_month = ?", tenant, DRAFT),
        id(byReason, tenant, p + "Cancel"), id(byReason, tenant, p + "Approve"), id(byReason, tenant, p + "Reject"));
  }

  private long colleaguesLeave(Biz of) {
    return id("SELECT id FROM leave_request WHERE tenant_id = ? AND reason = ?", of.tenant(), of.name() + "Colleague");
  }

  // ---- what is checked ----

  /** Everything this business has, to compare before and after. */
  private String rowsOf(Biz business) {
    var out = new StringBuilder();
    var queries = new ArrayList<String>();
    for (String table : new TreeSet<>(SqlGuard.BUSINESS_TABLES)) queries.add("SELECT * FROM " + table + " WHERE tenant_id = ?");
    queries.add("SELECT * FROM memberships WHERE tenant_id = ?");
    queries.add("SELECT * FROM membership_branches WHERE tenant_id = ?");
    queries.add("SELECT u.* FROM users u JOIN memberships m ON m.user_id = u.id WHERE m.tenant_id = ?");
    queries.add("SELECT * FROM tenants WHERE id = ?");
    for (String query : queries)
      out.append(query).append(db.sql(query + " ORDER BY 1, 2, 3").param(business.tenant()).query().listOfRows()).append('\n');
    return out.toString();
  }

  private static void assertNothingOfB(Object what, HttpResponse<String> answer) {
    assertFalse(answer.body().contains("Bee"), what + " shows B's: " + answer.body());
    assertFalse(B_ID.matcher(answer.body()).find(), what + " shows B's ids: " + answer.body());
  }

  private Client caller(Route route, Biz business) {
    return route.self() ? business.staff() : business.owner();
  }

  @Test
  void ownerACannotReadB() throws Exception {
    assertExactlyOwn(b);
    assertExactlyOwn(a);
    // B reads first, so that whatever is cached is B's when A asks. It also shows that the names would be seen.
    for (Route route : routes()) {
      if (!route.read() || route.export()) continue;
      var own = route.send(caller(route, b), b);
      assertEquals(200, own.statusCode(), route + " " + own.body());
      // Settings carry no name; the history and the holidays carry no ids.
      if (!route.pattern().equals("/api/settings")) assertTrue(own.body().contains("Bee"), route + " B sees its own: " + own.body());
      if (!List.of("/api/settings", "/api/audit", "/api/holidays").contains(route.pattern()))
        assertTrue(B_ID.matcher(own.body()).find(), route + " B's ids are recognised: " + own.body());
    }
    for (Route route : routes()) {
      if (!route.read() || route.export()) continue;
      var answer = route.send(caller(route, a), b);
      assertEquals(route.other(), answer.statusCode(), route + " " + answer.body());
      assertNothingOfB(route, answer);
      if (route.other() == 200 && !route.pattern().equals("/api/settings"))
        assertTrue(answer.body().contains("Aay"), route + " shows A its own: " + answer.body());
    }
    for (String month : new String[] {PAID, FINALISED, DRAFT, "2027-01"}) {
      var answer = a.owner().send("GET", "/api/payroll/" + month, null);
      assertEquals(200, answer.statusCode(), month);
      assertNothingOfB("payroll " + month, answer);
    }
    for (String date : new String[] {PAST, TODAY.toString(), b.holiday()}) {
      var answer = a.owner().send("GET", "/api/attendance/" + date, null);
      assertEquals(200, answer.statusCode(), date);
      assertNothingOfB("attendance " + date, answer);
    }
  }

  private static List<String> texts(JsonNode list, String field) {
    var out = new ArrayList<String>();
    for (JsonNode item : list) out.add(item.get(field).asString());
    return out;
  }

  private static List<Long> numbers(JsonNode list, String field) {
    var out = new ArrayList<Long>();
    for (JsonNode item : list) out.add(item.get(field).asLong());
    return out;
  }

  private static JsonNode read(Biz business, String path) throws Exception {
    return ok(business.owner().send("GET", path, null));
  }

  /**
   * Every list holds exactly what the business has: not one row more, whether or not the row carries a name or an id
   * that could be recognised as someone else's.
   */
  private void assertExactlyOwn(Biz biz) throws Exception {
    String p = biz.name();
    var people = List.of(biz.staff1(), biz.staff2());
    assertEquals(List.of(p + "Empty", p + "Main", p + "Second"), texts(read(biz, "/api/branches"), "name"));
    assertEquals(List.of(p + "Shift"), texts(read(biz, "/api/shifts"), "name"));
    var holidays = read(biz, "/api/holidays");
    assertEquals(List.of(biz.holiday()), texts(holidays, "day"));
    assertEquals(List.of(p + "Holiday"), texts(holidays, "name"));
    assertEquals(people, numbers(read(biz, "/api/attendance/" + TODAY), "id"));
    for (String month : new String[] {PAID, FINALISED, DRAFT})
      assertEquals(people, numbers(read(biz, "/api/payroll/" + month), "id"), month);
    var approvals = read(biz, "/api/approvals");
    assertEquals(people, numbers(approvals.get("checkins"), "id"));
    assertEquals(List.of(p + "Cancel", p + "Approve", p + "Reject", p + "Colleague"), texts(approvals.get("leave"), "reason"));
    long history = id("SELECT COUNT(*) FROM audit_log WHERE tenant_id = ?", biz.tenant());
    assertTrue(history > 0 && history < 200, "below the limit of the list, or a longer one would not show: " + history);
    assertEquals(history, read(biz, "/api/audit").size());
    var settings = read(biz, "/api/settings");
    Settings own = Settings.of(p);
    assertEquals(own, new Settings(settings.get("lateFine").asInt(), settings.get("radius").asInt(),
        settings.get("selfieDays").asInt(), settings.get("leaveDays").asInt(), settings.get("pfRate").asInt(),
        settings.get("ptAbove").asInt(), settings.get("shopLat").asDouble()));
  }

  /** Accepted check-ins today, which the seeding has none of: its own are waiting for approval. */
  private List<Long> atWork(Biz biz, String... names) throws Exception {
    var ids = new ArrayList<Long>();
    for (String name : names) {
      long staff = hire(biz.owner(), biz.name() + name, biz.branch(), biz.shift(), 20000);
      done(biz.owner(), "PUT", "/api/attendance/" + TODAY + "/" + staff,
          "{\"status\":\"P\",\"otHours\":0,\"checkIn\":\"09:00\"}");
      ids.add(staff);
    }
    return ids;
  }

  /** The dashboard is counts and totals, so each of them is compared. here: who is at work, out of how many staff. */
  private void assertHome(Biz biz, List<Long> here, int expected) throws Exception {
    var payroll = read(biz, "/api/payroll/" + DRAFT);
    int toPay = 0;
    for (JsonNode row : payroll) toPay += row.at("/slip/net").asInt();
    var home = read(biz, "/api/home");
    assertEquals(here.size(), home.get("present").asInt(), home.toString());
    for (String none : new String[] {"absent", "late", "leave"}) assertEquals(0, home.get(none).asInt(), none);
    assertEquals(expected, home.get("expected").asInt());
    assertEquals(here, numbers(home.get("inNow"), "id").stream().sorted().toList(), home.toString());
    for (JsonNode person : home.get("inNow")) {
      assertTrue(person.get("name").asString().startsWith(biz.name()), person.toString());
      assertEquals("09:00", person.get("since").asString());
    }
    assertEquals(List.of("2026-12-15", "2026-12-16", "2026-12-17", PAST, "2026-12-19", "2026-12-20", TODAY.toString()),
        texts(home.get("week"), "date"));
    assertEquals(List.of(0L, 0L, 0L, 2L, 0L, 0L, (long) here.size()), numbers(home.get("week"), "present"), home.toString());
    assertEquals(expected, home.get("staff").size());
    assertTrue(toPay > 0);
    assertEquals(toPay, home.get("toPay").asInt());
    // 300 given to the first person, 100 recovered in each of the two finalised months.
    assertEquals(100, home.get("advances").asInt());
  }

  @Test
  void theDashboardCountsOnlyItsOwnBusiness() throws Exception {
    var theirs = atWork(b, "Three", "Four");
    var mine = atWork(a, "Three");
    assertHome(b, theirs, 4);
    assertHome(a, mine, 3);
  }

  /** Dates and names are each business's own: taking one that B uses neither fails nor touches B's. */
  @Test
  void theSameDateAndNamesAsB() throws Exception {
    String theirs = rowsOf(b);
    done(a.owner(), "POST", "/api/holidays", "{\"day\":\"" + b.holiday() + "\",\"name\":\"AayToo\"}");
    done(a.owner(), "POST", "/api/shifts", "{\"name\":\"BeeShift\",\"start\":\"10:00\",\"end\":\"19:00\",\"graceMinutes\":5}");
    done(a.owner(), "POST", "/api/branches", "{\"name\":\"BeeMain\"}");
    assertEquals(theirs, rowsOf(b));

    var holidays = read(a, "/api/holidays");
    assertEquals(List.of(b.holiday(), a.holiday()), texts(holidays, "day"));
    assertEquals(List.of("AayToo", "AayHoliday"), texts(holidays, "name"));
    assertEquals(List.of("AayShift", "BeeShift"), texts(read(a, "/api/shifts"), "name"));
    assertEquals(List.of("AayEmpty", "AayMain", "AaySecond", "BeeMain"), texts(read(a, "/api/branches"), "name"));
    for (String path : new String[] {"/api/shifts", "/api/branches"})
      assertFalse(B_ID.matcher(read(a, path).toString()).find(), "A's own rows under the same names: " + path);
    assertEquals(List.of("BeeHoliday"), texts(read(b, "/api/holidays"), "name"));
    assertEquals(List.of("BeeShift"), texts(read(b, "/api/shifts"), "name"));
    assertEquals(List.of("BeeEmpty", "BeeMain", "BeeSecond"), texts(read(b, "/api/branches"), "name"));

    done(a.owner(), "DELETE", "/api/holidays/" + b.holiday(), null);
    assertEquals(theirs, rowsOf(b), "A removed its own day, not B's");
  }

  /** The requests that name one of A's records together with one of B's. */
  private List<Route> mixed() {
    Function<Biz, List<Object>> mine = ids -> List.of(a.staff1());
    return List.of(
        route("DELETE", "/api/staff/{id}/salary/{revision}", 404, 200, ids -> List.of(a.staff1(), ids.revision()), null),
        route("DELETE", "/api/staff/{id}/salary/{revision}", 404, 200, ids -> List.of(ids.staff1(), a.revision()), null),
        new Route("PUT", "/api/staff/{id}", 404, 200, mine,
            ids -> "{\"name\":\"AayOne\",\"job\":\"Helper\",\"shiftId\":" + ids.shift() + "}"),
        new Route("PUT", "/api/staff/{id}", 404, 200, mine,
            ids -> "{\"name\":\"AayOne\",\"job\":\"Helper\",\"branchId\":" + ids.branch() + "}"),
        new Route("POST", "/api/staff", 404, 200, NONE, ids -> NEW_STAFF.replace("\"Helper\"", "\"Helper\",\"shiftId\":" + ids.shift())),
        new Route("POST", "/api/staff", 404, 200, NONE, ids -> NEW_STAFF.replace("\"Helper\"", "\"Helper\",\"branchId\":" + ids.branch())),
        // Many rows at once, over a month in which B has only drafts.
        route("POST", "/api/payroll/{month}/finalise", 200, 200, ids -> List.of(DRAFT), null),
        route("POST", "/api/payroll/{month}/reopen", 200, 200, ids -> List.of(DRAFT), null),
        route("POST", "/api/attendance/{date}/all-present", 200, 200, ids -> List.of("2026-12-17"), null),
        route("PUT", "/api/attendance/{date}/{id}", 404, 200, ids -> List.of(PAST, ids.staff1()),
            "{\"status\":\"A\",\"otHours\":0,\"reason\":\"correction\"}"));
  }

  /** A sends every changing request with B's ids; B's rows must stay as they were after each one. */
  private void attack(Function<Route, Client> as, List<Route> attacks) throws Exception {
    String theirs = rowsOf(b);
    for (Route route : attacks) {
      var client = as.apply(route);
      if (client == null) continue;
      var answer = route.send(client, b);
      // The web may write web logins, so there the request gets as far as looking for the person.
      int expected = route.pattern().equals("/api/staff/{id}/login") && client.authorization == null ? 404 : route.other();
      assertEquals(expected, answer.statusCode(), route + " " + route.path(b) + " " + answer.body());
      assertNothingOfB(route, answer);
      assertEquals(theirs, rowsOf(b), "B's rows after " + route + " " + route.path(b));
    }
  }

  private List<Route> changes() {
    var out = new ArrayList<Route>();
    routes().stream().filter(r -> !r.read()).forEach(out::add);
    out.addAll(mixed());
    return out;
  }

  @Test
  void ownerACannotChangeB() throws Exception {
    attack(route -> caller(route, a), changes());
  }

  /** The web app comes in by another door: a cookie instead of a token. */
  @Test
  void webOwnerACannotChangeB() throws Exception {
    db.sql("UPDATE users u JOIN memberships m ON m.user_id = u.id SET u.username = 'aayowner', u.password_hash = ? "
        + "WHERE m.tenant_id = ? AND m.role = 'OWNER'").params(encoder.encode(PASSWORD), a.tenant()).update();
    var browser = new Client().open();
    assertEquals(200, browser.login("/api/login", "aayowner", PASSWORD));
    for (Route route : routes()) {
      if (!route.read() || route.self()) continue;
      var answer = route.send(browser, b);
      assertEquals(route.other(), answer.statusCode(), route + " " + answer.body());
      assertNothingOfB(route, answer);
    }
    attack(route -> route.self() ? null : browser, changes());
  }

  @Test
  void ownerACannotExportB() throws Exception {
    var exports = routes().stream().filter(Route::export).toList();
    for (Route route : exports) {
      var own = route.send(caller(route, b), b);
      assertEquals(200, own.statusCode(), route + " " + own.body());
      var answer = route.send(caller(route, a), b);
      assertEquals(route.other(), answer.statusCode(), route + " " + answer.body());
      assertNothingOfB(route, answer);
    }
    for (String month : new String[] {PAID, FINALISED, DRAFT, "2027-01"}) {
      for (long staff : new long[] {b.staff1(), b.staff2()})
        assertEquals(404, a.owner().status("GET", "/api/payroll/" + month + "/payslips/" + staff, null), month + " " + staff);
    }
    for (String date : new String[] {PAST, TODAY.toString()})
      assertEquals(404, a.owner().status("GET", "/api/attendance/" + date + "/" + b.staff2() + "/selfie", null), date);
    var payslip = a.owner().send("GET", "/api/payroll/" + PAID + "/payslips/" + a.staff1(), null);
    assertTrue(payslip.body().startsWith("%PDF") && payslip.body().contains("AayOne"), payslip.body());
    assertFalse(payslip.body().contains("Bee"), payslip.body());
  }

  @Test
  void staffCannotSeeOthersSalary() throws Exception {
    String mine = rowsOf(a), theirs = rowsOf(b);
    Biz colleague = a.colleague(colleaguesLeave(a));
    for (Route route : routes()) {
      if (route.self()) continue;
      for (Biz target : List.of(a, colleague, b)) {
        var answer = route.send(a.staff(), target);
        assertEquals(403, answer.statusCode(), route + " " + route.path(target) + " " + answer.body());
      }
    }
    assertEquals(mine, rowsOf(a));
    assertEquals(theirs, rowsOf(b));
    assertOwnPayOnly(a.staff(), "AayOne", "11,111", "22,222");
  }

  /** Their profile and payslips carry their own figures, and nobody else's. */
  private void assertOwnPayOnly(Client staff, String name, String own, String others) throws Exception {
    var me = ok(staff.send("GET", "/api/me", null));
    assertEquals(name, me.get("name").asString());
    assertEquals(1, me.get("slips").size(), "the paid month only");
    assertEquals(Integer.parseInt(own.replace(",", "")), me.at("/slips/0/base").asInt());
    assertFalse(me.toString().contains(others.replace(",", "")), me.toString());
    // Whatever else the request says, the payslip is the caller's.
    var slip = staff.send("GET", "/api/me/payslips/" + PAID + "?staffId=" + a.staff2(), null);
    assertEquals(200, slip.statusCode(), slip.body());
    assertTrue(slip.body().contains("Employee: " + name) && slip.body().contains(own), slip.body());
    assertFalse(slip.body().contains(others) || slip.body().contains("Bee"), slip.body());
  }

  @Test
  void managerLimitedToBranch() throws Exception {
    long boss = hire(a.owner(), "AayBoss", a.branch(), a.shift(), 33333);
    person(a.tenant(), "9100000004", "AayBoss", "STAFF", boss);
    done(a.owner(), "PUT", "/api/staff/" + boss + "/manager", "{\"manager\":true}");
    Client manager = bearerLogin("9100000004", a.tenant());
    Biz outside = a.colleague(colleaguesLeave(a));
    String theirs = rowsOf(b);
    // Inside their own branch the decisions work, so the refusals below are about the branch.
    done(manager, "POST", "/api/checkins/" + a.staff1() + "/approve", null);
    done(manager, "POST", "/api/leave/" + a.leaveApprove() + "/approve", null);
    String mine = rowsOf(a);

    for (Route route : routes()) {
      if (route.self()) continue;
      if (route.handler()) {
        // With B's ids it is as if there were no such thing; all-present and the lists name nothing.
        if (route.other() == 404) assertEquals(404, route.send(manager, b).statusCode(), route + " " + route.path(b));
        if (route.other() == 404) {
          var answer = route.send(manager, outside);
          assertEquals(403, answer.statusCode(), route + " " + route.path(outside) + " " + answer.body());
        }
      } else {
        // Salaries and settings are the owner's, also for the people in the manager's own branch.
        for (Biz target : List.of(a, outside, b))
          assertEquals(403, route.send(manager, target).statusCode(), route + " " + route.path(target));
      }
    }
    assertEquals(mine, rowsOf(a), "nothing above changed anything");
    assertEquals(theirs, rowsOf(b));

    for (String path : new String[] {"/api/attendance/" + TODAY, "/api/approvals"}) {
      var answer = manager.send("GET", path, null);
      assertEquals(200, answer.statusCode(), path);
      String body = answer.body();
      assertTrue(body.contains("AayOne") && !body.contains("AayTwo") && !body.contains("AayBoss") && !body.contains("Bee"), path + body);
      for (String salary : new String[] {"11111", "22222", "33333"}) assertFalse(body.contains(salary), path + body);
    }
    String present = "{\"status\":\"P\",\"otHours\":0}";
    assertEquals(403, manager.status("PUT", "/api/attendance/" + PAST + "/" + boss, present), "not their own");
    assertEquals(200, manager.status("PUT", "/api/attendance/" + PAST + "/" + a.staff1(), present));
    assertEquals(200, manager.status("POST", "/api/attendance/2026-12-17/all-present", null));
    assertEquals(List.of(a.staff1()), db.sql("SELECT staff_id FROM attendance WHERE work_date = '2026-12-17' ORDER BY staff_id")
        .query(Long.class).list(), "all present reaches their own branch only");
    var me = ok(manager.send("GET", "/api/me", null));
    assertEquals("AayBoss", me.get("name").asString());
    assertFalse(me.toString().contains("11111") || me.toString().contains("22222"), me.toString());
    assertEquals(theirs, rowsOf(b));
  }

  @Test
  void superAdminSeesNoBusinessData() throws Exception {
    long user = person(0, "9300000001", "Admin", null, null);
    db.sql("UPDATE users SET super_admin = TRUE WHERE id = ?").param(user).update();
    Client admin = bearerLogin("9300000001", null);
    String mine = rowsOf(a), theirs = rowsOf(b);
    for (Route route : routes()) {
      for (Biz target : List.of(a, b))
        assertEquals(403, route.send(admin, target).statusCode(), route + " " + route.path(target));
    }
    assertEquals(mine, rowsOf(a));
    assertEquals(theirs, rowsOf(b));
  }

  @Test
  void everyRouteNeedsALogin() throws Exception {
    String theirs = rowsOf(b);
    Client badToken = new Client().bearer("not-a-token"), stranger = new Client().open();
    for (Route route : routes()) {
      for (Client client : List.of(badToken, stranger))
        assertEquals(401, route.send(client, b).statusCode(), route + " " + route.path(b));
    }
    assertEquals(theirs, rowsOf(b));
  }

  /**
   * Calls every route in the table with a business's own ids. That each one succeeds shows that the refusals in the other
   * tests are refusals, and not requests that could never have worked; then nothing in the API may be missing.
   */
  @Test
  void everyRouteIsCovered() throws Exception {
    var called = new HashSet<String>();
    for (Route route : routes()) {
      var answer = route.send(caller(route, b), b);
      assertEquals(route.own(), answer.statusCode(), route + " " + route.path(b) + " " + answer.body());
      called.add(route.toString());
    }
    var missed = new TreeSet<String>();
    var all = new HashSet<String>();
    for (var mapping : mappings.getHandlerMethods().keySet()) {
      for (String pattern : mapping.getPatternValues()) {
        if (!pattern.startsWith("/api/") || exempt(pattern)) continue;
        var methods = mapping.getMethodsCondition().getMethods();
        assertFalse(methods.isEmpty(), pattern + " takes any method");
        for (var method : methods) {
          String name = method.name() + " " + pattern;
          all.add(name);
          if (!called.contains(name)) missed.add(name);
        }
      }
    }
    assertTrue(all.size() >= 40, "the mappings were read: " + all);
    assertEquals(Set.of(), missed, "add these to IsolationTest.routes()");
  }

  private static boolean exempt(String pattern) {
    return EXEMPT.keySet().stream().anyMatch(e -> e.endsWith("/**") ? pattern.startsWith(e.substring(0, e.length() - 2)) : e.equals(pattern));
  }

  @Test
  void oneWebTenantOnly() throws Exception {
    assertThrows(IllegalStateException.class, () -> web.create("x"));
    assertEquals(1, id("SELECT COUNT(*) FROM tenants WHERE web_login"));
    assertEquals(403, new Client().open().login("/api/setup", "another", PASSWORD));
    String give = "UPDATE users u JOIN memberships m ON m.user_id = u.id SET u.username = ?, u.password_hash = ? "
        + "WHERE m.tenant_id = ? AND m.role = 'OWNER'";
    for (Biz business : List.of(a, b))
      db.sql(give).params(business.name().toLowerCase() + "owner", encoder.encode(PASSWORD), business.tenant()).update();
    assertEquals(200, new Client().open().login("/api/login", "aayowner", PASSWORD), "the same password works for A");
    var outsider = new Client().open();
    assertEquals(401, outsider.login("/api/login", "beeowner", PASSWORD));
    assertEquals(401, outsider.status("GET", "/api/home", null));
  }
}
