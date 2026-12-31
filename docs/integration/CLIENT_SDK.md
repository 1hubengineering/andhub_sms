# Client SDK plan

> This page records the early SDK preview. For the published beta, see [Android app connections in beta 1035](ANDROID_BETA.md).

## Run the Phase 4 preview

Build with `tool/build_pixel4_ipc.ps1`. It produces the debug host and independently signed expense and reconciliation fixtures under `build/ipc-preview`. The build generates disposable fixture signing keys in that same local directory and embeds the host's SHA-256 signing fingerprint in each sample. On the Pixel 4 AVD, install `host.apk`, `expenses.apk` and `reconciliation.apk`. In AndHub, open **Sample app access**, select a sample, and choose **Review Android app**. Verify the shown package and fingerprint and approve a preset. After both pairings, choose **Resume access**. Open each sample and choose **Connect and read** to see the number of scoped synthetic messages.

The sample uses the Kotlin SDK from `android/ipc-sdk`. The partner app needs a package-scoped manifest query for the connector package. Construct `AndHubClient` with `ConnectorInstall(ComponentName(hostPackage, serviceClass), hostSignerSha256)`, suspend on `connect()`, and use `access()`, `listMessages(MessageQuery(...))` or `getMessage(id)` from the typed connection. Read `nextCursor` from each page and close the connection at the end of the read session. This preview uses the development package and source modules. Package identity, Maven coordinates and release signing remain Phase 9 decisions. [Android IPC preview](ANDROID_IPC.md#implemented-debug-preview)

```kotlin
val install = ConnectorInstall(
    ComponentName("com.example.andhub_sms", "com.example.andhub_sms.ipc.SyntheticSmsService"),
    hostSignerSha256, // Compare with the trusted fixture build's published signing fingerprint.
)
val result = AndHubClient(context, install).connect()
when (result) {
    is ConnectorResult.Success -> result.value.use { connection ->
        val page = connection.listMessages(MessageQuery(0, 10_000, limit = 25))
        renderPageOrError(page)
    }
    is ConnectorResult.Failure -> renderConnectionError(result.error)
}
```

With Python 3.11 or later, run `python tool/pixel4_ipc_smoke.py --adb <path-to-adb> --serial <emulator-serial>` on a clean `Pixel_4` AVD. It installs the preview artifacts, runs the synthetic offline checks and removes the fixture packages during cleanup. The runner uses Flutter's software renderer for its owner UI interactions in this AVD. Add `--unavailable-host-only` to verify the disabled-host error and the unpaired control independently of the owner UI.

### Explicit resync sample

The Android fixture app has a **Resync sample messages** action. Each press closes the existing connection, negotiates a new one with the pinned connector and pages from the start of the fixture window. It caps the page traversal and reports a typed denial if the current grant no longer allows the read. There is no automatic retry or background observer in the sample. When integrating cursors directly, discard an invalid cursor and let the caller explicitly request a fresh read. A cursor is a continuation for one bounded policy and query snapshot. It should not serve as a durable sync checkpoint. [Android client resync decision](../decisions/ADR-013-ANDROID-CLIENT-RESYNC.md)

To run the recovery check, add `--resync-only` to the IPC smoke runner. It checks that a live cursor works, connector process death breaks the binding, the old cursor fails on the new connection, and a fresh resync succeeds. It also checks persistence across a same-signer sample upgrade and denial after owner pause or revocation. [Phase 10 rehearsal](../phases/PHASE_10.md#local-rehearsal)

## Proposed release SDK

The MVP SDK is a small Kotlin Android library over the [versioned bound service](ANDROID_IPC.md). It has no standalone SMS permissions, network dependency or background job. SiraYe, expense managers and other business apps call it directly. The final Maven coordinates, supported install channels and signing fingerprints are a Phase 4/9 deliverable. The Kotlin examples here show the proposed API shape.

```kotlin
connector.withConnection {
    val access = getAccess().getOrThrow()
    check("messages:read" in access.scopes)
    val page = listMessages(
        MessageQuery(
            from = Instant.parse("2026-11-01T00:00:00Z"),
            until = Instant.parse("2026-11-08T00:00:00Z"),
            direction = Direction.INCOMING,
            fields = setOf(MessageField.TIMESTAMP, MessageField.SENDER, MessageField.BODY),
            limit = 25
        )
    ).getOrThrow()
    saveAuthorizedBatch(page.items, page.nextCursor)
}
```

## Responsibilities

| Concern | SDK behavior |
| --- | --- |
| Version and install | Check expected connector package and signer. Return available ABI and capabilities; provide a documented route to the owner app for onboarding. |
| Typed models | Suspend functions, immutable value objects, nullable omitted payload fields and sealed typed errors with future-safe unknown values. |
| Policy | All authorization and redaction occur on the phone server. Capability and access discovery are advisory. No SDK fallback to native inbox permissions. |
| Time and I/O | Authenticated bounded requests and coroutine cancellation off the UI thread. Configurable, capped deadlines. Explicit disposal or a scoped connection. |
| Pagination | Page summaries and opaque cursors. Expose cap and expiry; never silently drain history into memory or keep a message cache. |
| Recovery | Classify unreachable, unauthorized, throttled and unknown outcome separately. No default write retry. A status decoder retains the stable ID and key on ambiguous send. |
| Telemetry | Disabled and absent by default. Debug strings and public errors omit message text, recipient, query and credential. |
| Documentation | Include installation signatures, enrollment steps, isolated fixture app and a version support table. Verify source/release artifact provenance before publishing. |

When a previously listed message or conversation returns `NOT_FOUND`, a client may refresh its authorized page once. Locators may expire on policy change or process death, and inaccessible rows keep the same error. The sample client must survive revocation after a page is fetched, preserve paired installation identity for its own dedupe, and handle no allowed data as a valid outcome. A client that persists authorized data owns its separate privacy, retention and deletion policy.

## Additional wrappers

- **Flutter candidate (P10-02).** A small Android plugin would call the Kotlin client, translate typed DTOs and expose Dart futures. On iOS it would return `UNSUPPORTED_PLATFORM`. Its Pigeon contract stays independent of the owner-management API. Validate the wrapper only when a partner needs it and the channel ABI is qualified.
- **React Native P2.** Provide a thin native module only after demonstrated partner demand. Avoid a JS local-server implementation, generic intent payloads, or copies to runtime logs and storage.
- **REST P1/P2 by transport.** The [OpenAPI contract](contracts/openapi.json) is language-independent. Use the target platform's secret storage, preserve caller-selected timeouts and handle certificate failures explicitly. Publish verified examples before generation across languages. A generated HTTP SDK must omit response and Authorization logging.
- **MCP P1 preview.** Use the host's supported protocol and the [tool catalog](MCP_SPECIFICATION.md). A local stdio bridge is an optional separate customer-controlled package for supported desktop hosts. No runtime is bundled with the Android app for this connector.
- **Android AppFunctions research.** This is a privileged system-assistant channel with an evolving preview and its own admission gates. Ordinary B2B clients continue to use Binder and exercise the same grants.

