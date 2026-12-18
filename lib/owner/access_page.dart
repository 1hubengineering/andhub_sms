import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'loopback_page.dart';
import 'owner_foundation.g.dart';
import 'owner_session.dart';
import 'owner_widgets.dart';

class AccessPage extends StatefulWidget {
  const AccessPage({required this.session, super.key});

  final OwnerSession session;

  @override
  State<AccessPage> createState() => _AccessPageState();
}

class _AccessPageState extends State<AccessPage> {
  SampleClient _selected = SampleClient.expenses;
  SampleProbe? _probe;
  SampleAccess? _probeSnapshot;
  bool _reviewing = false;

  OwnerSession get _session => widget.session;
  bool get _busy => _session.busy || _reviewing;

  Future<void> _check() async {
    SampleProbe? result;
    await _session.update(() async {
      result = await _session.api.probeSample(_selected);
      return _session.api.inspectAccess();
    });
    if (mounted) {
      setState(() {
        _probe = result;
        _probeSnapshot = _session.access;
      });
    }
  }

  Future<void> _pair(SamplePairing pairing, SamplePreset preset) async {
    final l10n = context.strings;
    final detail = preset == SamplePreset.metadata
        ? l10n.metadataDetail
        : l10n.transactionsDetail;
    final allowed = await confirmOwnerAction(
      context,
      l10n.reviewAccess,
      '${pairing.client.label(l10n)}\n${l10n.allowedSender(pairing.sender)}\n\n$detail\n\n${l10n.pairingDuration}',
      l10n.allowAccess,
    );
    if (allowed && mounted) {
      setState(() => _probe = null);
      await _session.update(
        () => _session.api.pairSample(pairing.client, preset),
      );
    }
  }

  Future<void> _review(SamplePairing pairing) async {
    setState(() => _reviewing = true);
    final l10n = context.strings;
    try {
      final installation = await _session.api.reviewSampleApp(pairing.client);
      if (!mounted) return;
      if (installation == null) {
        _notice(l10n.installSample);
        return;
      }
      final preset = await showDialog<SamplePreset>(
        context: context,
        builder: (dialog) => AlertDialog(
          scrollable: true,
          title: Text(l10n.reviewAccess),
          content: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                pairing.client.label(l10n),
                style: Theme.of(dialog).textTheme.titleMedium,
              ),
              Text(installation.packageName),
              const SizedBox(height: 12),
              Text(l10n.signingCertificate),
              SelectableText(installation.signer),
              const SizedBox(height: 12),
              Text(l10n.allowedSender(pairing.sender)),
              const SizedBox(height: 8),
              Text('${l10n.metadata}: ${l10n.metadataDetail}'),
              const SizedBox(height: 8),
              Text('${l10n.transactions}: ${l10n.transactionsDetail}'),
              const SizedBox(height: 8),
              Text(l10n.pairingDuration),
            ],
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(dialog),
              child: Text(l10n.cancel),
            ),
            TextButton(
              onPressed: () => Navigator.pop(dialog, SamplePreset.metadata),
              child: Text(l10n.pairAndroidMetadata),
            ),
            FilledButton(
              onPressed: () => Navigator.pop(dialog, SamplePreset.transactions),
              child: Text(l10n.pairAndroidTransactions),
            ),
          ],
        ),
      );
      if (preset != null && mounted) {
        setState(() => _probe = null);
        await _session.update(
          () => _session.api.pairInstalledSample(
            pairing.client,
            preset,
            installation,
          ),
        );
      }
    } on PlatformException {
      if (mounted) _notice(l10n.androidReviewUnavailable);
    } finally {
      if (mounted) setState(() => _reviewing = false);
    }
  }

  void _notice(String message) =>
      ScaffoldMessenger.of(context)
          .showSnackBar(SnackBar(content: Text(message)));

  Future<void> _changePairing(
    SampleClient client, {
    required bool rotate,
  }) async {
    final l10n = context.strings;
    final accepted = await confirmOwnerAction(
      context,
      rotate ? l10n.rotateTitle : l10n.revokeTitle,
      rotate ? l10n.rotateDetail : l10n.revokeDetail,
      rotate ? l10n.rotate : l10n.revokeOneConfirm,
    );
    if (accepted && mounted) {
      setState(() => _probe = null);
      await _session.update(
        () => rotate
            ? _session.api.rotateSample(client)
            : _session.api.revokeSample(client),
      );
    }
  }

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: _session,
    builder: (context, _) {
      final l10n = context.strings;
      final access = _session.access;
      final probe = identical(access, _probeSnapshot) ? _probe : null;
      return OwnerList(
        storageKey: 'apps',
        children: [
          OwnerHeading(l10n.sampleAppAccess, large: true),
          const SizedBox(height: 6),
          Text(l10n.appListIntro),
          const SizedBox(height: 16),
          if (_busy) const LinearProgressIndicator(),
          if (access == null && !_busy) ...[
            Text(l10n.accessUnavailable),
            Align(
              alignment: AlignmentDirectional.centerStart,
              child: OutlinedButton(
                onPressed: _session.refresh,
                child: Text(l10n.retry),
              ),
            ),
          ],
          if (access != null) ...[
            OwnerPanel(
              children: [
                AccessControls(session: _session),
                const SizedBox(height: 8),
                Text(
                  access.paused
                      ? l10n.sharingPausedDetail
                      : l10n.sharingActiveDetail,
                ),
              ],
            ),
            Wrap(
              spacing: 8,
              children: [
                for (final client in SampleClient.values)
                  ChoiceChip(
                    avatar: Icon(client.icon, size: 18),
                    label: Text(client.label(l10n)),
                    selected: client == _selected,
                    onSelected: _busy
                        ? null
                        : (_) => setState(() {
                            _selected = client;
                            _probe = null;
                          }),
                  ),
              ],
            ),
            const SizedBox(height: 8),
            for (final pairing in access.clients)
              if (pairing.client == _selected)
                _pairing(context, pairing, access),
            if (probe != null)
              OwnerPanel(
                children: [
                  Semantics(
                    liveRegion: true,
                    child: Text(_probeMessage(probe)),
                  ),
                ],
              ),
          ],
        ],
      );
    },
  );

  Widget _pairing(
    BuildContext context,
    SamplePairing pairing,
    SampleAccess access,
  ) {
    final l10n = context.strings;
    final preset = pairing.preset;
    final active = pairing.active;
    final status = switch (preset) {
      null => l10n.unpaired,
      _ when !active => l10n.expired,
      SamplePreset.metadata => l10n.metadata,
      SamplePreset.transactions => l10n.transactions,
    };
    final ready = access.availability == SampleAvailability.available;
    final client = pairing.client;
    return OwnerPanel(
      children: [
        Icon(client.icon, color: Theme.of(context).colorScheme.primary),
        const SizedBox(height: 8),
        OwnerHeading(status),
        if (preset != null)
          Text(
            pairing.androidPaired ? l10n.androidPaired : l10n.simulatedPairing,
          ),
        if (pairing.expiresAt case final expires?)
          Text(l10n.expiresAt(context.localTime(expires))),
        const SizedBox(height: 8),
        Text(l10n.allowedSender(pairing.sender)),
        Text(
          preset == SamplePreset.transactions
              ? l10n.transactionsDetail
              : l10n.metadataDetail,
        ),
        Text(l10n.sampleWindow),
        const SizedBox(height: 12),
        Wrap(
          spacing: 8,
          runSpacing: 4,
          children: [
            if (access.supportsAndroidPairing)
              OutlinedButton(
                onPressed: _busy || !ready ? null : () => _review(pairing),
                child: Text(l10n.reviewAndroidApp),
              ),
            if (!pairing.androidPaired &&
                (!active || preset != SamplePreset.metadata))
              OutlinedButton(
                onPressed: _busy || !ready
                    ? null
                    : () => _pair(pairing, SamplePreset.metadata),
                child: Text(l10n.pairMetadata),
              ),
            if (!pairing.androidPaired &&
                (!active || preset != SamplePreset.transactions))
              OutlinedButton(
                onPressed: _busy || !ready
                    ? null
                    : () => _pair(pairing, SamplePreset.transactions),
                child: Text(l10n.pairTransactions),
              ),
            if (active)
              TextButton(
                onPressed: _busy || !ready
                    ? null
                    : () => _changePairing(client, rotate: true),
                child: Text(l10n.rotate),
              ),
            if (preset != null)
              TextButton(
                onPressed: _busy
                    ? null
                    : () => _changePairing(client, rotate: false),
                child: Text(l10n.revoke),
              ),
            if (!pairing.androidPaired)
              TextButton(
                onPressed: _busy ? null : _check,
                child: Text(l10n.checkAccess),
              ),
            if (kDebugMode &&
                access.supportsAndroidPairing &&
                active &&
                !pairing.androidPaired)
              OutlinedButton.icon(
                onPressed: _busy || access.paused || !ready
                    ? null
                    : () => Navigator.of(context).push<void>(
                        MaterialPageRoute(
                          builder: (_) => LoopbackPage(
                            client: client,
                            onEmergencyPause: () => _session.setPaused(true),
                          ),
                        ),
                      ),
                icon: const Icon(Icons.lan_outlined),
                label: Text(l10n.localPreview),
              ),
          ],
        ),
      ],
    );
  }

  String _probeMessage(SampleProbe probe) {
    final l10n = context.strings;
    if (probe.count case final count?) return l10n.sampleCount(count);
    return switch (probe.denial) {
      SampleDenial.unpaired => l10n.accessDeniedUnpaired,
      SampleDenial.expired => l10n.accessDeniedExpired,
      SampleDenial.paused => l10n.accessDeniedPaused,
      SampleDenial.locked => l10n.accessDeniedLocked,
      _ => l10n.accessDeniedPolicy,
    };
  }
}

class AccessControls extends StatelessWidget {
  const AccessControls({
    required this.session,
    this.lightOnDark = false,
    super.key,
  });

  final OwnerSession session;
  final bool lightOnDark;

  @override
  Widget build(BuildContext context) {
    final l10n = context.strings;
    final access = session.access;
    final (state, icon) = switch (access) {
      null => (
        session.busy ? l10n.nativeLoading : l10n.accessUnavailable,
        Icons.info_outline,
      ),
      _ when access.paused => (l10n.accessPaused, Icons.shield_outlined),
      _ when access.availability == SampleAvailability.locked => (
        l10n.accessLocked,
        Icons.lock_outline,
      ),
      _ when access.availability == SampleAvailability.unavailable => (
        l10n.accessBlocked,
        Icons.warning_amber,
      ),
      _ => (l10n.accessActive, Icons.shield),
    };
    final theme = Theme.of(context);
    final color = lightOnDark ? Colors.white : theme.colorScheme.onSurface;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Icon(icon, size: 26, color: color),
        const SizedBox(height: 8),
        Semantics(
          liveRegion: true,
          header: true,
          child: Text(
            state,
            style: theme.textTheme.headlineSmall?.copyWith(
              color: color,
              fontWeight: FontWeight.w600,
            ),
          ),
        ),
        const SizedBox(height: 12),
        if (access != null)
          FilledButton(
            style: lightOnDark
                ? FilledButton.styleFrom(
                    backgroundColor: const Color(0xffdbf5e9),
                    foregroundColor: const Color(0xff103d33),
                  )
                : null,
            onPressed:
                session.busy ||
                    (access.paused &&
                        access.availability != SampleAvailability.available)
                ? null
                : () => session.setPaused(!access.paused),
            child: Text(access.paused ? l10n.resume : l10n.pause),
          )
        else if (!session.busy)
          FilledButton(onPressed: session.refresh, child: Text(l10n.retry)),
      ],
    );
  }
}
