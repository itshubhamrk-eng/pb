package com.staffbook.payroll;

/** Payroll rules. Attendance codes: P present, L late, H half day, A absent, V paid leave. */
public final class Payroll {
  public record Days(int present, int late, int half, int absent, int leave, double otHours) {}

  public record Slip(int base, int overtime, int bonus, int fine, int deduction, int advance, int net, Days days,
      int workedMinutes) {}

  static Slip slip(boolean monthly, int rate, int balance, int installment, int lateFine, Days d) {
    return slip(monthly, rate, balance, installment, lateFine, d, 30);
  }

  static Slip slip(boolean monthly, int rate, int balance, int installment, int lateFine, Days d, int employedDays) {
    return slip(monthly, rate, balance, installment, lateFine, d, employedDays, 0, 0);
  }

  static Slip slip(boolean monthly, int rate, int balance, int installment, int lateFine, Days d, int employedDays,
      int bonus, int deductions) {
    return slip(monthly ? "monthly" : "daily", rate, balance, installment, lateFine, d, employedDays, bonus, deductions, 0);
  }

  /**
   * Monthly staff lose pay for absent and half days, and employedDays caps the month they join or leave.
   * Daily staff earn only for days worked. Hourly staff earn for the time between check-in and check-out,
   * so they get no separate overtime. Taken in this order, and never below zero: late fine, other
   * deductions, advance recovery.
   */
  static Slip slip(String type, int rate, int balance, int installment, int lateFine, Days d, int employedDays,
      int bonus, int deductions, int workedMinutes) {
    double base;
    int overtime = 0;
    if (type.equals("hourly")) {
      base = rate * workedMinutes / 60.0;
    } else {
      boolean monthly = type.equals("monthly");
      double dayRate = monthly ? rate / 30.0 : rate;
      base = monthly
          ? Math.max(0, dayRate * employedDays - dayRate * (d.absent() + d.half() * 0.5))
          : dayRate * (d.present() + d.late() + d.half() * 0.5);
      overtime = (int) Math.round(dayRate / 8 * d.otHours());
    }
    int gross = (int) Math.round(base) + overtime + bonus;
    int fine = Math.min(gross, d.late() * lateFine);
    int deduction = Math.min(gross - fine, deductions);
    int advance = Math.min(gross - fine - deduction, Math.min(installment, balance));
    return new Slip((int) Math.round(base), overtime, bonus, fine, deduction, advance, gross - fine - deduction - advance,
        d, workedMinutes);
  }

  /** Metres between two points. */
  public static long distance(double lat1, double lng1, double lat2, double lng2) {
    double h = Math.pow(Math.sin(Math.toRadians(lat2 - lat1) / 2), 2)
        + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
        * Math.pow(Math.sin(Math.toRadians(lng2 - lng1) / 2), 2);
    return Math.round(12742000 * Math.asin(Math.sqrt(h)));
  }
}
