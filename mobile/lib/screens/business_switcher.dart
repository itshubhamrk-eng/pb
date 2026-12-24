import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../api/api_error.dart';
import '../auth/session.dart';
import '../auth/session_controller.dart';
import '../l10n/app_localizations.dart';
import '../router.dart';
import '../theme/tokens.dart';
import '../widgets/screen_body.dart';
import '../widgets/state_views.dart';
import 'labels.dart';

/// Where to work. With only one possible answer and none chosen yet, it is taken without asking.
class BusinessSwitcherScreen extends ConsumerStatefulWidget {
  const BusinessSwitcherScreen({super.key});

  @override
  ConsumerState<BusinessSwitcherScreen> createState() =>
      _BusinessSwitcherScreenState();
}

class _BusinessSwitcherScreenState
    extends ConsumerState<BusinessSwitcherScreen> {
  /// The row being chosen; a null [tenantId] is the super admin row.
  ({int? tenantId})? _choosing;

  /// Choosing the only context, so there is no list to show.
  bool _automatic = false;

  /// The business in use was refused elsewhere in the app.
  bool _removed = false;

  /// Opened with only one place to work, which is taken without showing the list.
  bool _onlyOne = false;

  /// What went wrong, and the row to try again.
  ({Object error, int? tenantId})? _failure;

  @override
  void initState() {
    super.initState();
    _removed = ref.read(sessionControllerProvider.notifier).takeAccessRemoved();
    final session = ref.read(sessionControllerProvider).value;
    if (session == null ||
        session.hasChosenContext ||
        session.contextCount != 1) {
      return;
    }
    _automatic = _onlyOne = true;
    final tenantId = session.superAdmin
        ? null
        : session.businesses.single.tenantId;
    _choosing = (tenantId: tenantId);
    WidgetsBinding.instance.addPostFrameCallback((_) => _choose(tenantId));
  }

  Future<void> _choose(int? tenantId) async {
    if (!mounted) return;
    setState(() {
      _choosing = (tenantId: tenantId);
      _failure = null;
    });
    try {
      await ref.read(sessionControllerProvider.notifier).choose(tenantId);
      if (!mounted) return;
      // The list, and so the notice on it, was never shown: say it on the way in.
      if (_removed && _onlyOne) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text(AppLocalizations.of(context).accessRemoved)),
        );
      }
      context.go(Routes.home);
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _choosing = null;
        _automatic = false;
        _failure = (error: e, tenantId: tenantId);
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    ref.listen(sessionControllerProvider, (_, _) {
      if (ref.read(sessionControllerProvider.notifier).takeAccessRemoved()) {
        setState(() => _removed = true);
      }
    });
    final session = ref.watch(sessionControllerProvider).value;
    final chosen = session?.hasChosenContext ?? false;
    final failure = _failure;
    final offline = failure?.error is Offline;
    final Widget body;
    if (session == null || _automatic) {
      body = const SafeArea(child: LoadingView());
    } else if (offline &&
        !session.hasChosenContext &&
        session.contextCount == 1) {
      // The automatic choice did not get through.
      body = SafeArea(
        child: OfflineView(onRetry: () => _choose(failure!.tenantId)),
      );
    } else {
      body = _list(l10n, session);
    }
    return PopScope(
      canPop: !chosen,
      onPopInvokedWithResult: (popped, _) {
        if (!popped) context.go(Routes.home);
      },
      child: Scaffold(
        appBar: AppBar(
          leading: chosen
              ? IconButton(
                  tooltip: l10n.back,
                  icon: const BackButtonIcon(),
                  onPressed: () => context.go(Routes.home),
                )
              : null,
          title: Text(l10n.chooseBusiness),
          actions: [
            IconButton(
              tooltip: l10n.profile,
              icon: const Icon(Icons.account_circle_outlined),
              onPressed: () => context.go(Routes.profile),
            ),
          ],
        ),
        body: body,
      ),
    );
  }

  Widget _list(AppLocalizations l10n, Session session) {
    final failure = _failure;
    return ScreenBody(
      children: [
        if (_removed && failure?.error is! Forbidden) ...[
          _FailureCard(message: l10n.accessRemoved),
          const SizedBox(height: AppSpace.s8),
        ],
        if (failure != null) ...[
          _FailureCard(
            message: failure.error is Forbidden
                ? l10n.accessRemoved
                : errorMessage(l10n, failure.error),
            onRetry: failure.error is Forbidden
                ? null
                : () => _choose(failure.tenantId),
          ),
          const SizedBox(height: AppSpace.s8),
        ],
        if (session.superAdmin) ...[
          _row(
            name: l10n.roleSuperAdmin,
            tenantId: null,
            current: session.superAdminContext,
          ),
          const SizedBox(height: AppSpace.s8),
        ],
        for (final b in session.businesses) ...[
          _row(
            name: b.name,
            role: roleLabel(l10n, b.role),
            tenantId: b.tenantId,
            current: session.current?.tenantId == b.tenantId,
          ),
          const SizedBox(height: AppSpace.s8),
        ],
        if (session.contextCount == 0)
          EmptyView(message: l10n.noBusinessMessage),
      ],
    );
  }

  Widget _row({
    required String name,
    String? role,
    required int? tenantId,
    required bool current,
  }) => _ContextRow(
    name: name,
    role: role,
    current: current,
    busy: _choosing != null && _choosing!.tenantId == tenantId,
    onTap: _choosing == null ? () => _choose(tenantId) : null,
  );
}

class _FailureCard extends StatelessWidget {
  const _FailureCard({required this.message, this.onRetry});

  final String message;
  final VoidCallback? onRetry;

  @override
  Widget build(BuildContext context) {
    final textTheme = Theme.of(context).textTheme;
    return Semantics(
      liveRegion: true,
      child: Card(
        child: Padding(
          padding: const EdgeInsets.all(AppSpace.s16),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                message,
                style: textTheme.bodyLarge!.copyWith(color: AppColors.error),
              ),
              if (onRetry != null)
                TextButton(
                  onPressed: onRetry,
                  child: Text(AppLocalizations.of(context).retry),
                ),
            ],
          ),
        ),
      ),
    );
  }
}

class _ContextRow extends StatelessWidget {
  const _ContextRow({
    required this.name,
    required this.role,
    required this.current,
    required this.busy,
    required this.onTap,
  });

  final String name;
  final String? role;
  final bool current;
  final bool busy;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final textTheme = Theme.of(context).textTheme;
    return Card(
      clipBehavior: Clip.antiAlias,
      child: MergeSemantics(
        child: Semantics(
          button: true,
          enabled: onTap != null,
          selected: current,
          child: InkWell(
            onTap: onTap,
            child: ConstrainedBox(
              constraints: const BoxConstraints(minHeight: AppSize.touchTarget),
              child: Padding(
                padding: const EdgeInsets.all(AppSpace.s16),
                child: Row(
                  children: [
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(name, style: textTheme.titleSmall),
                          if (role != null)
                            Text(role!, style: textTheme.bodySmall),
                          // An icon and a word, never a colour alone.
                          if (current)
                            Row(
                              children: [
                                const Icon(
                                  Icons.check_circle_outline,
                                  size: AppSpace.s16,
                                  color: AppColors.primary,
                                ),
                                const SizedBox(width: AppSpace.s4),
                                Flexible(
                                  child: Text(
                                    l10n.current,
                                    style: textTheme.labelMedium!.copyWith(
                                      color: AppColors.primary,
                                    ),
                                  ),
                                ),
                              ],
                            ),
                        ],
                      ),
                    ),
                    if (busy) ...[
                      const SizedBox(width: AppSpace.s12),
                      SizedBox.square(
                        dimension: 20,
                        child: CircularProgressIndicator(
                          strokeWidth: 2,
                          semanticsLabel: l10n.buttonBusy(name),
                        ),
                      ),
                    ],
                  ],
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }
}
