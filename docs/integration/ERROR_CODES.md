# Error codes

The v1 error vocabulary applies to every device adapter. A response may include a synthetic request ID that the owner can compare with the local audit record. Error messages are short sanitized English strings for developers. Interfaces translate `code` to localized text. Relays, HTTP edge layers and SDKs may produce the documented origin-specific errors. Never include SMS content, recipients, query terms, token fragments, hidden resource identifiers, stack traces or raw provider errors.

## Error object

```json
{"error":{"code":"OS_PERMISSION_REQUIRED","message":"Device permission required.","requestId":"req_Kn5Z1Hp4j","retryable":false,"details":{"permission":"READ_SMS"}}}
```

The [JSON Schema](contracts/schemas.json) defines the envelope. REST errors from the API use `application/json` and the HTTP status below. AIDL returns the same domain envelope for authorized transactions, with SDK translation of transport exceptions. MCP uses HTTP-layer errors for transport authentication and JSON-RPC errors for malformed envelopes, unknown methods and unknown tools. Failures inside a recognized tool are returned as a tool result with `isError: true` and the application envelope. See [MCP](MCP_SPECIFICATION.md).

| Code | HTTP | Conditions and recovery |
| --- | --- | --- |
| `INVALID_REQUEST` | 400 | Invalid type, duplicate/unknown field or parameter, Unicode, range, UUID, query or idempotency syntax. Fix the request. |
| `INVALID_CURSOR` | 400 | Cursor malformed, wrong caller/query, expired, or invalidated by a policy revision. Restart the original query without the cursor. |
| `AUTH_REQUIRED` | 401 | This surface requires a credential. Configure authentication and follow its challenge. |
| `INVALID_CREDENTIAL` | 401 | Credential invalid, expired, rotated or revoked. Same response for each case to avoid a credential oracle. |
| `ACCESS_DENIED` | 403 | Recognized client lacks the operation, or a policy denies an explicitly proposed new recipient. |
| `FEATURE_DISABLED` | 403 | Granted operation is disabled for this listener, build, or device. No caller recovery. |
| `OS_PERMISSION_REQUIRED` | 403 | Authorized operation requires currently missing Android permission. The owner controls remediation in AndHub. |
| `OS_PERMISSION_REVOKED` | 403 | Same recovery when the service can establish that a previously observed grant was revoked. |
| `NOT_FOUND` | 404 | Resource missing, hidden by sender/date/classification restrictions, or belongs to another client. Response is intentionally identical. |
| `UNSUPPORTED_VERSION` | 404 | REST path uses an unsupported major version. Inspect installed versions through the owner or client documentation. MCP version errors follow its own protocol. |
| `ACTION_APPROVAL_REQUIRED` | 409 | Authorized draft is pending approval. Phone owner reviews the immutable draft. May include this caller's approved-to-disclose draft ID. |
| `ACTION_EXPIRED` | 409 | Draft is expired or cancelled. Create a new draft with explicit intent. |
| `IDEMPOTENCY_CONFLICT` | 409 | Same idempotency key, different canonical request. Never generate a replacement key to work around an ambiguous send. |
| `SIM_UNAVAILABLE` | 409 | Bound subscription absent or ineligible before dispatch. A changed SIM requires a new draft. |
| `SIM_SELECTION_REQUIRED` | 409 | No owner-configured eligible route resolves to one SIM. The owner chooses in AndHub before a draft can be prepared. |
| `PAYLOAD_TOO_LARGE` | 413 | Request exceeds the input byte budget. Reduce input. |
| `UNSUPPORTED_MEDIA_TYPE` | 415 | JSON endpoint received the wrong Content-Type or request encoding. |
| `RATE_LIMITED` | 429 | Caller, receiver, route, or device quota exceeded. Observe capped `Retry-After` and keep the same idempotency key. |
| `INTERNAL_ERROR` | 500 | Unexpected safe error. Use request ID for local troubleshooting. Inspect send state before further action. |
| `UNSUPPORTED_PLATFORM` | 501 | Device/build lacks required telephony implementation. Discover capabilities. |
| `SERVICE_BUSY` | 503 | Concurrency or work budget is temporarily exhausted. Bounded retry for safe reads only. |
| `SERVICE_PAUSED` | 503 | Known paused service on a still reachable ingress. Owner resumes explicitly. |
| `UPSTREAM_UNREACHABLE` | 503 | Optional bridge reachable, configured phone route unreachable. Safe reads may retry. |
| `DEADLINE_EXCEEDED` | 504 | Ingress received request and its bounded execution deadline expired. For send, reconcile under the same draft and original key. |
| `SERVICE_UNREACHABLE` | — | Client-side bind failure, DNS/TCP/TLS error, refusal or no connection was established. Use bounded backoff for reads and preserve any write key. |
| `UNSUPPORTED_CLIENT_VERSION` | — | Native binder ABI has no mutually supported contract or failed negotiation. Update the client SDK or app. |
| `SEND_OUTCOME_UNKNOWN` | — | Accepted action reports `state: outcome_unknown`, or SDK lost the call after possible acceptance. Query existing status or recover with the same send key. Surface uncertainty to the owner and avoid automatic resubmission. |

Validation before acceptance does not create an action. A received `503` or `504`, disconnect, Binder death or transport cancellation may leave a write's acceptance unknown. A status result with `state: failed` means the device has definitive evidence that no segment was submitted. A multipart partial result is `outcome_unknown`. `submitted` means positive Android sent results for all segments. Carrier and recipient delivery remain unconfirmed by this API.

Allowed `details` fields are `permission`, `draftId`, `actionId` and `retryAfterSeconds`. Current known codes are documented above. Preserve unfamiliar codes and show a safe generic error. For pre-routing infrastructure failure there may be no server request ID or JSON envelope.

