# P8 · Pixel 4 hardening evidence

16 December 2026 · Pixel 4 AVD, Android API 37 x86_64, 4 KiB guest pages, 3,072 MiB guest RAM and four virtual cores. The Windows workstation used ADB installs and Flutter software rendering. App and client data were synthetic. The device was in airplane mode with Wi-Fi off for the workload. The host forward was verified as loopback-only.

| Debug artifact | SHA-256 |
| --- | --- |
| Phase 7 comparison | `2ac7e34fed91eae16f31732f2802686b3f197c7b0c372bec5d4136a5b3b7a7af` |
| Hardened owner APK | `0757d2a85bf6a12012c1c3c71a5ad3220cca47090ddfe300a66156d4d55880b2` |

## Security and privacy

| Boundary | Result |
| --- | --- |
| Credential display | The hardened owner Activity reported the secure window flag with the preview running. The protection starts before the credential is returned to Flutter and stays through the last frame of that Activity. The fixture bearer was absent from the sampled Android process log and the app's synthetic grant file under `no_backup`. Android secure windows limit ordinary capture and display output. [Android secure activities](https://developer.android.com/security/fraud-prevention/activities#FLAG_SECURE) |
| Backup and store validation | The guard inspected merged debug and release manifests, disabled backup, disabled legacy full backup and exclusion rules for both cloud backup and device transfer. Store tests rejected a partial installation binding without treating it as simulated access or rewriting the corrupt state. An OEM transfer and restore remains a separate acceptance test. [Android Auto Backup](https://developer.android.com/identity/data/autobackup) |
| Lease lifecycle | The test left the unlocked foreground listener idle through its three-minute lease, observed closure, started a new lease, rejected the old credential, and confirmed screen-off and process stop never reopened the socket automatically. Separate 12-second idle samples recorded 33 voluntary context switches for the Phase 7 accept thread and zero for the hardened thread. |
| Adapter regressions | `P4_PIXEL_4_PASS` covered independent signatures, headless binding, unknown and shared identity denial, request bounds, grant changes, signed upgrade and reconnect. `P6_PIXEL_4_PASS` covered schema and REST parity, two scopes, offline Android localhost access, non-loopback refusal, lifecycle and shared budget. MCP Inspector CLI 2.19.0 listed and invoked the fixture tools, rejected an invalid credential and reconnected. |
| Known advisories | OSV batched exact-version queries returned no matches for 58 Maven application runtime lock entries and 47 hosted Pub lock entries. This scope covers those identifiers as cataloged by OSV. Flutter engine binaries, Android system code, the full build toolchain, transitive Inspector dependencies and a release SBOM remain outside this run. [OSV batch query](https://google.github.io/osv.dev/post-v1-querybatch/) |

## Performance measurements

| Debug workload | Result | Scope |
| --- | --- | --- |
| Process-cold owner startup | p50 2,784 ms, p95 2,912 ms, 30/30 returned Android `TotalTime` | Existing synthetic pairing. Activity launch timing, without a fully drawn dashboard marker. This exceeds the numeric 2.5 s physical-tier target in the debug observation. |
| Hardened owner UI idle, preview stopped | 301.21 MiB PSS, 0.0% of one core over 20.07 s | Software-rendered foreground debug UI. |
| Hardened owner UI idle, preview running | 304.19 MiB PSS, 0.0% of one core over 20.08 s | Same owner preview screen and local lease. This exceeds the numeric 180 MiB UI and serving target in the debug observation. |
| Phase 7 comparison, preview stopped / running | 310.29 / 310.92 MiB PSS. Running CPU 0.1% of one core over 20.15 s | Single samples. These observations do not establish a memory improvement or battery delta. |
| Bounded REST list | p50 29.05 ms, p95 34.29 ms, 100/100 | Two permitted messages, warm client via ADB. |
| Bounded MCP list | p50 30.08 ms, p95 33.18 ms, 100/100 | Same projection through JSON-RPC. Both returned the same 237-byte normalized JSON result. |
| REST admission with 1 / 2 / 4 worker clients | 4/4, 8/8 and 6/16 calls returned success | The first Phase 7 comparison matched. Its repeat returned 5/16 with four clients. The two-worker limit sheds requests under the four-client workload. Four-caller capacity remains open. |
| Native-only debug IPC PSS | 31,179 KiB (30.45 MiB) | One snapshot after the first signed Expenses client read with the Flutter engine absent. The same SDK run returned all four parallel pages. |
| Debug package size | 93.21 MiB | Compressed x86_64 debug APK. The 35 MiB target applies to a distributed single-ABI release APK. |
| Unsigned x86_64 release split | 18.56 MiB | R8 output with debug-only adapters excluded. Size and format are packaging evidence. Runtime and publication require separate gates. |

The app serves a two-item synthetic result through the authorized metadata preset. Establishing physical latency, memory, reliability and battery budgets requires system-provider workloads, the lowest supported physical tier, large synthetic provider corpora, long idle runs and a supported channel. Each release surface also needs its transport and host checks. [Benchmark procedure](../development/BENCHMARKING.md) · [Performance targets](../architecture/PERFORMANCE_STRATEGY.md)

## Release packaging

The first `assembleRelease -Ptarget-platform=android-x64` artifact contained ARM DataStore libraries alongside the x86_64 Flutter engine and app. The ABI guard rejected it because the ARM entries lack matching Flutter binaries. Adding `-Psplit-per-abi=true` produced one complete x86_64 archive. The guard verified its ABI layout. `zipalign -c -P 16 4` passed, and all load segments of its three native libraries were aligned to at least 16 KiB. The packaged manifest requested only the signature-protected receiver permission. `apksigner` confirmed the artifact is unsigned. Booting on a 16 KiB device, ARM artifacts and channel signing remain open. [Flutter APK splits](https://docs.flutter.dev/deployment/android#build-an-apk) · [Android 16 KiB checks](https://developer.android.com/guide/practices/page-sizes)

Unsigned output `build/app/outputs/apk/release/app-x86_64-release-unsigned.apk` · SHA-256 `2ebfae67e65ec1bab533eaf9cb6d3e807dbd08c3353c007824bdfe2faff745e0`.
