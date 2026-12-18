# P0-01 · Toolchain and Flutter scaffold

Run `P0-01-WIN-20261215` · 15 December 2026, Africa/Nairobi · Windows 11 25H2 x64.

The workspace has no Git metadata. The scaffold baseline is identified by its Flutter metadata and the source hashes below. Flutter resolved from the value already present in `android/local.properties`. The analysis, widget test and Android build attempt used a fresh temporary copy of the scaffold, with analytics suppressed and the dependency lockfile enforced.

| Item | Observed |
| --- | --- |
| Flutter | Stable 3.50.3, revision `493b58a7f990b9f69491a0116208c713946ece77`, matching `.metadata`. Engine `95122026668d749d712dbdb069255e7385e5029f`. |
| Dart | 3.14.3, matching the scaffold's minimum Dart constraint. |
| Java | Shell JDK/Javac 25.0.5.0.2. Flutter selected Android Studio JBR 25.0.4.1. |
| Android build declarations | Gradle wrapper 9.5.0, AGP 9.3.1, settings Kotlin declaration 2.4.20, app Java/Kotlin bytecode target 17. This Flutter revision defaults to compile/target SDK 36, minimum SDK 24, NDK 28.2.13676358. The Phase 0 product floor candidate remains API 26. |
| Android tools | Build Tools 36.0.0, platform-tools 37.0.3, ADB 1.0.41, emulator 37.3.10.0. Initial inventory had Android 33 and 37.0 platforms, NDK 30.0.16248370, CMake 4.1.2 and system image directories for APIs 30, 33, 35 and 37.0. The verified build used Android Platform 36, NDK 28.2.13676358 and CMake 3.22.1. |
| Available targets | One visible Samsung arm64 handset on API 33 and one running Android Test Device x64 emulator on API 35. One local AVD definition. Dedicated status, retail target coverage and test SIMs are unconfirmed. |
| Doctor | Relevant Android, Windows and network checks passed. Flutter and Dart are available via the configured SDK path. The normal shell PATH omitted Flutter and Dart. |

| Scaffold command | Result |
| --- | --- |
| `flutter pub get --enforce-lockfile` | Exit 0. Locked resolution succeeded. |
| `flutter analyze --no-pub` | Exit 0. No issues found. |
| `flutter test --no-pub --reporter expanded` | Exit 0. One counter widget smoke test passed. |
| `flutter build apk --debug --no-pub` | Interrupted after stalling on online dependency retrieval. Offline diagnostics identified uncached Flutter ARM engine JARs, Kotlin build-tools artifacts and two runtime JARs. |
| `gradlew.bat --init-script <scratch-resolver> --offline :app:assembleDebug -Ptarget-platform=android-arm,android-arm64,android-x64` | Exit 0. The 158,137,080-byte APK targeted API 36 and contained arm64-v8a, armeabi-v7a and x86_64 native libraries. SHA-256 `be0e16438a351c2a50aa786fa337d3eddd3c652eb32e5bb13c5979aab2dd2185`. |

The initial APK attempt needed API 36 and NDK 28.2.13676358. The legacy SDK-manager shim did not resolve the semicolon-form package IDs. Android CLI installed `platforms/android-36`, `ndk/28.2.13676358` and `cmake/3.22.1` into the configured local SDK. An initial CMake run reported `CXX1300` before 3.22.1 was present. [Android CLI](https://developer.android.com/tools/agents/android-cli)

The SDK, scaffold Gradle settings and dependency versions stayed pinned. A temporary Gradle init script scoped to the scratch app directed Kotlin artifacts to Maven Central and supplied a local Maven repository for Flutter engine artifacts, `androidx.concurrent:concurrent-futures:1.1.0` and `com.google.guava:listenablefuture:1.0`. Missing Flutter ARM JARs and the two runtime JARs were retrieved from their original repositories and matched publisher checksums. The final APK used the local cache offline. This run verifies Android assembly and packaging. Installation and Android runtime behavior are separate checks.

## Scaffold fingerprints

| Input | SHA-256 |
| --- | --- |
| `lib/main.dart` | `0072435b4b485a8f57d1d63bac2e68d5b298318a8a4a640dd0c871cca002d99c` |
| `test/widget_test.dart` | `2010a28297930858786ee30e835c6532d98f53c74ec94abc79d0d74c2b1b01fc` |
| `pubspec.yaml` | `a12073ba301e15f0b38c198317263f9cb6efcfcb9f8b677c5d8ef323606f4f19` |
| `pubspec.lock` | `890194b2e4aec1e2bc3f91ed3bbd0a7d95f439d6b81d1e8e8bc7fbb5b8afc69a` |
| `android/app/src/main/AndroidManifest.xml` | `56ded0099809db7018577e77704bb346d74240fb64559d62fa355f6176b12f26` |
