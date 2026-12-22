package com.staffbook.time;

/** Clock arithmetic on "HH:mm" values. Differences wrap past midnight, so night shifts work. */
final class WorkTime {
  static int minutes(String time) {
    return Integer.parseInt(time.substring(0, 2)) * 60 + Integer.parseInt(time.substring(3));
  }

  static int between(String from, String to) {
    return (minutes(to) - minutes(from) + 1440) % 1440;
  }

  /** Arriving more than the grace period after the start. Anything 12 hours or more "after" is really early. */
  static boolean late(String checkIn, String start, int grace) {
    int after = between(start, checkIn);
    return after > grace && after < 720;
  }

  /** P or L at check-in; H once the person leaves before working half the shift. */
  static String status(String checkIn, String checkOut, String start, String end, int grace, boolean dayOff) {
    if (start == null || dayOff) return "P";
    if (checkOut != null && between(checkIn, checkOut) * 2 < between(start, end)) return "H";
    return late(checkIn, start, grace) ? "L" : "P";
  }
}
