import 'package:andhub_sms/owner/default_sms_panel.dart';
import 'package:andhub_sms/owner/owner_foundation.g.dart';
import 'package:andhub_sms/owner/owner_widgets.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

void mockOwner(
  WidgetTester tester,
  String method,
  Future<Object?> Function(Object?) handler,
) {
  tester.binding.defaultBinaryMessenger.setMockDecodedMessageHandler<Object?>(
    BasicMessageChannel(
      'dev.flutter.pigeon.andhub_sms.OwnerMessagingApi.$method',
      OwnerMessagingApi.pigeonChannelCodec,
    ),
    handler,
  );
}

void main() {
  testWidgets('Sent shows the recipient and keeps incoming-only controls out', (
    tester,
  ) async {
    final queries = <OwnerSmsInboxQuery>[];
    mockOwner(
      tester,
      'inspect',
      (_) async => [
        OwnerMessagingStatus(
          roleHeld: true,
          receiveGranted: true,
          notifications: true,
        ),
      ],
    );
    mockOwner(tester, 'inbox', (arguments) async {
      final query = (arguments as List<Object?>).single! as OwnerSmsInboxQuery;
      queries.add(query);
      final sent = query.folder == OwnerSmsInboxFolder.sent;
      return [
        OwnerSmsInboxPage(
          labels: [],
          rows: [
            OwnerIncomingSms(
              sender: sent ? 'TEST-RECIPIENT' : 'TEST-SENDER',
              body: sent ? 'Synthetic outgoing SMS' : 'Synthetic incoming SMS',
              receivedAt: 1000,
              slot: 1,
              unread: !sent,
              ref: OwnerSmsInboxCursor(receivedAt: 1000, rowId: sent ? 2 : 1),
              pinned: false,
              labels: [],
            ),
          ],
        ),
      ];
    });
    await tester.pumpWidget(
      const MaterialApp(
        home: Scaffold(body: SingleChildScrollView(child: DefaultSmsPanel())),
      ),
    );
    await tester.pumpAndSettle();
    Future<void> tap(Finder finder) async {
      await tester.ensureVisible(finder);
      await tester.tap(finder);
      await tester.pumpAndSettle();
    }

    await tap(find.text('Read SMS inbox'));
    await tap(find.text('Unread only'));
    await tap(find.text('Sent'));
    expect(queries.last.folder, OwnerSmsInboxFolder.sent);
    expect(queries.last.unreadOnly, false);
    expect(find.text('To TEST-RECIPIENT'), findsOneWidget);
    expect(find.text('Synthetic outgoing SMS'), findsOneWidget);
    expect(find.text('Unread only'), findsNothing);
    expect(find.byTooltip('Message actions'), findsNothing);
    await tap(find.text('Inbox'));
    expect(queries.last.unreadOnly, true);
    expect(find.text('Synthetic incoming SMS'), findsOneWidget);
  });

  testWidgets('the SMS role is requested by the owner and enables the inbox', (
    tester,
  ) async {
    var held = false;
    var requests = 0;
    var reads = 0;
    final queries = <OwnerSmsInboxQuery>[];
    void mock(String method, Future<Object?> Function(Object?) handler) {
      mockOwner(tester, method, handler);
    }

    mock(
      'inspect',
      (_) async => [
        OwnerMessagingStatus(
          roleHeld: held,
          receiveGranted: held,
          notifications: true,
        ),
      ],
    );
    mock('requestRole', (_) async {
      requests++;
      held = true;
      return [true];
    });
    mock('inbox', (arguments) async {
      reads++;
      final query = (arguments as List<Object?>).single! as OwnerSmsInboxQuery;
      queries.add(query);
      return [
        OwnerSmsInboxPage(
          labels: [],
          rows: [
            OwnerIncomingSms(
              sender: 'TEST-SENDER',
              body: query.after == null ? 'Synthetic receipt' : 'Older message',
              receivedAt: 1000,
              slot: 2,
              unread: true,
              ref: OwnerSmsInboxCursor(receivedAt: 1000, rowId: 1),
              pinned: false,
              labels: [],
            ),
          ],
          next: query.after == null
              ? OwnerSmsInboxCursor(receivedAt: 1000, rowId: 1)
              : null,
        ),
      ];
    });

    await tester.pumpWidget(
      const MaterialApp(
        home: Scaffold(body: SingleChildScrollView(child: DefaultSmsPanel())),
      ),
    );
    await tester.pumpAndSettle();
    expect(requests, 0);
    expect(find.text('Read SMS inbox'), findsNothing);
    await tester.tap(find.text('Make AndHub the default SMS app'));
    await tester.pumpAndSettle();
    expect(requests, 1);

    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await tester.pumpAndSettle();
    expect(find.text('AndHub is receiving SMS'), findsOneWidget);
    expect(reads, 0);
    await tester.tap(find.text('Read SMS inbox'));
    await tester.pumpAndSettle();
    expect(reads, 1);
    expect(find.text('Synthetic receipt'), findsOneWidget);
    expect(find.text('SIM 2'), findsOneWidget);
    expect(find.byType(OwnerSmsCard), findsOneWidget);
    expect(find.text('1 result on this page'), findsOneWidget);
    await tester.enterText(find.byType(TextField), 'TEST-SENDER');
    await tester.tap(find.byTooltip('Search SMS'));
    await tester.pumpAndSettle();
    expect(queries.last.search, 'TEST-SENDER');
    await tester.ensureVisible(find.text('Unread only'));
    await tester.tap(find.text('Unread only'));
    await tester.pumpAndSettle();
    expect(queries.last.unreadOnly, true);
    await tester.ensureVisible(find.text('Next page'));
    await tester.tap(find.text('Next page'));
    await tester.pumpAndSettle();
    expect(queries.last.after?.rowId, 1);
    expect(queries.last.search, 'TEST-SENDER');
    expect(queries.last.unreadOnly, true);
    expect(find.text('Older message'), findsOneWidget);
    expect(find.text('Page 2'), findsOneWidget);
    await tester.tap(find.text('Previous page'));
    await tester.pumpAndSettle();
    expect(queries.last.after, isNull);
    expect(find.text('Synthetic receipt'), findsOneWidget);
    expect(find.text('Page 1'), findsOneWidget);
    await tester.ensureVisible(find.text('All SIMs'));
    await tester.tap(find.text('All SIMs'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('SIM 2 only').last);
    await tester.pumpAndSettle();
    expect(queries.last.slot, 2);
    await tester.tap(find.text('All dates'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Last 7 days').last);
    await tester.pumpAndSettle();
    final today = DateTime.now();
    expect(
      queries.last.since,
      DateTime(today.year, today.month, today.day - 6).millisecondsSinceEpoch,
    );
    var dateLabel = 'Last 7 days';
    for (final (months, nextLabel) in const [
      (3, 'Last 3 months'),
      (6, 'Last 6 months'),
      (12, 'Last 12 months'),
    ]) {
      await tester.tap(find.text(dateLabel));
      await tester.pumpAndSettle();
      await tester.tap(find.text(nextLabel).last);
      await tester.pumpAndSettle();
      final target = DateTime(today.year, today.month - months);
      final lastDay = DateTime(target.year, target.month + 1, 0).day;
      expect(
        queries.last.since,
        DateTime(
          target.year,
          target.month,
          today.day.clamp(1, lastDay).toInt(),
        ).millisecondsSinceEpoch,
      );
      dateLabel = nextLabel;
    }
    await tester.tap(find.text('Newest first'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Oldest first').last);
    await tester.pumpAndSettle();
    expect(queries.last.newestFirst, false);
    expect(queries.last.after, isNull);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.hidden);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.paused);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.hidden);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await tester.pumpAndSettle();
    expect(find.text('Synthetic receipt'), findsNothing);
  });

  testWidgets(
    'bulk archive sends only selected row refs and reloads the view',
    (tester) async {
      final archived = <int>{};
      final edits = <List<int>>[];
      mockOwner(
        tester,
        'inspect',
        (_) async => [
          OwnerMessagingStatus(
            roleHeld: true,
            receiveGranted: true,
            notifications: true,
          ),
        ],
      );
      mockOwner(tester, 'inbox', (arguments) async {
        final query =
            (arguments as List<Object?>).single! as OwnerSmsInboxQuery;
        return [
          OwnerSmsInboxPage(
            labels: [],
            rows: [
              for (final id in [1, 2, 3])
                if (archived.contains(id) ==
                    (query.folder == OwnerSmsInboxFolder.archived))
                  OwnerIncomingSms(
                    sender: 'TEST',
                    body: 'Synthetic receipt $id',
                    receivedAt: 1000,
                    unread: true,
                    ref: OwnerSmsInboxCursor(receivedAt: 1000, rowId: id),
                    pinned: false,
                    labels: [],
                  ),
            ],
          ),
        ];
      });
      mockOwner(tester, 'organize', (arguments) async {
        final args = arguments as List<Object?>;
        final ids = (args.first as List<Object?>)
            .cast<OwnerSmsInboxCursor>()
            .map((ref) => ref.rowId)
            .toList();
        expect(args[1], OwnerSmsInboxAction.archive);
        expect(args[2], isNull);
        edits.add(ids);
        archived.addAll(ids);
        return [true];
      });

      await tester.pumpWidget(
        const MaterialApp(
          home: Scaffold(body: SingleChildScrollView(child: DefaultSmsPanel())),
        ),
      );
      await tester.pumpAndSettle();
      Future<void> tap(Finder finder) async {
        await tester.ensureVisible(finder);
        await tester.tap(finder);
        await tester.pumpAndSettle();
      }

      await tap(find.text('Read SMS inbox'));
      await tap(find.text('Select messages'));
      await tap(find.text('Synthetic receipt 1'));
      await tap(find.text('Synthetic receipt 3'));
      expect(find.text('2 selected'), findsOneWidget);
      await tap(find.byTooltip('Selected message actions'));
      await tap(find.text('Archive'));
      expect(edits, [
        [1, 3],
      ]);
      expect(find.text('Synthetic receipt 1'), findsNothing);
      expect(find.text('Synthetic receipt 2'), findsOneWidget);
      expect(find.text('Synthetic receipt 3'), findsNothing);
      expect(find.text('2 selected'), findsNothing);

      await tap(find.text('Archived'));
      expect(find.text('Synthetic receipt 1'), findsOneWidget);
      expect(find.text('Synthetic receipt 2'), findsNothing);
      expect(find.text('Synthetic receipt 3'), findsOneWidget);
    },
  );

  testWidgets(
    'read state and delete review target only the selected messages',
    (tester) async {
      final unread = {1, 2, 3};
      final deleted = <int>{};
      final selected = <int>[];
      var prepared = 0;
      var confirmed = 0;
      var canceled = 0;
      List<int> rowIds(Object? refs) => (refs as List<Object?>)
          .cast<OwnerSmsInboxCursor>()
          .map((ref) => ref.rowId)
          .toList();
      mockOwner(
        tester,
        'inspect',
        (_) async => [
          OwnerMessagingStatus(
            roleHeld: true,
            receiveGranted: true,
            notifications: true,
          ),
        ],
      );
      mockOwner(tester, 'inbox', (arguments) async {
        final query =
            (arguments as List<Object?>).single! as OwnerSmsInboxQuery;
        return [
          OwnerSmsInboxPage(
            labels: [],
            rows: [
              for (final id in [1, 2, 3])
                if (!deleted.contains(id) &&
                    (!query.unreadOnly || unread.contains(id)))
                  OwnerIncomingSms(
                    sender: 'TEST',
                    body: 'Fixture $id',
                    receivedAt: 1000,
                    unread: unread.contains(id),
                    ref: OwnerSmsInboxCursor(receivedAt: 1000, rowId: id),
                    pinned: false,
                    labels: [],
                  ),
            ],
          ),
        ];
      });
      mockOwner(tester, 'setRead', (arguments) async {
        final args = arguments as List<Object?>;
        final ids = rowIds(args.first);
        expect(ids, [1, 3]);
        if (args[1] == true) {
          unread.removeAll(ids);
        } else {
          unread.addAll(ids);
        }
        return [true];
      });
      mockOwner(tester, 'prepareDelete', (arguments) async {
        prepared++;
        selected
          ..clear()
          ..addAll(rowIds((arguments as List<Object?>).single));
        expect(selected, [1, 3]);
        return [
          OwnerSmsDeleteReview(id: 'review-$prepared', count: selected.length),
        ];
      });
      mockOwner(tester, 'cancelDelete', (arguments) async {
        expect((arguments as List<Object?>).single, 'review-$prepared');
        canceled++;
        return [null];
      });
      mockOwner(tester, 'confirmDelete', (arguments) async {
        expect((arguments as List<Object?>).single, 'review-$prepared');
        confirmed++;
        deleted.addAll(selected);
        return [true];
      });

      await tester.pumpWidget(
        const MaterialApp(
          home: Scaffold(body: SingleChildScrollView(child: DefaultSmsPanel())),
        ),
      );
      await tester.pumpAndSettle();
      Future<void> tap(Finder finder) async {
        await tester.ensureVisible(finder);
        await tester.tap(finder);
        await tester.pumpAndSettle();
      }

      Future<void> chooseTwo() async {
        await tap(find.text('Select messages'));
        await tap(find.text('Fixture 1'));
        await tap(find.text('Fixture 3'));
      }

      await tap(find.text('Read SMS inbox'));
      await chooseTwo();
      await tap(find.byTooltip('Selected message actions'));
      await tap(find.text('Mark as read'));
      expect(unread, {2});
      await chooseTwo();
      await tap(find.byTooltip('Selected message actions'));
      await tap(find.text('Mark as unread'));
      expect(unread, {1, 2, 3});

      await chooseTwo();
      await tap(find.byTooltip('Selected message actions'));
      await tap(find.text('Delete'));
      expect(find.text('Delete 2 messages?'), findsOneWidget);
      expect(confirmed, 0);
      await tap(find.text('Cancel'));
      expect(canceled, 1);
      expect(deleted, isEmpty);

      await tap(find.byTooltip('Selected message actions'));
      await tap(find.text('Delete'));
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
      await tester.pumpAndSettle();
      expect(find.text('Delete permanently'), findsNothing);
      expect(confirmed, 0);
      expect(canceled, 2);
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
      await tester.pumpAndSettle();

      await tap(find.text('Read SMS inbox'));
      await chooseTwo();
      await tap(find.byTooltip('Selected message actions'));
      await tap(find.text('Delete'));
      await tap(find.text('Delete permanently'));
      expect(confirmed, 1);
      expect(deleted, {1, 3});
      expect(find.text('Fixture 2'), findsOneWidget);
      expect(find.text('Fixture 1'), findsNothing);
      expect(find.text('Fixture 3'), findsNothing);
    },
  );
}
