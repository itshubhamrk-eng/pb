package com.staffbook;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Queries shared by the controllers. */
@Component
class Store {
  static final String HOME_CACHE = "cache:home";

  record Staff(long id, String name, String job, String type, int rate, int advance, int installment) {}

  record Settings(int lateFine, int radius, Double shopLat, Double shopLng) {}

  final JdbcClient db;
  final StringRedisTemplate redis;

  Store(JdbcClient db, StringRedisTemplate redis) {
    this.db = db;
    this.redis = redis;
  }

  private static final String STAFF = "SELECT id, name, job, pay_type AS type, rate, advance_balance AS advance, installment FROM staff";

  List<Staff> staff() {
    return db.sql(STAFF + " ORDER BY id").query(Staff.class).list();
  }

  Staff staff(long id) {
    return db.sql(STAFF + " WHERE id = ?").param(id).query(Staff.class).optional()
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown staff member"));
  }

  Settings settings() {
    return db.sql("SELECT late_fine, radius, shop_lat, shop_lng FROM settings WHERE id = 1").query(Settings.class).single();
  }

  Payroll.Days days(long staffId, YearMonth month) {
    return db.sql("""
        SELECT COALESCE(SUM(status = 'P'), 0) AS present, COALESCE(SUM(status = 'L'), 0) AS late,
               COALESCE(SUM(status = 'H'), 0) AS half, COALESCE(SUM(status = 'A'), 0) AS absent,
               COALESCE(SUM(status = 'V'), 0) AS leave_days, COALESCE(SUM(ot_hours), 0) AS ot
        FROM attendance WHERE staff_id = ? AND work_date BETWEEN ? AND ?""")
        .params(staffId, month.atDay(1), month.atEndOfMonth())
        .query((r, i) -> new Payroll.Days(r.getInt(1), r.getInt(2), r.getInt(3), r.getInt(4), r.getInt(5), r.getDouble(6)))
        .single();
  }

  boolean isPaid(long staffId, LocalDate date) {
    return db.sql("SELECT COUNT(*) FROM payslips WHERE staff_id = ? AND pay_month = ?")
        .params(staffId, YearMonth.from(date).toString()).query(Integer.class).single() > 0;
  }

  Map<String, Object> mark(long staffId, LocalDate date) {
    return db.sql("""
        SELECT status, ot_hours AS otHours, check_in AS checkIn, requested_at AS requestedAt, pending_note AS pending
        FROM attendance WHERE staff_id = ? AND work_date = ?""")
        .params(staffId, date).query().listOfRows().stream().findFirst().orElse(Map.of());
  }

  void changed() {
    redis.delete(HOME_CACHE);
  }
}
