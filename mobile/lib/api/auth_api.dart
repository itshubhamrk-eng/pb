import '../auth/session.dart';
import 'api_client.dart';
import 'api_error.dart';

/// The server's login endpoints. These do not store anything: that is the session controller's and [ApiClient]'s job.
class AuthApi {
  AuthApi(this._client);
  final ApiClient _client;

  Future<void> requestOtp(String mobile) =>
      _client.post('/api/auth/otp/request', data: {'mobile': mobile});

  Future<({String refreshToken, Session session})> verifyOtp(
    String mobile,
    String code,
    String deviceName,
  ) async {
    final answer = await _client.post(
      '/api/auth/otp/verify',
      data: {'mobile': mobile, 'code': code, 'deviceName': deviceName},
    );
    return _read(
      answer,
      (json) => (
        refreshToken: json['refreshToken'] as String,
        session: Session.fromJson(json),
      ),
    );
  }

  /// [tenantId] null asks for the super admin context, and the answer's context is then null.
  Future<({String accessToken, String refreshToken, Business? context})> token(
    String refreshToken,
    int? tenantId,
  ) async {
    final answer = await _client.post(
      '/api/auth/token',
      data: {'refreshToken': refreshToken, 'tenantId': tenantId},
    );
    return _read(
      answer,
      (json) => (
        accessToken: json['accessToken'] as String,
        refreshToken: json['refreshToken'] as String,
        context: _context(json['context']),
      ),
    );
  }

  Future<void> logout(String refreshToken) =>
      _client.post('/api/auth/logout', data: {'refreshToken': refreshToken});

  Future<Session> me() async {
    final answer = await _client.get('/api/auth/me');
    return _read(answer, (json) {
      final context = _context(json['context']);
      return Session.fromJson(json)
          .withContext(context, superAdminContext: context == null);
    });
  }

  static Business? _context(Object? json) {
    final context = json as Map<String, dynamic>;
    return context['tenantId'] == null ? null : Business.fromJson(context);
  }

  /// An answer of another shape (a Wi-Fi login page, say) is a server error like any other.
  static T _read<T>(Object? answer, T Function(Map<String, dynamic>) read) {
    try {
      return read(answer as Map<String, dynamic>);
    } on TypeError {
      throw const Server('');
    }
  }
}
