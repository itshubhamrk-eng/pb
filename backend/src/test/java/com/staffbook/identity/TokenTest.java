package com.staffbook.identity;

import static org.junit.jupiter.api.Assertions.*;

import com.staffbook.TestSupport;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class TokenTest extends TestSupport {
  private static final String ASHA = "9876543210", PASSWORD = "test-only-password";
  private static final JsonMapper JSON = new JsonMapper();

  @Autowired DevSmsSender sms;
  private long a, b, asha;

  @BeforeEach
  void twoBusinesses() {
    a = insert("INSERT INTO tenants (name, created_at) VALUES ('Alpha', UTC_TIMESTAMP())");
    b = insert("INSERT INTO tenants (name, created_at) VALUES ('Beta', UTC_TIMESTAMP())");
    asha = person(ASHA, "Asha");
    member(a, asha, "OWNER");
    member(b, asha, "STAFF");
  }

  private long insert(String sql, Object... params) {
    var key = new GeneratedKeyHolder();
    db.sql(sql).params(params).update(key);
    return key.getKey().longValue();
  }

  private long person(String mobile, String name) {
    return insert("INSERT INTO users (mobile, name, stamp, created_at) VALUES (?, ?, 1, UTC_TIMESTAMP())", mobile, name);
  }

  private void member(long tenant, long user, String role) {
    insert("INSERT INTO memberships (tenant_id, user_id, role) VALUES (?, ?, ?)", tenant, user, role);
  }

  private int devices() {
    return db.sql("SELECT COUNT(*) FROM devices").query(Integer.class).single();
  }

  private static JsonNode ok(HttpResponse<String> response) {
    assertEquals(200, response.statusCode(), response.body());
    return JSON.readTree(response.body());
  }

  /** Requests a code and verifies it, 31 seconds later so that it can be called again. */
  private JsonNode login(String mobile) throws Exception {
    return login(mobile, "\"Asha's phone\"");
  }

  private JsonNode login(String mobile, String deviceName) throws Exception {
    now = now.plusSeconds(31);
    assertEquals(204, new Client().status("POST", "/api/auth/otp/request", "{\"mobile\":\"" + mobile + "\"}"));
    return ok(new Client().send("POST", "/api/auth/otp/verify", "{\"mobile\":\"" + mobile + "\",\"code\":\""
        + sms.sent.getLast()[1] + "\"" + (deviceName == null ? "" : ",\"deviceName\":" + deviceName) + "}"));
  }

  private String refreshToken(String mobile) throws Exception {
    return login(mobile).get("refreshToken").asString();
  }

  private HttpResponse<String> token(String refreshToken, Long tenant) throws Exception {
    return new Client().send("POST", "/api/auth/token", "{\"refreshToken\":\"" + refreshToken + "\",\"tenantId\":" + tenant + "}");
  }

  private static Client app(TestSupport test, JsonNode issued) {
    return test.new Client().bearer(issued.get("accessToken").asString());
  }

  private Client app(JsonNode issued) {
    return app(this, issued);
  }

  private static String refresh(JsonNode issued) {
    return issued.get("refreshToken").asString();
  }

  private static String sha256(String text) throws Exception {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.US_ASCII)));
  }

  private static final String NEW_STAFF =
      "{\"details\":{\"name\":\"Ravi\",\"job\":\"Helper\"},\"pay\":{\"type\":\"monthly\",\"rate\":15000}}";

  @Test
  void loginListsBusinesses() throws Exception {
    var answer = login(ASHA);
    assertEquals(JSON.readTree("{\"id\":" + asha + ",\"name\":\"Asha\",\"mobile\":\"" + ASHA + "\"}"), answer.get("user"));
    assertFalse(answer.get("superAdmin").asBoolean());
    assertEquals(JSON.readTree("[{\"tenantId\":" + a + ",\"name\":\"Alpha\",\"role\":\"OWNER\"},{\"tenantId\":" + b
        + ",\"name\":\"Beta\",\"role\":\"STAFF\"}]"), answer.get("businesses"));
    String token = refresh(answer);
    assertTrue(token.matches("[A-Za-z0-9_-]{43}"), "32 bytes, base64url without padding");
    assertEquals(sha256(token), db.sql("SELECT token_hash FROM devices").query(String.class).single(), "only the hash is stored");
  }

  @Test
  void ownerUsesExistingApi() throws Exception {
    var issued = ok(token(refreshToken(ASHA), a));
    assertEquals(900, issued.get("expiresIn").asInt());
    assertEquals(JSON.readTree("{\"tenantId\":" + a + ",\"name\":\"Alpha\",\"role\":\"OWNER\"}"), issued.get("context"));
    assertEquals(200, app(issued).status("GET", "/api/home", null));
    ok(app(issued).send("POST", "/api/staff", NEW_STAFF));
    assertEquals(a, db.sql("SELECT tenant_id FROM staff").query(Long.class).single());
    for (String scheme : new String[] {"bearer ", "BEARER "}) {
      var client = new Client();
      client.authorization = scheme + issued.get("accessToken").asString();
      assertEquals(200, client.status("GET", "/api/home", null), scheme);
    }
  }

  @Test
  void switchBusiness() throws Exception {
    var first = ok(token(refreshToken(ASHA), a));
    var second = ok(token(refresh(first), b));
    assertEquals("STAFF", second.at("/context/role").asString());
    assertEquals(403, app(second).status("GET", "/api/home", null));
    assertEquals(200, app(first).status("GET", "/api/home", null), "still good for the business it was made for");
  }

  @Test
  void notAMember() throws Exception {
    long c = insert("INSERT INTO tenants (name, created_at) VALUES ('Gamma', UTC_TIMESTAMP())");
    String refresh = refreshToken(ASHA);
    assertEquals(403, token(refresh, c).statusCode());
    assertEquals(403, token(refresh, 999_999L).statusCode());
    assertEquals(403, token(refresh, null).statusCode(), "not a super admin");
    now = now.plusSeconds(121);
    ok(token(refresh, a)); // a refusal does not use the token up
  }

  @Test
  void noBusinessAtAll() throws Exception {
    person("9123456789", "Nobody");
    var answer = login("9123456789");
    assertTrue(answer.get("businesses").isEmpty());
    assertFalse(answer.get("superAdmin").asBoolean());
    for (Long context : new Long[] {a, b, null}) assertEquals(403, token(refresh(answer), context).statusCode());
  }

  @Test
  void accessExpires() throws Exception {
    var issued = ok(token(refreshToken(ASHA), a));
    now = now.plusSeconds(15 * 60 - 1);
    assertEquals(200, app(issued).status("GET", "/api/home", null));
    now = now.plusSeconds(1);
    assertEquals(401, app(issued).status("GET", "/api/home", null));
    now = now.plusSeconds(1);
    assertEquals(401, app(issued).status("GET", "/api/home", null));
    assertEquals(200, app(ok(token(refresh(issued), a))).status("GET", "/api/home", null));
  }

  @Test
  void refreshRotates() throws Exception {
    String old = refreshToken(ASHA);
    var issued = ok(token(old, a));
    assertNotEquals(old, refresh(issued));
    now = now.plusSeconds(121);
    assertEquals(401, token(old, a).statusCode());
    assertEquals(401, token(refresh(issued), a).statusCode(), "the whole device is logged out");
    assertEquals(401, app(issued).status("GET", "/api/home", null));
    assertEquals(0, devices());
  }

  @Test
  void refreshExpires() throws Exception {
    var first = ok(token(refreshToken(ASHA), a));
    now = now.plusSeconds(30 * 24 * 3600 - 1);
    var second = ok(token(refresh(first), a)); // thirty more days from here
    now = now.plusSeconds(30 * 24 * 3600);
    assertEquals(401, token(refresh(second), a).statusCode());
  }

  /** The app was killed, or lost its connection, after the server rotated the token and before the app stored the new one. */
  @Test
  void killedAppRetry() throws Exception {
    String old = refreshToken(ASHA);
    ok(token(old, a));
    now = now.plusSeconds(120);
    var retried = ok(token(old, a));
    assertEquals(200, app(retried).status("GET", "/api/home", null));
    var next = ok(token(refresh(retried), a));
    assertEquals(200, app(next).status("GET", "/api/home", null));
    assertEquals(1, devices());
  }

  /** Someone who copied a token and used it as a "retry" is found out when the app comes back with its own. */
  @Test
  void aCopiedTokenIsNoticed() throws Exception {
    String copied = refreshToken(ASHA);
    var app = ok(token(copied, a));
    var thief = ok(token(copied, a));
    now = now.plusSeconds(121);
    assertEquals(401, token(refresh(app), a).statusCode());
    assertEquals(401, token(refresh(thief), a).statusCode());
    assertEquals(401, app(thief).status("GET", "/api/home", null));
  }

  /** The device is gone for everyone, and the platform history says so with ids only. */
  private void assertRevoked(long device, JsonNode thief) throws Exception {
    assertEquals(0, devices());
    assertEquals(401, app(thief).status("GET", "/api/home", null));
    assertEquals(401, token(refresh(thief), a).statusCode());
    var rows = db.sql("SELECT tenant_id, user_id, username, subject, details FROM audit_log WHERE action = 'login.reuse'").query().listOfRows();
    assertEquals(1, rows.size());
    var row = rows.getFirst();
    assertNull(row.get("tenant_id"));
    assertEquals(List.of(asha, "user " + asha, "device " + device, ""),
        List.of(row.get("user_id"), row.get("username"), row.get("subject"), row.get("details")));
  }

  private long device() {
    return db.sql("SELECT id FROM devices").query(Long.class).single();
  }

  @Test
  void aThiefWhoRotatesTwiceIsNoticed() throws Exception {
    String stolen = refreshToken(ASHA);
    long device = device();
    var thief = ok(token(refresh(ok(token(stolen, a))), a));
    now = now.plusSeconds(121);
    assertEquals(200, app(thief).status("GET", "/api/home", null), "not known yet");
    assertEquals(401, token(stolen, a).statusCode());
    assertRevoked(device, thief);
  }

  @Test
  void aThiefInTheRetryWindowIsNoticed() throws Exception {
    String previous = refreshToken(ASHA);
    long device = device();
    var app = ok(token(previous, a));
    now = now.plusSeconds(100);
    var thief = ok(token(refresh(ok(token(previous, a))), a));
    now = now.plusSeconds(121);
    assertEquals(401, token(refresh(app), a).statusCode());
    assertRevoked(device, thief);
  }

  /** Each retired token has its own two minutes; a retry does not start them again. */
  @Test
  void retriesDoNotExtendTheWindow() throws Exception {
    String old = refreshToken(ASHA);
    long device = device();
    ok(token(old, a));
    now = now.plusSeconds(100);
    var last = ok(token(old, a));
    now = now.plusSeconds(21);
    assertEquals(401, token(old, a).statusCode());
    assertRevoked(device, last);
  }

  @Test
  void twoLostAnswersInARow() throws Exception {
    String old = refreshToken(ASHA);
    ok(token(old, a));
    now = now.plusSeconds(60);
    ok(token(old, a));
    now = now.plusSeconds(60);
    var last = ok(token(old, a));
    assertEquals(200, app(last).status("GET", "/api/home", null));
    now = now.plusSeconds(600);
    ok(token(refresh(last), a));
    assertEquals(1, devices());
  }

  @Test
  void anExpiredDeviceIsNotReportedAsReuse() throws Exception {
    String old = refreshToken(ASHA);
    var issued = ok(token(old, a));
    now = now.plusSeconds(30 * 24 * 3600);
    assertEquals(401, token(old, a).statusCode());
    assertEquals(401, token(refresh(issued), a).statusCode());
    assertEquals(0, db.sql("SELECT COUNT(*) FROM audit_log WHERE action = 'login.reuse'").query(Integer.class).single());
  }

  @Test
  void retiredTokensAreKeptForThirtyDays() throws Exception {
    String first = refreshToken(ASHA);
    var second = ok(token(first, a));
    now = now.plusSeconds(20 * 24 * 3600);
    var third = ok(token(refresh(second), a));
    now = now.plusSeconds(10 * 24 * 3600);
    var fourth = ok(token(refresh(third), a));
    assertEquals(3, retired(), "thirty days exactly is still kept");
    now = now.plusSeconds(1);
    var fifth = ok(token(refresh(fourth), a));
    assertEquals(3, retired(), "the first is gone, the fourth is new");
    assertEquals(401, token(first, a).statusCode());
    ok(token(refresh(fifth), a));
  }

  private int retired() {
    return db.sql("SELECT COUNT(*) FROM device_tokens").query(Integer.class).single();
  }

  @Test
  void parallelRefresh() throws Exception {
    String refresh = refreshToken(ASHA);
    for (int round = 0; round < 10; round++) {
      String current = refresh;
      var issued = together(2 + round % 2, () -> ok(token(current, a)));
      String stored = db.sql("SELECT token_hash FROM devices").query(String.class).single();
      var last = new java.util.ArrayList<String>();
      for (var i : issued) {
        assertEquals(200, app(i).status("GET", "/api/home", null));
        if (sha256(refresh(i)).equals(stored)) last.add(refresh(i));
      }
      assertEquals(1, last.size(), "exactly one answer holds the current token");
      refresh = refresh(ok(token(last.getFirst(), a)));
    }
    assertEquals(1, devices());
  }

  /** Different phones do not get in each other's way. */
  @Test
  void parallelRefreshOfManyPhones() throws Exception {
    var tokens = new java.util.concurrent.ConcurrentLinkedQueue<String>();
    for (int i = 0; i < 6; i++) {
      tokens.add(refreshToken(ASHA));
      now = now.plusSeconds(15 * 60);
    }
    for (int round = 0; round < 10; round++) {
      together(6, () -> tokens.add(refresh(ok(token(tokens.remove(), a)))));
      now = now.plusSeconds(7 * 24 * 3600); // old rows are removed as well
    }
    assertEquals(6, devices());
  }

  @Test
  void logoutWithAnOldToken() throws Exception {
    String first = refreshToken(ASHA);
    var current = ok(token(refresh(ok(token(first, a))), a));
    now = now.plusSeconds(600);
    assertEquals(204, new Client().status("POST", "/api/auth/logout", "{\"refreshToken\":\"" + first + "\"}"));
    assertEquals(401, app(current).status("GET", "/api/home", null));
    assertEquals(401, token(refresh(current), a).statusCode());
    assertEquals(0, devices());
  }

  @Test
  void badRefreshTokens() throws Exception {
    login(ASHA);
    for (String body : new String[] {"{}", "{\"refreshToken\":\"\",\"tenantId\":" + a + "}",
        "{\"refreshToken\":\"" + "x".repeat(43) + "\",\"tenantId\":" + a + "}"})
      assertEquals(401, new Client().status("POST", "/api/auth/token", body), body);
    assertEquals(204, new Client().status("POST", "/api/auth/logout", "{}"));
    assertEquals(204, new Client().status("POST", "/api/auth/logout", "{\"refreshToken\":\"unknown\"}"));
    assertEquals(1, devices());
  }

  @Test
  void twoPhones() throws Exception {
    var one = ok(token(refreshToken(ASHA), a));
    var two = ok(token(refreshToken(ASHA), a));
    assertEquals(204, new Client().status("POST", "/api/auth/logout", "{\"refreshToken\":\"" + refresh(one) + "\"}"));
    assertEquals(401, app(one).status("GET", "/api/home", null));
    assertEquals(401, token(refresh(one), a).statusCode());
    assertEquals(200, app(two).status("GET", "/api/home", null));
    ok(token(refresh(two), a));
  }

  @Test
  void removedMember() throws Exception {
    var issued = ok(token(refreshToken(ASHA), a));
    db.sql("DELETE FROM memberships WHERE tenant_id = ? AND user_id = ?").params(a, asha).update();
    assertEquals(401, app(issued).status("GET", "/api/home", null));
    assertEquals(403, token(refresh(issued), a).statusCode());
    var businesses = login(ASHA).get("businesses");
    assertEquals(1, businesses.size());
    assertEquals(b, businesses.get(0).get("tenantId").asLong());
  }

  @Test
  void theRoleIsReadOnEveryRequest() throws Exception {
    var issued = ok(token(refreshToken(ASHA), a));
    db.sql("UPDATE memberships SET role = 'STAFF' WHERE tenant_id = ?").param(a).update();
    assertEquals(403, app(issued).status("GET", "/api/home", null));
  }

  @Test
  void superAdminSeesNoBusinessData() throws Exception {
    db.sql("UPDATE users SET super_admin = TRUE WHERE id = ?").param(asha).update();
    var answer = login(ASHA);
    assertTrue(answer.get("superAdmin").asBoolean());
    var issued = ok(token(refresh(answer), null));
    var context = JSON.readTree("{\"tenantId\":null,\"name\":null,\"role\":\"SUPER_ADMIN\"}");
    assertEquals(context, issued.get("context"));
    for (String path : new String[] {"/api/home", "/api/staff", "/api/staff/1", "/api/payroll/2026-12", "/api/audit", "/api/me",
        "/api/approvals", "/api/attendance/" + TODAY})
      assertEquals(403, app(issued).status("GET", path, null), path);
    assertEquals(context, ok(app(issued).send("GET", "/api/auth/me", null)).get("context"));
    db.sql("UPDATE users SET super_admin = FALSE WHERE id = ?").param(asha).update();
    assertEquals(401, app(issued).status("GET", "/api/auth/me", null), "the flag is read on every request");
    assertEquals(403, token(refresh(issued), null).statusCode());
  }

  @Test
  void whoAmI() throws Exception {
    var answer = login(ASHA);
    var me = ok(app(ok(token(refresh(answer), b))).send("GET", "/api/auth/me", null));
    for (String part : new String[] {"user", "superAdmin", "businesses"}) assertEquals(answer.get(part), me.get(part), part);
    assertEquals(JSON.readTree("{\"tenantId\":" + b + ",\"name\":\"Beta\",\"role\":\"STAFF\"}"), me.get("context"));
    assertEquals(401, new Client().status("GET", "/api/auth/me", null));
  }

  @Test
  void deviceNames() throws Exception {
    String[][] names = {{null, "Phone"}, {"null", "Phone"}, {"\"  \"", "Phone"}, {"\"\\n\\t\\u0000\"", "Phone"},
        {"\" Redmi\\u0007 \\n12 \"", "Redmi 12"}, {"\"" + "x".repeat(70) + "\"", "x".repeat(60)}};
    for (String[] name : names) {
      login(ASHA, name[0]);
      assertEquals(name[1], db.sql("SELECT name FROM devices ORDER BY id DESC LIMIT 1").query(String.class).single());
      now = now.plusSeconds(15 * 60);
    }
  }

  private static String jwt(String algorithm, byte[] key, String claims) throws Exception {
    var url = Base64.getUrlEncoder().withoutPadding();
    String text = url.encodeToString(("{\"alg\":\"" + algorithm + "\"}").getBytes(StandardCharsets.UTF_8)) + "."
        + url.encodeToString(claims.getBytes(StandardCharsets.UTF_8));
    if (algorithm.equals("none")) return text + ".";
    var mac = Mac.getInstance("HmacSHA" + algorithm.substring(2));
    mac.init(new SecretKeySpec(key, "HMAC"));
    return text + "." + url.encodeToString(mac.doFinal(text.getBytes(StandardCharsets.US_ASCII)));
  }

  @Test
  void forgedAndMalformedTokens() throws Exception {
    String good = ok(token(refreshToken(ASHA), a)).get("accessToken").asString();
    byte[] key = Base64.getDecoder().decode(System.getenv("JWT_SECRET"));
    long device = db.sql("SELECT id FROM devices").query(Long.class).single(), until = now.getEpochSecond() + 600;
    String sub = "\"sub\":\"" + asha + "\"", did = "\"did\":" + device, tid = "\"tid\":" + a, exp = "\"exp\":" + until;
    String claims = "{" + String.join(",", sub, did, tid, exp) + "}";
    assertEquals(200, new Client().bearer(jwt("HS256", key, claims)).status("GET", "/api/home", null), "the control");

    long other = person("9123456789", "Other");
    member(a, other, "OWNER");
    String[] parts = good.split("\\.");
    var bad = new java.util.LinkedHashMap<String, String>(Map.of("another key", jwt("HS256", new byte[32], claims),
        "none", jwt("none", key, claims), "HS384", jwt("HS384", key, claims), "HS512", jwt("HS512", key, claims),
        "changed claims", parts[0] + "." + jwt("none", key, claims.replace(tid, "\"tid\":" + b)).split("\\.")[1] + "." + parts[2],
        "no signature", parts[0] + "." + parts[1] + ".", "garbage", "garbage", "dots", "..", "five parts", "a.b.c.d.e",
        "not JSON", jwt("HS256", key, "hello")));
    bad.put("no sub", jwt("HS256", key, "{" + String.join(",", did, tid, exp) + "}"));
    bad.put("no did", jwt("HS256", key, "{" + String.join(",", sub, tid, exp) + "}"));
    bad.put("no exp", jwt("HS256", key, "{" + String.join(",", sub, did, tid) + "}"));
    bad.put("sub is no number", jwt("HS256", key, claims.replace(sub, "\"sub\":\"x\"")));
    bad.put("tid is no number", jwt("HS256", key, claims.replace(tid, "\"tid\":\"x\"")));
    bad.put("no tid", jwt("HS256", key, claims.replace(tid + ",", "")));
    bad.put("another person's device", jwt("HS256", key, claims.replace(sub, "\"sub\":\"" + other + "\"")));
    bad.put("unknown device", jwt("HS256", key, claims.replace(did, "\"did\":" + (device + 1))));
    for (var token : bad.entrySet())
      assertEquals(401, new Client().bearer(token.getValue()).status("GET", "/api/home", null), token.getKey());
  }

  /** A web business with an owner who is logged in with a cookie. */
  private Client webOwner() throws Exception {
    var owner = new Client().open();
    assertEquals(200, owner.login("/api/setup", "owner", PASSWORD));
    return owner;
  }

  @Test
  void cookieAndBearerSeparate() throws Exception {
    var issued = ok(token(refreshToken(ASHA), a));
    assertTrue(app(issued).send("GET", "/api/home", null).headers().allValues("set-cookie").isEmpty());

    var web = webOwner();
    assertEquals(403, forged(web, "/api/staff", NEW_STAFF, null), "no CSRF header");
    assertEquals(200, web.status("GET", "/api/home", null));

    // Both: the cookie counts for nothing.
    String before = sessions();
    web.bearer("garbage");
    assertEquals(401, web.status("GET", "/api/home", null));
    web.authorization = app(issued).authorization;
    ok(web.send("POST", "/api/staff", NEW_STAFF));
    assertEquals(403, web.status("GET", "/api/session", null));
    assertEquals(404, web.status("GET", "/api/staff/999999", null));
    assertEquals(List.of(a), db.sql("SELECT tenant_id FROM staff").query(Long.class).list());
    assertEquals(before, sessions(), "no session was read or made");
    web.authorization = null;
    assertEquals(200, web.status("GET", "/api/home", null), "the session is still there");
  }

  /** A POST with the browser's cookies but without the CSRF header, as another site could make it send. */
  private int forged(Client web, String path, String body, String authorization) throws Exception {
    var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:" + port + path))
        .header("Content-Type", "application/json").POST(java.net.http.HttpRequest.BodyPublishers.ofString(body));
    if (authorization != null) request.header("Authorization", authorization);
    var browser = java.net.http.HttpClient.newBuilder().cookieHandler(web.cookies).build();
    return browser.send(request.build(), HttpResponse.BodyHandlers.ofString()).statusCode();
  }

  @Test
  void aJunkTokenDoesNotSwitchCsrfOff() throws Exception {
    var web = webOwner();
    long id = ok(web.send("POST", "/api/staff", NEW_STAFF)).get("id").asLong();
    String before = db.sql("SELECT * FROM staff").query().singleRow().toString();
    assertEquals(401, forged(web, "/api/staff/" + id + "/deactivate", "{}", "Bearer x"));
    assertEquals(before, db.sql("SELECT * FROM staff").query().singleRow().toString());
    assertEquals(200, web.status("POST", "/api/staff/" + id + "/deactivate", "{}"), "the control");
  }

  /** Every web session as Redis holds it, with the time it was last used. */
  private String sessions() {
    var keys = redis.keys("spring:session:sessions:*").stream().sorted().toList();
    assertFalse(keys.isEmpty());
    return keys.stream().map(k -> k + redis.getConnectionFactory().getConnection().hashCommands()
        .hGetAll(k.getBytes(StandardCharsets.UTF_8)).entrySet().stream()
        .map(e -> new String(e.getKey(), StandardCharsets.UTF_8) + HexFormat.of().formatHex(e.getValue())).sorted().toList()).toList().toString();
  }

  @Test
  void webOnlyRoutes() throws Exception {
    var client = app(ok(token(refreshToken(ASHA), a)));
    String credentials = "{\"username\":\"owner\",\"password\":\"" + PASSWORD + "\"}";
    assertEquals(403, client.status("GET", "/api/session", null));
    for (String path : new String[] {"/api/setup", "/api/login", "/api/logout"})
      assertEquals(403, client.status("POST", path, credentials), path);
    var junk = new Client().bearer("x");
    assertEquals(401, junk.status("GET", "/api/session", null));
    for (String path : new String[] {"/api/setup", "/api/login", "/api/logout"})
      assertEquals(401, junk.status("POST", path, credentials), path);
    assertEquals(0, db.sql("SELECT COUNT(*) FROM tenants WHERE web_login").query(Integer.class).single());
  }

  private static void assertWebOnly(HttpResponse<String> response) {
    assertEquals(403, response.statusCode(), response.body());
    assertTrue(response.body().contains("Use the web app for web logins"), response.body());
  }

  @Test
  void webLoginsAreManagedOnTheWebOnly() throws Exception {
    var web = webOwner();
    long webTenant = db.sql("SELECT id FROM tenants WHERE web_login").query(Long.class).single();
    long ravisRecord = ok(web.send("POST", "/api/staff", NEW_STAFF)).get("id").asLong();
    String login = "{\"username\":\"ravi\",\"password\":\"" + PASSWORD + "\"}";
    assertEquals(200, web.status("PUT", "/api/staff/" + ravisRecord + "/login", login));
    var ravi = new Client().open();
    assertEquals(200, ravi.login("/api/login", "ravi", PASSWORD));
    long ravisUser = db.sql("SELECT id FROM users WHERE username = 'ravi'").query(Long.class).single();

    // The same person also works at Alpha, whose owner is Asha.
    var alpha = app(ok(token(refreshToken(ASHA), a)));
    long atAlpha = ok(alpha.send("POST", "/api/staff", NEW_STAFF)).get("id").asLong();
    insert("INSERT INTO memberships (tenant_id, user_id, role, staff_id) VALUES (?, ?, 'STAFF', ?)", a, ravisUser, atAlpha);
    String before = db.sql("SELECT * FROM users ORDER BY id").query().listOfRows().toString();
    assertWebOnly(alpha.send("PUT", "/api/staff/" + atAlpha + "/login", "{\"username\":\"taken-over\",\"password\":\"" + PASSWORD + "\"}"));
    assertWebOnly(alpha.send("POST", "/api/password", "{\"current\":\"x\",\"next\":\"" + PASSWORD + "\"}"));
    assertEquals(200, alpha.status("PUT", "/api/staff/" + atAlpha + "/manager", "{\"manager\":true}"));
    assertEquals("MANAGER", db.sql("SELECT role FROM memberships WHERE tenant_id = ? AND user_id = ?").params(a, ravisUser).query(String.class).single());
    assertEquals("STAFF", db.sql("SELECT role FROM memberships WHERE tenant_id = ? AND user_id = ?").params(webTenant, ravisUser).query(String.class).single());
    assertEquals(before, db.sql("SELECT * FROM users ORDER BY id").query().listOfRows().toString(), "nobody's login changed");
    assertEquals(200, ravi.status("GET", "/api/me", null), "nor did their web session end");

    // A bearer token is not enough even for the owner of the web business.
    member(webTenant, asha, "OWNER");
    var webByPhone = app(ok(token(refreshToken(ASHA), webTenant)));
    assertWebOnly(webByPhone.send("PUT", "/api/staff/" + ravisRecord + "/login", login));
    assertWebOnly(webByPhone.send("POST", "/api/password", "{\"current\":\"x\",\"next\":\"" + PASSWORD + "\"}"));

    assertEquals(200, web.status("PUT", "/api/staff/" + ravisRecord + "/manager", "{\"manager\":true}"));
    assertEquals(401, ravi.status("GET", "/api/me", null), "on the web the change ends their session, as before");
    assertEquals(200, web.status("PUT", "/api/staff/" + ravisRecord + "/login", login));
    assertEquals(200, web.status("POST", "/api/password", "{\"current\":\"" + PASSWORD + "\",\"next\":\"" + PASSWORD + "2\"}"));
  }

  /** Half of a login for another business. Ravi was hired on the web, so his name is his username too. */
  @Test
  void webUsernamesAreForTheWebBusinessOnly() throws Exception {
    var web = webOwner();
    long webTenant = db.sql("SELECT id FROM tenants WHERE web_login").query(Long.class).single();
    long atWeb = ok(web.send("POST", "/api/staff", NEW_STAFF)).get("id").asLong();
    assertEquals(200, web.status("PUT", "/api/staff/" + atWeb + "/login", "{\"username\":\"ravi.web\",\"password\":\"" + PASSWORD + "\"}"));
    long ravi = db.sql("SELECT id FROM users WHERE username = 'ravi.web'").query(Long.class).single();
    var alpha = app(ok(token(refreshToken(ASHA), a)));
    long atAlpha = ok(alpha.send("POST", "/api/staff", NEW_STAFF)).get("id").asLong();
    insert("INSERT INTO memberships (tenant_id, user_id, role, staff_id) VALUES (?, ?, 'STAFF', ?)", a, ravi, atAlpha);
    for (long tenant : new long[] {a, webTenant})
      insert("INSERT INTO audit_log (tenant_id, at, user_id, username, action, subject, details) VALUES (?, UTC_TIMESTAMP(), ?, 'ravi.web', 'x', 'x', '')", tenant, ravi);

    var profile = alpha.send("GET", "/api/staff/" + atAlpha, null);
    assertTrue(ok(profile).get("username").isNull(), profile.body());
    var history = ok(alpha.send("GET", "/api/audit", null));
    assertFalse(history.toString().contains("ravi.web"), history.toString());
    assertTrue(history.get(0).get("username").isNull(), "the entry itself stays");
    assertEquals("Asha", history.get(1).get("username").asString(), "names are not usernames");

    assertEquals("ravi.web", ok(web.send("GET", "/api/staff/" + atWeb, null)).get("username").asString());
    assertEquals("ravi.web", ok(web.send("GET", "/api/audit", null)).get(0).get("username").asString());
  }

  @Test
  void loginAndLogoutAreInThePlatformHistory() throws Exception {
    var issued = ok(token(refreshToken(ASHA), a));
    long device = db.sql("SELECT id FROM devices").query(Long.class).single();
    // Even with a token for a business on the request, this is not that business's history.
    assertEquals(204, app(issued).status("POST", "/api/auth/logout", "{\"refreshToken\":\"" + refresh(issued) + "\"}"));
    var rows = db.sql("SELECT tenant_id, user_id, username, action, subject, details FROM audit_log ORDER BY id").query().listOfRows();
    assertEquals(List.of("login.otp", "logout.device"), rows.stream().map(r -> r.get("action")).toList());
    for (var row : rows) {
      assertNull(row.get("tenant_id"));
      assertEquals(asha, row.get("user_id"));
      assertEquals("user " + asha, row.get("username"));
      assertEquals("device " + device, row.get("subject"));
      assertEquals("", row.get("details"));
    }
  }
}
