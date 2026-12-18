# Data model

Query documented SMS provider columns for completed inbox/sent records. Handle malformed dates, missing subscriptions, deleted rows, nulls and OEM differences. Public projections use UTC, explicit direction, opaque identifiers and field-level grants. Order by timestamp with provider tie breaker. Derive conversation scope under the active grant. MMS, RCS, deleted SMS, app-private messaging inboxes and a durable inbox mirror are outside the first release. [Android SMS columns](https://developer.android.com/reference/android/provider/Telephony.TextBasedSmsColumns)

| Identity | Proposed representation |
| --- | --- |
| Message | Keyed installation pseudonym over canonical provider identity and a stable discriminator. Prove insertion/reuse/restore behavior under P2-01. Detail lookups use a bounded locator, then reauthorize the row. Stale locators require an authorized new list. |
| Sender/peer | Distinct namespaces for E.164, regional short code, exact alphanumeric sender, and unresolved address. Preserve confusables as distinct. Never infer brand identity from a sender name. |
| Conversation | Derived from a normalized peer and defined SIM visibility. Apply the same projection as a message list. |
| Client, draft, action | Random installation-local opaque identity, with native enforcement of principal, method and action bindings. |
| SIM | Opaque app-level reference to a revalidated selected route. Keep IMSI, IMEI, ICCID and raw subscription IDs private. |

Use domain-separated HMAC-SHA-256 over canonical typed keys and encode provider-derived identifiers as UUIDv8. Use random UUIDs for persisted action and client records. Provider-derived identities are installation-local and may change after provider restore or rebuild. They never confer access. Store exact normalized allowed sender keys in owner grants. Resolve previously listed messages and conversations through a bounded in-memory locator cache populated after authorization, with caller/policy binding and a short TTL. Re-read the row and rederive its ID before release. A miss uses the same error as an undisclosed resource, and the caller can list again. P2-01 tests normalization against confusable senders, provider row reuse, cache limits and freshness before freezing details. [RFC 9562](https://www.rfc-editor.org/rfc/rfc9562.html) · [REST contract](../integration/API_SPECIFICATION.md)

Use a pinned libphonenumber candidate and region `ET` for telephone numbers in a known Ethiopian context. Accept valid `+251`, domestic trunk and international prefix forms using maintained metadata. Preserve raw presentation for the owner. A prefix has no authority as proof of carrier, provider or ownership. Keep short codes distinct and non-sendable in the first send surface. [libphonenumber](https://github.com/google/libphonenumber) · [ITU numbering plans](https://www.itu.int/ITU-T/inr/nnp/) · [ECA numbering services](https://www.eca.et/services/)

| Store | Records and rules |
| --- | --- |
| Room | Clients, grant/version, group membership, credential verifier, draft/action/send attempt and idempotency, redacted audit. Enforce unique caller/operation/key constraints. Coordinate policy revisions and relevant actions at the same authority. |
| DataStore | Small non-secret owner preferences. Room grants stay authoritative and network sessions require the applicable explicit restart. |
| Android Keystore | Separate-purpose keys for local verifiers, authenticated cursor sealing and encrypted sensitive fields. Version keys and fail closed on loss. |
| Memory | Bounded page/scope working sets and session state. Process death drops sessions and temporary data. |

Keep only time-limited draft data and operational metadata required for audit, deduplication and recovery. Restore/migration failure disables exposure until local recovery. Add Room migration tests before schema changes. [Data privacy and backup](../security/DATA_PRIVACY.md)

Phase 1 persists a single synthetic-demo preference in a versioned DataStore under Android's `noBackupFilesDir`. It defaults to paused. The migration test uses a manufactured version 1 file, and unrecognized versions fail closed. The Android Keystore availability probe loads the provider. Purpose-specific keys and the Room schema enter with the operations that need them. [Foundation phase](../phases/PHASE_01.md)

Phase 2 verifies the synthetic model with half-open UTC windows, bounded seek reads, a source incarnation for row-reuse tests, and process-local UUIDv8 identities. The classifier input in the demo is fixture eligibility. An Android provider source, persistent identity key and production sensitive-content policy each need their own evidence. [SMS core phase](../phases/PHASE_02.md)
