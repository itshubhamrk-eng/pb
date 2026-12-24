package com.staffbook.identity;

import java.util.Optional;
import java.util.regex.Pattern;

/** Indian mobile numbers, stored as their ten digits. */
public final class Mobile {
  private static final Pattern SEPARATORS = Pattern.compile("[\\s\\p{Z}-]");
  private static final Pattern NUMBER = Pattern.compile("(?:\\+91|0)?([6-9]\\d{9})");

  private Mobile() {}

  /** "9876543210" from "+91 98765 43210", "09876543210", "98765-43210"; else empty. */
  public static Optional<String> normalise(String raw) {
    if (raw == null) return Optional.empty();
    var m = NUMBER.matcher(SEPARATORS.matcher(raw).replaceAll(""));
    return m.matches() ? Optional.of(m.group(1)) : Optional.empty();
  }
}
