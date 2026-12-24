package com.staffbook.common;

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

  Audit(JdbcClient db, Clock clock) {
    this.db = db;
    this.clock = clock;
  }

  public void log(String action, String subject, Object details) {
    var auth = SecurityContextHolder.getContext().getAuthentication();
    String who = auth != null && auth.getPrincipal() instanceof Caller caller ? caller.name() : "system";
    String text = String.valueOf(details);
    db.sql("INSERT INTO audit_log (at, username, action, subject, details) VALUES (?, ?, ?, ?, ?)")
        .params(LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC), who,
            action, subject, text.substring(0, Math.min(2000, text.length())))
        .update();
  }

  public List<Map<String, Object>> latest() {
    return db.sql("SELECT CONCAT(DATE_FORMAT(at, '%Y-%m-%dT%H:%i:%s'), 'Z') AS at, username, action, subject, details FROM audit_log ORDER BY id DESC LIMIT 200")
        .query().listOfRows();
  }
}
