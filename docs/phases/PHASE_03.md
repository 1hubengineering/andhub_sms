# Phase 3 · Access control

| Area | Plan |
| --- | --- |
| Objective | Enforce owner grants and independent approval checks. |
| Dependencies | Phase 1 state, Phase 2 read capability. Optional action work needs native send port. |
| Tasks | P3-01 principal/scopes and audit, P3-02 local pairing and stop, P3-03 approval and durable execution. See the [task register](../development/IMPLEMENTATION_TASKS.md) for task-level dependencies and acceptance. |
| Deliverables | Shared policy authority, local owner pairing UI, protected defaults, draft/action ledger. |
| Testing and acceptance | Test wrong caller, protected classes, time/field limits, revocation, policy races, process loss and byte-identical execution binding. |
| Risk | Confused deputy, ambiguous grant precedence, policy-time races, repeated send. |
| Estimated complexity | Large |
| Completion gate | Audit and denial tests pass with one authenticator and policy across staged use cases. Action gate remains independent. |

Record task evidence and the next eligible slice in [project status](../../PROJECT_STATUS.md).

## Synthetic access-control slice

- Open **Sample app access** from the owner home screen. Pair Expenses or Reconciliation with either preset. **Metadata** permits list and exact read of eligible sample rows from the assigned sender and projects timestamps and direction. **Transactions** adds the synthetic transaction allowlist. Protected and unclassified rows are withheld for both presets. A fresh install starts paused.
- **Check access** supplies fixed native fixture identity for the selected fictional client, passes through the Kotlin policy and projects the result as a count for the owner. Caller package, signer, Android user and pairing generation take part in the native decision. Real Binder identity verification and app pairing belong to Phase 4.
- Each pairing expires after 30 minutes. Rotation replaces its generation and preserves its expiry. Revocation removes that pairing. Pause blocks both clients until the owner resumes. Policy changes advance a revision used to reject previous handles. Reads recheck current scope and device availability before returning. [Authorization](../security/AUTHORIZATION.md) · [Android KeyguardManager](https://developer.android.com/reference/android/app/KeyguardManager) · [Android PowerManager](https://developer.android.com/reference/android/os/PowerManager)
- The two persisted grants and global switch use local Preferences DataStore. The owner can see the five most recent redacted outcomes from a 64-entry process-local audit. The fixture data, proof labels and results stay in the development build. [ADR 008](../decisions/ADR-008-SYNTHETIC-PAIRING.md)
- P3-03 depends on the deferred Android send port and carrier/SIM validation in P2-03. The action ledger and dispatch remain deferred. The owner build uses synthetic reads throughout this slice.
