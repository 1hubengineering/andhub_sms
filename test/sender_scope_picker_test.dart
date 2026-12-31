import 'package:andhub_sms/owner/owner_foundation.g.dart';
import 'package:andhub_sms/owner/sender_scope_picker.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

const _namespace = 'dev.flutter.pigeon.andhub_sms.OwnerSenderPickerApi';
const _etLocal = '091 123 4567';
const _etCanonical = '+251911234567';

void _host(
  WidgetTester tester,
  String method,
  Future<List<Object?>> Function(Object?) reply,
) {
  tester.binding.defaultBinaryMessenger.setMockDecodedMessageHandler<Object?>(
    BasicMessageChannel(
      '$_namespace.$method',
      OwnerSenderPickerApi.pigeonChannelCodec,
    ),
    reply,
  );
}

Future<void> _show(
  WidgetTester tester,
  ValueChanged<List<String>> onChanged, {
  List<String>? requested,
}) async {
  tester.view.physicalSize = const Size(850, 960);
  tester.view.devicePixelRatio = 1;
  addTearDown(tester.view.resetPhysicalSize);
  addTearDown(tester.view.resetDevicePixelRatio);
  _host(
    tester,
    'normalize',
    (request) async => [
      switch ((request as List<Object?>).single) {
        _etLocal || _etCanonical => _etCanonical,
        '00123' => '00123',
        'BANK-ET' => 'BANK-ET',
        _ => null,
      },
    ],
  );
  await tester.pumpWidget(
    MaterialApp(
      home: Scaffold(
        body: SingleChildScrollView(
          child: SenderScopePicker(
            initial: const [],
            requested: requested,
            onChanged: onChanged,
            onEntryPending: (_) {},
          ),
        ),
      ),
    ),
  );
  await tester.pumpAndSettle();
}

Future<void> _tap(WidgetTester tester, String text) async {
  await tester.tap(find.text(text));
  await tester.pumpAndSettle();
}

Future<void> _manual(WidgetTester tester, String value) async {
  await tester.enterText(find.byType(TextField), value);
  await _tap(tester, 'Add sender');
}

void main() {
  testWidgets(
    'local browser searches by name and selects exact addresses across two contacts',
    (tester) async {
      var permissionRequests = 0;
      var approved = <String>[];
      final searchTerms = <String>[];
      final contact = SenderContact(id: 1, name: 'Fixture Ada');
      final second = SenderContact(id: 2, name: 'Fixture Beza');
      _host(tester, 'pickSystemContacts', (_) async => [null]);
      _host(tester, 'requestContactsAccess', (_) async {
        permissionRequests++;
        return [true];
      });
      _host(tester, 'contacts', (request) async {
        final query = (request as List<Object?>).single! as String;
        searchTerms.add(query);
        return [
          SenderContactPage(
            contacts: [
              contact,
              second,
            ].where((item) => item.name.contains(query)).toList(),
            hasMore: false,
          ),
        ];
      });
      _host(tester, 'contactAddresses', (request) async {
        final item = (request as List<Object?>).single! as SenderContact;
        return [
          if (item.id == 1)
            [
              SenderAddress(
                raw: _etLocal,
                canonical: _etCanonical,
                name: item.name,
                label: 'Mobile',
              ),
              SenderAddress(
                raw: '+14155550101',
                canonical: '+14155550101',
                name: item.name,
              ),
            ]
          else
            [SenderAddress(raw: '00123', canonical: '00123', name: item.name)],
        ];
      });
      await _show(tester, (selected) => approved = selected);
      expect(permissionRequests, 0);
      await _tap(tester, 'Browse contacts');
      expect(permissionRequests, 1);
      await tester.enterText(
        find.widgetWithText(TextField, 'Search contacts by name'),
        'Ada',
      );
      await tester.pump(const Duration(milliseconds: 250));
      await tester.pumpAndSettle();
      expect(searchTerms.last, 'Ada');
      expect(find.text('Fixture Beza'), findsNothing);
      await _tap(tester, 'Fixture Ada');
      await _tap(tester, _etLocal);
      await _tap(tester, 'Back to contacts');
      await tester.enterText(
        find.widgetWithText(TextField, 'Search contacts by name'),
        'Beza',
      );
      await tester.pump(const Duration(milliseconds: 250));
      await tester.pumpAndSettle();
      await _tap(tester, 'Fixture Beza');
      await _tap(tester, '00123');
      await _tap(tester, 'Use selected (2)');
      expect(approved, [_etCanonical, '00123']);
      expect(find.text('Fixture Ada · Mobile · $_etLocal'), findsOneWidget);
      expect(find.text('Fixture Beza · 00123'), findsOneWidget);
      await _manual(tester, _etCanonical);
      expect(approved, [_etCanonical, '00123']);
      expect(
        find.text('Equivalent addresses count as one sender.'),
        findsOneWidget,
      );
    },
  );

  testWidgets(
    'platform picker selection bypasses the broad Contacts permission',
    (tester) async {
      var approved = <String>[];
      _host(
        tester,
        'pickSystemContacts',
        (_) async => [
          [
            SenderAddress(
              raw: _etLocal,
              canonical: _etCanonical,
              name: 'Fixture Ada',
            ),
            SenderAddress(
              raw: '00123',
              canonical: '00123',
              name: 'Fixture Beza',
            ),
          ],
        ],
      );
      _host(
        tester,
        'requestContactsAccess',
        (_) async => throw StateError('Unexpected permission prompt'),
      );
      await _show(
        tester,
        (selected) => approved = selected,
        requested: [_etCanonical],
      );
      await _tap(tester, 'Browse contacts');
      expect(approved, [_etCanonical]);
      expect(find.text('Fixture Ada · $_etLocal'), findsOneWidget);
      expect(
        find.text('Some addresses are outside the app’s request.'),
        findsOneWidget,
      );
    },
  );

  testWidgets(
    'denial or revocation leaves manual short codes and sender IDs available',
    (tester) async {
      var approved = <String>[];
      var revokedAfterPrompt = false;
      _host(tester, 'pickSystemContacts', (_) async => [null]);
      _host(tester, 'requestContactsAccess', (_) async => [revokedAfterPrompt]);
      _host(
        tester,
        'contacts',
        (_) async => ['contacts-denied', 'Contacts access was revoked.', null],
      );
      await _show(tester, (selected) => approved = selected);
      await _tap(tester, 'Browse contacts');
      expect(find.textContaining('Contacts access is off'), findsOneWidget);
      await _manual(tester, '00123');
      revokedAfterPrompt = true;
      await _tap(tester, 'Browse contacts');
      expect(find.text('Contacts access was revoked.'), findsOneWidget);
      await _tap(tester, 'Cancel');
      await _manual(tester, 'BANK-ET');
      expect(approved, ['00123', 'BANK-ET']);
    },
  );
}
