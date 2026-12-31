import 'package:material_ui/material_ui.dart';

import 'l10n/generated/app_localizations.dart';

class BrandMark extends StatelessWidget {
  const BrandMark({required this.size, super.key});

  final double size;

  @override
  Widget build(BuildContext context) => Image.asset(
    'assets/branding/andhub-mark.png',
    width: size,
    height: size,
    excludeFromSemantics: true,
  );
}

class ThemeToggle extends StatelessWidget {
  const ThemeToggle({required this.onToggle, super.key});

  final ValueChanged<Brightness> onToggle;

  @override
  Widget build(BuildContext context) {
    final brightness = Theme.of(context).brightness;
    final dark = brightness == Brightness.dark;
    final strings = AppLocalizations.of(context);
    return IconButton(
      tooltip: dark
          ? strings?.switchToLightTheme ?? 'Switch to light theme'
          : strings?.switchToDarkTheme ?? 'Switch to dark theme',
      icon: Icon(dark ? Icons.light_mode_outlined : Icons.dark_mode_outlined),
      onPressed: () => onToggle(brightness),
    );
  }
}

class StartupView extends StatelessWidget {
  const StartupView({super.key});

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final strings = AppLocalizations.of(context);
    return SafeArea(
      child: Center(
        child: SingleChildScrollView(
          padding: const EdgeInsets.all(24),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              DecoratedBox(
                decoration: BoxDecoration(
                  color: theme.colorScheme.primaryContainer,
                  borderRadius: BorderRadius.circular(36),
                ),
                child: const BrandMark(size: 108),
              ),
              const SizedBox(height: 16),
              Text(
                strings?.appName ?? 'AndHub SMS',
                textAlign: TextAlign.center,
                style: theme.textTheme.headlineSmall?.copyWith(
                  fontWeight: FontWeight.w700,
                ),
              ),
              const SizedBox(height: 24),
              SizedBox.square(
                dimension: 22,
                child: CircularProgressIndicator(
                  strokeWidth: 2.5,
                  semanticsLabel:
                      strings?.openingAndHub ?? 'Opening AndHub SMS',
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
