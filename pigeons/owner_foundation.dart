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
  });

  FoundationMode mode;
  int fixtureCount;
  String? appVersion;
  bool hasReadTrial;
}

@HostApi()
abstract class OwnerFoundationApi {
  @async
  FoundationStatus inspect();

  @async
  FoundationStatus setSyntheticEnabled(bool enabled);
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
  LoopbackLease({required this.bearer, required this.durationMillis});

  String bearer;
  int durationMillis;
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
  });

  bool readGranted;
  bool simGranted;
  List<int> slots;
  String? tag;
  int? until;
  bool? beta;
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
