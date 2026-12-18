# ADR 008 · Local state for synthetic pairing

**Status** — Proposed for the Phase 3 emulator slice · **Date** — 16 December 2026 · **Review** — Android and security maintainers

Keep the fictional clients and their scope definitions in code. Store only a pairing generation, preset and time window for each of the two fixed slots, plus the global access switch and policy revision. Use a separate versioned Preferences DataStore file under `noBackupFilesDir`. DataStore serializes updates to the switch and both grants. Default a new file to paused and treat corrupt or unsupported state as unavailable. The Phase 1 demo preference retains its own file and schema. [DataStore](https://developer.android.com/topic/libraries/architecture/datastore) · [Phase 1 evidence](../../PROJECT_STATUS.md#phase-1-evidence)

Keep a capped, process-local audit of operation outcomes for this slice. Pairing simulation passes a native fixture identity through the shared evaluator. It stores no authentication secrets or SMS data. Real package identity verification, persistent customer grants and a durable audit require their own Android adapter and storage review. The fallback for this preview is paused access. [Authentication](../security/AUTHENTICATION.md) · [ADR 004](ADR-004-ACCESS-POLICY.md)

Phase 7 exposes up to the existing 64 in-memory audit records on the private owner interface. Emergency revocation closes the debug preview, clears both pairing slots and sets pause with one DataStore revision. Repeating revocation on an already paused and empty store leaves the revision unchanged. [Owner experience](../product/UX_SPECIFICATION.md#android-management-preview)
