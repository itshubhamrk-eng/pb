package com.staffbook.time;

import static com.staffbook.common.Errors.bad;
import static com.staffbook.common.Errors.conflict;

import com.staffbook.common.Audit;
import com.staffbook.common.Notices;
import com.staffbook.common.Scope;
import com.staffbook.common.Store;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Clock;
import java.time.LocalDate;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class AttendanceController {
  private static final String TIME = "([01]\\d|2[0-3]):[0-5]\\d";

  record Mark(@Pattern(regexp = "[PLHAV]") String status, @DecimalMin("0") @DecimalMax("16") double otHours,
      @Pattern(regexp = TIME) String checkIn, @Pattern(regexp = TIME) String checkOut, @Size(max = 200) String reason) {}

  private final Store store;
  private final AttendanceService attendance;
  private final SelfieStore selfies;
  private final Scope scope;
  private final Notices notices;
  private final Audit audit;
  private final Clock clock;

  AttendanceController(Store store, AttendanceService attendance, SelfieStore selfies, Scope scope, Notices notices,
      Audit audit, Clock clock) {
    this.scope = scope;
    this.notices = notices;
    this.selfies = selfies;
    this.store = store;
    this.attendance = attendance;
    this.audit = audit;
    this.clock = clock;
  }

  @GetMapping("/attendance/{date}")
  List<Map<String, Object>> list(Authentication auth, @PathVariable LocalDate date) {
    var rows = new ArrayList<Map<String, Object>>();
    for (var s : scope.visible(auth, store.everyone())) {
      var mark = store.mark(s.id(), date);
      if (!s.active() && mark.isEmpty()) continue;
      var row = new LinkedHashMap<String, Object>();
      row.put("id", s.id());
      row.put("name", s.name());
      row.put("off", store.dayOff(s, date));
      row.put("selfie", store.hasSelfie(s.id(), date));
      var shift = store.shiftOf(s);
      row.put("shift", shift == null ? null : shift.name() + " " + shift.start() + "–" + shift.end());
      row.put("mark", mark);
      rows.add(row);
    }
    return rows;
  }

  /** The latest check-in photo for that person and day. */
  @GetMapping(value = "/attendance/{date}/{id}/selfie", produces = "image/jpeg")
  byte[] selfie(Authentication auth, @PathVariable LocalDate date, @PathVariable long id) {
    scope.staff(auth, id);
    return selfies.read(store.db.sql("""
        SELECT selfie FROM punch WHERE staff_id = ? AND work_date = ? AND selfie IS NOT NULL ORDER BY id DESC LIMIT 1""")
        .params(id, date).query(String.class).optional().orElse(null));
  }

  private void editable(long staffId, LocalDate date) {
    if (date.isAfter(LocalDate.now(clock))) throw bad("That date is in the future");
    if (store.isFinal(staffId, date)) throw conflict("Salary for this month is finalised");
  }

  /** The owner's entry wins over check-ins. Changing something already recorded needs a reason. */
  @PutMapping("/attendance/{date}/{id}")
  @Transactional
  void mark(Authentication auth, @PathVariable LocalDate date, @PathVariable long id, @Valid @RequestBody Mark m) {
    var staff = scope.staff(auth, id);
    editable(id, date);
    var before = store.mark(id, date);
    boolean correction = changes(before.get("status"), m.status()) || changes(before.get("checkIn"), m.checkIn())
        || changes(before.get("checkOut"), m.checkOut());
    String reason = m.reason() == null || m.reason().isBlank() ? null : m.reason().trim();
    if (correction && reason == null) throw bad("Give a reason for the correction");
    Integer worked = m.checkIn() == null || m.checkOut() == null ? null : WorkTime.between(m.checkIn(), m.checkOut());
    store.db.sql("""
        INSERT INTO attendance (staff_id, work_date, status, ot_hours, check_in, check_out, worked_minutes, note)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
        ON DUPLICATE KEY UPDATE status = ?, ot_hours = ?, check_in = ?, check_out = ?, worked_minutes = ?,
          note = COALESCE(?, note), pending_note = NULL""")
        .params(id, date, m.status(), m.otHours(), m.checkIn(), m.checkOut(), worked, reason,
            m.status(), m.otHours(), m.checkIn(), m.checkOut(), worked, reason).update();
    store.changed();
    audit.log("attendance.set", staff.name(), date + " " + m + ", before " + before);
  }

  private static boolean changes(Object before, String after) {
    return before != null && !before.equals(after);
  }

  /** Skips people on a day off and months already finalised. */
  @PostMapping("/attendance/{date}/all-present")
  @Transactional
  void allPresent(Authentication auth, @PathVariable LocalDate date) {
    if (date.isAfter(LocalDate.now(clock))) throw bad("That date is in the future");
    int marked = 0;
    for (var s : scope.visible(auth, store.activeStaff())) {
      if (store.isFinal(s.id(), date) || store.dayOff(s, date) != null || store.mark(s.id(), date).get("status") != null) continue;
      store.db.sql("""
          INSERT INTO attendance (staff_id, work_date, status) VALUES (?, ?, 'P')
          ON DUPLICATE KEY UPDATE status = 'P', pending_note = NULL""")
          .params(s.id(), date).update();
      marked++;
    }
    store.changed();
    audit.log("attendance.all-present", date.toString(), marked + " marked");
  }

  @PostMapping("/checkins/{id}/{decision}")
  @Transactional
  void decide(Authentication auth, @PathVariable long id, @PathVariable String decision) {
    LocalDate today = LocalDate.now(clock);
    var staff = scope.staff(auth, id);
    // A night shift can still be waiting from yesterday.
    LocalDate date = store.mark(id, today).get("pending") == null ? today.minusDays(1) : today;
    editable(id, date);
    var mark = store.mark(id, date);
    if (mark.get("pending") == null) throw conflict("Nothing is waiting for approval");
    if (decision.equals("approve")) {
      String in = (String) mark.get("requestedAt");
      store.db.sql("UPDATE attendance SET status = ?, check_in = ?, pending_note = NULL WHERE staff_id = ? AND work_date = ?")
          .params(attendance.statusFor(staff, date, in, (String) mark.get("checkOut")), in, id, date).update();
    } else if (decision.equals("reject")) {
      store.db.sql("""
          UPDATE attendance SET pending_note = NULL, requested_at = NULL, check_out = NULL, worked_minutes = NULL
          WHERE staff_id = ? AND work_date = ?""")
          .params(id, date).update();
    } else {
      throw bad("Unknown decision");
    }
    notices.send(id, decision.equals("approve") ? "CHECKIN_APPROVED" : "CHECKIN_REJECTED", date.toString());
    store.changed();
    audit.log("checkin." + decision, staff.name(), date + " " + mark.get("pending"));
  }
}
