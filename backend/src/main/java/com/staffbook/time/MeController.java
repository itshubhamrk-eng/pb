package com.staffbook.time;

import static com.staffbook.common.Errors.conflict;

import com.staffbook.common.Audit;
import com.staffbook.common.Notices;
import com.staffbook.common.Scope;
import com.staffbook.common.Store;
import com.staffbook.payroll.Payroll;
import com.staffbook.payroll.PayrollService;
import com.staffbook.tenancy.Caller;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** What a staff member can see and do: only their own records. */
@RestController
@RequestMapping("/api/me")
class MeController {
  /** selfie is a base64 JPEG, needed for check-in only. */
  record Location(Double lat, Double lng, String selfie) {}

  /** The attendance day a check-out would close. */
  private record Open(LocalDate date, String in) {}

  private final Store store;
  private final Scope scope;
  private final AttendanceService attendance;
  private final SelfieStore selfies;
  private final LeaveService leave;
  private final Notices notices;
  private final PayrollService payroll;
  private final Audit audit;
  private final Clock clock;

  MeController(Store store, AttendanceService attendance, SelfieStore selfies, LeaveService leave, Notices notices,
      PayrollService payroll, Audit audit, Clock clock, Scope scope) {
    this.scope = scope;
    this.leave = leave;
    this.notices = notices;
    this.selfies = selfies;
    this.payroll = payroll;
    this.store = store;
    this.attendance = attendance;
    this.audit = audit;
    this.clock = clock;
  }

  private String now() {
    return LocalTime.now(clock).format(DateTimeFormatter.ofPattern("HH:mm"));
  }

  /** Today, or yesterday when a night shift is still running (under 20 hours). Null if not checked in. */
  private Open open(long staffId) {
    LocalDate today = LocalDate.now(clock);
    for (LocalDate date : new LocalDate[] {today, today.minusDays(1)}) {
      var mark = store.mark(staffId, date);
      String in = (String) (mark.get("checkIn") != null ? mark.get("checkIn") : mark.get("requestedAt"));
      if (in == null || mark.get("checkOut") != null) continue;
      if (date.equals(today) || WorkTime.minutes(now()) + 1440 - WorkTime.minutes(in) < 1200) return new Open(date, in);
    }
    return null;
  }

  @GetMapping
  Map<String, Object> me(Caller caller) {
    var staff = scope.self(caller);
    var open = open(staff.id());
    LocalDate date = open != null ? open.date() : LocalDate.now(clock);
    var shift = store.shiftOf(staff);
    var out = new LinkedHashMap<String, Object>();
    out.put("name", staff.name());
    out.put("shift", shift == null ? null : shift.name() + " " + shift.start() + "–" + shift.end());
    out.put("off", store.dayOff(staff, date));
    out.put("today", store.mark(staff.id(), date));
    out.put("canCheckOut", open != null);
    out.put("consent", consented(staff.id()));
    out.put("selfieDays", store.settings().selfieDays());
    out.put("leave", leave.summary(staff.id()));
    out.put("notices", notices.latest(staff.id()));
    out.put("slips", store.db.sql("""
        SELECT pay_month AS month, base, overtime, bonus, fine, pf, esi, pt, deduction, advance, net FROM payslips
        WHERE tenant_id = :tenant AND staff_id = :staff AND status = 'PAID' ORDER BY pay_month DESC""")
        .param("staff", staff.id()).query().listOfRows());
    return out;
  }

  private boolean consented(long staffId) {
    return store.db.sql("SELECT COUNT(*) FROM staff WHERE tenant_id = :tenant AND id = :id AND consent_at IS NOT NULL")
        .param("id", staffId).query(Integer.class).single() > 0;
  }

  /** The staff member agrees that selfies, location and times are saved. Needed once, before the first check-in. */
  @PostMapping("/consent")
  Map<String, Object> consent(Caller caller) {
    var staff = scope.self(caller);
    int changed = store.db.sql("UPDATE staff SET consent_at = :now WHERE tenant_id = :tenant AND id = :id AND consent_at IS NULL")
        .param("now", LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)).param("id", staff.id()).update();
    if (changed > 0) audit.log("consent.given", staff.name(), "selfie, location and time");
    return me(caller);
  }

  @GetMapping("/payslips/{month}")
  ResponseEntity<byte[]> payslip(Caller caller, @PathVariable YearMonth month) {
    return payroll.payslipPdf(scope.self(caller).id(), month, true);
  }

  /** Metres from where this person is meant to check in, or null when either place is unknown. */
  private Long away(Location here, Store.Staff staff) {
    var place = store.place(staff);
    return here.lat() == null || here.lng() == null || place == null ? null
        : Payroll.distance(here.lat(), here.lng(), place.lat(), place.lng());
  }

  private void punch(long staffId, LocalDate date, String kind, Location here, Long away, String selfie) {
    store.db.sql("""
        INSERT INTO punch (tenant_id, staff_id, at, work_date, kind, lat, lng, away_m, selfie)
        VALUES (:tenant, :staff, :at, :day, :kind, :lat, :lng, :away, :selfie)""")
        .param("staff", staffId).param("at", LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)).param("day", date)
        .param("kind", kind).param("lat", here.lat()).param("lng", here.lng()).param("away", away)
        .param("selfie", selfie).update();
  }

  /** Time, distance and lateness are worked out here, not taken from the phone. */
  @PostMapping("/checkin")
  @Transactional
  Map<String, Object> checkIn(Caller caller, @RequestBody Location here) {
    var staff = scope.self(caller);
    if (!consented(staff.id())) throw conflict("Agree to the notice first");
    LocalDate today = LocalDate.now(clock);
    var mark = store.mark(staff.id(), today);
    if (mark.get("status") != null || mark.get("pending") != null || store.isFinal(staff.id(), today))
      throw conflict("Attendance for today is already recorded");
    String selfie = selfies.save(here.selfie());
    var shop = store.settings();
    String at = now();
    Long away = away(here, staff);
    boolean near = away != null && away <= shop.radius();
    String note = near ? null : at + (away == null ? ", location not verified" : ", " + away + " m from shop");
    String status = near ? attendance.statusFor(staff, today, at, null) : null;
    store.db.sql("""
        INSERT INTO attendance (tenant_id, staff_id, work_date, status, check_in, requested_at, pending_note)
        VALUES (:tenant, :staff, :day, :status, :in, :at, :note)
        ON DUPLICATE KEY UPDATE status = :status, check_in = :in, requested_at = :at, pending_note = :note,
          check_out = NULL, worked_minutes = NULL""")
        .param("staff", staff.id()).param("day", today).param("status", status).param("in", near ? at : null)
        .param("at", at).param("note", note).update();
    punch(staff.id(), today, "IN", here, away, selfie);
    store.changed();
    audit.log("checkin", staff.name(), near ? at : note);
    return me(caller);
  }

  @PostMapping("/checkout")
  @Transactional
  Map<String, Object> checkOut(Caller caller, @RequestBody Location here) {
    var staff = scope.self(caller);
    var open = open(staff.id());
    if (open == null) throw conflict("You are not checked in");
    if (store.isFinal(staff.id(), open.date())) throw conflict("Salary for this month is finalised");
    var mark = store.mark(staff.id(), open.date());
    String at = now();
    Long away = away(here, staff);
    String status = (String) mark.get("status");
    // Only a status that came from checking in is recalculated; an owner's entry stays.
    if (mark.get("note") == null && ("P".equals(status) || "L".equals(status)))
      status = attendance.statusFor(staff, open.date(), open.in(), at);
    store.db.sql("""
        UPDATE attendance SET check_out = :at, worked_minutes = :worked, status = :status
        WHERE tenant_id = :tenant AND staff_id = :staff AND work_date = :day""")
        .param("at", at).param("worked", WorkTime.between(open.in(), at)).param("status", status)
        .param("staff", staff.id()).param("day", open.date()).update();
    punch(staff.id(), open.date(), "OUT", here, away, null);
    store.changed();
    audit.log("checkout", staff.name(), at + (away == null ? "" : ", " + away + " m from shop"));
    return me(caller);
  }
}
