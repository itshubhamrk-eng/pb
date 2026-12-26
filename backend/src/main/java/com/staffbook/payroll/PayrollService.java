package com.staffbook.payroll;

import static com.staffbook.common.Errors.conflict;

import com.staffbook.common.Store;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;

@Service
public class PayrollService {
  public record Adjustment(long id, String kind, int amount, String reason) {}

  /** status is DRAFT until the month is finalised, then FINALISED, then PAID. */
  /** Numbers the reports and the payout file need. */
  public record Ids(String uan, String esiNumber, String bankAccount, String ifsc, String upi) {}

  public record Row(long id, String name, String type, int rate, String status, LocalDate paidOn, boolean active,
      int advanceDue, Payroll.Slip slip, List<Adjustment> adjustments, Ids ids) {}

  private record Saved(String status, LocalDate paidOn, Payroll.Slip slip) {}

  private final Store store;

  PayrollService(Store store) {
    this.store = store;
  }

  /** Hours count only on days marked present, late or half, so an unapproved check-in earns nothing. */
  private Payroll.Slip draft(Store.Staff s, YearMonth month, List<Adjustment> list) {
    return store.db.sql("""
        SELECT COALESCE(SUM(status = 'P'), 0), COALESCE(SUM(status = 'L'), 0), COALESCE(SUM(status = 'H'), 0),
               COALESCE(SUM(status = 'A'), 0), COALESCE(SUM(status = 'V'), 0), COALESCE(SUM(ot_hours), 0),
               COALESCE(SUM(CASE WHEN status IN ('P', 'L', 'H') THEN worked_minutes END), 0)
        FROM attendance WHERE tenant_id = :tenant AND staff_id = :staff AND work_date BETWEEN :from AND :to""")
        .param("staff", s.id()).param("from", month.atDay(1)).param("to", month.atEndOfMonth())
        .query((r, i) -> Payroll.slip(s.type(), s.rate(), s.advance(), s.installment(), store.settings().lateFine(),
            new Payroll.Days(r.getInt(1), r.getInt(2), r.getInt(3), r.getInt(4), r.getInt(5), r.getDouble(6)),
            employedDays(s.joiningDate(), s.exitDate(), month), total(list, "BONUS"), total(list, "DEDUCTION"), r.getInt(7), statutory(s)))
        .single();
  }

  private Payroll.Statutory statutory(Store.Staff s) {
    var rules = store.settings();
    return new Payroll.Statutory(s.pf() ? rules.pfRate() : 0, rules.pfCeiling(), s.esi() ? rules.esiRate() : 0,
        rules.esiEmployerRate(), rules.esiCeiling(), rules.ptAmount(), rules.ptAbove());
  }

  /** Days of the month the person was employed, counted as 30 for a whole month. */
  static int employedDays(LocalDate joined, LocalDate left, YearMonth month) {
    LocalDate from = joined != null && joined.isAfter(month.atDay(1)) ? joined : month.atDay(1);
    LocalDate to = left != null && left.isBefore(month.atEndOfMonth()) ? left : month.atEndOfMonth();
    if (from.equals(month.atDay(1)) && to.equals(month.atEndOfMonth())) return 30;
    return (int) Math.max(0, Math.min(30, ChronoUnit.DAYS.between(from, to) + 1));
  }

  private List<Adjustment> adjustments(long staffId, YearMonth month) {
    return store.db.sql("""
        SELECT id, kind, amount, reason FROM adjustment
        WHERE tenant_id = :tenant AND staff_id = :staff AND pay_month = :month ORDER BY id""")
        .param("staff", staffId).param("month", month.toString()).query(Adjustment.class).list();
  }

  private static int total(List<Adjustment> list, String kind) {
    return list.stream().filter(a -> a.kind().equals(kind)).mapToInt(Adjustment::amount).sum();
  }

  /** s must carry the salary for that month, as Store.everyone(month) returns it. */
  private Row row(Store.Staff s, YearMonth month) {
    var list = adjustments(s.id(), month);
    var saved = store.db.sql("SELECT * FROM payslips WHERE tenant_id = :tenant AND staff_id = :staff AND pay_month = :month")
        .param("staff", s.id()).param("month", month.toString())
        .query((r, i) -> new Saved(r.getString("status"), r.getObject("paid_on", LocalDate.class),
            new Payroll.Slip(r.getInt("base"), r.getInt("overtime"), r.getInt("bonus"), r.getInt("fine"),
                r.getInt("deduction"), r.getInt("advance"), r.getInt("net"),
                new Payroll.Days(r.getInt("present"), r.getInt("late"), r.getInt("half"), r.getInt("absent"),
                    r.getInt("leave_days"), r.getDouble("ot_hours")),
                r.getInt("worked_minutes"), r.getInt("pf"), r.getInt("esi"), r.getInt("pt"), r.getInt("employer_pf"),
                r.getInt("employer_esi"))))
        .optional().orElseGet(() -> new Saved("DRAFT", null, draft(s, month, list)));
    return new Row(s.id(), s.name(), s.type(), s.rate(), saved.status(), saved.paidOn(), s.active(), s.advance(),
        saved.slip(), list, new Ids(s.uan(), s.esiNumber(), s.bankAccount(), s.ifsc(), s.upi()));
  }

  public Row forStaff(long staffId, YearMonth month) {
    return row(store.everyone(month).stream().filter(s -> s.id() == staffId).findFirst().orElseThrow(), month);
  }

  /** Current staff, plus anyone who has left but still has a record in that month. */
  public List<Row> month(YearMonth month) {
    return store.everyone(month).stream().map(s -> row(s, month)).filter(r -> {
      var d = r.slip().days();
      return r.active() || !r.status().equals("DRAFT") || !r.adjustments().isEmpty()
          || d.present() + d.late() + d.half() + d.absent() + d.leave() > 0;
    }).toList();
  }

  private static String rupees(int amount) {
    return (amount < 0 ? "- " : "") + "Rs. " + NumberFormat.getIntegerInstance(Locale.forLanguageTag("en-IN")).format(Math.abs(amount));
  }

  private static String line(String label, int amount) {
    return String.format("%-30s %16s", label, rupees(amount));
  }

  /** A draft has no payslip. Staff get theirs only once it is paid. */
  public ResponseEntity<byte[]> payslipPdf(long staffId, YearMonth month, boolean paidOnly) {
    var staff = store.staff(staffId);
    var r = forStaff(staffId, month);
    if (paidOnly ? !r.status().equals("PAID") : r.status().equals("DRAFT")) throw conflict("This payslip is not ready yet");
    var p = r.slip();
    var d = p.days();
    var lines = new ArrayList<String>();
    lines.add("# Payslip: " + month.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)));
    lines.add(r.status().equals("PAID") ? "Paid" + (r.paidOn() == null ? "" : " on " + r.paidOn()) : "Finalised, not paid yet");
    lines.add("");
    lines.add("Employee: " + r.name());
    lines.add("Job: " + staff.job());
    lines.add("Pay: " + rupees(r.rate()) + " " + r.type());
    lines.add("");
    lines.add(String.format("Present %d   Late %d   Half day %d   Absent %d   Leave %d",
        d.present(), d.late(), d.half(), d.absent(), d.leave()));
    if (r.type().equals("hourly")) lines.add("Hours worked: " + p.workedMinutes() / 60 + "h " + p.workedMinutes() % 60 + "m");
    else if (d.otHours() > 0) lines.add("Overtime hours: " + d.otHours());
    lines.add("");
    lines.add(line("Base pay", p.base()));
    lines.add(line("Overtime", p.overtime()));
    lines.add(line("Bonus", p.bonus()));
    for (var a : r.adjustments()) if (a.kind().equals("BONUS")) lines.add("    " + a.reason() + ": " + rupees(a.amount()));
    lines.add(line("Late fine", -p.fine()));
    if (p.pf() > 0) lines.add(line("Provident fund", -p.pf()));
    if (p.esi() > 0) lines.add(line("ESI", -p.esi()));
    if (p.pt() > 0) lines.add(line("Professional tax", -p.pt()));
    lines.add(line("Deductions", -p.deduction()));
    for (var a : r.adjustments()) if (a.kind().equals("DEDUCTION")) lines.add("    " + a.reason() + ": " + rupees(a.amount()));
    lines.add(line("Advance recovery", -p.advance()));
    lines.add("-".repeat(47));
    lines.add(line("Net pay", p.net()));
    return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"payslip-" + month + ".pdf\"")
        .body(Pdf.of(lines));
  }
}
