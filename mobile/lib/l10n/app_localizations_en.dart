// ignore: unused_import
import 'package:intl/intl.dart' as intl;

import 'app_localizations.dart';

// ignore_for_file: type=lint

/// The translations for English (`en`).
class AppLocalizationsEn extends AppLocalizations {
  AppLocalizationsEn([String locale = 'en']) : super(locale);

  @override
  String get appName => 'StaffBook';

  @override
  String get loading => 'Loading';

  @override
  String buttonBusy(String label) {
    return '$label, loading';
  }

  @override
  String get retry => 'Try again';

  @override
  String get nothingHereYet => 'Nothing here yet';

  @override
  String get errorTitle => 'Something went wrong';

  @override
  String get offlineTitle => 'You are offline';

  @override
  String get offlineMessage => 'Check your internet connection and try again.';

  @override
  String get noPermissionTitle => 'No access';

  @override
  String get noPermissionMessage =>
      'You do not have permission to see this. Ask the business owner.';
}
