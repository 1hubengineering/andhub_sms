# Product requirements

Release priority is in [MVP scope](MVP_SCOPE.md). Differences from the original intent require owner review and are tracked in the [master plan](../../MASTER_PLAN.md).

| ID | Requirement | Observable check |
| --- | --- | --- |
| REQ-01 | Free open-source software, no billing, mandatory account, AndHub backend, or analytics. | Clean offline install and local integration with no AndHub identity or network calls. |
| REQ-02 | Keep the original SMS source on Android. Support bounded incoming and completed outgoing SMS history, recent reads and sender/date/search filters. | Old and recent fixtures paginate without copying the inbox. |
| REQ-03 | Provide reusable Android IPC, REST and MCP access through one policy. | Equivalent decisions and projections for authorized calls on implemented adapters. |
| REQ-04 | Owners manage feature-specific OS permissions locally. | Denial is structured and noninteractive for external clients. Unreachable transports fail at the caller. |
| REQ-05 | Owners independently register, restrict, expire, rotate and revoke clients. | Two clients with distinct grants have disjoint access. Revocation invalidates old credentials and cursors. |
| REQ-06 | Separate caller authentication, operation access, data scope, exposure and action approval. | Test all dimensions independently and enforce their intersection. |
| REQ-07 | Support authenticated, explicitly open, and custom access concepts. | Modes A and C use per-client policy. Resolve the Mode B mismatch through OWN-03 before implementation. |
| REQ-08 | Authorized reads proceed without repeated approval. Sends require verifiable action-specific approval by default. | Exact recipient, message, selected SIM and expiry bind to an immutable action with replay-safe execution. |
| REQ-09 | Support preparing, sending and replying where Android and SIM capability allow. | Replies from supported number addresses derive and validate recipient and SIM, rejecting ambiguity. |
| REQ-10 | Business apps integrate directly; AI remains optional. | Offline native expense client uses the same policy as other integrations. |
| REQ-11 | Treat SMS as untrusted and protect codes and sensitive fields. | Denied content stays out of bodies, snippets, counts and status. SMS text cannot change or approve actions. |
| REQ-12 | Make data destination, service state and exposure understandable and revocable. | Owner sees active access and expiry, can pause or revoke, and gets appropriate recovery guidance. |
| REQ-13 | Optimize for affordable Ethiopian devices and variable connectivity. | Verify on lab tiers with offline owner/Binder workflows and explicit SIM handling. |
| REQ-14 | Prepare for Amharic and Afaan Oromo and accessible operation. | ARB extraction and pseudo-localized small-screen, large-font and TalkBack checks. |
| REQ-15 | Represent platform and channel capability differences. | Document device, route and channel evidence. Unsupported behavior is explicit. |
| REQ-16 | Give owners auditable activity with minimal retention and safe diagnostics. | Audit filters and local deletion work. Diagnostics omit bodies, credentials and full addresses. |

Product constraints apply alongside [legal and store rules](../security/REGULATORY_AND_PLATFORM_COMPLIANCE.md).
