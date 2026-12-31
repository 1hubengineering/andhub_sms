import 'dart:async';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'l10n/generated/app_localizations.dart';
import 'owner/owner_page.dart';

void main() => runApp(const AndHubApp());

class AndHubApp extends StatefulWidget {
  const AndHubApp({super.key});

  @override
  State<AndHubApp> createState() => _AndHubAppState();
}

class _AndHubAppState extends State<AndHubApp> {
  static const _appearance = MethodChannel('org.andhub.sms/appearance');
  bool get _android =>
      !kIsWeb && defaultTargetPlatform == TargetPlatform.android;
  ThemeMode _mode = ThemeMode.system;

  @override
  void initState() {
    super.initState();
    if (_android) unawaited(_restoreTheme());
  }

  Future<void> _restoreTheme() async {
    ThemeMode mode = ThemeMode.system;
    try {
      mode = switch (await _appearance.invokeMethod<bool>('readDark')) {
        true => ThemeMode.dark,
        false => ThemeMode.light,
        null => ThemeMode.system,
      };
    } on PlatformException {
      // Use the system appearance if the preference could not be read.
    } on MissingPluginException {
      // Android-only channel.
    }
    if (mounted && _mode == ThemeMode.system) setState(() => _mode = mode);
  }

  void _toggleTheme(Brightness current) {
    final dark = current == Brightness.light;
    setState(() => _mode = dark ? ThemeMode.dark : ThemeMode.light);
    if (_android) unawaited(_saveTheme(dark));
  }

  Future<void> _saveTheme(bool dark) async {
    try {
      await _appearance.invokeMethod<void>('writeDark', dark);
    } on PlatformException {
      // The selected appearance still applies to the running app.
    } on MissingPluginException {
      // Android-only channel.
    }
  }

  @override
  Widget build(BuildContext context) => MaterialApp(
    onGenerateTitle: (context) => AppLocalizations.of(context)!.appName,
    localizationsDelegates: AppLocalizations.localizationsDelegates,
    supportedLocales: AppLocalizations.supportedLocales,
    debugShowCheckedModeBanner: false,
    theme: _theme(Brightness.light),
    darkTheme: _theme(Brightness.dark),
    themeMode: _mode,
    home: OwnerPage(onToggleTheme: _toggleTheme),
  );

  static ThemeData _theme(Brightness brightness) {
    final colors = ColorScheme.fromSeed(
      seedColor: const Color(0xff236752),
      brightness: brightness,
    );
    return ThemeData(
      colorScheme: colors,
      scaffoldBackgroundColor: colors.surface,
      cardTheme: const CardThemeData(
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.all(Radius.circular(20)),
        ),
      ),
      navigationBarTheme: NavigationBarThemeData(
        backgroundColor: colors.surfaceContainer,
        elevation: 0,
      ),
    );
  }
}
