# Phase 10 · Optional extensions

| Area | Plan |
| --- | --- |
| Objective | Evaluate optional integration and platform needs without destabilizing the baseline. |
| Dependencies | Stable native MVP and experiment-specific owners, approvals and test resources. |
| Tasks | P10-01 owner bridge, P10-02 SDK/event demand, P10-03 iOS and AppFunctions, P10-04 anonymous and unattended research. See the [task register](../development/IMPLEMENTATION_TASKS.md) for task-level dependencies and acceptance. |
| Deliverables | One experiment/evidence row and ADR per candidate. Optional SDK or endpoint proposal includes threat and maintenance impact. |
| Testing and acceptance | Use separate fixtures and prove terminal failure modes, trust deployment, preview eligibility and upgrade behavior. |
| Risk | Cross-jurisdiction transfer, new permissions and long-running service complexity. |
| Estimated complexity | Variable |
| Completion gate | Land an extension only with measurable user need, evidence, applicable legal/policy decision and its own scoped release gate. |

Record task evidence and the next eligible slice in [project status](../../PROJECT_STATUS.md).

## Local rehearsal

The Phase 10 evaluation uses the debug fixture build on the Android API 37 `Pixel_4` AVD. P9-02's channel candidate and P9-03's publication gates stay open. A local pass records feasibility of the tested behavior.

| Task | Local slice | Gate to resume |
| --- | --- | --- |
| P10-01 | Desktop Inspector calls Android Streamable HTTP through an explicit localhost ADB forward. Check owner stop, restart and stale credential rejection. | Select the host, link and operator. Run peer TLS, issuer, audience, role and outbound-device loss checks. [ADR 012](../decisions/ADR-012-OWNER-BRIDGE-CANDIDATE.md) |
| P10-02 | Signed Android client demonstrates explicit pull and resync, including service death, stale cursor, sample upgrade and grant changes. | Identify a partner wrapper or event use case, qualify the channel ABI, and test the selected wrapper's typed contract and lifecycle. [ADR 013](../decisions/ADR-013-ANDROID-CLIENT-RESYNC.md) |
| P10-03 | Inspect Android AppFunctions support and the current fixture registration on the emulator. Review Apple's available workflows and regional restrictions. | Obtain an approved AppFunctions caller or preview account for the Android workflow, or supported Xcode/iPhone and an import or compose test fixture for iOS. [ADR 014](../decisions/ADR-014-PLATFORM-EXTENSION-CANDIDATES.md) |
| P10-04 | Verify the current localhost UI and wire denials for requests without valid authentication, and that draft/send operations are unavailable. | Resolve OWN-03 for an exact anonymous scope. Keep unattended dispatch behind a separate native approval and channel policy gate. [ADR 015](../decisions/ADR-015-ANONYMOUS-AND-UNATTENDED-CANDIDATES.md) |

From the repository root on Windows, use `tool/build_pixel4_ipc.ps1 -ArtifactDirectory build/phase10-local/ipc`. It builds the debug host, independent signed clients and same-signer Expenses update. On a clean `Pixel_4` emulator, run these commands sequentially using the actual emulator serial and SDK paths.

```powershell
python tool/pixel4_ipc_smoke.py --adb <adb> --serial <emulator-serial> --apks build/phase10-local/ipc --resync-only
python tool/pixel4_mcp_smoke.py --adb <adb> --serial <emulator-serial> --apk build/phase10-local/ipc/host.apk --inspector <inspector-cli-entry> --phase10-local
```

The MCP runner uses the pinned Inspector CLI 2.19.0 and `jsonschema` in its test environment. Both runners restore the previous guest settings, uninstall their fixture apps and remove any forward they created. [Phase 10 evidence](../../PROJECT_STATUS.md#phase-10-evidence)
