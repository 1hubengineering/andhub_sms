import 'dart:async';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'owner_foundation.g.dart';
import 'owner_widgets.dart';

class LoopbackPage extends StatefulWidget {
  const LoopbackPage({
    required this.client,
    required this.onEmergencyPause,
    super.key,
  });

  final SampleClient client;
  final Future<void> Function() onEmergencyPause;

  @override
  State<LoopbackPage> createState() => _LoopbackPageState();
}

enum _PreviewOutcome { stopped, expired, allowed, denied }

class _LoopbackPageState extends State<LoopbackPage>
    with WidgetsBindingObserver {
  final _api = OwnerLoopbackApi();
  LoopbackLease? _lease;
  DateTime? _deadline;
  Timer? _expiry;
  String? _errorCode;
  _PreviewOutcome? _outcome;
  bool _starting = false;
  bool _stopping = false;
  bool _checking = false;
  int _generation = 0;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state != AppLifecycleState.resumed && (_starting || _lease != null)) {
      unawaited(_stop());
    }
  }

  Future<void> _start() async {
    final generation = ++_generation;
    setState(() {
      _starting = true;
      _errorCode = null;
      _outcome = null;
    });
    try {
      final lease = await _api.start(widget.client);
      if (!mounted || generation != _generation) return;
      final duration = Duration(milliseconds: lease.durationMillis);
      setState(() {
        _lease = lease;
        _deadline = DateTime.now().add(duration);
      });
      _expiry = Timer(duration, () => _stop(_PreviewOutcome.expired));
    } on PlatformException catch (error) {
      if (mounted && generation == _generation) {
        setState(() => _errorCode = error.code);
      }
    } finally {
      if (mounted && generation == _generation) {
        setState(() => _starting = false);
      }
    }
  }

  Future<void> _stopNative() async {
    try {
      await _api.stop();
    } on PlatformException {
      // Android also closes the listener when the owner activity detaches.
    }
  }

  Future<void> _stop([
    _PreviewOutcome outcome = _PreviewOutcome.stopped,
  ]) async {
    if (_stopping) return;
    ++_generation;
    _expiry?.cancel();
    setState(() {
      _lease = null;
      _deadline = null;
      _starting = false;
      _checking = false;
      _stopping = true;
      _errorCode = null;
      _outcome = outcome;
    });
    await _stopNative();
    if (mounted) setState(() => _stopping = false);
  }

  Future<void> _check(LoopbackLease lease) async {
    final generation = _generation;
    setState(() => _checking = true);
    var allowed = false;
    try {
      allowed = await _api.checkAccess(lease.bearer);
    } on PlatformException {
      // Use the same controlled failure for an unavailable native binding.
    } finally {
      if (mounted && generation == _generation) {
        setState(() {
          _checking = false;
          _outcome = allowed ? _PreviewOutcome.allowed : _PreviewOutcome.denied;
        });
      }
    }
  }

  Future<void> _emergencyPause() async {
    await _stop();
    if (!mounted) return;
    await widget.onEmergencyPause();
    if (mounted) Navigator.of(context).pop();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _expiry?.cancel();
    if (_starting || _lease != null) unawaited(_stopNative());
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.strings;
    final lease = _lease;
    final error = switch (_errorCode) {
      null => null,
      'bind-failed' => l10n.previewBindError,
      'grant-required' || 'grant-expired' => l10n.previewGrantError,
      'access-paused' => l10n.previewPausedError,
      _ => l10n.previewStartError,
    };
    final outcome = switch (_outcome) {
      null => null,
      _PreviewOutcome.allowed => l10n.previewCheckPassed,
      _PreviewOutcome.denied => l10n.previewCheckFailed,
      _PreviewOutcome.expired => l10n.previewExpired,
      _PreviewOutcome.stopped => l10n.previewStopped,
    };
    return Scaffold(
      appBar: AppBar(title: Text(l10n.localPreview)),
      body: SafeArea(
        child: OwnerList(
          children: [
            OwnerHeading(
              l10n.previewSampleName(widget.client.label(l10n)),
              large: true,
            ),
            const SizedBox(height: 8),
            Text(l10n.localhostDetail),
            const SizedBox(height: 16),
            OwnerPanel(
              children: [
                Text(l10n.restVersion),
                const SelectableText('http://127.0.0.1:18765/v1'),
                const SizedBox(height: 8),
                Text(l10n.mcpVersion),
                const SelectableText('http://127.0.0.1:18765/mcp/v1'),
              ],
            ),
            Text(l10n.pinNote),
            const SizedBox(height: 12),
            if (error != null) Semantics(liveRegion: true, child: Text(error)),
            if (lease == null)
              Align(
                alignment: AlignmentDirectional.centerStart,
                child: FilledButton(
                  onPressed: _starting || _stopping ? null : _start,
                  child: Text(
                    _starting ? l10n.startingPreview : l10n.startPreview,
                  ),
                ),
              )
            else
              OwnerPanel(
                children: [
                  Semantics(
                    liveRegion: true,
                    child: OwnerHeading(l10n.previewRunning),
                  ),
                  if (_deadline case final deadline?)
                    Text(
                      l10n.sessionExpires(
                        context.localTime(deadline.millisecondsSinceEpoch),
                      ),
                    ),
                  const SizedBox(height: 8),
                  SelectableText('Bearer ${lease.bearer}'),
                  const SizedBox(height: 8),
                  Text(l10n.credentialHelp),
                  const SizedBox(height: 12),
                  Wrap(
                    spacing: 8,
                    children: [
                      FilledButton(
                        onPressed: _stop,
                        child: Text(l10n.stopPreview),
                      ),
                      OutlinedButton(
                        onPressed: _checking ? null : () => _check(lease),
                        child: Text(l10n.checkPreview),
                      ),
                      TextButton(
                        onPressed: _emergencyPause,
                        child: Text(l10n.pause),
                      ),
                    ],
                  ),
                ],
              ),
            if (outcome != null)
              Semantics(liveRegion: true, child: Text(outcome)),
          ],
        ),
      ),
    );
  }
}
