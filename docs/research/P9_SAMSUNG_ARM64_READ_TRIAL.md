# P9-02 · Signed ARM64 inbox acceptance

The local acceptance build uses a separate development application ID, `com.example.andhub_sms.readtrial`, and release-mode R8 and Flutter AOT. The build switch is `-PandhubReadTrial=true`. The release manifest requests `READ_SMS` for the private Flutter owner trial. The Android inbox adapter queries only an owner-armed, randomly manufactured marker and its 45-minute window. It projects only date and body, verifies the exact row locally, and returns absent, matched, non-unique, denied or unavailable. Only the synthetic marker and window persist. There is no network permission, SMS send capability, or exposed IPC service in this build. [Read trial decision](../decisions/ADR-016-ANDROID-READ-TRIAL.md)

## Acceptance procedure

1. Build two `android-arm64` splits with version codes increasing under the same application ID. Use `tool/check_foundation_manifests.py --read-trial` from the staged workspace and supply the actual APK with `--release-apk <apk> --abi arm64-v8a`. Use the disposable signer with `--read-trial`. Save the package, signature and source hashes. [Android APK signing](https://developer.android.com/studio/publish/app-signing)
2. Verify the target phone and owner profile. Transfer the signed v1 APK to Downloads and install from Samsung My Files with the ordinary package installer. Confirm that its hash matches and the SMS permission starts off. The release trial uses no permission grants from ADB.
3. Open **SMS read trial** and verify the denied outcome before the prompt. Request the Android grant once, then arm the trial and verify the marker is absent from the incoming inbox. Send the displayed marker once as a plain SMS from SIM 2 to the owner's SIM 1. Recheck for a separate incoming match. Keep phone numbers and unrelated message contents on the device.
4. Install the higher-version, same-signer v2 APK from My Files. Verify the exact installed hash, that the grant and window survived, and that the same SMS matches without rearming or resending.
5. Revoke SMS from the app's Android permissions and check that the owner trial reports the denied outcome without a provider query. Remove the staged APKs after collecting evidence. The installed trial can be retained for inspection with SMS permission off.

The handset, installer, application ID and signer form one acceptance case. Final app identity and channel, ordinary-inbox integration and representative device tiers remain release qualification items. [Status](../../PROJECT_STATUS.md)

## Build evidence

| Artifact | SHA-256 |
| --- | --- |
| Signed ARM64 v1, version code 2051 | `e67703cc7eb73d0830fd0793bf51be24c31c0c6e18c2d3093741a18877bfe581` |
| Signed ARM64 v2, version code 2052 | `778df5fbb5d68821a4b16024bef46994b5238dff876ddcdb8954b6a72a53250b` |
| Lab certificate | `1c8ad705a80db710b6228efc135936133ef3013b29f4ee67e4e021ca71f3a5a6` |
| Staged Android build inputs | `fe1bb1a9d3b34f79036455ef0e28b5566f41f25d83e68a9fd5e1a3ca94632ab1` |

Both builds passed ARM64-only APK validation, 16 KiB ZIP alignment and static ELF alignment checks. The release manifest guard confirmed the opt-in package and permissions. Flutter analysis, all eight widget tests, Kotlin unit tasks and the standard debug/release manifest and backup checks passed. The ordinary Android builds retain the default permission boundary. Local artifacts and raw lab check outputs are stored in ignored `build/read-trial`.

## Samsung observations

Galaxy S20 FE, model SM-G781U1, Android API 33, ARM64, owner profile. The first My Files installation reached the package verifier and returned `INSTALL_FAILED_VERIFICATION_FAILURE: Install not allowed`. A later ordinary installation of the same APK completed. Android reported version code 2051, `com.google.android.packageinstaller`, the expected APK hash and an initially denied owner-profile SMS grant. The verifier's reason for the initial rejection is unconfirmed. The trial did not change verifier settings.

The normal Android permission prompt allowed `READ_SMS`. The app displayed the manufactured marker and reported **Synthetic SMS absent** before delivery. This result was checked on the candidate screen since the outcome text was visible while the Samsung UI dump exposed the marker and controls only.

SIM 2 initially lacked balance or service, so the handset trial paused. After the owner restored service and reported the match, the same installed v1 candidate was reopened and still displayed **Synthetic SMS matched** for the armed marker. The fixed inbox selection and date window excluded other SMS. The lab observed the recipient-side match. SIM selection was made by the owner in the messaging workflow.

The first controlled update stayed on the ordinary installer's **Installing** screen. With owner authorization, one reboot was verified. Android still reported 2051 after boot. A single retry in My Files eventually finished and installed 2052 with the recorded v2 hash and package installer. The owner-profile grant and exact trial window remained active. After restarting the candidate, it matched the same incoming SMS with no fresh grant, rearm or resend. The reason for the transient installer stall remains unconfirmed.

The trial's Android SMS permission was revoked in system settings. The package inspection confirmed owner-profile `READ_SMS` denied on the signed version 2052. The reopened trial displayed **SMS read permission required. No inbox query ran.** The staged APK copies were removed from Downloads. Version 2052 was left installed with SMS read access off. This qualifies the observed signed trial and route on one Samsung. General inbox integration, broader device coverage and production release approval remain open.

## Simulated replay

The Pixel 4 API 37 guest advertises an ARM64 compatibility ABI and ran the same signed, byte-identical APKs. A standard emulator ADB install and the Android permission prompt enabled the app. The candidate displayed **Synthetic SMS absent** before the modem injection, then **Synthetic SMS matched** after one simulated incoming SMS. A separate replay retained the grant and fixture over the v2 update and displayed denial after the test harness revoked the emulator permission. The fixture app was uninstalled. This reproduces the provider and persistence results independently of the handset installer and carrier.
