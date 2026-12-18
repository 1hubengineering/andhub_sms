# Coding standards

- Use Dart format/analyzer and Flutter lints. Keep widget state local where possible and use Riverpod for shared owner state. Use stable identifiers for owner flows and semantic labels for tests.
- Use Kotlin official formatting with a pinned formatter and a pragmatic Detekt ruleset. Prefer immutable values, sealed results and structured coroutines. Inject clock, IDs, platform providers and dispatchers where they make behavior testable.
- Write domain invariants in the core, platform adaptation in dedicated modules and UI-only concerns in Flutter. Avoid transport-specific authorization or duplicated decisions. Capture Binder identity before suspending; structure scoped cancellation and bounded I/O.
- Reject unrecognized or oversized wire input. Prefer constrained, documented payloads. Keep stable machine error codes separate from localized UI copy and protected server details.
- Write explicit SQL/provider projections and parameterized selections. Release Android cursors and buffers promptly. Treat missing capability or storage errors as denied rather than broadening access.
- Use purpose-separated vetted crypto primitives through platform APIs. Do not persist plaintext credentials or put private SMS data in assertions, logs, stack traces or fixtures.
- Treat ABI, wire schemas, DB migrations and policy defaults as versioned behavior. Record public changes, compatibility expectations and affected tests.
- Pin ranges/locks and provenance as appropriate in build tools. Avoid unreviewed dynamic Maven versions, dependency sprawl and secret-bearing development commands.

Properties of the grant engine, sensitive-content floor, and idempotency need explicit negative coverage. See [testing](TESTING_STRATEGY.md) and [agent guide](../../AGENTS.md).
