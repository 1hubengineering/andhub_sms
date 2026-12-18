# Phase 2 · SMS core

| Area | Plan |
| --- | --- |
| Objective | Provide bounded authorized-data inputs and independent Android telephony ports. |
| Dependencies | Phase 1 composition and passed device/read gates. Optional send uses its distinct carrier feasibility gate. |
| Tasks | P2-01 normalization and identity, P2-02 projected reads, P2-03 isolated send platform port. See the [task register](../development/IMPLEMENTATION_TASKS.md) for task-level dependencies and acceptance. |
| Deliverables | Synthetic fixture corpus, query inputs and outputs, SIM routing/callback model and errors. |
| Testing and acceptance | Exercise nulls, OEM variation, deletions, large inbox, tie ordering, bounded sparse searches, and SIM replacement. Send integration uses approved test SIMs only. |
| Risk | Provider query hints may be ignored; broad scans and wrong-SIM defaults are unsafe. |
| Estimated complexity | Large |
| Completion gate | Bounded reads pass representative device tests. Send port stays gated even after local tests. |

Record task evidence and the next eligible slice in [project status](../../PROJECT_STATUS.md).

## Synthetic implementation

- `:core` defines the read models, `SmsRows` source boundary, bounded query engine, and in-memory synthetic source. The existing Flutter owner demo reaches that engine through the Phase 1 Pigeon call. It shows the count of three eligible fixtures from a four-row source.
- `:platform` provides exact E.164 normalization using pinned libphonenumber 9.0.45 and region `ET`. Short codes and alphanumeric senders keep their own namespaces. Case and lookalike characters in sender IDs stay distinct. [libphonenumber release](https://github.com/google/libphonenumber/releases/tag/v9.0.45)
- The query engine intersects sender, direction, date, SIM and field scope, then checks row eligibility before search or projection. Pages seek by descending timestamp and source key, read at most 256 source rows, and return at most 50 items under a conservative 64 KiB result estimate. A sparse scan can return an empty page with a continuation. Search validates a normalized literal of 2–128 code points and uses NFC plus root-locale lowercase in this synthetic slice. Public search still needs multilingual case-folding conformance tests.
- Random cursor handles expire in 15 minutes and bind the principal, grant revision, effective query and operation. Exact reads use a bounded per-principal locator, reread by source key and verify the UUIDv8 identity and current grant. Conversation handles also bind the normalized peer and opaque subscription. The demo uses a per-process synthetic identity key. On a future Android provider, identical row reuse and stability of any source discriminator remain to be proven. [UUID specification](https://www.rfc-editor.org/rfc/rfc9562.html) · [Authorization](../security/AUTHORIZATION.md)
- The send model checks explicit SIM references and generation, and reduces synthetic multipart callbacks. Missing or conflicting evidence becomes `OUTCOME_UNKNOWN`. The app build exposes neither a radio port nor a send operation. P2-03 Android routing, callbacks and carrier dispatch stay gated on the deferred real-device trial.

The local suite verifies timestamp ties, scoped projection and search, revocation during reads, 100,000 synthetic rows, expired and cross-client handles, overlap replay, deletions, and fixture row reuse. A future permission-gated provider implementation must prove real projection, cancellation, row identity and scan behavior on the supported installer and device tiers. [Phase 0 provider evidence](../research/P0-04_PROVIDER_EMULATOR.md)
