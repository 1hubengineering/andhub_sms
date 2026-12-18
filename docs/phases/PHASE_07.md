# Phase 7 · Owner experience

The owner-authorized implementation covers P7-01 and the local portion of P7-03. It uses the existing Android synthetic grants and read-only debug REST/MCP preview on the Pixel 4 AVD. P7-02 requires the native draft approval and durable send journal from P3-03. LAN, real-device checks and external host certification remain deferred. [Management screen specification](../product/UX_SPECIFICATION.md#android-management-preview)

| Area | Plan |
| --- | --- |
| Objective | Complete accessible local workflows and copy. |
| Dependencies | Minimal owner grant UX from Phase 3 and an end-to-end Phase 4 path. Optional features tested independently. |
| Tasks | P7-01 core UI, P7-02 send review/history, P7-03 explorers and localization readiness. See the [task register](../development/IMPLEMENTATION_TASKS.md) for task-level dependencies and acceptance. |
| Deliverables | Onboarding, permission flow, settings, access dashboard, security history, diagnostics, connection guides and owner review. |
| Testing and acceptance | Walk through denied permissions, off/active connections, grant edits and emergency pause; test large text, TalkBack and pseudo-locales. Review immutable displayed payload. |
| Risk | Power-user settings can obscure meaning; present summaries and progressive controls. |
| Estimated complexity | Large |
| Completion gate | A user can pair, restrict and revoke without developer tooling. Optional UI exposes only verified capabilities. |

Record task evidence and the next eligible slice in [project status](../../PROJECT_STATUS.md).

Run the owner journey with the Android x86_64 debug APK. The runner checks the AVD identity, uses a clean install with airplane mode and Wi-Fi off, and restores emulator settings at exit.

```powershell
uv run --python 3.13 python -u tool/pixel4_management_smoke.py --adb D:/Android/Sdk/platform-tools/adb.exe --serial emulator-5554 --apk build/app/outputs/flutter-apk/app-debug.apk
```

Use `--preview-only` to repeat the localhost connection, emergency controls and large system text checks from a clean install after running the management and explorer portion.
