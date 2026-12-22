package com.staffbook.common;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Alerts a staff member sees in the app. kind is a code the screen translates; detail is a date or month. */
@Component
public class Notices {
  private final JdbcClient db;
  private final Clock clock;

  Notices(JdbcClient db, Clock clock) {
    this.db = db;
    this.clock = clock;
  }

  public void send(long staffId, String kind, String detail) {
    db.sql("INSERT INTO notice (staff_id, at, kind, detail) VALUES (?, ?, ?, ?)")
        .params(staffId, LocalDateTime.now(clock), kind, detail).update();
  }

  public List<Map<String, Object>> latest(long staffId) {
    return db.sql("""
        SELECT id, DATE_FORMAT(at, '%Y-%m-%d') AS day, kind, detail, seen FROM notice
        WHERE staff_id = ? ORDER BY id DESC LIMIT 10""").param(staffId).query().listOfRows();
  }

  public void seen(long staffId) {
    db.sql("UPDATE notice SET seen = TRUE WHERE staff_id = ?").param(staffId).update();
  }
}
