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
  @Test void acceptsAFilteredJoin() { SqlGuard.check(
      "SELECT s.name FROM attendance a JOIN staff s ON s.tenant_id = a.tenant_id AND s.id = a.staff_id WHERE a.tenant_id=:tenant"); }
  @Test void acceptsOrInItsOwnParentheses() { SqlGuard.check(
      "SELECT name FROM staff WHERE tenant_id = :tenant AND (active OR exit_date > :day)"); }
  @Test void readsTextInQuotesAsText() { SqlGuard.check(
      "SELECT DATE_FORMAT(day, '%Y--%m # or, staff') FROM holiday WHERE tenant_id = :tenant"); }

  private static void rejects(String sql) {
    assertThrows(IllegalArgumentException.class, () -> SqlGuard.check(sql), sql);
  }

  @Test void rejectsCommaJoins() {
    rejects("SELECT s.name FROM attendance a, staff s WHERE a.tenant_id = :tenant");
    rejects("SELECT s.name FROM attendance a, staff s WHERE a.tenant_id = :tenant AND s.tenant_id = :tenant");
    rejects("SELECT s.name FROM staff AS s, users u WHERE s.tenant_id = :tenant");
  }
  @Test void rejectsATenantIdThatIsOnlySelected() { rejects("SELECT tenant_id, name FROM staff WHERE id = :tenant"); }
  @Test void rejectsATenantIdThatIsOnlyAssigned() { rejects("UPDATE staff SET tenant_id = :tenant WHERE id = :id"); }
  @Test void rejectsATenantIdComparedWithSomethingElse() {
    rejects("SELECT name FROM staff WHERE tenant_id = :other AND id = :tenant");
    rejects("SELECT name FROM staff s WHERE s.tenant_id = s.tenant_id AND id = :tenant");
    rejects("SELECT name FROM staff WHERE tenant_id <> :tenant");
  }
  @Test void rejectsAnInsertWithoutTheColumn() { rejects("INSERT INTO branch (name) VALUES (:tenant)"); }
  @Test void rejectsAnUnfilteredInsertSelect() { rejects(
      "INSERT INTO notice (tenant_id, staff_id) SELECT :tenant, id FROM staff"); }
  @Test void rejectsAFilterInsideOr() {
    rejects("SELECT name FROM staff WHERE tenant_id = :tenant OR active");
    rejects("SELECT name FROM staff WHERE active OR id = :id AND tenant_id = :tenant");
    rejects("SELECT name FROM staff WHERE active AND (id = :id OR id = 2 AND tenant_id = :tenant)");
    rejects("SELECT name FROM staff WHERE active || id = :id AND tenant_id = :tenant");
  }
  @Test void rejectsStraightJoin() { rejects(
      "SELECT s.name FROM attendance a STRAIGHT_JOIN staff s ON s.id = a.staff_id WHERE a.tenant_id = :tenant"); }
  @Test void rejectsASchemaName() {
    rejects("SELECT name FROM staffbook.staff WHERE tenant_id = :tenant");
    rejects("SELECT name FROM `staffbook` . `staff` WHERE tenant_id = :tenant");
  }
  @Test void rejectsComments() {
    rejects("SELECT name FROM /* x */ staff WHERE tenant_id = :tenant");
    rejects("SELECT name FROM staff -- x\n WHERE tenant_id = :tenant");
    rejects("SELECT name FROM staff # x\n WHERE tenant_id = :tenant");
  }
  @Test void rejectsATableInParentheses() { rejects("SELECT name FROM (staff) WHERE tenant_id = :tenant"); }
  @Test void rejectsModifiersBeforeTheTable() {
    rejects("UPDATE IGNORE staff SET rate = 1 WHERE tenant_id = :tenant");
    rejects("UPDATE LOW_PRIORITY staff SET rate = 1 WHERE tenant_id = :tenant");
  }
}
