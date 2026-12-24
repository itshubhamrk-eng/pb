import 'package:flutter/material.dart';

import '../l10n/app_localizations.dart';
import '../theme/tokens.dart';
import 'primary_button.dart';

class LoadingView extends StatelessWidget {
  const LoadingView({super.key});

  @override
  Widget build(BuildContext context) {
    final loading = AppLocalizations.of(context).loading;
    return _StateLayout(
      children: [
        const CircularProgressIndicator(),
        const SizedBox(height: AppSpace.s16),
        Text(loading, textAlign: TextAlign.center),
      ],
    );
  }
}

class EmptyView extends StatelessWidget {
  const EmptyView({super.key, this.message});

  /// What to do about it, if there is anything to say.
  final String? message;

  @override
  Widget build(BuildContext context) => _MessageView(
    title: AppLocalizations.of(context).nothingHereYet,
    message: message,
  );
}

class ErrorView extends StatelessWidget {
  const ErrorView({super.key, required this.message, required this.onRetry});

  /// Already localised by the caller.
  final String message;
  final VoidCallback onRetry;

  @override
  Widget build(BuildContext context) => _MessageView(
    title: AppLocalizations.of(context).errorTitle,
    message: message,
    onRetry: onRetry,
  );
}

class OfflineView extends StatelessWidget {
  const OfflineView({super.key, required this.onRetry});

  final VoidCallback onRetry;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    return _MessageView(
      icon: Icons.cloud_off,
      title: l10n.offlineTitle,
      message: l10n.offlineMessage,
      onRetry: onRetry,
    );
  }
}

class NoPermissionView extends StatelessWidget {
  const NoPermissionView({super.key});

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    return _MessageView(
      icon: Icons.lock_outline,
      title: l10n.noPermissionTitle,
      message: l10n.noPermissionMessage,
    );
  }
}

class _MessageView extends StatelessWidget {
  const _MessageView({
    required this.title,
    this.message,
    this.icon,
    this.onRetry,
  });

  final String title;
  final String? message;
  final IconData? icon;
  final VoidCallback? onRetry;

  @override
  Widget build(BuildContext context) {
    final textTheme = Theme.of(context).textTheme;
    return _StateLayout(
      children: [
        if (icon != null) ...[
          Icon(icon, size: AppSpace.s32, color: AppColors.secondaryText),
          const SizedBox(height: AppSpace.s12),
        ],
        Text(title, style: textTheme.titleMedium, textAlign: TextAlign.center),
        if (message != null) ...[
          const SizedBox(height: AppSpace.s8),
          Text(
            message!,
            style: textTheme.bodyLarge!.copyWith(
              color: AppColors.secondaryText,
            ),
            textAlign: TextAlign.center,
          ),
        ],
        if (onRetry != null) ...[
          const SizedBox(height: AppSpace.s24),
          PrimaryButton(
            label: AppLocalizations.of(context).retry,
            onPressed: onRetry,
          ),
        ],
      ],
    );
  }
}

/// Centred, and scrollable so large system text never overflows.
class _StateLayout extends StatelessWidget {
  const _StateLayout({required this.children});

  final List<Widget> children;

  @override
  Widget build(BuildContext context) => Center(
    child: SingleChildScrollView(
      padding: const EdgeInsets.all(AppSpace.screen),
      child: Column(mainAxisSize: MainAxisSize.min, children: children),
    ),
  );
}
