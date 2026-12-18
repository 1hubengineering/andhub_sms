# P0-03 · Private Pigeon and native Binder feasibility

Pixel 4 AVD, Android API 37, x86-64, security patch 5 August 2026. All messages were synthetic. Flutter 3.50.3 / Dart 3.14.3, Pigeon 29.2.0, Gradle 9.5.0 / AGP 9.3.1 / Kotlin 2.4.20, JBR 25 and compile/target API 36. Minimum API 26 is declared. Only API 37 was run. [Flutter Pigeon](https://docs.flutter.dev/interop/pigeon) · [Android AIDL](https://developer.android.com/develop/background-work/services/aidl)

`flutter pub get --offline`, Pigeon generation and `flutter analyze --no-pub` succeeded. The Android wrapper assembled the host and all client variants using the P0-01 temporary publisher-artifact mirror. The host used its debug signer. The runner re-signed the authorized, unknown and shared-UID clients with an independent lab signer and the wrong-signer case with a third lab certificate. It verified the relationships before install. No test key is a release signer.

| Scenario | Pixel 4 evidence |
| --- | --- |
| Private typed channel | Pigeon returned the Kotlin capability, delivered a native event, and mapped a synthetic denial to the expected platform error. The Flutter widget reported `PIGEON_PASS`. |
| Engine teardown | Authorized Binder call reported the engine attached. The owner screen was closed through its Flutter action. The destruction event arrived and a second call reported the engine absent with the same host PID. |
| Cold native recovery | Force-stopping the host caused a service disconnect. The same client rebound and got an engine-absent result from a different PID without opening the Flutter owner screen. |
| Caller policy | The expected package with the pinned independent signer was accepted. A distinct package with that signer, the expected package with a different signer, and the expected package declaring a shared UID each reached the Binder boundary and were denied. |

The runner completed `P003_PASS` and removed the lab packages. Reproduce with [the lab instructions](../../experiments/p0-03/README.md). The private generated files share a pinned generator. The exported experiment service returns only fixed capability evidence and has no SMS, network or owner-management permissions. It captures Binder UID synchronously and rejects package/profile/signing ambiguity. Production enrollment, signer lineage handling, ABI freeze, actual device footprint and release acceptance remain separate gates. [ADR 001](../decisions/ADR-001-NATIVE-AUTHORITY.md)
