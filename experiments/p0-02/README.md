# P0-02 Android permission probes

Standalone Android lab harnesses. The main Flutter build does not include them. They have independent package IDs and permission declarations. Use only on dedicated lab handsets and emulators. [Trial procedure and pass criteria](../../docs/research/P0-02_CLEAN_INSTALL_TRIAL.md)

| Build | Package | Purpose |
| --- | --- | --- |
| `readProbeDebug` | `org.andhub.feasibility.sms.readprobe` | Request READ_SMS and report exact synthetic fixture presence. |
| `sendProbeDebug` | `org.andhub.feasibility.sms.sendprobe` | Request SEND_SMS and report the grant. This variant has no radio call. |
| `carrierProbeDebug` | `org.andhub.feasibility.sms.carrierprobe` | Privately review and send one manufactured SMS from an explicitly resolved SIM 2 to the owner's approved Ethiopian mobile test line. |

From the repository root with Android SDK Platform 36, Build Tools 36.0.0 and the compatible JDK selected:

```powershell
.\android\gradlew.bat --project-dir .\experiments\p0-02 assembleReadProbeDebug assembleSendProbeDebug
```

The lab APKs land under `experiments/p0-02/build/outputs/apk/`. Inspect their manifests and signatures with `aapt2 dump badging`, `aapt2 dump permissions`, and `apksigner verify --print-certs` from SDK Build Tools. Verify each requests only its designated SMS permission and the actual target/min SDK tuple. Verify install eligibility before treating any ordinary-install failure as a permission grant result. These debug-signed artifacts are for private feasibility trials. For the same-signer update control use the same builder and repeat with `-PprobeVersionCode=2`. If the intended route cannot accept this lab artifact, record that limitation and prepare a separately signed lab candidate with the same package/manifest under approved signing custody.

Build the separate carrier variant with `assembleCarrierProbeDebug`. Its ordinary installer route must allow `SEND_SMS` and the owner must also grant `READ_PHONE_STATE` for SIM slot lookup. The owner enters the authorized receiving line on the phone and reviews the exact address, fixture and sending SIM before tapping **Send one SMS**. The probe stores only an attempt flag and coarse callback states. It permits one attempt per installation and never retries. Keep the installation in place while the outcome is uncertain. Use **Refresh callback status** and independently verify arrival. Android submission and delivery are separate observations. Standard carrier charges may apply. [SMS manager](https://developer.android.com/reference/android/telephony/SmsManager) · [SIM slot lookup](https://developer.android.com/reference/android/telephony/SubscriptionManager#getActiveSubscriptionInfoForSimSlotIndex(int))
