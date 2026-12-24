package com.staffbook.identity;

import static com.staffbook.common.Errors.bad;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * One-time codes for logging in with a mobile number. All state is in Redis. Every window is an absolute deadline taken
 * from the application clock and checked here; the Redis expiry, a minute longer, only throws old keys away. Each step
 * that reads and then writes is one script, so requests arriving together cannot get past a limit.
 */
@Service
public class OtpService {
  private static final int CODE_SECONDS = 300, ATTEMPTS = 5, GAP_SECONDS = 30;
  private static final int PER_MOBILE = 3, MOBILE_SECONDS = 15 * 60;
  private static final int PER_DAY = 10, DAY_SECONDS = 24 * 60 * 60;
  private static final int PER_ADDRESS = 20, ADDRESS_SECONDS = 60 * 60;
  private static final int VERIFY_PER_ADDRESS = 30, VERIFY_SECONDS = 15 * 60;
  private static final int SPARE_SECONDS = 60;

  /** One key that may be counted "limit" times in "seconds", starting at the first time. */
  private record Window(String key, int limit, int seconds) {}

  /** Counts once in every window, unless one of them is full. ARGV: now, spare, then limit and seconds for each key. */
  private static final RedisScript<Long> ADMIT = new DefaultRedisScript<>("""
      local now, spare = tonumber(ARGV[1]), tonumber(ARGV[2])
      local count, ends = {}, {}
      for i, key in ipairs(KEYS) do
        local limit, seconds = tonumber(ARGV[2 * i + 1]), tonumber(ARGV[2 * i + 2])
        local v = redis.call('HMGET', key, 'c', 'until')
        if v[2] and tonumber(v[2]) > now then
          count[i], ends[i] = tonumber(v[1]), tonumber(v[2])
        else
          count[i], ends[i] = 0, now + seconds
        end
        if count[i] >= limit then return 0 end
      end
      for i, key in ipairs(KEYS) do
        redis.call('HSET', key, 'c', count[i] + 1, 'until', ends[i])
        redis.call('EXPIRE', key, tonumber(ARGV[2 * i + 2]) + spare)
      end
      return 1
      """, Long.class);

  /** Replaces any earlier code and its attempt count. */
  private static final RedisScript<Long> STORE = new DefaultRedisScript<>("""
      redis.call('DEL', KEYS[1])
      redis.call('HSET', KEYS[1], 'h', ARGV[1], 'n', 0, 'until', ARGV[2])
      redis.call('EXPIRE', KEYS[1], ARGV[3])
      return 1
      """, Long.class);

  /** Counts an attempt before anything is compared. Returns {hash, deadline, attempts}, or nothing without a code. */
  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> ATTEMPT = new DefaultRedisScript<>("""
      if redis.call('EXISTS', KEYS[1]) == 0 then return {} end
      local n = redis.call('HINCRBY', KEYS[1], 'n', 1)
      local v = redis.call('HMGET', KEYS[1], 'h', 'until')
      return {v[1], v[2], tostring(n)}
      """, List.class);

  /** Removes this code, not a newer one. Returns 1 to only one caller. */
  private static final RedisScript<Long> DISCARD = new DefaultRedisScript<>("""
      if redis.call('HGET', KEYS[1], 'h') == ARGV[1] then return redis.call('DEL', KEYS[1]) end
      return 0
      """, Long.class);

  private final JdbcClient db;
  private final StringRedisTemplate redis;
  private final Clock clock;
  private final SmsSender sms;
  private final SecretKeySpec secret;
  private final SecureRandom random = new SecureRandom();

  OtpService(JdbcClient db, StringRedisTemplate redis, Clock clock, ObjectProvider<SmsSender> sms,
      @Value("${app.otp.secret}") String secret) {
    this.db = db;
    this.redis = redis;
    this.clock = clock;
    this.sms = sms.getIfAvailable();
    if (this.sms == null) throw new IllegalStateException("No SMS provider configured for production mode");
    if (secret.isBlank()) throw new IllegalStateException("OTP_SECRET must not be empty");
    this.secret = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
  }

  /** Sends a code if a user with this mobile exists; silently does nothing otherwise. Throws 429 when rate limited. */
  public void request(String mobile, String ip) {
    String number = Mobile.normalise(mobile).orElseThrow(() -> bad("Enter a 10-digit mobile number"));
    // Before looking for the user, so the answer is the same for numbers nobody has.
    admit(new Window("otp:gap:" + number, 1, GAP_SECONDS), new Window("otp:m:" + number, PER_MOBILE, MOBILE_SECONDS),
        new Window("otp:d:" + number, PER_DAY, DAY_SECONDS), new Window("otp:ip:" + ip, PER_ADDRESS, ADDRESS_SECONDS));
    if (userId(number).isEmpty()) return;
    String code = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
    redis.execute(STORE, List.of(key(number)), hash(number, code), text(now() + CODE_SECONDS),
        text(CODE_SECONDS + SPARE_SECONDS));
    sms.sendOtp(number, code);
  }

  /** The user id when the code is right; empty when wrong, expired, used, or attempts exhausted. Throws 429 when rate limited. */
  public Optional<Long> verify(String mobile, String code, String ip) {
    admit(new Window("otp:vip:" + ip, VERIFY_PER_ADDRESS, VERIFY_SECONDS));
    String number = Mobile.normalise(mobile).orElse(null);
    if (number == null || code == null) return Optional.empty();
    List<?> stored = redis.execute(ATTEMPT, List.of(key(number)));
    if (stored.isEmpty()) return Optional.empty();
    String expected = (String) stored.get(0);
    long deadline = Long.parseLong((String) stored.get(1)), attempt = Long.parseLong((String) stored.get(2));
    boolean right = attempt <= ATTEMPTS && now() < deadline && MessageDigest.isEqual(
        expected.getBytes(StandardCharsets.US_ASCII), hash(number, code).getBytes(StandardCharsets.US_ASCII));
    if (!right) {
      if (attempt >= ATTEMPTS) discard(number, expected);
      return Optional.empty();
    }
    return discard(number, expected) ? userId(number) : Optional.empty();
  }

  private void admit(Window... windows) {
    var args = new ArrayList<String>(List.of(text(now()), text(SPARE_SECONDS)));
    for (var w : windows) args.addAll(List.of(text(w.limit()), text(w.seconds())));
    if (redis.execute(ADMIT, Arrays.stream(windows).map(Window::key).toList(), args.toArray()) != 1)
      throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many requests. Try again later.");
  }

  private boolean discard(String mobile, String hash) {
    return redis.execute(DISCARD, List.of(key(mobile)), hash) == 1;
  }

  private Optional<Long> userId(String mobile) {
    return db.sql("SELECT id FROM users WHERE mobile = ?").param(mobile).query(Long.class).optional();
  }

  private static String key(String mobile) {
    return "otp:" + mobile;
  }

  private static String text(long value) {
    return Long.toString(value);
  }

  private long now() {
    return clock.instant().getEpochSecond();
  }

  private String hash(String mobile, String code) {
    try {
      var mac = Mac.getInstance("HmacSHA256");
      mac.init(secret);
      return HexFormat.of().formatHex(mac.doFinal((mobile + ":" + code).getBytes(StandardCharsets.UTF_8)));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }
}
