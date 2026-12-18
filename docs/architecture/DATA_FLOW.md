# Data flows

```mermaid
sequenceDiagram
  participant C as Registered caller
  participant T as IPC, REST or MCP adapter
  participant P as Native policy
  participant E as SMS engine
  participant A as Android SMS provider
  C->>T: Read with selectors
  T->>P: Principal facts and typed request
  P->>E: Effective scope and query budget
  E->>A: Parameterized projection and candidate bounds
  A-->>E: Provider rows
  E->>E: Normalize, authorize and suppress protected data
  E-->>P: Bounded records
  P->>P: Recheck active grant and capability
  P-->>T: Projected page and scoped cursor
  T-->>C: Selected fields
```

Push safe bounds into provider queries and recheck every candidate regardless of OEM query behavior. Suppress before counting, snippets, catalogs or other output. Use a bounded scan and continue using a sealed cursor when appropriate. Keep provider IDs and internal diagnostics private. Bind cursors to caller, query, policy revision and expiry. Overlap incremental time windows and dedupe by ID. Periodic deeper reconciliation is necessary for late or mutated rows.

```mermaid
flowchart LR
  SMS[(Device SMS source)] --> |Rows in memory| Query[Policy-filtered engine]
  Query --> |Granted fields| Consumer[Authorized consumer]
  Consumer --> |Optional onward use| Cloud[Owner-selected external system]
  Query --> |Redacted audit metadata| Audit[(Device audit)]
  UI[Owner UI] --> |Grants and preferences| Config[(Device configuration)]
```

The original SMS store remains on the phone. An authorized consumer may receive granted fields. Its own system controls retention thereafter. [Privacy and retention](../security/DATA_PRIVACY.md) · [Diagram index](../diagrams/README.md)
