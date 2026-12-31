import 'dart:async';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'access_page.dart';
import 'explorer_page.dart';
import 'owner_foundation.g.dart';
import 'owner_session.dart';
import 'owner_widgets.dart';
import 'query_access_page.dart';
import 'sms_composer_panel.dart';

void openOwnerPage(BuildContext context, String title, Widget content) =>
    Navigator.of(context).push<void>(
      MaterialPageRoute(
        builder: (_) => Scaffold(
          appBar: AppBar(title: Text(title)),
          body: SafeArea(child: content),
        ),
      ),
    );

class OnboardingContent extends StatelessWidget {
  const OnboardingContent({required this.onApps, super.key});

  final VoidCallback onApps;

  @override
  Widget build(BuildContext context) {
    final l10n = context.strings;
    return OwnerList(
      children: [
        OwnerPanel(
          children: [
            Icon(
              Icons.sms_outlined,
              size: 32,
              color: Theme.of(context).colorScheme.primary,
            ),
            const SizedBox(height: 12),
            OwnerHeading(l10n.sampleOnly, large: true),
            const SizedBox(height: 10),
            Text(l10n.onboardingIntro),
            const SizedBox(height: 12),
            Text(l10n.onboardingFlow),
            const SizedBox(height: 16),
            FilledButton(onPressed: onApps, child: Text(l10n.sampleAppAccess)),
          ],
        ),
        OwnerLink(
          icon: Icons.verified_user_outlined,
          title: l10n.permissions,
          onTap: () => openOwnerPage(
            context,
            l10n.permissions,
            const PermissionsContent(),
          ),
        ),
      ],
    );
  }
}

class PermissionsContent extends StatelessWidget {
  const PermissionsContent({super.key});

  @override
  Widget build(BuildContext context) {
    final l10n = context.strings;
    return OwnerList(
      children: [
        OwnerHeading(l10n.permissionSummary, large: true),
        const SizedBox(height: 8),
        Text(l10n.permissionExplanation),
        const SizedBox(height: 18),
        for (final permission in [l10n.readSms, l10n.sendSms, l10n.contacts])
          OwnerPanel(
            children: [OwnerHeading(permission), Text(l10n.notRequested)],
          ),
      ],
    );
  }
}

enum _ActivityFilter { all, access, reads }

class ActivityPage extends StatefulWidget {
  const ActivityPage({
    required this.session,
    this.composerRevision = 0,
    super.key,
  });

  final OwnerSession session;
  final int composerRevision;

  @override
  State<ActivityPage> createState() => _ActivityPageState();
}

class _ActivityPageState extends State<ActivityPage> {
  _ActivityFilter _filter = _ActivityFilter.all;

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: widget.session,
    builder: (context, _) {
      final l10n = context.strings;
      final access = widget.session.access;
      final events = (access?.audit ?? const <SampleAudit>[])
          .where((event) => event.client != SampleClient.reconciliation)
          .toList(growable: false);
      final filtered = events
          .where((event) {
            final read =
                event.kind == SampleAuditKind.readAllowed ||
                event.kind == SampleAuditKind.readDenied;
            return switch (_filter) {
              _ActivityFilter.all => true,
              _ActivityFilter.access => !read,
              _ActivityFilter.reads => read,
            };
          })
          .toList(growable: false);
      return OwnerList(
        storageKey: 'activity',
        children: [
          if (widget.composerRevision > 0)
            SmsComposerPanel(
              key: ValueKey(widget.composerRevision),
              acceptSystemDraft: true,
            )
          else
            const SmsComposerPanel(historyOnly: true),
          OwnerHeading(l10n.recentActivity, large: true),
          const SizedBox(height: 8),
          Text(l10n.activityIntro),
          const SizedBox(height: 12),
          if (widget.session.busy) const LinearProgressIndicator(),
          if (access == null && !widget.session.busy)
            OwnerPanel(
              children: [
                Text(l10n.accessUnavailable),
                OutlinedButton(
                  onPressed: widget.session.refresh,
                  child: Text(l10n.retry),
                ),
              ],
            ),
          if (access != null) ...[
            Wrap(
              spacing: 8,
              runSpacing: 4,
              children: [
                for (final (filter, label) in [
                  (_ActivityFilter.all, l10n.allEvents),
                  (_ActivityFilter.access, l10n.accessEvents),
                  (_ActivityFilter.reads, l10n.readEvents),
                ])
                  ChoiceChip(
                    label: Text(label),
                    selected: _filter == filter,
                    onSelected: (_) => setState(() => _filter = filter),
                  ),
              ],
            ),
            const SizedBox(height: 12),
            if (filtered.isEmpty)
              OwnerPanel(
                children: [
                  Text(events.isEmpty ? l10n.activityEmpty : l10n.filtered),
                ],
              ),
            for (final event in filtered)
              ListTile(
                contentPadding: const EdgeInsetsDirectional.symmetric(
                  horizontal: 4,
                ),
                leading: Icon(_eventIcon(event.kind), size: 22),
                title: Text(_eventMessage(context, event)),
                subtitle: Text(context.localTime(event.at)),
              ),
          ],
        ],
      );
    },
  );

  IconData _eventIcon(SampleAuditKind kind) => switch (kind) {
    SampleAuditKind.readDenied ||
    SampleAuditKind.revoked ||
    SampleAuditKind.revokedAll => Icons.block,
    SampleAuditKind.readAllowed => Icons.visibility_outlined,
    SampleAuditKind.paused => Icons.pause_circle_outline,
    _ => Icons.verified_user_outlined,
  };

  String _eventMessage(BuildContext context, SampleAudit event) {
    final l10n = context.strings;
    final app = event.client?.label(l10n) ?? l10n.defaultClient;
    return switch (event.kind) {
      SampleAuditKind.paired => l10n.eventPaired(app),
      SampleAuditKind.rotated => l10n.eventRotated(app),
      SampleAuditKind.revoked => l10n.eventRevoked(app),
      SampleAuditKind.paused => l10n.eventPaused,
      SampleAuditKind.resumed => l10n.eventResumed,
      SampleAuditKind.readAllowed => l10n.eventReadAllowed(app),
      SampleAuditKind.readDenied => l10n.eventReadDenied(app),
      SampleAuditKind.revokedAll => l10n.eventRevokedAll,
    };
  }
}

class ManagementSettings extends StatelessWidget {
  const ManagementSettings({
    required this.session,
    this.version,
    this.singleBeta = false,
    super.key,
  });

  final OwnerSession session;
  final String? version;
  final bool singleBeta;

  Future<void> _revokeAll(BuildContext context) async {
    final l10n = context.strings;
    if (await confirmOwnerAction(
          context,
          l10n.revokeAllTitle,
          singleBeta
              ? 'Sharing will pause and all connections will be removed.'
              : l10n.revokeAllDetail,
          l10n.revokeAllConfirm,
        ) &&
        context.mounted) {
      await session.update(session.api.revokeAll);
    }
  }

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: session,
    builder: (context, _) {
      final l10n = context.strings;
      final access = session.access;
      return OwnerList(
        storageKey: 'settings',
        children: [
          if (singleBeta) ...[
            const _DefaultSmsSettings(),
            OwnerPanel(children: [AccessControls(session: session)]),
          ],
          if (!singleBeta)
            OwnerLink(
              icon: Icons.lan_outlined,
              title: l10n.connectionSettings,
              subtitle: l10n.connectionDetail,
              onTap: () => openOwnerPage(
                context,
                l10n.connectionSettings,
                ConnectionsContent(
                  debugAvailable:
                      kDebugMode && access?.supportsAndroidPairing == true,
                ),
              ),
            ),
          OwnerLink(
            icon: Icons.verified_user_outlined,
            title: l10n.permissions,
            onTap: () => openOwnerPage(
              context,
              l10n.permissions,
              singleBeta
                  ? const QueryAccessPage(compact: true)
                  : const PermissionsContent(),
            ),
          ),
          if (!singleBeta)
            OwnerLink(
              icon: Icons.monitor_heart_outlined,
              title: l10n.diagnostics,
              onTap: () => openOwnerPage(
                context,
                l10n.diagnostics,
                DiagnosticsContent(session: session),
              ),
            ),
          OwnerLink(
            icon: Icons.lock_outline,
            title: l10n.privacy,
            onTap: () => openOwnerPage(
              context,
              l10n.privacy,
              OwnerList(children: [Text(l10n.privacyDetail)]),
            ),
          ),
          OwnerLink(
            icon: Icons.info_outline,
            title: l10n.about,
            onTap: () => openOwnerPage(
              context,
              l10n.about,
              OwnerList(
                children: [
                  OwnerPanel(
                    children: [
                      OwnerHeading(l10n.appName),
                      if (version case final build?)
                        Text(l10n.buildVersion(build)),
                      const SizedBox(height: 8),
                      Text(l10n.aboutDetail),
                      const SizedBox(height: 8),
                      Text(l10n.aboutLicense),
                      const SizedBox(height: 8),
                      Text(l10n.aboutReport),
                    ],
                  ),
                ],
              ),
            ),
          ),
          const SizedBox(height: 8),
          OwnerPanel(
            children: [
              Text(
                singleBeta
                    ? 'Revoking access removes all connections.'
                    : l10n.sharingPausedDetail,
              ),
              const SizedBox(height: 8),
              OutlinedButton.icon(
                onPressed:
                    access == null ||
                        session.busy ||
                        (access.paused &&
                            access.clients.every((row) => row.preset == null))
                    ? null
                    : () => _revokeAll(context),
                icon: const Icon(Icons.remove_moderator_outlined),
                label: Text(l10n.revokeAll),
              ),
            ],
          ),
        ],
      );
    },
  );
}

class _DefaultSmsSettings extends StatefulWidget {
  const _DefaultSmsSettings();

  @override
  State<_DefaultSmsSettings> createState() => _DefaultSmsSettingsState();
}

class _DefaultSmsSettingsState extends State<_DefaultSmsSettings> {
  final _api = OwnerMessagingApi();
  late final AppLifecycleListener _lifecycle;
  OwnerMessagingStatus? _status;
  String? _notice;

  @override
  void initState() {
    super.initState();
    _lifecycle = AppLifecycleListener(onResume: () => unawaited(_refresh()));
    unawaited(_refresh());
  }

  @override
  void dispose() {
    _lifecycle.dispose();
    super.dispose();
  }

  Future<void> _refresh() async {
    OwnerMessagingStatus? status;
    try {
      status = await _api.inspect();
    } on PlatformException {
      // Some installed builds have no default SMS profile.
    }
    if (mounted) setState(() => _status = status);
  }

  Future<void> _openSettings() async {
    var opened = false;
    try {
      opened = await _api.openDefaultApps();
    } on PlatformException {
      // The active role can change after Settings is opened.
    }
    if (mounted) {
      setState(() {
        _notice = opened
            ? null
            : 'Android default app settings are unavailable.';
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final status = _status;
    if (status == null) return const SizedBox.shrink();
    return OwnerPanel(
      children: [
        const OwnerHeading('Default SMS app'),
        const SizedBox(height: 6),
        Text(
          status.roleHeld
              ? 'AndHub is your default SMS app.'
              : 'Choose your default SMS app in Android Settings.',
        ),
        if (_notice case final notice?)
          Semantics(liveRegion: true, child: Text(notice)),
        const SizedBox(height: 8),
        OutlinedButton(
          onPressed: _openSettings,
          child: const Text('Switch default SMS app'),
        ),
        if (status.roleHeld && !status.notifications)
          TextButton.icon(
            onPressed: _api.requestNotifications,
            icon: const Icon(Icons.notifications_outlined),
            label: const Text('Allow SMS notifications'),
          ),
      ],
    );
  }
}

class DiagnosticsContent extends StatelessWidget {
  const DiagnosticsContent({required this.session, super.key});

  final OwnerSession session;

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: session,
    builder: (context, _) {
      final l10n = context.strings;
      final access = session.access;
      return OwnerList(
        children: [
          OwnerHeading(l10n.diagnostics, large: true),
          const SizedBox(height: 6),
          Text(l10n.diagnosticsDetail),
          const SizedBox(height: 14),
          OwnerPanel(
            children: [
              Text(switch (access?.availability) {
                SampleAvailability.available => l10n.permissionSummary,
                SampleAvailability.locked => l10n.unlockAndRetry,
                SampleAvailability.unavailable => l10n.accessBlocked,
                null =>
                  session.busy ? l10n.nativeLoading : l10n.accessUnavailable,
              }),
              if (access != null)
                Text(access.paused ? l10n.accessPaused : l10n.accessActive),
              const SizedBox(height: 8),
              OutlinedButton(
                onPressed: session.busy ? null : session.refresh,
                child: Text(l10n.refresh),
              ),
            ],
          ),
        ],
      );
    },
  );
}
