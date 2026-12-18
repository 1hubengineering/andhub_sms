# P0-04 · Synthetic Android SMS provider evidence

Pixel 4 AVD, Android API 37 x86-64, security patch 5 August 2026. The debug-only Kotlin lab declares API 26 minimum and targets 36. Gradle 9.5.0, AGP 9.3.1 and Kotlin 2.4.20. The approved Samsung was not used. [Android SMS columns](https://developer.android.com/reference/android/provider/Telephony.TextBasedSmsColumns) · [Android ContentResolver](https://developer.android.com/reference/android/content/ContentResolver)

`gradlew --offline assembleDebug` and the [provider runner](../../experiments/p0-04/README.md) succeeded. The first attempt placed the runtime-request button under the status bar of the API 37 emulator; applying system-bar insets made the real runtime prompt reachable. The test used ADB installation and approved the normal permission prompt on the emulator. No SMS data or permissions were accessed on physical devices.

| Check | Result |
| --- | --- |
| Android provider body and bounds | Read three exact synthetic message bodies from the real emulator inbox. Two bounded seek pages traversed descending timestamp/ID order with no duplicates. A protected synthetic fixture was filtered from the result. |
| Search and projection | A parameterized search returned the one expected synthetic row. The separate projection without subscription information was accepted. The provider reported a nonnegative subscription value on three observed rows; raw values were discarded. |
| Denial and revocation | A query was skipped before the grant and skipped again after revocation. The lab APK was removed. |
| Synthetic cardinality | A separate 100,000-row in-memory model covered timestamp ties, invalid anchor rejection, cursor exhaustion and complete ordered traversal. The Android provider itself was exercised on the injected handful of messages. |
| Diagnostic timing | Twelve two-page sequences, median 40 ms and maximum 133 ms. This is an in-emulator observation rather than a hardware budget. |

The output reported counts and timing only. The synthetic fixture rows stay in the lab emulator. Physical dual-SIM designation, SIM loss/replacement, explicit real-device dispatch and carrier callbacks remain deferred. Real-device body retrieval and a realistically large **provider** inbox still need evidence. The protected-row filter here is driven by known fixture classification and does not establish a production classifier.

## Samsung physical acceptance · 16 December 2026

The owner installed the provider lab from My Files through Google Package Installer on the Galaxy S20 FE (Android 13/API 33, ARM64). ADB confirmed `READ_SMS` in user 0 and the owner's arming event. The owner sent one manufactured fixture from SIM 2 to the same handset's SIM 1 through stock Messages. The probe returned one exact body match, a known provider subscription field and a 44 ms query in this run. The owner observed the SIM direction in the messaging UI. The probe discarded the provider subscription value. After Android revoked `READ_SMS`, the provider check reported that it skipped the query.

The standalone carrier probe APK was present in Downloads with the verified digest. The owner reported the normal installer said the app could not be installed. A controlled retry using the same APK in My Files left the carrier probe absent from user 0 after the observation window. The cause of the installation failure was not confirmed. The stock Messages result proves the physical inbound path used in the trial. The app's explicit SIM selection, programmatic send and carrier callbacks remain open, as do representative provider scale and power tests. [Carrier fixture controls](../../experiments/p0-02/README.md)

## Samsung carrier recheck · 16 December 2026

After the verified Samsung reboot at the end of the previous trial, a fresh My Files install of the original Carrier Probe succeeded. Android reported version 1 and `com.google.android.packageinstaller` in the owner profile. The installed APK matched SHA-256 `8e9c0c8f4e337c7cde85ac4e8a483c05e063eb095668ed2fc0967f1849fe1ccf`, the same APK used in the previous unsuccessful attempts. The signature verified for API 33. The earlier terminal failure code could not be recovered. The successful retry establishes that the original artifact is installable on this handset and route. The reboot and time between trials make the specific transient cause inconclusive. No signing, verifier, installer or hard-restricted permission setting was changed to recover the install.

Android initially reported `SEND_SMS` denied with the installer exemption and `READ_PHONE_STATE` denied. Both grants went through the Carrier Probe's normal runtime requests on the phone. The exact-body Provider Probe was separately installed via My Files and hash-verified. Its fresh time window reported the fixture absent before any dispatch. Only the owner enters, reviews and confirms the SIM 1 recipient in the Carrier Probe. The number is not part of the test record.

The owner confirmed a single app send on the physical phone. The probe used the active subscription for SIM 2 and dispatched one fixed, single-part synthetic SMS to the owner's SIM 1. The private callback receiver and durable claim record both showed `sent=ok` and `delivery=ok`. A separate provider check in the armed window returned one exact incoming body match, a known subscription field, and a 41 ms query. The provider discarded the subscription value. This jointly verifies app submission and actual inbox receipt for this route. No repeat was sent. A delivery callback by itself would not replace the independent receipt check.

Closeout revoked the Carrier Probe's `SEND_SMS` and `READ_PHONE_STATE` and the Provider Probe's `READ_SMS`. The Provider Probe recorded `P004_DENIED query_skipped`. Both temporary packages were uninstalled from the owner profile. The test covers one Samsung, one direction and one successful single-part fixture. Reverse routing, SIM replacement, failed or uncertain real-carrier dispatch, multipart behavior, and product-level durable approval remain open.
