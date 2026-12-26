import 'package:flutter/painting.dart';

/// The StaffBook palette.
///
/// The attendance state colours ([present], [absent], [halfDay], [leave]) are
/// always shown together with a text label or letter, never as the only sign of
/// a state.
abstract final class AppColors {
  static const primary = Color(0xFF1F4FD8);
  static const primaryLight = Color(0xFFE8EEFC);
  static const background = Color(0xFFF6F7F9);
  static const surface = Color(0xFFFFFFFF);
  static const border = Color(0xFFE2E5EA);
  static const text = Color(0xFF171A21);
  static const secondaryText = Color(0xFF596170);
  static const success = Color(0xFF15803D);
  static const warning = Color(0xFFB45309);
  static const error = Color(0xFFB91C1C);

  static const present = success;
  static const absent = error;
  static const halfDay = warning;
  static const leave = primary;
}

abstract final class AppSpace {
  static const double s4 = 4;
  static const double s8 = 8;
  static const double s12 = 12;
  static const double s16 = 16;
  static const double s24 = 24;
  static const double s32 = 32;

  /// Padding around the content of a screen.
  static const double screen = s16;
}

abstract final class AppRadius {
  static const double card = 12;

  /// Buttons and inputs.
  static const double control = 10;
}

abstract final class AppSize {
  static const double buttonHeight = 52;
  static const double touchTarget = 48;
}
