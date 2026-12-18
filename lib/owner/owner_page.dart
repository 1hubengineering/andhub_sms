import 'dart:async';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'access_page.dart';
import 'management_pages.dart';
import 'owner_foundation.g.dart';
import 'owner_session.dart';
import 'owner_widgets.dart';
import 'read_trial_page.dart';
import 'query_access_page.dart';

class OwnerPage extends StatefulWidget {
  const OwnerPage({super.key});

  @override
  State<OwnerPage> createState() => _OwnerPageState();
}

enum _Destination { home, apps, activity, settings }

class _OwnerPageState extends State<OwnerPage> with WidgetsBindingObserver {
  final _session = OwnerSession();
  final _foundation = OwnerFoundationApi();
  bool _reviewOpen = false;
  FoundationStatus? _status;
  bool _loading = false;
  _Destination _destination = _Destination.home;

  bool get _android =>
      !kIsWeb && defaultTargetPlatform == TargetPlatform.android;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    if (_android) {
      unawaited(_session.refresh());
      unawaited(_inspect(_foundation.inspect));
      WidgetsBinding.instance.addPostFrameCallback(
        (_) => unawaited(_reviewRequest()),
      );
    }
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (_android && state == AppLifecycleState.resumed) {
      unawaited(_session.refresh());
      unawaited(_inspect(_foundation.inspect));
      unawaited(_reviewRequest());
    }
  }

  Future<void> _reviewRequest() async {
    if (_reviewOpen || !mounted) return;
    _reviewOpen = true;
    try {
      final pending = await OwnerQueryApi().pendingReview();
      if (!mounted || pending == null) return;
      final inbox = await OwnerQueryApi().inboxStatus();
      if (!mounted) return;
      final accepted = await showDialog<bool>(
        context: context,
        builder: (_) => QueryGrantReview(
          client: pending.client,
          request: pending,
          inbox: inbox,
        ),
      );
      if (accepted != true) await OwnerQueryApi().decline(pending.id);
      if (mounted) await SystemNavigator.pop();
    } on PlatformException {
      // The query entry point is only registered in builds that offer it.
    } finally {
      _reviewOpen = false;
    }
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _session.dispose();
    super.dispose();
  }

  Future<void> _inspect(Future<FoundationStatus> Function() operation) async {
    if (_loading) return;
    setState(() => _loading = true);
    try {
      final status = await operation();
      if (mounted) setState(() => _status = status);
    } on PlatformException {
      if (mounted) setState(() => _status = null);
    } finally {
      if (mounted) setState(() => _loading = false);
    }
  }

  void _select(int index) {
    final next = _Destination.values[index];
    if (next == _destination) return;
    setState(() => _destination = next);
    unawaited(_session.refresh());
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.strings;
    final colors = Theme.of(context).colorScheme;
    final items = [
      (Icons.home_outlined, Icons.home, l10n.home),
      (Icons.apps_outlined, Icons.apps, l10n.apps),
      (Icons.history, Icons.history, l10n.activity),
      (Icons.settings_outlined, Icons.settings, l10n.settings),
    ];
    final content = switch (_destination) {
      _Destination.home => ListenableBuilder(
        listenable: _session,
        builder: (context, _) => _home(context),
      ),
      _Destination.apps => AccessPage(session: _session),
      _Destination.activity => ActivityPage(session: _session),
      _Destination.settings => ManagementSettings(
        session: _session,
        version: _status?.appVersion,
      ),
    };
    return LayoutBuilder(
      builder: (context, box) {
        final wide = box.maxWidth >= 700;
        return Scaffold(
          appBar: AppBar(
            titleSpacing: 20,
            title: Row(
              mainAxisSize: MainAxisSize.min,
              children: [
                DecoratedBox(
                  decoration: BoxDecoration(
                    color: colors.primaryContainer,
                    borderRadius: BorderRadius.circular(12),
                  ),
                  child: Padding(
                    padding: const EdgeInsets.all(8),
                    child: Icon(
                      Icons.sms_outlined,
                      color: colors.onPrimaryContainer,
                      size: 20,
                    ),
                  ),
                ),
                const SizedBox(width: 10),
                Flexible(
                  child: Text(
                    l10n.appName,
                    style: const TextStyle(fontWeight: FontWeight.w700),
                  ),
                ),
              ],
            ),
            actions: [
              if (_android)
                IconButton(
                  tooltip: l10n.refresh,
                  icon: const Icon(Icons.refresh),
                  onPressed: () {
                    unawaited(_session.refresh());
                    unawaited(_inspect(_foundation.inspect));
                  },
                ),
            ],
          ),
          body: SafeArea(
            child: !_android
                ? OwnerList(
                    children: [
                      OwnerHeading(l10n.androidRequired, large: true),
                      Text(l10n.androidRequiredDetail),
                    ],
                  )
                : wide
                ? Row(
                    children: [
                      NavigationRail(
                        minWidth: 104,
                        selectedIndex: _destination.index,
                        onDestinationSelected: _select,
                        labelType: NavigationRailLabelType.all,
                        destinations: [
                          for (final (icon, active, label) in items)
                            NavigationRailDestination(
                              icon: Icon(icon),
                              selectedIcon: Icon(active),
                              label: Text(label),
                            ),
                        ],
                      ),
                      const VerticalDivider(width: 1),
                      Expanded(child: content),
                    ],
                  )
                : content,
          ),
          bottomNavigationBar: _android && !wide
              ? NavigationBar(
                  selectedIndex: _destination.index,
                  onDestinationSelected: _select,
                  destinations: [
                    for (final (icon, active, label) in items)
                      NavigationDestination(
                        icon: Icon(icon),
                        selectedIcon: Icon(active),
                        label: label,
                      ),
                  ],
                )
              : null,
        );
      },
    );
  }

  Widget _home(BuildContext context) {
    final l10n = context.strings;
    final theme = Theme.of(context);
    final access = _session.access;
    final count = access?.clients.where((client) => client.active).length;
    return OwnerList(
      storageKey: 'home',
      children: [
        OwnerHeading(l10n.home, large: true),
        const SizedBox(height: 6),
        Text(l10n.setupDetail, style: theme.textTheme.bodyLarge),
        const SizedBox(height: 18),
        if (_session.access?.supportsAndroidPairing == true)
          OwnerLink(
            icon: Icons.link,
            title: 'SMS query clients',
            onTap: () => openOwnerPage(
              context,
              'SMS query clients',
              QueryAccessPage(onTrialArmed: _session.refresh),
            ),
          ),
        if (_status?.hasReadTrial == true)
          OwnerLink(
            title: l10n.readTrialTitle,
            icon: Icons.sms_outlined,
            onTap: () => openOwnerPage(
              context,
              l10n.readTrialTitle,
              const ReadTrialPage(),
            ),
          ),
        OwnerPanel(
          color: const Color(0xff12483c),
          children: [
            AccessControls(session: _session, lightOnDark: true),
            if (count != null) ...[
              const SizedBox(height: 10),
              Text(
                l10n.pairCount(count),
                style: const TextStyle(color: Color(0xffdcf4e9)),
              ),
            ],
          ],
        ),
        OwnerLink(
          title: l10n.sampleAppAccess,
          subtitle: l10n.appListIntro,
          icon: Icons.apps_outlined,
          onTap: () => _select(_Destination.apps.index),
        ),
        OwnerLink(
          title: l10n.onboarding,
          subtitle: l10n.permissionSummary,
          icon: Icons.lightbulb_outline,
          onTap: () => openOwnerPage(
            context,
            l10n.onboarding,
            OnboardingContent(
              onApps: () {
                Navigator.of(context).pop();
                _select(_Destination.apps.index);
              },
            ),
          ),
        ),
        const SizedBox(height: 8),
        _demo(context),
      ],
    );
  }

  Widget _demo(BuildContext context) {
    final l10n = context.strings;
    final status = _status;
    final mode = status?.mode;
    final (heading, body) = switch (mode) {
      FoundationMode.paused => (l10n.demoPaused, l10n.demoHelp),
      FoundationMode.synthetic => (
        l10n.demoRunning,
        l10n.localSampleCount(status!.fixtureCount),
      ),
      FoundationMode.storageUnavailable => (
        l10n.storageUnavailable,
        l10n.sharingUnavailableDetail,
      ),
      FoundationMode.keystoreUnavailable => (
        l10n.keystoreUnavailable,
        l10n.unlockAndRetry,
      ),
      null => (_loading ? l10n.nativeLoading : l10n.nativeUnavailable, ''),
    };
    final canToggle =
        mode == FoundationMode.paused || mode == FoundationMode.synthetic;
    final enabled = mode == FoundationMode.synthetic;
    return OwnerPanel(
      children: [
        Semantics(liveRegion: true, child: OwnerHeading(heading)),
        if (body.isNotEmpty) Text(body),
        const SizedBox(height: 8),
        if (_loading)
          const LinearProgressIndicator()
        else
          OutlinedButton(
            onPressed: () => _inspect(
              canToggle
                  ? () => _foundation.setSyntheticEnabled(!enabled)
                  : _foundation.inspect,
            ),
            child: Text(
              canToggle
                  ? (enabled ? l10n.pauseDemo : l10n.startDemo)
                  : l10n.retry,
            ),
          ),
      ],
    );
  }
}
