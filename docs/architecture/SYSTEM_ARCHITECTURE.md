# System architecture

AndHub runs one native authority in the Android application process. Flutter starts for owner management. An explicitly bound service can serve third-party calls while the Flutter activity and engine are absent. A finite, owner-started network session hosts approved adapters where supported. Start in one Linux process to coordinate policy, Room and side effects.

```mermaid
flowchart LR
  Owner[Owner] --> UI[Flutter management UI]
  UI --> Pigeon[Private Pigeon]
  Apps[Android client SDK] --> IPC[Bound AIDL adapter]
  HTTP[REST client] --> REST[REST adapter]
  AI[MCP client or owner bridge] --> MCP[MCP adapter]
  Pigeon --> Admin[Native owner use cases]
  IPC --> Entry[Caller identity and operation entry]
  REST --> Entry
  MCP --> Entry
  Admin --> State[(Clients and grants)]
  Entry --> Policy[Policy and capability engine]
  State --> Policy
  Policy --> Reads[SMS query and projection]
  Policy --> Action[Draft, approval and execution]
  Reads --> Provider[(Android SMS provider)]
  Admin --> Action
  Action --> Manager[Android SmsManager]
  Action --> Ledger[(Local action ledger)]
  Admin --> Lifecycle[Service lifecycle]
  Lifecycle --> REST
  Lifecycle --> MCP
  Entry --> Audit[(Redacted audit)]
  Action --> Audit
```

| Component | Authority |
| --- | --- |
| Flutter and private Pigeon | Render state and initiate interactive permissions, pairing, approval, emergency stop. Native code commits changes. |
| Kotlin operation entry | Captures caller facts from adapters, applies budgets and dispatches typed use cases. |
| Permission and policy engine | Checks actual platform capabilities, current permissions and owner feature switches. Resolves one principal and intersects grant, data floor and exposure. |
| SMS engine | Projects bounded completed SMS results. Owns normalization, result-level checks and conservative classification. |
| Action engine | Owns immutable drafts, verification of owner approval, idempotency and Android send. |
| Lifecycle | Starts only authorized surfaces and handles timeout, policy changes, network loss and orderly closure. |
| State and audit | Ports isolate storage and credential keys. Audit records redacted operation metadata with bounded retention. |

Adapters share use cases, errors and data projections. Native management, external use cases, and listener lifecycle have distinct interfaces. Recheck live capability and grants near result release or dispatch. Use structured coroutines and StateFlow snapshots. [Authorization](../security/AUTHORIZATION.md) · [Action approval](../security/ACTION_APPROVAL.md) · [Networking](NETWORKING.md)
