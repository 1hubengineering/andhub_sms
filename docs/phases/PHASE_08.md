# Phase 8 · Security and performance

The current acceptance run covers the synthetic Android preview on the Pixel 4 AVD. P8-01 covers the private owner interface, signed Android clients and debug-only localhost adapters. P8-02 records debug emulator measurements separately from physical release budgets. LAN and real-device trials are deferred. P8-03 needs the native approval and send journal. P8-04 needs certification of an external host and an authorized deployment profile. [Project status](../../PROJECT_STATUS.md#phase-8-evidence)

| Area | Plan |
| --- | --- |
| Objective | Verify each proposed release slice under realistic conditions. |
| Dependencies | Candidate builds and [threat model](../security/THREAT_MODEL.md). Optional transports/sends supply their own evidence. |
| Tasks | P8-01 security and privacy, P8-02 resource budgets, P8-03 native send release gate, P8-04 external host release gate. See the [task register](../development/IMPLEMENTATION_TASKS.md) for task-level dependencies and acceptance. |
| Deliverables | Sanitized vulnerability triage, budget evidence, supported device/host list and regression coverage. |
| Testing and acceptance | Cover denial and races, backup and upgrade, process kill, low-memory mode, long idle, TLS trust and test-only carrier cases as applicable. |
| Risk | False confidence from emulator-only runs or warm samples; preserve hardware data and failure counts. |
| Estimated complexity | Large |
| Completion gate | Block affected surfaces for material security risks or unmet budgets. Owner approves any changed scope with evidence. |

Record task evidence and the next eligible slice in [project status](../../PROJECT_STATUS.md).

The benchmark uses the existing metadata fixture. It measures cold Android `TotalTime`, process PSS, short idle CPU, local REST and MCP calls, and admission under one, two and four callers. It reports the APK digest and counts without saving credentials or payloads. Attach the test host through a loopback-only ADB forward. Use `--security` on the hardened APK to verify the secure window, fixture credential handling and expiry. The expiry check waits for the existing three-minute lease.

```powershell
uv run --with jsonschema==4.25.1 --python 3.13 python -u tool/pixel4_hardening_benchmark.py --adb D:/Android/Sdk/platform-tools/adb.exe --serial emulator-5554 --apk build/app/outputs/flutter-apk/app-debug.apk --security
```

Use `--starts 0 --requests 0 --idle 20` for a shorter idle and admission comparison. The results cover a debug preview with an ADB hop and an in-memory fixture. The release targets require the physical and provider workloads in the [benchmark procedure](../development/BENCHMARKING.md).
