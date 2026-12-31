import 'package:pigeon/pigeon.dart';

@ConfigurePigeon(
  PigeonOptions(
    dartOut: 'lib/owner/owner_foundation.g.dart',
    kotlinOut: 'android/app/src/main/kotlin/com/example/andhub_sms/owner/OwnerFoundation.g.kt',
    kotlinOptions: KotlinOptions(package: 'com.example.andhub_sms.owner'),
  ),
)
enum FoundationMode {
  paused,
  synthetic,
  storageUnavailable,
  keystoreUnavailable,
}

class FoundationStatus {
  FoundationStatus({
    required this.mode,
    required this.fixtureCount,
    this.appVersion,
    this.hasReadTrial = false,
    this.singleBeta = false,
  });

  FoundationMode mode;
  int fixtureCount;
  String? appVersion;
  bool hasReadTrial;
  bool singleBeta;
}

@HostApi()
abstract class OwnerFoundationApi {
  @async
  FoundationStatus inspect();

  @async
  FoundationStatus setSyntheticEnabled(bool enabled);
}

class OwnerMessagingStatus {
  OwnerMessagingStatus(
    this.roleHeld,
    this.receiveGranted,
    this.notifications,
    this.composeRevision,
    this.callReplyId, {
    this.readGranted,
    this.defaultPromptDismissed,
  });

  bool roleHeld;
  bool receiveGranted;
  bool notifications;
  int? composeRevision;
  String? callReplyId;
  bool? readGranted;
  bool? defaultPromptDismissed;
}

class OwnerIncomingSms {
  OwnerIncomingSms(
    this.sender,
    this.body,
    this.receivedAt,
    this.slot,
    this.unread,
    this.ref,
    this.pinned,
    this.labels,
  );

  String sender;
  String body;
  int receivedAt;
  int? slot;
  bool unread;
  OwnerSmsInboxCursor ref;
  bool pinned;
  List<String> labels;
}

class OwnerSmsInboxCursor {
  OwnerSmsInboxCursor(this.receivedAt, this.rowId);

  int receivedAt;
  int rowId;
}

class OwnerSmsInboxQuery {
  OwnerSmsInboxQuery(
    this.search,
    this.newestFirst,
    this.unreadOnly,
    this.slot,
    this.since,
    this.after,
    this.folder,
    this.label,
  );

  String search;
  bool newestFirst;
  bool unreadOnly;
  int? slot;
  int? since;
  OwnerSmsInboxCursor? after;
  OwnerSmsInboxFolder folder;
  String? label;
}

enum OwnerSmsInboxFolder { inbox, pinned, archived, sent }

enum OwnerSmsInboxAction { pin, unpin, archive, restore, addLabel, removeLabel }

class OwnerSmsInboxPage {
  OwnerSmsInboxPage(this.rows, this.next, this.labels);

  List<OwnerIncomingSms> rows;
  OwnerSmsInboxCursor? next;
  List<String> labels;
}

class OwnerSmsConversation {
  OwnerSmsConversation(
    this.key,
    this.address,
    this.contactName,
    this.preview,
    this.timestamp,
    this.slot,
    this.unreadCount,
    this.outgoing,
    this.replyAddress,
    this.replySlot,
  );

  String key;
  String address;
  String? contactName;
  String preview;
  int timestamp;
  int? slot;
  int unreadCount;
  bool outgoing;
  String? replyAddress;
  int? replySlot;
}

class OwnerSmsConversationsPage {
  OwnerSmsConversationsPage(this.rows, this.next, this.contactsGranted);

  List<OwnerSmsConversation> rows;
  OwnerSmsInboxCursor? next;
  bool contactsGranted;
}

class OwnerSmsThreadMessage {
  OwnerSmsThreadMessage(this.message, this.outgoing);

  OwnerIncomingSms message;
  bool outgoing;
}

class OwnerSmsThreadPage {
  OwnerSmsThreadPage(this.rows, this.next);

  List<OwnerSmsThreadMessage> rows;
  OwnerSmsInboxCursor? next;
}

@HostApi()
abstract class OwnerConversationsApi {
  @async
  OwnerSmsConversationsPage? conversations(
    String search,
    OwnerSmsInboxCursor? after,
  );

  @async
  OwnerSmsThreadPage? thread(String key, OwnerSmsInboxCursor? before);
}

@HostApi()
abstract class OwnerMessageExtrasApi {
  @async
  bool copyText(String text, bool sensitive);

  @async
  bool openTarget(String kind, String value);
}

class OwnerExportQuery {
  OwnerExportQuery({
    required this.senderAddresses,
    required this.keyword,
    required this.matchMode,
    required this.excludedKeywords,
    required this.direction,
    this.startMillis,
    this.endMillisExclusive,
    this.simId,
    required this.unreadFilter,
    required this.organization,
    this.label,
    required this.oldestFirst,
  });

  List<String> senderAddresses;
  String keyword;
  String matchMode;
  String excludedKeywords;
  String direction;
  int? startMillis;
  int? endMillisExclusive;
  String? simId;
  String unreadFilter;
  String organization;
  String? label;
  bool oldestFirst;
}

class OwnerExportRow {
  OwnerExportRow({
    required this.key,
    this.address,
    required this.timestampMillis,
    required this.direction,
    this.simId,
    required this.body,
  });

  String key;
  String? address;
  int timestampMillis;
  String direction;
  String? simId;
  String body;
}

class OwnerExportSearchResult {
  OwnerExportSearchResult({
    required this.matchCount,
    required this.omittedOversized,
    required this.labels,
  });

  int matchCount;
  int omittedOversized;
  List<String> labels;
}

class OwnerExportProgress {
  OwnerExportProgress({required this.scanned, required this.matched});

  int scanned;
  int matched;
}

class OwnerExportSelection {
  OwnerExportSelection({required this.allMatches, required this.keys});

  bool allMatches;
  List<String> keys;
}

class OwnerExportPreview {
  OwnerExportPreview({required this.json, required this.shownCount});

  String json;
  int shownCount;
}

@HostApi()
abstract class OwnerExportApi {
  @async
  OwnerExportSearchResult? searchOwnerExport(OwnerExportQuery query);

  OwnerExportProgress? ownerExportProgress();

  @async
  List<OwnerExportRow>? pageOwnerExport(int offset);

  @async
  OwnerExportPreview? previewOwnerExport(
    OwnerExportSelection selection,
    bool includeText,
  );

  @async
  bool copyOwnerExport(OwnerExportSelection selection, bool includeText);

  @async
  bool saveOwnerExport(
    String format,
    OwnerExportSelection selection,
    bool includeText,
  );

  void clearOwnerExport();
}

class OwnerSmsDeleteReview {
  OwnerSmsDeleteReview(this.id, this.count);

  String id;
  int count;
}

class SystemSmsDraft {
  SystemSmsDraft(
    this.recipient,
    this.body,
    this.multimedia, {
    this.callReply = false,
  });

  String recipient;
  String body;
  bool multimedia;
  bool callReply;
}

@HostApi()
abstract class OwnerMessagingApi {
  OwnerMessagingStatus? inspect();
  bool requestRole();
  bool requestReadAccess();
  bool dismissDefaultPrompt();
  bool openDefaultApps();
  void requestNotifications();
  int? reviewCallReply(String id);

  @async
  OwnerSmsInboxPage? inbox(OwnerSmsInboxQuery query);

  @async
  bool organize(
    List<OwnerSmsInboxCursor> refs,
    OwnerSmsInboxAction action,
    String? label,
  );

  @async
  bool setRead(List<OwnerSmsInboxCursor> refs, bool read);

  @async
  OwnerSmsDeleteReview? prepareDelete(List<OwnerSmsInboxCursor> refs);

  @async
  bool confirmDelete(String id);

  void cancelDelete(String id);

  SystemSmsDraft? takeDraft();
}

enum OwnerExpenseDirection { debit, credit }

class OwnerExpenseEntry {
  OwnerExpenseEntry({
    required this.rowId,
    required this.sender,
    required this.receivedAt,
    this.minorUnits,
    this.direction,
    this.transactionKind,
    this.counterparty,
  });

  int rowId;
  String sender;
  int receivedAt;
  int? minorUnits;
  OwnerExpenseDirection? direction;
  String? transactionKind;
  String? counterparty;
}

class OwnerExpenseDetails {
  OwnerExpenseDetails({
    required this.originalSms,
    this.fromName,
    this.fromPhone,
    this.fromAccount,
    this.toName,
    this.toPhone,
    this.toAccount,
    this.feeMinorUnits,
    this.balanceMinorUnits,
    this.reference,
  });

  String originalSms;
  String? fromName;
  String? fromPhone;
  String? fromAccount;
  String? toName;
  String? toPhone;
  String? toAccount;
  int? feeMinorUnits;
  int? balanceMinorUnits;
  String? reference;
}

class OwnerExpenseAudit {
  OwnerExpenseAudit({required this.entries, required this.truncated});

  List<OwnerExpenseEntry> entries;
  bool truncated;
}

class OwnerExpenseRule {
  OwnerExpenseRule({
    required this.prefix,
    required this.suffix,
    required this.direction,
  });

  String prefix;
  String suffix;
  OwnerExpenseDirection direction;
}

@HostApi()
abstract class OwnerExpensesApi {
  @async
  OwnerExpenseAudit? audit(int from, int until);

  @async
  OwnerExpenseDetails? details(int rowId, int receivedAt);

  @async
  String? review(int rowId, int receivedAt);

  @async
  int? preview(int rowId, int receivedAt, OwnerExpenseRule rule);

  @async
  bool saveRule(int rowId, int receivedAt, OwnerExpenseRule rule);
}

@FlutterApi()
abstract class OwnerMessagingEvents {
  void openComposer(int revision);
  void notificationConversationAvailable();
}

@HostApi()
abstract class OwnerSmsNotificationApi {
  @async
  OwnerSmsConversation? takeConversation();
}

class SendLabDraft {
  SendLabDraft(this.id, this.client, this.recipient, this.body, this.sim);

  String id;
  String client;
  String recipient;
  String body;
  String sim;
}

class SmsComposerSnapshot {
  SmsComposerSnapshot(
    this.permitted,
    this.activeSlots,
    this.suggestedSlot,
    this.pending,
    this.actions,
  );

  bool permitted;
  List<int> activeSlots;
  int? suggestedSlot;
  SendLabDraft? pending;
  List<CarrierLabAction> actions;
}

@HostApi()
abstract class OwnerSmsComposerApi {
  @async
  OwnerSmsSubmission sendNow(String recipient, String body, int slot);

  @async
  SmsComposerSnapshot? inspect();

  @async
  bool requestAccess();

  @async
  String? prepare(
    String recipient,
    String body,
    int slot,
    bool requiresDefaultRole,
  );

  @async
  bool confirm(String draftId);

  @async
  bool cancel(String draftId);
}

class OwnerSmsSubmission {
  OwnerSmsSubmission(this.id, this.error);

  String? id;
  String? error;
}

class OwnerSimProfile {
  OwnerSimProfile(this.slot, this.subscription, this.label, this.number);

  int slot;
  String subscription;
  String label;
  String number;
}

class OwnerSmsProfile {
  OwnerSmsProfile(this.name, this.sims);

  String name;
  List<OwnerSimProfile> sims;
}

@HostApi()
abstract class OwnerSmsProfileApi {
  @async
  OwnerSmsProfile? inspect();

  @async
  bool save(OwnerSmsProfile profile);
}

class SendLabSnapshot {
  SendLabSnapshot(
    this.allowed,
    this.pending,
    this.submitted,
    this.carrierEnabled,
    this.carrierPermitted,
    this.carrierActions, {
    this.androidSending,
    this.mcpSending,
    this.mcpSubmitted,
    this.directSending,
  });

  List<String> allowed;
  List<SendLabDraft> pending;
  int submitted;
  bool carrierEnabled;
  bool carrierPermitted;
  List<CarrierLabAction> carrierActions;
  bool? androidSending;
  bool? mcpSending;
  int? mcpSubmitted;
  bool? directSending;
}

class CarrierLabAction {
  CarrierLabAction(
    this.draftId,
    this.sim,
    this.state,
    this.result,
    this.sentHistorySaved,
  );

  String draftId;
  String sim;
  String state;
  int? result;
  bool? sentHistorySaved;
}

@HostApi()
abstract class OwnerSendLabApi {
  @async
  bool allowDirect(String client, List<String> recipients, List<int> slots);

  @async
  SendLabSnapshot? inspect();

  @async
  void setAllowed(String client, bool allowed);

  @async
  bool review(String draftId, bool approve);

  void requestCarrierPermissions();

  @async
  bool prepareCarrier(String recipient, int simSlot);

  @async
  bool dispatchCarrier(String draftId);
}

enum ReadTrialState {
  permissionRequired,
  unarmed,
  armed,
  absent,
  matched,
  duplicate,
  unavailable,
}

class ReadTrialStatus {
  ReadTrialStatus({required this.state, this.marker});

  ReadTrialState state;
  String? marker;
}

@HostApi()
abstract class OwnerReadTrialApi {
  ReadTrialStatus inspect();

  void requestReadPermission();

  @async
  ReadTrialStatus arm();

  @async
  ReadTrialStatus verify();
}

enum SampleClient { expenses, reconciliation }

enum SamplePreset { metadata, transactions }

enum SampleAuditKind {
  paired,
  rotated,
  revoked,
  paused,
  resumed,
  readAllowed,
  readDenied,
  revokedAll,
}

enum SampleAvailability { available, locked, unavailable }

enum SampleDenial {
  invalidCaller,
  unpaired,
  expired,
  paused,
  locked,
  unavailable,
  operation,
}

class SamplePairing {
  SamplePairing({
    required this.client,
    required this.sender,
    this.preset,
    this.expiresAt,
    this.androidPaired = false,
  });

  SampleClient client;
  String sender;
  SamplePreset? preset;
  int? expiresAt;
  bool androidPaired;
}

class SampleInstallation {
  SampleInstallation({
    required this.packageName,
    required this.signer,
    required this.user,
    required this.uid,
    required this.installedAt,
  });

  String packageName;
  String signer;
  int user;
  int uid;
  int installedAt;
}

class SampleAudit {
  SampleAudit({required this.kind, this.client, required this.at});

  SampleAuditKind kind;
  SampleClient? client;
  int at;
}

class SampleAccess {
  SampleAccess({
    required this.paused,
    required this.clients,
    required this.audit,
    this.supportsAndroidPairing = false,
    this.availability = SampleAvailability.available,
  });

  bool paused;
  List<SamplePairing> clients;
  List<SampleAudit> audit;
  bool supportsAndroidPairing;
  SampleAvailability availability;
}

class SampleProbe {
  SampleProbe({this.count, this.denial});

  int? count;
  SampleDenial? denial;
}

@HostApi()
abstract class OwnerAccessApi {
  @async
  SampleAccess inspectAccess();

  @async
  SampleAccess setAccessPaused(bool paused);

  @async
  SampleAccess pairSample(SampleClient client, SamplePreset preset);

  @async
  SampleInstallation? reviewSampleApp(SampleClient client);

  @async
  SampleAccess pairInstalledSample(
    SampleClient client,
    SamplePreset preset,
    SampleInstallation reviewed,
  );

  @async
  SampleAccess rotateSample(SampleClient client);

  @async
  SampleAccess revokeSample(SampleClient client);

  @async
  SampleAccess revokeAll();

  @async
  SampleProbe probeSample(SampleClient client);
}

class LoopbackLease {
  LoopbackLease({
    required this.bearer,
    required this.durationMillis,
    this.serverCertificatePem,
  });

  String bearer;
  int durationMillis;
  String? serverCertificatePem;
}

class PreviewOperation {
  PreviewOperation({required this.restPath, required this.mcpTool});

  String restPath;
  String mcpTool;
}

@HostApi()
abstract class OwnerLoopbackApi {
  List<PreviewOperation> operations();

  @async
  LoopbackLease start(SampleClient client);

  @async
  bool checkAccess(String bearer);

  void stop();
}

enum QueryClient { expenses, reconciliation, rest, mcp }

class QueryScope {
  QueryScope({
    required this.label,
    required this.senders,
    required this.allSenders,
    required this.sims,
    required this.directions,
    required this.fields,
    required this.operations,
    required this.verification,
    this.from,
    this.until,
    this.readInbox,
  });
  String label;
  List<String> senders;
  bool allSenders;
  List<int> sims;
  List<String> directions;
  List<String> fields;
  List<String> operations;
  bool verification;
  int? from;
  int? until;
  bool? readInbox;
}

class QueryReview {
  QueryReview({
    required this.id,
    required this.client,
    required this.packageName,
    required this.signer,
    this.proposed,
  });
  String id;
  QueryClient client;
  String packageName;
  String signer;
  QueryScope? proposed;
}

class InboxQueryStatus {
  InboxQueryStatus({
    required this.readGranted,
    required this.simGranted,
    required this.slots,
    this.tag,
    this.until,
    this.beta,
    this.androidClients,
    this.mcpLocal,
  });

  bool readGranted;
  bool simGranted;
  List<int> slots;
  String? tag;
  int? until;
  bool? beta;
  List<QueryClient>? androidClients;
  bool? mcpLocal;
}

class QueryAppStatus {
  QueryAppStatus({required this.canOpen, required this.connected});

  bool canOpen;
  bool connected;
}

@HostApi()
abstract class OwnerQueryApi {
  @async
  InboxQueryStatus? inboxStatus();
  void requestInboxPermissions();
  @async
  void armInbox();
  QueryReview? pendingReview();
  void decline(String request);

  @async
  QueryScope? inspect(QueryClient client);

  @async
  QueryAppStatus? appStatus(QueryClient client);

  bool launchApp(QueryClient client, bool connect);

  @async
  void approve(QueryClient client, QueryScope scope, String? request);

  @async
  void revoke(QueryClient client);

  @async
  LoopbackLease issueToken(QueryClient client);

  void stop();
}

class SenderContact {
  int id;
  String name;

  SenderContact({required this.id, required this.name});
}

class SenderContactPage {
  List<SenderContact> contacts;
  bool hasMore;

  SenderContactPage({required this.contacts, required this.hasMore});
}

class SenderAddress {
  String raw;
  String canonical;
  String? name;
  String? label;

  SenderAddress({
    required this.raw,
    required this.canonical,
    this.name,
    this.label,
  });
}

// Null system result means no picker was available. An empty result means canceled.
@HostApi()
abstract class OwnerSenderPickerApi {
  String? normalize(String address);

  @async
  List<SenderAddress>? pickSystemContacts();

  @async
  bool requestContactsAccess();

  @async
  SenderContactPage contacts(String name);

  @async
  List<SenderAddress> contactAddresses(SenderContact contact);
}
