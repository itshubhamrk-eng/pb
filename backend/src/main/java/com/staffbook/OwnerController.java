package com.staffbook;

import static com.staffbook.AuthController.bad;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api")
class OwnerController {
  record NewStaff(@NotBlank @Size(max = 40) String name, @NotBlank @Size(max = 30) String job,
      @Pattern(regexp = "monthly|daily") @NotNull String type, @Min(1) @Max(10_000_000) int rate) {}

  record Advance(@Min(1) @Max(10_000_000) int amount, @Min(1) @Max(10_000_000) int installment) {}

  record Mark(@Pattern(regexp = "[PLHAV]") String status, @DecimalMin("0") @DecimalMax("16") double otHours) {}

  record Rules(@Min(0) @Max(100_000) int lateFine, @Min(10) @Max(100_000) int radius) {}

  record Shop(@DecimalMin("-90") @DecimalMax("90") double lat, @DecimalMin("-180") @DecimalMax("180") double lng) {}

  private final Store store;
  private final PasswordEncoder encoder;
  private final ObjectMapper json;

  OwnerController(Store store, PasswordEncoder encoder, ObjectMapper json) {
    this.store = store;
    this.encoder = encoder;
    this.json = json;
  }

  /** Cached in Redis for a minute, and dropped whenever data changes. */
  @GetMapping(value = "/home", produces = "application/json")
  String home() {
    LocalDate today = LocalDate.now();
    String cached = store.redis.opsForValue().get(Store.HOME_CACHE);
    if (cached != null && cached.startsWith("{\"date\":\"" + today)) return cached;
    var staff = store.staff();
    var pending = new ArrayList<Map<String, Object>>();
    int present = 0, absent = 0, late = 0;
    for (var s : staff) {
      var mark = store.mark(s.id(), today);
      String status = (String) mark.get("status");
      if (status != null && "PLH".contains(status)) present++;
      if ("A".equals(status)) absent++;
      if ("L".equals(status)) late++;
      if (mark.get("pending") != null) pending.add(Map.of("id", s.id(), "name", s.name(), "note", mark.get("pending")));
    }
    var out = new LinkedHashMap<String, Object>();
    out.put("date", today.toString());
    out.put("present", present);
    out.put("absent", absent);
    out.put("late", late);
    out.put("toPay", slips(YearMonth.from(today)).stream().filter(r -> !(boolean) r.get("paid"))
        .mapToInt(r -> ((Payroll.Slip) r.get("slip")).net()).sum());
    out.put("advances", staff.stream().mapToInt(Store.Staff::advance).sum());
    out.put("pending", pending);
    out.put("staff", staff);
    String body = json.writeValueAsString(out);
    store.redis.opsForValue().set(Store.HOME_CACHE, body, Duration.ofMinutes(1));
    return body;
  }

  @PostMapping("/staff")
  Store.Staff add(@Valid @RequestBody NewStaff s) {
    var key = new GeneratedKeyHolder();
    store.db.sql("INSERT INTO staff (name, job, pay_type, rate) VALUES (?, ?, ?, ?)")
        .params(s.name().trim(), s.job().trim(), s.type(), s.rate()).update(key);
    store.changed();
    return store.staff(key.getKey().longValue());
  }

  @GetMapping("/staff/{id}")
  Map<String, Object> profile(@PathVariable long id) {
    var out = new LinkedHashMap<String, Object>();
    out.put("staff", store.staff(id));
    out.put("net", row(store.staff(id), YearMonth.now()).get("slip"));
    out.put("username", store.db.sql("SELECT username FROM users WHERE staff_id = ?").param(id)
        .query(String.class).optional().orElse(null));
    return out;
  }

  @DeleteMapping("/staff/{id}")
  void remove(@PathVariable long id) {
    store.db.sql("DELETE FROM staff WHERE id = ?").param(id).update();
    store.changed();
  }

  @PostMapping("/staff/{id}/advances")
  @Transactional
  void advance(@PathVariable long id, @Valid @RequestBody Advance a) {
    store.staff(id);
    store.db.sql("INSERT INTO advances (staff_id, amount, installment, given_on) VALUES (?, ?, ?, ?)")
        .params(id, a.amount(), a.installment(), LocalDate.now()).update();
    store.db.sql("UPDATE staff SET advance_balance = advance_balance + ?, installment = ? WHERE id = ?")
        .params(a.amount(), a.installment(), id).update();
    store.changed();
  }

  /** Creates the staff login, or replaces the one this person already has. */
  @PutMapping("/staff/{id}/login")
  @Transactional
  void staffLogin(@PathVariable long id, @RequestBody AuthController.Credentials c) {
    store.staff(id);
    c.check();
    int taken = store.db.sql("SELECT COUNT(*) FROM users WHERE username = ? AND (staff_id IS NULL OR staff_id <> ?)")
        .params(c.name(), id).query(Integer.class).single();
    if (taken > 0) throw bad("Username is taken");
    store.db.sql("DELETE FROM users WHERE staff_id = ?").param(id).update();
    store.db.sql("INSERT INTO users (username, password_hash, role, staff_id) VALUES (?, ?, 'STAFF', ?)")
        .params(c.name(), encoder.encode(c.password()), id).update();
  }

  @GetMapping("/attendance/{date}")
  List<Map<String, Object>> attendance(@PathVariable LocalDate date) {
    return store.staff().stream()
        .map(s -> Map.<String, Object>of("id", s.id(), "name", s.name(), "mark", store.mark(s.id(), date))).toList();
  }

  private void editable(long staffId, LocalDate date) {
    if (date.isAfter(LocalDate.now())) throw bad("That date is in the future");
    if (store.isPaid(staffId, date))
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Salary already paid for this month");
  }

  @PutMapping("/attendance/{date}/{id}")
  void mark(@PathVariable LocalDate date, @PathVariable long id, @Valid @RequestBody Mark m) {
    store.staff(id);
    editable(id, date);
    store.db.sql("""
        INSERT INTO attendance (staff_id, work_date, status, ot_hours) VALUES (?, ?, ?, ?)
        ON DUPLICATE KEY UPDATE status = ?, ot_hours = ?, pending_note = NULL""")
        .params(id, date, m.status(), m.otHours(), m.status(), m.otHours()).update();
    store.changed();
  }

  @PostMapping("/attendance/{date}/all-present")
  @Transactional
  void allPresent(@PathVariable LocalDate date) {
    if (date.isAfter(LocalDate.now())) throw bad("That date is in the future");
    for (var s : store.staff()) {
      if (store.isPaid(s.id(), date)) continue;
      store.db.sql("""
          INSERT INTO attendance (staff_id, work_date, status) VALUES (?, ?, 'P')
          ON DUPLICATE KEY UPDATE pending_note = IF(status IS NULL, NULL, pending_note), status = COALESCE(status, 'P')""")
          .params(s.id(), date).update();
    }
    store.changed();
  }

  @PostMapping("/checkins/{id}/{decision}")
  void decide(@PathVariable long id, @PathVariable String decision) {
    LocalDate today = LocalDate.now();
    editable(id, today);
    String change = switch (decision) {
      case "approve" -> "status = 'P', check_in = requested_at, pending_note = NULL";
      case "reject" -> "pending_note = NULL";
      default -> throw bad("Unknown decision");
    };
    store.db.sql("UPDATE attendance SET " + change + " WHERE staff_id = ? AND work_date = ? AND pending_note IS NOT NULL")
        .params(id, today).update();
    store.changed();
  }

  private Map<String, Object> row(Store.Staff s, YearMonth month) {
    var paid = store.db.sql("SELECT * FROM payslips WHERE staff_id = ? AND pay_month = ?").params(s.id(), month.toString())
        .query((r, i) -> new Payroll.Slip(r.getInt("base"), r.getInt("overtime"), r.getInt("fine"), r.getInt("advance"),
            r.getInt("net"), new Payroll.Days(r.getInt("present"), r.getInt("late"), r.getInt("half"), r.getInt("absent"),
                r.getInt("leave_days"), r.getDouble("ot_hours"))))
        .optional();
    var slip = paid.orElseGet(() -> Payroll.slip(s.type().equals("monthly"), s.rate(), s.advance(), s.installment(),
        store.settings().lateFine(), store.days(s.id(), month)));
    return Map.of("id", s.id(), "name", s.name(), "paid", paid.isPresent(), "advanceDue", s.advance(), "slip", slip);
  }

  private List<Map<String, Object>> slips(YearMonth month) {
    return store.staff().stream().map(s -> row(s, month)).toList();
  }

  @GetMapping("/payroll/{month}")
  List<Map<String, Object>> payroll(@PathVariable YearMonth month) {
    return slips(month);
  }

  @PostMapping("/payroll/{month}/pay")
  @Transactional
  void pay(@PathVariable YearMonth month) {
    if (month.isAfter(YearMonth.now())) throw bad("That month is in the future");
    store.db.sql("SELECT id FROM staff FOR UPDATE").query(Long.class).list(); // one pay run at a time
    for (var r : slips(month)) {
      if ((boolean) r.get("paid")) continue;
      var p = (Payroll.Slip) r.get("slip");
      var d = p.days();
      store.db.sql("""
          INSERT INTO payslips (staff_id, pay_month, base, overtime, fine, advance, net,
            present, late, half, absent, leave_days, ot_hours) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
          .params(r.get("id"), month.toString(), p.base(), p.overtime(), p.fine(), p.advance(), p.net(),
              d.present(), d.late(), d.half(), d.absent(), d.leave(), d.otHours()).update();
      store.db.sql("UPDATE staff SET advance_balance = advance_balance - ? WHERE id = ?")
          .params(p.advance(), r.get("id")).update();
    }
    store.changed();
  }

  @GetMapping("/settings")
  Store.Settings settings() {
    return store.settings();
  }

  @PutMapping("/settings")
  void rules(@Valid @RequestBody Rules r) {
    store.db.sql("UPDATE settings SET late_fine = ?, radius = ? WHERE id = 1").params(r.lateFine(), r.radius()).update();
    store.changed();
  }

  @PutMapping("/settings/shop")
  void shop(@Valid @RequestBody Shop s) {
    store.db.sql("UPDATE settings SET shop_lat = ?, shop_lng = ? WHERE id = 1").params(s.lat(), s.lng()).update();
  }
}
