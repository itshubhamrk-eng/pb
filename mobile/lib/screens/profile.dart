import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../auth/session_controller.dart';
import '../l10n/app_localizations.dart';
import '../router.dart';
import '../theme/tokens.dart';
import '../widgets/primary_button.dart';
import '../widgets/screen_body.dart';
import 'labels.dart';

class ProfileScreen extends ConsumerStatefulWidget {
  const ProfileScreen({super.key});

  @override
  ConsumerState<ProfileScreen> createState() => _ProfileScreenState();
}

class _ProfileScreenState extends ConsumerState<ProfileScreen> {
  bool _leaving = false;

  Future<void> _logOut() async {
    final l10n = AppLocalizations.of(context);
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (dialog) => AlertDialog(
        scrollable: true,
        title: Text(l10n.logOutQuestion),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(dialog).pop(false),
            child: Text(l10n.cancel),
          ),
          TextButton(
            style: TextButton.styleFrom(foregroundColor: AppColors.error),
            onPressed: () => Navigator.of(dialog).pop(true),
            child: Text(l10n.logOut),
          ),
        ],
      ),
    );
    if (confirmed != true || !mounted) return;
    setState(() => _leaving = true);
    // Always ends logged out, and the router then leaves this screen.
    await ref.read(sessionControllerProvider.notifier).logout();
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final textTheme = Theme.of(context).textTheme;
    final session = ref.watch(sessionControllerProvider).value;
    // The router is about to leave.
    if (session == null) return const Scaffold();

    void leave() =>
        context.go(session.hasChosenContext ? Routes.home : Routes.businesses);
    final mobile = session.mobile.length == 10
        ? l10n.formattedMobile(
            session.mobile.substring(0, 5),
            session.mobile.substring(5),
          )
        : session.mobile;
    final entries = [
      if (session.superAdmin) (name: l10n.roleSuperAdmin, role: null),
      for (final b in session.businesses)
        (name: b.name, role: roleLabel(l10n, b.role)),
    ];
    return PopScope(
      canPop: false,
      onPopInvokedWithResult: (popped, _) {
        if (!popped) leave();
      },
      child: Scaffold(
        appBar: AppBar(
          leading: IconButton(
            tooltip: l10n.back,
            icon: const BackButtonIcon(),
            onPressed: leave,
          ),
          title: Text(l10n.profile),
        ),
        body: ScreenBody(
          children: [
            Text(session.userName, style: textTheme.titleMedium),
            const SizedBox(height: AppSpace.s4),
            Text(mobile),
            const SizedBox(height: AppSpace.s24),
            if (entries.isNotEmpty) ...[
              Text(l10n.yourBusinesses, style: textTheme.titleSmall),
              const SizedBox(height: AppSpace.s8),
              for (final entry in entries)
                Card(
                  child: Padding(
                    padding: const EdgeInsets.all(AppSpace.s16),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(entry.name, style: textTheme.titleSmall),
                        if (entry.role != null)
                          Text(entry.role!, style: textTheme.bodySmall),
                      ],
                    ),
                  ),
                ),
              const SizedBox(height: AppSpace.s16),
            ],
            if (session.contextCount > 1) ...[
              PrimaryButton(
                label: l10n.switchBusiness,
                onPressed: () => context.go(Routes.businesses),
              ),
              const SizedBox(height: AppSpace.s12),
            ],
            OutlinedButton(
              style: OutlinedButton.styleFrom(foregroundColor: AppColors.error),
              onPressed: _leaving ? null : _logOut,
              child: _leaving
                  ? SizedBox.square(
                      dimension: 20,
                      child: CircularProgressIndicator(
                        strokeWidth: 2,
                        semanticsLabel: l10n.buttonBusy(l10n.logOut),
                      ),
                    )
                  : Text(l10n.logOut),
            ),
          ],
        ),
      ),
    );
  }
}
