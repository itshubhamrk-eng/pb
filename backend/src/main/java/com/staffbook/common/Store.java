package com.staffbook.common;

import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Queries shared by the modules. */
@Component
public class Store {
  public static final String HOME_CACHE = "cache:home";

  public record Staff(long id, String name, String job, String type, int rate, int advance, int installment,
      String phone, String address, LocalDate joiningDate, LocalDate exitDate, String emergencyName,
      String emergencyPhone, boolean active, Long shiftId, Long branchId, boolean pf, boolean esi, String uan,
      String esiNumber, String bankAccount, String ifsc, String upi) {}

  public record Branch(long id, String name, Double lat, Double lng) {}

  public record Place(double lat, double lng) {}

  public record Shift(long id, String name, String start, String end, int graceMinutes, Integer weeklyOff) {}

  public record Settings(int lateFine, int radius, Double shopLat, Double shopLng, int selfieDays, int leaveDays,
      double pfRate, int pfCeiling, double esiRate, double esiEmployerRate, int esiCeiling, int ptAmount, int ptAbove) {}

  private final Clock clock;
  public final JdbcClient db;
  public final StringRedisTemplate redis;

  Store(JdbcClient db, StringRedisTemplate redis, Clock clock) {
    this.clock = clock;
    this.db = db;
    this.redis = redis;
  }

  private static final String STAFF = """
      SELECT id, name, job,
        COALESCE((SELECT r.pay_type FROM salary_revision r WHERE r.staff_id = staff.id AND r.effective_month <= :month
          ORDER BY r.effective_month DESC LIMIT 1), pay_type) AS type,
        COALESCE((SELECT r.rate FROM salary_revision r WHERE r.staff_id = staff.id AND r.effective_month <= :month
          ORDER BY r.effective_month DESC LIMIT 1), rate) AS rate,
        advance_balance AS advance, installment, phone, address,
        joining_date AS joiningDate, exit_date AS exitDate, emergency_name AS emergencyName,
        emergency_phone AS emergencyPhone, active, shift_id AS shiftId, branch_id AS branchId,
        pf, esi, uan, esi_number AS esiNumber, bank_account AS bankAccount, ifsc, upi FROM staff""";

  private static final String SHIFT =
      "SELECT id, name, start_time AS start, end_time AS end, grace_minutes AS graceMinutes, weekly_off AS weeklyOff FROM shift";

  /** Everyone, including people who have left. */
  public List<Staff> everyone() {
    return everyone(YearMonth.now(clock));
  }

  /** With type and rate as they apply in that month. */
  public List<Staff> everyone(YearMonth month) {
    return db.sql(STAFF + " ORDER BY id").param("month", month.toString()).query(Staff.class).list();
  }

  public List<Staff> activeStaff() {
    return everyone().stream().filter(Staff::active).toList();
  }

  public Staff staff(long id) {
    return db.sql(STAFF + " WHERE id = :id").param("month", YearMonth.now(clock).toString()).param("id", id)
        .query(Staff.class).optional()
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown staff member"));
  }

  public List<Shift> shifts() {
    return db.sql(SHIFT + " ORDER BY start_time, name").query(Shift.class).list();
  }

  /** Null when the person has no shift. */
  public Shift shiftOf(Staff s) {
    return s.shiftId() == null ? null : db.sql(SHIFT + " WHERE id = ?").param(s.shiftId()).query(Shift.class).single();
  }

  /** Why nobody expects this person that day, or null on a working day. */
  public String dayOff(Staff s, LocalDate date) {
    var holiday = db.sql("SELECT name FROM holiday WHERE day = ?").param(date).query(String.class).optional();
    if (holiday.isPresent()) return "Holiday: " + holiday.get();
    var shift = shiftOf(s);
    return shift != null && shift.weeklyOff() != null && shift.weeklyOff() == date.getDayOfWeek().getValue() ? "Weekly off" : null;
  }

  public Settings settings() {
    return db.sql("""
        SELECT late_fine, radius, shop_lat, shop_lng, selfie_days, leave_days, pf_rate, pf_ceiling, esi_rate,
          esi_employer_rate, esi_ceiling, pt_amount, pt_above FROM settings WHERE id = 1""").query(Settings.class).single();
  }

  public List<Branch> branches() {
    return db.sql("SELECT id, name, lat, lng FROM branch ORDER BY name").query(Branch.class).list();
  }

  /** Where this person checks in: their branch if it has a location, otherwise the shop. Null when neither is set. */
  public Place place(Staff s) {
    var branch = db.sql("SELECT lat, lng FROM branch WHERE id = ? AND lat IS NOT NULL").param(s.branchId())
        .query(Place.class).optional();
    if (branch.isPresent()) return branch.get();
    var shop = settings();
    return shop.shopLat() == null ? null : new Place(shop.shopLat(), shop.shopLng());
  }

  /** True once the month is finalised or paid for this person; their records for it are then locked. */
  public boolean isFinal(long staffId, LocalDate date) {
    return db.sql("SELECT COUNT(*) FROM payslips WHERE staff_id = ? AND pay_month = ?")
        .params(staffId, YearMonth.from(date).toString()).query(Integer.class).single() > 0;
  }

  public Map<String, Object> mark(long staffId, LocalDate date) {
    return db.sql("""
        SELECT status, ot_hours AS otHours, check_in AS checkIn, check_out AS checkOut, worked_minutes AS workedMinutes,
          requested_at AS requestedAt, pending_note AS pending, note
        FROM attendance WHERE staff_id = ? AND work_date = ?""")
        .params(staffId, date).query().listOfRows().stream().findFirst().orElse(Map.of());
  }

  public boolean hasSelfie(long staffId, LocalDate date) {
    return db.sql("SELECT COUNT(*) FROM punch WHERE staff_id = ? AND work_date = ? AND selfie IS NOT NULL")
        .params(staffId, date).query(Integer.class).single() > 0;
  }

  /** Holds this person's row until the transaction ends, so a pay run cannot slip in between check and write. */
  public void lock(long staffId) {
    db.sql("SELECT id FROM staff WHERE id = ? FOR UPDATE").param(staffId).query(Long.class).optional();
  }

  public void changed() {
    redis.delete(HOME_CACHE);
  }
}
