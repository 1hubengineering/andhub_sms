# Android app connections in beta 1035

AndHub exposes a bound Android service for compatible, separately installed clients in the same Android profile. The public host is `org.andhub.sms.inboxbeta`. The separate Expenses reference client is the verified integration for this beta. Built-in Expenses runs in AndHub and opens directly from **Apps**.

| Capability | Owner controls |
| --- | --- |
| Read permitted SMS | Senders, date range, SIMs, and returned fields |
| Send plain-text SMS | Separate grant for exact recipient numbers and one or both approved SIMs |
| Pause or remove access | Manage the connection in **Apps** or pause connected app access in **Settings** |

Android grants device SMS permissions to AndHub. Connected apps use AndHub's scoped service under their own connection grants. AndHub checks the caller, scope, and platform access before acting. Protected content is filtered from client reads.

Clients use the Kotlin SDK and Binder contract in the [beta 1035 Android source](https://github.com/1hubengineering/andhub_sms/tree/andhub-sms-beta-1035/android). The supported direct-send workflow uses a stable idempotency key and reports send status. Preserve the original request and key when checking an uncertain result.

The current public integration surface is Android Binder. For manually transferring selected messages to another tool, use the built-in [Search & Export](../USER_GUIDE.md#search-and-export-messages).
