package com.staffbook.payroll;

import com.staffbook.common.Store;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class PayrollService {
  public record Row(long id, String name, boolean paid, boolean active, int advanceDue, Payroll.Slip slip) {}

  private final Store store;

  PayrollService(Store store) {
    this.store = store;
  }

  private Payroll.Days days(long staffId, YearMonth month) {
    return store.db.sql("""
        SELECT COALESCE(SUM(status = 'P'), 0), COALESCE(SUM(status = 'L'), 0), COALESCE(SUM(status = 'H'), 0),
               COALESCE(SUM(status = 'A'), 0), COALESCE(SUM(status = 'V'), 0), COALESCE(SUM(ot_hours), 0)
        FROM attendance WHERE staff_id = ? AND work_date BETWEEN ? AND ?""")
        .params(staffId, month.atDay(1), month.atEndOfMonth())
        .query((r, i) -> new Payroll.Days(r.getInt(1), r.getInt(2), r.getInt(3), r.getInt(4), r.getInt(5), r.getDouble(6)))
        .single();
  }

  /** Days of the month the person was employed, counted as 30 for a whole month. */
  static int employedDays(LocalDate joined, LocalDate left, YearMonth month) {
    LocalDate from = joined != null && joined.isAfter(month.atDay(1)) ? joined : month.atDay(1);
    LocalDate to = left != null && left.isBefore(month.atEndOfMonth()) ? left : month.atEndOfMonth();
    if (from.equals(month.atDay(1)) && to.equals(month.atEndOfMonth())) return 30;
    return (int) Math.max(0, Math.min(30, ChronoUnit.DAYS.between(from, to) + 1));
  }

  public Row row(Store.Staff s, YearMonth month) {
    var paid = store.db.sql("SELECT * FROM payslips WHERE staff_id = ? AND pay_month = ?").params(s.id(), month.toString())
        .query((r, i) -> new Payroll.Slip(r.getInt("base"), r.getInt("overtime"), r.getInt("fine"), r.getInt("advance"),
            r.getInt("net"), new Payroll.Days(r.getInt("present"), r.getInt("late"), r.getInt("half"), r.getInt("absent"),
                r.getInt("leave_days"), r.getDouble("ot_hours"))))
        .optional();
    var slip = paid.orElseGet(() -> Payroll.slip(s.type().equals("monthly"), s.rate(), s.advance(), s.installment(),
        store.settings().lateFine(), days(s.id(), month), employedDays(s.joiningDate(), s.exitDate(), month)));
    return new Row(s.id(), s.name(), paid.isPresent(), s.active(), s.advance(), slip);
  }

  /** Current staff, plus anyone who has left but still has a record in that month. */
  public List<Row> month(YearMonth month) {
    return store.everyone().stream().map(s -> row(s, month)).filter(r -> {
      var d = r.slip().days();
      return r.active() || r.paid() || d.present() + d.late() + d.half() + d.absent() + d.leave() > 0;
    }).toList();
  }
}
