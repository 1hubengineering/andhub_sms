# ADR 018 · Read-only Android inbox query trial

**Status** — Owner-authorized Pixel 4 test and local ARM64 candidate. Samsung acceptance and publication deferred.

Build a separate opt-in release application ID for the Android inbox query trial. Keep the existing owner-reviewed Binder 1.1 flow and shared Kotlin authorization and projection engine. The candidate exposes Android IPC only. Require the owner to grant `READ_SMS` and authorize SIM lookup with `READ_PHONE_STATE`. Resolve actual active subscription IDs and pin opaque references to those subscriptions when approving a client. Subscriptions whose identity is missing or no longer active do not match. The authorized directions initially cover incoming SMS.

Android provides the received date and subscription hint in the SMS provider. The candidate checks current active subscription information before exposing a slot reference. [SMS provider columns](https://developer.android.com/reference/android/provider/Telephony.TextBasedSmsColumns) · [SubscriptionManager](https://developer.android.com/reference/android/telephony/SubscriptionManager)

The owner arms a temporary trial with a random tag. Only exact manufactured messages generated from the tag are eligible. The provider adapter applies bound values for exact texts, a half-open time window and pagination. Unmatched SMS remain outside the trial. The designated verification fixture uses the existing per-client opt-in, which returns its complete original text. Real-world classification and arbitrary-inbox content export require a subsequent decision and evidence. There is no inbox copy or persisted message text.

Verify with synthetic SMS injected into the verified `Pixel_4` emulator and use an independently signed Android client. Prepare an ARM64 candidate and companion APK for the later Samsung test. Normal builds continue to use their existing sources. The narrower owner-only read trial remains available if the new candidate cannot obtain its grants through the ordinary installer. REST, MCP and publishing retain their separate gates.
