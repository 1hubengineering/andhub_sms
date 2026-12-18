# Authorization and owner access modes

Default installation state is off. An enabled policy is a set of independent requirements for caller, operation, message/recipient scope, network exposure, action approval and resource budget. A policy grant never changes Android permissions.

| Mode | Principal and operations | Data and independent controls |
|---|---|---|
| A — Authenticated | A verified, individually provisioned client receives specified read, draft or send operations. MVP exposes read through Binder. P1 can add authenticated transports and owner-approved sends as gated. | Clients use separate grants, expiration and revocation. Owner selects senders, bounded timeframe, direction and fields. The native approval and content policy still applies. |
| B — Open | The brief asks for every supported operation and sender scope to be reachable anonymously. Recommended release candidate is explicitly enabled, time-limited anonymous read on loopback only, deferred to P2 and subject to owner sign-off. The anonymous grant cannot be used for draft/sending in the proposed release. | Any process reaching the port can read every eligible row in the anonymous connection's scope, potentially across all eligible sender scopes if the owner chooses that reach. Data minimization, sensitivity floor, Android prerequisites and global rate limits still apply. |
| C — Custom | Authenticated clients may be independently read-only, write-only, or read/write with per-operation or per-surface switches. Optional anonymous operation applies only to a supported exposure profile and uses one shared anonymous grant. | Exact sender sets and groups, date and field scope, recipient restrictions, expiration, quotas, revocation and send rules. Default denies apply to newly added operations. |

Local anonymous access is reachable by other apps and services on the same device and may be forwarded by an owner-installed bridge. Anonymous LAN would expose messages to anyone able to connect from that broader network, including compromised peers or unexpected routes. Public anonymous access would expose data to internet callers and make radio abuse and charges possible if sends were enabled. Phone-hosted public exposure has no supported launch path. Keep network selection independent from anonymous/read/write choices. Anonymous identity cannot establish which application acted, or which human approved an action. [Action approval](ACTION_APPROVAL.md), [networking](../architecture/NETWORKING.md).

## Evaluation contract

1. Authenticate where required and select one owner grant. Check adapter, service/session generation, grant expiry/version, platform capability and relevant OS authorization. Resolve principal and capability before returning sensitive status. Combine the feature flag, adapter operation switch, explicit operation scope and read/write classification by intersection.
2. For a scoped read, intersect owner sender identities and groups with caller-selected sender and conversation selectors, direction, half-open date bounds and individually granted fields. A supplied selector outside the grant must yield the same result class as a nonexistent selector, where existence would reveal protected data. Missing sender terms on a request mean all allowed selectors. An empty owner scope means no access. Match numeric, short-code and alphanumeric namespaces independently. Treat owner-approved contact numbers as point-in-time identity selections. A contact name or brand-like sender string carries no identity proof. [Data model](../architecture/DATA_MODEL.md).
3. Reapply rules to the resulting rows prior to returning data and cursors. Scope sender and conversation listings to rows visible to the caller. Make exact message reads indistinguishable for missing and out-of-scope IDs if the operation itself is allowed. Reject content-based search unless the field is authorized and the row may disclose that content. Counts, snippets, page hints, time or response sizes must avoid exposing excluded records beyond residual timing risk. Use bounded scan and deterministic cursor progress on suppressed rows. Never rely on query filters provided by callers for enforcement.
4. For a write, apply recipient allowlist, deny ambiguous routing and unsupported destination classes, require quota availability and enforce the verified approval mode. An enabled write-only client can prepare and send approved messages to its authorized recipients. Resolving a reply from an inbox message additionally requires a read grant and `READ_SMS`. See [API specification](../integration/API_SPECIFICATION.md) for scope keys, bounds and per-operation details.
5. Key cursors to principal, grant/policy version and normalized query. Reject stale cursors after policy changes. Use version barriers before read egress and send claim. On grant changes, invalidate all relevant in-memory and persisted caches and pending confirmation records. Account for dynamic sender-group membership changes as policy changes. Revocation stops future accepted work.

The single evaluator returns an internal decision reason and a permitted data projection, then use cases return adapter-neutral results. Adapter-specific predicates may tighten exposure. Keep native app registration and policies inside the management boundary. Return effective grants scoped to the current caller and reserve the full client roster for the owner.

In the [scoped synthetic preview](../integration/SCOPED_QUERY_PREVIEW.md), a client can receive the full original verification-message text after its owner explicitly turns on **Include verification codes**. All sender, SIM, date, direction, operation and requested-projection limits still apply. A search over a verification row requires the same disclosure permission that a direct body read requires. Other protected and unclassified categories remain withheld.

## Suggested presets and tests

| Preset | Proposed behavior |
|---|---|
| Off | All client ingress denied. Owner can inspect and revoke settings. |
| Selected local apps | Authenticated Binder, specified senders, dates and minimal fields, read only. |
| Financial read | Authenticated client, allowlisted local provider identifiers, known transaction renderings only, suppress unknown message body and recognized secrets. No reply/sending. |
| Approved messaging | Authenticated, specified recipients and SIM, draft plus per-action approval. No read unless granted separately. |
| Local anonymous preview | P2 experiment only. Explicit reachable-app warning, stricter budget, short owner-selected window, read only, emergency stop visible. |

Test every preset through common contract fixtures. Include intersected groups/ranges, expiry, direct-ID and pagination guessing, missing versus revoked Android grant, body search without body scope, concurrent grant mutation, rotated/revoked credentials, masked fields in MCP results, duplicate send keys and emergency stop during provider work.
