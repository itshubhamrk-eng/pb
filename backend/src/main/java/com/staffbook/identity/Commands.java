package com.staffbook.identity;

import java.sql.DriverManager;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.function.BiConsumer;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.support.GeneratedKeyHolder;

/** What the operator commands of run.sh share. They run without the application, so they connect by themselves. */
final class Commands {
  private Commands() {}

  /** One transaction: everything the command saves, or nothing. A mistake of the operator is one line, not a trace. */
  static void launch(BiConsumer<JdbcClient, Clock> command) throws Exception {
    String port = System.getenv("DB_PORT"), name = System.getenv("DB_NAME"), zone = System.getenv("APP_ZONE");
    String url = "jdbc:mysql://127.0.0.1:" + (port == null ? "33307" : port) + "/" + (name == null ? "staffbook" : name)
        + "?allowPublicKeyRetrieval=true&sslMode=PREFERRED";
    try (var db = DriverManager.getConnection(url, "staffbook", System.getenv("DB_PASSWORD"))) {
      db.setAutoCommit(false);
      command.accept(JdbcClient.create(new SingleConnectionDataSource(db, true)),
          Clock.system(ZoneId.of(zone == null ? "Asia/Kolkata" : zone)));
      db.commit();
    } catch (IllegalArgumentException | IllegalStateException e) {
      System.err.println(e.getMessage());
      System.exit(1);
    }
  }

  static String mobile(String raw) {
    return Mobile.normalise(raw).orElseThrow(() -> new IllegalArgumentException("Mobile number must be 10 digits"));
  }

  /** Numbers are never printed in full. */
  static String masked(String mobile) {
    return "******" + mobile.substring(6);
  }

  /** The person with this mobile number, created under this name when there is none. An existing name stays. */
  static long user(JdbcClient db, Clock clock, String mobile, String name) {
    var found = db.sql("SELECT id FROM users WHERE mobile = ?").param(mobile).query(Long.class).optional();
    if (found.isPresent()) return found.get();
    var key = new GeneratedKeyHolder();
    db.sql("INSERT INTO users (mobile, name, created_at) VALUES (?, ?, ?)")
        .params(mobile, name, utc(clock)).update(key);
    return key.getKey().longValue();
  }

  static LocalDateTime utc(Clock clock) {
    return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
  }
}
