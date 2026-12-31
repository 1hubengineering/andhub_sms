# API specification v1

> Historical REST preview. The public beta's supported integration is [Android Binder](ANDROID_BETA.md).

**Planned contract.** [OpenAPI 3.1](contracts/openapi.json) is the wire reference and contains a validated synthetic request and response example per operation. [Shared JSON Schemas](contracts/schemas.json) define data and errors reused by the [MCP catalog](contracts/mcp-tools.json). The MVP is the authenticated Android read path. The real phone loopback REST surface remains gated. Write operations are P1 contracts and are only enabled after the separate send gate. [Release priorities](../../ROADMAP.md)

## Android debug preview

The **Local HTTP preview** presets share their owner-started lease and read policy with the [legacy MCP profile](MCP_SPECIFICATION.md#android-debug-preview). The separate [scoped query preview](SCOPED_QUERY_PREVIEW.md) adds independent REST and MCP grants, SIM filters, exact lookup and `POST /v1/messages/search`.

Open **Sample app access**, pair either simulated client, and choose **Resume access → Local HTTP preview → Start HTTP preview**. Use the displayed bearer with `http://127.0.0.1:18765`. The bearer is a dedicated in-memory credential for the selected simulated grant. It lasts up to three minutes and ends when the owner stops the preview, leaves its screen, backgrounds the app or locks the device. The preview starts stopped. [Phase 5 scope](../phases/PHASE_05.md)

| Implemented GET route | Behavior in this preview |
| --- | --- |
| `/v1/status` | Authenticated service state and fixture read capability. |
| `/v1/permissions` | `READ_SMS` is `not_applicable` for built-in fixtures. |
| `/v1/client` and `/v1/access` | The current fixture client, grant, field mask and session expiry. |
| `/v1/messages` | Scoped metadata with required UTC window, default limit 25, cap 50 and opaque cursor. |
| `/v1/messages/{messageId}` | Exact detail after an authorized list has established the locator. |

For the built-in fixture window use `/v1/messages?from=1970-01-01T00:00:00Z&until=1970-01-01T00:00:10Z`. Supported metadata fields are `timestamp` and `direction`. Other valid fields are omitted by the grant. Sender IDs are undisclosed in this slice, so requesting particular sender IDs yields an empty page. Every recognized read rechecks the policy revision and grant. Search, sender enumeration, conversations, writes and administrative actions have no active preview route.

Use HTTP/1.1 with a literal `Host: 127.0.0.1:18765` and one `Authorization: Bearer …` header. The listener serves one bodyless GET per connection, with an 8 KiB header budget, a 2 KiB target budget, at most two concurrent connections and 60 authorized reads per minute. Requests carrying an Origin, cookies, or forwarding headers are rejected. Host lookalikes and network interface addresses cannot select alternate listeners. Extra fields, unknown query parameters and ambiguous requests are rejected as documented below.

For Android development from a workstation, forward only over USB with `adb -s <pixel-4-emulator> forward --no-rebind tcp:18765 tcp:18765`. Check that the desktop listener is also bound to loopback. With the owner page open, this Python command reads the bearer from the terminal without putting it in a URL or command argument. Remove the forward after testing with `adb -s <pixel-4-emulator> forward --remove tcp:18765`. [Networking](../architecture/NETWORKING.md)

```text
python -c "import getpass, urllib.request as u; t=getpass.getpass('Lease token: '); print(u.urlopen(u.Request('http://127.0.0.1:18765/v1/status',headers={'Authorization':'Bearer '+t})).read().decode())"
```

## Request and response rules

- Base path is `/v1` on the configured listener. The local candidate binds only `127.0.0.1` and optionally `::1` separately. Authenticated HTTP uses `Authorization: Bearer <opaque-device-credential>` over the approved local transport. Live SMS and real credentials require a tested server-authentication path that defeats port pre-emption and peer impersonation; otherwise the listener stays fixture-only. Optional remote ingress uses customer-administered HTTPS and its own credential audience. A client uses only the origin it paired with. No owner administration endpoint, client listing, raw inbox query, arbitrary SQL, broadcast, webhook or export endpoint is in v1.
- Encode JSON as UTF-8 with `Content-Type: application/json` for request bodies and content negotiation for responses. GET has no request body. Return `Cache-Control: no-store` and `X-Content-Type-Options: nosniff` with API responses. Reject large requests (initially >16 KiB body or >2 KiB query string), unexpected content encodings, unknown and duplicate keys/parameters except declared repeated query parameters, and invalid Unicode. Unknown optional response fields and error codes are safe to ignore or display generically.
- Output identifiers are opaque, unique within the installation and subject to the current principal's scope. Pair an installation/device with saved cursors and message IDs. Use RFC 3339 UTC timestamps with uppercase T and Z, e.g. `2026-11-02T09:05:00Z`. Device-observed timestamps aren't a trusted financial settlement time or proof of message origin. IDs do not authorize resource access. Provider-derived UUIDv8 IDs use a domain-separated installation key. Message and conversation lookup uses a bounded in-memory caller/policy locator seeded by an authorized page. The service re-reads, re-authorizes and recomputes the identifier on use. A missing, stale or evicted locator is `NOT_FOUND`; the caller may refresh through its authorized list. No exact read or reply uses an unbounded provider scan to recover an arbitrary ID. Client, draft and action IDs are separate random UUIDs. See [data model](../architecture/DATA_MODEL.md).
- All operations need a recognized principal and the scope listed below. Authenticated and custom modes require an explicit per-client grant and further sender/date/field/classification checks. Future anonymous experiments retain a scoped, rate-limited anonymous principal for the approved surface. Pending the exact product decision, release builds expose no anonymous endpoints. Ordinary request headers and body parameters cannot grant access, change OS permissions or attest approval.
- IDs are validated UUIDs, not client-provided DB keys. Use exact list syntax `senderIds=id1&senderIds=id2` and `fields=direction&fields=timestamp`. Time filters are `from` inclusive and `until` exclusive. Maximum initial query span 90 days, caller can request older historical windows separately when allowed. Intersect requested time and sender sets with grant before querying and filter again before projection. Exact object lookup outside an effective grant uses `NOT_FOUND` for both absent and hidden records.
- Common error schema and status mapping are in [Error codes](ERROR_CODES.md). Missing permission and capability, revocation and admission limits are checked afresh before side effects; unsupported or disabled capabilities are reported through scoped discovery. A dead phone yields a client-side reachability error.

## Operation catalog

Requests impose the resource-specific schema in OpenAPI. All success responses omit private provider identifiers and SIM identifiers such as ICCID. Package, SIM labels, permission detail and policy are disclosed only to a caller entitled to those fields. Error sets below list operation-specific additions to common validation, authentication, scope, disabled, busy, deadline and throttling errors.

| Method and path | Purpose and response | Scopes | Android permissions | Limits, validation and extra errors |
| --- | --- | --- | --- | --- |
| `GET /v1/status` | `Status` reports reachable service and caller-filtered advertised features and API major. | `status:read` | None | Read bucket. No device hostname, app registry, uptime or public unauthenticated status. |
| `GET /v1/permissions` | `PermissionStatus` for features the caller has been granted. | `permissions:read` | None | Read bucket. Report only `granted`, `required`, `revoked`, `not_applicable`. |
| `GET /v1/client` | `CurrentClient` identifies current enrollment and expiry, or role for approved anonymous mode. | `client:read` | None | Read bucket. Cannot inspect another client or return secret material. |
| `GET /v1/access` | `Access` returns effective scopes, field masks, date bounds, expiry, opaque policy revision, sender restriction class and enabled approval mode. | `scopes:read` | None | Read bucket. This snapshot is advisory, all operations re-check policy. No hidden sender enumeration. |
| `GET /v1/senders` | `SenderPage` lists sender IDs and kinds derived from visible SMS within a requested date window. | `senders:read` | `READ_SMS` | Read bucket. Permission/unsupported errors. No complete address-book wildcard or hidden sender counts. |
| `GET /v1/messages` | `MessagePage` lists visible, completed inbox or sent SMS in the window. | `messages:read` | `READ_SMS` | Read bucket. Optional direction, sender set and field mask. Permission/unsupported errors. |
| `POST /v1/messages/search` | `MessagePage` filters the same query by a literal, bounded text string. | `messages:read` | `READ_SMS` | Search bucket. No regex, wildcard or SQL. Search evaluates only text the caller may read, after sensitivity classification, to avoid match leaks. Invalid body field grant gives `ACCESS_DENIED`. No write effect or idempotency key. |
| `GET /v1/messages/{messageId}` | `Message` fetches a single visible resource, optional field mask. | `messages:read` | `READ_SMS` | Read bucket. Permission/unsupported/`NOT_FOUND`. |
| `GET /v1/conversations` | `ConversationPage` enumerates policy-filtered conversations within a date window. | `conversations:read` + `messages:read` | `READ_SMS` | Read bucket. Derived from visible rows only. No total counts or unfiltered metadata. Permission/unsupported errors. |
| `GET /v1/conversations/{conversationId}/messages` | `MessagePage` retrieves the visible timeline for an opaque conversation ID. | `conversations:read` + `messages:read` | `READ_SMS` | Read bucket. Scope rechecked on every page. `NOT_FOUND` for unknown or currently inaccessible conversation. |
| `POST /v1/drafts` | Creates immutable `Draft`, status `pending_approval`. `201` on creation, `200` on a matching replay with the same draft and its current state. | `drafts:write` | `SEND_SMS`; `READ_SMS` + `messages:read` for a reply | Draft bucket, idempotency key required. Exactly one recipient number or authorized reply source. Validate send eligibility and explicitly select configured SIM route. Permission/SIM/idempotency errors. |
| `GET /v1/drafts/{draftId}` | `Draft` reports state and safe canonical action reference for caller-owned draft. | `drafts:write` | None beyond identity/scope | Read bucket. State/expiry only with no body echo. `NOT_FOUND` for unrelated or purged IDs. |
| `POST /v1/drafts/{draftId}/send` | Claims the approved immutable draft once and returns `Send` with HTTP `202` when the dispatch record is first accepted, or `200` with existing state on replay. | `sms:send` | `SEND_SMS`; revalidate reply source access for an as-yet undispatched reply | Send bucket, idempotency key required. No JSON body, fields for body, recipient, override or approval. Approval/SIM/idempotency/permission errors; `NOT_FOUND` if outside principal. |
| `GET /v1/sends/{actionId}` | `Send` reports existing caller-owned action and known submission state, including `outcome_unknown`. | `sends:read` | None beyond identity/scope | Read bucket. `NOT_FOUND` for hidden or expired receipt. The payload and recipient are absent. |

## Reading, search and incremental retrieval

Canonical results include only authorized `inbox` and `sent` SMS. Provider drafts, queued/failed/outbox, MMS, RCS and live change feeds are excluded. Known sensitive, suspected sensitive and unclassified rows are suppressed before search, aggregation, redaction and output. A financial preset additionally requires a verified eligible template. The general classification pathway does not establish financial-template eligibility. Message content is untrusted text. Apply field masks after classification. Omitted properties are unavailable or restricted. A `Message` includes only a mandatory opaque ID plus granted fields, while sender and conversation inventories reveal no out-of-policy presence.

Use seek pagination in descending observation timestamp and internal provider tie-breaker, with a fixed first-page scan ceiling and a bounded work/byte budget. Reply with `nextCursor` even for a bounded empty scan that can continue. `nextCursor: null` exhausts the requested window as observed. Cursor is an authenticated, expiring, opaque handle containing or referencing the precise scan position, normalized filters/mask, caller, build/installation namespace and policy revision. Integrity-only cleartext cursors may expose raw provider IDs or query data, so seal or map them locally. A scan uses a 15-minute cursor TTL candidate; repeat equivalent filters and limit with the cursor. Mutations between requests mean live phone pages have no strict snapshot isolation or total count.

Query defaults are 25 items, maximum 50 and ten senders. Limit also by encoded byte budget and provider rows scanned. Query strings are opaque literals of 2–128 characters, normalize to NFC without changing original SMS content, and search the case-folded permitted body. Return normal text, no interpretation of markup or embedded instructions. An unavailable or over-budget body is represented through an omitted field, with bounded previews as a separate future API. A page containing a single record exceeding byte budget may advance with only permitted metadata and omit the oversized field. Sender and conversation aggregation operates on bounded scans of visible SMS. Clients may deduplicate repeated IDs across live pages; no hidden counts or implicit full-inbox grouping are promised.

For incremental retrieval choose a bounded `until`, replay an overlapping `from` window, exhaust cursors, checkpoint only after successful full window and upsert by opaque message ID plus paired-installation provenance. Proposed client overlap is 48 hours. Periodic bounded historical reconciliation catches some late inserted or timestamp-corrected data. Android provider updates and removals are not an event stream. There is no guaranteed change-data capture, deletion signal or exact-once consumption. For payments, reconcile against the authoritative payment system independently.

## Drafts, requests and limits

A draft canonicalizes destination, immutable body, exact resolved SIM role, client identity, optional reply source and expiry. Only canonicalizer-approved Ethiopian E.164 destination numbers are supported in the initial send pilot, pending device and product decisions. Owner policy controls scope and region. Reject alphanumeric sources as reply destinations, service/short codes, premium ranges when not positively eligible, control characters that affect review, overlong text and unresolved subscription routing. Preserve the same rendered Unicode as the bytes segmented by Android. The preliminary cap is 640 Unicode code points and six segments, subject to observed Android `SmsManager.divideMessage`, carrier screening and tighter owner quotas.

Draft body and idempotency headers never appear in telemetry. `Idempotency-Key` is a caller-generated high-entropy value, 16–128 ASCII token characters, namespaced by authenticated identity and operation. Use a random UUID or equivalent. Same key with different canonical request fails. A denial before acceptance, including pending approval, does not reserve the key. A known idempotent send replay is charged to read/ingress limits and does not spend a new radio send quota. Different send key for an already admitted draft returns the same action subject to current authorization. Approvals are owner-bound to exact details for at most five minutes and the draft expires at or before fifteen minutes. The device serializes the claim and persists dispatch intent before calling Android. Replay and outcome metadata remain scoped for seven days as proposed. If first acceptance is uncertain, get the action by ID or recover with the same draft and original key. A new key or draft is never generated to retry an uncertain send. See [Action approval](../security/ACTION_APPROVAL.md).

Proposed admission budgets require Phase 0/8 measurements. Use the lowest of product, device, per-client, per-transport, per-recipient and owner policy ceilings and share counters across routes so switching adapters cannot evade them.

| Bucket | Preliminary cap |
| --- | --- |
| Read, discovery and search combined | 60 requests/min per client |
| Search within the read budget | 15/min per client |
| Draft creation | 12/min per client |
| Accepted sends | 3/min and 20/day at the device, with per-client and per-recipient lower policies and device limits |
| Concurrency | 2 active requests per caller, 4 per device, with no unbounded queue |
| Complete request/response | 16 KiB request body and 96 KiB response candidate, including adapter margins |

Authenticated and unauthenticated ingress admission have separate global abuse limits, and failed auth must not consume the owner's normal caller budget. `429` may include `Retry-After` on a short bounded work bucket, subject to the [error contract](ERROR_CODES.md).

