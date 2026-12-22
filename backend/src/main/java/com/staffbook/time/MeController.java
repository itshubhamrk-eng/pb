package com.staffbook.time;

import static com.staffbook.common.Errors.conflict;

import com.staffbook.common.Audit;
import com.staffbook.common.Store;
import com.staffbook.payroll.Payroll;
import com.staffbook.payroll.PayrollService;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** What a staff member can see and do: only their own records. */
@RestController
@RequestMapping("/api/me")
class MeController {
  record Location(Double lat, Double lng) {}

  /** The attendance day a check-out would close. */
  private record Open(LocalDate date, String in) {}

  private final Store store;
  private final AttendanceService attendance;
  private final PayrollService payroll;
  private final Audit audit;
  private final Clock clock;

  MeController(Store store, AttendanceService attendance, PayrollService payroll, Audit audit, Clock clock) {
    this.payroll = payroll;
    this.store = store;
    this.attendance = attendance;
    this.audit = audit;
    this.clock = clock;
  }

  private Store.Staff self(Authentication auth) {
    // Read from the database each time, so a removed or replaced login stops working at once.
    long id = store.db.sql("SELECT staff_id FROM users WHERE username = ? AND role = 'STAFF'").param(auth.getName())
        .query(Long.class).optional().orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Log in again"));
    return store.staff(id);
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
  Map<String, Object> me(Authentication auth) {
    var staff = self(auth);
    var open = open(staff.id());
    LocalDate date = open != null ? open.date() : LocalDate.now(clock);
    var shift = store.shiftOf(staff);
    var out = new LinkedHashMap<String, Object>();
    out.put("name", staff.name());
    out.put("shift", shift == null ? null : shift.name() + " " + shift.start() + "–" + shift.end());
    out.put("off", store.dayOff(staff, date));
    out.put("today", store.mark(staff.id(), date));
    out.put("canCheckOut", open != null);
    out.put("slips", store.db.sql("SELECT pay_month AS month, base, overtime, bonus, fine, deduction, advance, net FROM payslips WHERE staff_id = ? AND status = 'PAID' ORDER BY pay_month DESC")
        .param(staff.id()).query().listOfRows());
    return out;
  }

  @GetMapping("/payslips/{month}")
  ResponseEntity<byte[]> payslip(Authentication auth, @PathVariable YearMonth month) {
    return payroll.payslipPdf(self(auth).id(), month, true);
  }

  private Long away(Location here, Store.Settings shop) {
    return here.lat() == null || here.lng() == null || shop.shopLat() == null ? null
        : Payroll.distance(here.lat(), here.lng(), shop.shopLat(), shop.shopLng());
  }

  private void punch(long staffId, String kind, Location here, Long away) {
    store.db.sql("INSERT INTO punch (staff_id, at, kind, lat, lng, away_m) VALUES (?, ?, ?, ?, ?, ?)")
        .params(staffId, LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC), kind, here.lat(), here.lng(), away).update();
  }

  /** Time, distance and lateness are worked out here, not taken from the phone. */
  @PostMapping("/checkin")
  @Transactional
  Map<String, Object> checkIn(Authentication auth, @RequestBody Location here) {
    var staff = self(auth);
    LocalDate today = LocalDate.now(clock);
    var mark = store.mark(staff.id(), today);
    if (mark.get("status") != null || mark.get("pending") != null || store.isFinal(staff.id(), today))
      throw conflict("Attendance for today is already recorded");
    var shop = store.settings();
    String at = now();
    Long away = away(here, shop);
    boolean near = away != null && away <= shop.radius();
    String note = near ? null : at + (away == null ? ", location not verified" : ", " + away + " m from shop");
    String status = near ? attendance.statusFor(staff, today, at, null) : null;
    store.db.sql("""
        INSERT INTO attendance (staff_id, work_date, status, check_in, requested_at, pending_note) VALUES (?, ?, ?, ?, ?, ?)
        ON DUPLICATE KEY UPDATE status = ?, check_in = ?, requested_at = ?, pending_note = ?, check_out = NULL,
          worked_minutes = NULL""")
        .params(staff.id(), today, status, near ? at : null, at, note, status, near ? at : null, at, note).update();
    punch(staff.id(), "IN", here, away);
    store.changed();
    audit.log("checkin", staff.name(), near ? at : note);
    return me(auth);
  }

  @PostMapping("/checkout")
  @Transactional
  Map<String, Object> checkOut(Authentication auth, @RequestBody Location here) {
    var staff = self(auth);
    var open = open(staff.id());
    if (open == null) throw conflict("You are not checked in");
    if (store.isFinal(staff.id(), open.date())) throw conflict("Salary for this month is finalised");
    var mark = store.mark(staff.id(), open.date());
    String at = now();
    Long away = away(here, store.settings());
    String status = (String) mark.get("status");
    // Only a status that came from checking in is recalculated; an owner's entry stays.
    if (mark.get("note") == null && ("P".equals(status) || "L".equals(status)))
      status = attendance.statusFor(staff, open.date(), open.in(), at);
    store.db.sql("UPDATE attendance SET check_out = ?, worked_minutes = ?, status = ? WHERE staff_id = ? AND work_date = ?")
        .params(at, WorkTime.between(open.in(), at), status, staff.id(), open.date()).update();
    punch(staff.id(), "OUT", here, away);
    store.changed();
    audit.log("checkout", staff.name(), at + (away == null ? "" : ", " + away + " m from shop"));
    return me(auth);
  }
}
