package com.staffbook.time;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:mysql://127.0.0.1:${DB_PORT:33307}/staffbook_test?allowPublicKeyRetrieval=true",
    "spring.data.redis.database=1", "app.backup.dir=target/test-backups", "app.selfie.dir=target/test-old-selfies"})
class SelfieStoreTest {
  private static final Path DIR = Path.of("target/test-old-selfies");

  @Autowired JdbcClient db;
  @Autowired SelfieStore selfies;

  private static String photo(int daysOld) throws Exception {
    String name = UUID.randomUUID().toString();
    Files.createDirectories(DIR);
    Files.write(DIR.resolve(name + ".jpg"), new byte[] {1});
    Files.setLastModifiedTime(DIR.resolve(name + ".jpg"), FileTime.from(Instant.now().minus(daysOld, ChronoUnit.DAYS)));
    return name;
  }

  private static boolean kept(String name) {
    return Files.exists(DIR.resolve(name + ".jpg"));
  }

  /** A business with a check-in photo from ten days ago. */
  private void business(long id, int selfieDays, String photo) {
    db.sql("INSERT INTO tenants (id, name, created_at) VALUES (?, 'T', UTC_TIMESTAMP())").param(id).update();
    db.sql("INSERT INTO settings (tenant_id, late_fine, radius, selfie_days) VALUES (?, 50, 100, ?)").params(id, selfieDays).update();
    db.sql("INSERT INTO staff (id, tenant_id, name, job, pay_type, rate) VALUES (?, ?, 'A', 'B', 'daily', 1)").params(id, id).update();
    db.sql("INSERT INTO punch (tenant_id, staff_id, at, kind, selfie) VALUES (?, ?, UTC_TIMESTAMP() - INTERVAL 10 DAY, 'IN', ?)")
        .params(id, id, photo).update();
  }

  @Test
  void eachBusinessKeepsPhotosForItsOwnNumberOfDays() throws Exception {
    for (String t : new String[] {"memberships", "users", "staff", "branch", "shift", "holiday", "settings", "audit_log", "tenants"})
      db.sql("DELETE FROM " + t).update();
    String brief = photo(10), lasting = photo(10), orphan = photo(40);
    business(901, 5, brief);
    business(902, 30, lasting);
    selfies.deleteOld();
    assertEquals(java.util.List.of(false, true, false), java.util.List.of(kept(brief), kept(lasting), kept(orphan)));
    assertEquals(java.util.List.of(902L), db.sql("SELECT tenant_id FROM punch WHERE selfie IS NOT NULL").query(Long.class).list());
  }
}
