package com.staffbook.employee;

import static com.staffbook.common.Errors.bad;

import com.staffbook.common.Audit;
import com.staffbook.common.Store;
import com.staffbook.identity.AuthController;
import com.staffbook.payroll.PayrollService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/staff")
class EmployeeController {
  private static final String PHONE = "[0-9+ -]{0,20}";

  record Details(@NotBlank @Size(max = 40) String name, @NotBlank @Size(max = 30) String job,
      @Pattern(regexp = PHONE) String phone, @Size(max = 200) String address, LocalDate joiningDate,
      @Size(max = 40) String emergencyName, @Pattern(regexp = PHONE) String emergencyPhone, Long shiftId) {}

  record Pay(@Pattern(regexp = "monthly|daily") @NotNull String type, @Min(1) @Max(10_000_000) int rate) {}

  record NewStaff(@Valid @NotNull Details details, @Valid @NotNull Pay pay) {}

  record Advance(@Min(1) @Max(10_000_000) int amount, @Min(1) @Max(10_000_000) int installment) {}

  record Exit(LocalDate exitDate) {}

  private final Store store;
  private final PayrollService payroll;
  private final PasswordEncoder encoder;
  private final Audit audit;
  private final Clock clock;

  EmployeeController(Store store, PayrollService payroll, PasswordEncoder encoder, Audit audit, Clock clock) {
    this.store = store;
    this.payroll = payroll;
    this.encoder = encoder;
    this.audit = audit;
    this.clock = clock;
  }

  private static String text(String value) {
    return value == null ? "" : value.trim();
  }

  private void save(long id, Details d) {
    if (d.shiftId() != null && store.shifts().stream().noneMatch(s -> s.id() == d.shiftId())) throw bad("Unknown shift");
    store.db.sql("""
        UPDATE staff SET name = ?, job = ?, phone = ?, address = ?, joining_date = ?, emergency_name = ?,
          emergency_phone = ?, shift_id = ? WHERE id = ?""")
        .params(d.name().trim(), d.job().trim(), text(d.phone()), text(d.address()), d.joiningDate(),
            text(d.emergencyName()), text(d.emergencyPhone()), d.shiftId(), id).update();
    store.changed();
  }

  @PostMapping
  @Transactional
  Store.Staff add(@Valid @RequestBody NewStaff s) {
    var key = new GeneratedKeyHolder();
    store.db.sql("INSERT INTO staff (name, job, pay_type, rate) VALUES (?, ?, ?, ?)")
        .params(s.details().name().trim(), s.details().job().trim(), s.pay().type(), s.pay().rate()).update(key);
    long id = key.getKey().longValue();
    save(id, s.details());
    audit.log("staff.added", s.details().name(), s.pay().type() + " " + s.pay().rate());
    return store.staff(id);
  }

  /** Pay is not changed here: salary revisions come with their own start date. */
  @PutMapping("/{id}")
  @Transactional
  Store.Staff edit(@PathVariable long id, @Valid @RequestBody Details d) {
    var before = store.staff(id);
    save(id, d);
    audit.log("staff.edited", before.name(), "before: " + before);
    return store.staff(id);
  }

  @GetMapping("/{id}")
  Map<String, Object> profile(@PathVariable long id) {
    var staff = store.staff(id);
    var out = new LinkedHashMap<String, Object>();
    out.put("staff", staff);
    out.put("net", payroll.row(staff, YearMonth.now(clock)).slip());
    out.put("username", store.db.sql("SELECT username FROM users WHERE staff_id = ?").param(id)
        .query(String.class).optional().orElse(null));
    return out;
  }

  /** People who leave are kept, with their history. Their login is removed. */
  @PostMapping("/{id}/deactivate")
  @Transactional
  void deactivate(@PathVariable long id, @RequestBody Exit exit) {
    var staff = store.staff(id);
    LocalDate day = exit.exitDate() == null ? LocalDate.now(clock) : exit.exitDate();
    if (day.isAfter(LocalDate.now(clock))) throw bad("Exit date is in the future");
    if (staff.joiningDate() != null && day.isBefore(staff.joiningDate())) throw bad("Exit date is before joining date");
    store.db.sql("UPDATE staff SET active = FALSE, exit_date = ? WHERE id = ?").params(day, id).update();
    store.db.sql("DELETE FROM users WHERE staff_id = ?").param(id).update();
    store.changed();
    audit.log("staff.deactivated", staff.name(), "exit date " + day);
  }

  @PostMapping("/{id}/activate")
  @Transactional
  void activate(@PathVariable long id) {
    var staff = store.staff(id);
    store.db.sql("UPDATE staff SET active = TRUE, exit_date = NULL WHERE id = ?").param(id).update();
    store.changed();
    audit.log("staff.activated", staff.name(), "was out since " + staff.exitDate());
  }

  @PostMapping("/{id}/advances")
  @Transactional
  void advance(@PathVariable long id, @Valid @RequestBody Advance a) {
    var staff = store.staff(id);
    if (!staff.active()) throw bad("This person has left");
    store.db.sql("INSERT INTO advances (staff_id, amount, installment, given_on) VALUES (?, ?, ?, ?)")
        .params(id, a.amount(), a.installment(), LocalDate.now(clock)).update();
    store.db.sql("UPDATE staff SET advance_balance = advance_balance + ?, installment = ? WHERE id = ?")
        .params(a.amount(), a.installment(), id).update();
    store.changed();
    audit.log("advance.given", staff.name(), a.amount() + ", recover " + a.installment() + " a month");
  }

  /** Creates the staff login, or replaces the one this person already has. */
  @PutMapping("/{id}/login")
  @Transactional
  void login(@PathVariable long id, @RequestBody AuthController.Credentials c) {
    var staff = store.staff(id);
    if (!staff.active()) throw bad("This person has left");
    c.check();
    int taken = store.db.sql("SELECT COUNT(*) FROM users WHERE username = ? AND (staff_id IS NULL OR staff_id <> ?)")
        .params(c.name(), id).query(Integer.class).single();
    if (taken > 0) throw bad("Username is taken");
    store.db.sql("DELETE FROM users WHERE staff_id = ?").param(id).update();
    store.db.sql("INSERT INTO users (username, password_hash, role, staff_id) VALUES (?, ?, 'STAFF', ?)")
        .params(c.name(), encoder.encode(c.password()), id).update();
    audit.log("login.set", staff.name(), "username " + c.name());
  }
}
