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

  @override
  String get chooseLanguage => 'Choose language';

  @override
  String get languageEnglish => 'English';

  @override
  String get continueButton => 'Continue';

  @override
  String get mobileTitle => 'Enter your mobile number';

  @override
  String get mobileLabel => 'Mobile number';

  @override
  String get countryCode => '+91';

  @override
  String get sendCode => 'Send code';

  @override
  String get invalidNumber => 'Enter a valid mobile number.';

  @override
  String get tooManyTries =>
      'Too many tries. Wait a few minutes and try again.';

  @override
  String get somethingWrong => 'Something went wrong. Try again.';

  @override
  String get codeTitle => 'Enter the code';

  @override
  String codeSentTo(String number) {
    return 'We sent a 6-digit code to $number';
  }

  @override
  String maskedMobile(String last4) {
    return '+91 ******$last4';
  }

  @override
  String get changeNumber => 'Change number';

  @override
  String get codeLabel => '6-digit code';

  @override
  String get verify => 'Verify';

  @override
  String get wrongCode => 'Wrong or expired code';

  @override
  String resendIn(String time) {
    return 'Resend code in $time';
  }

  @override
  String get resendCode => 'Resend code';

  @override
  String get back => 'Back';

  @override
  String get chooseBusiness => 'Choose business';

  @override
  String get current => 'Current';

  @override
  String get accessRemoved => 'You no longer have access to that business';

  @override
  String get noBusinessMessage =>
      'You are not part of a business yet. Ask the owner to add your mobile number.';

  @override
  String get roleOwner => 'Owner';

  @override
  String get roleManager => 'Manager';

  @override
  String get roleStaff => 'Staff';

  @override
  String get roleSuperAdmin => 'Super admin';

  @override
  String get switchBusiness => 'Switch business';

  @override
  String get profile => 'Profile';

  @override
  String formattedMobile(String first, String last) {
    return '+91 $first $last';
  }

  @override
  String get yourBusinesses => 'Your businesses';

  @override
  String get logOut => 'Log out';

  @override
  String get logOutQuestion => 'Log out of StaffBook?';

  @override
  String get cancel => 'Cancel';

  @override
  String get tabHome => 'Home';

  @override
  String get tabAttendance => 'Attendance';

  @override
  String get tabStaff => 'Staff';

  @override
  String get tabSalary => 'Salary';

  @override
  String get tabLeave => 'Leave';

  @override
  String get tabBusinesses => 'Businesses';

  @override
  String get tabPayments => 'Payments';

  @override
  String get tabMore => 'More';
}
