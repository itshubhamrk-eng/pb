import 'dart:convert';
import 'dart:io';

import 'package:dio/dio.dart';
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:staffbook/api/api_client.dart';
import 'package:staffbook/app.dart';
import 'package:staffbook/auth/session_controller.dart';
import 'package:staffbook/auth/token_store.dart';
import 'package:staffbook/l10n/app_localizations.dart';
import 'package:staffbook/screens/mobile_number.dart';

final l10n = lookupAppLocalizations(const Locale('en'));

const userName = 'Asha Patil';
const mobile = '9876543210';
const longName = 'Shree Siddhivinayak Electricals and Hardware Trading Company';

class MemoryStore implements TokenStore {
  String? token;
  int? tenant;
  String? cached;

  @override
  Future<String?> refreshToken() async => token;
  @override
  Future<int?> lastTenantId() async => tenant;
  @override
  Future<String?> profile() async => cached;
  @override
  Future<void> save(String refreshToken, int? tenantId) async {
    token = refreshToken;
    tenant = tenantId;
  }

  @override
  Future<void> saveProfile(String profile) async => cached = profile;
  @override
  Future<void> clear() async {
    token = null;
    tenant = null;
    cached = null;
  }
}

/// Answers like the StaffBook server.
class FakeServer implements HttpClientAdapter {
  List<({int id, String name, String role})> businesses = [];
  bool superAdmin = false;
  bool offline = false;
  int? status;
  final forbidden = <int>{};
  final sent = <({String path, Object? data})>[];
  int? tenant;
  int issued = 0;

  int calls(String path) => sent.where((s) => s.path == path).length;

  Map<String, dynamic> get profile => {
    'user': {'id': 7, 'name': userName, 'mobile': mobile},
    'superAdmin': superAdmin,
    'businesses': [
      for (final b in businesses)
        {'tenantId': b.id, 'name': b.name, 'role': b.role},
    ],
  };

  Map<String, dynamic> get context {
    if (tenant == null) {
      return {'tenantId': null, 'name': null, 'role': 'SUPER_ADMIN'};
    }
    final b = businesses.firstWhere((b) => b.id == tenant);
    return {'tenantId': b.id, 'name': b.name, 'role': b.role};
  }

  @override
  Future<ResponseBody> fetch(
    RequestOptions options,
    Stream<Uint8List>? requestStream,
    Future<void>? cancelFuture,
  ) async {
    sent.add((path: options.path, data: options.data));
    if (offline) {
      throw DioException.connectionError(
        requestOptions: options,
        reason: 'no network',
      );
    }
    if (status != null) return _json(status!, {'message': 'raw server text'});
    switch (options.path) {
      case '/api/auth/otp/request':
        return _json(204, null);
      case '/api/auth/otp/verify':
        final data = options.data as Map;
        if (data['code'] != '123456') return _json(401, null);
        return _json(200, {...profile, 'refreshToken': 'r${++issued}'});
      case '/api/auth/token':
        final wanted = (options.data as Map)['tenantId'] as int?;
        if (forbidden.contains(wanted)) return _json(403, {});
        tenant = wanted;
        return _json(200, {
          'accessToken': 'a${++issued}',
          'refreshToken': 'r$issued',
          'expiresIn': 900,
          'context': context,
        });
      case '/api/auth/me':
        businesses.removeWhere((b) => forbidden.contains(b.id));
        return _json(200, {...profile, 'context': context});
      case '/api/auth/logout':
        return _json(204, null);
    }
    return _json(404, {});
  }

  static ResponseBody _json(int status, Object? body) =>
      ResponseBody.fromString(
        body == null ? '' : jsonEncode(body),
        status,
        headers: {
          Headers.contentTypeHeader: [Headers.jsonContentType],
        },
      );

  @override
  void close({bool force = false}) {}
}

late FakeServer server;
late MemoryStore store;

/// Every string shown on a screen, or read out for it.
Set<String> shownStrings(WidgetTester tester) {
  final found = <String>{};
  void add(String? s) {
    if (s != null && s.trim().isNotEmpty) found.add(s);
  }

  for (final w in tester.allWidgets) {
    if (w is Text) add(w.data ?? w.textSpan?.toPlainText());
    if (w is Tooltip) add(w.message ?? w.richMessage?.toPlainText());
    if (w is Semantics) add(w.properties.label);
  }
  return found;
}

final seen = <String>{};

Future<void> settle(WidgetTester tester) async {
  await tester.pumpAndSettle();
  seen.addAll(shownStrings(tester));
  expect(tester.takeException(), isNull);
}

Future<void> startApp(WidgetTester tester, {String? language = 'en'}) async {
  SharedPreferences.setMockInitialValues({'staffbook.language': ?language});
  await tester.pumpWidget(
    ProviderScope(
      // A new scope each time, as after a restart.
      key: UniqueKey(),
      overrides: [
        tokenStoreProvider.overrideWithValue(store),
        apiClientProvider.overrideWithValue(
          ApiClient(store: store, adapter: server),
        ),
        deviceNameProvider.overrideWithValue(() => 'Test phone'),
      ],
      child: const StaffBookApp(),
    ),
  );
  await settle(tester);
}

Future<void> tap(WidgetTester tester, Finder finder) async {
  await tester.ensureVisible(finder);
  await tester.pumpAndSettle();
  await tester.tap(finder);
  await settle(tester);
}

Future<void> back(WidgetTester tester) async {
  await tester.binding.handlePopRoute();
  await settle(tester);
}

Finder title(String name) =>
    find.descendant(of: find.byType(AppBar), matching: find.text(name));

Finder button(String label) => find.widgetWithText(FilledButton, label);

bool enabled(WidgetTester tester, Finder finder) =>
    tester.widget<ButtonStyleButton>(finder).onPressed != null;

Future<void> enter(WidgetTester tester, String text) async {
  await tester.enterText(find.byType(TextField), text);
  await settle(tester);
}

Future<void> toOtp(WidgetTester tester) async {
  await enter(tester, mobile);
  await tap(tester, button(l10n.sendCode));
}

Future<void> logIn(WidgetTester tester) async {
  await toOtp(tester);
  await enter(tester, '123456');
  await tap(tester, button(l10n.verify));
}

List<String> tabLabels(WidgetTester tester) => [
  for (final d
      in tester.widget<NavigationBar>(find.byType(NavigationBar)).destinations)
    (d as NavigationDestination).label,
];

/// Whether [s] is a value of app_en.arb, with its placeholders filled.
bool fromArb(String s) {
  final arb = jsonDecode(
    File('lib/l10n/app_en.arb').readAsStringSync(),
  ) as Map<String, dynamic>;
  final values = [
    for (final e in arb.entries)
      if (!e.key.startsWith('@')) e.value as String,
  ];
  final plain = values.where((v) => !v.contains('{')).map(RegExp.escape);
  final placeholders = {
    'label': '(?:${plain.join('|')})',
    'number': '\\+91\u00a0\\*{6}\\d{4}',
    'last4': r'\d{4}',
    'first': r'\d{5}',
    'last': r'\d{5}',
    'time': r'\d:\d\d',
  };
  return values.any((value) {
    final pattern = value.splitMapJoin(
      RegExp(r'\{(\w+)\}'),
      onMatch: (m) => placeholders[m[1]]!,
      onNonMatch: RegExp.escape,
    );
    return RegExp('^$pattern\$').hasMatch(s);
  });
}

const owner = (id: 1, name: 'Alpha Stores', role: 'OWNER');
const manager = (id: 2, name: 'Beta Traders', role: 'MANAGER');
const staff = (id: 3, name: longName, role: 'STAFF');

/// Goes through every screen and state of phase 1.
Future<void> tour(WidgetTester tester) async {
  server.businesses = [owner, manager, staff];
  server.superAdmin = true;

  await startApp(tester, language: null);
  await tap(tester, button(l10n.continueButton));

  server.status = 429;
  await toOtp(tester);
  server.status = 400;
  await tap(tester, button(l10n.sendCode));
  server.status = 500;
  await tap(tester, button(l10n.sendCode));
  server.status = null;
  server.offline = true;
  await tap(tester, button(l10n.sendCode));
  server.offline = false;
  await tap(tester, button(l10n.retry));

  await enter(tester, '000000');
  await tap(tester, button(l10n.verify));
  await tester.pump(const Duration(seconds: 31));
  await settle(tester);
  await enter(tester, '123456');
  await tap(tester, button(l10n.verify));

  // Switcher, then each role's home with each of its tabs.
  server.forbidden.add(manager.id);
  await tap(tester, find.text(manager.name));
  server.offline = true;
  await tap(tester, find.text(owner.name));
  server.offline = false;

  for (final entry in [l10n.roleSuperAdmin, owner.name, longName]) {
    await tap(tester, find.text(entry).first);
    for (final label in tabLabels(tester)) {
      await tap(tester, find.text(label).last);
    }
    await tap(tester, find.byTooltip(l10n.profile));
    await tap(tester, button(l10n.switchBusiness));
  }

  await tap(tester, find.byTooltip(l10n.profile));
  await tap(tester, find.widgetWithText(OutlinedButton, l10n.logOut));
  await tap(tester, find.widgetWithText(TextButton, l10n.cancel));
  await tap(tester, find.widgetWithText(OutlinedButton, l10n.logOut));
  await tap(tester, find.widgetWithText(TextButton, l10n.logOut));

  // Manager, unknown role, no business, and a start without network.
  server
    ..forbidden.clear()
    ..superAdmin = false
    ..businesses = [manager];
  await logIn(tester);
  for (final label in tabLabels(tester)) {
    await tap(tester, find.text(label).last);
  }
  server.offline = true;
  await startApp(tester);
  server.offline = false;
  server.status = 500;
  await tap(tester, button(l10n.retry));
  server.status = null;
  await tap(tester, button(l10n.retry));

  await store.clear();
  server.businesses = [(id: 9, name: 'Gamma', role: 'ACCOUNTANT')];
  await startApp(tester);
  await logIn(tester);

  await store.clear();
  server.businesses = [];
  await startApp(tester);
  await logIn(tester);
}

void main() {
  setUp(() {
    server = FakeServer()..businesses = [owner];
    store = MemoryStore();
    seen.clear();
  });

  testWidgets('first launch asks language, then mobile number', (tester) async {
    await startApp(tester, language: null);
    expect(find.text(l10n.chooseLanguage), findsOneWidget);
    expect(find.text(l10n.languageEnglish), findsOneWidget);

    await tap(tester, button(l10n.continueButton));
    expect(find.text(l10n.mobileTitle), findsOneWidget);
    final prefs = await SharedPreferences.getInstance();
    expect(prefs.getString('staffbook.language'), 'en');
    expect(
      tester.widget<MaterialApp>(find.byType(MaterialApp)).locale,
      const Locale('en'),
    );
  });

  testWidgets(
    'mobile number: 9 digits keeps the button disabled; 10 digits enables it',
    (tester) async {
      await startApp(tester);
      expect(find.text(l10n.countryCode), findsOneWidget);
      await enter(tester, '987654321');
      expect(enabled(tester, button(l10n.sendCode)), isFalse);
      await enter(tester, mobile);
      expect(enabled(tester, button(l10n.sendCode)), isTrue);

      // A filled-in or pasted number with the country code.
      await enter(tester, '+91 98765 43210');
      expect(find.text(mobile), findsOneWidget);
    },
  );

  testWidgets(
    'wrong code shows "Wrong or expired code" and stays on the OTP screen',
    (tester) async {
      await startApp(tester);
      await toOtp(tester);
      expect(find.text(l10n.codeSentTo('+91\u00a0******3210')), findsOneWidget);
      await enter(tester, '00000');
      expect(enabled(tester, button(l10n.verify)), isFalse);
      await enter(tester, '000000');
      await tap(tester, button(l10n.verify));

      expect(find.text('Wrong or expired code'), findsOneWidget);
      expect(find.text(l10n.codeTitle), findsOneWidget);
      expect(
        tester.widget<TextField>(find.byType(TextField)).controller!.text,
        isEmpty,
      );
      expect(server.sent.last.data, containsPair('deviceName', 'Test phone'));
    },
  );

  testWidgets('resend is enabled after a 30 second countdown', (tester) async {
    await startApp(tester);
    await toOtp(tester);
    Finder resend(String label) => find.widgetWithText(TextButton, label);

    expect(enabled(tester, resend(l10n.resendIn('0:30'))), isFalse);
    await tester.pump(const Duration(seconds: 3));
    expect(enabled(tester, resend(l10n.resendIn('0:27'))), isFalse);
    await tester.pump(const Duration(seconds: 27));
    expect(enabled(tester, resend(l10n.resendCode)), isTrue);

    server.status = 429;
    await tap(tester, resend(l10n.resendCode));
    expect(find.text(l10n.tooManyTries), findsOneWidget);
    expect(server.calls('/api/auth/otp/request'), 2);
    expect(enabled(tester, resend(l10n.resendIn('0:30'))), isFalse);
  });

  testWidgets('back from the OTP screen returns to the mobile number', (
    tester,
  ) async {
    await startApp(tester);
    await toOtp(tester);
    await back(tester);
    expect(find.text(l10n.mobileTitle), findsOneWidget);
    expect(find.text(mobile), findsOneWidget);

    await tap(tester, button(l10n.sendCode));
    await tap(tester, find.widgetWithText(TextButton, l10n.changeNumber));
    expect(find.text(l10n.mobileTitle), findsOneWidget);
  });

  for (final (role, tabs) in [
    (
      'OWNER',
      [
        l10n.tabHome,
        l10n.tabAttendance,
        l10n.tabStaff,
        l10n.tabSalary,
        l10n.tabMore,
      ],
    ),
    (
      'MANAGER',
      [l10n.tabHome, l10n.tabAttendance, l10n.tabLeave, l10n.tabMore],
    ),
    (
      'STAFF',
      [l10n.tabHome, l10n.tabAttendance, l10n.tabLeave, l10n.tabSalary],
    ),
  ]) {
    testWidgets(
      'one business goes straight to its home with the tabs of its role: $role',
      (tester) async {
        server.businesses = [(id: 1, name: 'Alpha Stores', role: role)];
        await startApp(tester);
        await logIn(tester);

        expect(find.text(l10n.chooseBusiness), findsNothing);
        expect(find.text('Alpha Stores'), findsNWidgets(2));
        expect(tabLabels(tester), tabs);
        expect(find.byTooltip(l10n.profile), findsOneWidget);
        expect(
          find.bySemanticsLabel(RegExp(l10n.switchBusiness)),
          findsNothing,
        );

        await tap(tester, find.text(l10n.tabAttendance));
        expect(find.text(l10n.nothingHereYet), findsOneWidget);
        // The tab is still selected after a look at the profile.
        await tap(tester, find.byTooltip(l10n.profile));
        await back(tester);
        expect(find.text(l10n.nothingHereYet), findsOneWidget);
        // Nothing to go back to: the system leaves the app.
        await back(tester);
        expect(find.byType(NavigationBar), findsOneWidget);
      },
    );
  }

  testWidgets('two businesses show the switcher; picking one opens its home', (
    tester,
  ) async {
    server.businesses = [owner, manager];
    await startApp(tester);
    await logIn(tester);
    expect(find.text(l10n.chooseBusiness), findsOneWidget);
    expect(find.text(l10n.current), findsNothing);
    expect(server.calls('/api/auth/token'), 0);

    await tap(tester, find.text(manager.name));
    expect(tabLabels(tester), hasLength(4));

    // The title opens the switcher; the current business is marked.
    await tap(tester, title(manager.name));
    expect(find.text(l10n.current), findsOneWidget);
    expect(find.byIcon(Icons.check_circle_outline), findsOneWidget);
    await back(tester);
    expect(find.byType(NavigationBar), findsOneWidget);
  });

  testWidgets('super admin entry opens the super admin tabs', (tester) async {
    server.superAdmin = true;
    await startApp(tester);
    await logIn(tester);
    expect(
      tester.getTopLeft(find.text(l10n.roleSuperAdmin)).dy,
      lessThan(tester.getTopLeft(find.text(owner.name)).dy),
    );

    await tap(tester, find.text(l10n.roleSuperAdmin));
    expect(tabLabels(tester), [
      l10n.tabHome,
      l10n.tabBusinesses,
      l10n.tabPayments,
      l10n.tabMore,
    ]);
  });

  testWidgets('super admin without a business goes straight to the home', (
    tester,
  ) async {
    server
      ..superAdmin = true
      ..businesses = [];
    await startApp(tester);
    await logIn(tester);
    expect(tabLabels(tester), hasLength(4));
  });

  testWidgets(
    '403 on choose (removed from business) returns to the switcher with a message',
    (tester) async {
      server
        ..businesses = [owner, manager]
        ..forbidden.add(manager.id);
      await startApp(tester);
      await logIn(tester);
      await tap(tester, find.text(manager.name));

      expect(find.text(l10n.accessRemoved), findsOneWidget);
      expect(find.text(l10n.chooseBusiness), findsOneWidget);
      expect(find.text(manager.name), findsNothing);
      expect(find.text(owner.name), findsOneWidget);
    },
  );

  testWidgets('no network on choose keeps the business and offers retry', (
    tester,
  ) async {
    server.businesses = [owner, manager];
    await startApp(tester);
    await logIn(tester);
    await tap(tester, find.text(owner.name));
    await tap(tester, title(owner.name));

    server.offline = true;
    await tap(tester, find.text(manager.name));
    expect(find.text(l10n.offlineMessage), findsOneWidget);
    expect(store.tenant, owner.id);
    server.offline = false;
    await tap(tester, find.widgetWithText(TextButton, l10n.retry));
    expect(find.byType(NavigationBar), findsOneWidget);
    expect(store.tenant, manager.id);
  });

  testWidgets(
    'no network on the OTP request shows the offline view with Retry',
    (tester) async {
      await startApp(tester);
      server.offline = true;
      await toOtp(tester);
      expect(find.text(l10n.offlineTitle), findsOneWidget);
      expect(button(l10n.retry), findsOneWidget);

      server.offline = false;
      await tap(tester, button(l10n.retry));
      expect(find.text(l10n.codeTitle), findsOneWidget);
    },
  );

  testWidgets('offline at restore shows the offline view; Retry restores', (
    tester,
  ) async {
    await startApp(tester);
    await logIn(tester);

    server.offline = true;
    await startApp(tester);
    expect(find.text(l10n.offlineTitle), findsOneWidget);
    expect(find.text(l10n.mobileTitle), findsNothing);
    expect(store.token, isNotNull);

    server.offline = false;
    await tap(tester, button(l10n.retry));
    expect(find.byType(NavigationBar), findsOneWidget);
    expect(find.text(l10n.mobileTitle), findsNothing);
  });

  testWidgets('a role the app does not know shows NoPermissionView', (
    tester,
  ) async {
    server.businesses = [(id: 1, name: 'Alpha Stores', role: 'ACCOUNTANT')];
    await startApp(tester);
    await logIn(tester);
    expect(find.text(l10n.noPermissionTitle), findsOneWidget);
    expect(find.byType(NavigationBar), findsNothing);
    expect(find.byTooltip(l10n.profile), findsOneWidget);
  });

  testWidgets('logout asks to confirm, then shows the mobile number screen', (
    tester,
  ) async {
    await startApp(tester);
    await logIn(tester);
    await tap(tester, find.byTooltip(l10n.profile));
    expect(find.text(userName), findsOneWidget);
    expect(find.text('+91 98765 43210'), findsOneWidget);
    expect(button(l10n.switchBusiness), findsNothing);

    final logOut = find.widgetWithText(OutlinedButton, l10n.logOut);
    await tap(tester, logOut);
    expect(find.text(l10n.logOutQuestion), findsOneWidget);
    await tap(tester, find.widgetWithText(TextButton, l10n.cancel));
    expect(store.token, isNotNull);

    await tap(tester, logOut);
    await tap(tester, find.widgetWithText(TextButton, l10n.logOut));
    expect(find.text(l10n.mobileTitle), findsOneWidget);
    expect(find.text(mobile), findsNothing);
    expect(store.token, isNull);
  });

  testWidgets(
    'no hard-coded text: every Text in these screens matches a value in app_en.arb',
    (tester) async {
      final semantics = tester.ensureSemantics();
      await tour(tester);

      const material = DefaultMaterialLocalizations();
      final data = {
        userName,
        owner.name,
        manager.name,
        longName,
        'Gamma',
        // Said by Flutter itself, in the device's language.
        material.alertDialogLabel,
        material.modalBarrierDismissLabel,
        for (var n = 4; n <= 5; n++)
          for (var i = 1; i <= n; i++)
            material.tabLabel(tabIndex: i, tabCount: n),
      };
      expect(seen.where((s) => !data.contains(s) && !fromArb(s)), isEmpty);
      // The tour really reached the screens.
      expect(
        seen,
        containsAll([
          l10n.chooseLanguage,
          l10n.tooManyTries,
          l10n.invalidNumber,
          l10n.somethingWrong,
          l10n.wrongCode,
          l10n.accessRemoved,
          l10n.tabPayments,
          l10n.tabLeave,
          l10n.logOutQuestion,
          l10n.noPermissionTitle,
          l10n.noBusinessMessage,
          l10n.offlineTitle,
          longName,
        ]),
      );
      expect(seen, isNot(contains('raw server text')));
      semantics.dispose();
    },
  );

  testWidgets(
    'text scale 2.0 on a 360x640 screen: no overflow on any of the screens',
    (tester) async {
      tester.view.physicalSize = const Size(360, 640);
      tester.view.devicePixelRatio = 1;
      tester.platformDispatcher.textScaleFactorTestValue = 2;
      addTearDown(tester.view.reset);
      addTearDown(tester.platformDispatcher.clearAllTestValues);

      // Every step of the tour fails on an overflow.
      await tour(tester);
      expect(seen, containsAll([l10n.logOutQuestion, longName]));
    },
  );

  // Last in this file: it loads the real font, which stays loaded.
  testWidgets('no tab label breaks inside a word on a small phone', (
    tester,
  ) async {
    final font = FontLoader('Noto Sans')
      ..addFont(
        Future.value(
          ByteData.sublistView(
            File('assets/fonts/NotoSans-Medium.ttf').readAsBytesSync(),
          ),
        ),
      );
    await font.load();
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    addTearDown(tester.platformDispatcher.clearAllTestValues);

    for (final (width, scale) in [(360.0, 1.0), (360.0, 2.0), (320.0, 1.0)]) {
      tester.view.physicalSize = Size(width, 640);
      tester.platformDispatcher.textScaleFactorTestValue = scale;
      store = MemoryStore();
      await startApp(tester);
      await logIn(tester);
      for (final label in tabLabels(tester)) {
        final paragraph = tester.renderObject<RenderParagraph>(
          find.descendant(
            of: find.byType(NavigationBar),
            matching: find.text(label),
          ),
        );
        final lines = paragraph
            .getBoxesForSelection(
              TextSelection(baseOffset: 0, extentOffset: label.length),
            )
            .map((box) => box.top)
            .toSet();
        expect(lines, hasLength(1), reason: '$label at $width, $scale');
      }
    }
  });
}
