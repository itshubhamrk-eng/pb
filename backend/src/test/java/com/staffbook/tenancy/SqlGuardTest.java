package com.staffbook.tenancy;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SqlGuardTest {
  @Test void acceptsFilteredSelect() { SqlGuard.check("SELECT name FROM staff WHERE tenant_id = :tenant AND id = :id"); }
  @Test void rejectsMissingTenantParam() { assertThrows(IllegalArgumentException.class, () -> SqlGuard.check("SELECT name FROM staff WHERE id = :id")); }
  @Test void rejectsUnfilteredJoin() { assertThrows(IllegalArgumentException.class, () -> SqlGuard.check(
      "SELECT s.name FROM attendance a JOIN staff s ON s.id = a.staff_id WHERE a.tenant_id = :tenant")); }
  @Test void rejectsUnfilteredSubselect() { assertThrows(IllegalArgumentException.class, () -> SqlGuard.check(
      "SELECT name, (SELECT COUNT(*) FROM staff) FROM branch WHERE tenant_id = :tenant")); }
  @Test void acceptsInsert() { SqlGuard.check("INSERT INTO branch (tenant_id, name) VALUES (:tenant, :name)"); }
  @Test void ignoresPlatformTables() { SqlGuard.check("SELECT name FROM tenants WHERE id = :tenant"); }

  @Test void rejectsAnUnfilteredUpdateInAnyCase() {
    var e = assertThrows(IllegalArgumentException.class, () -> SqlGuard.check("update Staff\n set rate = :tenant"));
    assertTrue(e.getMessage().contains("staff"), e.getMessage());
  }

  @Test void rejectsAParameterThatOnlyStartsLikeTenant() { assertThrows(IllegalArgumentException.class, () -> SqlGuard.check(
      "SELECT name FROM staff WHERE tenant_id = :tenantId")); }
  @Test void anUpsertIsOneTable() { SqlGuard.check(
      "INSERT INTO holiday (tenant_id, day, name) VALUES (:tenant, :day, :name) ON DUPLICATE KEY UPDATE name = :name"); }
}
