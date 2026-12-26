import '../api/api_error.dart';
import '../auth/session.dart';
import '../l10n/app_localizations.dart';

/// Null for a role this version of the app does not know.
String? roleLabel(AppLocalizations l10n, String role) => switch (role) {
  'OWNER' => l10n.roleOwner,
  'MANAGER' => l10n.roleManager,
  'STAFF' => l10n.roleStaff,
  _ => null,
};

/// The server's own text is not shown.
String errorMessage(AppLocalizations l10n, Object error) => switch (error) {
  Offline() => l10n.offlineMessage,
  RateLimited() => l10n.tooManyTries,
  _ => l10n.somethingWrong,
};

extension SessionContexts on Session {
  /// The places this person can work in: their businesses, and the super admin context.
  int get contextCount => businesses.length + (superAdmin ? 1 : 0);

  bool get hasChosenContext => current != null || superAdminContext;
}
