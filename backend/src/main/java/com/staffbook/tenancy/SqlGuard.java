package com.staffbook.tenancy;

import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/** Refuses SQL that could reach another business's rows. */
public final class SqlGuard {
  public static final Set<String> BUSINESS_TABLES = Set.of("staff", "attendance", "punch", "advances", "payslips",
      "salary_revision", "adjustment", "settings", "shift", "holiday", "branch", "leave_request", "notice", "audit_log");

  private static final Pattern PARAMETER = Pattern.compile(":tenant\\b");
  private static final Pattern COLUMN = Pattern.compile("\\btenant_id\\b", Pattern.CASE_INSENSITIVE);
  private static final Pattern TABLE = Pattern.compile(
      "\\b(?:FROM|JOIN|UPDATE|INTO)\\s+`?(" + String.join("|", BUSINESS_TABLES) + ")\\b", Pattern.CASE_INSENSITIVE);

  /** Statements that passed. Their text is fixed in the code, so this stays small. */
  private static final Set<String> CHECKED = ConcurrentHashMap.newKeySet();

  private SqlGuard() {}

  /** Throws IllegalArgumentException naming the table when the statement is unsafe. */
  public static void check(String sql) {
    if (CHECKED.contains(sql)) return;
    var tables = TABLE.matcher(sql).results().map(m -> m.group(1).toLowerCase()).toList();
    if (!PARAMETER.matcher(sql).find())
      throw new IllegalArgumentException("SQL without :tenant on " + new TreeSet<>(tables) + ": " + sql);
    if (COLUMN.matcher(sql).results().count() < tables.size())
      throw new IllegalArgumentException("SQL needs a tenant_id condition for each of " + tables + ": " + sql);
    CHECKED.add(sql);
  }
}
