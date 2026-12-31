import 'package:andhub_sms/owner/owner_conversations_panel.dart';
import 'package:andhub_sms/owner/owner_foundation.g.dart';
import 'package:andhub_sms/owner/owner_message_text.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

const address = '+251900000001';
const key = 'synthetic-thread';
const receipt = 'Synthetic received message';
const reply = 'Synthetic reply';

void mock(
  String api,
  String method,
  MessageCodec<Object?> codec,
  Object? Function(List<Object?>) handler,
) {
  TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockDecodedMessageHandler<Object?>(
        BasicMessageChannel<Object?>(
          'dev.flutter.pigeon.andhub_sms.$api.$method',
          codec,
        ),
        (message) async => [handler((message as List<Object?>?) ?? [])],
      );
}

Future<void> open(WidgetTester tester) => tester.pumpWidget(
  MaterialApp(
    home: Scaffold(body: OwnerConversationsPanel(onOpenComposer: (_) {})),
  ),
);

OwnerSmsConversation conversation(int time, bool named) => OwnerSmsConversation(
  key: key,
  address: address,
  contactName: named ? 'Synthetic contact' : null,
  preview: receipt,
  timestamp: time,
  slot: 2,
  unreadCount: 31,
  outgoing: false,
  replyAddress: address,
  replySlot: 2,
);

void main() {
  const messages = OwnerMessagingApi.pigeonChannelCodec;
  const conversations = OwnerConversationsApi.pigeonChannelCodec;
  const composer = OwnerSmsComposerApi.pigeonChannelCodec;
  const extras = OwnerMessageExtrasApi.pigeonChannelCodec;

  testWidgets(
    'Home stacks the SIM below unread and clears names on lost focus',
    (tester) async {
      var named = true;
      final queries = <String>[];
      final now = DateTime.now().millisecondsSinceEpoch;
      mock(
        'OwnerMessagingApi',
        'inspect',
        messages,
        (_) => OwnerMessagingStatus(
          roleHeld: true,
          receiveGranted: true,
          notifications: true,
        ),
      );
      mock('OwnerConversationsApi', 'conversations', conversations, (args) {
        queries.add(args.first! as String);
        return OwnerSmsConversationsPage(
          rows: [conversation(now, named)],
          contactsGranted: named,
        );
      });
      await open(tester);
      await tester.pumpAndSettle();
      expect(find.text('Synthetic contact'), findsOneWidget);
      expect(find.text('Conversations'), findsNothing);
      expect(
        tester.getCenter(find.byTooltip('Profile')).dx,
        greaterThan(tester.getCenter(find.byTooltip('Search messages')).dx),
      );
      expect(
        tester.getCenter(find.byTooltip('Profile')).dy,
        tester.getCenter(find.text('AndHub SMS')).dy,
      );
      expect(find.text(address), findsNothing);
      expect(
        tester.getTopLeft(find.text('31')).dy,
        lessThan(tester.getTopLeft(find.text('SIM 2')).dy),
      );
      expect(find.byType(TextField), findsNothing);
      await tester.tap(find.byTooltip('Search messages'));
      await tester.pumpAndSettle();
      expect(
        tester
            .widget<EditableText>(find.byType(EditableText))
            .focusNode
            .hasFocus,
        isTrue,
      );
      await tester.enterText(find.byType(TextField), 'receipt');
      await tester.tap(find.byTooltip('Search SMS'));
      await tester.pumpAndSettle();
      expect(queries.last, 'receipt');
      await tester.tap(find.byTooltip('Clear search'));
      await tester.pumpAndSettle();
      expect(queries.last, isEmpty);
      expect(
        tester.widget<EditableText>(find.byType(EditableText)).controller.text,
        isEmpty,
      );
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
      await tester.pump();
      expect(find.text('Synthetic contact'), findsNothing);
      named = false;
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
      await tester.pumpAndSettle();
      expect(find.text(address), findsOneWidget);
    },
  );

  testWidgets('Conversation search navigates cursor pages with local counts', (
    tester,
  ) async {
    final queries = <List<Object?>>[];
    final now = DateTime.now().millisecondsSinceEpoch;
    final cursor = OwnerSmsInboxCursor(receivedAt: now, rowId: 28);
    mock(
      'OwnerMessagingApi',
      'inspect',
      messages,
      (_) => OwnerMessagingStatus(
        roleHeld: true,
        receiveGranted: true,
        notifications: true,
      ),
    );
    mock('OwnerConversationsApi', 'conversations', conversations, (args) {
      queries.add(args);
      final first = args.last == null;
      return OwnerSmsConversationsPage(
        rows: [conversation(now, first)],
        next: first ? cursor : null,
        contactsGranted: true,
      );
    });
    await open(tester);
    await tester.pumpAndSettle();
    await tester.tap(find.byTooltip('Search messages'));
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField), 'receipt');
    await tester.tap(find.byTooltip('Search SMS'));
    await tester.pumpAndSettle();
    expect(find.text('1 result on this page'), findsOneWidget);
    expect(find.text('Page 1'), findsOneWidget);
    await tester.ensureVisible(find.text('Next page'));
    await tester.tap(find.text('Next page'));
    await tester.pumpAndSettle();
    expect(find.text('Page 2'), findsOneWidget);
    expect(find.text(address), findsOneWidget);
    expect(queries.last.first, 'receipt');
    expect((queries.last.last! as OwnerSmsInboxCursor).rowId, 28);
    await tester.tap(find.text('Previous page'));
    await tester.pumpAndSettle();
    expect(queries.last.last, isNull);
    expect(find.text('Page 1'), findsOneWidget);
  });

  testWidgets('Secondary SMS reads after permission and saves card dismissal', (
    tester,
  ) async {
    var permitted = false;
    var dismissed = false;
    var requests = 0;
    mock(
      'OwnerMessagingApi',
      'inspect',
      messages,
      (_) => OwnerMessagingStatus(
        roleHeld: false,
        receiveGranted: false,
        notifications: false,
        readGranted: permitted,
        defaultPromptDismissed: dismissed,
      ),
    );
    mock('OwnerMessagingApi', 'requestReadAccess', messages, (_) {
      permitted = true;
      return true;
    });
    mock('OwnerMessagingApi', 'dismissDefaultPrompt', messages, (_) {
      dismissed = true;
      return true;
    });
    mock('OwnerConversationsApi', 'conversations', conversations, (_) {
      requests++;
      return OwnerSmsConversationsPage(rows: [], contactsGranted: false);
    });
    await open(tester);
    await tester.pumpAndSettle();
    expect(requests, 0);
    expect(find.text('New chat'), findsOneWidget);
    await tester.tap(find.text('Allow SMS access'));
    await tester.pumpAndSettle();
    expect(requests, 1);
    expect(find.byTooltip('Search messages'), findsOneWidget);
    expect(find.text('No conversations yet.'), findsOneWidget);
    await tester.tap(find.byTooltip('Dismiss default SMS suggestion'));
    await tester.pumpAndSettle();
    expect(dismissed, isTrue);
    await tester.pumpWidget(const SizedBox.shrink());
    await open(tester);
    await tester.pumpAndSettle();
    expect(find.text('Make AndHub the default SMS app'), findsNothing);
    expect(find.text('No conversations yet.'), findsOneWidget);
    final beforeRefresh = requests;
    await tester.drag(find.byType(ListView), const Offset(0, 450));
    await tester.pumpAndSettle();
    expect(requests, beforeRefresh + 1);
  });

  testWidgets('Home search refresh preserves the message folder and filters', (
    tester,
  ) async {
    await tester.binding.setSurfaceSize(const Size(420, 900));
    addTearDown(() => tester.binding.setSurfaceSize(null));
    final queries = <OwnerSmsInboxQuery>[];
    mock(
      'OwnerMessagingApi',
      'inspect',
      messages,
      (_) => OwnerMessagingStatus(
        roleHeld: false,
        receiveGranted: false,
        notifications: false,
        readGranted: true,
        defaultPromptDismissed: true,
      ),
    );
    mock(
      'OwnerConversationsApi',
      'conversations',
      conversations,
      (_) => OwnerSmsConversationsPage(rows: [], contactsGranted: false),
    );
    mock('OwnerMessagingApi', 'inbox', messages, (args) {
      queries.add(args.single! as OwnerSmsInboxQuery);
      return OwnerSmsInboxPage(rows: [], labels: ['Work']);
    });
    await open(tester);
    await tester.pumpAndSettle();
    expect(find.text('Message tools'), findsNothing);
    expect(find.text('Refresh conversations'), findsNothing);
    await tester.tap(find.byTooltip('Search messages'));
    await tester.pumpAndSettle();
    expect(find.text('Inbox'), findsOneWidget);
    expect(find.text('Sent'), findsOneWidget);
    expect(find.text('Conversations'), findsOneWidget);
    expect(find.text('Archived'), findsNothing);
    await tester.binding.setSurfaceSize(const Size(360, 900));
    await tester.pumpAndSettle();
    final firstChip = tester.getRect(
      find.widgetWithText(ChoiceChip, 'Conversations'),
    );
    for (final control in [
      find.widgetWithText(ChoiceChip, 'Inbox'),
      find.widgetWithText(ChoiceChip, 'Sent'),
      find.byTooltip('More filters'),
    ]) {
      final rect = tester.getRect(control);
      expect(rect.center.dy, closeTo(firstChip.center.dy, 1));
    }
    tester.platformDispatcher.textScaleFactorTestValue = 2;
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    await tester.pumpAndSettle();
    final moreFilters = find.byTooltip('More filters');
    expect(tester.getRect(moreFilters).right, greaterThan(340));
    await tester.ensureVisible(moreFilters);
    await tester.pumpAndSettle();
    expect(tester.getRect(moreFilters).right, lessThanOrEqualTo(340));
    tester.platformDispatcher.clearTextScaleFactorTestValue();
    await tester.binding.setSurfaceSize(const Size(420, 900));
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField), 'receipt');
    await tester.tap(find.byTooltip('More filters'));
    await tester.pumpAndSettle();
    expect(find.text('Archived'), findsOneWidget);
    await tester.tap(
      find.widgetWithText(CheckedPopupMenuItem<VoidCallback>, 'Pinned'),
    );
    await tester.pumpAndSettle();
    await tester.binding.setSurfaceSize(const Size(360, 900));
    await tester.pumpAndSettle();

    Finder dropdown(String label) => find.ancestor(
      of: find.text(label),
      matching: find.byWidgetPredicate((widget) => widget is DropdownButton),
    );
    double fontSize(String label) {
      final field = find.text(label);
      return tester.widget<Text>(field).style?.fontSize ??
          DefaultTextStyle.of(tester.element(field)).style.fontSize!;
    }

    final tagsBottom = tester
        .getRect(find.widgetWithText(ChoiceChip, 'Conversations'))
        .bottom;
    final labelsRect = tester.getRect(dropdown('All labels'));
    expect(labelsRect.top, greaterThanOrEqualTo(tagsBottom));
    var previousLeft = 0.0;
    for (final label in [
      'All labels',
      'All SIMs',
      'All dates',
      'Newest first',
    ]) {
      final rect = tester.getRect(dropdown(label));
      expect(rect.center.dy, closeTo(labelsRect.center.dy, 1));
      expect(rect.left, greaterThan(previousLeft));
      previousLeft = rect.left;
      for (final tag in ['Conversations', 'Inbox', 'Sent']) {
        expect(fontSize(label), lessThan(fontSize(tag)));
      }
    }

    tester.platformDispatcher.textScaleFactorTestValue = 2;
    await tester.pumpAndSettle();
    final sortFilter = dropdown('Newest first');
    expect(tester.getRect(sortFilter).right, greaterThan(340));
    await tester.ensureVisible(sortFilter);
    await tester.pumpAndSettle();
    expect(tester.getRect(sortFilter).right, lessThanOrEqualTo(340));
    tester.platformDispatcher.clearTextScaleFactorTestValue();
    await tester.binding.setSurfaceSize(const Size(420, 900));
    await tester.pumpAndSettle();

    await tester.tap(find.byTooltip('More filters'));
    await tester.pumpAndSettle();
    await tester.tap(
      find.widgetWithText(CheckedPopupMenuItem<VoidCallback>, 'Unread only'),
    );
    await tester.pumpAndSettle();
    for (final (label, option) in [
      ('All SIMs', 'SIM 2 only'),
      ('All labels', 'Work'),
      ('All dates', 'Last 7 days'),
      ('Newest first', 'Oldest first'),
    ]) {
      await tester.ensureVisible(dropdown(label));
      await tester.pumpAndSettle();
      await tester.tap(dropdown(label));
      await tester.pumpAndSettle();
      await tester.tap(find.text(option).last);
      await tester.pumpAndSettle();
    }
    final since = queries.last.since;
    final before = queries.length;
    final searchPosition = tester.getTopLeft(find.byType(TextField));
    await tester.drag(find.byType(ListView), const Offset(0, 450));
    await tester.pumpAndSettle();
    expect(tester.getTopLeft(find.byType(TextField)), searchPosition);
    expect(queries.length, before + 1);
    expect(queries.last.folder, OwnerSmsInboxFolder.pinned);
    expect(queries.last.search, 'receipt');
    expect(queries.last.slot, 2);
    expect(queries.last.label, 'Work');
    expect(queries.last.unreadOnly, isTrue);
    expect(queries.last.newestFirst, isFalse);
    expect(since, isNotNull);
    expect(queries.last.since, since);
    expect(find.text('receipt'), findsOneWidget);
  });

  testWidgets(
    'Secondary SMS refreshes threads and sends the reply using the visible SIM',
    (tester) async {
      final now = DateTime.now().millisecondsSinceEpoch;
      const action = 'test-action';
      var sent = false;
      final requests = <List<Object?>>[];
      final reads = <Object?>[];
      final copies = <List<Object?>>[];
      final opened = <List<Object?>>[];
      const number = '(415) 555-0101';
      const receivedWithNumber = '$receipt. Call $number.';
      const legacyReaction = 'Reacted 👏 to “Earlier outgoing SMS”';
      mock(
        'OwnerMessagingApi',
        'inspect',
        messages,
        (_) => OwnerMessagingStatus(
          roleHeld: false,
          receiveGranted: false,
          notifications: false,
          readGranted: true,
          defaultPromptDismissed: true,
        ),
      );
      mock(
        'OwnerConversationsApi',
        'conversations',
        conversations,
        (_) => OwnerSmsConversationsPage(
          rows: [conversation(now, true)],
          contactsGranted: true,
        ),
      );
      mock('OwnerConversationsApi', 'thread', conversations, (args) {
        reads.add(args.first);
        OwnerSmsThreadMessage row(
          String body,
          bool outgoing,
          int date,
          int id,
        ) => OwnerSmsThreadMessage(
          message: OwnerIncomingSms(
            sender: address,
            body: body,
            receivedAt: date,
            slot: 2,
            unread: !outgoing,
            ref: OwnerSmsInboxCursor(receivedAt: date, rowId: id),
            pinned: false,
            labels: [],
          ),
          outgoing: outgoing,
        );
        return OwnerSmsThreadPage(
          rows: [
            if (sent) row(reply, true, now + 1, 3),
            row(receivedWithNumber, false, now, 2),
            row(legacyReaction, false, now - 500, 4),
            row('Earlier outgoing SMS', true, now - 1000, 1),
          ],
        );
      });
      mock(
        'OwnerSmsComposerApi',
        'inspect',
        composer,
        (_) => SmsComposerSnapshot(
          permitted: true,
          activeSlots: [1, 2],
          suggestedSlot: 1,
          actions: [
            if (sent)
              CarrierLabAction(
                draftId: action,
                sim: 'SIM 1',
                state: 'submitted',
              ),
          ],
        ),
      );
      mock('OwnerSmsComposerApi', 'sendNow', composer, (args) {
        requests.add(args);
        sent = true;
        return OwnerSmsSubmission(id: action);
      });
      mock('OwnerMessageExtrasApi', 'copyText', extras, (args) {
        copies.add(args);
        return true;
      });
      mock('OwnerMessageExtrasApi', 'openTarget', extras, (args) {
        opened.add(args);
        return true;
      });
      await open(tester);
      await tester.pumpAndSettle();
      await tester.tap(find.text('Synthetic contact'));
      await tester.pumpAndSettle();
      expect(find.text(receivedWithNumber), findsOneWidget);
      expect(find.text(legacyReaction), findsOneWidget);
      expect(find.text('👏'), findsNothing);
      expect(find.byTooltip('React to message'), findsNothing);
      expect(
        tester.getTopLeft(find.text('Earlier outgoing SMS')).dy,
        lessThan(tester.getTopLeft(find.text(receivedWithNumber)).dy),
      );
      expect(find.byTooltip('Choose SIM'), findsOneWidget);
      expect(find.byTooltip('Refresh conversation'), findsNothing);
      expect(find.text('Review SMS'), findsNothing);
      await tester.drag(find.byType(ListView), const Offset(0, 300));
      await tester.pumpAndSettle();
      expect(reads, [key, key]);
      Finder receivedAction(String label) => find.descendant(
        of: find.ancestor(
          of: find.text(receivedWithNumber),
          matching: find.byWidgetPredicate(
            (widget) =>
                widget is Semantics &&
                widget.properties.label == 'Received message',
          ),
        ),
        matching: find.byTooltip(label),
      );
      expect(receivedAction('Copy message'), findsOneWidget);
      expect(receivedAction('Reply to message'), findsOneWidget);
      expect(receivedAction('Forward message'), findsOneWidget);
      final selectable = tester.state<EditableTextState>(
        find.descendant(
          of: find.byWidgetPredicate(
            (widget) =>
                widget is OwnerMessageText && widget.body == receivedWithNumber,
          ),
          matching: find.byType(EditableText),
        ),
      );
      final selectionStart = receivedWithNumber.indexOf(number);
      final render = selectable.renderEditable;
      await tester.tapAt(
        render.localToGlobal(
          render
              .getBoxesForSelection(
                TextSelection(
                  baseOffset: selectionStart,
                  extentOffset: selectionStart + number.length,
                ),
              )
              .first
              .toRect()
              .center,
        ),
      );
      await tester.pumpAndSettle();
      expect(find.text('Phone number'), findsOneWidget);
      expect(opened, isEmpty);
      await tester.tap(find.text('Open dialer'));
      await tester.pumpAndSettle();
      expect(opened, [
        ['phone', '4155550101'],
      ]);
      await tester.tap(receivedAction('Copy message'));
      await tester.pumpAndSettle();
      expect(copies, [
        [receivedWithNumber, true],
      ]);
      await tester.tap(receivedAction('Reply to message'));
      await tester.pumpAndSettle();
      expect(find.byTooltip('Clear reply context'), findsOneWidget);
      expect(find.text(receivedWithNumber), findsNWidgets(2));
      expect(
        tester.widget<TextField>(find.byType(TextField)).focusNode?.hasFocus,
        isTrue,
      );
      await tester.tap(find.byTooltip('Clear reply context'));
      await tester.pumpAndSettle();
      await tester.tap(find.byTooltip('Choose SIM'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('SIM 1').last);
      await tester.pumpAndSettle();
      await tester.tap(receivedAction('Forward message'));
      await tester.pumpAndSettle();
      expect(find.text('Forward message'), findsOneWidget);
      expect(requests, isEmpty);
      await tester.pageBack();
      await tester.pumpAndSettle();
      await tester.tap(receivedAction('Message actions'));
      await tester.pumpAndSettle();
      expect(find.text('Copy message'), findsNothing);
      expect(receivedAction('Message actions'), findsOneWidget);
      expect(find.text('Pin'), findsOneWidget);
      expect(find.text('Add label'), findsOneWidget);
      expect(find.text('Mark as read'), findsNothing);
      expect(find.text('Mark as unread'), findsNothing);
      expect(find.text('Archive'), findsNothing);
      await tester.tap(find.text('Delete'));
      await tester.pumpAndSettle();
      expect(
        find.text('Make AndHub your default SMS app to delete messages.'),
        findsOneWidget,
      );
      await tester.binding.setSurfaceSize(const Size(360, 800));
      addTearDown(() => tester.binding.setSurfaceSize(null));
      tester.view.devicePixelRatio = 1;
      tester.view.viewInsets = const FakeViewPadding(bottom: 300);
      addTearDown(tester.view.resetDevicePixelRatio);
      addTearDown(tester.view.resetViewInsets);
      await tester.pumpAndSettle();
      await tester.enterText(find.byType(TextField), reply);
      await tester.pump();
      expect(requests, isEmpty);
      expect(
        tester.getBottomLeft(find.byTooltip('Send SMS')).dy,
        closeTo(492, 12),
      );
      expect(tester.takeException(), isNull);
      final readsBeforeSend = reads.length;
      await tester.tap(find.byTooltip('Send SMS'));
      await tester.pumpAndSettle();
      expect(requests, [
        [address, reply, 1],
      ]);
      expect(reads.skip(readsBeforeSend), [key]);
      expect(find.text(reply), findsOneWidget);
    },
  );
}
