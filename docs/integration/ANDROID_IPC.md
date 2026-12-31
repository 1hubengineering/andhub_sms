# Android IPC v1

> This page documents the early IPC design. See [Android app connections in beta 1035](ANDROID_BETA.md) for the current public beta.

**MVP release candidate.** Same-device Android apps access the native read use cases through one exported bound Android service and the published AIDL client ABI. Flutter's owner-management Pigeon channel stays private to AndHub. Every IPC call reaches the same authorization, sender, date, field, sensitivity and quota rules as REST and MCP.

## Implemented debug preview

The preview lives in `android/ipc-contract`, `android/ipc-sdk`, `android/ipc-sample` and the host's debug source set. It binds `com.example.andhub_sms/.ipc.SyntheticSmsService` with action `org.andhub.sms.ipc.BIND_V1`. Version 1.0 implements `negotiate` (AIDL ID 1), `getAccess` (13), `listMessages` (21) and `getMessage` (23). Version 1.1 adds `requestPairing` (2), `getQueryAccess` (14), `queryMessages` (26) and `queryMessage` (27) for custom synthetic grants. The original presets project synthetic timestamps, direction and opaque IDs. [ADR 009](../decisions/ADR-009-SYNTHETIC-ANDROID-IPC.md) · [Scoped query preview](SCOPED_QUERY_PREVIEW.md)

Owner enrollment displays the installed sample's package and current SHA-256 signer. The service pairs that package, signer, Android user, UID and first-install timestamp with the owner grant. A same-signer update may retain the binding if Android preserves that stamp. A reinstall requires a new pairing. Each operation verifies the system caller and current grant. Rotation requires a fresh negotiation, and process loss expires the in-memory session and cursor handles.

The SDK pins the host's current signer, uses explicit binding, and exposes suspending read calls with typed errors. Close the connection after use. The SDK releases attempted bindings when Android reports that the service is unavailable. After a lost binding, explicitly reconnect with a new session and restart authorized pagination. The debug preview admits up to four concurrent Binder calls and caps requests at 16 KiB and response parcels at 96 KiB. The release manifest omits the preview service. [Android AIDL](https://developer.android.com/develop/background-work/services/aidl) · [Context.bindService](https://developer.android.com/reference/android/content/Context#bindService(android.content.Intent,%20android.content.ServiceConnection,%20int))

## Identity and enrollment

1. The owner opens AndHub, chooses a specific requesting package in the same Android profile and checks its label, package and verified signing identity. A package-filtered discovery flow or constrained handshake can propose an owner-visible request. Treat a request as untrusted metadata, cap and deduplicate it, and never approve a grant within the exported service.
2. A client explicitly binds to the named service component in the installed build, using the official package and service descriptor published with that release. Use a scoped manifest `<queries>` declaration where required. The release application ID must be decided before publishing SDK coordinates. The SDK additionally verifies the installed AndHub signing certificate against the release channel it trusts.
3. Inside each Stub transaction capture `Binder.getCallingUid()` before thread switching, suspending or clearing Binder identity. Resolve installed packages and certificates for that UID. Require the enrolled package and expected certificate or platform-verified single-signer lineage. Fail closed for ambiguous shared UIDs, isolated or unknown callers, cross-profile callers, or uncertain visibility. A caller-supplied package or display label never establishes identity.
4. Resolve package/certificate enrollment to one local connected-client record, pass only the verified principal to the core, then use AndHub's own identity for ContentResolver operations. Verify identity at the security boundary on every transaction, including capability discovery. Invalidate any verified package metadata on package replacement/reinstall and owner revocation. Treat signer rotation outside the platform evidence as a new enrollment.
5. On API 28+ verify signing material through PackageManager signing APIs. On API 26–27 require the exact currently installed signing certificate via the legacy API with no rotation continuity. If identity is unresolvable, the channel stays unavailable until the SDK support-floor gate is resolved.

Android's official instructions distinguish `onBind()` lifecycle from active Binder transactions and prescribe signer checks in the transaction. The mixed-vendor service cannot rely exclusively on a same-signer manifest permission. [Android component security](https://developer.android.com/agents/skills/security/android-intent-security/skill) · [Android package visibility](https://developer.android.com/training/package-visibility) · [PackageManager](https://developer.android.com/reference/android/content/pm/PackageManager)

## Contract and lifecycle

| Stable AIDL transaction number | v1 operation(s) | Notes |
| --- | --- | --- |
| 1 | `negotiate` | Accept supported ABI major/minor range, return chosen contract plus installation-safe capabilities for the authenticated caller. No SMS or owner identity. |
| 10–19 | `getStatus`, `getPermissionStatus`, `getCurrentClient`, `getAccess` | Assign fixed IDs individually in the Phase 4 ABI freeze. Each operation has its own policy scope. |
| 20–29 | `listSenders`, `listMessages`, `searchMessages`, `getMessage`, `listConversations`, `listConversationMessages` | The RPC names map directly to OpenAPI operation IDs. Read clients use capped cursor pages for all operations. |
| 30–39 | Reserved for gated `prepareDraft`, `getDraft`, `sendDraft`, `getSend` | Publish only with Phase 8 send gates. The same keys and authorization checks apply as REST. No owner actions. |

Use versioned parcelable DTOs and explicit transaction IDs, with SDK facade types mirroring the [v1 operations](API_SPECIFICATION.md). The Stub returns typed success or a safe error. Preserve request order in DTO fields where needed for parcel compatibility, guard enum extensions, and add new transactions for incompatible wire shapes. Call methods off the UI thread. Bound transaction concurrency, use short deadlines, apply backpressure at the service boundary, and close native cursors when timed out or cancelled. Dropping a client operation does not cancel a dispatch already accepted by Android.

Initial per-transaction caps are 16 KiB request and 96 KiB response including a safety margin for parcel overhead, validated on target devices with concurrent calls. Clamp page byte size and return a continuation rather than increasing Binder limits. No unbounded `Bundle` deserialization, file descriptors, exporter URIs, shared memory or raw provider row IDs in v1. Android documents a shared finite transaction buffer and warns that a large transaction failure may reflect either request or response failure. [Android AIDL](https://developer.android.com/develop/background-work/services/aidl) · [TransactionTooLargeException](https://developer.android.com/reference/android/os/TransactionTooLargeException)

Using `bindService` does not promise persistent background execution. Close bindings when idle, handle package upgrades and Binder death, and use bounded reconnect for read requests. Pin no foreground service for Binder-only idle. After service death, transport retries for reads are bounded, and write recovery reuses the original key or inspects the original action. Bind loss and unauthorized enrollments must differ at the SDK level. [Android bound services](https://developer.android.com/develop/background-work/services/bound-services)

## Phase 4 acceptance

Use two independently signed fixture apps. Verify enrollment, rejection of unauthorized callers, package replacement and signer behavior, shared-UID denial, cross-profile and disabled-service behavior, parallel pages under the size cap, disconnect and reconnect after application death or upgrade, read policy checks on every request, and immediate revocation of an existing live binding. Use fake inbox data and a fake send adapter until the send gate.

