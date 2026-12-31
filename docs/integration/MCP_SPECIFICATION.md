# MCP specification v1

> Historical MCP preview. The public beta's supported integration is [Android Binder](ANDROID_BETA.md).

**P1 preview candidate.** AndHub's versioned catalog is independent of the MCP protocol revision. The endpoint is `/mcp/v1` on an explicitly enabled ingress. This is a native adapter over the same Kotlin operations, policies, SMS provider and action engine as the [REST API](API_SPECIFICATION.md) and [Android IPC](ANDROID_IPC.md).

## Android debug preview

The [scoped query preview](SCOPED_QUERY_PREVIEW.md) adds a dedicated MCP client and bearer, `sms_search_messages`, and SIM filters. The Phase 6 behavior below applies when the owner starts the legacy shared lease from **Local HTTP preview**.

Phase 6 uses the existing **Local HTTP preview** owner screen. Pair a simulated app, resume access and start the preview while the phone is unlocked. The owner screen displays the short-lived bearer and must stay open. The MCP endpoint is `http://127.0.0.1:18765/mcp/v1`. Both REST and MCP share this fixture lease, its grant, cursor and request budget. The implementation lives in the Android debug source set and uses synthetic messages. [ADR 011](../decisions/ADR-011-SYNTHETIC-MCP-LOOPBACK.md)

1. Send one UTF-8 JSON-RPC message in an HTTP/1.1 POST with `Host: 127.0.0.1:18765`, `Authorization: Bearer <lease token>`, `Content-Type: application/json`, a fixed `Content-Length`, and `Accept: application/json, text/event-stream`.
2. Send `initialize` with `protocolVersion`, `capabilities` and `clientInfo`. The server selects `2025-11-25`. A client that supports the selected version sends `notifications/initialized` with `MCP-Protocol-Version: 2025-11-25`. Send that header on every subsequent request. Accepted notifications receive HTTP 202 with an empty body. This profile uses no transport session or event stream. Authenticated GET and DELETE receive 405.
3. Use `tools/list`, then `tools/call`. The catalog contains `sms_status`, `sms_permission_status`, `sms_current_client`, `sms_access`, `sms_list_messages` and `sms_get_message`. `ping` checks the protocol connection. A fixed catalog fits in one page and returns no discovery cursor. Only timestamp and direction are available besides the opaque message ID. `sms_list_messages` takes UTC `from` and exclusive `until`, up to 90 days, and optionally `limit` (1–50), `cursor`, `direction`, `senderIds` and `fields`. Use `messageId` and optional `fields` for `sms_get_message`. Paging cursors can be used across REST and MCP within the same lease and query.
4. Check for HTTP errors, then JSON-RPC `error`, then tool `isError`. Successful calls return `structuredContent` and a matching serialized TextContent representation. Application failures carry the shared error code in one TextContent block. Unknown methods and tools produce JSON-RPC errors. There are no preparation, approval, send or other mutation tools in this profile.

Requests are limited to 8 KiB of headers, a 2 KiB target and a 16 KiB body. Responses are capped at 48 KiB. The two shared ingress workers close each connection after one response. Chunked requests, browser origins, cookies, alternate authorities and forwarded identity headers are rejected. The debug lease admits up to 60 authenticated requests per minute across REST and MCP. [Dated Streamable HTTP](https://modelcontextprotocol.io/specification/2025-11-25/basic/transports) · [Dated lifecycle](https://modelcontextprotocol.io/specification/2025-11-25/basic/lifecycle)

Run the [Pixel 4 smoke harness](../../tool/pixel4_mcp_smoke.py) with an x86_64 debug APK, Node, ADB and the entry point from MCP Inspector CLI `2.19.0`. The harness selects only `Pixel_4`, provisions the short-lived fixture credentials through the owner UI, checks the ADB forward stays on host loopback, and cleans up afterwards. Set the PowerShell `$inspector` variable to the CLI entry point `node_modules/@modelcontextprotocol/inspector/clients/cli/build/index.js` in a separate installation.

```powershell
uv run --with jsonschema==4.25.1 --python 3.13 python -u tool/pixel4_mcp_smoke.py --adb D:/Android/Sdk/platform-tools/adb.exe --serial emulator-5554 --apk build/app/outputs/flutter-apk/app-debug.apk --inspector $inspector
```

LAN, real-device acceptance and external AI-host compatibility remain separate gates. The debug bearer profile requires a local client that can explicitly set the authorization header. [AI compatibility](AI_COMPATIBILITY.md)

## Transport and compatibility

| Profile | Expected behavior | Release condition |
| --- | --- | --- |
| MCP `2026-07-28` Streamable HTTP | Stateless JSON-RPC POST, per-request metadata and matching protocol/method/name headers, `server/discover`, deterministic tool listing and applicable private cache metadata. Normal request/response in JSON, with no per-client inbox streaming. No session identity. | Preferred if the Android SDK and a real pilot host pass Phase 0. |
| MCP `2025-11-25` Streamable HTTP | Android debug preview uses the dated handshake and protocol headers with `initialize` and `notifications/initialized`. GET returns 405. | Production compatibility requires a certified host and deployment profile. [ADR 011](../decisions/ADR-011-SYNTHETIC-MCP-LOOPBACK.md) |
| Local desktop stdio | Host launches a separate user-installed agent process. It translates to the same operations over a paired TLS/private link. Standard streams carry JSON-RPC only. Add only for a host/installation that benefits. | Separate opt-in adapter after a desktop host and the phone-to-desktop connection are demonstrated. |
| Legacy 2024 HTTP+SSE | SSE as the standalone transport with separate send and receive URLs. | Outside the candidate profiles. |

Derive exact wire behavior from the pinned specification. Verify actual host request headers for each version, `Accept: application/json, text/event-stream` on streamable requests, HTTP/JSON-RPC failure handling, notifications and cancellation rules. Distinguish SSE used within Streamable HTTP from standalone legacy HTTP+SSE. Tool requests are bounded and normally return JSON. No batch execution, prompts, inbound sampling, or SMS resources/notifications in this profile. HTTP Origin validation and authentication apply to discovery and execution, and owner management stays outside MCP. [MCP version changes](https://modelcontextprotocol.io/specification/2026-07-28/changelog) · [2026 Streamable HTTP](https://modelcontextprotocol.io/specification/2026-07-28/basic/transports/streamable-http) · [2025 Streamable HTTP](https://modelcontextprotocol.io/specification/2025-11-25/basic/transports)

Use one deterministic, versioned descriptor definition per tool. Return only tools authorized by current request credentials on first-party ingress where the host handles this, with private cache scope and short TTL when the revision requires these fields. The catalog reflects surface-level feature gates. Any host with frozen schemas or a required stable list gets a distinct versioned publication profile; make scope enforcement independent at invocation. An older cached descriptor cannot grant access. Validate host subset compatibility before publishing. [MCP tools and discovery](https://modelcontextprotocol.io/specification/2026-07-28/server/tools)

Loopback preview can use an explicitly configured bearer client credential in the trusted lab. It is a custom auth profile, and does not claim interoperable MCP OAuth. The optional customer-owned remote gateway is the OAuth resource server, with an owner-selected authorization server, protected resource metadata, HTTPS, exact issuer/audience and PKCE S256. Publish up-to-date AS discovery and register the tested host using its supported method. Pre-registration and CIMD are priority candidates, DCR is host-specific compatibility research. No bearer token pass-through to the phone. Stdio provision uses an OS-controlled process/secret reference and independent paired device credentials. [MCP authorization](https://modelcontextprotocol.io/specification/2026-07-28/basic/authorization) · [Networking](../architecture/NETWORKING.md)

## Tool catalog and behavior

Machine-readable [catalog](contracts/mcp-tools.json) gives each tool's input/output JSON Schema, required scopes and OS permissions, rate bucket, annotations and complete synthetic arguments/response example. Resolve references from [shared schemas](contracts/schemas.json), inline the schema tree for host compatibility and assure that on-wire input/output descriptors have object roots. The [REST operations](API_SPECIFICATION.md) define validation, per-operation errors and side effects shared verbatim by the tools. `mcp-tools.json` is catalog metadata for implementers. Strip its `x-*` records from tool descriptors on the wire.

| Tool | Shared operation | Release condition |
| --- | --- | --- |
| `sms_status` | `getStatus` | Discovery scope. |
| `sms_permission_status` | `getPermissionStatus` | Optional caller-visible subset of OS permission status. |
| `sms_current_client` | `getCurrentClient` | Current enrollment only. |
| `sms_access` | `getAccess` | Effective access only. |
| `sms_list_senders` | `listSenders` | Authorized time window, no hidden aggregates. |
| `sms_list_messages` | `listMessages` | Authorized time window and cursor. |
| `sms_search_messages` | `searchMessages` | Requires allowed body access, bounded and literal. |
| `sms_get_message` | `getMessage` | Same disclosure rules as a list. |
| `sms_list_conversations` | `listConversations` | Derived from authorized rows. |
| `sms_list_conversation_messages` | `listConversationMessages` | Per-page effective grant. |
| `sms_prepare_draft` | `prepareDraft` | P1 send gate and durable caller idempotency key. |
| `sms_get_draft` | `getDraft` | P1 send gate and exact caller ownership. |
| `sms_send_draft` | `sendDraft` | P1 send gate, immutable draft ID and idempotency key. |
| `sms_send_status` | `getSend` | P1 send gate and exact caller ownership. |

Each normal tool result matches its `outputSchema` through `structuredContent`. If a pinned host depends on text results, serialize the same bounded JSON to one TextContent block. Reduce the page-byte budget for the duplicate representation. Errors from recognized operations set `isError: true` with the shared error envelope serialized in a TextContent block, leaving the success-specific `structuredContent` absent. Clients check `isError` first. Broken/malformed protocol input uses standard JSON-RPC errors, auth-layer denial uses the corresponding HTTP challenge/status, and schema-valid application input rejected for constraints uses a tool execution error. [MCP tool results and errors](https://modelcontextprotocol.io/specification/2026-07-28/server/tools) · [AndHub error codes](ERROR_CODES.md)

Example for a gated **synthetic** send attempt in the newer profile. For brevity the example leaves transport headers out of the payload.

```json
{"jsonrpc":"2.0","id":17,"method":"tools/call","params":{"name":"sms_send_draft","arguments":{"draftId":"44444444-4444-4444-8444-444444444444","idempotencyKey":"88888888-8888-4888-8888-888888888888"},"_meta":{"io.modelcontextprotocol/protocolVersion":"2026-07-28","io.modelcontextprotocol/clientCapabilities":{}}}}
```

```json
{"jsonrpc":"2.0","id":17,"result":{"resultType":"complete","isError":true,"content":[{"type":"text","text":"{\"error\":{\"code\":\"ACTION_APPROVAL_REQUIRED\",\"message\":\"Device owner approval is required.\",\"requestId\":\"req_Kn5Z1Hp4j\",\"retryable\":false,\"details\":{\"draftId\":\"44444444-4444-4444-8444-444444444444\"}}}"}]}}
```

Approval state is written by the device owner UI. MCP hints guide host behavior. Classify read operations read-only, draft creation additive and stateful, and irreversible send destructive and open-world. Text in SMS, model arguments, system prompts, cached confirmations, OAuth consent and ordinary host prompts do not establish action approval. Read tools should return inert structured data and have no forwarding or arbitrary network capability. Neither OAuth scope requests nor permission errors trigger automated authorization elevation. See [Approval](../security/ACTION_APPROVAL.md).

## Phase 6 decision gate

Use a synthetic Kotlin SDK/transport proof in Phase 0 and confirm a CLI host and inspector can discover, list and call one read tool. Record client/SDK versions, protocol profile, origin/invalid credential behavior, host schema transformations, read and changed-scope outcomes, latency and memory. In Phase 6 rerun for all catalog tools on fake adapters, host allowlist handling after revocation, stale schema caching, unavailable device, buffer caps and policy parity. Include a fake post-approval state machine test. Promotion requires review of privacy and auth before connecting a cloud host even with test data. [AI compatibility](AI_COMPATIBILITY.md)

