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
    for (String t : new String[] {"users", "staff", "shift", "holiday", "audit_log"}) db.sql("DELETE FROM " + t).update();
    db.sql("UPDATE settings SET late_fine = 50, radius = 100, shop_lat = NULL, shop_lng = NULL").update();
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

  @Test
  void wholeFlow() throws Exception {
    var nobody = new Client().open();
    assertEquals(401, nobody.status("GET", "/api/home", null));

    var owner = new Client().open();
    assertEquals(400, owner.login("/api/setup", "owner", "short"));
    assertEquals(200, owner.login("/api/setup", "owner", PASSWORD));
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
    assertEquals(403, staff.status("GET", "/api/backup", null));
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
    assertTrue(owner.send("GET", "/api/home", null).body().contains("location not verified"));
    assertEquals(200, owner.status("POST", "/api/checkins/" + id + "/approve", null));
    assertTrue(owner.send("GET", "/api/home", null).body().contains("\"present\":1"), "cache must be dropped");
    assertTrue(owner.send("GET", "/api/home", null).body().contains("\"late\":1"), "09:30 is late for a 09:00 shift");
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

    var backup = owner.send("GET", "/api/backup", null);
    assertEquals(200, backup.statusCode());
    assertFalse(backup.body().contains("password"));
    assertTrue(backup.body().contains("festival") && backup.body().contains("2027-01"), "new tables are backed up");
    assertEquals(200, owner.status("POST", "/api/staff/" + id + "/deactivate", "{}"));
    assertEquals(401, staff.status("GET", "/api/me", null), "leaving removes the login");
    assertTrue(owner.send("GET", "/api/payroll/" + month, null).body().contains("Amit K"), "history stays");
    assertTrue(owner.send("GET", "/api/audit", null).body().contains("staff.deactivated"));
    assertFalse(owner.send("GET", "/api/audit", null).body().contains(PASSWORD));
    var restored = owner.send("POST", "/api/restore", backup.body());
    assertEquals(200, restored.statusCode(), restored.body());
    assertTrue(owner.send("GET", "/api/home", null).body().contains("Amit"));
    assertEquals(400, owner.status("POST", "/api/restore",
        "{\"staff\":[{\"id\":1,\"name\":\"x\"}],\"attendance\":[],\"advances\":[],\"payslips\":[],\"settings\":[]}"));
    assertTrue(owner.send("GET", "/api/home", null).body().contains("Amit"), "bad restore changes nothing");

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
