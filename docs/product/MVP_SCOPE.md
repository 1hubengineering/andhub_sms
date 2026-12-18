# Release scope

| Priority | Features |
| --- | --- |
| **MVP** | Verified Android installation and grant path, private owner setup, per-app pairing/revocation, offline authenticated native read, sender groups and time/field scopes, recent/history paging and bounded search, inbox/completed sent where supported, status, redacted audit, pause/revoke, minimal Kotlin client and synthetic demo. Authenticated loopback REST may ship as a labeled preview after its gate. |
| **P1** | Device-approved draft/send/reply, explicit SIM handling, send journal, completed management/explorer screens, certified MCP host/transport preview, separately paired protected LAN, optional Flutter wrapper if demand is demonstrated. |
| **P2** | Customer-operated desktop/remote bridge, prototype anonymous local profile subject to owner approval, further SDKs, optional event-driven sync, additional localization after translation review. |
| **Future research** | Unrestricted or unattended sending, broad anonymous access, AppFunctions/assistant enrollment, non-Android import/compose experiences and alternative distribution. |

The MVP passes when an independently signed sample client queries only its authorized synthetic data from the device with internet disabled. Revocation and emergency pause stop new requests and prevent subsequent response content once the core observes the change. A retail-install grant failure blocks a real-inbox MVP release on that channel. A synthetic-only preview should say so in its capability output and onboarding.

Name verified installations and devices in release notes. Keep optional transports, sends and provider-specific templates gated until their tests pass.
