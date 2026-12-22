package com.staffbook.admin;

import static org.junit.jupiter.api.Assertions.*;

import java.security.GeneralSecurityException;
import org.junit.jupiter.api.Test;

class BackupCryptoTest {
  @Test
  void roundTripAndWrongPassphrase() throws Exception {
    byte[] plain = "CREATE TABLE staff".getBytes();
    byte[] file = BackupCrypto.encrypt(plain, "test-passphrase".toCharArray());
    assertFalse(new String(file).contains("CREATE TABLE"));
    assertArrayEquals(plain, BackupCrypto.decrypt(file, "test-passphrase".toCharArray()));
    assertThrows(GeneralSecurityException.class, () -> BackupCrypto.decrypt(file, "other-passphrase".toCharArray()));
    file[40] ^= 1;
    assertThrows(GeneralSecurityException.class, () -> BackupCrypto.decrypt(file, "test-passphrase".toCharArray()));
  }
}
