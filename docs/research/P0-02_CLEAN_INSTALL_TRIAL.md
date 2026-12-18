# P0-02 · Clean-install SMS permission trial

Prepared 15 December 2026. The question is whether a non-default SMS app can obtain each required permission through an ordinary installation on a supported retail device. Android documents installer allowlisting for hard-restricted SMS permissions in addition to runtime approval. Google Play has its own eligibility review. Developer verification can also affect installation on certified Android devices as the rollout progresses. Record these independently. [Android READ_SMS](https://developer.android.com/reference/android/Manifest.permission#READ_SMS) · [Android SEND_SMS](https://developer.android.com/reference/android/Manifest.permission#SEND_SMS) · [PackageInstaller](https://developer.android.com/reference/android/content/pm/PackageInstaller.SessionParams#setWhitelistedRestrictedPermissions(java.util.Set)) · [Google Play SMS policy](https://support.google.com/googleplay/android-developer/answer/10208820) · [Android developer verification rollout](https://developer.android.com/blog/posts/android-developer-verification-2027)

## Artifacts and entry conditions

- [Probe sources](../../experiments/p0-02/README.md) produce independent application IDs for the read and send-permission variants. The read probe requests only READ_SMS and tests for a single exact synthetic marker without displaying or logging any rows. The send probe requests only SEND_SMS and shows the grant result. Radio submission is a separate P0-04 test.
- Confirm ordinary signed APK lab trials with the owner. Identify a dedicated affordable/older physical handset and a recent retail handset, with existing default messaging roles intact, no customer data, and a safe way to seed the synthetic fixture. A connected physical device is inventory evidence until the owner approves that specific device for use.
- Use one APK variant at a time. Retain artifact hashes, certificate fingerprint, target and minimum SDKs and package IDs. Check merged permissions and that the ordinary-install APK can be installed without ADB's test-only override. Preserve the signer for the same-key update. Use an isolated private transfer to the lab devices. A Play or F-Droid channel needs its genuine applicable installer and eligibility.

## Device and installer matrix

| Run family | Device and route | Read check | Send-permission check |
| --- | --- | --- | --- |
| R1 | Authorized affordable retail handset. Target Android 8–10 where available. Ordinary local package-installer flow. | Deferred | Deferred |
| R2 | Authorized recent retail handset, preferably Android 16/17. Ordinary local package-installer flow. | Deferred | Deferred |
| R3 | Owner-approved Samsung Galaxy S20 FE, Android 13, ordinary My Files install. | Install, grant, fixture, reboot and revocation observed. The follow-up v2 update succeeded with the revoked grant still denied. | Install, runtime denial, grant and Settings revocation observed. The follow-up v2 update retained the existing grant. The grant was subsequently revoked. |
| C1 | Dedicated Android emulator, plain ADB install. Fresh state and separately labeled run. | Grant, deny, upgrade, reboot and revoke observed. Positive synthetic fixture found and found again after update and reboot on the standard image. | Grant, deny, upgrade, reboot and revoke observed. |
| C2 | Android emulator, open the same APK via Files/Downloads and Android's ordinary installer. | Install succeeded. Android blocked the grant. Denial persisted through update. | Install succeeded. Android blocked the grant. Denial persisted through update and reboot. |
| D1 | Actual community installer or managed channel, if approved and available. | Deferred | Deferred |
| D2 | Actual Play distribution, subject to permission policy and eligibility. | Deferred | Deferred |

## Procedure

1. On the approved lab device, verify the probe package is absent, the inbox starts empty, and the stock SMS app remains the default. Record model, API, security patch, ABI, installer version, target SDK and source, and the fresh-state method. A previous build or permission grant can invalidate a clean-install result. Clear only the isolated probe between runs where needed.
2. Transfer the signed APK and open it in Files/Downloads for an ordinary local-install run. Handle Android's normal installer-source UI. Record any device verification, installer or policy block. For the ADB control only, use a fresh emulator run and plain `adb install`. Leave all runtime permissions at their default and make no installer-allowlist changes. ADB introspection can be used after a normal installer run.
3. Before requesting the permission, record the initial app and OS state. Use the probe's request button and deny the first prompt. Check that the app remains denied and the read check reports that the query was skipped. If Android offers Settings, record its state. Record any missing prompt or disabled control without inferring its cause from the callback alone.
4. Use a separate fresh-install branch to test allowing the prompt and capture the resulting grant and AppOps state. For READ_SMS, check fixture absence in the empty inbox, insert or receive exactly the lab marker `ANDHUB-P0-02-FIXTURE-7B3F` using an authorized fixture route, then check for fixture presence. On an emulator, the official emulator console can produce a synthetic inbound event. On real hardware use a separately approved test sender and lab SIM. Capture only absent/present/denied/error. [Android emulator console](https://developer.android.com/studio/run/emulator-console)
5. Revoke the permission through Android Settings. Relaunch if Android terminates the probe, and verify the denial remains effective. Exercise a same-key version-code upgrade using the same installer route, then reboot and inspect the persisted permission state. Record any changed installer or required owner action. Check both denied/revoked and previously granted state where supported. Repeat from a clean baseline for the other probe.
6. Record grant, AppOps mode and the probe outcome separately. On an approved device, use the exact variant package in `adb shell dumpsys package <package>` and `adb shell cmd appops get <package> READ_SMS` or `SEND_SMS`. From the package output retain only the install source, matching permission grant/flags, relevant version and SDK. Record command unavailability or unset AppOps as such. Use the device's Settings to confirm the default SMS app. Apply the [evidence template](PHASE_0_EVIDENCE_TEMPLATE.md).

## Per-row acceptance

- **Read passes** when the ordinary route installs the specified release-like lab artifact, Android permits the owner's READ_SMS grant without a role change, the probe distinguishes absent/present for the synthetic fixture, and deny/revoke stop probe reads. Record update and reboot behavior as independent support conditions.
- **Send permission passes** when the ordinary route permits the owner's SEND_SMS grant without a role change and the UI shows denial after revocation. There is no evidence of dispatch, carrier acceptance, delivery or dual-SIM routing at this gate.
- **Blocked** covers missing assets or approvals, device-verification or installer blocks, unavailable permission, or absent eligibility for the indicated store. A positive ADB or emulator result remains diagnostic evidence. Keep each unsupported device/channel/capability out of release claims. Google Play approval cannot be inferred from a direct APK or a different store.

Current blockers and lab authorizations are recorded in [project status](../../PROJECT_STATUS.md).

The owner authorized synthetic emulator checks and deferred real-phone acceptance until a second phone is available to send the marker. Emulator evidence is recorded separately from retail and carrier results.

## Emulator evidence · 15 December 2026

**ADB control:** A fresh AOSP Android Test Device image (API 35, x86-64, security patch 5 September 2024) accepted both version 1 APKs. Both initially showed denied and offered Android's runtime permission dialog. Choosing Deny kept each grant off across an in-place upgrade to version 2. Choosing Allow in separate fresh installs enabled each grant and the version 2 update retained each. After revoking the send grant and rebooting, the read grant remained allowed and the send grant remained denied. Revoking the read grant made the probe skip the query. Revocations used Android's permission manager through ADB because this image had no Settings app.

The install initiator was Android Shell, and the package flags explicitly reported an installer exemption. AppOps reported ignore while denied and allow/default allow while granted. This is diagnostic evidence rather than proof of ordinary installer eligibility. The send probe did not submit an SMS.

The read probe queried the provider and reported the fixture absent in the empty inbox. The emulator console accepted one simulated SMS, but the probe still reported absence after retrying. This reduced image reported a stub SMS role holder and had no Files or Messages UI. The available Android 17 Play image did not finish booting during the lab attempts. The stock Android 15 image provided the full comparison below.

**Ordinary Files install on a standard image:** A fresh AOSP API 35 x86-64 emulator (security patch 5 September 2024) with Files, Settings, and Messaging installed and updated both probes through Android Package Installer. Each owner-facing runtime request displayed a restricted-permission denial with no Allow button. Permissions remained denied and AppOps reported ignore after the same-signer updates to version 2. The package metadata still reported an installer exemption, which was insufficient to predict the behavior of the permission request. The ordinary installer-source approval was used in the emulator. No restricted-permission override was applied.

**Positive fixture read on the standard image:** A fresh plain ADB install of the read probe offered Allow. After granting access, the probe reported the marker absent, then found it after the emulator console injected one incoming synthetic SMS. Android reported AppOps allow and kept the stock Messaging app as the SMS role holder. After a same-signer ADB update and reboot the grant persisted and the probe found the marker again. Android Settings revocation changed the grant to denied and AppOps to ignore. The probe reported that it skipped the query. The probe retrieved a matching provider row ID and displayed only the found/absent result. The probe did not retrieve the message body.

The isolated lab emulators were stopped after the checks. The personal handset and carrier path were outside the trial. A retail clean-install result is still required to select a supported distribution route.

## Retail setup

The owner approved a synthetic-fixture retail trial on the connected Samsung Galaxy S20 FE (SM-G781U1), Android 13, security patch 1 October 2025. The phone reports dual-SIM dual-standby configuration and both SIMs loaded. Active SMS service on both lines and same-handset carrier delivery are still to be checked. Both probe packages were absent in the owner profile when setup began. The signed version 1 APKs were copied to Downloads and verified against the recorded hashes.

**First retail read-grant observation:** The owner installed version 1 from My Files and reported an installer warning. Its exact text was not captured. The installed APK hash matched the staged artifact and Android reported Google Package Installer as the installer. An owner-profile snapshot showed READ_SMS granted and AppOps allow. The initial permission state before that grant and the prompt sequence were not observed. This establishes a retail grant on this handset. The synthetic fixture result, denial/revocation/update/reboot cases and the separate send-permission trial remain pending.

For this run, send the synthetic marker as a plain SMS from SIM 2 to SIM 1. The owner reported that SIM 1 has no balance to send, so the reverse direction remains deferred. Count success only when a separate incoming message is observed. Use the current read probe for fixture presence. Body comparison, sending from the app and verifying its explicit SIM choice require a separate probe.

**Retail fixture result:** The owner confirmed that the test message arrived as an incoming SMS on SIM 1. The verified version 1 probe on the handset reported the synthetic fixture found. This independently confirms a matching inbox row. It does not independently measure the SIM subscription field or retrieve the message body.

**Retail update attempt:** The owner reported the installer stuck at Installing. The staged version 2 APK still matched its verified hash, and signature verification showed the same signer as version 1. Android still reported version 1 installed and READ_SMS granted. Two My Files-originated install sessions for the probe were committed, at roughly 90% internal progress, with no terminal result recorded. The installer showed a disabled Cancel button. No cause has been verified. Recheck installation state after an owner-approved restart before retrying.

**Restart recovery:** The owner authorized a restart. The same handset completed boot and reconnected over USB. Android showed version 1 installed, READ_SMS granted, and two active read-probe installer entries both before and after the first unlock. The version 1 probe found the synthetic fixture again after reboot. A same-signer update on this handset remains blocked. No additional update session was submitted.

**Retail revocation:** The owner selected Don’t allow for the read probe in Android Settings. The owner-profile grant became false, the current AppOps UID mode became ignore, and the probe’s fixture check reported that it skipped the query. An AppOps entry for the earlier allowed access remained as history. The read probe is left without SMS access.

**Retail send-permission install and denial:** The owner installed version 1 of the send probe from My Files. The installed APK matched the staged artifact, and Android recorded Google Package Installer. Before the first request, the owner profile showed SEND_SMS denied with AppOps ignore. The owner declined the first request. Android kept the grant false and AppOps at ignore, recorded a user decision, and reported that the app could show a permission rationale. This APK can test the permission grant only. It cannot dispatch a message.

**Retail send-permission grant and revocation:** The owner chose Allow after the first denial on the same install. The owner-profile SEND_SMS grant became true. AppOps reported its default mode as allow with no send operation recorded. The owner then revoked SMS access from Settings. The send grant became false and AppOps switched to ignore. A final check also confirmed the read probe remained denied. Both probes were still installed at version 1. The two pending read-upgrade entries remained. The send probe itself was not upgraded or rebooted after its grant.

## Build evidence

The four local APKs built on 15 December 2026. They are staged under `experiments/p0-02/build/lab-artifacts/`. Android Build Tools 36.0.0 found minimum SDK 26, target SDK 36, one declared permission per APK and no `testOnly=true` flag. Signature verification passed with the same local debug signer for both version codes. Ordinary installer behavior remains untested.

| APK | SHA-256 |
| --- | --- |
| `v1/readProbe.apk` | `cc122a39b09326f9ea0a300836df352d729c733c636fdebd1db991b0f35e7c2f` |
| `v2/readProbe.apk` | `48170d366fbcc1b11c543ca7cc24de24509286397dc05b4f0e32c05e08849b5f` |
| `v1/sendProbe.apk` | `2a86b947930ccf6b3aedd61ac82c4f0f9b51123444902987bcd4dde57bd3a000` |
| `v2/sendProbe.apk` | `c183e6cf19c0916a5dee5ec0d318a461122c77e54291afe6008b0d645a2ba891` |

Public lab signer SHA-256 `a46e6728fd20bdc6983dcca4e64e55d8c6f404174d0edb7a41a44c814df2794f`.

## Samsung follow-up · 16 December 2026

On the same approved Galaxy S20 FE (Android 13/API 33, security patch 1 October 2025), the owner-profile send-permission probe was on version 1 with `SEND_SMS` granted before the update. The owner opened the matching version 2 APK in My Files and reported a successful update. USB inspection after reconnect verified version 2, installer `com.google.android.packageinstaller`, the installed v2 artifact digest from the table above, and `SEND_SMS` still granted in user 0. This confirms update persistence on the permission-only send probe. Revocation was verified after those checks.

The distinct read probe initially remained at version 1 with two active installer entries and its grant denied. The controlled retry opened the verified read version 2 APK in My Files and used the standard Update button. Android then reported version 2, installer `com.google.android.packageinstaller`, and a matching installed artifact digest. `READ_SMS` remained denied in user 0. The two earlier session entries remained visible after this success. They did not prevent the verified upgrade in this retry.

At closeout the Samsung completed a restart. Both probes remained at version 2. Android reported `READ_SMS` denied for the read probe and `SEND_SMS` denied for the permission-only send probe in user 0. This reboot verified persistence of the denied state for both v2 probes.
