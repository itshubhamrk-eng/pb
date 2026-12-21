package com.staffbook.payroll;

import static com.staffbook.common.Errors.bad;
import static com.staffbook.common.Errors.conflict;

import com.staffbook.common.Audit;
import com.staffbook.common.Store;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Clock;
import java.time.YearMonth;
import java.util.List;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/payroll")
class PayrollController {
  record NewAdjustment(long staffId, @NotNull @Pattern(regexp = "BONUS|DEDUCTION") String kind,
      @Min(1) @Max(10_000_000) int amount, @NotBlank @Size(max = 200) String reason) {}

  private final PayrollService payroll;
  private final Store store;
  private final Audit audit;
  private final Clock clock;

  PayrollController(PayrollService payroll, Store store, Audit audit, Clock clock) {
    this.payroll = payroll;
    this.store = store;
    this.audit = audit;
    this.clock = clock;
  }

  @GetMapping("/{month}")
  List<PayrollService.Row> list(@PathVariable YearMonth month) {
    return payroll.month(month);
  }

  private void unpaid(long staffId, YearMonth month) {
    store.lock(staffId);
    if (store.isPaid(staffId, month.atDay(1))) throw conflict("Salary already paid for this month");
  }

  @PostMapping("/{month}/adjustments")
  @Transactional
  void add(@PathVariable YearMonth month, @Valid @RequestBody NewAdjustment a) {
    var staff = store.staff(a.staffId());
    unpaid(a.staffId(), month);
    store.db.sql("INSERT INTO adjustment (staff_id, pay_month, kind, amount, reason) VALUES (?, ?, ?, ?, ?)")
        .params(a.staffId(), month.toString(), a.kind(), a.amount(), a.reason().trim()).update();
    store.changed();
    audit.log(a.kind().toLowerCase() + ".added", staff.name(), month + ", " + a.amount() + ", " + a.reason().trim());
  }

  @DeleteMapping("/adjustments/{id}")
  @Transactional
  void remove(@PathVariable long id) {
    var row = store.db.sql("SELECT staff_id, pay_month, kind, amount, reason FROM adjustment WHERE id = ?").param(id)
        .query().listOfRows().stream().findFirst().orElseThrow(() -> bad("That entry no longer exists"));
    long staffId = ((Number) row.get("staff_id")).longValue();
    unpaid(staffId, YearMonth.parse((String) row.get("pay_month")));
    store.db.sql("DELETE FROM adjustment WHERE id = ?").param(id).update();
    store.changed();
    audit.log("adjustment.removed", store.staff(staffId).name(), row);
  }

  @PostMapping("/{month}/pay")
  @Transactional
  void pay(@PathVariable YearMonth month) {
    if (month.isAfter(YearMonth.now(clock))) throw bad("That month is in the future");
    store.db.sql("SELECT id FROM staff FOR UPDATE").query(Long.class).list(); // one pay run at a time
    for (var r : payroll.month(month)) {
      if (r.paid()) continue;
      var p = r.slip();
      var d = p.days();
      store.db.sql("""
          INSERT INTO payslips (staff_id, pay_month, base, overtime, bonus, fine, deduction, advance, net,
            present, late, half, absent, leave_days, ot_hours) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
          .params(r.id(), month.toString(), p.base(), p.overtime(), p.bonus(), p.fine(), p.deduction(), p.advance(), p.net(),
              d.present(), d.late(), d.half(), d.absent(), d.leave(), d.otHours()).update();
      store.db.sql("UPDATE staff SET advance_balance = advance_balance - ? WHERE id = ?").params(p.advance(), r.id()).update();
      audit.log("salary.paid", r.name(), month + ", net " + p.net());
    }
    store.changed();
  }
}
