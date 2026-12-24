package com.staffbook.identity;

import static org.junit.jupiter.api.Assertions.*;

import com.staffbook.TestSupport;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The "./run.sh super-admin" and "./run.sh demo" commands. */
class CommandTest extends TestSupport {
  private static final String OWNER = "9000000001", MANAGER = "9000000002", STAFF = "9000000003";

  @Autowired Clock clock;
  private final ByteArrayOutputStream printed = new ByteArrayOutputStream();

  private SuperAdminCommand superAdmin() {
    return new SuperAdminCommand(db, clock, new PrintStream(printed, true));
  }

  private DemoCommand demo(String mode) {
    return new DemoCommand(db, clock, new PrintStream(printed, true), mode);
  }

  private int count(String from) {
    return db.sql("SELECT COUNT(*) FROM " + from).query(Integer.class).single();
  }

  private List<Integer> counts() {
    return List.of(count("tenants"), count("users"), count("memberships"), count("staff"), count("branch"),
        count("membership_branches"));
  }

  private List<String> rows(String sql) {
    return db.sql(sql).query(String.class).list();
  }

  @Test
  void anUnmigratedDatabaseIsExplainedInOneLine() {
    int shipped = Commands.shippedVersion();
    assertTrue(shipped >= 10, "the migrations were found: " + shipped);
    Commands.requireMigrated(db, "staffbook_test", shipped);
    for (var refused : List.of(
        assertThrows(IllegalStateException.class, () -> Commands.requireMigrated(db, "no_such_schema", shipped)),
        assertThrows(IllegalStateException.class, () -> Commands.requireMigrated(db, "staffbook_test", shipped + 1)))) {
      assertEquals("Start the app once first: ./run.sh start", refused.getMessage());
    }
  }

  @Test
  void createsTheSuperAdminOnce() {
    superAdmin().run("+91 90000 00001");
    superAdmin().run(OWNER);
    assertEquals(1, count("users"));
    assertEquals(List.of("Super admin 9000000001 1"), rows("SELECT CONCAT_WS(' ', name, mobile, super_admin) FROM users"));
    assertEquals("Super admin set for ******0001\nSuper admin set for ******0001\n", printed.toString());
  }

  @Test
  void anExistingPersonOnlyGetsTheFlag() {
    db.sql("INSERT INTO users (mobile, name, created_at) VALUES (?, 'Asha', UTC_TIMESTAMP())").param(OWNER).update();
    superAdmin().run(OWNER);
    assertEquals(List.of("Asha 1"), rows("SELECT CONCAT_WS(' ', name, super_admin) FROM users"));
  }

  @Test
  void demoCreatesTwoBusinessesAndRunningItAgainChangesNothing() {
    demo("dev").run(OWNER, MANAGER, STAFF);
    assertEquals(List.of(2, 3, 4, 2, 1, 1), counts());
    assertEquals(List.of("Demo Textiles 0", "Demo Traders 0"),
        rows("SELECT CONCAT_WS(' ', name, web_login) FROM tenants ORDER BY name"));
    assertEquals(List.of("Demo Textiles OWNER Demo Owner", "Demo Traders MANAGER Demo Manager",
        "Demo Traders OWNER Demo Owner", "Demo Traders STAFF Demo Staff"), rows("""
            SELECT CONCAT_WS(' ', t.name, m.role, u.name) FROM memberships m
            JOIN tenants t ON t.id = m.tenant_id JOIN users u ON u.id = m.user_id ORDER BY t.name, m.role"""));
    assertEquals(List.of("Demo Manager Manager monthly 25000 2026-12-21 Main shop",
        "Demo Staff Helper monthly 15000 2026-12-21 Main shop"), rows("""
            SELECT CONCAT_WS(' ', s.name, s.job, s.pay_type, s.rate, s.joining_date, b.name) FROM staff s
            JOIN memberships m ON m.tenant_id = s.tenant_id AND m.staff_id = s.id
            JOIN branch b ON b.tenant_id = s.tenant_id AND b.id = s.branch_id ORDER BY s.name"""));
    assertEquals(List.of("MANAGER Main shop"), rows("""
        SELECT CONCAT_WS(' ', m.role, b.name) FROM membership_branches mb
        JOIN memberships m ON m.id = mb.membership_id JOIN branch b ON b.id = mb.branch_id"""));
    String everything = "SELECT CONCAT_WS(' ', id, tenant_id, user_id, role, staff_id) FROM memberships ORDER BY id";
    var before = rows(everything);

    demo("dev").run(OWNER, MANAGER, STAFF);
    assertEquals(List.of(2, 3, 4, 2, 1, 1), counts());
    assertEquals(before, rows(everything));
    String line = "Demo businesses ready: owner ******0001, manager ******0002, staff ******0003\n";
    assertEquals(line + line, printed.toString());
  }

  /** Runs demo with these numbers after demo(OWNER, MANAGER, STAFF) and expects it to change nothing. */
  private void refusesAfterTheFirstRun(String message, String owner, String manager, String staff) {
    demo("dev").run(OWNER, MANAGER, STAFF);
    String everything = "SELECT CONCAT_WS(' ', id, tenant_id, user_id, role, staff_id) FROM memberships ORDER BY id";
    var memberships = rows(everything);
    var before = counts();
    printed.reset();
    var refused = assertThrows(IllegalStateException.class, () -> demo("dev").run(owner, manager, staff));
    assertEquals(message, refused.getMessage());
    assertEquals(before, counts());
    assertEquals(memberships, rows(everything));
    assertEquals("", printed.toString());
  }

  @Test
  void demoRefusesSwappedNumbers() {
    refusesAfterTheFirstRun("******0003 is already staff in Demo Traders. Use the same numbers as before.",
        OWNER, STAFF, MANAGER);
  }

  @Test
  void demoRefusesAManagerAsOwnerBeforeWritingAnything() {
    refusesAfterTheFirstRun("******0002 is already manager in Demo Traders. Use the same numbers as before.",
        MANAGER, OWNER, "9000000004");
  }

  @Test
  void demoKeepsAnExistingPerson() {
    superAdmin().run(OWNER);
    demo("dev").run(OWNER, MANAGER, STAFF);
    assertEquals(3, count("users"));
    assertEquals(List.of("Super admin 1"),
        rows("SELECT CONCAT_WS(' ', name, super_admin) FROM users WHERE mobile = '" + OWNER + "'"));
    assertEquals(2, count("memberships m JOIN users u ON u.id = m.user_id WHERE u.mobile = '" + OWNER + "'"));
  }

  @Test
  void demoDoesNotTouchTheWebBusiness() {
    db.sql("INSERT INTO tenants (name, web_login, created_at) VALUES ('Demo Traders', TRUE, UTC_TIMESTAMP())").update();
    demo("dev").run(OWNER, MANAGER, STAFF);
    assertEquals(3, count("tenants"));
    assertEquals(0, count("memberships m JOIN tenants t ON t.id = m.tenant_id WHERE t.web_login"));
  }

  @Test
  void demoIsForDevelopmentOnly() {
    var refused = assertThrows(IllegalStateException.class, () -> demo("prod").run(OWNER, MANAGER, STAFF));
    assertEquals("Demo data is for development only", refused.getMessage());
    assertEquals(List.of(0, 0, 0, 0, 0, 0), counts());
  }

  @Test
  void demoNeedsThreeDifferentNumbers() {
    for (String[] m : new String[][] {{OWNER, OWNER, STAFF}, {OWNER, MANAGER, "+91" + OWNER}, {OWNER, STAFF, STAFF}}) {
      var refused = assertThrows(IllegalArgumentException.class, () -> demo("dev").run(m[0], m[1], m[2]));
      assertEquals("Use three different mobile numbers", refused.getMessage());
    }
    assertEquals(List.of(0, 0, 0, 0, 0, 0), counts());
  }

  @Test
  void aWrongNumberIsRefusedBeforeAnythingIsSaved() {
    for (Runnable command : List.<Runnable>of(() -> superAdmin().run("12345"),
        () -> demo("dev").run(OWNER, MANAGER, "1234567890"))) {
      var refused = assertThrows(IllegalArgumentException.class, command::run);
      assertEquals("Mobile number must be 10 digits", refused.getMessage());
    }
    assertEquals(List.of(0, 0, 0, 0, 0, 0), counts());
    assertEquals("", printed.toString());
  }
}
