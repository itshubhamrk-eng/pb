package com.staffbook;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A running server against the throwaway test database that run.sh creates, with a clock the test sets. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"spring.datasource.url=" + TestSupport.DATABASE_URL, "spring.data.redis.database=1",
        "app.backup.dir=target/test-backups", "app.selfie.dir=target/test-selfies", "app.mode=dev"})
@Import(TestClock.class)
public abstract class TestSupport {
  public static final String DATABASE_URL =
      "jdbc:mysql://127.0.0.1:${DB_PORT:33307}/staffbook_test?allowPublicKeyRetrieval=true";
  public static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");
  public static final LocalDate TODAY = LocalDate.of(2026, 12, 21); // a Monday
  public static Instant now;

  public static void time(int hour, int minute) {
    now = TODAY.atTime(hour, minute).atZone(ZONE).toInstant();
  }

  protected static final JsonMapper JSON = new JsonMapper();

  @Autowired private ApplicationContext context;
  @LocalServerPort protected int port;
  @Autowired protected JdbcClient db;
  @Autowired protected StringRedisTemplate redis;

  @BeforeEach
  void clean() {
    time(9, 30);
    wipe(db, redis);
  }

  /** Empties the test database and Redis. */
  protected static void wipe(JdbcClient db, StringRedisTemplate redis) {
    for (String t : new String[] {"memberships", "devices", "users", "staff", "branch", "shift", "holiday", "settings", "audit_log", "tenants"}) db.sql("DELETE FROM " + t).update();
    redis.getConnectionFactory().getConnection().serverCommands().flushDb();
  }

  /** The body of an answer that must have succeeded. */
  protected static JsonNode ok(HttpResponse<String> response) {
    Assertions.assertEquals(200, response.statusCode(), response.body());
    return JSON.readTree(response.body());
  }

  /** The code in the last login message "sent". The dev sender is package-private, so it is read by reflection. */
  protected String lastCode() {
    @SuppressWarnings("unchecked")
    var sent = (List<String[]>) ReflectionTestUtils.getField(context.getBean("devSmsSender"), "sent");
    return sent.getLast()[1];
  }

  /**
   * The phone app's login: requests a code and verifies it, 31 seconds later so that it can be called again. deviceName
   * is JSON, or null to leave it out.
   */
  protected JsonNode otpLogin(String mobile, String deviceName) throws Exception {
    now = now.plusSeconds(31);
    Assertions.assertEquals(204, new Client().status("POST", "/api/auth/otp/request", "{\"mobile\":\"" + mobile + "\"}"));
    return ok(new Client().send("POST", "/api/auth/otp/verify", "{\"mobile\":\"" + mobile + "\",\"code\":\""
        + lastCode() + "\"" + (deviceName == null ? "" : ",\"deviceName\":" + deviceName) + "}"));
  }

  /** Chooses a business for a logged-in phone; a null tenant asks for the super admin context. */
  protected HttpResponse<String> token(String refreshToken, Long tenant) throws Exception {
    return new Client().send("POST", "/api/auth/token", "{\"refreshToken\":\"" + refreshToken + "\",\"tenantId\":" + tenant + "}");
  }

  /** A client that works as this person in this business, the way the phone app does. */
  protected Client bearerLogin(String mobile, Long tenant) throws Exception {
    String refresh = otpLogin(mobile, "\"Test phone\"").get("refreshToken").asString();
    return new Client().bearer(ok(token(refresh, tenant)).get("accessToken").asString());
  }

  /** Runs the same call this many times at the same moment. */
  public static <T> List<T> together(int times, Callable<T> call) throws Exception {
    var gate = new CyclicBarrier(times);
    try (var threads = Executors.newFixedThreadPool(times)) {
      Callable<T> gated = () -> {
        gate.await(10, TimeUnit.SECONDS);
        return call.call();
      };
      var answers = new ArrayList<T>();
      for (var future : threads.invokeAll(Collections.nCopies(times, gated))) answers.add(future.get());
      return answers;
    }
  }

  /** An HTTP client that keeps cookies and sends the CSRF token back, like the browser. */
  public class Client {
    public final CookieManager cookies = new CookieManager();
    final HttpClient http = HttpClient.newBuilder().cookieHandler(cookies).build();
    /** The Authorization header, or null for none. */
    public String authorization;

    public HttpResponse<String> send(String method, String path, String body) throws Exception {
      var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
          .header("Content-Type", "application/json")
          .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
      cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("XSRF-TOKEN"))
          .forEach(c -> request.header("X-XSRF-TOKEN", c.getValue()));
      if (authorization != null) request.header("Authorization", authorization);
      return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    public int status(String method, String path, String body) throws Exception {
      return send(method, path, body).statusCode();
    }

    public Client bearer(String token) {
      authorization = "Bearer " + token;
      return this;
    }

    public Client open() throws Exception {
      send("GET", "/api/session", null);
      return this;
    }

    public int login(String path, String name, String password) throws Exception {
      int status = status("POST", path, "{\"username\":\"" + name + "\",\"password\":\"" + password + "\"}");
      send("GET", "/api/session", null);
      return status;
    }
  }
}

/** Lets a test say what time it is. Not nested, so that Spring takes it only through the import above. */
@TestConfiguration
class TestClock {
  @Bean
  @Primary
  Clock testClock() {
    return new Clock() {
      public ZoneId getZone() { return TestSupport.ZONE; }
      public Clock withZone(ZoneId zone) { return this; }
      public Instant instant() { return TestSupport.now; }
    };
  }
}
