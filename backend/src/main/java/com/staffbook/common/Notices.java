package com.staffbook.common;

import com.staffbook.tenancy.TenantDb;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Alerts a staff member sees in the app. kind is a code the screen translates; detail is a date or month. */
@Component
public class Notices {
  private final TenantDb db;
  private final Clock clock;

  Notices(TenantDb db, Clock clock) {
    this.db = db;
    this.clock = clock;
  }

  public void send(long staffId, String kind, String detail) {
    db.sql("INSERT INTO notice (tenant_id, staff_id, at, kind, detail) VALUES (:tenant, :staff, :at, :kind, :detail)")
        .param("staff", staffId).param("at", LocalDateTime.now(clock)).param("kind", kind).param("detail", detail).update();
  }

  public List<Map<String, Object>> latest(long staffId) {
    return db.sql("""
        SELECT id, DATE_FORMAT(at, '%Y-%m-%d') AS day, kind, detail, seen FROM notice
        WHERE tenant_id = :tenant AND staff_id = :staff ORDER BY id DESC LIMIT 10""").param("staff", staffId).query().listOfRows();
  }

  public void seen(long staffId) {
    db.sql("UPDATE notice SET seen = TRUE WHERE tenant_id = :tenant AND staff_id = :staff").param("staff", staffId).update();
  }
}
