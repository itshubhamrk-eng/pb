import 'package:flutter/material.dart';

import 'tokens.dart';

const _fontFamily = 'Noto Sans';
const _fontFallback = ['Noto Sans Devanagari'];

const _scheme = ColorScheme(
  brightness: Brightness.light,
  primary: AppColors.primary,
  onPrimary: AppColors.surface,
  primaryContainer: AppColors.primaryLight,
  onPrimaryContainer: AppColors.primary,
  secondary: AppColors.primary,
  onSecondary: AppColors.surface,
  secondaryContainer: AppColors.primaryLight,
  onSecondaryContainer: AppColors.primary,
  tertiary: AppColors.primary,
  onTertiary: AppColors.surface,
  tertiaryContainer: AppColors.primaryLight,
  onTertiaryContainer: AppColors.primary,
  error: AppColors.error,
  onError: AppColors.surface,
  errorContainer: AppColors.surface,
  onErrorContainer: AppColors.error,
  surface: AppColors.surface,
  onSurface: AppColors.text,
  onSurfaceVariant: AppColors.secondaryText,
  surfaceDim: AppColors.background,
  surfaceBright: AppColors.surface,
  surfaceContainerLowest: AppColors.surface,
  surfaceContainerLow: AppColors.surface,
  surfaceContainer: AppColors.surface,
  surfaceContainerHigh: AppColors.surface,
  surfaceContainerHighest: AppColors.background,
  outline: AppColors.border,
  outlineVariant: AppColors.border,
  inverseSurface: AppColors.text,
  onInverseSurface: AppColors.surface,
  inversePrimary: AppColors.primaryLight,
  surfaceTint: Colors.transparent,
);

TextStyle _style(
  double size,
  FontWeight weight, [
  Color color = AppColors.text,
]) => TextStyle(
  fontFamily: _fontFamily,
  fontFamilyFallback: _fontFallback,
  fontSize: size,
  fontWeight: weight,
  color: color,
);

/// The type scale. Every slot is set, so built-in widgets stay on it:
///
/// - key number 28: display*, headlineLarge, headlineMedium
/// - title 22 (screen and dialog titles): headlineSmall, titleLarge
/// - section 18: titleMedium
/// - body 16: titleSmall, bodyLarge, bodyMedium, labelLarge (buttons)
/// - caption 13: bodySmall, labelMedium, labelSmall
final _textTheme = TextTheme(
  displayLarge: _style(28, FontWeight.w700),
  displayMedium: _style(28, FontWeight.w700),
  displaySmall: _style(28, FontWeight.w700),
  headlineLarge: _style(28, FontWeight.w700),
  headlineMedium: _style(28, FontWeight.w700),
  headlineSmall: _style(22, FontWeight.w600),
  titleLarge: _style(22, FontWeight.w600),
  titleMedium: _style(18, FontWeight.w600),
  titleSmall: _style(16, FontWeight.w600),
  bodyLarge: _style(16, FontWeight.w400),
  bodyMedium: _style(16, FontWeight.w400),
  bodySmall: _style(13, FontWeight.w400, AppColors.secondaryText),
  labelLarge: _style(16, FontWeight.w600),
  labelMedium: _style(13, FontWeight.w500),
  labelSmall: _style(13, FontWeight.w500),
);

OutlineInputBorder _inputBorder(Color color, [double width = 1]) =>
    OutlineInputBorder(
      borderRadius: BorderRadius.circular(AppRadius.control),
      borderSide: BorderSide(color: color, width: width),
    );

ButtonStyle _buttonStyle(double minHeight) => ButtonStyle(
  minimumSize: WidgetStatePropertyAll(Size(AppSize.touchTarget, minHeight)),
  // The vertical padding only matters when large system text wraps a label.
  padding: const WidgetStatePropertyAll(
    EdgeInsets.symmetric(horizontal: AppSpace.s16, vertical: AppSpace.s8),
  ),
  shape: WidgetStatePropertyAll(
    RoundedRectangleBorder(
      borderRadius: BorderRadius.circular(AppRadius.control),
    ),
  ),
  textStyle: WidgetStatePropertyAll(_textTheme.labelLarge),
  visualDensity: VisualDensity.standard,
  tapTargetSize: MaterialTapTargetSize.padded,
);

ThemeData buildTheme() => ThemeData(
  useMaterial3: true,
  colorScheme: _scheme,
  fontFamily: _fontFamily,
  fontFamilyFallback: _fontFallback,
  textTheme: _textTheme,
  scaffoldBackgroundColor: AppColors.background,
  materialTapTargetSize: MaterialTapTargetSize.padded,
  visualDensity: VisualDensity.standard,
  appBarTheme: AppBarTheme(
    backgroundColor: AppColors.surface,
    foregroundColor: AppColors.text,
    surfaceTintColor: Colors.transparent,
    elevation: 0,
    scrolledUnderElevation: 0,
    titleTextStyle: _textTheme.titleLarge,
  ),
  dialogTheme: DialogThemeData(
    titleTextStyle: _textTheme.titleLarge,
    contentTextStyle: _textTheme.bodyLarge,
  ),
  snackBarTheme: SnackBarThemeData(
    contentTextStyle: _textTheme.bodyLarge!.copyWith(color: AppColors.surface),
  ),
  listTileTheme: ListTileThemeData(
    titleTextStyle: _textTheme.bodyLarge,
    subtitleTextStyle: _textTheme.bodySmall,
    leadingAndTrailingTextStyle: _textTheme.labelMedium,
  ),
  cardTheme: CardThemeData(
    // Edges on the screen padding; lists put their own gaps between cards.
    margin: EdgeInsets.zero,
    color: AppColors.surface,
    surfaceTintColor: Colors.transparent,
    elevation: 0,
    shape: RoundedRectangleBorder(
      borderRadius: BorderRadius.circular(AppRadius.card),
      side: const BorderSide(color: AppColors.border),
    ),
  ),
  // No letter spacing: five tabs share the width of a small phone.
  navigationBarTheme: NavigationBarThemeData(
    labelTextStyle: WidgetStateProperty.resolveWith(
      (states) => _textTheme.labelMedium!.copyWith(
        letterSpacing: 0,
        color: states.contains(WidgetState.selected)
            ? AppColors.text
            : AppColors.secondaryText,
      ),
    ),
  ),
  dividerTheme: const DividerThemeData(color: AppColors.border, thickness: 1),
  inputDecorationTheme: InputDecorationThemeData(
    filled: true,
    fillColor: AppColors.surface,
    border: _inputBorder(AppColors.border),
    enabledBorder: _inputBorder(AppColors.border),
    disabledBorder: _inputBorder(AppColors.border),
    focusedBorder: _inputBorder(AppColors.primary, 2),
    errorBorder: _inputBorder(AppColors.error),
    focusedErrorBorder: _inputBorder(AppColors.error, 2),
  ),
  filledButtonTheme: FilledButtonThemeData(
    style: _buttonStyle(AppSize.buttonHeight),
  ),
  outlinedButtonTheme: OutlinedButtonThemeData(
    style: _buttonStyle(AppSize.buttonHeight),
  ),
  textButtonTheme: TextButtonThemeData(
    style: _buttonStyle(AppSize.touchTarget),
  ),
);
