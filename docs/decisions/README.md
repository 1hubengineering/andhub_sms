# Architecture decision records

| ADR | Status | Scope |
| --- | --- | --- |
| [001 Native authority](ADR-001-NATIVE-AUTHORITY.md) | Proposed | Flutter management and a standalone Kotlin core |
| [002 Distribution and platform baseline](ADR-002-ANDROID-BASELINE.md) | Proposed | Android first, legitimate installer/test gates |
| [003 Transport and exposure](ADR-003-TRANSPORT-EXPOSURE.md) | Proposed | Native, loopback, protected LAN, owner-operated bridge |
| [004 Access policy](ADR-004-ACCESS-POLICY.md) | Proposed | Principal identity, grants, anonymous access |
| [005 Action approval](ADR-005-ACTION-APPROVAL.md) | Proposed | Owner proof, immutability, durable sends |
| [006 Data minimization](ADR-006-DATA-MINIMIZATION.md) | Proposed | Provider source, storage, exports |
| [007 MCP revision](ADR-007-MCP-REVISION.md) | Proposed | Profile certification and fallback |
| [008 Synthetic pairing state](ADR-008-SYNTHETIC-PAIRING.md) | Proposed | Versioned fixture grants and process-local redacted audit |
| [009 Synthetic Android IPC](ADR-009-SYNTHETIC-ANDROID-IPC.md) | Verified debug preview | Bound service and verified sample installations |
| [010 Synthetic loopback HTTP](ADR-010-SYNTHETIC-HTTP-LOOPBACK.md) | Verified debug preview | Foreground debug lease and bounded localhost reads |
| [011 Synthetic MCP loopback](ADR-011-SYNTHETIC-MCP-LOOPBACK.md) | Verified debug preview | Dated Streamable HTTP, shared fixture operations and localhost-only acceptance |
| [012 Customer-operated bridge](ADR-012-OWNER-BRIDGE-CANDIDATE.md) | Local feasibility only | Desktop localhost, paired link and separate OAuth resource |
| [013 Android client resync](ADR-013-ANDROID-CLIENT-RESYNC.md) | Synthetic sample experiment | Explicit bounded pull, wrapper and event gates |
| [014 iOS and AppFunctions](ADR-014-PLATFORM-EXTENSION-CANDIDATES.md) | Feasibility reviewed | Platform and region eligibility, caller gates |
| [015 Anonymous reads and unattended sends](ADR-015-ANONYMOUS-AND-UNATTENDED-CANDIDATES.md) | Hold pending owner decision | Read scope and abuse tradeoffs, distinct send gate |
| [016 Signed Android inbox acceptance build](ADR-016-ANDROID-READ-TRIAL.md) | Verified on one Samsung trial | Synthetic read-only permission, update and revocation acceptance |
| [017 Independent synthetic query grants](ADR-017-SYNTHETIC-QUERY-GRANTS.md) | Owner-authorized debug preview | Same-device review, shared scope, and explicit full verification-message disclosure |
| [018 Android inbox query trial](ADR-018-ANDROID-INBOX-QUERY-TRIAL.md) | Owner-authorized local candidate | Android provider reads, exact lab fixtures and a read-only Binder release variant |
| [019 Query proposals and scoped acceptance](ADR-019-QUERY-PROPOSAL-AND-ACCEPTANCE.md) | Owner-authorized local testing | Installation-bound requested scope and transport-level acceptance |
| [020 Contact and sender selection](ADR-020-CONTACT-SENDER-PICKER.md) | Owner-authorized inbox query trial | Local exact-address selection and approval |
| [021 Read-only Android inbox beta](ADR-021-READ-ONLY-INBOX-BETA.md) | Owner-authorized local acceptance | One pinned Android client and bounded incoming SMS |

New records name status/date, decision owner, motivating evidence, alternatives, consequences, fallbacks, and the gate that makes the decision effective. Superseding records link both ways. Proposals guide spikes and may be revised with evidence. Record production acceptance and the supported slice only after gates pass.
