import 'package:flutter/material.dart';

import '../theme/tokens.dart';

/// The content of a screen: clear of the system bars, stretched to the width, and scrollable so that the keyboard
/// and large text never hide the way on.
class ScreenBody extends StatelessWidget {
  const ScreenBody({super.key, required this.children});

  final List<Widget> children;

  @override
  Widget build(BuildContext context) => SafeArea(
    child: SingleChildScrollView(
      padding: const EdgeInsets.all(AppSpace.screen),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: children,
      ),
    ),
  );
}
