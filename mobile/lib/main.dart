import 'package:flutter/material.dart';

import 'l10n/app_localizations.dart';
import 'theme/theme.dart';
import 'widgets/state_views.dart';

void main() => runApp(const StaffBookApp());

class StaffBookApp extends StatelessWidget {
  const StaffBookApp({super.key});

  @override
  Widget build(BuildContext context) => MaterialApp(
    onGenerateTitle: (context) => AppLocalizations.of(context).appName,
    theme: buildTheme(),
    localizationsDelegates: AppLocalizations.localizationsDelegates,
    supportedLocales: AppLocalizations.supportedLocales,
    home: const Scaffold(body: SafeArea(child: LoadingView())),
  );
}
