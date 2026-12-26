package com.staffbook.tenancy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Business SQL goes through TenantDb. Only the code listed here may talk to the database directly. */
class ArchitectureTest {
  private static final Path ROOT = Path.of("src/main/java/com/staffbook");
  private static final List<Path> ALLOWED = List.of(
      ROOT.resolve("identity"), // people and memberships belong to no single business
      ROOT.resolve("tenancy"), // TenantDb itself, and finding out who the caller is
      ROOT.resolve("common/Audit.java"), // also records platform events, which have no tenant
      ROOT.resolve("admin/DecryptBackup.java")); // command line
  private static final Pattern RAW = Pattern.compile(
      "(JdbcClient|JdbcTemplate|JdbcOperations|SimpleJdbcInsert|DataSource|DriverManager)\\b|java\\.sql\\.(Connection\\b|\\*)");
  private static final Pattern OWN_TENANT = Pattern.compile("param\\(\\s*\"tenant\"");

  @Test
  void theNamesBelowCountAsDirectUse() {
    for (String name : List.of("JdbcClient", "JdbcTemplate", "JdbcOperations", "NamedParameterJdbcTemplate",
        "NamedParameterJdbcOperations", "SimpleJdbcInsert", "SingleConnectionDataSource", "DataSource", "java.sql.Connection"))
      assertTrue(RAW.matcher("import x." + name + ";").find(), name);
  }

  @Test
  void onlyTheAllowListUsesTheDatabaseDirectly() throws Exception {
    assertEquals(List.of(), offenders(RAW, ALLOWED), "use TenantDb instead");
  }

  /** TenantDb binds the tenant; binding it again would replace the caller's. */
  @Test
  void nobodyElseBindsTheTenant() throws Exception {
    assertEquals(List.of(), offenders(OWN_TENANT, List.of(ROOT.resolve("tenancy"), ROOT.resolve("common/Audit.java"))));
  }

  private static List<Path> offenders(Pattern pattern, List<Path> allowed) throws Exception {
    try (var files = Files.walk(ROOT)) {
      var sources = files.filter(f -> f.toString().endsWith(".java")).toList();
      assertTrue(sources.size() > 20, "the walk found the sources");
      var offenders = new java.util.ArrayList<Path>();
      for (var f : sources) {
        if (allowed.stream().noneMatch(f::startsWith) && pattern.matcher(Files.readString(f)).find()) offenders.add(f);
      }
      return offenders;
    }
  }
}
