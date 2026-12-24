import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:staffbook/l10n/app_localizations.dart';
import 'package:staffbook/theme/theme.dart';
import 'package:staffbook/theme/tokens.dart';
import 'package:staffbook/widgets/primary_button.dart';
import 'package:staffbook/widgets/state_views.dart';

Widget host(Widget child, {double textScale = 1}) => MaterialApp(
  theme: buildTheme(),
  localizationsDelegates: AppLocalizations.localizationsDelegates,
  supportedLocales: AppLocalizations.supportedLocales,
  builder: (context, app) => MediaQuery(
    data: MediaQuery.of(context)
        .copyWith(textScaler: TextScaler.linear(textScale)),
    child: app!,
  ),
  home: Scaffold(body: child),
);

void main() {
  test('colour tokens are the spec colours', () {
    expect(AppColors.primary, const Color(0xFF1F4FD8));
    expect(AppColors.primaryLight, const Color(0xFFE8EEFC));
    expect(AppColors.background, const Color(0xFFF6F7F9));
    expect(AppColors.surface, const Color(0xFFFFFFFF));
    expect(AppColors.border, const Color(0xFFE2E5EA));
    expect(AppColors.text, const Color(0xFF171A21));
    expect(AppColors.secondaryText, const Color(0xFF596170));
    expect(AppColors.success, const Color(0xFF15803D));
    expect(AppColors.warning, const Color(0xFFB45309));
    expect(AppColors.error, const Color(0xFFB91C1C));
    expect(AppColors.present, const Color(0xFF15803D));
    expect(AppColors.absent, const Color(0xFFB91C1C));
    expect(AppColors.halfDay, const Color(0xFFB45309));
    expect(AppColors.leave, const Color(0xFF1F4FD8));
  });

  test('spacing and corner tokens are the spec values', () {
    expect(
      [
        AppSpace.s4,
        AppSpace.s8,
        AppSpace.s12,
        AppSpace.s16,
        AppSpace.s24,
        AppSpace.s32,
      ],
      [4, 8, 12, 16, 24, 32],
    );
    expect(AppSpace.screen, 16);
    expect(AppRadius.card, 12);
    expect(AppRadius.control, 10);
  });

  test('theme colours, font, cards, inputs, buttons and dividers', () {
    final t = buildTheme();
    final scheme = t.colorScheme;
    expect(scheme.primary, const Color(0xFF1F4FD8));
    expect(scheme.primaryContainer, const Color(0xFFE8EEFC));
    expect(scheme.surface, const Color(0xFFFFFFFF));
    expect(scheme.outline, const Color(0xFFE2E5EA));
    expect(scheme.onSurface, const Color(0xFF171A21));
    expect(scheme.onSurfaceVariant, const Color(0xFF596170));
    expect(scheme.error, const Color(0xFFB91C1C));
    expect(scheme.surfaceTint, Colors.transparent);
    expect(t.scaffoldBackgroundColor, const Color(0xFFF6F7F9));
    expect(t.textTheme.bodyLarge!.fontFamily, 'Noto Sans');
    expect(t.textTheme.bodyLarge!.fontFamilyFallback, ['Noto Sans Devanagari']);

    final card = t.cardTheme.shape! as RoundedRectangleBorder;
    expect(card.borderRadius, BorderRadius.circular(12));
    expect(card.side.width, 1);
    expect(card.side.color, const Color(0xFFE2E5EA));
    expect(t.cardTheme.elevation, 0);
    // Card edges line up with headings and buttons on the screen padding.
    expect(t.cardTheme.margin, EdgeInsets.zero);

    final input = t.inputDecorationTheme.enabledBorder! as OutlineInputBorder;
    expect(input.borderRadius, BorderRadius.circular(10));
    expect(input.borderSide.color, const Color(0xFFE2E5EA));

    final button = t.filledButtonTheme.style!.shape!.resolve({})!;
    expect(
      (button as RoundedRectangleBorder).borderRadius,
      BorderRadius.circular(10),
    );
    expect(t.dividerTheme.color, const Color(0xFFE2E5EA));
  });

  test('every text slot is on the type scale', () {
    final t = buildTheme();
    final text = t.textTheme;
    final sizes = <TextStyle?, double>{
      text.displayLarge: 28,
      text.displayMedium: 28,
      text.displaySmall: 28,
      text.headlineLarge: 28,
      text.headlineMedium: 28,
      text.headlineSmall: 22,
      text.titleLarge: 22,
      text.titleMedium: 18,
      text.titleSmall: 16,
      text.bodyLarge: 16,
      text.bodyMedium: 16,
      text.bodySmall: 13,
      text.labelLarge: 16,
      text.labelMedium: 13,
      text.labelSmall: 13,
    };
    sizes.forEach((style, size) => expect(style!.fontSize, size));
    expect(t.appBarTheme.titleTextStyle!.fontSize, 22);
    expect(t.dialogTheme.titleTextStyle!.fontSize, 22);
    expect(t.dialogTheme.contentTextStyle!.fontSize, 16);
    expect(t.snackBarTheme.contentTextStyle!.fontSize, 16);
    expect(t.listTileTheme.titleTextStyle!.fontSize, 16);
    expect(t.listTileTheme.subtitleTextStyle!.fontSize, 13);
    expect(t.listTileTheme.leadingAndTrailingTextStyle!.fontSize, 13);
  });

  testWidgets('primary button is 52 high', (tester) async {
    await tester.pumpWidget(
      host(
        Center(
          child: PrimaryButton(label: 'Save', onPressed: () {}),
        ),
      ),
    );
    expect(tester.getSize(find.byType(FilledButton)).height, 52);
  });

  testWidgets('primary button survives text scale 2.0', (tester) async {
    await tester.pumpWidget(
      host(
        Center(
          child: SizedBox(
            width: 160,
            child: PrimaryButton(label: 'Save and continue', onPressed: () {}),
          ),
        ),
        textScale: 2,
      ),
    );
    expect(tester.takeException(), isNull);
    // Clipped or wrapped text raises nothing, so check the geometry.
    final button = tester.getRect(find.byType(FilledButton));
    final label = tester.getRect(find.text('Save and continue'));
    expect(button.height, greaterThan(52));
    expect(button.contains(label.topLeft), isTrue);
    expect(button.contains(label.bottomRight), isTrue);
  });

  testWidgets('busy primary button shows progress and ignores taps', (
    tester,
  ) async {
    var taps = 0;
    await tester.pumpWidget(
      host(
        Center(
          child: PrimaryButton(
            label: 'Save',
            busy: true,
            onPressed: () => taps++,
          ),
        ),
      ),
    );
    await tester.tap(find.byType(FilledButton));
    expect(taps, 0);
    final spinner = tester.widget<CircularProgressIndicator>(
      find.byType(CircularProgressIndicator),
    );
    expect(spinner.semanticsLabel, 'Save, loading');
    expect(tester.getSize(find.byType(FilledButton)).height, 52);
  });

  testWidgets('error and offline views retry', (tester) async {
    var retries = 0;
    await tester.pumpWidget(
      host(ErrorView(message: 'Server said no', onRetry: () => retries++)),
    );
    expect(find.text('Server said no'), findsOneWidget);
    await tester.tap(find.byType(FilledButton));
    await tester.pumpWidget(host(OfflineView(onRetry: () => retries++)));
    await tester.tap(find.byType(FilledButton));
    expect(retries, 2);
  });

  testWidgets('state views fit a small phone at text scale 2.0', (
    tester,
  ) async {
    tester.view.physicalSize = const Size(320, 480);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    final views = <Widget>[
      const LoadingView(),
      const EmptyView(message: 'No employees have been added to this branch'),
      ErrorView(
        message: 'The server could not save the change',
        onRetry: () {},
      ),
      OfflineView(onRetry: () {}),
      const NoPermissionView(),
    ];
    for (final view in views) {
      await tester.pumpWidget(host(view, textScale: 2));
      expect(tester.takeException(), isNull, reason: '${view.runtimeType}');
    }
  });
}
