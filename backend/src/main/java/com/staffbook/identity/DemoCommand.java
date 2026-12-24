package com.staffbook.identity;

import com.staffbook.tenancy.Role;
import java.io.PrintStream;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;

/**
 * "./run.sh demo <owner-mobile> <manager-mobile> <staff-mobile>": two made-up businesses to try the phone app with.
 * Only adds what is missing, so running it again changes nothing. There is no caller here, so every business row names
 * its tenant itself.
 */
public final class DemoCommand {
  private final JdbcClient db;
  private final Clock clock;
  private final PrintStream out;
  private final String mode;
  private final Members members;

  DemoCommand(JdbcClient db, Clock clock, PrintStream out, String mode) {
    this.db = db;
    this.clock = clock;
    this.out = out;
    this.mode = mode;
    this.members = new Members(db);
  }

  public static void main(String[] args) throws Exception {
    if (args.length != 3) {
      System.err.println("Usage: demo <owner-mobile> <manager-mobile> <staff-mobile>");
      System.exit(1);
    }
    String mode = System.getenv("APP_MODE");
    Commands.launch((db, clock) ->
        new DemoCommand(db, clock, System.out, mode == null ? "dev" : mode).run(args[0], args[1], args[2]));
  }

  void run(String ownerMobile, String managerMobile, String staffMobile) {
    if (!"dev".equals(mode)) throw new IllegalStateException("Demo data is for development only");
    String owner = Commands.mobile(ownerMobile), manager = Commands.mobile(managerMobile),
        staff = Commands.mobile(staffMobile);
    if (owner.equals(manager) || owner.equals(staff) || manager.equals(staff))
      throw new IllegalArgumentException("Use three different mobile numbers");
    // Before anything is written: the line at the end must not name a role that was not given.
    keepsRole(owner, "Demo Traders", Role.OWNER);
    keepsRole(owner, "Demo Textiles", Role.OWNER);
    keepsRole(manager, "Demo Traders", Role.MANAGER);
    keepsRole(staff, "Demo Traders", Role.STAFF);
    long traders = business("Demo Traders"), textiles = business("Demo Textiles");
    long ownerId = Commands.user(db, clock, owner, "Demo Owner");
    for (long tenant : new long[] {traders, textiles}) {
      if (members.find(ownerId, tenant).isEmpty()) members.add(tenant, ownerId, Role.OWNER, null);
    }
    long branch = mainShop(traders);
    employ(traders, branch, manager, Role.MANAGER, "Demo Manager", "Manager", 25000);
    employ(traders, branch, staff, Role.STAFF, "Demo Staff", "Helper", 15000);
    out.println("Demo businesses ready: owner " + Commands.masked(owner) + ", manager " + Commands.masked(manager)
        + ", staff " + Commands.masked(staff));
  }

  /** Refuses a number that is already in this demo business in another role. */
  private void keepsRole(String mobile, String business, Role wanted) {
    var user = db.sql("SELECT id FROM users WHERE mobile = ?").param(mobile).query(Long.class).optional();
    var tenant = find(business);
    if (user.isEmpty() || tenant.isEmpty()) return;
    members.find(user.get(), tenant.get()).filter(m -> m.role() != wanted).ifPresent(m -> {
      throw new IllegalStateException(Commands.masked(mobile) + " is already " + m.role().name().toLowerCase(Locale.ROOT)
          + " in " + business + ". Use the same numbers as before.");
    });
  }

  /** Never the web business, whatever it is called. */
  private Optional<Long> find(String name) {
    return db.sql("SELECT id FROM tenants WHERE name = ? AND NOT web_login ORDER BY id LIMIT 1").param(name)
        .query(Long.class).optional();
  }

  private long business(String name) {
    return find(name).orElseGet(() -> insert(
            "INSERT INTO tenants (name, web_login, created_at) VALUES (?, FALSE, ?)", name, Commands.utc(clock)));
  }

  private long mainShop(long tenant) {
    return db.sql("SELECT id FROM branch WHERE tenant_id = ? AND name = 'Main shop'").param(tenant)
        .query(Long.class).optional()
        .orElseGet(() -> insert("INSERT INTO branch (tenant_id, name) VALUES (?, 'Main shop')", tenant));
  }

  /** A staff record and its membership, unless the person already belongs to the business. */
  private void employ(long tenant, long branch, String mobile, Role role, String name, String job, int monthly) {
    long user = Commands.user(db, clock, mobile, name);
    if (members.find(user, tenant).isPresent()) return;
    long record = insert("""
        INSERT INTO staff (tenant_id, name, job, pay_type, rate, joining_date, branch_id)
        VALUES (?, ?, ?, 'monthly', ?, ?, ?)""", tenant, name, job, monthly, LocalDate.now(clock), branch);
    long membership = members.add(tenant, user, role, record);
    if (role == Role.MANAGER) members.setBranches(membership, tenant, Set.of(branch));
  }

  private long insert(String sql, Object... params) {
    var key = new GeneratedKeyHolder();
    db.sql(sql).params(params).update(key);
    return key.getKey().longValue();
  }
}
