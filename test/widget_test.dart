import 'package:andhub_sms/main.dart';
import 'package:andhub_sms/owner/owner_foundation.g.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

const _channelPrefix = 'dev.flutter.pigeon.andhub_sms.OwnerFoundationApi';

Future<void> _demoControl(WidgetTester tester, String text) async {
  final finder = find.text(text);
  await tester.scrollUntilVisible(
    finder,
    120,
    scrollable: find.byType(Scrollable).first,
  );
  await tester.ensureVisible(finder);
  await tester.pumpAndSettle();
  await tester.tap(finder);
  await tester.pumpAndSettle();
}

void main() {
  testWidgets('owner shell reads and changes typed native status', (
    tester,
  ) async {
    await _useTallPhone(tester);
    final messenger = tester.binding.defaultBinaryMessenger;
    const codec = OwnerFoundationApi.pigeonChannelCodec;
    var enabled = false;
    FoundationStatus status() => FoundationStatus(
      mode: enabled ? FoundationMode.synthetic : FoundationMode.paused,
      fixtureCount: enabled ? 3 : 0,
    );

    messenger.setMockDecodedMessageHandler<Object?>(
      const BasicMessageChannel('$_channelPrefix.inspect', codec),
      (request) async {
        expect(request, isNull);
        return [status()];
      },
    );
    messenger.setMockDecodedMessageHandler<Object?>(
      const BasicMessageChannel('$_channelPrefix.setSyntheticEnabled', codec),
      (request) async {
        enabled = (request as List<Object?>).single! as bool;
        return [status()];
      },
    );

    await tester.pumpWidget(const AndHubApp());
    await tester.pumpAndSettle();
    await _demoControl(tester, 'Start demo');
    expect(
      find.text('3 sample messages available on this device.'),
      findsOneWidget,
    );

    await _demoControl(tester, 'Pause demo');
    expect(find.text('Demo paused'), findsOneWidget);
  });

  testWidgets('keystore denial hides fixture controls and can retry', (
    tester,
  ) async {
    await _useTallPhone(tester);
    final messenger = tester.binding.defaultBinaryMessenger;
    var available = false;
    messenger.setMockDecodedMessageHandler<Object?>(
      const BasicMessageChannel(
        '$_channelPrefix.inspect',
        OwnerFoundationApi.pigeonChannelCodec,
      ),
      (_) async => [
        FoundationStatus(
          mode: available
              ? FoundationMode.paused
              : FoundationMode.keystoreUnavailable,
          fixtureCount: 0,
        ),
      ],
    );

    await tester.pumpWidget(const AndHubApp());
    await tester.pumpAndSettle();
    await tester.scrollUntilVisible(
      find.text('Android Keystore unavailable'),
      120,
      scrollable: find.byType(Scrollable).first,
    );
    expect(find.text('Android Keystore unavailable'), findsOneWidget);
    expect(find.text('Start demo'), findsNothing);

    available = true;
    final retry = find.widgetWithText(OutlinedButton, 'Try again');
    await tester.ensureVisible(retry);
    await tester.pumpAndSettle();
    await tester.tap(retry);
    await tester.pumpAndSettle();
    expect(find.text('Demo paused'), findsOneWidget);
  });

  testWidgets('missing native binding keeps the demo closed', (tester) async {
    await _useTallPhone(tester);
    tester.binding.defaultBinaryMessenger.setMockDecodedMessageHandler<Object?>(
      const BasicMessageChannel(
        '$_channelPrefix.inspect',
        OwnerFoundationApi.pigeonChannelCodec,
      ),
      (_) async => null,
    );
    await tester.pumpWidget(const AndHubApp());
    await tester.pumpAndSettle();
    await tester.scrollUntilVisible(
      find.text('Local core unavailable'),
      120,
      scrollable: find.byType(Scrollable).first,
    );
    expect(find.text('Local core unavailable'), findsOneWidget);
    expect(find.text('Start demo'), findsNothing);
  });
}

Future<void> _useTallPhone(WidgetTester tester) async {
  await tester.binding.setSurfaceSize(const Size(430, 1000));
  addTearDown(() => tester.binding.setSurfaceSize(null));
}
