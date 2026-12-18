import 'dart:async';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'owner.g.dart';

void main() => runApp(const MaterialApp(home: OwnerLab()));

class OwnerLab extends StatefulWidget {
  const OwnerLab({super.key});

  @override
  State<OwnerLab> createState() => _OwnerLabState();
}

class _OwnerLabState extends State<OwnerLab> implements LabOwnerEvents {
  final LabOwnerApi _api = LabOwnerApi();
  final _event = Completer<LabCapability>();
  String _result = 'Testing native interop';

  @override
  void initState() {
    super.initState();
    LabOwnerEvents.setUp(this);
    _verify();
  }

  @override
  Future<void> observed(LabCapability capability) async {
    if (!_event.isCompleted) _event.complete(capability);
  }

  Future<void> _verify() async {
    try {
      final snapshot = await _api.inspect(false);
      final event = await _event.future.timeout(const Duration(seconds: 3));
      if (!snapshot.synthetic ||
          snapshot.source != 'kotlin' ||
          !event.synthetic ||
          event.source != 'kotlin') {
        throw StateError('Typed capability or event did not match');
      }
      try {
        await _api.inspect(true);
        throw StateError('Simulated denial unexpectedly succeeded');
      } on PlatformException catch (error) {
        if (error.code != 'permission_denied') rethrow;
      }
      _report('PIGEON_PASS');
    } on Object {
      _report('PIGEON_FAIL');
    }
  }

  void _report(String result) {
    debugPrint(result);
    if (mounted) setState(() => _result = result);
  }

  @override
  void dispose() {
    LabOwnerEvents.setUp(null);
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    body: Center(
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Text(_result),
          TextButton(
            onPressed: () async => _api.closeOwnerScreen(),
            child: const Text('Close owner screen'),
          ),
        ],
      ),
    ),
  );
}
