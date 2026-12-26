import 'dart:async';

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
import 'mobile_number.dart';

const _resendSeconds = 30;

class OtpScreen extends ConsumerStatefulWidget {
  const OtpScreen({super.key});

  @override
  ConsumerState<OtpScreen> createState() => _OtpScreenState();
}

class _OtpScreenState extends ConsumerState<OtpScreen> {
  final _code = TextEditingController();
  // The router only comes here with a number.
  late final String _mobile = ref.read(otpMobileProvider) ?? '';
  Timer? _timer;
  int _wait = 0;
  bool _verifying = false;
  bool _resending = false;

  /// What the offline view's Retry repeats; null when online.
  VoidCallback? _retry;
  String? _error;

  @override
  void initState() {
    super.initState();
    _startCountdown();
  }

  @override
  void dispose() {
    _timer?.cancel();
    _code.dispose();
    super.dispose();
  }

  void _startCountdown() {
    _timer?.cancel();
    _wait = _resendSeconds;
    _timer = Timer.periodic(const Duration(seconds: 1), (timer) {
      // The tick counts the seconds missed while the phone held the app back.
      final left = _resendSeconds - timer.tick;
      if (left <= 0) timer.cancel();
      setState(() => _wait = left < 0 ? 0 : left);
    });
  }

  Future<void> _verify() async {
    if (_verifying || _code.text.length != 6) return;
    setState(() {
      _verifying = true;
      _retry = null;
      _error = null;
    });
    try {
      await ref
          .read(sessionControllerProvider.notifier)
          .verifyOtp(
            _mobile,
            _code.text,
            deviceName: ref.read(deviceNameProvider)(),
          );
      // Logged in: the router moves on.
    } catch (e) {
      if (!mounted) return;
      final l10n = AppLocalizations.of(context);
      setState(() {
        _verifying = false;
        if (e is Offline) {
          _retry = _verify;
        } else if (e is Unauthorised) {
          _code.clear();
          _error = l10n.wrongCode;
        } else {
          _error = errorMessage(l10n, e);
        }
      });
    }
  }

  Future<void> _resend() async {
    if (_resending) return;
    setState(() {
      _resending = true;
      _retry = null;
      _error = null;
    });
    Object? failure;
    try {
      await ref.read(sessionControllerProvider.notifier).requestOtp(_mobile);
    } catch (e) {
      failure = e;
    }
    if (!mounted) return;
    setState(() {
      _resending = false;
      if (failure is Offline) {
        _retry = _resend;
        return;
      }
      if (failure != null) {
        _error = errorMessage(AppLocalizations.of(context), failure);
      }
      if (failure == null || failure is RateLimited) _startCountdown();
    });
  }

  void _toMobileNumber() => context.go(Routes.login);

  /// Out of the offline view first, then to the mobile number; not while the code is being checked.
  void _back() {
    if (_retry != null) {
      setState(() => _retry = null);
    } else if (!_verifying) {
      _toMobileNumber();
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = AppLocalizations.of(context);
    final textTheme = Theme.of(context).textTheme;
    final last4 = _mobile.length < 4
        ? _mobile
        : _mobile.substring(_mobile.length - 4);
    return PopScope(
      canPop: false,
      onPopInvokedWithResult: (popped, _) {
        if (!popped) _back();
      },
      child: Scaffold(
        appBar: AppBar(
          leading: IconButton(
            tooltip: l10n.back,
            icon: const BackButtonIcon(),
            onPressed: _verifying ? null : _back,
          ),
        ),
        body: _retry != null
            ? SafeArea(child: OfflineView(onRetry: _retry!))
            : ScreenBody(
                children: [
                  Text(l10n.codeTitle, style: textTheme.headlineSmall),
                  const SizedBox(height: AppSpace.s8),
                  Text(l10n.codeSentTo(l10n.maskedMobile(last4))),
                  Align(
                    alignment: AlignmentDirectional.centerStart,
                    child: TextButton(
                      onPressed: _verifying ? null : _toMobileNumber,
                      child: Text(l10n.changeNumber),
                    ),
                  ),
                  const SizedBox(height: AppSpace.s8),
                  TextField(
                    controller: _code,
                    autofocus: true,
                    keyboardType: TextInputType.number,
                    autofillHints: const [AutofillHints.oneTimeCode],
                    inputFormatters: [FilteringTextInputFormatter.digitsOnly],
                    maxLength: 6,
                    textAlign: TextAlign.center,
                    style: textTheme.headlineMedium!.copyWith(
                      letterSpacing: AppSpace.s8,
                    ),
                    scrollPadding: const EdgeInsets.only(
                      bottom: AppSize.buttonHeight + AppSpace.s32 * 2,
                    ),
                    onChanged: (_) => setState(() => _error = null),
                    onSubmitted: (_) => _verify(),
                    decoration: InputDecoration(
                      labelText: l10n.codeLabel,
                      counterText: '',
                      errorText: _error,
                      errorMaxLines: 5,
                    ),
                  ),
                  const SizedBox(height: AppSpace.s24),
                  PrimaryButton(
                    label: l10n.verify,
                    busy: _verifying,
                    onPressed: _code.text.length == 6 ? _verify : null,
                  ),
                  const SizedBox(height: AppSpace.s8),
                  TextButton(
                    onPressed: _wait > 0 || _resending ? null : _resend,
                    child: Text(
                      _wait > 0
                          ? l10n.resendIn(
                              '0:${_wait.toString().padLeft(2, '0')}',
                            )
                          : l10n.resendCode,
                      textAlign: TextAlign.center,
                    ),
                  ),
                ],
              ),
      ),
    );
  }
}
