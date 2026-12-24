package com.staffbook.identity;

import static org.junit.jupiter.api.Assertions.*;

import com.staffbook.App;
import com.staffbook.TestSupport;
import java.net.http.HttpResponse;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;

class OtpTest extends TestSupport {
  private static final String MOBILE = "9876543210";

  @Autowired OtpService otp;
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
    assertEquals(Optional.empty(), otp.verify("9123456789", "000000"));
    assertTooMany(request("9123456789")); // limited like a registered number
  }

  @Test
  void rightCode() throws Exception {
    String code = sendCode();
    assertTrue(code.matches("\\d{6}"));
    assertEquals(Optional.of(user), otp.verify("+91 98765 43210", code));
    assertEquals(Optional.empty(), otp.verify(MOBILE, code), "used");
  }

  @Test
  void wrongFiveTimes() throws Exception {
    String code = sendCode();
    for (int i = 0; i < 5; i++) assertEquals(Optional.empty(), otp.verify(MOBILE, wrong(code)));
    assertEquals(Optional.empty(), otp.verify(MOBILE, code));
  }

  @Test
  void theFifthAttemptMayStillBeRight() throws Exception {
    String code = sendCode();
    for (int i = 0; i < 4; i++) assertEquals(Optional.empty(), otp.verify(MOBILE, wrong(code)));
    assertEquals(Optional.of(user), otp.verify(MOBILE, code));
  }

  @Test
  void expires() throws Exception {
    String code = sendCode();
    later(5 * 60 + 1);
    assertEquals(Optional.empty(), otp.verify(MOBILE, code));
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
  void storedHashed() throws Exception {
    String code = sendCode();
    var stored = redis.opsForHash().entries("otp:" + MOBILE);
    assertTrue(((String) stored.get("h")).matches("[0-9a-f]{64}"), stored.toString());
    assertFalse(stored.toString().contains(code), "the code itself is not kept");
    assertTrue(redis.getExpire("otp:" + MOBILE) > 0, "Redis forgets it eventually");
  }

  @Test
  void prodNeedsProvider() {
    // Command line arguments, because they win over application.properties: this must never reach the real database.
    var failure = assertThrows(Exception.class, () -> new SpringApplicationBuilder(App.class).run(
        "--app.mode=prod", "--server.port=0", "--spring.datasource.url=" + DATABASE_URL, "--spring.data.redis.database=1",
        "--app.backup.dir=target/test-backups", "--app.selfie.dir=target/test-selfies").close());
    var messages = new StringBuilder();
    for (Throwable t = failure; t != null; t = t.getCause()) messages.append(t.getMessage()).append('\n');
    assertTrue(messages.toString().contains("No SMS provider configured for production mode"), messages.toString());
  }
}
