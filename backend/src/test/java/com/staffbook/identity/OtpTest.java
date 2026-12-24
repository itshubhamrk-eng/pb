package com.staffbook.identity;

import static org.junit.jupiter.api.Assertions.*;

import com.staffbook.App;
import com.staffbook.TestSupport;
import java.net.http.HttpResponse;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

class OtpTest extends TestSupport {
  private static final String MOBILE = "9876543210";

  @Autowired DevSmsSender sms;
  private long user;

  @BeforeEach
  void onePerson() {
    sms.sent.clear();
    db.sql("INSERT INTO users (mobile, name, stamp, created_at) VALUES (?, 'Asha', 1, UTC_TIMESTAMP())").param(MOBILE).update();
    user = db.sql("SELECT id FROM users WHERE mobile = ?").param(MOBILE).query(Long.class).single();
  }

  private HttpResponse<String> request(String mobile) throws Exception {
    return new Client().send("POST", "/api/auth/otp/request", "{\"mobile\":\"" + mobile + "\"}");
  }

  private HttpResponse<String> verify(String mobile, String code) throws Exception {
    return new Client().send("POST", "/api/auth/otp/verify", "{\"mobile\":\"" + mobile + "\",\"code\":\"" + code + "\"}");
  }

  private void assertRight(String mobile, String code) throws Exception {
    var response = verify(mobile, code);
    assertEquals(200, response.statusCode(), response.body());
    assertTrue(response.body().contains("\"user\":{\"id\":" + user + ","), response.body());
  }

  /** Every refusal looks the same, whatever the reason. Returns the body without the time. */
  private String assertWrong(String mobile, String code) throws Exception {
    var response = verify(mobile, code);
    assertEquals(401, response.statusCode(), response.body());
    assertTrue(response.body().contains("\"message\":\"Wrong or expired code\""), response.body());
    return response.body().replaceAll("\"timestamp\":\"[^\"]*\"", "");
  }

  private void later(int seconds) {
    now = now.plusSeconds(seconds);
  }

  private String sendCode() throws Exception {
    assertEquals(204, request(MOBILE).statusCode());
    return sms.sent.getLast()[1];
  }

  private static String wrong(String code) {
    return String.format("%06d", (Integer.parseInt(code) + 1) % 1_000_000);
  }

  private static void assertTooMany(HttpResponse<String> response) {
    assertEquals(429, response.statusCode(), response.body());
    assertTrue(response.body().contains("Too many requests. Try again later."), response.body());
  }

  @Test
  void normalisesNumbers() throws Exception {
    for (String typed : new String[] {"+91 98765 43210", "09876543210", "98765-43210"}) {
      sms.sent.clear();
      var response = request(typed);
      assertEquals(204, response.statusCode(), typed + " " + response.body());
      assertEquals(MOBILE, sms.sent.getLast()[0], typed);
      assertTrue(response.headers().allValues("set-cookie").isEmpty(), "no session and no CSRF cookie");
      later(31);
    }
    for (String bad : new String[] {"12345", "5876543210", "98765432100", "+1 9876543210", ""}) {
      var response = request(bad);
      assertEquals(400, response.statusCode(), bad);
      assertTrue(response.body().contains("Enter a 10-digit mobile number"), response.body());
    }
    assertEquals(400, new Client().status("POST", "/api/auth/otp/request", "{}"));
  }

  @Test
  void unknownNumber() throws Exception {
    assertEquals(204, request("9123456789").statusCode());
    assertTrue(sms.sent.isEmpty());
    assertWrong("9123456789", "000000");
    assertTooMany(request("9123456789")); // limited like a registered number
  }

  @Test
  void rightCode() throws Exception {
    String code = sendCode();
    assertTrue(code.matches("\\d{6}"));
    assertRight("+91 98765 43210", code);
    assertWrong(MOBILE, code); // used
  }

  @Test
  void wrongFiveTimes() throws Exception {
    String code = sendCode();
    for (int i = 0; i < 5; i++) assertWrong(MOBILE, wrong(code));
    assertFalse(redis.hasKey("otp:" + MOBILE), "nothing left to guess");
    assertWrong(MOBILE, code);
  }

  @Test
  void theFifthAttemptMayStillBeRight() throws Exception {
    String code = sendCode();
    for (int i = 0; i < 4; i++) assertWrong(MOBILE, wrong(code));
    assertRight(MOBILE, code);
  }

  @Test
  void expires() throws Exception {
    String code = sendCode();
    later(5 * 60 + 1);
    assertWrong(MOBILE, code);
  }

  @Test
  void resendGapAndLimit() throws Exception {
    sendCode();
    assertTooMany(request(MOBILE));
    later(31);
    sendCode();
    later(31);
    sendCode();
    later(31);
    assertTooMany(request(MOBILE));
    assertEquals(3, sms.sent.size());
    later(15 * 60);
    sendCode();
  }

  @Test
  void limitPerAddress() throws Exception {
    for (int i = 0; i < 20; i++) assertEquals(204, request("91234567" + (10 + i)).statusCode(), "request " + i);
    assertTooMany(request(MOBILE));
    assertTrue(sms.sent.isEmpty());
    later(60 * 60);
    sendCode();
  }

  @Test
  void refusalsLookTheSame() throws Exception {
    String code = sendCode();
    String wrong = assertWrong(MOBILE, wrong(code));
    assertEquals(wrong, assertWrong("9123456789", code), "unknown number");
    assertEquals(wrong, assertWrong("12345", code), "not a number");
    later(5 * 60);
    assertEquals(wrong, assertWrong(MOBILE, code), "expired");
    var empty = new Client().send("POST", "/api/auth/otp/verify", "{}");
    assertEquals(401, empty.statusCode());
    assertTrue(empty.body().contains("Wrong or expired code"), empty.body());
  }

  @Test
  void aResendReplacesTheCode() throws Exception {
    String first = sendCode();
    later(31);
    String second = sendCode();
    if (!first.equals(second)) assertWrong(MOBILE, first);
    assertRight(MOBILE, second);
  }

  @Test
  void onlyOneOfTwoParallelVerifiesSucceeds() throws Exception {
    for (int round = 0; round < 5; round++) {
      String code = sendCode();
      var statuses = together(2, () -> verify(MOBILE, code).statusCode());
      assertEquals(List.of(200, 401), statuses.stream().sorted().toList());
      later(15 * 60);
    }
    assertEquals(5, db.sql("SELECT COUNT(*) FROM devices").query(Integer.class).single());
  }

  @Test
  void tenRequestsPerDay() throws Exception {
    for (int i = 0; i < 10; i++) {
      sendCode();
      later(6 * 60);
    }
    assertTooMany(request(MOBILE));
    assertEquals(10, sms.sent.size());
    assertEquals(204, request("9123456789").statusCode(), "another number is not affected");
    later(24 * 60 * 60 - 60 * 60 - 1);
    assertTooMany(request(MOBILE));
    later(1);
    sendCode();
  }

  @Test
  void verifyLimitPerAddress() throws Exception {
    String code = sendCode();
    for (int i = 0; i < 30; i++) assertWrong("9123456789", "000000");
    assertTooMany(verify(MOBILE, code));
    later(15 * 60);
    assertRight(MOBILE, sendCode());
  }

  @Test
  void storedHashed() throws Exception {
    String code = sendCode();
    var stored = redis.opsForHash().entries("otp:" + MOBILE);
    assertTrue(((String) stored.get("h")).matches("[0-9a-f]{64}"), stored.toString());
    assertFalse(stored.toString().contains(code), "the code itself is not kept");
    assertTrue(redis.getExpire("otp:" + MOBILE) > 0, "Redis forgets it eventually");
  }

  /** Starts the application against the test database and returns why it could not. "secret" replaces an environment variable. */
  private static String failure(String mode, String secret, String value) {
    // Command line arguments, because they win over application.properties: this must never reach the real database.
    var failure = assertThrows(Exception.class, () -> new SpringApplicationBuilder(App.class).initializers(context -> {
      if (secret == null) return;
      var variables = new HashMap<String, Object>(System.getenv());
      variables.remove(secret);
      if (value != null) variables.put(secret, value);
      String name = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
      context.getEnvironment().getPropertySources().replace(name, new SystemEnvironmentPropertySource(name, variables));
    }).run("--app.mode=" + mode, "--server.port=0", "--spring.datasource.url=" + DATABASE_URL, "--spring.data.redis.database=1",
        "--app.backup.dir=target/test-backups", "--app.selfie.dir=target/test-selfies").close());
    var messages = new StringBuilder();
    for (Throwable t = failure; t != null; t = t.getCause()) messages.append(t.getMessage()).append('\n');
    return messages.toString();
  }

  @Test
  void prodNeedsProvider() {
    String messages = failure("prod", null, null);
    assertTrue(messages.contains("No SMS provider configured for production mode"), messages);
  }

  @Test
  void secretsAreRequired() {
    String tooShort = Base64.getEncoder().encodeToString(new byte[31]);
    for (String secret : new String[] {"OTP_SECRET", "JWT_SECRET"}) {
      assertTrue(failure("dev", secret, null).contains("Could not resolve placeholder '" + secret + "'"), secret + " unset");
      assertTrue(failure("dev", secret, "").contains(secret + " must"), secret + " empty");
    }
    for (String bad : new String[] {tooShort, "not base64!"}) {
      String messages = failure("dev", "JWT_SECRET", bad);
      assertTrue(messages.contains("JWT_SECRET must"), messages);
      assertFalse(messages.contains(bad), "the value is not shown");
    }
  }
}
