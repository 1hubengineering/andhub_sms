# Phase 5 · HTTP

| Area | Plan |
| --- | --- |
| Objective | Offer stable REST over a separately approved session. |
| Dependencies | Phase 0 server gate and Phase 4 core parity. Protected LAN needs additional security review and per-version lifecycle evidence. |
| Tasks | P5-01 bounded loopback lifecycle, P5-02 REST contracts and parity, P5-03 optional protected LAN. See the [task register](../development/IMPLEMENTATION_TASKS.md) for task-level dependencies and acceptance. |
| Deliverables | Reviewed OpenAPI, fixture examples, listener status and bounded loopback preview; separate LAN results. |
| Testing and acceptance | Validate schemas, lifecycle, restart, origin/address binding, limits, permission/revocation, and signed release/minified tests. LAN requires verified TLS and trusted peer tests. |
| Risk | Accidental reachability, incompatible Android server engine and OEM lifecycle. |
| Estimated complexity | Large |
| Completion gate | No off-device cleartext exposure. Loopback is eligible only after schema, policy, lifecycle and budget tests. LAN repeats hardening before enablement. |

Record task evidence and the next eligible slice in [project status](../../PROJECT_STATUS.md).

## Owner-authorized debug slice

The foreground debug preview uses the shared synthetic read policy for status, current client, permission and access discovery, metadata pages and exact detail. The owner issues a temporary credential for one simulated grant. The Android listener binds to literal IPv4 loopback and uses a narrow bounded HTTP/1.1 adapter with no added runtime dependencies. The release and profile source sets exclude the listener. [ADR 010](../decisions/ADR-010-SYNTHETIC-HTTP-LOOPBACK.md) · [Client quickstart](../integration/API_SPECIFICATION.md#android-debug-preview)

Run `python tool/pixel4_http_smoke.py --adb <adb> --serial <Pixel_4 serial> --apk <debug APK>` on the Windows Android lab workstation. It guards the named AVD, checks the host-side forward, exercises the synthetic scope and lifecycle, checks direct connection refusal on Android non-loopback addresses, and cleans up the forward and fixture install. Protected LAN, peer identity, live inbox access and release budget qualification remain separate gates.
