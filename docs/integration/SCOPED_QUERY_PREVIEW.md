# Scoped synthetic SMS query preview

[QRY-01](../development/IMPLEMENTATION_TASKS.md) implements the synthetic Android debug slice described in [ADR 017](../decisions/ADR-017-SYNTHETIC-QUERY-GRANTS.md). The owner reviews each client in AndHub and grants browse, lookup by ID, and literal search independently. The three adapters use the same Kotlin authorization and read engine. The available senders and two SIM slots are synthetic fixtures.

## Configure access

1. In AndHub, resume access. In the signed sample app on the same phone, tap **Connect to AndHub**. The SDK pins the installed AndHub signer and submits a bounded proposal via `requestScopedPairing` (transaction 3). The request is associated with the verified calling UID, package, signing certificate, Android user and install stamp. AndHub shows the request and the exact scope the owner will share. The initial approval may narrow the proposal. The sample returns after approval or decline and can negotiate Android IPC 1.1. This flow uses the Android installation as the identity. The original `requestPairing()` remains available for older clients.
2. On the AndHub home screen, open **SMS query clients**. Add a REST client and an MCP client separately, review each scope and issue its token. The preview supports one REST client slot and one MCP client slot. Tokens are route-specific bearer credentials. Use the REST credential on `/v1/*` and the MCP credential on `/mcp/v1`.
3. Use **Edit … access** to change an existing grant. The new policy takes effect on subsequent requests and invalidates that grant's old cursors and discovered lookup references. Use **Issue … token** again to replace a network credential. Use **Revoke … access** to invalidate that client's authorization, including an open Android session. Revocation cannot remove information the client already received.

The listener binds to `127.0.0.1:18765` on Android. A preview lasts up to three minutes from the first issued credential, and closes when the owner screen leaves foreground, the device locks, or access is paused. Every operation rechecks the applicable grant. Bearers are displayed for transfer while the debug preview is open. Use them only in the `Authorization` header and avoid saving them to logs or command history.

## Choose exact senders in the Android inbox trial

During pairing or an edit, leave **All senders** off and use **Browse contacts**. Search contacts by name and choose the specific phone numbers or short codes to grant. Android 17 can return selected phone data through its system picker. The older Android browser needs Contacts access at the moment **Browse contacts** opens. To skip that access, enter a phone number, short code or alphanumeric sender ID and use **Add sender**. Manual entry works after denial or revocation.

Review the contact names and chosen addresses before using **Allow selected access**. Equivalent Ethiopian phone formats count as one sender. Numeric short codes retain their digit sequence, including leading zeros. The grant saves the exact sender addresses only. Updating a contact leaves its previous approved address in the grant until the owner edits or revokes it. A connection can inspect its own effective sender addresses through `queryAccess()`. [Contact picker decision](../decisions/ADR-020-CONTACT-SENDER-PICKER.md)

## Read-only Android beta

The separate ARM64 beta uses this review and the same Binder 1.1 contract. The installed Expenses client must match the certificate pinned in the host, and the owner must grant exact sender addresses. Choose active SIMs, a date window, result fields and query operations. The default window covers 30 UTC calendar days, and the date picker permits narrowing. Check **Message text** for ordinary bodies and separately approve **Search message text** if needed. **Include verification codes** grants full original text for recognized verification messages within the same scope. The beta reads incoming SMS that match the documented initial catalog and withholds protected or unrecognized formats. [Beta decision](../decisions/ADR-021-READ-ONLY-INBOX-BETA.md)

The initial catalog recognizes short English ETB receipts such as `Payment received: ETB 147.35. Reference: BETA7Z41.`, selected order and appointment status notices such as `Your order is ready for pickup.`, and fixed verification templates such as `Your verification code is 824163. Do not share this code.` These are format examples with synthetic values. The read grant and a recognized receipt do not authenticate payment or sender identity.

## Effective query rules

- A query can narrow the granted sender set, date range, direction, SIM and fields. The default date grant covers the current UTC day and the previous 29 days. Custom date selection is by inclusive UTC calendar days, encoded as a half-open interval. A request for a known SIM outside the grant yields an empty page or `NOT_FOUND` for detail. An omitted SIM searches all approved slots. Rows with unknown attribution are outside both slots.
- **Include verification codes** is a standing opt-in for each client. It shares the **full original text** of recognized verification messages from approved senders within the granted window, directions and SIMs. It also permits body-based search for those rows if Search is approved. Ordinary message text still requires the separate **Message text** field. A narrower request projection can omit the body. Protected and unclassified rows are withheld from browse, lookup and search. This classification is explicit fixture data.
- The client looks up a message by an opaque ID that it discovered from its own authorized list or search under the same live session or lease and policy revision. Lookups outside that boundary return `NOT_FOUND`. A request with a different filter, caller, policy revision or lease cannot reuse the cursor. After an edit, restart pagination and rediscover IDs under the new scope.
- Search is case-insensitive literal matching with Unicode normalization. It takes 2–128 normalized Unicode code points and applies visibility and body access before testing the text. There are no wildcard operators or total hit counts. Empty pages can have a continuation. Follow a cursor using the same operation and parameters until `nextCursor` is `null`.

## Adapter mapping

| Operation | Android SDK 1.1 | REST | MCP |
| --- | --- | --- | --- |
| Effective grant discovery | `queryAccess()` | `GET /v1/access` | `sms_access` |
| Browse | `queryMessages(ScopedQuery(...))` | `GET /v1/messages` | `sms_list_messages` |
| Lookup | `queryMessage(id, simId, fields)` | `GET /v1/messages/{messageId}` | `sms_get_message` |
| Search | `queryMessages(ScopedQuery(..., keyword = ...))` | `POST /v1/messages/search` | `sms_search_messages` |

Android uses epoch milliseconds with `fromInclusive` and `untilExclusive`, `INBOX` or `SENT`, and the SDK's structured result types. The other adapters use millisecond-precision UTC timestamps `from` and `until`, with `incoming` or `outgoing`. All use the result fields `timestamp`, `direction`, `sender`, `simId` and `body`. IDs are present when a row is visible. Request-level `fields` is optional. The REST list encodes sender and field arrays as repeated query keys. REST search accepts JSON with `from`, `until`, and `query`, plus optional `limit`, `cursor`, `direction`, `senders`, `simId` and `fields`. MCP uses the same JSON search shape. The scoped preview `senders` values are exact synthetic sender names. Legacy `senderIds` remain in the legacy preview. `limit` defaults to 25 and accepts 1 through 50.

An authenticated client can inspect its own effective senders, SIMs, directions, fields, time window, operations and verification permission. Android now returns a structured `scope` from `queryAccess()` where supported. The older Binder parcel prefix still reports the time window and SIM references. The network revision changes when the owner's scope changes. The older preset profile retains its original wire shape.

Example request body for `POST /v1/messages/search` or `sms_search_messages`. The example uses a historical date. Use the current range from the access operation in the emulator trial.

```json
{
  "from": "2026-12-16T00:00:00Z",
  "until": "2026-12-18T00:00:00Z",
  "senders": ["BANK-A"],
  "query": "verification",
  "fields": ["sender", "body"],
  "limit": 10
}
```

Network requests with a missing, wrong-route, rotated or revoked credential return HTTP 401. An operation excluded by a valid grant returns `ACCESS_DENIED` (HTTP 403 on REST or a tool error on MCP). Malformed input returns `INVALID_REQUEST` or Android `BAD_REQUEST`. Stale or mismatched continuations return `INVALID_CURSOR`. The authenticated network preview applies the existing 60 requests per minute budget per lease. Binder continues to cap concurrent calls, parcel size and read deadlines.

Binder 1.0 and the legacy local HTTP/MCP preview remain available for their existing presets. Normal release builds omit the debug listener and exported debug service. Real verification classification, device SIM attribution, external AI hosts and real-device acceptance are outside this preview.

## Reproduce on Pixel 4

```powershell
./tool/build_pixel4_ipc.ps1 -ArtifactDirectory build/query-preview/ipc
uv run --offline --with jsonschema==4.25.1 --python 3.12 python tool/pixel4_query_smoke.py --adb D:/Android/Sdk/platform-tools/adb.exe --serial emulator-5554
```

The runner expects a clean Pixel_4 AVD with no installed AndHub fixture packages. It verifies Android pairing while offline and uses a localhost-only ADB forward for the network checks. It removes the test packages and forwarding rule after the run. Test output records only redacted outcomes.

Use `tool/scoped_query_acceptance.py` for the extended matrix. Build with `-ScopedLab` to enable the protected synthetic response checkpoint. The script accepts the `Pixel_4` emulator or the explicitly approved S20 FE with `--samsung`. Build with `-TargetPlatforms 'android-x64,android-arm64'` to reuse one APK on both targets.
