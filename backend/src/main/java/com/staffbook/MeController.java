package com.staffbook;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** What a staff member can see and do: only their own records. */
@RestController
@RequestMapping("/api/me")
class MeController {
  record Location(Double lat, Double lng) {}

  private final Store store;

  MeController(Store store) {
    this.store = store;
  }

  private long staffId(Authentication auth) {
    // Read from the database each time, so a removed or replaced login stops working at once.
    return store.db.sql("SELECT staff_id FROM users WHERE username = ? AND role = 'STAFF'").param(auth.getName())
        .query(Long.class).optional().orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Log in again"));
  }

  @GetMapping
  Map<String, Object> me(Authentication auth) {
    long id = staffId(auth);
    var slips = store.db.sql("SELECT pay_month AS month, net FROM payslips WHERE staff_id = ? ORDER BY pay_month DESC")
        .param(id).query().listOfRows();
    return Map.of("name", store.staff(id).name(), "today", store.mark(id, LocalDate.now()), "slips", slips);
  }

  /** Time and distance are worked out here, not taken from the phone. */
  @PostMapping("/checkin")
  @Transactional
  Map<String, Object> checkIn(Authentication auth, @RequestBody Location here) {
    long id = staffId(auth);
    LocalDate today = LocalDate.now();
    var mark = store.mark(id, today);
    if (mark.get("status") != null || mark.get("pending") != null || store.isPaid(id, today))
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Attendance for today is already recorded");
    var shop = store.settings();
    String at = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"));
    Long away = here.lat() == null || here.lng() == null || shop.shopLat() == null ? null
        : Payroll.distance(here.lat(), here.lng(), shop.shopLat(), shop.shopLng());
    boolean near = away != null && away <= shop.radius();
    String note = near ? null : at + (away == null ? ", location not verified" : ", " + away + " m from shop");
    store.db.sql("""
        INSERT INTO attendance (staff_id, work_date, status, check_in, requested_at, pending_note) VALUES (?, ?, ?, ?, ?, ?)
        ON DUPLICATE KEY UPDATE status = ?, check_in = ?, requested_at = ?, pending_note = ?""")
        .params(id, today, near ? "P" : null, near ? at : null, at, note, near ? "P" : null, near ? at : null, at, note)
        .update();
    store.changed();
    return me(auth);
  }
}
