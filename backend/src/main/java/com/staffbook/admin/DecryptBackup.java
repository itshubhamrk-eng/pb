package com.staffbook.admin;

import java.nio.file.Files;
import java.nio.file.Path;

/** "./run.sh decrypt-backup file.sql.enc out.sql": turns an off-site backup back into a SQL dump. */
public final class DecryptBackup {
  public static void main(String[] args) throws Exception {
    String passphrase = System.getenv("BACKUP_PASSPHRASE");
    if (args.length != 2 || passphrase == null || passphrase.isEmpty()) {
      System.err.println("Usage: decrypt-backup <file.sql.enc> <out.sql>, with BACKUP_PASSPHRASE set");
      System.exit(1);
    }
    Files.write(Path.of(args[1]), BackupCrypto.decrypt(Files.readAllBytes(Path.of(args[0])), passphrase.toCharArray()));
    System.out.println("Written " + args[1]);
  }
}
