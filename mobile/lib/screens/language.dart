import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../l10n/app_localizations.dart';
import '../theme/tokens.dart';
import '../widgets/primary_button.dart';
import '../widgets/screen_body.dart';

const _languageKey = 'staffbook.language';

/// The languages offered, each by its code. Phase 6 adds Hindi and Marathi here.
final _languages = <String, String Function(AppLocalizations)>{
  'en': (l10n) => l10n.languageEnglish,
};

/// The chosen language code; data null until one has been chosen on this phone.
final languageProvider = AsyncNotifierProvider<LanguageController, String?>(
  LanguageController.new,
  retry: (_, _) => null,
);

class LanguageController extends AsyncNotifier<String?> {
  @override
  Future<String?> build() async {
    final saved = (await SharedPreferences.getInstance()).getString(
      _languageKey,
    );
    return _languages.containsKey(saved) ? saved : null;
  }

  Future<void> choose(String code) async {
    final preferences = await SharedPreferences.getInstance();
    await preferences.setString(_languageKey, code);
    state = AsyncData(code);
  }
}

class LanguageScreen extends ConsumerStatefulWidget {
  const LanguageScreen({super.key});

  @override
  ConsumerState<LanguageScreen> createState() => _LanguageScreenState();
}

class _LanguageScreenState extends ConsumerState<LanguageScreen> {
  String _selected = _languages.keys.first;

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    return Scaffold(
      body: ScreenBody(
        children: [
          Text(
            l10n.chooseLanguage,
            style: Theme.of(context).textTheme.headlineSmall,
          ),
          const SizedBox(height: AppSpace.s16),
          RadioGroup<String>(
            groupValue: _selected,
            onChanged: (code) => setState(() => _selected = code!),
            child: Card(
              child: Column(
                children: [
                  for (final language in _languages.entries)
                    RadioListTile<String>(
                      value: language.key,
                      title: Text(language.value(l10n)),
                    ),
                ],
              ),
            ),
          ),
          const SizedBox(height: AppSpace.s24),
          PrimaryButton(
            label: l10n.continueButton,
            onPressed: () =>
                ref.read(languageProvider.notifier).choose(_selected),
          ),
        ],
      ),
    );
  }
}
