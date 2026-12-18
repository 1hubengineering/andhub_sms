# Deployment

```mermaid
flowchart LR
  subgraph PHONE[Owner Android phone]
    Client[Paired business app]
    Service[AndHub native service]
    Inbox[(Android SMS provider)]
    OwnerUI[Owner management]
    Client --> |Authenticated Binder| Service
    OwnerUI --> |Private Pigeon| Service
    Service --> Inbox
  end
  Desk[Owner desktop or verified LAN client]
  Bridge[Customer operated approved bridge]
  Host[Selected remote host]
  Desk -.-> |Optional paired protected route| Service
  Service -.-> |Optional owner approved connector| Bridge
  Host -.-> |TLS and issuer verified auth| Bridge
```

MVP relies on Binder. Optional paths can carry granted fields across boundaries. The customer's bridge and chosen remote host have separate retention and availability. [Networking](../architecture/NETWORKING.md)
