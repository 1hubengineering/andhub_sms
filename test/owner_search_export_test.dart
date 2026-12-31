import 'dart:async';

import 'package:andhub_sms/owner/owner_foundation.g.dart';
import 'package:andhub_sms/owner/owner_search_export_page.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

void main() {
  testWidgets('a large body can be saved when it does not fit the preview', (
    tester,
  ) async {
    final api = _ExportPlatform(tester);
    api.mock('searchOwnerExport', (_) => _result(1));
    api.mock('pageOwnerExport', (_) => [_row(0)]);
    api.mock('previewOwnerExport', (message) {
      return _selection(message).$2
          ? OwnerExportPreview(json: '[]', shownCount: 0)
          : OwnerExportPreview(json: '[{}]', shownCount: 1);
    });
    api.mock('saveOwnerExport', (message) {
      final args = message! as List<Object?>;
      expect(args[0], 'json');
      expect((args[1]! as OwnerExportSelection).allMatches, isTrue);
      expect(args[2], isTrue);
      return true;
    });

    await _open(tester);
    await _press(tester, 'Search messages');
    await _press(tester, 'Select all matches');
    await _press(tester, 'Include message text');
    expect(find.textContaining('too large to preview'), findsOneWidget);
    expect(find.text('Expand JSON preview'), findsNothing);
    await _press(tester, 'Save JSON');
    expect(find.text('Export saved.'), findsOneWidget);
  });

  testWidgets(
    'cross-page select all shares the reviewed selection and keeps file export available',
    (tester) async {
      final semantics = tester.ensureSemantics();
      final api = _ExportPlatform(tester);
      final previews = <(OwnerExportSelection, bool)>[];
      final copies = <(OwnerExportSelection, bool)>[];
      final saves = <(String, OwnerExportSelection, bool)>[];
      const matchCount = 1301;

      api.mock('searchOwnerExport', (_) => _result(matchCount));
      api.mock('pageOwnerExport', (message) {
        final offset = (message! as List<Object?>).single! as int;
        return [
          for (var index = offset; index < offset + 10; index++) _row(index),
        ];
      });
      api.mock('previewOwnerExport', (message) {
        final args = _selection(message);
        previews.add(args);
        return OwnerExportPreview(
          shownCount: 1,
          json: args.$2
              ? '[{"body": "Synthetic example"}]'
              : '[{"direction": "incoming"}]',
        );
      });
      api.mockReply('copyOwnerExport', (message) async {
        final args = _selection(message);
        copies.add(args);
        return args.$1.allMatches
            ? [
                'export_too_large',
                'The selection exceeds the clipboard limit.',
                null,
              ]
            : [true];
      });
      api.mock('saveOwnerExport', (message) {
        final args = message! as List<Object?>;
        saves.add((
          args[0]! as String,
          args[1]! as OwnerExportSelection,
          args[2]! as bool,
        ));
        return true;
      });

      await _open(tester);
      await _press(tester, 'Search messages');
      expect(find.text('1301 results'), findsOneWidget);
      expect(
        find.bySemanticsLabel('Select message from FIXTURE0'),
        findsOneWidget,
      );
      await _press(tester, 'FIXTURE0');
      expect(
        find.bySemanticsLabel('Deselect message from FIXTURE0'),
        findsOneWidget,
      );
      expect(previews.single.$1.allMatches, isFalse);
      expect(previews.single.$1.keys, ['fixture-0']);
      expect(previews.single.$2, isFalse);

      await _press(tester, 'Next page');
      await _press(tester, 'FIXTURE10');
      expect(previews.last.$1.keys, ['fixture-0', 'fixture-10']);
      expect(
        find.ancestor(
          of: find.text('2 selected'),
          matching: find.byWidgetPredicate(
            (widget) =>
                widget is Semantics && widget.properties.liveRegion == true,
          ),
        ),
        findsOneWidget,
      );
      await _press(tester, 'Copy JSON');
      expect(copies.single.$1.keys, ['fixture-0', 'fixture-10']);
      expect(copies.single.$2, isFalse);

      await _press(tester, 'Select all matches', delta: -120);
      expect(previews.last.$1.allMatches, isTrue);
      expect(previews.last.$1.keys, isEmpty);
      expect(find.text('1301 selected'), findsOneWidget);
      await _press(tester, 'FIXTURE10');
      expect(previews.last.$1.allMatches, isTrue);
      expect(previews.last.$1.keys, ['fixture-10']);
      expect(find.text('1300 selected'), findsOneWidget);
      await _press(tester, 'Include message text');
      expect(previews.last.$2, isTrue);
      await _press(tester, 'Expand JSON preview');
      expect(find.text('JSON preview'), findsOneWidget);
      expect(
        find.text(
          'Previewing 1 of 1300 selected messages. The file will include them all.',
        ),
        findsOneWidget,
      );
      await tester.tap(find.byTooltip('Close JSON preview'));
      await tester.pumpAndSettle();

      await _press(tester, 'Copy JSON');
      expect(copies.last.$1.allMatches, isTrue);
      expect(copies.last.$1.keys, ['fixture-10']);
      expect(copies.last.$2, isTrue);
      expect(
        find.text(
          'This selection is too large for the clipboard. Save the full JSON file instead.',
        ),
        findsOneWidget,
      );
      await _press(tester, 'Save JSON');
      expect(saves.single.$1, 'json');
      expect(saves.single.$2.allMatches, isTrue);
      expect(saves.single.$2.keys, ['fixture-10']);
      expect(saves.single.$3, isTrue);

      await _press(tester, 'Expand JSON preview', delta: -110);
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
      api.readGranted = false;
      tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
      await tester.pumpAndSettle();
      expect(find.text('JSON preview'), findsNothing);
      expect(find.text('Allow SMS access'), findsOneWidget);
      expect(find.text('Export preview'), findsNothing);
      semantics.dispose();
    },
  );

  testWidgets(
    'reset clears filters, sender entries, and the reviewed selection',
    (tester) async {
      final api = _ExportPlatform(tester);
      final searches = <OwnerExportQuery>[];
      api.mock('searchOwnerExport', (message) {
        searches.add((message! as List<Object?>).single! as OwnerExportQuery);
        return _result(1);
      });
      api.mock('pageOwnerExport', (_) => [_row(0)]);
      api.mock('previewOwnerExport', (_) {
        return OwnerExportPreview(json: '[{}]', shownCount: 1);
      });
      tester.binding.defaultBinaryMessenger
          .setMockDecodedMessageHandler<Object?>(
            const BasicMessageChannel(
              'dev.flutter.pigeon.andhub_sms.OwnerSenderPickerApi.normalize',
              OwnerSenderPickerApi.pigeonChannelCodec,
            ),
            (message) async => [(message! as List<Object?>).single],
          );

      await _open(tester);
      await tester.enterText(_field('Keywords'), 'Synthetic query');
      await _press(tester, 'Senders and contacts');
      await tester.enterText(_field('Phone number or sender ID'), 'FIXTURE');
      await _press(tester, 'Add sender');
      await _press(tester, 'Search messages');
      expect(searches.single.keyword, 'Synthetic query');
      expect(searches.single.senderAddresses, ['FIXTURE']);
      await _press(tester, 'Select all matches');
      expect(find.text('1 selected'), findsOneWidget);

      await _press(tester, 'Filters', delta: -120);
      await tester.scrollUntilVisible(
        _field('Phone number or sender ID'),
        120,
        scrollable: find.byType(Scrollable).first,
      );
      await tester.enterText(_field('Phone number or sender ID'), 'DRAFT');
      await _press(tester, 'Reset filters', delta: -120);
      expect(find.text('Export preview'), findsNothing);
      expect(
        tester.widget<TextField>(_field('Keywords')).controller?.text,
        isEmpty,
      );
      await _press(tester, 'Senders and contacts');
      expect(
        tester
            .widget<TextField>(_field('Phone number or sender ID'))
            .controller
            ?.text,
        isEmpty,
      );
      await _press(tester, 'Search messages');
      expect(searches.last.keyword, isEmpty);
      expect(searches.last.senderAddresses, isEmpty);
      expect(searches.last.direction, 'both');
      expect(searches.last.simId, isNull);
      expect(searches.last.startMillis, isNull);
      expect(searches.last.endMillisExclusive, isNull);
    },
  );

  testWidgets('scan progress can be cancelled and discards a late response', (
    tester,
  ) async {
    final api = _ExportPlatform(tester);
    final scan = Completer<OwnerExportSearchResult>();
    var reads = 0;
    api.mock('searchOwnerExport', (_) => scan.future);
    api.mock('ownerExportProgress', (_) {
      return OwnerExportProgress(scanned: 12101, matched: 501);
    });
    api.mock('pageOwnerExport', (_) {
      reads++;
      return [_row(0)];
    });

    await _open(tester);
    final search = find.text('Search messages');
    await tester.scrollUntilVisible(
      search,
      120,
      scrollable: find.byType(Scrollable).first,
    );
    await tester.tap(search);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
    expect(find.text('12101 checked · 501 matched'), findsOneWidget);
    await tester.ensureVisible(find.text('Cancel search'));
    await tester.tap(find.text('Cancel search'));
    await tester.pumpAndSettle();

    scan.complete(_result(501));
    await tester.pumpAndSettle();
    expect(reads, 0);
    expect(find.text('Matching messages'), findsNothing);
    expect(find.text('12101 checked · 501 matched'), findsNothing);
  });
}

OwnerExportSearchResult _result(int count) =>
    OwnerExportSearchResult(matchCount: count, omittedOversized: 0, labels: []);

OwnerExportRow _row(int index) => OwnerExportRow(
  key: 'fixture-$index',
  address: 'FIXTURE$index',
  timestampMillis: 1_700_000_000_000 + index,
  direction: index == 0 ? 'incoming' : 'outgoing',
  simId: index == 0 ? '1' : '2',
  body: 'Synthetic example',
);

(OwnerExportSelection, bool) _selection(Object? message) {
  final args = message! as List<Object?>;
  return (args[0]! as OwnerExportSelection, args[1]! as bool);
}

Finder _field(String label) => find.byWidgetPredicate(
  (widget) => widget is TextField && widget.decoration?.labelText == label,
);

Future<void> _open(WidgetTester tester) async {
  await tester.binding.setSurfaceSize(const Size(390, 880));
  addTearDown(() => tester.binding.setSurfaceSize(null));
  await tester.pumpWidget(const MaterialApp(home: OwnerSearchExportPage()));
  await tester.pumpAndSettle();
}

Future<void> _press(
  WidgetTester tester,
  String label, {
  double delta = 120,
}) async {
  final item = find.text(label);
  final position = tester
      .state<ScrollableState>(find.byType(Scrollable).first)
      .position;
  for (var attempt = 0; item.evaluate().isEmpty && attempt < 40; attempt++) {
    position.jumpTo(
      (position.pixels + delta)
          .clamp(position.minScrollExtent, position.maxScrollExtent)
          .toDouble(),
    );
    await tester.pump();
  }
  expect(item, findsOneWidget);
  await tester.ensureVisible(item);
  await tester.pumpAndSettle();
  await tester.tap(item);
  await tester.pumpAndSettle();
}

class _ExportPlatform {
  _ExportPlatform(WidgetTester tester)
    : messenger = tester.binding.defaultBinaryMessenger {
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
    mock('clearOwnerExport', (_) => null);
  }

  final TestDefaultBinaryMessenger messenger;
  bool readGranted = true;

  void mock(String method, FutureOr<Object?> Function(Object?) response) {
    mockReply(method, (message) async => [await response(message)]);
  }

  void mockReply(String method, Future<Object?> Function(Object?) response) {
    messenger.setMockDecodedMessageHandler<Object?>(
      BasicMessageChannel(
        'dev.flutter.pigeon.andhub_sms.OwnerExportApi.$method',
        OwnerExportApi.pigeonChannelCodec,
      ),
      response,
    );
  }
}
