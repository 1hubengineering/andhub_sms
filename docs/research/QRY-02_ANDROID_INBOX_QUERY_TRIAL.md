# QRY-02 · Android inbox query acceptance

The signed ARM64 candidate uses application ID `com.example.andhub_sms.inboxquery`. The owner interface and independently signed Expenses companion use Android IPC 1.1 and the shared scoped read engine. The provider adapter reads on demand from the original inbox and matches exact manufactured texts in an owner-armed, 45-minute window. It serves incoming SMS only. Allowlisted senders use the existing phone-number and sender normalization rules. A grant pins opaque references to the active subscriptions selected at approval. Rows the device cannot attribute to an approved active subscription stay outside the result.

The owner enables Android **SMS** and **Phone** permissions from the trial screen. The candidate uses **Phone** to obtain active subscription IDs and their logical SIM slots. It has no network or SMS send permission. The release companion has neither permission and can only query through the owner-approved Binder grant. Ordinary message body access and full verification-message access remain separate. Only the generated verification fixture can use the latter in this trial. The source retains the trial tag and time window, while the app's grant store retains the approved scope. Original messages remain in the Android inbox.

## Build and evidence

```powershell
./tool/build_inbox_query_trial.ps1 -ArtifactDirectory build/inbox-query/candidate
uv run --offline --python 3.12 python tool/pixel4_inbox_query_smoke.py --adb D:/Android/Sdk/platform-tools/adb.exe --serial emulator-5554 --apks build/inbox-query/candidate/signed
```

The build script stages the split ARM64 release APKs, checks their permission boundary and APK ABI, signs an increasing-version pair and builds the companion against the host certificate. Test keys are disposable. The v1 and v2 host APKs share a signer and the companion uses a different certificate. APK hashes and public certificate fingerprints are recorded in `build/inbox-query/candidate/signed/lab-signatures.json` and `companion-signatures.json`. The `expenses.apk` and `reconciliation.apk` files in that directory are the emulator controls. The Samsung trial uses `companion.apk`.

| APK | Role | SHA-256 |
| --- | --- | --- |
| `first.apk` | ARM64 clean install, version 2001 | `63290a5a745ab8c0cef19cfde01125f99b6f34155ae35b9b50b53e512f90f7a4` |
| `upgrade.apk` | Same-signer ARM64 upgrade, version 2002 | `05df4de278a231305612e1186b84a13ef82028f101098c55146d3c73ea98bb29` |
| `companion.apk` | Independently signed Expenses client | `38a8824508687337feabfb2618f899aa3253bdd3431b6aee89c66afe1554c50c` |

## Deferred Samsung acceptance

1. Verify the APK hashes. Install `first.apk` and `companion.apk` through Samsung My Files and the ordinary package installer. Confirm the host's SMS permission starts off. Record installation or permission failures before retrying. Leave Android's verification settings in place.
2. In AndHub, open **SMS query clients**, choose **Allow SMS and SIM access**, and grant the displayed Android permissions. Select **Arm inbox trial**. Return home and select **Resume access**. If the home screen still shows the earlier permission state, reopen AndHub to refresh it.
3. In the Expenses companion, choose **Connect to AndHub**. Review the installed app and signer in AndHub. Enter the sending number on the phone, choose the receiving SIM, and approve the desired query operations and fields. Keep both numbers on the handset. The companion can review an empty result before the SMS arrives.
4. Send only the displayed manufactured text as a plain carrier SMS from SIM 2 to SIM 1 if that route is available. Check that it arrives separately, then select **Read approved messages** in the companion. A designated verification fixture can exercise the full-text grant. Record redacted outcomes rather than message bodies. One route gives one physical SIM attribution case.
5. Install `upgrade.apk` through the same installer during the active trial and check that the grants and eligible fixture survive. If the window expires while the installer is waiting, record that result. Arm a new trial, approve a fresh scope and deliver the new fixture to resume read testing. Revoke the Expenses grant and confirm the companion loses access. Revoke SMS and Phone permissions in Android settings and confirm inbox reads stop. Clean up the trial APKs and permissions after the check.

This candidate qualifies a narrow owner-operated read trial. General access to ordinary real messages and verification messages needs separate content approval and evidence. Samsung installer behavior, carrier behavior and physical SIM mapping are pending. Real-data REST and MCP, LAN, publication and production signing retain their separate gates. [Trial decision](../decisions/ADR-018-ANDROID-INBOX-QUERY-TRIAL.md) · [Project status](../../PROJECT_STATUS.md)
