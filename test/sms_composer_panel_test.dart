import 'dart:async';

import 'package:andhub_sms/owner/owner_foundation.g.dart';
import 'package:andhub_sms/owner/owner_sms_pages.dart';
import 'package:andhub_sms/owner/sms_composer_panel.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

void main() {
  testWidgets('group compose sends distinct numbers from one selected SIM', (
    tester,
  ) async {
    final sent = <List<Object?>>[];
    final actions = <CarrierLabAction>[];
    final messenger = tester.binding.defaultBinaryMessenger;
    messenger.setMockDecodedMessageHandler<Object?>(
      const BasicMessageChannel(
        'dev.flutter.pigeon.andhub_sms.OwnerSenderPickerApi.normalize',
        OwnerSenderPickerApi.pigeonChannelCodec,
      ),
      (request) async => [(request! as List<Object?>).single],
    );
    void mock(String operation, Object Function(Object?) response) {
      messenger.setMockDecodedMessageHandler<Object?>(
        BasicMessageChannel(
          'dev.flutter.pigeon.andhub_sms.OwnerSmsComposerApi.$operation',
          OwnerSmsComposerApi.pigeonChannelCodec,
        ),
        (request) async => [response(request)],
      );
    }

    mock(
      'inspect',
      (_) => SmsComposerSnapshot(
        permitted: true,
        activeSlots: [1, 2],
        suggestedSlot: 1,
        actions: actions,
      ),
    );
    mock('sendNow', (request) {
      sent.add(request! as List<Object?>);
      final id = 'send-${sent.length}';
      actions.add(
        CarrierLabAction(draftId: id, sim: 'SIM 2', state: 'submitted'),
      );
      return OwnerSmsSubmission(id: id);
    });
    await tester.pumpWidget(const MaterialApp(home: OwnerNewChatPage()));
    final field = find.byType(TextField);
    expect(
      find.descendant(of: field, matching: find.byTooltip('Choose a contact')),
      findsOneWidget,
    );
    await tester.tap(find.text('Group message'));
    await tester.pumpAndSettle();
    final add = find.text('Add recipient');
    for (final number in ['0900000000', '+251900000000']) {
      await tester.enterText(field, number);
      await tester.pump();
      await tester.tap(add);
      await tester.pumpAndSettle();
    }
    expect(find.byType(InputChip), findsOneWidget);
    expect(
      tester
          .widget<FilledButton>(find.widgetWithText(FilledButton, 'Continue'))
          .onPressed,
      isNull,
    );
    await tester.enterText(field, '0900000001');
    await tester.pump();
    await tester.tap(add);
    await tester.pumpAndSettle();
    expect(find.byType(InputChip), findsNWidgets(2));
    await tester.tap(find.text('Continue'));
    await tester.pumpAndSettle();
    await tester.enterText(field, 'AndHub synthetic group');
    await tester.tap(find.byTooltip('Choose SIM'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('SIM 2'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Send separate SMS messages'));
    await tester.pumpAndSettle();
    expect(sent, [
      ['+251900000000', 'AndHub synthetic group', 2],
      ['+251900000001', 'AndHub synthetic group', 2],
    ]);
    expect(find.textContaining('Submitted to carrier'), findsNWidgets(2));
  });

  testWidgets('group retry targets only definitively blocked recipients', (
    tester,
  ) async {
    final sent = <String>[];
    final actions = <CarrierLabAction>[];
    final messenger = tester.binding.defaultBinaryMessenger;
    void mock(String operation, Object Function(Object?) response) {
      messenger.setMockDecodedMessageHandler<Object?>(
        BasicMessageChannel(
          'dev.flutter.pigeon.andhub_sms.OwnerSmsComposerApi.$operation',
          OwnerSmsComposerApi.pigeonChannelCodec,
        ),
        (request) async => [response(request)],
      );
    }

    mock(
      'inspect',
      (_) => SmsComposerSnapshot(
        permitted: true,
        activeSlots: [1, 2],
        suggestedSlot: 1,
        actions: actions,
      ),
    );
    mock('sendNow', (request) {
      final [recipient, body, slot] = request! as List<Object?>;
      expect(body, 'AndHub synthetic group');
      expect(slot, 2);
      sent.add(recipient! as String);
      final id = 'send-${sent.length}';
      actions.add(
        CarrierLabAction(
          draftId: id,
          sim: 'SIM 2',
          state: switch (sent.length) {
            2 => 'outcome_unknown',
            3 => 'failed',
            _ => 'submitted',
          },
        ),
      );
      return OwnerSmsSubmission(id: id);
    });
    await tester.pumpWidget(
      const MaterialApp(
        home: Scaffold(
          body: SmsComposerPanel(
            compact: true,
            initialBody: 'AndHub synthetic group',
            replySlot: 2,
            groupRecipients: [
              '+251900000000',
              '+251900000001',
              '+251900000002',
            ],
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    await tester.tap(find.text('Send separate SMS messages'));
    await tester.pumpAndSettle();
    expect(find.text('+251900000000 · Submitted to carrier'), findsOneWidget);
    expect(find.text('+251900000001 · Send outcome unknown'), findsOneWidget);
    expect(find.text('+251900000002 · Not sent'), findsOneWidget);
    expect(sent, ['+251900000000', '+251900000001', '+251900000002']);
    await tester.tap(find.text('Send to remaining recipients'));
    await tester.pumpAndSettle();
    expect(sent, [
      '+251900000000',
      '+251900000001',
      '+251900000002',
      '+251900000002',
    ]);
    expect(find.text('+251900000002 · Submitted to carrier'), findsOneWidget);
    expect(find.text('Send to remaining recipients'), findsNothing);
  });

  testWidgets('inserts emoji at the cursor and preserves a rejected draft', (
    tester,
  ) async {
    final messenger = tester.binding.defaultBinaryMessenger;
    const api = 'dev.flutter.pigeon.andhub_sms.OwnerSmsComposerApi';
    const codec = OwnerSmsComposerApi.pigeonChannelCodec;
    messenger.setMockDecodedMessageHandler<Object?>(
      const BasicMessageChannel('$api.inspect', codec),
      (_) async => [
        SmsComposerSnapshot(
          permitted: true,
          activeSlots: [1],
          suggestedSlot: 1,
          actions: [],
        ),
      ],
    );
    messenger.setMockDecodedMessageHandler<Object?>(
      const BasicMessageChannel('$api.sendNow', codec),
      (request) async {
        expect(request, ['+251900000000', 'A👍B', 1]);
        return [
          OwnerSmsSubmission(error: 'Enter a message that fits in one SMS.'),
        ];
      },
    );
    await tester.pumpWidget(
      const MaterialApp(
        home: Scaffold(
          body: SmsComposerPanel(
            compact: true,
            initialBody: 'AB',
            replyAddress: '+251900000000',
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    final field = find.byType(TextField);
    tester.widget<TextField>(field).controller!.selection =
        const TextSelection.collapsed(offset: 1);
    await tester.tap(find.byTooltip('Insert emoji'));
    await tester.pumpAndSettle();
    await tester.tap(find.byTooltip('Thumbs up'));
    await tester.pumpAndSettle();
    expect(find.text('A👍B'), findsOneWidget);
    await tester.tap(find.byTooltip('Send SMS'));
    await tester.pumpAndSettle();
    expect(find.text('Enter a message that fits in one SMS.'), findsOneWidget);
    expect(find.text('A👍B'), findsOneWidget);
    expect(tester.widget<TextField>(field).readOnly, isFalse);
  });

  testWidgets(
    'waits for Android permission result and refreshes after revocation',
    (tester) async {
      const api = 'dev.flutter.pigeon.andhub_sms.OwnerSmsComposerApi';
      const codec = OwnerSmsComposerApi.pigeonChannelCodec;
      final messenger = tester.binding.defaultBinaryMessenger;
      var permitted = false;
      Completer<bool>? result;
      messenger.setMockDecodedMessageHandler<Object?>(
        const BasicMessageChannel('$api.inspect', codec),
        (_) async => [
          SmsComposerSnapshot(
            permitted: permitted,
            activeSlots: permitted ? [1, 2] : [],
            suggestedSlot: permitted ? 1 : null,
            actions: [],
          ),
        ],
      );
      messenger.setMockDecodedMessageHandler<Object?>(
        const BasicMessageChannel('$api.requestAccess', codec),
        (_) async {
          result = Completer<bool>();
          return [await result!.future];
        },
      );

      await tester.pumpWidget(
        const MaterialApp(
          home: Scaffold(
            body: SingleChildScrollView(child: SmsComposerPanel()),
          ),
        ),
      );
      await tester.pumpAndSettle();
      final allow = find.widgetWithText(
        OutlinedButton,
        'Allow SMS and Phone access',
      );
      await tester.tap(allow);
      await tester.pump();
      expect(tester.widget<OutlinedButton>(allow).onPressed, isNull);
      expect(find.text('Review SMS'), findsNothing);
      result!.complete(false);
      await tester.pumpAndSettle();
      expect(
        find.textContaining('Sending needs SMS and Phone access'),
        findsOneWidget,
      );
      expect(tester.widget<OutlinedButton>(allow).onPressed, isNotNull);

      await tester.tap(allow);
      await tester.pump();
      permitted = true;
      result!.complete(true);
      await tester.pumpAndSettle();
      expect(allow, findsNothing);
      expect(find.text('Review SMS'), findsOneWidget);

      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
      permitted = false;
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
      await tester.pumpAndSettle();
      expect(allow, findsOneWidget);
      expect(find.text('Review SMS'), findsNothing);
    },
  );

  testWidgets('switches SIM before review and only confirms the native draft', (
    tester,
  ) async {
    const recipient = '0900000000';
    const body = 'AndHub synthetic test';
    SendLabDraft? pending;
    final requests = <String>[];
    final messenger = tester.binding.defaultBinaryMessenger;
    void mock(String operation, Object? Function(Object?) response) {
      messenger.setMockDecodedMessageHandler<Object?>(
        BasicMessageChannel(
          'dev.flutter.pigeon.andhub_sms.OwnerSmsComposerApi.$operation',
          OwnerSmsComposerApi.pigeonChannelCodec,
        ),
        (request) async => [response(request)],
      );
    }

    mock(
      'inspect',
      (_) => SmsComposerSnapshot(
        permitted: true,
        activeSlots: [1, 2],
        suggestedSlot: 1,
        pending: pending,
        actions: [],
      ),
    );
    mock('prepare', (request) {
      expect(request, [recipient, body, 2, false]);
      requests.add('prepare');
      pending = SendLabDraft(
        id: 'draft',
        client: 'OWNER',
        recipient: '+251900000000',
        body: body,
        sim: 'SIM 2',
      );
      return null;
    });
    mock('cancel', (request) {
      expect(request, ['draft']);
      requests.add('cancel');
      pending = null;
      return true;
    });
    mock('confirm', (request) {
      expect(request, ['draft']);
      requests.add('confirm');
      pending = null;
      return true;
    });

    await tester.pumpWidget(
      const MaterialApp(
        home: Scaffold(body: SingleChildScrollView(child: SmsComposerPanel())),
      ),
    );
    await tester.pumpAndSettle();
    expect(
      tester
          .widget<ChoiceChip>(find.widgetWithText(ChoiceChip, 'SIM 1'))
          .selected,
      isTrue,
    );
    await tester.enterText(find.byType(TextField).first, recipient);
    await tester.enterText(find.byType(TextField).last, body);
    await tester.tap(find.text('SIM 2'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Review SMS'));
    await tester.pumpAndSettle();
    expect(requests, ['prepare']);
    expect(find.text('Recipient +251900000000'), findsOneWidget);
    expect(find.text(body), findsOneWidget);
    expect(find.text('Send from SIM 2'), findsOneWidget);
    await tester.tap(find.text('Edit draft'));
    await tester.pumpAndSettle();
    expect(requests, ['prepare', 'cancel']);
    expect(find.text(body), findsOneWidget);
    expect(find.text('Send from SIM 2'), findsNothing);

    await tester.enterText(find.byType(TextField).first, recipient);
    await tester.tap(find.text('Review SMS'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Send from SIM 2'));
    await tester.pumpAndSettle();
    expect(requests, ['prepare', 'cancel', 'prepare', 'confirm']);
  });

  for (final protectedReply in [true, false]) {
    testWidgets(
      '${protectedReply ? 'protected reply' : 'system SMS handoff'} requires a SIM and separate confirmation',
      (tester) async {
        const recipient = '+251900000001';
        const body = 'I will call you back.';
        SendLabDraft? pending;
        SystemSmsDraft? draft = SystemSmsDraft(
          recipient: recipient,
          body: body,
          multimedia: false,
          callReply: protectedReply,
        );
        var attempts = 0;
        var confirms = 0;
        final messenger = tester.binding.defaultBinaryMessenger;
        void mock(String method, Object? Function(Object?) response) {
          messenger.setMockDecodedMessageHandler<Object?>(
            BasicMessageChannel(
              'dev.flutter.pigeon.andhub_sms.OwnerSmsComposerApi.$method',
              OwnerSmsComposerApi.pigeonChannelCodec,
            ),
            (request) async => [response(request)],
          );
        }

        messenger.setMockDecodedMessageHandler<Object?>(
          const BasicMessageChannel(
            'dev.flutter.pigeon.andhub_sms.OwnerMessagingApi.takeDraft',
            OwnerMessagingApi.pigeonChannelCodec,
          ),
          (_) async {
            final opened = draft;
            draft = null;
            return [opened];
          },
        );
        mock(
          'inspect',
          (_) => SmsComposerSnapshot(
            permitted: true,
            activeSlots: [1, 2],
            suggestedSlot: 1,
            pending: pending,
            actions: [],
          ),
        );
        mock('prepare', (request) {
          expect(request, [recipient, body, 2, true]);
          attempts++;
          pending = SendLabDraft(
            id: 'call-review',
            client: 'OWNER',
            recipient: recipient,
            body: body,
            sim: 'SIM 2',
          );
          return null;
        });
        mock('confirm', (request) {
          expect(request, ['call-review']);
          confirms++;
          pending = null;
          return true;
        });

        await tester.pumpWidget(
          const MaterialApp(
            home: Scaffold(
              body: SingleChildScrollView(
                child: SmsComposerPanel(acceptSystemDraft: true),
              ),
            ),
          ),
        );
        await tester.pumpAndSettle();
        expect(
          find.text(protectedReply ? 'Call reply' : 'Compose SMS'),
          findsOneWidget,
        );
        expect(find.text(body), findsOneWidget);
        expect(
          find.text(
            protectedReply
                ? 'Choose a SIM for this reply.'
                : 'Choose a SIM for this message.',
          ),
          findsOneWidget,
        );
        expect(attempts, 0);
        final review = find.ancestor(
          of: find.text('Review SMS'),
          matching: find.byWidgetPredicate((widget) => widget is FilledButton),
        );
        expect(tester.widget<FilledButton>(review).onPressed, isNull);
        await tester.tap(find.text('SIM 2'));
        await tester.pumpAndSettle();
        await tester.tap(review);
        await tester.pumpAndSettle();
        expect(attempts, 1);
        expect(confirms, 0);
        expect(find.text('Recipient $recipient'), findsOneWidget);
        expect(find.text(body), findsOneWidget);
        await tester.tap(find.text('Send from SIM 2'));
        await tester.pumpAndSettle();
        expect(confirms, 1);
      },
    );
  }
}
