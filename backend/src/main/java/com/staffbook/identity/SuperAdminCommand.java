package com.staffbook.identity;

import java.io.PrintStream;
import java.time.Clock;
import org.springframework.jdbc.core.simple.JdbcClient;

/** "./run.sh super-admin <mobile>": makes this person a super admin, creating them when nobody has the number. */
public final class SuperAdminCommand {
  private final JdbcClient db;
  private final Clock clock;
  private final PrintStream out;

  SuperAdminCommand(JdbcClient db, Clock clock, PrintStream out) {
    this.db = db;
    this.clock = clock;
    this.out = out;
  }

  public static void main(String[] args) throws Exception {
    if (args.length != 1) {
      System.err.println("Usage: super-admin <mobile>");
      System.exit(1);
    }
    Commands.launch((db, clock) -> new SuperAdminCommand(db, clock, System.out).run(args[0]));
  }

  void run(String mobile) {
    String number = Commands.mobile(mobile);
    db.sql("UPDATE users SET super_admin = TRUE WHERE id = ?")
        .param(Commands.user(db, clock, number, "Super admin")).update();
    out.println("Super admin set for " + Commands.masked(number));
  }
}
