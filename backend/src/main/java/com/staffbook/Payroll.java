package com.staffbook;

/** Payroll rules. Attendance codes: P present, L late, H half day, A absent, V paid leave. */
final class Payroll {
  record Days(int present, int late, int half, int absent, int leave, double otHours) {}

  record Slip(int base, int overtime, int fine, int advance, int net, Days days) {}

  /** Monthly staff lose pay for absent and half days. Daily staff earn only for days worked. */
  static Slip slip(boolean monthly, int rate, int balance, int installment, int lateFine, Days d) {
    double dayRate = monthly ? rate / 30.0 : rate;
    double base = monthly
        ? Math.max(0, rate - dayRate * (d.absent() + d.half() * 0.5))
        : dayRate * (d.present() + d.late() + d.half() * 0.5);
    int overtime = (int) Math.round(dayRate / 8 * d.otHours());
    int gross = (int) Math.round(base) + overtime;
    int fine = Math.min(gross, d.late() * lateFine);
    int advance = Math.min(gross - fine, Math.min(installment, balance));
    return new Slip((int) Math.round(base), overtime, fine, advance, gross - fine - advance, d);
  }

  /** Metres between two points. */
  static long distance(double lat1, double lng1, double lat2, double lng2) {
    double h = Math.pow(Math.sin(Math.toRadians(lat2 - lat1) / 2), 2)
        + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
        * Math.pow(Math.sin(Math.toRadians(lng2 - lng1) / 2), 2);
    return Math.round(12742000 * Math.asin(Math.sqrt(h)));
  }
}
