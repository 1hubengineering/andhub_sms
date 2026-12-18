# P0-07 · Pixel 4 emulator diagnostics

15 December 2026 · Pixel 4 AVD (`Pixel_4`), Android API 37, x86_64. Separate synthetic fixtures ran through ADB. These diagnostics identify relative costs and catch major regressions. They do not qualify the physical-device targets in the [benchmark guide](../development/BENCHMARKING.md).

| Measurement | Workload and sample | Result |
| --- | --- | --- |
| Process-cold Flutter owner start | 30 `am force-stop` and `am start -W` cycles on the P0-03 debug fixture. Android `TotalTime` measures initial activity display. | p50 1,985 ms, p95 2,281 ms. |
| Owner UI and headless Binder footprint | One `dumpsys meminfo` `TOTAL PSS` reading per P0-03 mode. Fresh native host after caller rebind, with Flutter absent. | Owner UI 257,989 kB. Fresh headless bind 28,222 kB. |
| Bounded Android provider read | Two runs of 12 timed queries against the same small injected fixture and an exact match scope. The second run shared the workstation with the offline transport rebuild. | First run median 40 ms, maximum 133 ms. Rerun median 127 ms, maximum 476 ms. A separate 100,000-row in-memory dataset validated paging behavior. |
| Standalone transport package | Signed minified P0-05 Ktor plus Kotlin MCP lab. APK size, not installed size or production package delta. | 981,034 bytes. |
| Transport PSS | One `dumpsys meminfo` reading per P0-05 mode. | 15,911 kB with only the native lab activity, 23,228 kB while serving after activity close. |
| Local HTTP round trip | Through ADB to an already-running HTTP fixture. Small authenticated response and fresh connection per request. 100 requests at each load. | One client p50 10.5 ms, p95 21.6 ms. Four concurrent clients p50 22.1 ms, p95 32.4 ms. |
| Loopback with network disabled | Pixel 4 guest Wi-Fi and cellular data off together. Repeat an authenticated health request through ADB. | Passed. Addresses, protected LAN and carrier reconnection are separate scenarios. |

Reproduce Pigeon/Binder and startup sampling with `experiments\p0-03\verify.ps1 -Serial emulator-5554 -Sdk D:\Android\Sdk -Measure`. Provider and transport commands, artifact details and controls are in the corresponding reports. [P0-03](P0-03_NATIVE_INTEROP.md) · [P0-04](P0-04_PROVIDER_EMULATOR.md) · [P0-05](P0-05_LOOPBACK_TRANSPORT.md)

The unusually high debug Flutter reading is a single snapshot. Compare signed release-equivalent builds on the same workload before drawing a package or memory budget conclusion. There is no measured Ktor-only versus Ktor-plus-MCP delta because these are separate fixtures with different workloads. Repeat the four matched configurations on physical low-tier and current devices. Measure production-ready startup, CPU/wakes, paired battery drain, physical provider scaling, ABI/page-size linkage, transport resilience and OEM lifecycle before closing the budget gate.

## Samsung hardware diagnostics · 16 December 2026

Galaxy S20 FE, Android 13/API 33, ARM64. The debug IPC owner APK was built for the ARM64 Flutter target and hash-verified. Thirty process-cold dashboard launches ran with both client fixtures stopped. Each cycle force-stopped the host in user 0, checked that no host PID remained, and used `am start -W`. Android `TotalTime` measured initial activity display. Nearest-rank p50 was 1,756 ms and p95 was 2,348 ms. The minimum was 1,686 ms and the maximum was 2,572 ms. One native-only serving `TOTAL PSS` snapshot measured 275,855 KiB. The exact one-message provider query measured 44 ms in the single successful sample. These observations establish debug behavior on this handset. Release-equivalent builds, additional hardware tiers, realistic provider scale and paired battery trials remain to be measured. [Physical evidence](../../PROJECT_STATUS.md#physical-acceptance-restart--16-december-2026)
