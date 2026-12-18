# Phase 4 · Native integration

| Area | Plan |
| --- | --- |
| Objective | Deliver offline developer integration with stable Android identity. |
| Dependencies | Phase 0 Binder evidence and Phase 3 pairing and authorized read. |
| Tasks | P4-01 public AIDL and SDK, P4-02 synthetic expense sample and docs. See the [task register](../development/IMPLEMENTATION_TASKS.md) for task-level dependencies and acceptance. |
| Deliverables | Versioned IPC, SDK, two independent APKs and offline integration quickstart. |
| Testing and acceptance | Check signer/package/UID, package visibility, build upgrade, Binder death, transaction caps, denied sender and revoke. Flutter engine can be absent. |
| Risk | Package change, shared UID, unavailable service, Binder size and privilege mismatches. |
| Estimated complexity | Medium |
| Completion gate | A separate authorized app reads a restricted projection offline. Unauthorized and revoked callers fail. |

Record task evidence and the next eligible slice in [project status](../../PROJECT_STATUS.md).

## Synthetic emulator slice

The debug host exposes Android IPC v1.0 to the expense and reconciliation fixture packages after owner enrollment. The two clients use the Kotlin SDK and have separate signing identities. The service projects only the authorized synthetic history. Release IPC, managed-profile acceptance, real-inbox access and carrier dispatch have separate validation gates. [Android IPC](../integration/ANDROID_IPC.md) · [SDK quickstart](../integration/CLIENT_SDK.md#run-the-phase-4-preview)

On a Samsung Galaxy S20 FE running Android 13/API 33, the independently signed clients passed in the owner profile. Both failed before enrollment. After pairing with airplane mode on and Wi-Fi off, both received their scoped synthetic metadata and the host reported the Flutter engine absent. Pagination, concurrency, excluded scope, request cap, service death and reconnect passed. Expenses retained its grant after a same-signer update, then its existing connection failed after revocation while Reconciliation retained access. Managed-profile IPC remains unverified at runtime. [Physical evidence](../../PROJECT_STATUS.md#physical-acceptance-restart--16-december-2026)
