package com.staffbook.payroll;

import static com.staffbook.common.Errors.bad;
import static com.staffbook.common.Errors.conflict;
import static com.staffbook.common.Errors.missing;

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
    store.db.sql("""
        INSERT INTO adjustment (tenant_id, staff_id, pay_month, kind, amount, reason)
        VALUES (:tenant, :staff, :month, :kind, :amount, :reason)""")
        .param("staff", a.staffId()).param("month", month.toString()).param("kind", a.kind())
        .param("amount", a.amount()).param("reason", a.reason().trim()).update();
    store.changed();
    audit.log(a.kind().toLowerCase() + ".added", staff.name(), month + ", " + a.amount() + ", " + a.reason().trim());
  }

  @DeleteMapping("/adjustments/{id}")
  @Transactional
  void remove(@PathVariable long id) {
    var row = store.db.sql("SELECT staff_id, pay_month, kind, amount, reason FROM adjustment WHERE tenant_id = :tenant AND id = :id")
        .param("id", id).query().listOfRows().stream().findFirst().orElseThrow(() -> missing("That entry no longer exists"));
    long staffId = ((Number) row.get("staff_id")).longValue();
    draft(staffId, YearMonth.parse((String) row.get("pay_month")));
    store.db.sql("DELETE FROM adjustment WHERE tenant_id = :tenant AND id = :id").param("id", id).update();
    store.changed();
    audit.log("adjustment.removed", store.staff(staffId).name(), row);
  }

  /** One pay-run step at a time. */
  private void lockAll() {
    store.db.sql("SELECT id FROM staff WHERE tenant_id = :tenant FOR UPDATE").query(Long.class).list();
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
          INSERT INTO payslips (tenant_id, staff_id, pay_month, status, base, overtime, bonus, fine, deduction, advance, net,
            present, late, half, absent, leave_days, ot_hours, worked_minutes, pf, esi, pt, employer_pf, employer_esi)
          VALUES (:tenant, :staff, :month, 'FINALISED', :base, :overtime, :bonus, :fine, :deduction, :advance, :net,
            :present, :late, :half, :absent, :leave, :otHours, :workedMinutes, :pf, :esi, :pt, :employerPf, :employerEsi)""")
          .param("staff", r.id()).param("month", month.toString()).param("base", p.base()).param("overtime", p.overtime())
          .param("bonus", p.bonus()).param("fine", p.fine()).param("deduction", p.deduction())
          .param("advance", p.advance()).param("net", p.net()).param("present", d.present()).param("late", d.late())
          .param("half", d.half()).param("absent", d.absent()).param("leave", d.leave()).param("otHours", d.otHours())
          .param("workedMinutes", p.workedMinutes()).param("pf", p.pf()).param("esi", p.esi()).param("pt", p.pt())
          .param("employerPf", p.employerPf()).param("employerEsi", p.employerEsi()).update();
      store.db.sql("UPDATE staff SET advance_balance = advance_balance - :advance WHERE tenant_id = :tenant AND id = :id")
          .param("advance", p.advance()).param("id", r.id()).update();
      audit.log("salary.finalised", r.name(), month + ", net " + p.net());
    }
    store.changed();
  }

  /** Back to draft, with the advance recovery returned. Paid salaries stay as they are. */
  @PostMapping("/{month}/reopen")
  @Transactional
  void reopen(@PathVariable YearMonth month) {
    lockAll();
    var rows = store.db.sql("""
        SELECT staff_id, advance FROM payslips
        WHERE tenant_id = :tenant AND pay_month = :month AND status = 'FINALISED'""").param("month", month.toString())
        .query().listOfRows();
    if (rows.isEmpty()) throw conflict("Nothing to reopen. Paid salaries stay locked.");
    for (var row : rows) {
      store.db.sql("UPDATE staff SET advance_balance = advance_balance + :advance WHERE tenant_id = :tenant AND id = :id")
          .param("advance", row.get("advance")).param("id", row.get("staff_id")).update();
    }
    store.db.sql("DELETE FROM payslips WHERE tenant_id = :tenant AND pay_month = :month AND status = 'FINALISED'")
        .param("month", month.toString()).update();
    store.changed();
    audit.log("salary.reopened", month.toString(), rows.size() + " payslips back to draft");
  }

  /** Records that the finalised salaries were handed over. No money is sent. */
  @PostMapping("/{month}/pay")
  @Transactional
  void pay(@PathVariable YearMonth month) {
    lockAll();
    var people = store.db.sql("""
        SELECT staff_id FROM payslips WHERE tenant_id = :tenant AND pay_month = :month AND status = 'FINALISED'""")
        .param("month", month.toString()).query(Long.class).list();
    int paid = store.db.sql("""
        UPDATE payslips SET status = 'PAID', paid_on = :today
        WHERE tenant_id = :tenant AND pay_month = :month AND status = 'FINALISED'""")
        .param("today", LocalDate.now(clock)).param("month", month.toString()).update();
    if (paid == 0) throw conflict("Finalise the month first");
    for (long id : people) notices.send(id, "SALARY_PAID", month.toString());
    store.changed();
    audit.log("salary.paid", month.toString(), paid + " payslips");
  }
}
