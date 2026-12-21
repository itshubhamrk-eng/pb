package com.staffbook;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
}
