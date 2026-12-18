import 'dart:async';

import 'package:andhub_sms/owner/access_page.dart';
import 'package:andhub_sms/l10n/generated/app_localizations.dart';
import 'package:andhub_sms/owner/owner_foundation.g.dart';
import 'package:andhub_sms/owner/owner_session.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

const _prefix = 'dev.flutter.pigeon.andhub_sms.OwnerAccessApi';

Future<void> _mountAccess(WidgetTester tester) async {
  await tester.binding.setSurfaceSize(const Size(430, 1000));
  addTearDown(() => tester.binding.setSurfaceSize(null));
  final session = OwnerSession();
  addTearDown(session.dispose);
  await tester.pumpWidget(
    MaterialApp(
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: AccessPage(session: session)),
    ),
  );
  unawaited(session.refresh());
  await tester.pumpAndSettle();
}

void main() {
  testWidgets('pair and test one named sample client through typed controls', (
    tester,
  ) async {
    final semantics = tester.ensureSemantics();
    final messenger = tester.binding.defaultBinaryMessenger;
    const codec = OwnerAccessApi.pigeonChannelCodec;
    SamplePreset? preset;
    final expiry = DateTime.now().add(const Duration(minutes: 30));
    SampleAccess status() => SampleAccess(
      paused: true,
      clients: [
        SamplePairing(client: SampleClient.expenses, sender: 'DEMO-EXPENSES'),
        SamplePairing(
          client: SampleClient.reconciliation,
          sender: 'DEMO-RECONCILIATION',
          preset: preset,
          expiresAt: preset == null ? null : expiry.millisecondsSinceEpoch,
        ),
      ],
      audit: [],
    );

    messenger.setMockDecodedMessageHandler<Object?>(
      const BasicMessageChannel('$_prefix.inspectAccess', codec),
      (_) async => [status()],
    );
    messenger.setMockDecodedMessageHandler<Object?>(
      const BasicMessageChannel('$_prefix.pairSample', codec),
      (request) async {
        expect(request, [
          SampleClient.reconciliation,
          SamplePreset.transactions,
        ]);
        preset = SamplePreset.transactions;
        return [status()];
      },
    );
    messenger.setMockDecodedMessageHandler<Object?>(
      const BasicMessageChannel('$_prefix.probeSample', codec),
      (request) async {
        expect(request, [SampleClient.reconciliation]);
        return [SampleProbe(denial: SampleDenial.paused)];
      },
    );

    await _mountAccess(tester);
    expect(find.bySemanticsLabel('Resume access'), findsOneWidget);
    await tester.tap(find.text('Reconciliation'));
    await tester.pumpAndSettle();
    await tester.ensureVisible(find.text('Pair transactions'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Pair transactions'));
    await tester.pumpAndSettle();
    expect(preset, isNull);
    await tester.tap(find.text('Allow access'));
    await tester.pumpAndSettle();
    expect(find.text('Transaction metadata access'), findsOneWidget);
    expect(find.text('Allowed sender DEMO-RECONCILIATION'), findsOneWidget);
    await tester.ensureVisible(find.bySemanticsLabel('Check access'));
    await tester.pumpAndSettle();
    await tester.tap(find.bySemanticsLabel('Check access'));
    await tester.pumpAndSettle();
    expect(
      find.text('Access denied. All sample app access is paused.'),
      findsOneWidget,
    );
    await tester.ensureVisible(find.text('Expenses'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Expenses'));
    await tester.pumpAndSettle();
    expect(find.text('Unpaired'), findsOneWidget);
    expect(
      find.text('Access denied. All sample app access is paused.'),
      findsNothing,
    );
    semantics.dispose();
  });

  testWidgets('unavailable local settings hide access controls', (
    tester,
  ) async {
    tester.binding.defaultBinaryMessenger.setMockDecodedMessageHandler<Object?>(
      const BasicMessageChannel(
        '$_prefix.inspectAccess',
        OwnerAccessApi.pigeonChannelCodec,
      ),
      (_) async => ['access-unavailable', 'Unavailable fixture store', null],
    );
    await _mountAccess(tester);
    expect(find.text('Local access settings unavailable'), findsOneWidget);
    expect(find.text('Try again'), findsOneWidget);
    expect(find.text('Resume access'), findsNothing);
    expect(find.text('Pair metadata'), findsNothing);
  });
}
