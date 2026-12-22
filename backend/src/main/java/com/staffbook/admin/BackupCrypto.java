package com.staffbook.admin;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/** Passphrase encryption for backups that leave this computer. File: "SBK1", 16-byte salt, 12-byte IV, AES-256-GCM data. */
final class BackupCrypto {
  private static final byte[] MAGIC = {'S', 'B', 'K', '1'};

  private static SecretKeySpec key(char[] passphrase, byte[] salt) throws GeneralSecurityException {
    var spec = new PBEKeySpec(passphrase, salt, 200_000, 256);
    return new SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(), "AES");
  }

  static byte[] encrypt(byte[] plain, char[] passphrase) throws GeneralSecurityException {
    byte[] salt = new byte[16], iv = new byte[12];
    var random = new SecureRandom();
    random.nextBytes(salt);
    random.nextBytes(iv);
    var cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(Cipher.ENCRYPT_MODE, key(passphrase, salt), new GCMParameterSpec(128, iv));
    byte[] data = cipher.doFinal(plain);
    return ByteBuffer.allocate(32 + data.length).put(MAGIC).put(salt).put(iv).put(data).array();
  }

  /** Fails when the passphrase is wrong or the file was changed. */
  static byte[] decrypt(byte[] file, char[] passphrase) throws GeneralSecurityException {
    if (file.length < 48 || !Arrays.equals(Arrays.copyOf(file, 4), MAGIC)) throw new GeneralSecurityException("Not a StaffBook backup");
    var cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(Cipher.DECRYPT_MODE, key(passphrase, Arrays.copyOfRange(file, 4, 20)),
        new GCMParameterSpec(128, Arrays.copyOfRange(file, 20, 32)));
    return cipher.doFinal(file, 32, file.length - 32);
  }
}
