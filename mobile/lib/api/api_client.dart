import 'package:dio/dio.dart';
import 'package:flutter/foundation.dart';

import '../auth/session.dart';
import '../auth/token_store.dart';
import 'api_error.dart';
import 'auth_api.dart';

const _apiBase = String.fromEnvironment(
  'API_BASE',
  defaultValue: 'http://127.0.0.1:8080',
);

/// The address of this computer, also as the Android emulator sees it.
const _localHosts = {'127.0.0.1', 'localhost', '10.0.2.2'};

/// Dart's HTTP client ignores Android's network security config, so the app itself has to refuse plain http.
String checkApiBase(String base, {required bool isDebug}) {
  final uri = Uri.tryParse(base);
  if (uri != null && uri.host.isNotEmpty) {
    if (uri.scheme == 'https') return base;
    if (isDebug && uri.scheme == 'http' && _localHosts.contains(uri.host)) {
      return base;
    }
  }
  throw StateError(
    'API_BASE must be an https address (debug builds also allow http to ${_localHosts.join(', ')}). '
    'Set it with --dart-define=API_BASE=https://...',
  );
}

const _generationKey = 'generation', _retriedKey = 'retried';

/// The connection to the server, and the only owner of the tokens in use.
///
/// The server replaces the refresh token on every use and logs the phone out when an old one comes back late, so
/// everything that reads or replaces it runs one at a time through [locked], and always starts from the stored one.
/// The access token is kept in memory only. Nothing here is logged.
class ApiClient {
  ApiClient({
    required this.store,
    String? baseUrl,
    HttpClientAdapter? adapter,
    bool isDebug = kDebugMode,
  }) : _dio = Dio(
         BaseOptions(
           baseUrl: checkApiBase(baseUrl ?? _apiBase, isDebug: isDebug),
           connectTimeout: const Duration(seconds: 10),
           receiveTimeout: const Duration(seconds: 20),
           // The server never redirects, and a redirect must not take a token somewhere else.
           followRedirects: false,
         ),
       ) {
    if (adapter != null) _dio.httpClientAdapter = adapter;
    _dio.interceptors.add(
      InterceptorsWrapper(onRequest: _onRequest, onError: _onError),
    );
  }

  final TokenStore store;
  final Dio _dio;
  late final AuthApi _auth = AuthApi(this);

  String? _access;
  int? _tenantId;

  /// Goes up when the login or the business changes, so that a request made before is not repeated after.
  int _generation = 0;

  Future<void> _queue = Future.value();
  Future<void>? _refreshing;
  String? _refreshingFor;

  /// The server issued tokens for this business; null is the super admin context.
  void Function(Business? context)? onContext;

  /// The server no longer allows this business (null: super admin).
  Future<void> Function(int? tenantId)? onRefused;

  /// The login is over and the store has been cleared.
  void Function()? onExpired;

  int get generation => _generation;

  /// Runs [action] after everything queued before it. [action] must not call [locked] again, nor make a request that
  /// needs the access token: its refresh would wait for this to end.
  Future<T> locked<T>(Future<T> Function() action) {
    final result = _queue.then((_) => action());
    _queue = result.then<void>((_) {}, onError: (Object _) {});
    return result;
  }

  /// Forgets the access token. Only inside [locked].
  void reset() {
    _access = null;
    _tenantId = null;
    _generation++;
  }

  /// Gets tokens for a business, or with null for the super admin context. Returns the business.
  Future<Business?> switchContext(int? tenantId) =>
      locked(() => _switch(tenantId));

  /// Gets tokens for the business last worked in, as stored when its turn comes: a choice made while this waited
  /// stays. Returns the [generation] that goes with the answer.
  Future<int> resumeContext() => locked(() async {
    final tenantId = await store.lastTenantId();
    if (tenantId != null) await _switch(tenantId);
    return _generation;
  });

  /// Anything that is not the server's answer (the phone's storage failing, say) is not a reason to log out.
  Future<Business?> _switch(int? tenantId) async {
    try {
      return await _exchange(tenantId);
    } on ApiError {
      rethrow;
    } catch (_) {
      // The cause is left out: it may quote what was being stored.
      throw const Server('The login could not be renewed on this phone');
    }
  }

  Future<Business?> _exchange(int? tenantId) async {
    final refresh = await store.refreshToken();
    if (refresh == null) {
      reset();
      onExpired?.call();
      throw const Unauthorised();
    }
    try {
      final issued = await _auth.token(refresh, tenantId);
      // Stored before the access token is used: the old refresh token is good for only two more minutes.
      await store.save(issued.refreshToken, issued.context?.tenantId);
      if (_access == null || _tenantId != issued.context?.tenantId) {
        _generation++;
      }
      _access = issued.accessToken;
      _tenantId = issued.context?.tenantId;
      onContext?.call(issued.context);
      return issued.context;
    } on Unauthorised {
      await store.clear();
      reset();
      onExpired?.call();
      rethrow;
    } on Forbidden {
      // A refusal does not use the refresh token up.
      if (_access != null && _tenantId == tenantId) reset();
      if (await store.lastTenantId() == tenantId) {
        await store.save(refresh, null);
      }
      await onRefused?.call(tenantId);
      rethrow;
    }
  }

  /// One refresh for all the requests that were refused with the same access token.
  Future<void> _refresh(String used) {
    final running = _refreshing;
    if (running != null && _refreshingFor == used) return running;
    final generation = _generation;
    _refreshingFor = used;
    return _refreshing =
        locked(() async {
          if (generation != _generation) throw const Unauthorised();
          if (_access == used) await _switch(_tenantId);
        }).whenComplete(() {
          if (_refreshingFor == used) {
            _refreshing = null;
            _refreshingFor = null;
          }
        });
  }

  /// The endpoints that take no access token; a 401 from them is a real answer.
  static bool _isPublic(RequestOptions options) {
    final path = options.uri.path;
    return path.contains('/api/auth/otp/') ||
        path.endsWith('/api/auth/token') ||
        path.endsWith('/api/auth/logout');
  }

  void _onRequest(RequestOptions options, RequestInterceptorHandler handler) {
    options.headers.remove('Authorization');
    if (_isPublic(options)) return handler.next(options);
    final made = options.extra[_generationKey];
    if (made != null && made != _generation) {
      return handler.reject(
        DioException(requestOptions: options, error: const Unauthorised()),
      );
    }
    options.extra[_generationKey] = _generation;
    if (_access != null &&
        options.uri.origin == Uri.parse(_dio.options.baseUrl).origin) {
      options.headers['Authorization'] = 'Bearer $_access';
    }
    handler.next(options);
  }

  Future<void> _onError(
    DioException error,
    ErrorInterceptorHandler handler,
  ) async {
    final options = error.requestOptions;
    final header = options.headers['Authorization'] as String?;
    if (error.response?.statusCode != 401 ||
        header == null ||
        options.extra[_retriedKey] == true ||
        options.extra[_generationKey] != _generation) {
      return handler.next(error);
    }
    try {
      await _refresh(header.substring('Bearer '.length));
    } catch (failure) {
      return handler.reject(error.copyWith(error: failure));
    }
    options.extra[_retriedKey] = true;
    final data = options.data;
    if (data is FormData) options.data = data.clone();
    try {
      handler.resolve(await _dio.fetch<Object?>(options));
    } on DioException catch (again) {
      handler.next(again);
    }
  }

  Future<Object?> get(String path, {Map<String, dynamic>? query}) =>
      send('GET', path, query: query);

  Future<Object?> post(String path, {Object? data}) =>
      send('POST', path, data: data);

  /// The decoded JSON answer. Throws [ApiError].
  Future<Object?> send(
    String method,
    String path, {
    Object? data,
    Map<String, dynamic>? query,
  }) async {
    try {
      final response = await _dio.request<Object?>(
        path,
        data: data,
        queryParameters: query,
        options: Options(method: method),
      );
      return response.data;
    } on DioException catch (e) {
      throw _toApiError(e);
    }
  }

  static Object _toApiError(DioException e) {
    final cause = e.error;
    if (cause is ApiError) return cause;
    switch (e.type) {
      case DioExceptionType.connectionTimeout:
      case DioExceptionType.sendTimeout:
      case DioExceptionType.receiveTimeout:
      case DioExceptionType.connectionError:
      case DioExceptionType.badCertificate:
        return const Offline();
      default:
    }
    final status = e.response?.statusCode;
    if (status == null) {
      // A connection that broke while the answer was coming, or an answer that could not be read.
      return e.type == DioExceptionType.unknown && cause is! FormatException
          ? const Offline()
          : const Server('');
    }
    final body = e.response?.data;
    final message = body is Map && body['message'] is String
        ? body['message'] as String
        : '';
    return switch (status) {
      401 => const Unauthorised(),
      403 => const Forbidden(),
      404 => const NotFound(),
      429 => const RateLimited(),
      >= 400 && < 500 => Invalid(message),
      _ => Server(message),
    };
  }
}
