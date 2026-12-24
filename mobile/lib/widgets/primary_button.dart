import 'package:flutter/material.dart';

import '../l10n/app_localizations.dart';

/// The main action of a screen. While [busy] it shows progress and ignores taps.
/// A null [onPressed] disables it.
class PrimaryButton extends StatelessWidget {
  const PrimaryButton({
    super.key,
    required this.label,
    required this.onPressed,
    this.busy = false,
  });

  final String label;
  final VoidCallback? onPressed;
  final bool busy;

  @override
  Widget build(BuildContext context) {
    return FilledButton(
      onPressed: busy ? null : onPressed,
      child: busy
          ? SizedBox.square(
              dimension: 20,
              child: CircularProgressIndicator(
                strokeWidth: 2,
                semanticsLabel:
                    '$label, ${AppLocalizations.of(context).loading}',
              ),
            )
          : Text(label, textAlign: TextAlign.center),
    );
  }
}
