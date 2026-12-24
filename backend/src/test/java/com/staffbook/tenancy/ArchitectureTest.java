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
  private static final Pattern RAW = Pattern.compile("\\b(JdbcClient|JdbcTemplate|JdbcOperations|DataSource|DriverManager)\\b");

  @Test
  void onlyTheAllowListUsesTheDatabaseDirectly() throws Exception {
    try (var files = Files.walk(ROOT)) {
      var sources = files.filter(f -> f.toString().endsWith(".java")).toList();
      assertTrue(sources.size() > 20, "the walk found the sources");
      var offenders = new java.util.ArrayList<Path>();
      for (var f : sources) {
        if (ALLOWED.stream().noneMatch(f::startsWith) && RAW.matcher(Files.readString(f)).find()) offenders.add(f);
      }
      assertEquals(List.of(), offenders, "use TenantDb instead");
    }
  }
}
