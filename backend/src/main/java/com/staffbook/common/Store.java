package com.staffbook.common;

import static com.staffbook.common.Errors.missing;

import com.staffbook.tenancy.TenantDb;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/** Queries shared by the modules. All of them see the caller's business only. */
@Component
public class Store {
  /** Use with TenantDb.key. */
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
  public final TenantDb db;
  public final StringRedisTemplate redis;

  Store(TenantDb db, StringRedisTemplate redis, Clock clock) {
    this.clock = clock;
    this.db = db;
    this.redis = redis;
  }

  private static final String STAFF = """
      SELECT id, name, job,
        COALESCE((SELECT r.pay_type FROM salary_revision r WHERE r.tenant_id = :tenant AND r.staff_id = staff.id
          AND r.effective_month <= :month ORDER BY r.effective_month DESC LIMIT 1), pay_type) AS type,
        COALESCE((SELECT r.rate FROM salary_revision r WHERE r.tenant_id = :tenant AND r.staff_id = staff.id
          AND r.effective_month <= :month ORDER BY r.effective_month DESC LIMIT 1), rate) AS rate,
        advance_balance AS advance, installment, phone, address,
        joining_date AS joiningDate, exit_date AS exitDate, emergency_name AS emergencyName,
        emergency_phone AS emergencyPhone, active, shift_id AS shiftId, branch_id AS branchId,
        pf, esi, uan, esi_number AS esiNumber, bank_account AS bankAccount, ifsc, upi FROM staff
      WHERE tenant_id = :tenant""";

  private static final String SHIFT = """
      SELECT id, name, start_time AS start, end_time AS end, grace_minutes AS graceMinutes, weekly_off AS weeklyOff
      FROM shift WHERE tenant_id = :tenant""";

  private static final String SETTINGS = """
      SELECT late_fine, radius, shop_lat, shop_lng, selfie_days, leave_days, pf_rate, pf_ceiling, esi_rate,
        esi_employer_rate, esi_ceiling, pt_amount, pt_above FROM settings WHERE tenant_id = :tenant""";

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
    return db.sql(STAFF + " AND id = :id").param("month", YearMonth.now(clock).toString()).param("id", id)
        .query(Staff.class).optional()
        .orElseThrow(() -> missing("Unknown staff member"));
  }

  public List<Shift> shifts() {
    return db.sql(SHIFT + " ORDER BY start_time, name").query(Shift.class).list();
  }

  /** Null when the person has no shift. */
  public Shift shiftOf(Staff s) {
    return s.shiftId() == null ? null : db.sql(SHIFT + " AND id = :id").param("id", s.shiftId()).query(Shift.class).single();
  }

  /** Why nobody expects this person that day, or null on a working day. */
  public String dayOff(Staff s, LocalDate date) {
    var holiday = db.sql("SELECT name FROM holiday WHERE tenant_id = :tenant AND day = :day").param("day", date).query(String.class).optional();
    if (holiday.isPresent()) return "Holiday: " + holiday.get();
    var shift = shiftOf(s);
    return shift != null && shift.weeklyOff() != null && shift.weeklyOff() == date.getDayOfWeek().getValue() ? "Weekly off" : null;
  }

  /** A business gets its row, with the defaults, the first time anyone needs it. */
  public Settings settings() {
    return db.sql(SETTINGS).query(Settings.class).optional().orElseGet(() -> {
      db.sql("""
          INSERT INTO settings (tenant_id, late_fine, radius) VALUES (:tenant, 50, 100)
          ON DUPLICATE KEY UPDATE tenant_id = :tenant""").update();
      // FOR SHARE also sees a row that another request added after this transaction began.
      return db.sql(SETTINGS + " FOR SHARE").query(Settings.class).single();
    });
  }

  public List<Branch> branches() {
    return db.sql("SELECT id, name, lat, lng FROM branch WHERE tenant_id = :tenant ORDER BY name").query(Branch.class).list();
  }

  /** Where this person checks in: their branch if it has a location, otherwise the shop. Null when neither is set. */
  public Place place(Staff s) {
    var branch = db.sql("SELECT lat, lng FROM branch WHERE tenant_id = :tenant AND id = :id AND lat IS NOT NULL")
        .param("id", s.branchId()).query(Place.class).optional();
    if (branch.isPresent()) return branch.get();
    var shop = settings();
    return shop.shopLat() == null ? null : new Place(shop.shopLat(), shop.shopLng());
  }

  /** True once the month is finalised or paid for this person; their records for it are then locked. */
  public boolean isFinal(long staffId, LocalDate date) {
    return db.sql("SELECT COUNT(*) FROM payslips WHERE tenant_id = :tenant AND staff_id = :staff AND pay_month = :month")
        .param("staff", staffId).param("month", YearMonth.from(date).toString()).query(Integer.class).single() > 0;
  }

  public Map<String, Object> mark(long staffId, LocalDate date) {
    return db.sql("""
        SELECT status, ot_hours AS otHours, check_in AS checkIn, check_out AS checkOut, worked_minutes AS workedMinutes,
          requested_at AS requestedAt, pending_note AS pending, note
        FROM attendance WHERE tenant_id = :tenant AND staff_id = :staff AND work_date = :day""")
        .param("staff", staffId).param("day", date).query().listOfRows().stream().findFirst().orElse(Map.of());
  }

  public boolean hasSelfie(long staffId, LocalDate date) {
    return db.sql("""
        SELECT COUNT(*) FROM punch
        WHERE tenant_id = :tenant AND staff_id = :staff AND work_date = :day AND selfie IS NOT NULL""")
        .param("staff", staffId).param("day", date).query(Integer.class).single() > 0;
  }

  /** Holds this person's row until the transaction ends, so a pay run cannot slip in between check and write. */
  public void lock(long staffId) {
    db.sql("SELECT id FROM staff WHERE tenant_id = :tenant AND id = :id FOR UPDATE").param("id", staffId).query(Long.class).optional();
  }

  public void changed() {
    redis.delete(db.key(HOME_CACHE));
  }
}
