import 'dart:async';

import 'package:flutter/foundation.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:intl/intl.dart' as intl;

import 'app_localizations_en.dart';

// ignore_for_file: type=lint

/// Callers can lookup localized strings with an instance of AppLocalizations
/// returned by `AppLocalizations.of(context)`.
///
/// Applications need to include `AppLocalizations.delegate()` in their app's
/// `localizationDelegates` list, and the locales they support in the app's
/// `supportedLocales` list. For example:
///
/// ```dart
/// import 'l10n/app_localizations.dart';
///
/// return MaterialApp(
///   localizationsDelegates: AppLocalizations.localizationsDelegates,
///   supportedLocales: AppLocalizations.supportedLocales,
///   home: MyApplicationHome(),
/// );
/// ```
///
/// ## Update pubspec.yaml
///
/// Please make sure to update your pubspec.yaml to include the following
/// packages:
///
/// ```yaml
/// dependencies:
///   # Internationalization support.
///   flutter_localizations:
///     sdk: flutter
///   intl: any # Use the pinned version from flutter_localizations
///
///   # Rest of dependencies
/// ```
///
/// ## iOS Applications
///
/// iOS applications define key application metadata, including supported
/// locales, in an Info.plist file that is built into the application bundle.
/// To configure the locales supported by your app, you’ll need to edit this
/// file.
///
/// First, open your project’s ios/Runner.xcworkspace Xcode workspace file.
/// Then, in the Project Navigator, open the Info.plist file under the Runner
/// project’s Runner folder.
///
/// Next, select the Information Property List item, select Add Item from the
/// Editor menu, then select Localizations from the pop-up menu.
///
/// Select and expand the newly-created Localizations item then, for each
/// locale your application supports, add a new item and select the locale
/// you wish to add from the pop-up menu in the Value field. This list should
/// be consistent with the languages listed in the AppLocalizations.supportedLocales
/// property.
abstract class AppLocalizations {
  AppLocalizations(String locale)
    : localeName = intl.Intl.canonicalizedLocale(locale.toString());

  final String localeName;

  static AppLocalizations of(BuildContext context) {
    return Localizations.of<AppLocalizations>(context, AppLocalizations)!;
  }

  static const LocalizationsDelegate<AppLocalizations> delegate =
      _AppLocalizationsDelegate();

  /// A list of this localizations delegate along with the default localizations
  /// delegates.
  ///
  /// Returns a list of localizations delegates containing this delegate along with
  /// GlobalMaterialLocalizations.delegate, GlobalCupertinoLocalizations.delegate,
  /// and GlobalWidgetsLocalizations.delegate.
  ///
  /// Additional delegates can be added by appending to this list in
  /// MaterialApp. This list does not have to be used at all if a custom list
  /// of delegates is preferred or required.
  static const List<LocalizationsDelegate<dynamic>> localizationsDelegates =
      <LocalizationsDelegate<dynamic>>[
        delegate,
        GlobalMaterialLocalizations.delegate,
        GlobalCupertinoLocalizations.delegate,
        GlobalWidgetsLocalizations.delegate,
      ];

  /// A list of this localizations delegate's supported locales.
  static const List<Locale> supportedLocales = <Locale>[Locale('en')];

  /// Name of the app
  ///
  /// In en, this message translates to:
  /// **'StaffBook'**
  String get appName;

  /// Shown under the progress circle
  ///
  /// In en, this message translates to:
  /// **'Loading'**
  String get loading;

  /// Screen reader label of a button that is working
  ///
  /// In en, this message translates to:
  /// **'{label}, loading'**
  String buttonBusy(String label);

  /// Button that tries the failed action again
  ///
  /// In en, this message translates to:
  /// **'Try again'**
  String get retry;

  /// Title of an empty screen or tab
  ///
  /// In en, this message translates to:
  /// **'Nothing here yet'**
  String get nothingHereYet;

  /// Title of the error view
  ///
  /// In en, this message translates to:
  /// **'Something went wrong'**
  String get errorTitle;

  /// Title when there is no internet
  ///
  /// In en, this message translates to:
  /// **'You are offline'**
  String get offlineTitle;

  /// Message when there is no internet
  ///
  /// In en, this message translates to:
  /// **'Check your internet connection and try again.'**
  String get offlineMessage;

  /// Title when the person may not see a screen
  ///
  /// In en, this message translates to:
  /// **'No access'**
  String get noPermissionTitle;

  /// Message when the person may not see a screen
  ///
  /// In en, this message translates to:
  /// **'You do not have permission to see this. Ask the business owner.'**
  String get noPermissionMessage;

  /// Title of the language screen
  ///
  /// In en, this message translates to:
  /// **'Choose language'**
  String get chooseLanguage;

  /// Name of the English language, in English
  ///
  /// In en, this message translates to:
  /// **'English'**
  String get languageEnglish;

  /// Button that goes to the next screen
  ///
  /// In en, this message translates to:
  /// **'Continue'**
  String get continueButton;

  /// Heading of the login screen
  ///
  /// In en, this message translates to:
  /// **'Enter your mobile number'**
  String get mobileTitle;

  /// Label of the mobile number field
  ///
  /// In en, this message translates to:
  /// **'Mobile number'**
  String get mobileLabel;

  /// Country code shown before the mobile number
  ///
  /// In en, this message translates to:
  /// **'+91'**
  String get countryCode;

  /// Button that sends the login code by SMS
  ///
  /// In en, this message translates to:
  /// **'Send code'**
  String get sendCode;

  /// The server refused the mobile number
  ///
  /// In en, this message translates to:
  /// **'Enter a valid mobile number.'**
  String get invalidNumber;

  /// Rate limit message
  ///
  /// In en, this message translates to:
  /// **'Too many tries. Wait a few minutes and try again.'**
  String get tooManyTries;

  /// Any other failure
  ///
  /// In en, this message translates to:
  /// **'Something went wrong. Try again.'**
  String get somethingWrong;

  /// Heading of the code screen
  ///
  /// In en, this message translates to:
  /// **'Enter the code'**
  String get codeTitle;

  /// Where the code went
  ///
  /// In en, this message translates to:
  /// **'We sent a 6-digit code to {number}'**
  String codeSentTo(String number);

  /// Mobile number with all but the last four digits hidden
  ///
  /// In en, this message translates to:
  /// **'+91 ******{last4}'**
  String maskedMobile(String last4);

  /// Goes back to the mobile number screen
  ///
  /// In en, this message translates to:
  /// **'Change number'**
  String get changeNumber;

  /// Label of the code field
  ///
  /// In en, this message translates to:
  /// **'6-digit code'**
  String get codeLabel;

  /// Button that checks the code
  ///
  /// In en, this message translates to:
  /// **'Verify'**
  String get verify;

  /// The code was refused
  ///
  /// In en, this message translates to:
  /// **'Wrong or expired code'**
  String get wrongCode;

  /// Countdown before a new code can be asked for
  ///
  /// In en, this message translates to:
  /// **'Resend code in {time}'**
  String resendIn(String time);

  /// Button that sends a new code
  ///
  /// In en, this message translates to:
  /// **'Resend code'**
  String get resendCode;

  /// Tooltip of the back button
  ///
  /// In en, this message translates to:
  /// **'Back'**
  String get back;

  /// Title of the business switcher
  ///
  /// In en, this message translates to:
  /// **'Choose business'**
  String get chooseBusiness;

  /// Marks the business in use
  ///
  /// In en, this message translates to:
  /// **'Current'**
  String get current;

  /// The chosen business refused the person
  ///
  /// In en, this message translates to:
  /// **'You no longer have access to that business'**
  String get accessRemoved;

  /// Switcher of a person without a business
  ///
  /// In en, this message translates to:
  /// **'You are not part of a business yet. Ask the owner to add your mobile number.'**
  String get noBusinessMessage;

  /// Role of a person in a business
  ///
  /// In en, this message translates to:
  /// **'Owner'**
  String get roleOwner;

  /// Role of a person in a business
  ///
  /// In en, this message translates to:
  /// **'Manager'**
  String get roleManager;

  /// Role of a person in a business
  ///
  /// In en, this message translates to:
  /// **'Staff'**
  String get roleStaff;

  /// Role of the people who run StaffBook
  ///
  /// In en, this message translates to:
  /// **'Super admin'**
  String get roleSuperAdmin;

  /// Opens the business switcher
  ///
  /// In en, this message translates to:
  /// **'Switch business'**
  String get switchBusiness;

  /// Tooltip of the profile button and title of the profile screen
  ///
  /// In en, this message translates to:
  /// **'Profile'**
  String get profile;

  /// The person's own mobile number
  ///
  /// In en, this message translates to:
  /// **'+91 {first} {last}'**
  String formattedMobile(String first, String last);

  /// Heading of the list of businesses in the profile
  ///
  /// In en, this message translates to:
  /// **'Your businesses'**
  String get yourBusinesses;

  /// Button that ends the login
  ///
  /// In en, this message translates to:
  /// **'Log out'**
  String get logOut;

  /// Confirmation before logging out
  ///
  /// In en, this message translates to:
  /// **'Log out of StaffBook?'**
  String get logOutQuestion;

  /// Closes a dialog without doing anything
  ///
  /// In en, this message translates to:
  /// **'Cancel'**
  String get cancel;

  /// Bottom tab
  ///
  /// In en, this message translates to:
  /// **'Home'**
  String get tabHome;

  /// Bottom tab
  ///
  /// In en, this message translates to:
  /// **'Attendance'**
  String get tabAttendance;

  /// Bottom tab
  ///
  /// In en, this message translates to:
  /// **'Staff'**
  String get tabStaff;

  /// Bottom tab
  ///
  /// In en, this message translates to:
  /// **'Salary'**
  String get tabSalary;

  /// Bottom tab
  ///
  /// In en, this message translates to:
  /// **'Leave'**
  String get tabLeave;

  /// Bottom tab
  ///
  /// In en, this message translates to:
  /// **'Businesses'**
  String get tabBusinesses;

  /// Bottom tab
  ///
  /// In en, this message translates to:
  /// **'Payments'**
  String get tabPayments;

  /// Bottom tab
  ///
  /// In en, this message translates to:
  /// **'More'**
  String get tabMore;
}

class _AppLocalizationsDelegate
    extends LocalizationsDelegate<AppLocalizations> {
  const _AppLocalizationsDelegate();

  @override
  Future<AppLocalizations> load(Locale locale) {
    return SynchronousFuture<AppLocalizations>(lookupAppLocalizations(locale));
  }

  @override
  bool isSupported(Locale locale) =>
      <String>['en'].contains(locale.languageCode);

  @override
  bool shouldReload(_AppLocalizationsDelegate old) => false;
}

AppLocalizations lookupAppLocalizations(Locale locale) {
  // Lookup logic when only language code is specified.
  switch (locale.languageCode) {
    case 'en':
      return AppLocalizationsEn();
  }

  throw FlutterError(
    'AppLocalizations.delegate failed to load unsupported locale "$locale". This is likely '
    'an issue with the localizations generation tool. Please file an issue '
    'on GitHub with a reproducible sample app and the gen-l10n configuration '
    'that was used.',
  );
}
