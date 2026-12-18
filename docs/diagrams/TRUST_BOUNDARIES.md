# Trust boundaries

Every request entering the device uses the same native policy and SMS engine. A customer-operated bridge authenticates upstream callers and presents a distinct scoped device credential. Redact and project allowed results before crossing out of the native device boundary.

```mermaid
flowchart LR
    subgraph client["Untrusted clients and content"]
        A["Installed Android partner app"]
        L["Local REST or MCP client"]
        H["Third-party app or cloud AI host"]
        T["SMS sender and cellular network"]
    end
    subgraph estate["Optional customer-operated infrastructure"]
        B["Bridge and OAuth boundary"]
    end
    subgraph phone["Android device and owner boundary"]
        subgraph package["AndHub sandbox"]
            U["Private owner UI"]
            I["Exported AIDL adapter"]
            N["Optional bounded HTTP adapter"]
            P["Native policy and operation handlers"]
            M["Native SMS engine"]
            J["Encrypted draft fields and bounded audit"]
        end
        subgraph os["Android OS boundary"]
            Z["Android system permissions and package identity"]
            D["Canonical SMS provider"]
            S["SmsManager"]
            K["Android Keystore"]
        end
    end
    A -->|"Binder identity"| I
    L -->|"Paired bearer on loopback or eligible LAN"| N
    H -->|"Authorized TLS session and OAuth"| B
    B -->|"Authorized protected route with separate device credential"| N
    U -->|"Private settings, revocation and approval"| P
    I --> P
    N --> P
    P -->|"Check Android state and verified identity"| Z
    P -->|"Allowed operation, projected response"| M
    P <-->|"Policy and action records"| J
    J <-->|"Protected keys"| K
    M <-->|"Authorized provider query"| D
    M -->|"Approved dispatch"| S
    T -->|"Untrusted inbound SMS"| D
    S -->|"Outbound SMS"| T
```

- No SMS data reaches the connector's developers through normal operation. Client consent and transport authentication cannot constrain a downstream system's use of data it already received.
- Browser callers, network neighbors and other installed apps are untrusted. The local transport limits reach, while owner policy limits access.
- The OS permission boundary is enforced at native operations. The UI confirmation and independent dispatch ledger are the only launch-phase send approval authority.
- Availability and acknowledgment depend on Android lifecycle, subscription and carrier. A callback supplies evidence about dispatch. Recipient identity and settlement require separate authoritative evidence.
