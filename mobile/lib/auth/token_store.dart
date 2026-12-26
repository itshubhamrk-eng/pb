import 'dart:convert';

import 'package:flutter_secure_storage/flutter_secure_storage.dart';

/// What stays on the phone between starts. The access token is never part of it.
abstract class TokenStore {
  Future<String?> refreshToken();

  Future<void> save(String refreshToken, int? tenantId);

  Future<int?> lastTenantId();

  /// The user and their businesses as last heard from the server. The server cannot be asked for them until a
  /// business has been chosen.
  Future<String?> profile();

  Future<void> saveProfile(String profile);

  /// Removes everything.
  Future<void> clear();
}

/// Encrypted by the Android Keystore / iOS Keychain.
class SecureTokenStore implements TokenStore {
  SecureTokenStore([this._storage = defaultStorage]);

  /// On iPhone the items are left out of backups and transfers: one refresh token on two phones would make the server
  /// log both out. Android does the same through allowBackup="false" in the manifest.
  static const defaultStorage = FlutterSecureStorage(
    iOptions: IOSOptions(
      accessibility: KeychainAccessibility.first_unlock_this_device,
    ),
  );

  final FlutterSecureStorage _storage;

  static const _tokenKey = 'staffbook.token', _profileKey = 'staffbook.profile';

  /// Token and business are one value, so that they are written together or not at all.
  Future<Map<String, dynamic>?> _read() async {
    final value = await _storage.read(key: _tokenKey);
    return value == null ? null : jsonDecode(value) as Map<String, dynamic>;
  }

  @override
  Future<String?> refreshToken() async =>
      (await _read())?['refreshToken'] as String?;

  @override
  Future<int?> lastTenantId() async => (await _read())?['tenantId'] as int?;

  @override
  Future<void> save(String refreshToken, int? tenantId) => _storage.write(
    key: _tokenKey,
    value: jsonEncode({'refreshToken': refreshToken, 'tenantId': tenantId}),
  );

  @override
  Future<String?> profile() => _storage.read(key: _profileKey);

  @override
  Future<void> saveProfile(String profile) =>
      _storage.write(key: _profileKey, value: profile);

  @override
  Future<void> clear() async {
    await _storage.delete(key: _tokenKey);
    await _storage.delete(key: _profileKey);
  }
}
