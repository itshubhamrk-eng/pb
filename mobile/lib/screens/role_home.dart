import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../auth/session.dart';
import '../auth/session_controller.dart';
import '../l10n/app_localizations.dart';
import '../router.dart';
import '../theme/tokens.dart';
import '../widgets/screen_body.dart';
import '../widgets/state_views.dart';
import 'labels.dart';

/// The selected bottom tab. Back to the first one when the person or the business changes.
final selectedTabProvider = NotifierProvider<SelectedTab, int>(SelectedTab.new);

class SelectedTab extends Notifier<int> {
  @override
  int build() {
    ref.watch(
      sessionControllerProvider.select((s) {
        final session = s.value;
        return (
          session?.mobile,
          session?.current?.tenantId,
          session?.superAdminContext,
        );
      }),
    );
    return 0;
  }

  void select(int index) => state = index;
}

typedef _Tab = ({String label, IconData icon});

/// Empty for a role this version of the app does not know.
List<_Tab> _tabs(AppLocalizations l10n, String role) {
  final home = (label: l10n.tabHome, icon: Icons.home_outlined);
  final attendance = (
    label: l10n.tabAttendance,
    icon: Icons.event_available_outlined,
  );
  final leave = (label: l10n.tabLeave, icon: Icons.beach_access_outlined);
  final salary = (
    label: l10n.tabSalary,
    icon: Icons.account_balance_wallet_outlined,
  );
  final more = (label: l10n.tabMore, icon: Icons.more_horiz_outlined);
  return switch (role) {
    'SUPER_ADMIN' => [
      home,
      (label: l10n.tabBusinesses, icon: Icons.business_outlined),
      (label: l10n.tabPayments, icon: Icons.payments_outlined),
      more,
    ],
    'OWNER' => [
      home,
      attendance,
      (label: l10n.tabStaff, icon: Icons.people_outlined),
      salary,
      more,
    ],
    'MANAGER' => [home, attendance, leave, more],
    'STAFF' => [home, attendance, leave, salary],
    _ => const [],
  };
}

class RoleHomeScreen extends ConsumerWidget {
  const RoleHomeScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final session = ref.watch(sessionControllerProvider).value;
    // The router is about to leave.
    if (session == null || !session.hasChosenContext) return const Scaffold();

    final l10n = AppLocalizations.of(context);
    final business = session.current;
    final role = business?.role ?? 'SUPER_ADMIN';
    final name = business?.name ?? l10n.roleSuperAdmin;
    // The super admin context is already named by its title.
    final label = business == null ? null : roleLabel(l10n, role);
    final tabs = _tabs(l10n, role);
    final selected = ref.watch(selectedTabProvider);
    final index = selected < tabs.length ? selected : 0;

    final Widget body;
    if (tabs.isEmpty) {
      body = const NoPermissionView();
    } else if (index == 0) {
      body = _HomeTab(name: name, role: label);
    } else {
      body = const EmptyView();
    }

    return Scaffold(
      appBar: _appBar(context, session, name, label),
      body: SafeArea(child: body),
      bottomNavigationBar: tabs.isEmpty
          ? null
          : _WholeWords(
              labels: [for (final tab in tabs) tab.label],
              child: NavigationBar(
                selectedIndex: index,
                labelBehavior: NavigationDestinationLabelBehavior.alwaysShow,
                onDestinationSelected: ref
                    .read(selectedTabProvider.notifier)
                    .select,
                destinations: [
                  for (final tab in tabs)
                    NavigationDestination(
                      icon: Icon(tab.icon),
                      label: tab.label,
                    ),
                ],
              ),
            ),
    );
  }

  PreferredSizeWidget _appBar(
    BuildContext context,
    Session session,
    String name,
    String? role,
  ) {
    final l10n = AppLocalizations.of(context);
    final textTheme = Theme.of(context).textTheme;
    final switchable = session.contextCount > 1;
    Widget title = Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Flexible(
              child: Text(name, maxLines: 1, overflow: TextOverflow.ellipsis),
            ),
            if (switchable) const Icon(Icons.arrow_drop_down),
          ],
        ),
        if (role != null) Text(role, style: textTheme.bodySmall),
      ],
    );
    if (switchable) {
      title = Semantics(
        button: true,
        label: l10n.switchBusiness,
        child: InkWell(
          onTap: () => context.go(Routes.businesses),
          child: ConstrainedBox(
            constraints: const BoxConstraints(minHeight: AppSize.touchTarget),
            child: Align(
              alignment: AlignmentDirectional.centerStart,
              heightFactor: 1,
              child: title,
            ),
          ),
        ),
      );
    }
    // Two lines of large text need more than the usual height. 1.34 is the most an AppBar scales its title.
    final height = MediaQuery.textScalerOf(context)
        .clamp(maxScaleFactor: 1.34)
        .scale(kToolbarHeight);
    return AppBar(
      toolbarHeight: height,
      title: title,
      actions: [
        IconButton(
          tooltip: l10n.profile,
          icon: const Icon(Icons.account_circle_outlined),
          onPressed: () => context.go(Routes.profile),
        ),
      ],
    );
  }
}

/// Limits the text size under it to what keeps the longest of the tab [labels] on one line. A label is a single
/// word, and Flutter would otherwise break it in the middle.
class _WholeWords extends StatelessWidget {
  const _WholeWords({required this.labels, required this.child});

  final List<String> labels;
  final Widget child;

  @override
  Widget build(BuildContext context) {
    final style = Theme.of(context).navigationBarTheme.labelTextStyle!
        .resolve({});
    var widest = 0.0;
    for (final label in labels) {
      final painter = TextPainter(
        text: TextSpan(text: label, style: style),
        textDirection: Directionality.of(context),
      )..layout();
      if (painter.width > widest) widest = painter.width;
      painter.dispose();
    }
    final width =
        MediaQuery.sizeOf(context).width -
        MediaQuery.paddingOf(context).horizontal;
    // A pixel to spare against rounding.
    return MediaQuery.withClampedTextScaling(
      maxScaleFactor: (width / labels.length - 1) / widest,
      child: child,
    );
  }
}

class _HomeTab extends StatelessWidget {
  const _HomeTab({required this.name, required this.role});

  final String name;
  final String? role;

  @override
  Widget build(BuildContext context) {
    final textTheme = Theme.of(context).textTheme;
    return ScreenBody(
      children: [
        Card(
          child: Padding(
            padding: const EdgeInsets.all(AppSpace.s16),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(name, style: textTheme.titleMedium),
                if (role != null) ...[
                  const SizedBox(height: AppSpace.s4),
                  Text(role!, style: textTheme.bodySmall),
                ],
              ],
            ),
          ),
        ),
      ],
    );
  }
}
