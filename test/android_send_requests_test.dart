import 'package:andhub_sms/owner/owner_foundation.g.dart';
import 'package:andhub_sms/owner/send_lab_panel.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

void main() {
  testWidgets(
    'Android requests display the exact draft and send only a review decision',
    (tester) async {
      var allowed = <String>['EXPENSES'];
      final grantChanges = <List<Object?>>[];
      final decisions = <List<Object?>>[];
      const body = 'AndHub synthetic SMS fixture';
      const recipient = '+14155550123';
      const draftId = 'android-sms-fixture';
      final messenger = tester.binding.defaultBinaryMessenger;

      void mock(String method, Future<Object?> Function(Object?) response) {
        messenger.setMockDecodedMessageHandler<Object?>(
          BasicMessageChannel(
            'dev.flutter.pigeon.andhub_sms.OwnerSendLabApi.$method',
            OwnerSendLabApi.pigeonChannelCodec,
          ),
          response,
        );
      }

      mock(
        'inspect',
        (_) async => [
          SendLabSnapshot(
            allowed: allowed,
            pending: [
              if (decisions.isEmpty)
                SendLabDraft(
                  id: draftId,
                  client: 'EXPENSES',
                  recipient: recipient,
                  body: body,
                  sim: 'SIM 2',
                ),
              SendLabDraft(
                id: 'mcp-draft',
                client: 'MCP',
                recipient: recipient,
                body: 'MCP connection fixture',
                sim: 'SIM 1',
              ),
            ],
            submitted: 0,
            carrierEnabled: true,
            carrierPermitted: true,
            carrierActions: [],
            androidSending: true,
            mcpSending: true,
            mcpSubmitted: 2,
          ),
        ],
      );
      mock('setAllowed', (message) async {
        grantChanges.add(message as List<Object?>);
        allowed = [];
        return [];
      });
      mock('review', (message) async {
        decisions.add(message as List<Object?>);
        return [true];
      });

      await tester.pumpWidget(
        const MaterialApp(
          home: Scaffold(body: SingleChildScrollView(child: SendLabPanel())),
        ),
      );
      await tester.pumpAndSettle();
      expect(find.text('Android SMS requests'), findsOneWidget);
      expect(find.text('Samsung carrier qualification'), findsNothing);
      expect(find.text('Allow MCP SMS send'), findsNothing);
      expect(find.text('MCP connection fixture'), findsNothing);
      expect(find.text('Revoke Expenses SMS send'), findsOneWidget);
      expect(find.text('Recipient $recipient'), findsOneWidget);
      expect(find.text('Sending line SIM 2'), findsOneWidget);
      expect(find.text(body), findsOneWidget);
      expect(decisions, isEmpty);

      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
      await tester.pumpAndSettle();
      expect(find.text(body), findsNothing);
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
      await tester.pumpAndSettle();
      expect(find.text(body), findsOneWidget);

      expect(find.text('Allow Reconciliation SMS send'), findsNothing);
      await tester.tap(find.text('Revoke Expenses SMS send'));
      await tester.pumpAndSettle();
      expect(grantChanges, [
        ['EXPENSES', false],
      ]);
      expect(decisions, isEmpty);

      final approve = find.text('Approve Expenses SMS');
      await tester.ensureVisible(approve);
      await tester.tap(approve);
      await tester.pumpAndSettle();
      expect(decisions, [
        [draftId, true],
      ]);
      expect(find.text(body), findsNothing);
      expect(find.text('Submitted SMS: 0'), findsOneWidget);
    },
  );
}
