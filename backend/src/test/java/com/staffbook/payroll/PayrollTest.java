package com.staffbook.payroll;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDate;
import java.time.YearMonth;
import org.junit.jupiter.api.Test;

class PayrollTest {
  @Test
  void monthly() {
    var s = Payroll.slip(true, 18000, 0, 0, 50, new Payroll.Days(1, 1, 1, 1, 0, 8));
    assertEquals(17100, s.base());
    assertEquals(600, s.overtime());
    assertEquals(17650, s.net());
  }

  @Test
  void dailyPaidOnlyForDaysWorked() {
    assertEquals(750, Payroll.slip(false, 500, 0, 0, 50, new Payroll.Days(1, 0, 1, 1, 1, 0)).net());
  }

  @Test
  void advanceNeverExceedsInstallmentBalanceOrPay() {
    var one = new Payroll.Days(1, 0, 0, 0, 0, 0);
    assertEquals(0, Payroll.slip(false, 500, 5000, 1000, 50, one).net());
    assertEquals(300, Payroll.slip(false, 500, 200, 1000, 50, one).net());
  }

  @Test
  void distanceInMetres() {
    assertEquals(111, Payroll.distance(0, 0, 0.001, 0), 1);
  }

  @Test
  void joiningOrLeavingMidMonthLimitsMonthlyPay() {
    var month = YearMonth.of(2026, 12);
    assertEquals(30, PayrollService.employedDays(null, null, month));
    assertEquals(17, PayrollService.employedDays(LocalDate.of(2026, 12, 15), null, month));
    assertEquals(10, PayrollService.employedDays(null, LocalDate.of(2026, 12, 10), month));
    assertEquals(0, PayrollService.employedDays(LocalDate.of(2027, 1, 1), null, month));
    var none = new Payroll.Days(0, 0, 0, 0, 0, 0);
    assertEquals(6000, Payroll.slip(true, 18000, 0, 0, 50, none, 10).net());
  }

  @Test
  void bonusAddsAndDeductionsNeverGoBelowZero() {
    var one = new Payroll.Days(1, 0, 0, 0, 0, 0);
    var s = Payroll.slip(false, 500, 1000, 100, 0, one, 30, 300, 200);
    assertEquals(500, s.net());
    assertEquals(100, s.advance());
    var capped = Payroll.slip(false, 500, 1000, 100, 0, one, 30, 0, 900);
    assertEquals(500, capped.deduction());
    assertEquals(0, capped.advance());
    assertEquals(0, capped.net());
  }

  @Test
  void hourlyPaysForRecordedTimeOnly() {
    var s = Payroll.slip("hourly", 100, 0, 0, 50, new Payroll.Days(3, 1, 0, 2, 0, 5), 30, 0, 0, 450);
    assertEquals(750, s.base());
    assertEquals(0, s.overtime());
    assertEquals(700, s.net());
  }

  @Test
  void pfEsiAndProfessionalTax() {
    var rules = new Payroll.Statutory(12, 15000, 0.75, 3.25, 21000, 200, 10000);
    var s = Payroll.slip("monthly", 15000, 0, 0, 50, new Payroll.Days(26, 0, 0, 0, 0, 0), 30, 0, 0, 0, rules);
    assertEquals(1800, s.pf());
    assertEquals(113, s.esi(), "112.50 is rounded up");
    assertEquals(200, s.pt());
    assertEquals(12887, s.net());
    assertEquals(1800, s.employerPf());
    assertEquals(488, s.employerEsi());

    var high = Payroll.slip("monthly", 25000, 0, 0, 50, new Payroll.Days(26, 0, 0, 0, 0, 0), 30, 0, 0, 0, rules);
    assertEquals(1800, high.pf(), "PF stops at the ceiling");
    assertEquals(0, high.esi(), "no ESI above the ceiling");
    assertEquals(0, high.employerEsi());

    var exact = Payroll.slip("monthly", 20000, 0, 0, 50, new Payroll.Days(26, 0, 0, 0, 0, 0), 30, 0, 0, 0, rules);
    assertEquals(150, exact.esi());
  }
}
