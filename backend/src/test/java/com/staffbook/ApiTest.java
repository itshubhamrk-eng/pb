package com.staffbook;

import static org.junit.jupiter.api.Assertions.*;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.time.YearMonth;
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
        "spring.data.redis.database=1", "app.backup.dir=target/test-backups"})
class ApiTest {
  static final String PASSWORD = "test-only-password";

  @LocalServerPort int port;
  @Autowired JdbcClient db;
  @Autowired StringRedisTemplate redis;

  @BeforeEach
  void clean() {
    for (String t : new String[] {"users", "staff"}) db.sql("DELETE FROM " + t).update();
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

    var added = owner.send("POST", "/api/staff", "{\"name\":\"Amit\",\"job\":\"Helper\",\"type\":\"daily\",\"rate\":500}");
    assertEquals(200, added.statusCode(), added.body());
    String id = added.body().replaceAll(".*\"id\":(\\d+).*", "$1");
    assertEquals(200, owner.status("PUT", "/api/staff/" + id + "/login", "{\"username\":\"amit\",\"password\":\"" + PASSWORD + "\"}"));
    assertEquals(200, owner.status("POST", "/api/staff/" + id + "/advances", "{\"amount\":200,\"installment\":100}"));

    var staff = new Client().open();
    assertEquals(200, staff.login("/api/login", "amit", PASSWORD));
    assertEquals(403, staff.status("GET", "/api/home", null));
    assertEquals(403, staff.status("GET", "/api/backup", null));
    var checked = staff.send("POST", "/api/me/checkin", "{}");
    assertTrue(checked.body().contains("location not verified"), checked.body());
    assertEquals(409, staff.status("POST", "/api/me/checkin", "{}"));
    assertTrue(owner.send("GET", "/api/home", null).body().contains("location not verified"));
    assertEquals(200, owner.status("POST", "/api/checkins/" + id + "/approve", null));
    assertTrue(owner.send("GET", "/api/home", null).body().contains("\"present\":1"), "cache must be dropped");

    String month = YearMonth.now().toString();
    assertEquals(200, owner.status("POST", "/api/payroll/" + month + "/pay", null));
    assertEquals(200, owner.status("POST", "/api/payroll/" + month + "/pay", null));
    assertTrue(owner.send("GET", "/api/staff/" + id, null).body().contains("\"advance\":100"), "recovered once only");
    assertEquals(409, owner.status("PUT", "/api/attendance/" + LocalDate.now() + "/" + id, "{\"status\":\"A\",\"otHours\":0}"));

    var backup = owner.send("GET", "/api/backup", null);
    assertEquals(200, backup.statusCode());
    assertFalse(backup.body().contains("password"));
    assertEquals(200, owner.status("DELETE", "/api/staff/" + id, null));
    var restored = owner.send("POST", "/api/restore", backup.body());
    assertEquals(200, restored.statusCode(), restored.body());
    assertTrue(owner.send("GET", "/api/home", null).body().contains("Amit"));
    assertEquals(400, owner.status("POST", "/api/restore",
        "{\"staff\":[{\"id\":1,\"name\":\"x\"}],\"attendance\":[],\"advances\":[],\"payslips\":[],\"settings\":[]}"));
    assertTrue(owner.send("GET", "/api/home", null).body().contains("Amit"), "bad restore changes nothing");

    for (int i = 0; i < 5; i++) assertEquals(401, nobody.login("/api/login", "owner", "wrong-password"));
    assertEquals(429, nobody.login("/api/login", "owner", PASSWORD));
    assertEquals(204, owner.status("POST", "/api/logout", null));
    assertEquals(401, owner.status("GET", "/api/home", null));
  }
}
