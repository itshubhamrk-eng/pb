package com.staffbook.payroll;

import static com.staffbook.common.Errors.bad;
import static com.staffbook.common.Errors.conflict;

import com.staffbook.common.Audit;
import com.staffbook.common.Notices;
import com.staffbook.common.Store;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** A month goes: draft (figures follow attendance), finalised (frozen, can be reopened), paid (locked for good). */
@RestController
@RequestMapping("/api/payroll")
class PayrollController {
  record NewAdjustment(long staffId, @NotNull @Pattern(regexp = "BONUS|DEDUCTION") String kind,
      @Min(1) @Max(10_000_000) int amount, @NotBlank @Size(max = 200) String reason) {}

  private final PayrollService payroll;
  private final Store store;
  private final Audit audit;
  private final Notices notices;
  private final Clock clock;

  PayrollController(PayrollService payroll, Store store, Audit audit, Notices notices, Clock clock) {
    this.notices = notices;
    this.payroll = payroll;
    this.store = store;
    this.audit = audit;
    this.clock = clock;
  }

  @GetMapping("/{month}")
  List<PayrollService.Row> list(@PathVariable YearMonth month) {
    return payroll.month(month);
  }

  @GetMapping("/{month}/payslips/{staffId}")
  ResponseEntity<byte[]> payslip(@PathVariable YearMonth month, @PathVariable long staffId) {
    return payroll.payslipPdf(staffId, month, false);
  }

  private void draft(long staffId, YearMonth month) {
    store.lock(staffId);
    if (store.isFinal(staffId, month.atDay(1))) throw conflict("Salary for this month is finalised");
  }

  @PostMapping("/{month}/adjustments")
  @Transactional
  void add(@PathVariable YearMonth month, @Valid @RequestBody NewAdjustment a) {
    var staff = store.staff(a.staffId());
    draft(a.staffId(), month);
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
    draft(staffId, YearMonth.parse((String) row.get("pay_month")));
    store.db.sql("DELETE FROM adjustment WHERE id = ?").param(id).update();
    store.changed();
    audit.log("adjustment.removed", store.staff(staffId).name(), row);
  }

  /** One pay-run step at a time. */
  private void lockAll() {
    store.db.sql("SELECT id FROM staff FOR UPDATE").query(Long.class).list();
  }

  /** Freezes every draft in the month and takes the advance recovery off the balances. */
  @PostMapping("/{month}/finalise")
  @Transactional
  void finalise(@PathVariable YearMonth month) {
    if (month.isAfter(YearMonth.now(clock))) throw bad("That month is in the future");
    lockAll();
    for (var r : payroll.month(month)) {
      if (!r.status().equals("DRAFT")) continue;
      var p = r.slip();
      var d = p.days();
      store.db.sql("""
          INSERT INTO payslips (staff_id, pay_month, status, base, overtime, bonus, fine, deduction, advance, net,
            present, late, half, absent, leave_days, ot_hours, worked_minutes, pf, esi, pt, employer_pf, employer_esi)
          VALUES (?, ?, 'FINALISED', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
          .params(r.id(), month.toString(), p.base(), p.overtime(), p.bonus(), p.fine(), p.deduction(), p.advance(), p.net(),
              d.present(), d.late(), d.half(), d.absent(), d.leave(), d.otHours(), p.workedMinutes(), p.pf(), p.esi(), p.pt(),
              p.employerPf(), p.employerEsi()).update();
      store.db.sql("UPDATE staff SET advance_balance = advance_balance - ? WHERE id = ?").params(p.advance(), r.id()).update();
      audit.log("salary.finalised", r.name(), month + ", net " + p.net());
    }
    store.changed();
  }

  /** Back to draft, with the advance recovery returned. Paid salaries stay as they are. */
  @PostMapping("/{month}/reopen")
  @Transactional
  void reopen(@PathVariable YearMonth month) {
    lockAll();
    var rows = store.db.sql("SELECT staff_id, advance FROM payslips WHERE pay_month = ? AND status = 'FINALISED'")
        .param(month.toString()).query().listOfRows();
    if (rows.isEmpty()) throw conflict("Nothing to reopen. Paid salaries stay locked.");
    for (var row : rows) {
      store.db.sql("UPDATE staff SET advance_balance = advance_balance + ? WHERE id = ?")
          .params(row.get("advance"), row.get("staff_id")).update();
    }
    store.db.sql("DELETE FROM payslips WHERE pay_month = ? AND status = 'FINALISED'").param(month.toString()).update();
    store.changed();
    audit.log("salary.reopened", month.toString(), rows.size() + " payslips back to draft");
  }

  /** Records that the finalised salaries were handed over. No money is sent. */
  @PostMapping("/{month}/pay")
  @Transactional
  void pay(@PathVariable YearMonth month) {
    lockAll();
    var people = store.db.sql("SELECT staff_id FROM payslips WHERE pay_month = ? AND status = 'FINALISED'")
        .param(month.toString()).query(Long.class).list();
    int paid = store.db.sql("UPDATE payslips SET status = 'PAID', paid_on = ? WHERE pay_month = ? AND status = 'FINALISED'")
        .params(LocalDate.now(clock), month.toString()).update();
    if (paid == 0) throw conflict("Finalise the month first");
    for (long id : people) notices.send(id, "SALARY_PAID", month.toString());
    store.changed();
    audit.log("salary.paid", month.toString(), paid + " payslips");
  }
}
