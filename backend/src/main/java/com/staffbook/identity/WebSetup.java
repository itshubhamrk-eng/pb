package com.staffbook.identity;

import com.staffbook.tenancy.Caller;
import com.staffbook.tenancy.CallerFilter;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** The web app works for exactly one business: the one marked web_login. */
@Component
public class WebSetup {
  private final JdbcClient db;
  private final Members members;
  private final Clock clock;

  public WebSetup(JdbcClient db, Members members, Clock clock) {
    this.db = db;
    this.members = members;
    this.clock = clock;
  }

  public Optional<Long> webTenantId() {
    return db.sql("SELECT id FROM tenants WHERE web_login").query(Long.class).optional();
  }

  /** Creates the web business. There can be only one. */
  public synchronized long create(String businessName) {
    if (webTenantId().isPresent()) throw new IllegalStateException("The web business already exists");
    var key = new GeneratedKeyHolder();
    db.sql("INSERT INTO tenants (name, web_login, created_at) VALUES (?, TRUE, ?)")
        .params(businessName, LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)).update(key);
    return key.getKey().longValue();
  }

  /** What this web login is in the web business; empty when it does not belong to it. */
  public Optional<Members.Membership> membership(String username) {
    var user = db.sql("SELECT id FROM users WHERE username = ?").param(username).query(Long.class).optional();
    var tenant = webTenantId();
    return user.isPresent() && tenant.isPresent() ? members.find(user.get(), tenant.get()) : Optional.empty();
  }

  /** A new web login with no membership yet. Returns the user id. */
  public long addUser(String username, String passwordHash, long stamp) {
    var key = new GeneratedKeyHolder();
    db.sql("INSERT INTO users (name, username, password_hash, stamp, created_at) VALUES (?, ?, ?, ?, ?)")
        .params(username, username, passwordHash, stamp, LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)).update(key);
    return key.getKey().longValue();
  }

  /** A username is half of a web login, so only the web business may see one. */
  public boolean seesUsernames(long tenantId) {
    return webTenantId().equals(Optional.of(tenantId));
  }

  /** True only for the web session chain, in the web business. Users are shared, so no other business may touch their web logins. */
  public boolean managesLogins(Caller caller, HttpServletRequest req) {
    return Boolean.TRUE.equals(req.getAttribute(CallerFilter.WEB_SESSION)) && caller.tenantId() != null
        && seesUsernames(caller.tenantId());
  }

  /** For every handler that writes a username or a password. */
  public void requireWebSession(Caller caller, HttpServletRequest req) {
    if (!managesLogins(caller, req)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Use the web app for web logins");
  }

  /** The person's username as this business may see it. */
  public Optional<String> username(long tenantId, long userId) {
    if (!seesUsernames(tenantId)) return Optional.empty();
    return db.sql("SELECT username FROM users WHERE id = ? AND username IS NOT NULL").param(userId).query(String.class).optional();
  }

  /** True when someone other than this user has the username. */
  public boolean taken(String username, long userId) {
    return db.sql("SELECT COUNT(*) FROM users WHERE username = ? AND id <> ?").params(username, userId)
        .query(Integer.class).single() > 0;
  }

  /** New credentials for the same person. The name follows the username until they have a mobile number. */
  public void replaceUser(long userId, String username, String passwordHash, long stamp) {
    db.sql("UPDATE users SET username = ?, name = IF(mobile IS NULL, ?, name), password_hash = ?, stamp = ? WHERE id = ?")
        .params(username, username, passwordHash, stamp, userId).update();
  }

  public void endSessions(long userId) {
    db.sql("UPDATE users SET stamp = ? WHERE id = ?").params(ThreadLocalRandom.current().nextLong(), userId).update();
  }
}
