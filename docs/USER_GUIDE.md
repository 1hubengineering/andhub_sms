# AndHub SMS user guide

## Install the beta

Get the signed ARM64 APK, SHA-256 checksums, and notices from the [download page](https://1hubengineering.github.io/andhub_sms/#download). The public Android beta is currently 1035, version `0.1.0`. The exact signed APK was tested through the stock installer on a Galaxy S20 FE with Android 13. [Beta 1035 release notes](https://github.com/1hubengineering/andhub_sms/releases/tag/andhub-sms-beta-1035)

Compare the APK's SHA-256 with `SHA256SUMS.txt`, then open it in your phone's package installer. Choose **Update** for an existing AndHub install with the same signing certificate. If Android reports a signing mismatch or blocks installation, check where the APK came from before continuing.

## Set up SMS

Grant the SMS and Phone permissions AndHub requests for the features you use. Contacts access is optional and displays saved names where a number matches. You can change permissions in Android Settings.

- **Keep your current default SMS app.** Use your Android SMS permission to read conversations in AndHub and choose a SIM when sending. Your default SMS app handles incoming message delivery and alerts.
- **Make AndHub the default.** AndHub handles incoming SMS and can notify you when notifications are allowed. Manage that choice from AndHub's Settings.

Home shows conversations, search, and new chat. Open a thread to reply, copy, or forward a message. The composer lets you select an active SIM. Group composition sends one plain-text SMS per recipient.

## Connect a supported Android app

From **Apps**, review the connection request for a supported app installed in the same Android profile. Choose the senders, dates, SIMs, and fields it can read. Send access is granted separately and applies only to the recipients and SIMs you approve. Remove a connection in **Apps** or pause connected app access in **Settings**. [Android app connection guide](integration/ANDROID_BETA.md)

## Review receipts in Expenses

Open **Apps → Expenses** directly. Choose a date range to see credits, debits, and net change from recognized CBE and Telebirr receipts. Open a transaction for its available details and original SMS. Entries under **Needs review** stay out of totals until Expenses recognizes their format.

## Search and export messages

Open **Apps → Search & Export**. Filter by sender, keyword or regex, direction, date range, and SIM. Select individual results or all matches, then choose the fields and preview the selection. Copy JSON or save JSON, CSV, or Excel. Full text is optional for eligible matches. Protected messages are excluded.

## Get help

For a functional issue, use [GitHub Issues](https://github.com/1hubengineering/andhub_sms/issues) and share the app version, Android version, and steps using synthetic data. Use the [security policy](../SECURITY.md) to report a vulnerability privately.
