package com.staffbook.identity;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.sql.DriverManager;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.function.BiConsumer;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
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
      var jdbc = JdbcClient.create(new SingleConnectionDataSource(db, true));
      requireMigrated(jdbc, db.getCatalog(), shippedVersion());
      db.setAutoCommit(false);
      command.accept(jdbc, Clock.system(ZoneId.of(zone == null ? "Asia/Kolkata" : zone)));
      db.commit();
    } catch (IllegalArgumentException | IllegalStateException e) {
      System.err.println(e.getMessage());
      System.exit(1);
    }
  }

  /** The commands do not migrate the database; starting the app does. */
  static void requireMigrated(JdbcClient db, String schema, int shipped) {
    boolean history = db.sql("""
        SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = ? AND table_name = 'flyway_schema_history'""")
        .param(schema).query(Integer.class).single() > 0;
    if (!history || db.sql("SELECT COALESCE(MAX(CAST(version AS UNSIGNED)), 0) FROM `" + schema
        + "`.flyway_schema_history WHERE success").query(Integer.class).single() < shipped)
      throw new IllegalStateException("Start the app once first: ./run.sh start");
  }

  /** The newest database migration that comes with this program. */
  static int shippedVersion() {
    try {
      var files = new PathMatchingResourcePatternResolver().getResources("classpath:db/migration/V*__*.sql");
      return Arrays.stream(files).map(Resource::getFilename)
          .mapToInt(f -> Integer.parseInt(f.substring(1, f.indexOf("__")))).max().orElseThrow();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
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
