package com.staffbook.identity;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.sql.DriverManager;
import java.util.concurrent.ThreadLocalRandom;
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
      String owner = null;
      try (var rows = db.createStatement().executeQuery("SELECT username FROM users WHERE role = 'OWNER' LIMIT 1")) {
        if (rows.next()) owner = rows.getString(1);
      }
      String username = owner != null ? owner : args.length > 0 ? args[0].trim().toLowerCase() : "";
      if (!username.matches("[a-z0-9._-]{3,30}")) fail("No owner yet. Give a username: 3 to 30 letters, numbers, dot, dash.");
      var console = System.console();
      String password = console != null ? new String(console.readPassword("New password for %s: ", username))
          : new BufferedReader(new InputStreamReader(System.in)).readLine();
      if (password == null || password.length() < 8 || password.length() > 72) fail("Password needs 8 to 72 characters.");
      try (var save = db.prepareStatement("""
          INSERT INTO users (username, password_hash, role, stamp) VALUES (?, ?, 'OWNER', ?)
          ON DUPLICATE KEY UPDATE password_hash = VALUES(password_hash), stamp = VALUES(stamp)""")) {
        save.setString(1, username);
        save.setString(2, new BCryptPasswordEncoder().encode(password));
        save.setLong(3, ThreadLocalRandom.current().nextLong());
        save.executeUpdate();
      }
      System.out.println((owner == null ? "Owner created: " : "Password changed for ") + username);
    }
  }

  private static void fail(String message) {
    System.err.println(message);
    System.exit(1);
  }
}
