# Performance strategy

**Proposed acceptance budgets, 2026-12-14. Device measurements pending.** Start with the oldest retained physical device in the [benchmark matrix](../development/BENCHMARKING.md). Phase 0 establishes the baseline and records any budget change through an ADR. Phase 8 measures a release candidate against the agreed targets.

| Metric | Initial target on the lowest retained physical tier | Workload |
| --- | --- | --- |
| Cold UI startup | p95 ≤ 2.5 s to responsive dashboard | Thirty killed-process starts, existing setup, release-equivalent. Record initial and fully drawn separately. |
| Native service readiness | p95 ≤ 1.5 s from accepted start to authorized health response | Cold service process, measure dashboard start separately. |
| Package | ≤ 35 MiB per distributed single-ABI release APK | Report compressed and installed sizes. Measure adapters against the core-only build. |
| Memory | Native-only idle PSS ≤ 60 MiB. Active PSS ≤ 100 MiB. UI + serving PSS ≤ 180 MiB. | Sum PSS across AndHub processes. Sustain four in-flight reads for active testing. |
| CPU and wakes | Mean idle CPU ≤ 1% of one core after warm-up with zero recurring AndHub polling wakes. Active ≤ 50% of one core with four in-flight reads. | Screen-off steady native session for idle while Android still reports the test profile unlocked. Report normalized core-time and thermal effects. |
| Battery | Paired median incremental drain ≤ 0.5 percentage points per hour while listening idle | Four-hour paired screen-off runs when supported on the unlocked lab profile and stable Wi-Fi. Report measurement uncertainty. |
| Typical SMS query | p95 ≤ 200 ms from provider request to bounded page in a 10k-row inbox | 50 rows of warm data, representative allowed sender/date scope. Separate provider and adapter time. |
| Typical native SDK latency | p95 ≤ 300 ms for the same 50-row authorized query | Use a separately signed test client. Record first bind and warm calls separately. |
| Typical REST latency | p95 ≤ 350 ms for same 50-row authorized query | Local end-to-end after warm-up. Measure protected LAN separately and record TLS/connection costs. |
| Large or sparse search | p95 ≤ 1 s per bounded search window in a 100k-row mailbox | Mixed senders, selective date windows, and sparse results. Continuation follows the API contract. |
| Concurrency and shedding | Four simultaneous authorized reads without unbounded queue growth | Sustain load, then burst and use slow consumers. Collect errors/rejections, cancellation and memory drift. |
| Session reliability | ≥ 99 successful bounded probes out of 100 over two hours of supported screen-off operation on each claimed OEM tier | Test only where an unlocked native session is supported. In separate negative tests, lock, user stop and force-stop must end effective access according to policy. Report battery, radio and OEM configuration. |
| Network recovery | p95 ≤ 5 s from usable network return to health success for a still-running session whose endpoint and trust configuration remain valid | Exercise IPv4/IPv6, interface and address changes and client reconnect. Address changes may need explicit intervention. |

These sample sizes and workloads are lab settings. See [API specification](../integration/API_SPECIFICATION.md) for enforced request and rate limits.

## Implementation priorities

1. Query the system provider with a narrow projection, nullable-field handling and parameterized selection. Use stable keyset order and bounded windows under the shared policy. Ask for documented structured limits, check support per OEM and cap client-side consumption when provider limits are ignored. Report partial results or continuation precisely. Avoid raw caller SQL or private LIMIT workarounds in sort arguments. [ContentResolver](https://developer.android.com/reference/android/content/ContentResolver) · [ContentProvider query contract](https://developer.android.com/reference/android/content/ContentProvider)
2. Validate the operation, credential, applicable data scope, scan deadline and response budget before expensive provider work. Bound concurrent work globally and per principal, propagate cancellation to Android, close cursors promptly and serialize a bounded page. Account for provider slots during overdue work since local cancellation may not conclude remote provider work immediately.
3. Use on-demand queries and optional debounced active-session change hints. Avoid periodic inbox scans, full-inbox copies, open-ended streams, and Flutter-driven service timers. Keep policy lookups small while preserving revocation semantics in [authorization](../security/AUTHORIZATION.md). An SMS cache/index would need a separate privacy and invalidation ADR.
4. Instantiate adapters only for enabled sessions, use bounded thread pools and socket limits, and close observers and sockets on stop. Measure native-only startup before considering a separate process. Account independently for Flutter retained after Activity close and a cold headless launch.
5. Collect local test dimensions free of bodies, recipients, raw account identifiers, or credentials. No runtime analytics pipeline is required.
