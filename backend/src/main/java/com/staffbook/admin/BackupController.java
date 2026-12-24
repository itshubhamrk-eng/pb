package com.staffbook.admin;

import static com.staffbook.common.Errors.bad;

import com.staffbook.common.Audit;
import com.staffbook.common.Store;
import com.staffbook.identity.Members;
import com.staffbook.tenancy.Role;

import java.io.IOException;
import java.net.URI;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Hourly and daily database dumps, plus download and restore of business data. Logins are not in the download. */
@RestController
@RequestMapping("/api")
class BackupController {
  // Parents before children, so inserts satisfy foreign keys.
  private static final List<String> TABLES = List.of("shift", "branch", "staff", "attendance", "advances", "payslips", "settings", "holiday",
      "punch", "salary_revision", "adjustment", "leave_request", "notice");
  // Added later, so older backup files do not have them.
  private static final List<String> OPTIONAL = List.of("shift", "branch", "holiday", "punch", "salary_revision", "adjustment",
      "leave_request", "notice");

  private final Store store;
  private final Audit audit;
  private final Members members;
  private final Path dir;
  private final String mysqldump;
  private final String url;
  private final String password;
  private final Path offsite;
  private final String passphrase;

  BackupController(Store store, Audit audit, Members members, @Value("${app.backup.dir}") Path dir, @Value("${app.backup.mysqldump}") String mysqldump,
      @Value("${spring.datasource.url}") String url, @Value("${spring.datasource.password}") String password,
      @Value("${app.backup.offsite}") String offsite, @Value("${app.backup.passphrase}") String passphrase) {
    this.offsite = offsite.isBlank() ? null : Path.of(offsite);
    this.passphrase = passphrase;
    this.store = store;
    this.audit = audit;
    this.members = members;
    this.dir = dir;
    this.mysqldump = mysqldump;
    this.url = url;
    this.password = password;
  }

  @Scheduled(initialDelayString = "PT10S", fixedDelayString = "PT1H")
  void scheduled() throws Exception {
    LocalDateTime now = LocalDateTime.now();
    dump("hour-" + now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HH")));
    Path day = dump("day-" + now.toLocalDate());
    prune(dir, "hour-", 48);
    prune(dir, "day-", 30);
    if (offsite != null) copyOffsite(day);
  }

  /** An encrypted copy of today's dump in a folder outside this computer's data, such as a synced or external drive. */
  void copyOffsite(Path dump) throws Exception {
    if (passphrase.isBlank()) throw new IllegalStateException("OFFSITE_DIR is set but BACKUP_PASSPHRASE is not");
    Files.createDirectories(offsite);
    Files.write(offsite.resolve(dump.getFileName() + ".enc"), BackupCrypto.encrypt(Files.readAllBytes(dump), passphrase.toCharArray()));
    prune(offsite, "day-", 30);
  }

  Path dump(String name) throws IOException, InterruptedException {
    Files.createDirectories(dir, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
    URI db = URI.create(url.substring("jdbc:".length()));
    Path target = dir.resolve(name + ".sql");
    Path partial = dir.resolve(name + ".partial");
    var process = new ProcessBuilder(mysqldump, "--host=" + db.getHost(), "--port=" + db.getPort(), "--protocol=TCP",
        "--user=staffbook", "--single-transaction", "--no-tablespaces", "--result-file=" + partial, db.getPath().substring(1));
    process.environment().put("MYSQL_PWD", password);
    if (process.inheritIO().start().waitFor() != 0) throw new IOException("mysqldump failed");
    return Files.move(partial, target, StandardCopyOption.REPLACE_EXISTING);
  }

  private static void prune(Path dir, String prefix, int keep) throws IOException {
    try (var files = Files.list(dir)) {
      var old = files.filter(f -> f.getFileName().toString().startsWith(prefix)).sorted().toList();
      for (var f : old.subList(0, Math.max(0, old.size() - keep))) Files.delete(f);
    }
  }

  @GetMapping("/backup")
  Map<String, Object> download() {
    var out = new LinkedHashMap<String, Object>();
    for (String table : TABLES) out.put(table, store.db.sql("SELECT * FROM " + table).query().listOfRows().stream()
        .map(row -> {
          var copy = new LinkedHashMap<String, Object>(row);
          copy.replaceAll((k, v) -> v instanceof java.sql.Date || v instanceof java.time.temporal.Temporal ? v.toString() : v);
          return copy;
        }).toList());
    return out;
  }

  @PostMapping("/restore")
  @Transactional(rollbackFor = Exception.class)
  void restore(@RequestBody Map<String, List<Map<String, Object>>> data) throws Exception {
    if (!data.keySet().containsAll(TABLES.stream().filter(t -> !OPTIONAL.contains(t)).toList())) throw bad("Not a StaffBook backup file");
    dump("before-restore-" + System.currentTimeMillis());
    // Memberships of staff are removed with their staff rows, so put back the ones whose staff are restored.
    var logins = store.db.sql("SELECT tenant_id, user_id, role, staff_id FROM memberships WHERE staff_id IS NOT NULL")
        .query().listOfRows();
    for (String table : TABLES.reversed()) store.db.sql("DELETE FROM " + table).update();
    try {
      for (String table : TABLES) {
        var columns = store.db.sql("SELECT column_name FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = ?")
            .param(table).query(String.class).list();
        for (var row : data.getOrDefault(table, List.of())) {
          // Column names come from the database, never from the uploaded file.
          var use = columns.stream().filter(row::containsKey).toList();
          store.db.sql("INSERT INTO " + table + " (" + String.join(",", use) + ") VALUES ("
              + String.join(",", Collections.nCopies(use.size(), "?")) + ")").params(use.stream().map(row::get).toList()).update();
        }
      }
    } catch (DataAccessException e) {
      throw bad("Backup file has invalid data. Nothing was changed.");
    }
    if (store.db.sql("SELECT COUNT(*) FROM settings WHERE id = 1").query(Integer.class).single() != 1)
      throw bad("Backup file has no settings. Nothing was changed.");
    for (var login : logins) restoreLogin(login);
    store.changed();
    audit.log("backup.restored", "all data", data.get("staff").size() + " staff");
  }

  private void restoreLogin(Map<String, Object> login) {
    long tenant = ((Number) login.get("tenant_id")).longValue();
    long user = ((Number) login.get("user_id")).longValue();
    long staffId = ((Number) login.get("staff_id")).longValue();
    var staff = store.everyone().stream().filter(s -> s.id() == staffId).findFirst();
    if (staff.isEmpty()) {
      members.removeIfAlone(user);
      return;
    }
    Role role = Role.valueOf((String) login.get("role"));
    long id = members.add(tenant, user, role, staffId);
    Long branch = staff.get().branchId();
    if (role == Role.MANAGER && branch != null) members.setBranches(id, tenant, Set.of(branch));
  }
}
