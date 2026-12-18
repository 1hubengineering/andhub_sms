# ADR 021 · Read-only Android inbox beta

**Status** — Owner-authorized local implementation and Samsung testing. Distribution requires a separate release decision.

Use an opt-in `.inboxbeta` ARM64 variant for incoming SMS via Binder 1.1. The variant admits one client package and its configured signing certificate. The owner must still review specific sender addresses and approve the client's installation. All-sender grants, legacy reads, REST, MCP, and dispatch are unavailable in this variant. The exact-fixture inbox trial remains separate so it can continue to test installer and carrier behavior.

The provider reads a bounded page from Android's inbox with bound dates and a seek position. The shared policy checks the installed caller, trusted physical SIM references, sender, date, operation and field projection, then rechecks authority before returning data. The default covers 30 UTC calendar days and the owner can select a narrower range. No rows are copied to AndHub storage. [Android SMS provider](https://developer.android.com/reference/android/provider/Telephony.Sms) · [Restricted SMS permission](https://developer.android.com/reference/android/Manifest.permission#READ_SMS)

Start with explicitly recognized, bounded English templates for ordinary notices and ETB receipts. Evaluate protected patterns before recognizing supported formats. Unclassified messages are withheld from all queries. The separately approved verification field shares the complete original text of a recognized verification message inside the same grant. This initial classification supports a small catalog. Broader carrier formats, languages and ambiguous messages require validated templates and a later acceptance decision.

Use a separately signed client and synthetic modem SMS on Pixel 4. On the approved Samsung, verify a carrier-delivered ordinary SMS, sender/SIM/field boundaries and grant and OS permission revocation. Store redacted outcomes and public artifact fingerprints only. Validate the exact external install route and production signing before distribution.
