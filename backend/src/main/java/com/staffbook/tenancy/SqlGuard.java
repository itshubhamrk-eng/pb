package com.staffbook.tenancy;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Refuses SQL that could reach another business's rows. It does not parse SQL: it allows a few plain forms, in which each
 * business table comes directly after FROM, JOIN, UPDATE or INTO and has its own tenant_id condition, and refuses the rest.
 */
public final class SqlGuard {
  public static final Set<String> BUSINESS_TABLES = Set.of("staff", "attendance", "punch", "advances", "payslips",
      "salary_revision", "adjustment", "settings", "shift", "holiday", "branch", "leave_request", "notice", "audit_log");

  // All of these run on lower-case text with single spaces and without quoted text.
  private static final String TABLE = "(?<table>" + String.join("|", BUSINESS_TABLES) + ")\\b";
  private static final Pattern QUOTED = Pattern.compile("'(?:[^'\\\\]|\\\\.|'')*'|\"(?:[^\"\\\\]|\\\\.|\"\")*\"", Pattern.DOTALL);
  private static final Pattern PARAMETER = Pattern.compile(":tenant\\b");
  private static final Pattern FORBIDDEN = Pattern.compile("/\\*|--|#|['\"]|\\bstraight_join\\b");
  /** A table name that is not a parameter (:staff) or the front of a column (staff.id). */
  private static final Pattern MENTION = Pattern.compile("(?<![:\\w])" + TABLE + "(?! ?\\.)");
  private static final Pattern KEYWORD_BEFORE = Pattern.compile("\\b(from|join|update|into) $");
  private static final Pattern COMMA_AFTER = Pattern.compile("^( as)?( \\w+)? ?,");
  private static final Pattern INSERT = Pattern.compile("\\binto " + TABLE + " ?\\([^()]*\\btenant_id\\b[^()]*\\)");
  /** A condition, not an assignment, and not a column compared with itself. */
  private static final Pattern CONDITION = Pattern.compile(
      "\\b(?:where|and|on) (?:(\\w+)\\.)?tenant_id ?= ?(?::tenant\\b|(?!\\1\\.)\\w+\\.tenant_id\\b)");
  private static final Pattern OR = Pattern.compile("\\b(or|xor)\\b|\\|\\|");

  /** Statements that passed. Their text is fixed in the code, so this stays small. */
  private static final Set<String> CHECKED = ConcurrentHashMap.newKeySet();

  private SqlGuard() {}

  /** Throws IllegalArgumentException naming the table when the statement is unsafe. */
  public static void check(String sql) {
    if (CHECKED.contains(sql)) return;
    String text = QUOTED.matcher(sql).replaceAll("?").replace("`", "").toLowerCase().replaceAll("\\s+", " ").trim();
    if (FORBIDDEN.matcher(text).find()) throw unsafe("comments, open quotes and STRAIGHT_JOIN are not allowed", sql);
    int inserts = 0, others = 0;
    String tables = "";
    for (var m = MENTION.matcher(text); m.find();) {
      String table = m.group("table");
      var keyword = KEYWORD_BEFORE.matcher(text.substring(0, m.start()));
      if (!keyword.find()) throw unsafe(table + " must come directly after FROM, JOIN, UPDATE or INTO", sql);
      if (COMMA_AFTER.matcher(text.substring(m.end())).find()) throw unsafe("write a JOIN instead of a comma after " + table, sql);
      if (keyword.group(1).equals("into")) inserts++;
      else others++;
      tables += " " + table;
    }
    if (!PARAMETER.matcher(text).find()) throw unsafe("no :tenant on" + tables, sql);
    if (INSERT.matcher(text).results().count() < inserts) throw unsafe("INSERT needs the tenant_id column on" + tables, sql);
    if (CONDITION.matcher(text).results().count() < others) throw unsafe("each needs its own tenant_id condition:" + tables, sql);
    if (inserts + others > 0) checkOr(text, sql);
    CHECKED.add(sql);
  }

  /** OR may only sit in parentheses of its own; next to a tenant_id condition it would switch the condition off. */
  private static void checkOr(String text, String sql) {
    for (var m = OR.matcher(text); m.find();) {
      int start = m.start(), depth = 0;
      while (--start >= 0) {
        char c = text.charAt(start);
        if (c == ')') depth++;
        else if (c == '(' && depth-- == 0) break;
      }
      int end = m.end();
      for (depth = 0; end < text.length(); end++) {
        char c = text.charAt(end);
        if (c == '(') depth++;
        else if (c == ')' && depth-- == 0) break;
      }
      if (start < 0 || text.substring(start, end).contains("tenant_id"))
        throw unsafe("put OR in parentheses without tenant_id", sql);
    }
  }

  private static IllegalArgumentException unsafe(String why, String sql) {
    return new IllegalArgumentException("Unsafe SQL, " + why + ": " + sql);
  }
}
