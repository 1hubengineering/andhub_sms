# Device-reviewed send

```mermaid
sequenceDiagram
  participant C as Paired client
  participant N as Native action engine
  participant U as Owner review UI
  participant S as Android telephony
  C->>N: Prepare exact recipient, body and route
  N-->>C: ID and pending approval
  U->>N: Fetch exact local review
  U->>N: Record owner decision bound to draft
  C->>N: Execute approved draft with idempotency key
  N->>N: Recheck live grant, expiry and route
  N->>N: Commit unique dispatch claim before radio call
  N->>S: Submit through selected SIM
  S-->>N: Callback if available
  C->>N: Read action status
  N-->>C: Durable outcome or uncertainty
```

A lost callback or crash around submission can leave an unknown outcome. The engine never retries that dispatch automatically. [Action approval contract](../security/ACTION_APPROVAL.md)
