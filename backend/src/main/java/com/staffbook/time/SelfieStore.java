package com.staffbook.time;

import static com.staffbook.common.Errors.bad;

import com.staffbook.common.Store;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Check-in photos, kept as files outside the database and deleted after the number of days in settings. */
@Component
class SelfieStore {
  private static final int MAX_BYTES = 300_000;

  private final Path dir;
  private final Store store;
  private final Clock clock;

  SelfieStore(@Value("${app.selfie.dir}") Path dir, Store store, Clock clock) {
    this.dir = dir;
    this.store = store;
    this.clock = clock;
  }

  /** Takes a base64 JPEG and returns the name it was saved under. */
  String save(String base64) {
    byte[] photo;
    try {
      photo = base64 == null || base64.length() > MAX_BYTES * 2 ? new byte[0] : Base64.getDecoder().decode(base64);
    } catch (IllegalArgumentException e) {
      photo = new byte[0];
    }
    boolean jpeg = photo.length > 3 && photo.length <= MAX_BYTES
        && (photo[0] & 0xFF) == 0xFF && (photo[1] & 0xFF) == 0xD8 && (photo[2] & 0xFF) == 0xFF;
    if (!jpeg) throw bad("Selfie is missing or is not a photo");
    String name = UUID.randomUUID().toString();
    try {
      Files.createDirectories(dir, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
      Files.write(dir.resolve(name + ".jpg"), photo);
    } catch (IOException e) {
      throw new IllegalStateException("Cannot save selfie", e);
    }
    return name;
  }

  byte[] read(String name) {
    // Names are ones this class made; the check keeps a tampered value from reaching other files.
    if (name == null || !name.matches("[0-9a-f-]{36}")) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No selfie");
    try {
      return Files.readAllBytes(dir.resolve(name + ".jpg"));
    } catch (IOException e) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No selfie");
    }
  }

  @Scheduled(initialDelayString = "PT1M", fixedDelayString = "P1D")
  void deleteOld() throws IOException {
    var keep = Duration.ofDays(store.settings().selfieDays());
    store.db.sql("UPDATE punch SET selfie = NULL WHERE selfie IS NOT NULL AND at < ?")
        .param(LocalDateTime.ofInstant(clock.instant().minus(keep), ZoneOffset.UTC)).update();
    if (!Files.isDirectory(dir)) return;
    try (var files = Files.list(dir)) {
      for (var file : files.toList()) {
        if (Files.getLastModifiedTime(file).toInstant().isBefore(clock.instant().minus(keep))) Files.delete(file);
      }
    }
  }
}
