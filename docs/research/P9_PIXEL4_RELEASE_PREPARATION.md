# P9 · Pixel 4 release preparation evidence

16 December 2026 · Windows workstation and Pixel 4 AVD, Android API 37, x86_64. The artifact is the release-mode synthetic owner demo. All device tests in Phase 9 are scoped to this emulator.

## Clean build comparison

Two isolated source trees under `build/phase9-local` used 94 identical build inputs. The builds shared the pinned SDKs, offline Gradle and Pub dependency caches, and the publisher-verified Flutter engine cache from Phase 5. Gradle task output caching was disabled. Each tree resolved Pub with the lock enforced, regenerated localization, and independently assembled the R8 and Flutter AOT x86_64 APK.

| Item | Value |
| --- | --- |
| Source input manifest SHA-256 | `6c8791e45a766ed58fe248e49efe40353f27f7619ebdc12abdefa1cd9ef66ebc` |
| Unsigned APK SHA-256, clean A and clean B | `d92fbea3da2b40a0460cab229b0beffe94072e6c63f38573c463f1eb130373ff` |
| Comparison | Whole APK byte-for-byte match. All 614 archive entries matched. |
| APK | 19,458,290 bytes (18.56 MiB), x86_64 only, development application ID, version 1.0.0 / 4001 |
| Toolchain | Flutter 3.50.3 framework `493b58a7f990b9f69491a0116208c713946ece77`, engine `95122026668d749d712dbdb069255e7385e5029f`, Dart 3.14.3, Gradle 9.5.0, AGP 9.3.1, Kotlin 2.4.20, Android build tools 36.0.0, NDK 28.2.13676358, JetBrains Runtime 25.0.4.1 |

The manifest and backup guard passed. The packaged APK requests only the app's signature-protected dynamic receiver permission. The two packages passed 16 KiB ZIP alignment. The three native libraries in the byte-identical output have load segments aligned to at least 16 KiB. Runtime on a 16 KiB device, ARM splits, cross-host reproducibility and channel artifacts require separate validation. The build emits migration warnings about the standalone Kotlin Gradle plugin ahead of future Flutter and Gradle versions. [Android 16 KiB checks](https://developer.android.com/guide/practices/page-sizes) · [Flutter Kotlin migration](https://docs.flutter.dev/release/breaking-changes/migrate-to-built-in-kotlin/for-app-developers)

## Inventory and notices

The package-scoped CycloneDX 1.6 inventory includes 76 components, of which 15 come from the Flutter runtime graph. It binds to the exact unsigned APK hash and includes both resolved runtime dependency graphs, excluding Pub development dependencies and debug-only Android adapters. The inventory passed the official schema and local dependency-reference checks. The embedded Flutter notices were extracted from the exact APK. The graph captures resolved dependencies before R8 and Flutter AOT linking and is marked incomplete. Binary, full toolchain, license, notice and final source-tag review remain open. [CycloneDX 1.6](https://cyclonedx.org/docs/1.6/json/)

## Signed install and upgrade rehearsal

The Pixel 4 run used normal, non-streamed ADB package installation in airplane mode with Wi-Fi off. It recorded all four pass markers and restored the previous emulator network settings and clean package state.

| Check | Result |
| --- | --- |
| `P9_PIXEL4_CLEAN_INSTALL` | Installed version code 4001. Sharing began paused. The demo counted three built-in messages, and the owner UI confirmed the release adapter availability. A simulated Expenses metadata grant was created. |
| `P9_PIXEL4_WRONG_SIGNER` | Android returned `INSTALL_FAILED_UPDATE_INCOMPATIBLE` for the version-4002 APK signed with a different key. Version 4001 stayed installed. |
| `P9_PIXEL4_SIGNED_UPGRADE` | The same-signer version-4002 update preserved the simulated grant and paused state. Resuming allowed two authorized fixture records. Owner revocation returned the app to the unpaired state. |
| `P9_PIXEL4_RELEASE_PASS` | The fixture package and UI snapshot were removed and the previous emulator network settings were restored. |

The version-4002 unsigned APK SHA-256 was `e0bcb2bd5f940154130677a11a0841906681091d56ac5fd753960417e14473d8`. The signature check recorded v2 verification and the expected public certificate relationships in `build/phase9-local/lab-signed/lab-signatures.json`. The temporary signing keys were removed after signing. This is the x86_64 lab upgrade path. Retail install, production signing and physical acceptance remain open. [Android app signing](https://developer.android.com/studio/publish/app-signing)

Ignored local evidence lives in `build/phase9-local/handoff`. It includes the build comparison, SBOM, ELF alignment, Flutter notices and emulator smoke log. The stage directories contain the input path hashes and Gradle logs. [Release handoff and reproduction](../development/RELEASE_HANDOFF.md)
