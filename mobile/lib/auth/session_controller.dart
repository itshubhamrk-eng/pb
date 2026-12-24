import 'dart:convert';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../api/api_client.dart';
import '../api/api_error.dart';
import '../api/auth_api.dart';
import 'session.dart';
import 'token_store.dart';

final tokenStoreProvider = Provider<TokenStore>((ref) => SecureTokenStore());

final apiClientProvider = Provider<ApiClient>(
  (ref) => ApiClient(store: ref.watch(tokenStoreProvider)),
);

final authApiProvider = Provider<AuthApi>(
  (ref) => AuthApi(ref.watch(apiClientProvider)),
);

/// Watching it restores the login. Data null means logged out; an error means the login is kept but could not be
/// restored ([SessionController.restore] tries again). No automatic retry: the person decides when.
final sessionControllerProvider =
    AsyncNotifierProvider<SessionController, Session?>(
      SessionController.new,
      retry: (_, _) => null,
    );

class SessionController extends AsyncNotifier<Session?> {
  late ApiClient _client;
  late AuthApi _api;
  Future<Session?>? _restoring;

  TokenStore get _store => _client.store;

  @override
  Future<Session?> build() {
    _client = ref.watch(apiClientProvider);
    _api = ref.watch(authApiProvider);
    _client
      ..onContext = _onContext
      ..onRefused = _onRefused
      ..onExpired = _onExpired;
    ref.onDispose(() {
      _client
        ..onContext = null
        ..onRefused = null
        ..onExpired = null;
    });
    return _restoreOnce();
  }

  Future<void> restore() async {
    if (_restoring == null) state = const AsyncLoading();
    state = await AsyncValue.guard(_restoreOnce);
  }

  Future<void> requestOtp(String mobile) => _api.requestOtp(mobile);

  /// Logs in. No business is chosen yet.
  Future<void> verifyOtp(
    String mobile,
    String code, {
    String deviceName = 'Phone',
  }) async {
    await _settled();
    await _client.locked(() async {
      final login = await _api.verifyOtp(mobile, code, deviceName);
      await _saveProfile(login.session);
      await _store.save(login.refreshToken, null);
      _client.reset();
      state = AsyncData(login.session);
    });
  }

  /// Works in this business from now on; null enters as super admin.
  Future<void> choose(int? tenantId) async {
    await _settled();
    await _client.switchContext(tenantId);
    final generation = _client.generation;
    try {
      // The list of businesses may have changed since it was last heard.
      final me = await _api.me();
      await _client.locked(() async {
        if (generation != _client.generation) return;
        await _saveProfile(me);
        state = AsyncData(me);
      });
    } on ApiError {
      // The business is chosen; only the list stays as it was.
    }
  }

  /// Always logs this phone out, also when the server cannot be told.
  Future<void> logout() async {
    await _settled();
    await _client.locked(() async {
      try {
        final token = await _store.refreshToken();
        if (token != null) await _api.logout(token);
      } on ApiError {
        // The server forgets the token by itself when it expires.
      } finally {
        await _store.clear();
        _client.reset();
        state = const AsyncData(null);
      }
    });
  }

  Future<Session?> _restoreOnce() =>
      _restoring ??= _restore().whenComplete(() => _restoring = null);

  Future<Session?> _restore() async {
    if (await _store.refreshToken() == null) return null;
    final tenantId = await _store.lastTenantId();
    // Without a business there is no token to ask for: null would mean entering as super admin.
    if (tenantId == null) return _remembered();
    try {
      await _client.switchContext(tenantId);
      final me = await _api.me();
      return await _client.locked(() async {
        if (await _store.refreshToken() == null) return null;
        await _saveProfile(me);
        return me;
      });
    } on Forbidden {
      return _remembered();
    } on Unauthorised {
      if (await _store.refreshToken() == null) return null;
      rethrow;
    }
  }

  Future<Session?> _remembered() async {
    final session = await _readProfile();
    // A token without a profile cannot be shown as anybody: log in again.
    if (session == null) await _client.locked(_store.clear);
    return session;
  }

  Future<Session?> _readProfile() async {
    final json = await _store.profile();
    return json == null
        ? null
        : Session.fromJson(jsonDecode(json) as Map<String, dynamic>);
  }

  Future<void> _saveProfile(Session session) =>
      _store.saveProfile(jsonEncode(session.toJson()));

  /// Waits for a restore that is still running, so that it cannot overwrite what comes after.
  Future<void> _settled() async {
    try {
      await future;
    } catch (_) {
      // The state already holds it.
    }
  }

  void _onContext(Business? context) {
    final session = state.value;
    if (session != null) {
      state = AsyncData(
        session.withContext(context, superAdminContext: context == null),
      );
    }
  }

  Future<void> _onRefused(int? tenantId) async {
    final remembered = await _readProfile();
    if (remembered != null) await _saveProfile(remembered.without(tenantId));
    final session = state.value;
    if (session != null) state = AsyncData(session.without(tenantId));
  }

  void _onExpired() => state = const AsyncData(null);
}
