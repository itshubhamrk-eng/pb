package com.staffbook.identity;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Component;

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
}
