package com.staffbook.tenancy;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

/** Needs no database: nothing here runs a statement. */
class TenantDbTest {
  private final TenantDb db = new TenantDb(JdbcClient.create(new DriverManagerDataSource()));

  private static void logIn(Long tenant) {
    var caller = new Caller(5, tenant, Role.OWNER, null, Set.of(), "Meena");
    SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(caller, null, List.of()));
  }

  @AfterEach
  void logOut() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void failsWithoutACaller() {
    assertThrows(ResponseStatusException.class, db::tenant);
    assertThrows(ResponseStatusException.class, () -> db.sql("SELECT name FROM staff WHERE tenant_id = :tenant"));
    assertThrows(ResponseStatusException.class, () -> db.key("cache:home"));
  }

  @Test
  void failsForACallerWithoutABusiness() {
    logIn(null);
    assertThrows(ResponseStatusException.class, db::tenant);
  }

  @Test
  void takesTheTenantOfTheCaller() {
    logIn(7L);
    assertEquals(7, db.tenant());
    assertEquals("t:7:cache:home", db.key("cache:home"));
    assertThrows(IllegalArgumentException.class, () -> db.sql("SELECT name FROM staff"));
    assertThrows(IllegalStateException.class, () -> db.asTenant(8, db::tenant), "a request cannot change its tenant");
    assertEquals("5", SecurityContextHolder.getContext().getAuthentication().getName(), "never the person's name");
  }

  @Test
  void aJobHasItsTenantOnlyWhileItRuns() {
    assertEquals(8, db.asTenant(8, db::tenant));
    assertThrows(IllegalStateException.class, () -> db.asTenant(8, () -> { throw new IllegalStateException("failed"); }));
    assertThrows(ResponseStatusException.class, db::tenant);
  }
}
