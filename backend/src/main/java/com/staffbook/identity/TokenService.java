package com.staffbook.identity;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.staffbook.common.Audit;
import com.staffbook.tenancy.Role;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.text.ParseException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Date;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * The phone app's tokens. Each logged-in phone is a devices row with one refresh token, replaced on every use. The
 * replaced ones are kept in device_tokens: when one of them comes back late, two parties have been using this phone's
 * tokens, nobody can tell which is the thief, and the device is logged out for both. An access token says who, on which
 * phone and in which business; whether that still holds is checked on every request.
 */
@Service
public class TokenService {
  private static final int ACCESS_SECONDS = 900, RETRY_SECONDS = 120, REFRESH_DAYS = 30;
  private static final int NAME_LENGTH = 60;

  /** tenantId and tenantName are null in the super admin context. */
  public record Issued(String accessToken, int expiresIn, String refreshToken, Long tenantId, String tenantName, Role role) {}

  public record Claims(long userId, Long tenantId, long deviceId) {}

  private record Device(long id, long userId, String current, LocalDateTime expiresAt) {}

  private final JdbcClient db;
  private final Members members;
  private final Audit audit;
  private final Clock clock;
  private final TransactionTemplate transaction;
  private final MACSigner signer;
  private final MACVerifier verifier;
  private final SecureRandom random = new SecureRandom();

  TokenService(JdbcClient db, Members members, Audit audit, Clock clock, PlatformTransactionManager transactions,
      @Value("${app.jwt.secret}") String secret) throws JOSEException {
    this.db = db;
    this.members = members;
    this.audit = audit;
    this.clock = clock;
    this.transaction = new TransactionTemplate(transactions);
    // Without the gap locks of the default level, over which phones refreshing at the same time could deadlock.
    this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    byte[] key = key(secret);
    this.signer = new MACSigner(key);
    this.verifier = new MACVerifier(key);
  }

  /** Never says what the value was. */
  private static byte[] key(String secret) {
    byte[] key;
    try {
      key = Base64.getDecoder().decode(secret.trim());
    } catch (IllegalArgumentException e) {
      key = new byte[0];
    }
    if (key.length < 32) throw new IllegalStateException("JWT_SECRET must be at least 32 bytes, base64 encoded");
    return key;
  }

  /** New device row; returns the raw refresh token. Only its SHA-256 is stored. */
  @Transactional
  public String newDevice(long userId, String deviceName) {
    String token = newToken();
    var key = new GeneratedKeyHolder();
    db.sql("INSERT INTO devices (user_id, name, token_hash, expires_at, created_at) VALUES (?, ?, ?, ?, ?)")
        .params(userId, name(deviceName), hash(token), now().plusDays(REFRESH_DAYS), now()).update(key);
    audit.platform("login.otp", userId, "device " + key.getKey().longValue());
    return token;
  }

  /** Replaces the refresh token and issues an access token for that context. tenantId null = super admin context. */
  public Issued issue(String refreshToken, Long tenantId) {
    // Empty instead of an exception, which would undo the removal of a device whose token was reused.
    return transaction.execute(status -> rotate(refreshToken, tenantId))
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Log in again"));
  }

  private Optional<Issued> rotate(String refreshToken, Long tenantId) {
    var device = lock(refreshToken).orElse(null);
    if (device == null) return Optional.empty();
    if (!now().isBefore(device.expiresAt())) {
      delete(device);
      return Optional.empty();
    }
    if (!device.current().equals(hash(refreshToken))) {
      var retired = db.sql("SELECT retired_at FROM device_tokens WHERE device_id = ? AND token_hash = ?")
          .params(device.id(), hash(refreshToken)).query(LocalDateTime.class).optional();
      if (retired.isEmpty()) return Optional.empty();
      // Fine for a moment, because the app may never have received the new one. Counted from when this token was
      // replaced, so that repeating it does not give it more time.
      if (now().isAfter(retired.get().plusSeconds(RETRY_SECONDS))) {
        delete(device);
        audit.platform("login.reuse", device.userId(), "device " + device.id());
        return Optional.empty();
      }
    }
    // Before the token is replaced, so that a refusal leaves the app with one that works.
    var membership = tenantId == null ? null : members.find(device.userId(), tenantId).orElseThrow(TokenService::refused);
    if (membership == null && !superAdmin(device.userId())) throw refused();
    String next = newToken();
    db.sql("DELETE FROM device_tokens WHERE device_id = ? AND retired_at < ?")
        .params(device.id(), now().minusDays(REFRESH_DAYS)).update();
    db.sql("INSERT INTO device_tokens (device_id, token_hash, retired_at) VALUES (?, ?, ?)")
        .params(device.id(), device.current(), now()).update();
    db.sql("UPDATE devices SET token_hash = ?, expires_at = ? WHERE id = ?")
        .params(hash(next), now().plusDays(REFRESH_DAYS), device.id()).update();
    return Optional.of(new Issued(sign(device, tenantId), ACCESS_SECONDS, next, tenantId,
        membership == null ? null : membership.tenantName(), membership == null ? Role.SUPER_ADMIN : membership.role()));
  }

  private static ResponseStatusException refused() {
    return new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not belong to this business");
  }

  /** Forgets the phone, which ends its access tokens too. Any token it ever had will do; unknown ones are ignored. */
  public void logout(String refreshToken) {
    transaction.executeWithoutResult(status -> lock(refreshToken).ifPresent(device -> {
      delete(device);
      audit.platform("logout.device", device.userId(), "device " + device.id());
    }));
  }

  /** User id, tenant id (nullable) and device id from a valid access token; empty otherwise. */
  public Optional<Claims> read(String accessToken) {
    try {
      var jwt = SignedJWT.parse(accessToken);
      if (!JWSAlgorithm.HS256.equals(jwt.getHeader().getAlgorithm()) || !jwt.verify(verifier)) return Optional.empty();
      var claims = jwt.getJWTClaimsSet();
      Date expires = claims.getExpirationTime();
      Long device = claims.getLongClaim("did");
      if (expires == null || device == null || claims.getSubject() == null || !clock.instant().isBefore(expires.toInstant()))
        return Optional.empty();
      return Optional.of(new Claims(Long.parseLong(claims.getSubject()), claims.getLongClaim("tid"), device));
    } catch (ParseException | JOSEException | IllegalArgumentException | IllegalStateException e) {
      return Optional.empty();
    }
  }

  private String sign(Device device, Long tenantId) {
    var claims = new JWTClaimsSet.Builder().subject(Long.toString(device.userId())).claim("did", device.id())
        .expirationTime(Date.from(clock.instant().plusSeconds(ACCESS_SECONDS)));
    if (tenantId != null) claims.claim("tid", tenantId);
    var jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims.build());
    try {
      jwt.sign(signer);
    } catch (JOSEException e) {
      throw new IllegalStateException(e);
    }
    return jwt.serialize();
  }

  /**
   * The device that has or had this token. Requests for the same device wait for each other here, so what is read after
   * this holds until the transaction ends.
   */
  private Optional<Device> lock(String refreshToken) {
    if (refreshToken == null) return Optional.empty();
    return db.sql("""
        SELECT id FROM devices WHERE token_hash = :hash
        UNION SELECT device_id FROM device_tokens WHERE token_hash = :hash""")
        .param("hash", hash(refreshToken)).query(Long.class).optional()
        .flatMap(id -> db.sql("SELECT id, user_id, token_hash, expires_at FROM devices WHERE id = ? FOR UPDATE").param(id)
            .query((r, i) -> new Device(r.getLong(1), r.getLong(2), r.getString(3), r.getObject(4, LocalDateTime.class)))
            .optional());
  }

  /** Its retired tokens go with it. */
  private void delete(Device device) {
    db.sql("DELETE FROM devices WHERE id = ?").param(device.id()).update();
  }

  private boolean superAdmin(long userId) {
    return db.sql("SELECT super_admin FROM users WHERE id = ?").param(userId).query(Boolean.class).single();
  }

  private static String name(String raw) {
    String name = raw == null ? "" : raw.replaceAll("\\p{C}", "").strip();
    if (name.codePointCount(0, name.length()) > NAME_LENGTH)
      name = name.substring(0, name.offsetByCodePoints(0, NAME_LENGTH)).strip();
    return name.isEmpty() ? "Phone" : name;
  }

  private String newToken() {
    byte[] bytes = new byte[32];
    random.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  private static String hash(String token) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Whole seconds, as the columns hold them: MySQL would round half a second up. */
  private LocalDateTime now() {
    return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS);
  }
}
