import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:staffbook/l10n/app_localizations.dart';
import 'package:staffbook/theme/theme.dart';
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
  test('theme carries the design tokens', () {
    final t = buildTheme();
    expect(t.colorScheme.primary, const Color(0xFF1F4FD8));
    expect(t.scaffoldBackgroundColor, const Color(0xFFF6F7F9));
    expect(t.textTheme.bodyLarge!.fontSize, 16);
    expect(t.textTheme.titleLarge!.fontSize, 22);
    expect(t.textTheme.titleMedium!.fontSize, 18);
    expect(t.textTheme.bodySmall!.fontSize, 13);
    expect(t.textTheme.headlineMedium!.fontSize, 28);
    expect(t.textTheme.bodyLarge!.fontFamily, 'Noto Sans');
    expect(t.textTheme.bodyLarge!.fontFamilyFallback, ['Noto Sans Devanagari']);
    expect(t.dividerTheme.color, const Color(0xFFE2E5EA));
    expect(t.cardTheme.elevation, 0);
    expect(t.colorScheme.surfaceTint, Colors.transparent);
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
    expect(find.byType(CircularProgressIndicator), findsOneWidget);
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
