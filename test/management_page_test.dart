import 'package:andhub_sms/l10n/generated/app_localizations.dart';
import 'package:andhub_sms/l10n/generated/app_localizations_en.dart';
import 'package:andhub_sms/owner/loopback_page.dart';
import 'package:andhub_sms/owner/owner_foundation.g.dart';
import 'package:andhub_sms/owner/owner_page.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

const _prefix = 'dev.flutter.pigeon.andhub_sms';

class _ExpandedEnglish extends AppLocalizationsEn {
  @override
  String get home => '⟦Hōōmē⟧';

  @override
  String get apps => '⟦Āāpps⟧';

  @override
  String get activity => '⟦Āāctīvīty⟧';

  @override
  String get settings => '⟦Sēēttīīngs⟧';

  @override
  String get setupDetail => '⟦Prāāctīcē shāārīng wīth būīlt-īn SŌMS sāāmplēs.⟧';

  @override
  String get accessPaused => '⟦Āāccēss pĀāūsēd⟧';
}

class _ExpandedDelegate extends LocalizationsDelegate<AppLocalizations> {
  const _ExpandedDelegate();

  @override
  bool isSupported(Locale locale) => locale.languageCode == 'en';

  @override
  Future<AppLocalizations> load(Locale locale) =>
      SynchronousFuture(_ExpandedEnglish());

  @override
  bool shouldReload(_ExpandedDelegate old) => false;
}

void main() {
  testWidgets(
    'the explorer displays descriptors returned by the private native registry',
    (tester) async {
      await tester.binding.setSurfaceSize(const Size(430, 1000));
      addTearDown(() => tester.binding.setSurfaceSize(null));
      final messenger = tester.binding.defaultBinaryMessenger;
      messenger.setMockDecodedMessageHandler<Object?>(
        const BasicMessageChannel(
          '$_prefix.OwnerFoundationApi.inspect',
          OwnerFoundationApi.pigeonChannelCodec,
        ),
        (_) async => [
          FoundationStatus(mode: FoundationMode.paused, fixtureCount: 0),
        ],
      );
      messenger.setMockDecodedMessageHandler<Object?>(
        const BasicMessageChannel(
          '$_prefix.OwnerAccessApi.inspectAccess',
          OwnerAccessApi.pigeonChannelCodec,
        ),
        (_) async => [
          SampleAccess(
            paused: true,
            clients: [],
            audit: [],
            supportsAndroidPairing: true,
          ),
        ],
      );
      messenger.setMockDecodedMessageHandler<Object?>(
        const BasicMessageChannel(
          '$_prefix.OwnerLoopbackApi.operations',
          OwnerLoopbackApi.pigeonChannelCodec,
        ),
        (_) async => [
          [PreviewOperation(restPath: '/v1/status', mcpTool: 'sms_status')],
        ],
      );
      await tester.pumpWidget(
        const MaterialApp(
          localizationsDelegates: AppLocalizations.localizationsDelegates,
          home: OwnerPage(),
        ),
      );
      await tester.pumpAndSettle();
      await tester.tap(find.text('Settings'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Connections'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('MCP tool explorer'));
      await tester.pumpAndSettle();
      expect(find.text('sms_status'), findsOneWidget);
      await tester.tap(find.text('Service status'));
      await tester.pumpAndSettle();
      expect(find.text('Sample read grant required'), findsOneWidget);
    },
  );

  testWidgets(
    'compact navigation and controls keep accessible semantics with large expanded labels',
    (tester) async {
      final semantics = tester.ensureSemantics();
      await tester.binding.setSurfaceSize(const Size(360, 800));
      addTearDown(() => tester.binding.setSurfaceSize(null));
      final messenger = tester.binding.defaultBinaryMessenger;
      messenger.setMockDecodedMessageHandler<Object?>(
        const BasicMessageChannel(
          '$_prefix.OwnerFoundationApi.inspect',
          OwnerFoundationApi.pigeonChannelCodec,
        ),
        (_) async => [
          FoundationStatus(mode: FoundationMode.paused, fixtureCount: 0),
        ],
      );
      messenger.setMockDecodedMessageHandler<Object?>(
        const BasicMessageChannel(
          '$_prefix.OwnerAccessApi.inspectAccess',
          OwnerAccessApi.pigeonChannelCodec,
        ),
        (_) async => [SampleAccess(paused: true, clients: [], audit: [])],
      );
      await tester.pumpWidget(
        MaterialApp(
          localizationsDelegates: const [
            _ExpandedDelegate(),
            ...AppLocalizations.localizationsDelegates,
          ],
          builder: (context, child) => MediaQuery(
            data: MediaQuery.of(context)
                .copyWith(textScaler: const TextScaler.linear(2)),
            child: child!,
          ),
          home: const OwnerPage(),
        ),
      );
      await tester.pumpAndSettle();
      expect(find.text('⟦Āāccēss pĀāūsēd⟧'), findsOneWidget);
      await expectLater(tester, meetsGuideline(labeledTapTargetGuideline));
      await expectLater(tester, meetsGuideline(androidTapTargetGuideline));
      await tester.tap(find.text('⟦Sēēttīīngs⟧'));
      await tester.pumpAndSettle();
      expect(find.text('Connections'), findsOneWidget);
      expect(tester.takeException(), isNull);
      await tester.binding.setSurfaceSize(const Size(1000, 800));
      await tester.pumpAndSettle();
      expect(find.byType(NavigationRail), findsOneWidget);
      expect(tester.takeException(), isNull);
      semantics.dispose();
    },
  );

  testWidgets(
    'preview grants are checked and the session expires through the native stop path',
    (tester) async {
      final messenger = tester.binding.defaultBinaryMessenger;
      const codec = OwnerLoopbackApi.pigeonChannelCodec;
      var stops = 0;
      messenger.setMockDecodedMessageHandler<Object?>(
        const BasicMessageChannel('$_prefix.OwnerLoopbackApi.start', codec),
        (_) async => [
          LoopbackLease(bearer: 'fixture-token', durationMillis: 2000),
        ],
      );
      messenger.setMockDecodedMessageHandler<Object?>(
        const BasicMessageChannel(
          '$_prefix.OwnerLoopbackApi.checkAccess',
          codec,
        ),
        (_) async => [true],
      );
      messenger.setMockDecodedMessageHandler<Object?>(
        const BasicMessageChannel('$_prefix.OwnerLoopbackApi.stop', codec),
        (_) async {
          stops++;
          return [null];
        },
      );
      await tester.pumpWidget(
        MaterialApp(
          localizationsDelegates: AppLocalizations.localizationsDelegates,
          home: LoopbackPage(
            client: SampleClient.expenses,
            onEmergencyPause: () async {},
          ),
        ),
      );
      await tester.tap(find.text('Start HTTP preview'));
      await tester.pumpAndSettle();
      final check = find.text('Check preview access');
      await tester.ensureVisible(check);
      await tester.tap(check);
      await tester.pumpAndSettle();
      expect(
        find.text('The preview credential and read grant are active.'),
        findsOneWidget,
      );
      await tester.pump(const Duration(seconds: 3));
      await tester.pumpAndSettle();
      expect(stops, 1);
      expect(find.text('Preview expired'), findsOneWidget);
      expect(find.text('HTTP preview running'), findsNothing);
    },
  );
}
