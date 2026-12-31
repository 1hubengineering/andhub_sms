import 'dart:async';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'owner_foundation.g.dart';
import 'owner_widgets.dart';

class ReadTrialPage extends StatefulWidget {
  const ReadTrialPage({super.key});

  @override
  State<ReadTrialPage> createState() => _ReadTrialPageState();
}

class _ReadTrialPageState extends State<ReadTrialPage>
    with WidgetsBindingObserver {
  final _api = OwnerReadTrialApi();
  ReadTrialStatus? _status;
  bool _busy = false;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    unawaited(_run(_api.inspect));
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) unawaited(_run(_api.inspect));
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  Future<void> _run(Future<ReadTrialStatus> Function() operation) async {
    if (_busy) return;
    setState(() => _busy = true);
    ReadTrialStatus result;
    try {
      result = await operation();
    } on PlatformException {
      result = ReadTrialStatus(state: ReadTrialState.unavailable);
    }
    if (!mounted) return;
    setState(() {
      _status = result;
      _busy = false;
    });
  }

  Future<ReadTrialStatus> _requestPermission() async {
    await _api.requestReadPermission();
    return _api.inspect();
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.strings;
    final state = _status?.state;
    final message = switch (state) {
      ReadTrialState.permissionRequired => l10n.readTrialPermissionRequired,
      ReadTrialState.unarmed => l10n.readTrialUnarmed,
      ReadTrialState.armed => l10n.readTrialArmed,
      ReadTrialState.absent => l10n.readTrialAbsent,
      ReadTrialState.matched => l10n.readTrialMatched,
      ReadTrialState.duplicate => l10n.readTrialDuplicate,
      ReadTrialState.unavailable => l10n.readTrialUnavailable,
      null => l10n.nativeLoading,
    };
    return OwnerList(
      children: [
        Text(l10n.readTrialIntro),
        const SizedBox(height: 12),
        OwnerPanel(
          children: [
            Semantics(liveRegion: true, child: Text(message)),
            if (_status?.marker case final marker?) SelectableText(marker),
          ],
        ),
        if (state == ReadTrialState.permissionRequired)
          FilledButton(
            onPressed: _busy ? null : () => _run(_requestPermission),
            child: Text(l10n.readTrialRequestPermission),
          ),
        if (state == ReadTrialState.unarmed)
          FilledButton(
            onPressed: _busy ? null : () => _run(_api.arm),
            child: Text(l10n.readTrialArm),
          ),
        OutlinedButton(
          onPressed: _busy ? null : () => _run(_api.verify),
          child: Text(l10n.readTrialVerify),
        ),
        TextButton(
          onPressed: _busy ? null : () => _run(_api.inspect),
          child: Text(l10n.readTrialRefresh),
        ),
      ],
    );
  }
}
