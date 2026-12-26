import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../api/api_error.dart';
import '../auth/session_controller.dart';
import '../l10n/app_localizations.dart';
import '../theme/tokens.dart';
import '../widgets/confirm_log_out.dart';
import '../widgets/state_views.dart';

/// Shown while the login is being restored, and when that did not work.
class SplashScreen extends ConsumerWidget {
  const SplashScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final session = ref.watch(sessionControllerProvider);
    final controller = ref.read(sessionControllerProvider.notifier);
    return Scaffold(body: SafeArea(child: _body(context, session, controller)));
  }

  Widget _body(
    BuildContext context,
    AsyncValue<Object?> session,
    SessionController controller,
  ) {
    if (session.isLoading || !session.hasError) return const LoadingView();
    // The login is kept, so this is not the way to the login screen.
    if (session.error is Offline) {
      return OfflineView(onRetry: controller.restore);
    }
    final l10n = AppLocalizations.of(context);
    return Column(
      children: [
        Expanded(
          child: ErrorView(
            message: l10n.somethingWrong,
            onRetry: controller.restore,
          ),
        ),
        // A way out if trying again never helps.
        Padding(
          padding: const EdgeInsets.all(AppSpace.screen),
          child: TextButton(
            onPressed: () async {
              if (await confirmLogOut(context)) await controller.logout();
            },
            child: Text(l10n.logOut),
          ),
        ),
      ],
    );
  }
}
