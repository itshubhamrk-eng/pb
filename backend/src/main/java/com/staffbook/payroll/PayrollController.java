package com.staffbook.payroll;

import static com.staffbook.common.Errors.bad;

import com.staffbook.common.Audit;
import com.staffbook.common.Store;
import java.time.Clock;
import java.time.YearMonth;
import java.util.List;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/payroll")
class PayrollController {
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
          INSERT INTO payslips (staff_id, pay_month, base, overtime, fine, advance, net,
            present, late, half, absent, leave_days, ot_hours) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
          .params(r.id(), month.toString(), p.base(), p.overtime(), p.fine(), p.advance(), p.net(),
              d.present(), d.late(), d.half(), d.absent(), d.leave(), d.otHours()).update();
      store.db.sql("UPDATE staff SET advance_balance = advance_balance - ? WHERE id = ?").params(p.advance(), r.id()).update();
      audit.log("salary.paid", r.name(), month + ", net " + p.net());
    }
    store.changed();
  }
}
