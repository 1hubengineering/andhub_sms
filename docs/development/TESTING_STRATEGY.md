# Testing strategy

| Layer | Coverage and evidence |
| --- | --- |
| Kotlin unit/property | Policy intersection, token/caller identity, epoch/cursor binding, quotas, UTC bounds, phone formats, suppressions, state transitions and replay. Inject clock and provider behavior. |
| Flutter unit/widget | Permission flow, active states, grant editing, exact action review, diagnostics, TalkBack semantics and localization. Mock private Pigeon-facing service only. |
| Instrumentation | User denial/revocation, snapshot visibility, Android provider projections, cursor cancellation, process/permission death, compatible migrations and backup exclusion. |
| Two-APK integration | Independent signatures, allowed and denied Binder calls, UID ambiguity, payload caps, kill/rebind, package replacement and owner pause, including airplane mode. |
| REST/MCP contracts | Lint OpenAPI/JSON schemas and validate fixtures. Check strict validation, same projection/denials as Binder, version mismatch, invalid origin/auth, rate limits and a supported client. |
| Action changes | Run concurrency, crash-before/after side effect, old epoch, expiry, idempotent retry and multipart/timeout simulations. Real carrier tests use owner-approved test SIMs, never CI or customer data. |
| Release validation | Clean channel install and update, minimum/latest targets, retail OEMs, low-memory, restored settings, screen/lock behavior, dual SIM and signed/minified build. |

Synthetic fixtures include 0, 100, 10k and 100k inbox rows, mixed scripts and lengths, identical timestamps, missing fields, delayed arrival, sender confusables, exact financial templates and near-miss authentication messages. Test attempted prompt instructions embedded as ordinary text. Assertions for suppression cover counts, pages, search snippets, errors, logs and cached data. Capture counts and digests only where synthetic or non-sensitive.

A release gate requires representative lab data and signed/minified test output. Record caps and failure counts for performance checks. Use [benchmark methodology](BENCHMARKING.md), [threat model](../security/THREAT_MODEL.md) and [Phase 8](../phases/PHASE_08.md) for ownership.
