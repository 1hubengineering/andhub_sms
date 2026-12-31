import 'dart:async';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../appearance.dart';
import 'access_page.dart';
import 'default_sms_panel.dart';
import 'management_pages.dart';
import 'owner_conversations_panel.dart';
import 'owner_foundation.g.dart';
import 'owner_session.dart';
import 'owner_widgets.dart';
import 'read_trial_page.dart';
import 'query_access_page.dart';
import 'sms_composer_panel.dart';

class OwnerPage extends StatefulWidget {
  const OwnerPage({this.onToggleTheme, super.key});

  final ValueChanged<Brightness>? onToggleTheme;

  @override
  State<OwnerPage> createState() => _OwnerPageState();
}

enum _Destination { home, apps, activity, settings }

class _OwnerPageState extends State<OwnerPage>
    with WidgetsBindingObserver
    implements OwnerMessagingEvents {
  final _session = OwnerSession();
  final _foundation = OwnerFoundationApi();
  final _notifications = OwnerSmsNotificationApi();
  bool _reviewOpen = false;
  bool _openingNotification = false;
  bool _recheckNotification = false;
  OwnerSmsConversation? _notificationConversation;
  FoundationStatus? _status;
  bool _loading = false;
  bool _starting = true;
  int _composerRevision = 0;
  _Destination _destination = _Destination.home;

  bool get _android =>
      !kIsWeb && defaultTargetPlatform == TargetPlatform.android;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    if (_android) {
      OwnerMessagingEvents.setUp(this);
      unawaited(_session.refresh());
      unawaited(_inspect(_foundation.inspect));
      WidgetsBinding.instance.addPostFrameCallback((_) {
        unawaited(_reviewRequest());
        notificationConversationAvailable();
      });
    }
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (_android && state == AppLifecycleState.resumed) {
      unawaited(_session.refresh());
      unawaited(_inspect(_foundation.inspect));
      unawaited(_reviewRequest());
      notificationConversationAvailable();
    } else if (_notificationConversation != null) {
      setState(() => _notificationConversation = null);
    }
  }

  Future<void> _reviewRequest() async {
    if (_reviewOpen || !mounted) return;
    _reviewOpen = true;
    try {
      try {
        final status = await OwnerMessagingApi().inspect();
        if (!mounted) return;
        if (status?.composeRevision case final revision?) {
          openComposer(revision);
        }
      } on PlatformException {
        // The default messaging profile is optional.
      }
      final pending = await OwnerQueryApi().pendingReview();
      if (!mounted || pending == null) return;
      if (pending.client != QueryClient.expenses) {
        await OwnerQueryApi().decline(pending.id);
        return;
      }
      final inbox = await OwnerQueryApi().inboxStatus();
      final status = _status ?? await _foundation.inspect();
      if (!mounted) return;
      final accepted = await showDialog<bool>(
        context: context,
        builder: (_) => QueryGrantReview(
          client: pending.client,
          request: pending,
          inbox: inbox,
          compact: status.singleBeta,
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
    if (_android) OwnerMessagingEvents.setUp(null);
    _session.dispose();
    super.dispose();
  }

  @override
  void openComposer(int revision) {
    if (!mounted || revision <= _composerRevision) return;
    setState(() {
      _destination = _Destination.activity;
      _composerRevision = revision;
      _notificationConversation = null;
    });
  }

  @override
  void notificationConversationAvailable() => unawaited(_openNotification());

  Future<void> _openNotification() async {
    if (!mounted) return;
    if (_openingNotification) {
      _recheckNotification = true;
      return;
    }
    _openingNotification = true;
    try {
      final conversation = await _notifications.takeConversation();
      if (!mounted ||
          conversation == null ||
          WidgetsBinding.instance.lifecycleState != AppLifecycleState.resumed) {
        return;
      }
      Navigator.of(context).popUntil((route) => route.isFirst);
      setState(() {
        _destination = _Destination.home;
        _notificationConversation = conversation;
      });
    } on PlatformException {
      // The notification route is optional and Home remains available.
    } finally {
      _openingNotification = false;
      if (_recheckNotification) {
        _recheckNotification = false;
        if (mounted) notificationConversationAvailable();
      }
    }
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
      if (mounted) {
        setState(() {
          _loading = false;
          _starting = false;
        });
      }
    }
  }

  void _select(int index) {
    final next = _Destination.values[index];
    if (next == _destination) return;
    setState(() {
      _destination = next;
      _notificationConversation = null;
    });
    unawaited(_session.refresh());
  }

  @override
  Widget build(BuildContext context) {
    if (_android && _starting) return const Scaffold(body: StartupView());
    final l10n = context.strings;
    final colors = Theme.of(context).colorScheme;
    final items = [
      (Icons.home_outlined, Icons.home, l10n.home),
      (Icons.apps_outlined, Icons.apps, l10n.apps),
      (Icons.history, Icons.history, l10n.activity),
      (Icons.settings_outlined, Icons.settings, l10n.settings),
    ];
    final brand = Row(
      mainAxisSize: MainAxisSize.min,
      children: [
        DecoratedBox(
          decoration: BoxDecoration(
            color: colors.primaryContainer,
            borderRadius: BorderRadius.circular(12),
          ),
          child: const BrandMark(size: 36),
        ),
        const SizedBox(width: 10),
        Flexible(
          child: Text(
            l10n.appName,
            maxLines: 1,
            overflow: TextOverflow.ellipsis,
            style: const TextStyle(fontWeight: FontWeight.w700),
          ),
        ),
      ],
    );
    final betaHome =
        _android &&
        _destination == _Destination.home &&
        _status?.singleBeta == true;
    final content = switch (_destination) {
      _Destination.home => ListenableBuilder(
        listenable: _session,
        builder: (context, _) => _home(context, brand),
      ),
      _Destination.apps => switch (_status?.singleBeta) {
        true => const QueryAccessPage(compact: true, showBuiltInExpenses: true),
        false => AccessPage(session: _session),
        null => Center(
          child: _loading
              ? const CircularProgressIndicator()
              : Text(l10n.nativeUnavailable),
        ),
      },
      _Destination.activity => ActivityPage(
        session: _session,
        composerRevision: _composerRevision,
      ),
      _Destination.settings => ManagementSettings(
        session: _session,
        version: _status?.appVersion,
        singleBeta: _status?.singleBeta ?? false,
      ),
    };
    return LayoutBuilder(
      builder: (context, box) {
        final wide = box.maxWidth >= 700;
        return Scaffold(
          appBar: betaHome
              ? null
              : AppBar(
                  titleSpacing: 20,
                  title: _destination == _Destination.home
                      ? brand
                      : Text(items[_destination.index].$3),
                  actions: [
                    if (widget.onToggleTheme case final toggle?)
                      ThemeToggle(onToggle: toggle),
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

  Widget _home(BuildContext context, Widget brand) {
    void newMessage() => openOwnerPage(
      context,
      'New message',
      const OwnerList(children: [SmsComposerPanel(showHeading: false)]),
    );

    final singleBeta = _status?.singleBeta;
    if (singleBeta == null && _loading) {
      return const Center(child: CircularProgressIndicator());
    }
    if (singleBeta == true) {
      return OwnerConversationsPanel(
        title: brand,
        onToggleTheme: widget.onToggleTheme,
        onOpenComposer: openComposer,
        notificationConversation: _notificationConversation,
      );
    }
    final l10n = context.strings;
    final theme = Theme.of(context);
    final access = _session.access;
    final count = access?.clients.where((client) => client.active).length;
    return OwnerList(
      storageKey: 'home',
      children: [
        OwnerHeading(l10n.home, large: true),
        const SizedBox(height: 6),
        if (singleBeta == false)
          Text(l10n.setupDetail, style: theme.textTheme.bodyLarge),
        const SizedBox(height: 18),
        DefaultSmsPanel(onOpenComposer: openComposer, onCompose: newMessage),
        if (singleBeta == false && access?.supportsAndroidPairing == true)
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
            if (singleBeta == false && count != null) ...[
              const SizedBox(height: 10),
              Text(
                l10n.pairCount(count),
                style: const TextStyle(color: Color(0xffdcf4e9)),
              ),
            ],
          ],
        ),
        if (singleBeta == false) ...[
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
        if (singleBeta == null) _demo(context),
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
