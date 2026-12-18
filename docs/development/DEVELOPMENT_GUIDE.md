# Development guide

Start with [status](../../PROJECT_STATUS.md) and the [foundation phase](../phases/PHASE_01.md). The root project contains the offline Flutter owner demo, private Pigeon bindings, a plain Kotlin `core` and an Android `platform` library. See the [module structure](../architecture/MODULE_STRUCTURE.md).

## Toolchain discovery and normal entry points

| Area | Setup/check |
| --- | --- |
| Flutter/Dart | Match the recorded Flutter revision or record why an alternate SDK is needed. Capture `flutter --version`, `dart --version` and `flutter doctor -v` with sensitive paths redacted. Run `flutter pub get`, `flutter analyze`, and `flutter test` once compatible tools are available. |
| Native Android | Install supported Android SDK packages, Android Studio or command-line tools, and compatible JDK. Use `android\gradlew.bat --version` from the root on Windows or the wrapper from its directory elsewhere. Build with the pinned wrapper and documented target/compile SDK combination. |
| Emulator and lab | Use test emulators and owner-approved phones only. `adb devices` confirms connectivity. Record the ABI, API level and install source, redacting personal device serials. Use suitable SDK images and permitted synthetic SMS events. |
| Interfaces | Run schema/example validation and generated-contract diff checks once created. AIDL, Pigeon and client snapshot tests have separate versioning. |

For Phase 0, keep test harnesses isolated from production manifests and package names. Record tests by [task ID](IMPLEMENTATION_TASKS.md). Redact ADB output and keep local SDK paths, signing secrets and device data out of source control. No production account or SMS is needed during planning. [Android emulator console](https://developer.android.com/studio/run/emulator-console)

## Foundation checks

Owner UI copy lives in `lib/l10n/app_en.arb`. Run `flutter gen-l10n` before analysis or widget tests on a fresh workspace. Generated localization Dart files are build output. Run `dart run pigeon --input pigeons/owner_foundation.dart` after changing the private owner contract and include both generated Pigeon files in the change.

Use Flutter 3.50.3 with Dart 3.14.3, JDK 25, Android platform/build tools 36, NDK 28.2.13676358 and CMake 3.22.1. Set `flutter.sdk` and `sdk.dir` in the ignored `android/local.properties` when invoking Gradle directly. Windows lint expects Java-properties escapes for the drive separator and backslashes. If Flutter rewrites `local.properties`, correct the local file before rerunning `lintDebug`.

```sh
flutter pub get --enforce-lockfile
dart run pigeon --input pigeons/owner_foundation.dart
flutter analyze --no-pub
flutter test --no-pub test
cd android
./gradlew :core:test :platform:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:processReleaseMainManifest -Ptarget-platform=android-x64
cd ..
python3 tool/check_foundation_manifests.py
```

On Windows, use `gradlew.bat` and an installed Python 3 executable. To run the device smoke, start the `Pixel_4` AVD, confirm its emulator serial, then run `python3 tool/pixel4_foundation_smoke.py --adb <path-to-adb> --serial <emulator-serial> --apk build/app/outputs/flutter-apk/app-debug.apk`. The script requires a clean development install. It temporarily enables airplane mode and turns off emulator Wi-Fi, then restores the network settings during cleanup.

Check generated Dart and Kotlin together. Their channel and DTOs are private to this build. The lockfiles pin Maven dependencies for the verified build and test configurations. Flutter engine artifacts follow the SDK revision and selected ABI. The `com.example.andhub_sms` package is a local development identity. Release signing requires the separate owner decision.

Pass `--access-control` to the Pixel 4 smoke runner to exercise the Phase 3 owner route after the foundation checks. The runner pairs both fictional clients, verifies the two preset counts, rotates one pairing, revokes the other and checks pause after force-stop. Kotlin tests cover stale generations, bad signers, expiry and lock or revocation during reads. [Phase 3](../phases/PHASE_03.md)

## Planned implementation workflow

1. Select a task whose dependencies pass. Record owner, scope and touched modules.
2. For typed contracts, update the canonical schema and regenerate once. Run formatter, unit tests and impacted fixture/integration checks.
3. Test both enabled and denied capability paths. Capture redacted device/host evidence when a guarantee depends on runtime.
4. Update host/platform matrix, ADR, release note or privacy behavior when the public meaning changes. Update the status and provide the exact next command or experiment.

If Git is absent, the owner can establish the intended history and ignore rules before activating hosted CI. Review local credential/settings and generated workspace files before staging any initial checkpoint.
