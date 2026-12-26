import 'package:flutter/foundation.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import 'auth/session_controller.dart';
import 'screens/business_switcher.dart';
import 'screens/labels.dart';
import 'screens/language.dart';
import 'screens/mobile_number.dart';
import 'screens/otp.dart';
import 'screens/profile.dart';
import 'screens/role_home.dart';
import 'screens/splash.dart';

abstract final class Routes {
  static const splash = '/';
  static const language = '/language';
  static const login = '/login';
  static const otp = '/otp';
  static const businesses = '/businesses';
  static const home = '/home';
  static const profile = '/profile';
}

/// Where the person belongs, when it is not at [location].
String? _redirect(Ref ref, String location) {
  final language = ref.read(languageProvider);
  final login = ref.read(sessionControllerProvider);
  String? to(String route) => location == route ? null : route;

  // Still restoring, or it did not work: the splash shows which.
  if (language.isLoading || login.isLoading || login.hasError) {
    return to(Routes.splash);
  }
  final session = login.value;
  if (session == null) {
    if (language.value == null) return to(Routes.language);
    if (location == Routes.login) return null;
    if (location == Routes.otp && ref.read(otpMobileProvider) != null) {
      return null;
    }
    return Routes.login;
  }
  final chosen = session.hasChosenContext;
  return switch (location) {
    Routes.businesses || Routes.profile => null,
    Routes.home when chosen => null,
    _ => chosen ? Routes.home : Routes.businesses,
  };
}

final routerProvider = Provider<GoRouter>((ref) {
  // Makes the router ask again whenever the login or the language changes.
  final changes = ValueNotifier(0);
  ref
    ..listen(sessionControllerProvider, (_, _) => changes.value++)
    ..listen(languageProvider, (_, _) => changes.value++);
  final router = GoRouter(
    refreshListenable: changes,
    redirect: (context, state) => _redirect(ref, state.matchedLocation),
    routes: [
      GoRoute(path: Routes.splash, builder: (_, _) => const SplashScreen()),
      GoRoute(path: Routes.language, builder: (_, _) => const LanguageScreen()),
      GoRoute(
        path: Routes.login,
        builder: (_, _) => const MobileNumberScreen(),
      ),
      GoRoute(path: Routes.otp, builder: (_, _) => const OtpScreen()),
      GoRoute(
        path: Routes.businesses,
        builder: (_, _) => const BusinessSwitcherScreen(),
      ),
      GoRoute(path: Routes.home, builder: (_, _) => const RoleHomeScreen()),
      GoRoute(path: Routes.profile, builder: (_, _) => const ProfileScreen()),
    ],
  );
  ref.onDispose(() {
    router.dispose();
    changes.dispose();
  });
  return router;
});
