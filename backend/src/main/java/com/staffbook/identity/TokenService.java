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
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * The phone app's tokens. Each logged-in phone is a devices row with one refresh token, replaced on every use. An access
 * token says who, on which phone and in which business; whether that still holds is checked on every request.
 */
@Service
public class TokenService {
  private static final int ACCESS_SECONDS = 900, RETRY_SECONDS = 120, REFRESH_DAYS = 30;
  private static final int NAME_LENGTH = 60;

  /** tenantId and tenantName are null in the super admin context. */
  public record Issued(String accessToken, int expiresIn, String refreshToken, Long tenantId, String tenantName, Role role) {}

  public record Claims(long userId, Long tenantId, long deviceId) {}

  private record Device(long id, long userId, String current, LocalDateTime rotatedAt, LocalDateTime expiresAt) {}

  private final JdbcClient db;
  private final Members members;
  private final Audit audit;
  private final Clock clock;
  private final TransactionTemplate transaction;
  private final MACSigner signer;
  private final MACVerifier verifier;
  private final SecureRandom random = new SecureRandom();

  TokenService(JdbcClient db, Members members, Audit audit, Clock clock, TransactionTemplate transaction,
      @Value("${app.jwt.secret}") String secret) throws JOSEException {
    this.db = db;
    this.members = members;
    this.audit = audit;
    this.clock = clock;
    this.transaction = transaction;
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
    db.sql("INSERT INTO devices (user_id, name, token_hash, rotated_at, expires_at, created_at) VALUES (?, ?, ?, ?, ?, ?)")
        .params(userId, name(deviceName), hash(token), now(), now().plusDays(REFRESH_DAYS), now()).update(key);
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
    var id = deviceId(refreshToken);
    if (id.isEmpty()) return Optional.empty();
    // Requests with the same token wait for each other here. The row may have changed since it was found.
    var device = db.sql("SELECT id, user_id, token_hash, rotated_at, expires_at FROM devices WHERE id = ? AND ? IN (token_hash, prev_token_hash) FOR UPDATE")
        .params(id.get(), hash(refreshToken))
        .query((r, i) -> new Device(r.getLong(1), r.getLong(2), r.getString(3), r.getObject(4, LocalDateTime.class),
            r.getObject(5, LocalDateTime.class))).optional().orElse(null);
    if (device == null) return Optional.empty();
    // A replaced token is fine for a moment: the app may never have received the new one. After that it was copied.
    boolean reused = !device.current().equals(hash(refreshToken)) && now().isAfter(device.rotatedAt().plusSeconds(RETRY_SECONDS));
    if (reused || !now().isBefore(device.expiresAt())) {
      db.sql("DELETE FROM devices WHERE id = ?").param(device.id()).update();
      return Optional.empty();
    }
    // Before the token is replaced, so that a refusal leaves the app with one that works.
    var membership = tenantId == null ? null : members.find(device.userId(), tenantId).orElseThrow(TokenService::refused);
    if (membership == null && !superAdmin(device.userId())) throw refused();
    String next = newToken();
    db.sql("UPDATE devices SET prev_token_hash = token_hash, token_hash = ?, rotated_at = ?, expires_at = ? WHERE id = ?")
        .params(hash(next), now(), now().plusDays(REFRESH_DAYS), device.id()).update();
    return Optional.of(new Issued(sign(device, tenantId), ACCESS_SECONDS, next, tenantId,
        membership == null ? null : membership.tenantName(), membership == null ? Role.SUPER_ADMIN : membership.role()));
  }

  private static ResponseStatusException refused() {
    return new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not belong to this business");
  }

  /** Forgets the phone, which ends its access tokens too. Unknown tokens are ignored. */
  @Transactional
  public void logout(String refreshToken) {
    deviceId(refreshToken).ifPresent(id -> {
      long user = db.sql("SELECT user_id FROM devices WHERE id = ?").param(id).query(Long.class).single();
      if (db.sql("DELETE FROM devices WHERE id = ?").param(id).update() == 1)
        audit.platform("logout.device", user, "device " + id);
    });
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

  /** The device that has this token now, or had it before the last replacement. */
  private Optional<Long> deviceId(String refreshToken) {
    if (refreshToken == null) return Optional.empty();
    return db.sql("SELECT id FROM devices WHERE token_hash = :hash OR prev_token_hash = :hash")
        .param("hash", hash(refreshToken)).query(Long.class).optional();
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
