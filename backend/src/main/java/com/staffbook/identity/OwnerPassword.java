package com.staffbook.identity;

import com.staffbook.tenancy.Role;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.sql.DriverManager;
import java.time.Clock;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/**
 * Sets the owner's password from the server computer: "./run.sh owner-password [username]".
 * Creates the owner when there is none (the username is then required). Ends the owner's open sessions.
 */
public final class OwnerPassword {
  public static void main(String[] args) throws Exception {
    String env = System.getenv("DB_PORT");
    String name = System.getenv("DB_NAME");
    String url = "jdbc:mysql://127.0.0.1:" + (env == null ? "33307" : env) + "/" + (name == null ? "staffbook" : name)
        + "?allowPublicKeyRetrieval=true&sslMode=PREFERRED";
    try (var db = DriverManager.getConnection(url, "staffbook", System.getenv("DB_PASSWORD"))) {
      var jdbc = JdbcClient.create(new SingleConnectionDataSource(db, true));
      var members = new Members(jdbc);
      var web = new WebSetup(jdbc, members, Clock.systemUTC());
      String owner = jdbc.sql("""
          SELECT u.username FROM users u JOIN memberships m ON m.user_id = u.id JOIN tenants t ON t.id = m.tenant_id
          WHERE t.web_login AND m.role = 'OWNER' AND u.username IS NOT NULL ORDER BY m.id LIMIT 1""")
          .query(String.class).optional().orElse(null);
      String username = owner != null ? owner : args.length > 0 ? args[0].trim().toLowerCase() : "";
      if (!username.matches("[a-z0-9._-]{3,30}")) fail("No owner yet. Give a username: 3 to 30 letters, numbers, dot, dash.");
      var console = System.console();
      String password = console != null ? new String(console.readPassword("New password for %s: ", username))
          : new BufferedReader(new InputStreamReader(System.in)).readLine();
      if (password == null || password.length() < 8 || password.length() > 72) fail("Password needs 8 to 72 characters.");
      String hash = new BCryptPasswordEncoder().encode(password);
      long stamp = ThreadLocalRandom.current().nextLong();
      db.setAutoCommit(false); // the business, the user and the membership are saved together or not at all
      if (owner != null) {
        jdbc.sql("UPDATE users SET password_hash = ?, stamp = ? WHERE username = ?").params(hash, stamp, username).update();
      } else {
        if (jdbc.sql("SELECT COUNT(*) FROM users WHERE username = ?").param(username).query(Integer.class).single() > 0)
          fail("Username is taken");
        long tenant = web.webTenantId().orElseGet(() -> web.create("My business"));
        members.add(tenant, web.addUser(username, hash, stamp), Role.OWNER, null);
      }
      db.commit();
      System.out.println((owner == null ? "Owner created: " : "Password changed for ") + username);
    }
  }

  private static void fail(String message) {
    System.err.println(message);
    System.exit(1);
  }
}
