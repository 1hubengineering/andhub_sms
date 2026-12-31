import 'package:andhub_sms/l10n/generated/app_localizations.dart';
import 'package:andhub_sms/l10n/generated/app_localizations_en.dart';
import 'package:andhub_sms/owner/owner_conversations_panel.dart';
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
    'Activity and Settings omit retired integration controls and entries',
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
            audit: [
              SampleAudit(
                kind: SampleAuditKind.readAllowed,
                client: SampleClient.expenses,
                at: 1,
              ),
              SampleAudit(
                kind: SampleAuditKind.readAllowed,
                client: SampleClient.reconciliation,
                at: 2,
              ),
            ],
            supportsAndroidPairing: true,
          ),
        ],
      );
      messenger.setMockDecodedMessageHandler<Object?>(
        const BasicMessageChannel(
          '$_prefix.OwnerSmsComposerApi.inspect',
          OwnerSmsComposerApi.pigeonChannelCodec,
        ),
        (_) async => [
          SmsComposerSnapshot(
            permitted: true,
            activeSlots: [1],
            actions: [
              CarrierLabAction(
                draftId: 'synthetic-send',
                sim: 'SIM 1',
                state: 'submitted',
              ),
            ],
          ),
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
      expect(find.text('MCP tool explorer'), findsNothing);
      expect(find.text('REST endpoint explorer'), findsNothing);
      await tester.pageBack();
      await tester.pumpAndSettle();
      await tester.tap(find.text('Activity'));
      await tester.pumpAndSettle();
      expect(find.textContaining('Expenses'), findsOneWidget);
      expect(find.textContaining('Reconciliation'), findsNothing);
      expect(find.text('SIM 1 · Submitted to carrier'), findsOneWidget);
      expect(find.text('Compose SMS'), findsNothing);
      expect(find.text('Android SMS requests'), findsNothing);
      expect(find.text('Synthetic SMS send lab'), findsNothing);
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

  testWidgets('single-beta SMS role and sharing controls live in Settings', (
    tester,
  ) async {
    await tester.binding.setSurfaceSize(const Size(430, 1200));
    addTearDown(() => tester.binding.setSurfaceSize(null));
    final messenger = tester.binding.defaultBinaryMessenger;
    var paused = false;
    var defaultSettingsOpens = 0;
    final pauseActions = <bool>[];
    SampleAccess access() =>
        SampleAccess(paused: paused, clients: [], audit: []);
    messenger.setMockDecodedMessageHandler<Object?>(
      const BasicMessageChannel(
        '$_prefix.OwnerFoundationApi.inspect',
        OwnerFoundationApi.pigeonChannelCodec,
      ),
      (_) async => [
        FoundationStatus(
          mode: FoundationMode.paused,
          fixtureCount: 0,
          singleBeta: true,
        ),
      ],
    );
    messenger.setMockDecodedMessageHandler<Object?>(
      const BasicMessageChannel(
        '$_prefix.OwnerAccessApi.inspectAccess',
        OwnerAccessApi.pigeonChannelCodec,
      ),
      (_) async => [access()],
    );
    messenger.setMockDecodedMessageHandler<Object?>(
      const BasicMessageChannel(
        '$_prefix.OwnerAccessApi.setAccessPaused',
        OwnerAccessApi.pigeonChannelCodec,
      ),
      (args) async {
        paused = (args! as List<Object?>).single as bool;
        pauseActions.add(paused);
        return [access()];
      },
    );
    messenger.setMockDecodedMessageHandler<Object?>(
      const BasicMessageChannel(
        '$_prefix.OwnerMessagingApi.inspect',
        OwnerMessagingApi.pigeonChannelCodec,
      ),
      (_) async => [
        OwnerMessagingStatus(
          roleHeld: true,
          receiveGranted: true,
          notifications: false,
        ),
      ],
    );
    messenger.setMockDecodedMessageHandler<Object?>(
      const BasicMessageChannel(
        '$_prefix.OwnerMessagingApi.openDefaultApps',
        OwnerMessagingApi.pigeonChannelCodec,
      ),
      (_) async {
        defaultSettingsOpens++;
        return [true];
      },
    );
    messenger.setMockDecodedMessageHandler<Object?>(
      const BasicMessageChannel(
        '$_prefix.OwnerConversationsApi.conversations',
        OwnerConversationsApi.pigeonChannelCodec,
      ),
      (_) async => [
        OwnerSmsConversationsPage(rows: [], contactsGranted: false),
      ],
    );
    await tester.pumpWidget(
      const MaterialApp(
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: OwnerPage(),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.byType(OwnerConversationsPanel), findsOneWidget);
    expect(find.text('Pause all access'), findsNothing);
    expect(find.text('Switch default SMS app'), findsNothing);

    await tester.tap(find.text('Settings'));
    await tester.pumpAndSettle();
    expect(find.text('AndHub is your default SMS app.'), findsOneWidget);
    await tester.tap(find.text('Switch default SMS app'));
    await tester.pumpAndSettle();
    expect(defaultSettingsOpens, 1);

    await tester.tap(find.text('Pause all access'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Resume access'));
    await tester.pumpAndSettle();
    expect(pauseActions, [true, false]);
    expect(find.text('Revoke all pairings'), findsOneWidget);
  });
}
