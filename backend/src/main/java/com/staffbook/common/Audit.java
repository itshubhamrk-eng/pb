package com.staffbook.common;

import com.staffbook.identity.WebSetup;
import com.staffbook.tenancy.Caller;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** Who changed what and when. Never put passwords in the details. */
@Component
public class Audit {
  private final JdbcClient db;
  private final Clock clock;
  private final WebSetup web;

  Audit(JdbcClient db, Clock clock, WebSetup web) {
    this.db = db;
    this.clock = clock;
    this.web = web;
  }

  public void log(String action, String subject, Object details) {
    var auth = SecurityContextHolder.getContext().getAuthentication();
    var caller = auth != null && auth.getPrincipal() instanceof Caller c ? c : null;
    write(caller == null ? null : caller.tenantId(), caller == null ? null : caller.userId(),
        caller == null ? "system" : caller.name(), action, subject, String.valueOf(details));
  }

  /** Something a person did outside any business, such as logging in. Ids only: no names and no numbers. */
  public void platform(String action, long userId, String subject) {
    write(null, userId, "user " + userId, action, subject, "");
  }

  private void write(Long tenant, Long user, String name, String action, String subject, String text) {
    db.sql("""
        INSERT INTO audit_log (tenant_id, at, user_id, username, action, subject, details)
        VALUES (:tenant, :at, :user, :name, :action, :subject, :details)""")
        .param("tenant", tenant)
        .param("at", LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC))
        .param("user", user).param("name", name)
        .param("action", action).param("subject", subject)
        .param("details", text.substring(0, Math.min(2000, text.length()))).update();
  }

  /** The history of the caller's own business. Someone hired on the web may still have their username for a name. */
  public List<Map<String, Object>> latest() {
    long tenant = Caller.current().tenant();
    return db.sql("""
        SELECT CONCAT(DATE_FORMAT(a.at, '%Y-%m-%dT%H:%i:%s'), 'Z') AS at,
          IF(:usernames OR u.username IS NULL OR u.username <> a.username, a.username, NULL) AS username,
          a.action, a.subject, a.details
        FROM audit_log a LEFT JOIN users u ON u.id = a.user_id
        WHERE a.tenant_id = :tenant ORDER BY a.id DESC LIMIT 200""")
        .param("tenant", tenant).param("usernames", web.seesUsernames(tenant))
        .query().listOfRows();
  }
}
