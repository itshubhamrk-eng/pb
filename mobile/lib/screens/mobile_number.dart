import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../api/api_error.dart';
import '../auth/session_controller.dart';
import '../l10n/app_localizations.dart';
import '../router.dart';
import '../theme/tokens.dart';
import '../widgets/primary_button.dart';
import '../widgets/screen_body.dart';
import '../widgets/state_views.dart';
import 'labels.dart';

/// The name under which the server lists this phone's login.
final deviceNameProvider = Provider<String Function()>(
  (ref) =>
      () => Platform.isIOS ? 'iPhone' : 'Android phone',
);

/// The number a code was last sent to. Held in memory, and forgotten on logging in or out.
final otpMobileProvider = NotifierProvider<OtpMobile, String?>(OtpMobile.new);

class OtpMobile extends Notifier<String?> {
  @override
  String? build() {
    ref.watch(sessionControllerProvider.select((s) => s.value != null));
    return null;
  }

  void set(String mobile) => state = mobile;
}

/// Keeps ten digits, also of a filled-in or pasted number that has the country code or a leading zero.
class _MobileFormatter extends TextInputFormatter {
  @override
  TextEditingValue formatEditUpdate(
    TextEditingValue oldValue,
    TextEditingValue newValue,
  ) {
    var digits = newValue.text.replaceAll(RegExp(r'\D'), '');
    if (digits == newValue.text && digits.length <= 10) return newValue;
    if (newValue.text.trimLeft().startsWith('+91') ||
        (digits.length == 12 && digits.startsWith('91'))) {
      digits = digits.substring(2);
    } else if (digits.length == 11 && digits.startsWith('0')) {
      digits = digits.substring(1);
    }
    if (digits.length > 10) {
      // One more key on a full field changes nothing.
      if (oldValue.text.length == 10) return oldValue;
      digits = digits.substring(0, 10);
    }
    return TextEditingValue(
      text: digits,
      selection: TextSelection.collapsed(offset: digits.length),
    );
  }
}

class MobileNumberScreen extends ConsumerStatefulWidget {
  const MobileNumberScreen({super.key});

  @override
  ConsumerState<MobileNumberScreen> createState() => _MobileNumberScreenState();
}

class _MobileNumberScreenState extends ConsumerState<MobileNumberScreen> {
  late final _mobile = TextEditingController(text: ref.read(otpMobileProvider));
  bool _busy = false;
  bool _offline = false;
  Object? _error;

  bool get _complete => _mobile.text.length == 10;

  @override
  void dispose() {
    _mobile.dispose();
    super.dispose();
  }

  Future<void> _send() async {
    if (_busy || !_complete) return;
    setState(() {
      _busy = true;
      _offline = false;
      _error = null;
    });
    final mobile = _mobile.text;
    try {
      await ref.read(sessionControllerProvider.notifier).requestOtp(mobile);
      if (!mounted) return;
      ref.read(otpMobileProvider.notifier).set(mobile);
      context.go(Routes.otp);
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _busy = false;
        _offline = e is Offline;
        _error = e;
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final textTheme = Theme.of(context).textTheme;
    // The back key leaves the offline view before it leaves the app.
    return PopScope(
      canPop: !_offline,
      onPopInvokedWithResult: (popped, _) {
        if (!popped) setState(() => _offline = false);
      },
      child: Scaffold(
        body: _offline
            ? SafeArea(child: OfflineView(onRetry: _send))
            : ScreenBody(
                children: [
                  Text(l10n.mobileTitle, style: textTheme.headlineSmall),
                  const SizedBox(height: AppSpace.s16),
                  TextField(
                    controller: _mobile,
                    autofocus: true,
                    keyboardType: TextInputType.phone,
                    autofillHints: const [AutofillHints.telephoneNumber],
                    inputFormatters: [_MobileFormatter()],
                    maxLength: 10,
                    // Keeps the button under the field above the keyboard.
                    scrollPadding: const EdgeInsets.only(
                      bottom: AppSize.buttonHeight + AppSpace.s32 * 2,
                    ),
                    onChanged: (_) => setState(() => _error = null),
                    onSubmitted: (_) => _send(),
                    decoration: InputDecoration(
                      labelText: l10n.mobileLabel,
                      counterText: '',
                      prefixIcon: Container(
                        height: AppSize.touchTarget,
                        padding: const EdgeInsets.symmetric(
                          horizontal: AppSpace.s12,
                        ),
                        // As wide as the text, centred in the height.
                        child: Center(
                          widthFactor: 1,
                          child: Text(
                            l10n.countryCode,
                            style: textTheme.bodyLarge,
                          ),
                        ),
                      ),
                      errorText: _error == null
                          ? null
                          : _error is Invalid
                          ? l10n.invalidNumber
                          : errorMessage(l10n, _error!),
                      errorMaxLines: 5,
                    ),
                  ),
                  const SizedBox(height: AppSpace.s24),
                  PrimaryButton(
                    label: l10n.sendCode,
                    busy: _busy,
                    onPressed: _complete ? _send : null,
                  ),
                ],
              ),
      ),
    );
  }
}
