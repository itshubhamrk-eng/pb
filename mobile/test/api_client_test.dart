import 'dart:async';
import 'dart:convert';

import 'package:dio/dio.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:staffbook/api/api_client.dart';
import 'package:staffbook/api/api_error.dart';
import 'package:staffbook/auth/session.dart';
import 'package:staffbook/auth/session_controller.dart';
import 'package:staffbook/auth/token_store.dart';

class MemoryStore implements TokenStore {
  String? token;
  int? tenant;
  String? cached;
  Object? readError, writeError, clearError;

  @override
  Future<String?> refreshToken() async {
    if (readError != null) throw readError!;
    return token;
  }

  @override
  Future<int?> lastTenantId() async => tenant;
  @override
  Future<String?> profile() async => cached;
  @override
  Future<void> save(String refreshToken, int? tenantId) async {
    // Writing takes a moment, as on a phone.
    await Future<void>.delayed(const Duration(milliseconds: 1));
    if (writeError != null) throw writeError!;
    token = refreshToken;
    tenant = tenantId;
  }

  @override
  Future<void> saveProfile(String profile) async => cached = profile;
  @override
  Future<void> clear() async {
    if (clearError != null) throw clearError!;
    token = null;
    tenant = null;
    cached = null;
  }
}

class Sent {
  Sent(RequestOptions o, this.store)
    : path = o.path,
      authorization = o.headers['Authorization'] as String?,
      connectTimeout = o.connectTimeout,
      receiveTimeout = o.receiveTimeout,
      data = o.data is Map
          ? Map<String, dynamic>.of(o.data as Map<String, dynamic>)
          : null;
  final String path;
  final String? authorization;
  final Map<String, dynamic>? data;
  final Duration? connectTimeout, receiveTimeout;

  /// The bytes that went over the wire.
  String body = '';

  /// The refresh token on the phone at the moment this request left.
  final String? store;
}

/// Answers like the StaffBook server: rotating refresh tokens, short access tokens.
class FakeServer implements HttpClientAdapter {
  FakeServer(this.store);
  final MemoryStore store;
  final sent = <Sent>[];

  int issued = 0;
  String? access;
  String refresh = 'r0';
  final members = <int, String>{1: 'Alpha', 2: 'Beta'};
  bool superAdmin = false;
  String userName = 'Asha';

  /// Runs before the normal answer; a non-null result replaces it.
  Future<ResponseBody?> Function(RequestOptions)? instead;
  int inToken = 0, maxInToken = 0;

  int calls(String path) => sent.where((s) => s.path == path).length;

  Map<String, dynamic> get profile => {
    'user': {'id': 7, 'name': userName, 'mobile': '9876543210'},
    'superAdmin': superAdmin,
    'businesses': [
      for (final m in members.entries)
        {'tenantId': m.key, 'name': m.value, 'role': 'OWNER'},
    ],
  };

  int? tenant;

  Map<String, dynamic> get context => {
    'tenantId': tenant,
    'name': members[tenant],
    'role': tenant == null ? 'SUPER_ADMIN' : 'OWNER',
  };

  @override
  Future<ResponseBody> fetch(
    RequestOptions options,
    Stream<Uint8List>? requestStream,
    Future<void>? cancelFuture,
  ) async {
    final record = Sent(options, store.token);
    sent.add(record);
    if (requestStream != null) {
      record.body = utf8.decode([
        await for (final chunk in requestStream) ...chunk,
      ], allowMalformed: true);
    }
    final path = options.path;
    if (path == '/api/auth/token') {
      maxInToken = ++inToken > maxInToken ? inToken : maxInToken;
    }
    try {
      // Time for other requests to get in the way.
      await Future<void>.delayed(const Duration(milliseconds: 5));
      final replaced = await instead?.call(options);
      if (replaced != null) return replaced;
      return answer(options);
    } finally {
      if (path == '/api/auth/token') inToken--;
    }
  }

  ResponseBody answer(RequestOptions options) {
    final data = options.data;
    switch (options.path) {
      case '/api/auth/otp/request':
        return json(204, null);
      case '/api/auth/otp/verify':
        return (data as Map)['code'] == '123456'
            ? json(200, {'refreshToken': refresh, ...profile})
            : error(401, 'Wrong or expired code');
      case '/api/auth/token':
        if ((data as Map)['refreshToken'] != refresh) {
          return error(401, 'Log in again');
        }
        final wanted = data['tenantId'] as int?;
        if (wanted == null ? !superAdmin : !members.containsKey(wanted)) {
          return error(403, 'You do not belong to this business');
        }
        issued++;
        tenant = wanted;
        access = 'a$issued';
        refresh = 'r$issued';
        return json(200, {
          'accessToken': access,
          'expiresIn': 900,
          'refreshToken': refresh,
          'context': context,
        });
      case '/api/auth/logout':
        return json(204, null);
      default:
        if (options.headers['Authorization'] != 'Bearer $access') {
          return json(401, null);
        }
        if (options.path == '/api/auth/me') {
          return json(200, {...profile, 'context': context});
        }
        return json(200, {'ok': true});
    }
  }

  static ResponseBody json(int status, Object? body) => ResponseBody.fromString(
    body == null ? '' : jsonEncode(body),
    status,
    headers: {
      Headers.contentTypeHeader: [Headers.jsonContentType],
    },
  );

  static ResponseBody error(int status, String message) => json(status, {
    'status': status,
    'error': 'x',
    'message': message,
    'path': '/x',
  });

  @override
  void close({bool force = false}) {}
}

Never offline(
  RequestOptions o, [
  DioExceptionType type = DioExceptionType.connectionError,
]) => throw DioException(requestOptions: o, type: type);

void main() {
  late MemoryStore store;
  late FakeServer server;
  late ApiClient client;
  late ProviderContainer container;

  setUp(() {
    store = MemoryStore();
    server = FakeServer(store);
    client = ApiClient(
      store: store,
      baseUrl: 'http://127.0.0.1:8080',
      adapter: server,
    );
    container = ProviderContainer(
      overrides: [
        tokenStoreProvider.overrideWithValue(store),
        apiClientProvider.overrideWithValue(client),
      ],
    );
    addTearDown(container.dispose);
  });

  SessionController controller() =>
      container.read(sessionControllerProvider.notifier);
  AsyncValue<Session?> state() => container.read(sessionControllerProvider);

  /// A phone that logged in earlier and last worked in Alpha, freshly started.
  Future<void> loggedIn({int? tenant = 1}) async {
    store
      ..token = 'r0'
      ..tenant = tenant
      ..cached = jsonEncode(server.profile);
    await controller().restore();
    server.sent.clear();
  }

  /// The server no longer accepts the access token the app holds.
  void expireAccess() => server.access = 'expired';

  group('interceptor', () {
    test('adds bearer token', () async {
      await loggedIn();
      await client.get('/api/home');
      expect(server.sent.single.authorization, 'Bearer a1');
    });

    test('refreshes once for parallel 401s', () async {
      await loggedIn();
      expireAccess();
      final answers = await Future.wait([
        client.get('/api/a'),
        client.get('/api/b'),
        client.get('/api/c'),
      ]);
      expect(answers, everyElement({'ok': true}));
      expect(server.calls('/api/auth/token'), 1);
    });

    test('refresh 401 logs out', () async {
      await loggedIn();
      expireAccess();
      server.refresh = 'somebody-else';
      await expectLater(client.get('/api/home'), throwsA(isA<Unauthorised>()));
      expect(store.token, isNull);
      expect(store.cached, isNull);
      expect(state().value, isNull);
      expect(state().hasError, isFalse);
    });

    test(
      'saves rotated refresh token before the retried request is sent',
      () async {
        await loggedIn();
        expireAccess();
        await client.get('/api/home');
        expect(store.token, 'r2');
        expect(server.sent.last.path, '/api/home');
        expect(server.sent.last.authorization, 'Bearer a2');
        expect(server.sent.last.store, 'r2');
      },
    );

    test(
      'a failed refresh for lack of network is shared and clears nothing',
      () async {
        await loggedIn();
        expireAccess();
        server.instead = (o) async =>
            o.path == '/api/auth/token' ? offline(o) : null;
        final calls = [
          client.get('/api/a'),
          client.get('/api/b'),
          client.get('/api/c'),
        ];
        await Future.wait([
          for (final c in calls) expectLater(c, throwsA(isA<Offline>())),
        ]);
        expect(server.calls('/api/auth/token'), 1);
        expect(store.token, 'r1');
        expect(state().value?.current?.name, 'Alpha');
      },
    );

    test(
      'a 401 that arrives after the refresh is retried with the new token',
      () async {
        await loggedIn();
        expireAccess();
        final held = Completer<void>();
        server.instead = (o) async {
          if (o.path != '/api/slow' || held.isCompleted) return null;
          await held.future;
          return FakeServer.json(401, null);
        };
        final slow = client.get('/api/slow');
        await client.get('/api/home');
        held.complete();
        expect(await slow, {'ok': true});
        expect(server.sent.last.authorization, 'Bearer a2');
        expect(server.calls('/api/auth/token'), 1);
      },
    );

    test('a form upload is sent again in full after a refresh', () async {
      await loggedIn();
      expireAccess();
      final form = FormData.fromMap({
        'name': 'Ravi',
        'photo': MultipartFile.fromString('picture-bytes', filename: 'a.jpg'),
      });
      await client.post('/api/upload', data: form);
      final uploads = server.sent
          .where((s) => s.path == '/api/upload')
          .toList();
      expect(uploads, hasLength(2));
      for (final upload in uploads) {
        expect(upload.body, allOf(contains('Ravi'), contains('picture-bytes')));
      }
    });

    test('waits 10 s to connect and 20 s for an answer', () async {
      await client.get('/api/home').catchError((_) => null);
      expect(server.sent.single.connectTimeout, const Duration(seconds: 10));
      expect(server.sent.single.receiveTimeout, const Duration(seconds: 20));
    });

    test('a retry is not retried again', () async {
      await loggedIn();
      server.instead = (o) async =>
          o.path == '/api/home' ? FakeServer.json(401, null) : null;
      await expectLater(client.get('/api/home'), throwsA(isA<Unauthorised>()));
      expect(server.calls('/api/home'), 2);
      expect(server.calls('/api/auth/token'), 1);
    });

    test('removed from the business during a refresh: the business is dropped, not the login', () async {
      await loggedIn();
      expireAccess();
      server.members.remove(1);
      await expectLater(client.get('/api/home'), throwsA(isA<Forbidden>()));
      expect(store.token, 'r1');
      expect(store.tenant, isNull);
      expect(state().value?.current, isNull);
      expect(state().value?.businesses.map((b) => b.tenantId), [2]);
    });

    test('no refresh attempt on a 401 from otp verify', () async {
      await loggedIn();
      await expectLater(
        controller().verifyOtp('9876543210', '000000'),
        throwsA(isA<Unauthorised>()),
      );
      expect(server.calls('/api/auth/token'), 0);
      expect(server.sent.single.authorization, isNull);
      expect(store.token, 'r1');
    });
  });

  group('errors', () {
    test('maps errors', () async {
      final expected = <int, Matcher>{
        400: isA<Invalid>().having((e) => e.message, 'message', 'Said so'),
        403: isA<Forbidden>(),
        404: isA<NotFound>(),
        409: isA<Invalid>(),
        429: isA<RateLimited>(),
        500: isA<Server>().having((e) => e.message, 'message', 'Said so'),
      };
      for (final entry in expected.entries) {
        server.instead = (o) async => FakeServer.error(entry.key, 'Said so');
        await expectLater(
          client.get('/api/home'),
          throwsA(entry.value),
          reason: '${entry.key}',
        );
      }
    });

    test('timeouts and lost connections are Offline', () async {
      for (final type in [
        DioExceptionType.connectionTimeout,
        DioExceptionType.sendTimeout,
        DioExceptionType.receiveTimeout,
        DioExceptionType.connectionError,
      ]) {
        server.instead = (o) async => offline(o, type);
        await expectLater(
          client.get('/api/home'),
          throwsA(isA<Offline>()),
          reason: '$type',
        );
      }
    });

    test(
      'an answer that is not what the server sends is an error, not a logout',
      () async {
        store
          ..token = 'r0'
          ..tenant = 1;
        server.instead = (o) async =>
            ResponseBody.fromString('<html>Wi-Fi login</html>', 200);
        await controller().restore();
        expect(state().error, isA<Server>());
        expect(store.token, 'r0');
      },
    );
  });

  group('session', () {
    test('no stored token means logged out, without any call', () async {
      await controller().restore();
      expect(state().value, isNull);
      expect(state().hasError, isFalse);
      expect(server.sent, isEmpty);
    });

    test('restores the last business', () async {
      store
        ..token = 'r0'
        ..tenant = 2;
      await controller().restore();
      final session = state().value!;
      expect(session.current?.name, 'Beta');
      expect(session.userName, 'Asha');
      expect(session.mobile, '9876543210');
      expect(session.superAdminContext, isFalse);
      expect(server.calls('/api/auth/token'), 1);
    });

    test('offline at start keeps login', () async {
      store
        ..token = 'r0'
        ..tenant = 1;
      server.instead = (o) async => offline(o);
      await controller().restore();
      expect(store.token, 'r0');
      expect(store.tenant, 1);
      expect(state().error, isA<Offline>());

      server.instead = null;
      await controller().restore();
      expect(state().value?.current?.name, 'Alpha');
    });

    test(
      'without a chosen business, restores from what login told it',
      () async {
        await controller().verifyOtp('9876543210', '123456');
        final restarted = ProviderContainer(
          overrides: [
            tokenStoreProvider.overrideWithValue(store),
            apiClientProvider.overrideWithValue(
              ApiClient(store: store, adapter: server),
            ),
          ],
        );
        addTearDown(restarted.dispose);
        server.sent.clear();
        final session = await restarted.read(sessionControllerProvider.future);
        expect(session!.current, isNull);
        expect(session.superAdminContext, isFalse);
        expect(session.businesses.map((b) => b.name), ['Alpha', 'Beta']);
        expect(server.sent, isEmpty);
      },
    );

    test('403 on the stored business falls back without logging out', () async {
      store
        ..token = 'r0'
        ..tenant = 1
        ..cached = jsonEncode(server.profile);
      server.members.remove(1);
      await controller().restore();
      expect(store.token, 'r0');
      expect(store.tenant, isNull);
      expect(state().value?.current, isNull);
      expect(state().value?.businesses.map((b) => b.name), ['Beta']);
    });

    test('401 at start clears everything', () async {
      store
        ..token = 'dead'
        ..tenant = 1
        ..cached = jsonEncode(server.profile);
      await controller().restore();
      expect(store.token, isNull);
      expect(state().value, isNull);
      expect(state().hasError, isFalse);
    });

    test('request and verify OTP, then choose', () async {
      await controller().requestOtp('9876543210');
      await controller().verifyOtp(
        '9876543210',
        '123456',
        deviceName: 'Redmi 12',
      );
      expect(server.sent.last.data?['deviceName'], 'Redmi 12');
      expect(store.token, 'r0');
      expect(state().value?.current, isNull);

      await controller().choose(2);
      expect(state().value?.current?.name, 'Beta');
      expect(store.token, 'r1');
      expect(store.tenant, 2);
    });

    test('choose(null) enters as super admin', () async {
      server.superAdmin = true;
      await loggedIn();
      await controller().choose(null);
      expect(state().value?.superAdminContext, isTrue);
      expect(state().value?.current, isNull);
      expect(store.tenant, isNull);
      await client.get('/api/home');
      expect(server.sent.last.authorization, 'Bearer a2');
    });

    test('choosing a refused business keeps the current one', () async {
      await loggedIn();
      server.members.remove(2);
      await expectLater(controller().choose(2), throwsA(isA<Forbidden>()));
      expect(state().value?.current?.name, 'Alpha');
      expect(state().value?.businesses.map((b) => b.name), ['Alpha']);
      await client.get('/api/home');
      expect(server.sent.last.authorization, 'Bearer a1');
    });

    test('choose during a 401 refresh: one token call at a time, newest token kept', () async {
      await loggedIn();
      expireAccess();
      final request = client
          .get('/api/home')
          .then<Object?>((v) => v, onError: (Object e) => e);
      // The refresh is on its way when the other business is chosen.
      while (server.inToken == 0) {
        await Future<void>.delayed(const Duration(milliseconds: 1));
      }
      await Future.wait([controller().choose(2), request]);
      expect(server.calls('/api/auth/token'), 2);
      expect(server.maxInToken, 1);
      expect(store.token, server.refresh);
      expect(store.tenant, 2);
      expect(state().value?.current?.name, 'Beta');
    });

    test(
      'a request made for one business is never retried in another',
      () async {
        await loggedIn();
        final held = Completer<void>();
        server.instead = (o) async {
          if (o.path != '/api/staff') return null;
          await held.future;
          return FakeServer.json(401, null);
        };
        final request = client.post('/api/staff', data: {'name': 'Ravi'});
        final refused = expectLater(request, throwsA(isA<Unauthorised>()));
        await controller().choose(2);
        held.complete();
        await refused;
        expect(server.calls('/api/staff'), 1);
      },
    );

    test('logout clears even when the server call fails', () async {
      await loggedIn();
      server.instead = (o) async => offline(o);
      await controller().logout();
      expect(server.calls('/api/auth/logout'), 1);
      expect(server.sent.single.authorization, isNull);
      expect(store.token, isNull);
      expect(store.cached, isNull);
      expect(state().value, isNull);
    });

    test('logout during a refresh leaves nothing behind', () async {
      await loggedIn();
      expireAccess();
      final reached = Completer<void>(), held = Completer<void>();
      server.instead = (o) async {
        if (o.path != '/api/auth/token') return null;
        reached.complete();
        await held.future;
        return null;
      };
      final request = client
          .get('/api/home')
          .then<Object?>((v) => v, onError: (Object e) => e);
      await reached.future;
      final logout = controller().logout();
      await Future<void>.delayed(const Duration(milliseconds: 20));
      expect(server.inToken, 1);
      expect(
        server.calls('/api/auth/logout'),
        0,
        reason: 'waits for the refresh',
      );
      held.complete();
      await Future.wait([logout, request]);
      expect(store.token, isNull);
      expect(state().value, isNull);
    });

    test('logout ends logged out even when the phone storage fails', () async {
      for (final break_ in <void Function()>[
        () => store.clearError = PlatformException(code: 'locked'),
        () => store.readError = PlatformException(code: 'locked'),
      ]) {
        store
          ..readError = null
          ..clearError = null;
        server.refresh = 'r0';
        await loggedIn();
        break_();
        await controller().logout();
        expect(state().value, isNull);
        expect(state().hasError, isFalse);
        server.access = 'unknown';
        await expectLater(
          client.get('/api/home'),
          throwsA(isA<Unauthorised>()),
        );
        expect(server.sent.last.authorization, isNull);
      }
    });
  });

  group('restore while the app is in use', () {
    /// Holds the answer to the first /me, computed as of when it was asked.
    (Future<void>, Completer<void>) holdFirstMe() {
      final reached = Completer<void>(), held = Completer<void>();
      server.instead = (o) async {
        if (o.path != '/api/auth/me' || reached.isCompleted) return null;
        final answer = server.answer(o);
        reached.complete();
        await held.future;
        return answer;
      };
      return (reached.future, held);
    }

    test('an older /me cannot overwrite a newer business choice', () async {
      await loggedIn();
      final (reached, held) = holdFirstMe();
      final restore = controller().restore();
      await reached;
      await controller().choose(2);
      held.complete();
      await restore;
      expect(state().value?.current?.name, 'Beta');
      expect(store.tenant, 2);
    });

    test(
      'an older /me that fails after a newer choice is not an error',
      () async {
        await loggedIn();
        final reached = Completer<void>(), held = Completer<void>();
        server.instead = (o) async {
          if (o.path != '/api/auth/me' || reached.isCompleted) return null;
          reached.complete();
          await held.future;
          return offline(o);
        };
        final restore = controller().restore();
        await reached.future;
        await controller().choose(2);
        held.complete();
        await restore;
        expect(state().hasError, isFalse);
        expect(state().value?.current?.name, 'Beta');
      },
    );

    test('an older /me cannot replace a user who logged in since', () async {
      await loggedIn();
      final (reached, held) = holdFirstMe();
      final restore = controller().restore();
      await reached;
      await controller().logout();
      server
        ..refresh = 'r0'
        ..userName = 'Ravi';
      await controller().verifyOtp('9123456789', '123456');
      held.complete();
      await restore;
      expect(state().value?.userName, 'Ravi');
      expect(store.cached, contains('Ravi'));
      expect(store.cached, isNot(contains('Asha')));
    });

    test('a restore during a choice does not switch back', () async {
      await loggedIn();
      final choose = controller().choose(2);
      await Future.wait([choose, controller().restore()]);
      expect(state().value?.current?.name, 'Beta');
      expect(store.tenant, 2);
      expect(server.tenant, 2);
    });

    test('two calls share one run', () async {
      await loggedIn();
      await Future.wait([controller().restore(), controller().restore()]);
      expect(server.calls('/api/auth/token'), 1);
      expect(server.calls('/api/auth/me'), 1);
    });
  });

  group('phone storage failures', () {
    test(
      'a storage that cannot be read now means logged out, and is kept',
      () async {
        store
          ..token = 'r0'
          ..tenant = 1
          ..readError = PlatformException(code: 'locked');
        await controller().restore();
        expect(state().value, isNull);
        expect(state().hasError, isFalse);
        expect(store.token, 'r0');
        expect(server.sent, isEmpty);
      },
    );

    test('an unreadable stored value is removed', () async {
      TestWidgetsFlutterBinding.ensureInitialized();
      for (final values in [
        {'staffbook.token': 'not json'},
        {'staffbook.token': '[1]'},
        {'staffbook.token': '{"refreshToken":5}'},
        {
          'staffbook.token': '{"refreshToken":"r0","tenantId":null}',
          'staffbook.profile': 'not json',
        },
        {
          'staffbook.token': '{"refreshToken":"r0","tenantId":null}',
          'staffbook.profile': '{}',
        },
      ]) {
        FlutterSecureStorage.setMockInitialValues(Map.of(values));
        final secure = SecureTokenStore();
        final fresh = ProviderContainer(
          overrides: [
            tokenStoreProvider.overrideWithValue(secure),
            apiClientProvider.overrideWithValue(
              ApiClient(store: secure, adapter: server),
            ),
          ],
        );
        expect(
          await fresh.read(sessionControllerProvider.future),
          isNull,
          reason: '$values',
        );
        expect(
          await const FlutterSecureStorage().readAll(),
          isEmpty,
          reason: '$values',
        );
        fresh.dispose();
      }
      expect(server.sent, isEmpty);
    });

    test(
      'a failed write during a refresh is a server error, and the login stays',
      () async {
        await loggedIn();
        expireAccess();
        store.writeError = PlatformException(code: 'full', message: 'value r2');
        await expectLater(
          client.get('/api/home'),
          throwsA(
            isA<Server>().having(
              (e) => e.message,
              'message',
              isNot(contains('r2')),
            ),
          ),
        );
        expect(store.token, 'r1');
        expect(state().value?.current?.name, 'Alpha');
      },
    );
  });

  test('the secure store keeps token, business and profile, and clears all of them', () async {
    TestWidgetsFlutterBinding.ensureInitialized();
    FlutterSecureStorage.setMockInitialValues({});
    final secure = SecureTokenStore();
    expect(await secure.refreshToken(), isNull);
    await secure.save('r1', 2);
    await secure.saveProfile('{}');
    expect(
      (
        await secure.refreshToken(),
        await secure.lastTenantId(),
        await secure.profile(),
      ),
      ('r1', 2, '{}'),
    );
    await secure.save('r2', null);
    expect(
      (await secure.refreshToken(), await secure.lastTenantId()),
      ('r2', null),
    );
    await secure.clear();
    expect((await secure.refreshToken(), await secure.profile()), (null, null));
  });

  test('the keychain item stays on this iPhone', () {
    expect(
      SecureTokenStore.defaultStorage.iOptions.toMap()['accessibility'],
      'first_unlock_this_device',
    );
  });

  group('API_BASE', () {
    test('release builds accept https only', () {
      expect(
        checkApiBase('https://api.example.com', isDebug: false),
        'https://api.example.com',
      );
      for (final bad in [
        'http://api.example.com',
        'http://127.0.0.1:8080',
        'api.example.com',
        '',
        'ftp://x',
      ]) {
        expect(
          () => checkApiBase(bad, isDebug: false),
          throwsStateError,
          reason: bad,
        );
      }
    });

    test('debug builds also accept http to this computer', () {
      for (final good in [
        'http://127.0.0.1:8080',
        'http://localhost:8080',
        'http://10.0.2.2:8080',
        'https://x.in',
      ]) {
        expect(checkApiBase(good, isDebug: true), good);
      }
      for (final bad in [
        'http://192.168.1.5:8080',
        'http://localhost.example.com',
        'http://127.0.0.1@evil.example',
      ]) {
        expect(
          () => checkApiBase(bad, isDebug: true),
          throwsStateError,
          reason: bad,
        );
      }
    });

    test('the client refuses it when it is built', () {
      expect(
        () => ApiClient(
          store: store,
          baseUrl: 'http://api.example.com',
          isDebug: false,
        ),
        throwsStateError,
      );
    });
  });
}
