import 'dart:async';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

import 'owner_foundation.g.dart';

/// A presentation snapshot of the native authority shared by the owner tabs.
class OwnerSession extends ChangeNotifier {
  final api = OwnerAccessApi();
  SampleAccess? access;
  bool busy = false;
  bool _disposed = false;
  Timer? _expiry;

  Future<void> refresh() => update(api.inspectAccess);

  Future<void> update(Future<SampleAccess> Function() request) async {
    if (busy || _disposed) return;
    busy = true;
    notifyListeners();
    try {
      access = await request();
    } on PlatformException {
      access = null;
    } finally {
      busy = false;
      if (!_disposed) {
        _scheduleExpiry();
        notifyListeners();
      }
    }
  }

  Future<void> setPaused(bool paused) =>
      update(() => api.setAccessPaused(paused));

  void _scheduleExpiry() {
    _expiry?.cancel();
    final now = DateTime.now().millisecondsSinceEpoch;
    int? next;
    for (final pairing in access?.clients ?? const <SamplePairing>[]) {
      final expiry = pairing.expiresAt;
      if (expiry != null && expiry > now && (next == null || expiry < next)) {
        next = expiry;
      }
    }
    if (next != null) {
      _expiry = Timer(Duration(milliseconds: next - now), () {
        _scheduleExpiry();
        notifyListeners();
      });
    }
  }

  @override
  void dispose() {
    _disposed = true;
    _expiry?.cancel();
    super.dispose();
  }
}

extension PairingStatus on SamplePairing {
  bool get active =>
      expiresAt != null && DateTime.now().millisecondsSinceEpoch < expiresAt!;
}
