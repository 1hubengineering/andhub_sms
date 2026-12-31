import 'dart:async';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'owner_foundation.g.dart';
import 'owner_widgets.dart';

class SendLabPanel extends StatefulWidget {
  const SendLabPanel({super.key});

  @override
  State<SendLabPanel> createState() => _SendLabPanelState();
}

class _SendLabPanelState extends State<SendLabPanel> {
  final _api = OwnerSendLabApi();
  final _composer = OwnerSmsComposerApi();
  late final AppLifecycleListener _lifecycle;
  SendLabSnapshot? _snapshot;
  bool _busy = false;
  bool _foreground = true;
  bool _refreshOnIdle = false;
  int _lifecycleEpoch = 0;
  String? _message;

  static const _client = 'EXPENSES';

  @override
  void initState() {
    super.initState();
    _lifecycle = AppLifecycleListener(
      onInactive: () {
        _foreground = false;
        _lifecycleEpoch++;
        _refreshOnIdle = false;
        if (_snapshot?.androidSending == true) {
          setState(() => _snapshot = null);
        }
      },
      onResume: () {
        _foreground = true;
        if (_busy) {
          _refreshOnIdle = true;
        } else {
          unawaited(_refresh());
        }
      },
    );
    unawaited(_refresh());
  }

  @override
  void dispose() {
    _lifecycle.dispose();
    super.dispose();
  }

  Future<void> _refresh([Future<void> Function()? mutation]) async {
    if (_busy || !_foreground) return;
    final epoch = _lifecycleEpoch;
    setState(() {
      _busy = true;
      _message = null;
    });
    try {
      await mutation?.call();
      if (!mounted || !_foreground || epoch != _lifecycleEpoch) return;
      final snapshot = await _api.inspect();
      if (mounted && _foreground && epoch == _lifecycleEpoch) {
        setState(() => _snapshot = snapshot);
      }
    } on PlatformException {
      if (mounted && _foreground && epoch == _lifecycleEpoch) {
        setState(() {
          _message = 'The request could not be updated. Check the connection and try again.';
        });
      }
    } finally {
      if (mounted) {
        setState(() => _busy = false);
        if (_refreshOnIdle && _foreground) {
          _refreshOnIdle = false;
          unawaited(_refresh());
        }
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final snapshot = _snapshot;
    if (snapshot == null || snapshot.androidSending != true) {
      return const SizedBox.shrink();
    }
    final direct = snapshot.directSending == true;
    final submitted = 'Submitted SMS: ${snapshot.submitted}';
    return OwnerPanel(
      children: [
        const OwnerHeading('Android SMS requests'),
        Semantics(
          container: true,
          label: submitted,
          excludeSemantics: true,
          child: Text(submitted),
        ),
        Text(
          direct
              ? 'Set the phone numbers and SIMs the Expenses companion may use. SMS charges may apply.'
              : 'Allow the Expenses companion to request SMS. Each message requires approval.',
        ),
        if (!snapshot.carrierPermitted)
          OutlinedButton(
            onPressed: _busy ? null : _requestSmsAccess,
            child: const Text('Allow SMS and Phone access for client sends'),
          ),
        if (_message case final message?) Text(message),
        OutlinedButton(
          onPressed: _busy || !snapshot.carrierPermitted
              ? null
              : direct && !snapshot.allowed.contains(_client)
              ? () => _directGrant(_client, 'Expenses')
              : () => _refresh(
                  () => _api.setAllowed(
                    _client,
                    !snapshot.allowed.contains(_client),
                  ),
                ),
          child: Text(
            '${snapshot.allowed.contains(_client) ? 'Revoke' : 'Allow'} Expenses SMS send',
          ),
        ),
        if (!direct)
          OutlinedButton(
            onPressed: _busy ? null : () => _refresh(),
            child: const Text('Refresh pending SMS approvals'),
          ),
        for (final draft in snapshot.pending.where(
          (draft) => !direct && draft.client == _client,
        )) ...[
          const Text('Expenses'),
          Semantics(
            container: true,
            label: 'Recipient ${draft.recipient}',
            excludeSemantics: true,
            child: Text('Recipient ${draft.recipient}'),
          ),
          Semantics(
            container: true,
            label: 'Sending line ${draft.sim}',
            excludeSemantics: true,
            child: Text('Sending line ${draft.sim}'),
          ),
          Semantics(
            container: true,
            label: draft.body,
            excludeSemantics: true,
            child: Text(draft.body),
          ),
          FilledButton(
            onPressed: _busy || !snapshot.carrierPermitted
                ? null
                : () => _review(draft, true),
            child: const Text('Approve Expenses SMS'),
          ),
          OutlinedButton(
            onPressed: _busy ? null : () => _review(draft, false),
            child: const Text('Deny Expenses SMS'),
          ),
        ],
      ],
    );
  }

  Future<void> _directGrant(String client, String label) async {
    final epoch = _lifecycleEpoch;
    final available = await _composer.inspect();
    if (!mounted || !_foreground || epoch != _lifecycleEpoch) return;
    if (available == null || available.activeSlots.isEmpty) {
      setState(
        () => _message =
            'Grant Phone and SMS access and check that a SIM is active.',
      );
      return;
    }
    final chosen = <int>{};
    var numbers = '';
    final grant = await showDialog<(List<String>, List<int>)>(
      context: context,
      builder: (context) => StatefulBuilder(
        builder: (context, update) => AlertDialog(
          title: Text('Allow $label to send SMS'),
          content: SingleChildScrollView(
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                const Text(
                  'This client can send directly to these numbers using the selected SIMs.',
                ),
                TextFormField(
                  decoration: const InputDecoration(
                    labelText: 'Approved phone numbers',
                    helperText: 'Enter one mobile number per line',
                  ),
                  maxLength: 540,
                  maxLines: 4,
                  onChanged: (value) => update(() => numbers = value),
                ),
                for (final slot in available.activeSlots)
                  CheckboxListTile(
                    title: Text('SIM $slot'),
                    value: chosen.contains(slot),
                    onChanged: (value) => update(() {
                      if (value == true) {
                        chosen.add(slot);
                      } else {
                        chosen.remove(slot);
                      }
                    }),
                  ),
              ],
            ),
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(context),
              child: const Text('Cancel'),
            ),
            FilledButton(
              onPressed: numbers.trim().isEmpty || chosen.isEmpty
                  ? null
                  : () => Navigator.pop(context, (
                      numbers
                          .split(RegExp(r'[\n,]+'))
                          .map((value) => value.trim())
                          .where((value) => value.isNotEmpty)
                          .toList(),
                      chosen.toList(),
                    )),
              child: const Text('Allow direct sends'),
            ),
          ],
        ),
      ),
    );
    if (!mounted || !_foreground || epoch != _lifecycleEpoch || grant == null) {
      return;
    }
    await _refresh(() async {
      if (!await _api.allowDirect(client, grant.$1, grant.$2) && mounted) {
        setState(
          () => _message =
              'Check the client connection, mobile numbers, and selected SIMs.',
        );
      }
    });
  }

  Future<void> _requestSmsAccess() => _refresh(() async {
    if (!await _composer.requestAccess() && mounted) {
      setState(
        () => _message = 'Grant SMS and Phone access in Android Settings.',
      );
    }
  });

  Future<void> _review(SendLabDraft draft, bool approved) => _refresh(() async {
    if (!await _api.review(draft.id, approved) && mounted) {
      setState(
        () => _message = 'This draft is no longer available for review.',
      );
    }
  });
}
