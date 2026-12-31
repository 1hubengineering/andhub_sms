import 'package:andhub_sms/owner/owner_foundation.g.dart';
import 'package:andhub_sms/owner/query_access_page.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

QueryScope _grant(String label) => QueryScope(
  label: label,
  senders: ['BANK-A'],
  allSenders: false,
  sims: [1, 2],
  directions: ['INBOX'],
  fields: ['PEER', 'OBSERVED_AT'],
  operations: ['LIST'],
  verification: false,
);

void _mockQuery(
  WidgetTester tester,
  String method,
  Future<Object?> Function(Object?) handler,
) {
  tester.binding.defaultBinaryMessenger.setMockDecodedMessageHandler<Object?>(
    BasicMessageChannel(
      'dev.flutter.pigeon.andhub_sms.OwnerQueryApi.$method',
      OwnerQueryApi.pigeonChannelCodec,
    ),
    handler,
  );
}

void main() {
  testWidgets(
    'Built-in Expenses opens and audits without a client connection',
    (tester) async {
      tester.view.devicePixelRatio = 1;
      tester.view.physicalSize = const Size(800, 1100);
      addTearDown(tester.view.resetDevicePixelRatio);
      addTearDown(tester.view.resetPhysicalSize);
      final now = DateTime.now().millisecondsSinceEpoch;
      var launchRequests = 0;
      var audits = 0;
      var readGranted = true;
      var saved = false;
      _mockQuery(
        tester,
        'inboxStatus',
        (_) async => [
          InboxQueryStatus(
            readGranted: true,
            simGranted: true,
            slots: [1],
            beta: true,
            androidClients: [QueryClient.expenses],
          ),
        ],
      );
      _mockQuery(tester, 'inspect', (_) async => [null]);
      _mockQuery(
        tester,
        'appStatus',
        (_) async => [QueryAppStatus(canOpen: false, connected: false)],
      );
      _mockQuery(tester, 'launchApp', (_) async {
        launchRequests++;
        return [false];
      });
      final messenger = tester.binding.defaultBinaryMessenger;
      messenger.setMockDecodedMessageHandler<Object?>(
        const BasicMessageChannel(
          'dev.flutter.pigeon.andhub_sms.OwnerMessagingApi.inspect',
          OwnerMessagingApi.pigeonChannelCodec,
        ),
        (_) async => [
          OwnerMessagingStatus(
            roleHeld: false,
            receiveGranted: false,
            notifications: false,
            readGranted: readGranted,
          ),
        ],
      );
      void mockExpense(
        String method,
        Future<Object?> Function(Object?) handler,
      ) {
        messenger.setMockDecodedMessageHandler<Object?>(
          BasicMessageChannel(
            'dev.flutter.pigeon.andhub_sms.OwnerExpensesApi.$method',
            OwnerExpensesApi.pigeonChannelCodec,
          ),
          handler,
        );
      }

      mockExpense('audit', (args) async {
        audits++;
        final [start as int, end as int] = args! as List<Object?>;
        expect(now, inInclusiveRange(start, end - 1));
        return [
          OwnerExpenseAudit(
            entries: [
              OwnerExpenseEntry(
                rowId: 1,
                receivedAt: now,
                sender: 'CBE',
                minorUnits: 1260,
                direction: OwnerExpenseDirection.credit,
                transactionKind: 'Transfer received',
                counterparty: 'Example Sender',
              ),
              OwnerExpenseEntry(
                rowId: 2,
                receivedAt: now,
                sender: 'Telebirr',
                minorUnits: 235,
                direction: OwnerExpenseDirection.debit,
              ),
              OwnerExpenseEntry(
                rowId: 3,
                receivedAt: now,
                sender: 'LAB-WALLET',
                minorUnits: saved ? 100 : null,
                direction: saved ? OwnerExpenseDirection.credit : null,
              ),
            ],
            truncated: false,
          ),
        ];
      });
      mockExpense('details', (args) async {
        final [rowId, receivedAt] = args! as List<Object?>;
        expect(receivedAt, now);
        return [
          switch (rowId) {
            1 => OwnerExpenseDetails(
              originalSms: 'Fixture transfer receipt.',
              fromName: 'Example Sender',
              toAccount: '12********34',
              feeMinorUnits: 10,
              balanceMinorUnits: 25000,
              reference: 'TEST-1234',
            ),
            3 => OwnerExpenseDetails(originalSms: 'Lab credited ETB 1.00.'),
            _ => throw StateError('Unexpected receipt selected'),
          },
        ];
      });
      mockExpense('review', (args) async {
        expect(args, [3, now]);
        return ['Lab credited ETB 1.00.'];
      });
      OwnerExpenseRule checkRule(Object? args) {
        final values = args! as List<Object?>;
        expect(values.take(2), [3, now]);
        final rule = values.last as OwnerExpenseRule;
        expect(rule.prefix, 'Lab credited ETB ');
        expect(rule.suffix, '.');
        expect(rule.direction, OwnerExpenseDirection.credit);
        return rule;
      }

      mockExpense('preview', (args) async {
        checkRule(args);
        return [100];
      });
      mockExpense('saveRule', (args) async {
        checkRule(args);
        saved = true;
        return [true];
      });

      await tester.pumpWidget(
        const MaterialApp(
          home: Scaffold(
            body: QueryAccessPage(compact: true, showBuiltInExpenses: true),
          ),
        ),
      );
      await tester.pumpAndSettle();
      expect(find.text('Connect'), findsNothing);
      await tester.tap(find.text('Expenses'));
      await tester.pumpAndSettle();
      expect(find.text('ETB 10.25'), findsOneWidget);
      expect(find.text('+ ETB 12.60'), findsOneWidget);
      expect(find.text('− ETB 2.35'), findsOneWidget);
      expect(launchRequests, 0);

      await tester.tap(find.text('Example Sender'));
      await tester.pumpAndSettle();
      expect(find.text('Receipt details'), findsOneWidget);
      expect(find.textContaining('12********34'), findsOneWidget);
      expect(find.textContaining('TEST-1234'), findsOneWidget);
      expect(find.text('Fixture transfer receipt.'), findsNothing);
      await tester.ensureVisible(find.text('Original SMS'));
      await tester.tap(find.text('Original SMS'));
      await tester.pumpAndSettle();
      expect(find.text('Fixture transfer receipt.'), findsOneWidget);
      await tester.pageBack();
      await tester.pumpAndSettle();
      expect(find.text('+ ETB 12.60'), findsOneWidget);

      await tester.tap(find.text('Needs review').last);
      await tester.pumpAndSettle();
      await tester.tap(find.text('Add parser'));
      await tester.pumpAndSettle();
      await tester.enterText(
        find.widgetWithText(TextField, 'Text before amount'),
        'Lab credited ETB ',
      );
      await tester.enterText(
        find.widgetWithText(TextField, 'Text after amount'),
        '.',
      );
      await tester.tap(find.text('Transaction type'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Credit').last);
      await tester.pumpAndSettle();
      await tester.tap(find.text('Preview'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Save parser'));
      await tester.pumpAndSettle();

      expect(saved, isTrue);
      expect(find.text('ETB 11.25'), findsOneWidget);
      expect(find.text('+ ETB 1.00'), findsOneWidget);
      expect(find.text('Lab credited ETB 1.00.'), findsNothing);

      await tester.ensureVisible(find.text('Example Sender'));
      await tester.tap(find.text('Example Sender'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Original SMS'));
      await tester.pumpAndSettle();
      expect(find.text('Fixture transfer receipt.'), findsOneWidget);

      final authorizedAudits = audits;
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
      await tester.pump();
      expect(find.text('Fixture transfer receipt.'), findsNothing);
      expect(find.text('Receipt details'), findsNothing);
      expect(find.text('ETB 11.25'), findsNothing);
      readGranted = false;
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
      await tester.pumpAndSettle();
      expect(find.text('Allow SMS access'), findsOneWidget);
      expect(audits, authorizedAudits);
    },
  );

  testWidgets('Apps ignores retired clients in an earlier snapshot', (
    tester,
  ) async {
    final inspected = <QueryClient>[];
    _mockQuery(
      tester,
      'inboxStatus',
      (_) async => [
        InboxQueryStatus(
          readGranted: true,
          simGranted: true,
          slots: [1, 2],
          beta: true,
          androidClients: [QueryClient.expenses, QueryClient.reconciliation],
          mcpLocal: true,
        ),
      ],
    );
    _mockQuery(tester, 'inspect', (args) async {
      inspected.add((args as List<Object?>).single! as QueryClient);
      return [null];
    });
    _mockQuery(
      tester,
      'appStatus',
      (_) async => [QueryAppStatus(canOpen: true, connected: false)],
    );
    await tester.pumpWidget(
      const MaterialApp(home: Scaffold(body: QueryAccessPage(compact: true))),
    );
    await tester.pumpAndSettle();
    expect(inspected, [QueryClient.expenses]);
    expect(find.text('Expenses'), findsOneWidget);
    expect(find.textContaining('Reconciliation'), findsNothing);
    expect(find.textContaining('MCP'), findsNothing);
  });

  testWidgets(
    'Apps launches Expenses separately and requires removal consent',
    (tester) async {
      QueryScope? grant;
      var installed = true;
      final launches = <List<Object?>>[];
      final removals = <QueryClient>[];
      _mockQuery(
        tester,
        'inboxStatus',
        (_) async => [
          InboxQueryStatus(
            readGranted: true,
            simGranted: true,
            slots: [1, 2],
            beta: true,
          ),
        ],
      );
      _mockQuery(tester, 'inspect', (_) async => [grant]);
      _mockQuery(
        tester,
        'appStatus',
        (_) async => [
          QueryAppStatus(
            canOpen: installed,
            connected: installed && grant != null,
          ),
        ],
      );
      _mockQuery(tester, 'launchApp', (args) async {
        launches.add(args as List<Object?>);
        return [true];
      });
      _mockQuery(tester, 'revoke', (args) async {
        removals.add((args as List<Object?>).single! as QueryClient);
        grant = null;
        return [];
      });
      _mockQuery(tester, 'stop', (_) async => []);

      await tester.pumpWidget(
        const MaterialApp(home: Scaffold(body: QueryAccessPage(compact: true))),
      );
      await tester.pumpAndSettle();
      expect(find.text('Available apps'), findsOneWidget);
      expect(find.text('Ready to connect'), findsOneWidget);
      await tester.tap(find.text('Connect'));
      await tester.pumpAndSettle();
      expect(launches, [
        [QueryClient.expenses, true],
      ]);
      expect(find.text('Connected'), findsNothing);

      grant = _grant('Custom grant label');
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
      await tester.pumpAndSettle();
      expect(find.text('Connected apps'), findsOneWidget);
      expect(find.text('Expenses'), findsOneWidget);
      expect(find.text('Connect'), findsNothing);
      await tester.tap(find.text('Open'));
      await tester.pumpAndSettle();
      expect(launches.last, [QueryClient.expenses, false]);

      await tester.tap(find.text('Remove connection'));
      await tester.pumpAndSettle();
      expect(find.text('Remove Expenses connection?'), findsOneWidget);
      await tester.tap(find.text('Cancel'));
      await tester.pumpAndSettle();
      expect(removals, isEmpty);
      await tester.tap(find.text('Remove connection'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Remove'));
      await tester.pumpAndSettle();
      expect(removals, [QueryClient.expenses]);
      expect(find.text('Connected apps'), findsNothing);
      expect(find.text('Remove connection'), findsNothing);
      expect(find.text('Available apps'), findsOneWidget);
      expect(find.text('Open'), findsOneWidget);

      installed = false;
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
      await tester.pumpAndSettle();
      expect(
        find.text('Install the approved Expenses app to connect.'),
        findsOneWidget,
      );
      expect(find.text('Open'), findsNothing);
      expect(find.text('Connect'), findsNothing);
    },
  );
}
