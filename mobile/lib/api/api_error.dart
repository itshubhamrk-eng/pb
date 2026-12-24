/// Why a call to the server did not work. `message` is the server's own text.
sealed class ApiError implements Exception {
  const ApiError();
}

/// No answer: no network, or too slow. Nothing about the login has changed.
class Offline extends ApiError {
  const Offline();
}

class Unauthorised extends ApiError {
  const Unauthorised();
}

class Forbidden extends ApiError {
  const Forbidden();
}

class NotFound extends ApiError {
  const NotFound();
}

class RateLimited extends ApiError {
  const RateLimited();
}

class Server extends ApiError {
  const Server(this.message);
  final String message;
}

class Invalid extends ApiError {
  const Invalid(this.message);
  final String message;
}
