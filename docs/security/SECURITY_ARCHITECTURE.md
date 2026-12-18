# Security architecture

Status: proposed controls for implementation. Verify privileged Android behavior and transport assumptions in Phase 0. Distribution and legal approval are separate gates. See [trust boundaries](../diagrams/TRUST_BOUNDARIES.md), [threat model](THREAT_MODEL.md), and [compliance](REGULATORY_AND_PLATFORM_COMPLIANCE.md).

## Assets and authority

The device owner controls Android permission requests, service exposure, client registration, grants, approval and emergency stop through the private management interface. Android owns the SMS provider and radio permissions. The native service owns enforcement. Flutter renders settings and review over a private channel. Applications, bridges, AI tool arguments, telephony senders and message bodies are outside the management trust boundary.

| Boundary | Enforcement point | Default |
|---|---|---|
| Android grant and device capability | Native adapter checks the specific feature and handles runtime exceptions | No SMS access until owner requests it via onboarding or settings |
| Listener and lifecycle | Native service starts enabled surfaces for the permitted session and binds explicit interfaces | All external access off after installation |
| Caller identity | AIDL kernel identity or HTTP bearer. A bridge authenticates its consumers separately. | Reject unknown or expired credentials |
| Operation and row/field policy | One native evaluator and typed operation handlers for AIDL, REST and MCP | Require an explicit allow |
| Action confirmation | Owner UI and native action ledger recheck current policy at dispatch | Per-draft device approval for any enabled send |
| Data distribution | Filter and minimize before serialization. Preserve authorization at transport egress. | Disclose only by an enabled, authorized response path |

## Request and revocation boundaries

1. Create a bounded request context from the validated transport, current service/listener generation and verified principal. Reject invalid size, syntax and untrusted HTTP origin/host before expensive work. Public health is disabled by default. Protocol negotiation, if needed, returns no SMS, identity or permission state before authentication.
2. Resolve enabled capabilities and operating-system grants. Apply operation permission and sender/date/field scope. For reads, push restrictive predicates to the provider only where verified, then recheck at row level before serialization. Use allowlisted field mappings and conservative [sensitive content handling](DATA_PRIVACY.md).
3. Use explicit owner settings to enable draft and send. Record immutable draft binding, approval, idempotency and outcome in the native ledger. Check authorization at the commit-to-dispatch boundary. See [action approval](ACTION_APPROVAL.md).
4. Audit decisions with reason codes and local client labels. Bound work and log volume separately. Constrain body, rows, time, cursor, per-client usage and concurrent work. Apply a global cap independently of identity.
5. Revocation increments the affected version and invalidates cursors and outstanding approvals. Close affected network sessions and discard results pending egress. Cancel eligible work and refresh capability indicators. The emergency control disables all adapters immediately, invalidates credentials and unclaimed approvals, and stops the listener. Owner inspection remains available. An already invoked Android/carrier action and bytes already delivered are beyond recall.

## Operational controls

- Management activities, receivers and channels stay non-exported unless an Android entry point requires otherwise. Audit exported manifest entries and validate intent destinations. No untrusted inputs can mutate system settings or launch an OS permission prompt.
- Treat Android user/profile and the credential lock as part of installation scope. Keep credential, policy and draft storage in credential-protected space. Query credential lock before intake and result release or dispatch, and invalidate sessions when a locked state is observed. Detect device lock separately from display power. Validate platform lifecycle signals on physical devices and work profiles, since a general Android app lacks the privileged lock-state listener permission. Require explicit owner start for network exposure after process recreation, reboot or a credential-lock stop. An Android client may rebind through the normal bound-service entry point after unlock, subject to the current owner policy. [Android KeyguardManager](https://developer.android.com/reference/android/app/KeyguardManager#isDeviceLocked()), [Android Direct Boot](https://developer.android.com/privacy-and-security/direct-boot).
- A local TCP connection proves network location only. Prefer Binder on Android. For HTTP validate network binding, exact Host and accepted Origin independently, disable CORS, reject cookie authentication and untrusted forwarding headers, and require authentication on all permitted authenticated requests. LAN and remote deployment rules live in [networking](../architecture/NETWORKING.md). [MCP transport security](https://modelcontextprotocol.io/specification/2026-07-28/basic/transports/streamable-http).
- Send callbacks use explicitly targeted, immutable, unique pending intents to a private receiver. Use coherent one-action-per-draft state and per-segment checks. If vendor behavior prevents trustworthy callbacks, keep peer-facing send disabled on the affected path pending validation. [Android pending intent guidance](https://developer.android.com/privacy-and-security/risks/pending-intent), [Android SMS manager](https://developer.android.com/reference/android/telephony/SmsManager).
- Keep Gradle dependency verification, reviewed lockfile changes, protected release signing and artifact attestations in the release gates. Scan packages and actions before release. Run CI with synthetic messages and redacted test output.

Protect against unrelated apps, network callers and accidental exposure under a supported OS and trusted application build. A compromised OS, installed accessibility malware acting as the device owner, malicious carrier/sender, lost control of the signing key, or a compromised downstream recipient can exceed these controls. Treat Keystore hardware capabilities and OEM access behavior as measured properties. [Android Keystore](https://developer.android.com/privacy-and-security/keystore).
