# Phase 9 local release handoff

## Scope

The standard release-mode artifact is an Android owner demo built with R8 and Flutter AOT. It works offline with built-in fixtures. The owner can start the demo counter, review a simulated app grant, run a scoped sample check, pause sharing and revoke the grant. Actual SMS, carrier dispatch, Android IPC for separate apps, REST and MCP are outside this artifact. The opt-in ARM64 read trial has a separate application ID and a recorded Samsung result for one synthetic carrier SMS. [Samsung ARM64 evidence](../research/P9_SAMSUNG_ARM64_READ_TRIAL.md)

Use the x86_64 artifacts exclusively on the Pixel 4 AVD for this rehearsal. They use the development application ID `com.example.andhub_sms`. The disposable test certificates have no update relationship to a future channel. [Android app signing](https://developer.android.com/studio/publish/app-signing)

## Rebuilding the local rehearsal

1. Use the pinned SDKs and locks. Stage two empty source trees with [the input staging script](../../tool/stage_android_release.py), using the same version counter for both. Stage a third tree with a higher counter for the update. Keep the source path manifest for each stage.
2. Run `flutter pub get --offline --enforce-lockfile` and `flutter gen-l10n` separately in each stage. For an offline Gradle build, ensure the verified Flutter engine artifacts are available from the publisher cache. Verify `flutter.versionCode` in each stage's `android/local.properties` after Flutter preparation. A single x86_64 split also receives an ABI offset. Verify the resulting code from the APK itself. [Android versioning](https://developer.android.com/studio/publish/versioning)
3. Run the Gradle wrapper in each staged `android` directory with `--offline --no-daemon --no-build-cache --max-workers=1`, `-Ptarget-platform=android-x64`, `-Psplit-per-abi=true`, and `:app:assembleRelease :app:andhubPhase9Runtime`. Pass `-I <workspace>/tool/android_release_runtime.init.gradle` and `-DandhubPhase9Android=<absolute staged android path>`. The optional `-DandhubPhase9FlutterCache=<absolute verified Maven cache>` is scoped to the selected build tree and two x86_64 Flutter release coordinates.
4. Check the unsigned packages and permissions with Android build tools. Run the foundation manifest and ABI guard, `zipalign -c -P 16 4`, and check all packaged ELF load segments. Compare both independent outputs with [the inventory tool](../../tool/record_android_release.py). Keep `build-comparison.json`, the CycloneDX JSON SBOM and the Flutter notices extracted from the APK. The SBOM describes resolved Android and Flutter runtime dependencies before R8 and AOT linking. Final build-chain, binary and licensing review remains a release gate. [CycloneDX 1.6 schema](https://cyclonedx.org/docs/1.6/json/) · [Android page-size checks](https://developer.android.com/guide/practices/page-sizes)
5. Run [the Windows fixture signing tool](../../tool/sign_pixel4_release_fixtures.py) on the unsigned APKs. It checks the development package, ABI and permissions, uses the same disposable key for the first APK and the update, and uses a different key for the update rejection control. It verifies alignment and signatures and keeps the keys in a temporary directory for the signing run. [apksigner](https://developer.android.com/tools/apksigner)
6. Use [the Pixel 4 smoke runner](../../tool/pixel4_release_smoke.py) with the three lab APKs. It requires an empty package state, verifies offline operation and restores the emulator environment. Preserve redacted logs and public fingerprints. Destroy disposable private key material after the rehearsal.

## Install, update and recovery draft

For the local run, the smoke runner uses an ordinary ADB install, then an in-place update with `adb install -r`. A higher version code and the same signing identity preserve local state. An update with a different signer must be rejected while the existing installation stays usable. A channel-qualified release still needs the same checks through its actual installer.

For a future approved channel, instruct owners to obtain the ABI-appropriate package, compare the SHA-256 with the published verification file, and verify the signing certificate against the project's trusted fingerprint before installation. Choose **Update** in the supported installer. Keep app data in place. If the installer reports a signer mismatch, confirm the source and fingerprint before retrying. An uninstall would remove local settings and grants.

If a candidate must be withdrawn, stop offering that artifact, document the affected versions and impact, and prepare a forward fix with a higher version code and the same authorized signing identity. Retest install, update and state migration before replacement. Use the documented channel recovery procedure if a channel manages signing. In the owner UI, pause all access, revoke affected pairings, and disable any separately configured customer bridge. Data already received by a client may remain with that client. [Android signing and key recovery](https://developer.android.com/studio/publish/app-signing) · [Security policy](../../SECURITY.md)

## Release decision checklist

| Decision | Evidence needed before distribution |
| --- | --- |
| License and notices | Owner approves the Apache-2.0 proposal or an alternative. Review code, bundled dependency and asset licensing, then add the approved root license and applicable notices. [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| Application ID and signing | Owner approves the final application ID, signing custody, key continuity, backups and recovery. Select the channel before deciding where the signing identity is managed. |
| Channel and regions | Choose a channel, review deployment-specific policy and legal requirements, and prove the exact version and capabilities through that install route. Play restricts SMS permissions. F-Droid has independent inclusion and build requirements. [Google Play SMS permissions](https://support.google.com/googleplay/android-developer/answer/10208820) · [F-Droid inclusion policy](https://f-droid.org/docs/Inclusion_Policy/) · [Compliance register](../security/REGULATORY_AND_PLATFORM_COMPLIANCE.md) |
| Source and provenance | Establish a source repository and tag, run hosted CI, independently verify the build and final artifact inventory, and reproduce the exact channel artifact on the approved ABIs. |
| Device and transport acceptance | Close the physical performance and supported-installer gates. Any proposed SMS, send, LAN or AI-host capability needs its own gate before enabling or advertising it. |
| Reporting and maintenance | Name the responsible maintainer, configure and test a private issue route and a backup, and rehearse withdrawal, key recovery and a signed forward fix with release-equivalent credentials. |
| Publication | Obtain explicit owner authorization after the candidate, support claims and remaining risk are reviewed. |

[Phase 9 evidence and open gates](../../PROJECT_STATUS.md#phase-9-evidence)
