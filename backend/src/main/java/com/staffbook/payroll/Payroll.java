package com.staffbook.payroll;

/** Payroll rules. Attendance codes: P present, L late, H half day, A absent, V paid leave. */
public final class Payroll {
  public record Days(int present, int late, int half, int absent, int leave, double otHours) {}

  /** pf, esi and pt are taken from the employee; employerPf and employerEsi are the employer's own cost. */
  public record Slip(int base, int overtime, int bonus, int fine, int deduction, int advance, int net, Days days,
      int workedMinutes, int pf, int esi, int pt, int employerPf, int employerEsi) {}

  /**
   * What applies to one person. Rates are percentages; a rate of 0 means it does not apply to them.
   * PF is on base pay up to pfCeiling. ESI is on gross pay, only in months where gross is within esiCeiling.
   * Professional tax is a fixed amount in months where gross is above ptAbove.
   */
  public record Statutory(double pfRate, int pfCeiling, double esiRate, double esiEmployerRate, int esiCeiling, int pt,
      int ptAbove) {
    public static final Statutory NONE = new Statutory(0, 0, 0, 0, 0, 0, 0);
  }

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

  static Slip slip(String type, int rate, int balance, int installment, int lateFine, Days d, int employedDays,
      int bonus, int deductions, int workedMinutes) {
    return slip(type, rate, balance, installment, lateFine, d, employedDays, bonus, deductions, workedMinutes, Statutory.NONE);
  }

  /** percent of amount, in whole rupees. Whole-number arithmetic, so 0.75% of 20,000 is exactly 150. */
  private static int share(double percent, int amount, boolean roundUp) {
    long hundredths = Math.round(percent * 100);
    return (int) ((hundredths * amount + (roundUp ? 9999 : 5000)) / 10000);
  }

  /**
   * Monthly staff lose pay for absent and half days, and employedDays caps the month they join or leave.
   * Daily staff earn only for days worked. Hourly staff earn for the time between check-in and check-out,
   * so they get no separate overtime. Taken in this order, and never below zero: late fine, PF, ESI,
   * professional tax, other deductions, advance recovery. PF is rounded to the nearest rupee, ESI up.
   */
  static Slip slip(String type, int rate, int balance, int installment, int lateFine, Days d, int employedDays,
      int bonus, int deductions, int workedMinutes, Statutory st) {
    double earned;
    int overtime = 0;
    if (type.equals("hourly")) {
      earned = rate * workedMinutes / 60.0;
    } else {
      boolean monthly = type.equals("monthly");
      double dayRate = monthly ? rate / 30.0 : rate;
      earned = monthly
          ? Math.max(0, dayRate * employedDays - dayRate * (d.absent() + d.half() * 0.5))
          : dayRate * (d.present() + d.late() + d.half() * 0.5);
      overtime = (int) Math.round(dayRate / 8 * d.otHours());
    }
    int base = (int) Math.round(earned);
    int gross = base + overtime + bonus;
    boolean insured = st.esiRate() > 0 && gross <= st.esiCeiling();
    int pfWage = Math.min(base, st.pfCeiling());
    int left = gross;
    int fine = Math.min(left, d.late() * lateFine);
    left -= fine;
    int pf = Math.min(left, share(st.pfRate(), pfWage, false));
    left -= pf;
    int esi = insured ? Math.min(left, share(st.esiRate(), gross, true)) : 0;
    left -= esi;
    int pt = st.pt() > 0 && gross > st.ptAbove() ? Math.min(left, st.pt()) : 0;
    left -= pt;
    int deduction = Math.min(left, deductions);
    left -= deduction;
    int advance = Math.min(left, Math.min(installment, balance));
    return new Slip(base, overtime, bonus, fine, deduction, advance, left - advance, d, workedMinutes, pf, esi, pt,
        share(st.pfRate(), pfWage, false), insured ? share(st.esiEmployerRate(), gross, true) : 0);
  }

  /** Metres between two points. */
  public static long distance(double lat1, double lng1, double lat2, double lng2) {
    double h = Math.pow(Math.sin(Math.toRadians(lat2 - lat1) / 2), 2)
        + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
        * Math.pow(Math.sin(Math.toRadians(lng2 - lng1) / 2), 2);
    return Math.round(12742000 * Math.asin(Math.sqrt(h)));
  }
}
