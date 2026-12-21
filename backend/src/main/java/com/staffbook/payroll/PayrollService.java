package com.staffbook.payroll;

import com.staffbook.common.Store;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class PayrollService {
  public record Adjustment(long id, String kind, int amount, String reason) {}

  public record Row(long id, String name, boolean paid, boolean active, int advanceDue, Payroll.Slip slip,
      List<Adjustment> adjustments) {}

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

  private List<Adjustment> adjustments(long staffId, YearMonth month) {
    return store.db.sql("SELECT id, kind, amount, reason FROM adjustment WHERE staff_id = ? AND pay_month = ? ORDER BY id")
        .params(staffId, month.toString()).query(Adjustment.class).list();
  }

  private static int total(List<Adjustment> list, String kind) {
    return list.stream().filter(a -> a.kind().equals(kind)).mapToInt(Adjustment::amount).sum();
  }

  /** s must carry the salary for that month, as Store.everyone(month) returns it. */
  private Row row(Store.Staff s, YearMonth month) {
    var list = adjustments(s.id(), month);
    var paid = store.db.sql("SELECT * FROM payslips WHERE staff_id = ? AND pay_month = ?").params(s.id(), month.toString())
        .query((r, i) -> new Payroll.Slip(r.getInt("base"), r.getInt("overtime"), r.getInt("bonus"), r.getInt("fine"),
            r.getInt("deduction"), r.getInt("advance"),
            r.getInt("net"), new Payroll.Days(r.getInt("present"), r.getInt("late"), r.getInt("half"), r.getInt("absent"),
                r.getInt("leave_days"), r.getDouble("ot_hours"))))
        .optional();
    var slip = paid.orElseGet(() -> Payroll.slip(s.type().equals("monthly"), s.rate(), s.advance(), s.installment(),
        store.settings().lateFine(), days(s.id(), month), employedDays(s.joiningDate(), s.exitDate(), month),
        total(list, "BONUS"), total(list, "DEDUCTION")));
    return new Row(s.id(), s.name(), paid.isPresent(), s.active(), s.advance(), slip, list);
  }

  public Row forStaff(long staffId, YearMonth month) {
    return row(store.everyone(month).stream().filter(s -> s.id() == staffId).findFirst().orElseThrow(), month);
  }

  /** Current staff, plus anyone who has left but still has a record in that month. */
  public List<Row> month(YearMonth month) {
    return store.everyone(month).stream().map(s -> row(s, month)).filter(r -> {
      var d = r.slip().days();
      return r.active() || r.paid() || !r.adjustments().isEmpty() || d.present() + d.late() + d.half() + d.absent() + d.leave() > 0;
    }).toList();
  }
}
