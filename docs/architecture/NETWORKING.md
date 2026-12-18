# Networking and connection lifecycle

The phone always controls its listener, channel enablement, credential issuance and SMS result scope. Fresh install has no TCP listener. Authenticated Binder is the first release path and does not require internet access. REST and MCP are optional native adapters of the same Kotlin use cases and policy gate. No Flutter engine is needed to own a listening socket or process a request.

| Deployment | Scope | Priority and gate |
| --- | --- | --- |
| Same-device Android Binder | No TCP socket. Signed enrolled third-party package in the same profile. | MVP, Phase 4 identity/capability tests. |
| Explicit loopback HTTP | Fixed loopback listener on IPv4 `127.0.0.1` and optional independently verified IPv6 `::1`. Authenticated on-device native clients. | Fixture POC in Phase 0. Real SMS loopback conditional after lifecycle, isolation, policy and local credential tests. |
| Paired TLS LAN/private ingress | Owner approves named peers and confirms local trust before opening the selected private-interface listener. Wi-Fi subnet status is reachability only. | P1, TLS + pairing + OEM/OS lifecycle gates. |
| Customer-owned desktop bridge | Desktop stdio MCP tool process or localhost HTTP endpoint talking to phone over explicitly paired private link. | P1+ transport/host experiment. Desktop localhost is not phone localhost. |
| Customer-owned HTTPS bridge | Public server address terminates at customer gateway. OAuth provider/resource boundary and per-installation outbound authenticated device channel. | P2 research, owner approval, onward transfer and protocol compatibility gates. |
| Public phone socket | Direct NAT forwarding, UPnP, port mapping and public interface listener have no supported configuration. | Out of scope for the planned releases. |

## HTTP ingress

Reject unexpected `Host` including DNS aliases on phone loopback and reject unapproved browser `Origin` by exact scheme, host and port when present. Native clients may omit Origin. Reject wildcard binds and forwarded identity or origin headers at the phone. Disable wildcard CORS, plaintext credentials off loopback, unauthenticated discovery, cookie-based implicit credentials, browser auto-discovery and NAT traversal. Treat nearby apps as untrusted because loopback is reachable to eligible processes, not a UID security boundary. DNS-rebinding, reflected-origin, connect-from-LAN, IPv6 wildcard and privilege-revocation tests are required. [MCP transport guidance](https://modelcontextprotocol.io/specification/2026-07-28/basic/transports/streamable-http)

The initial loopback proposal uses explicit bearer enrollment and a numeric address. Android-client cleartext exceptions, if required for development, must be scoped to the reviewed loopback path and reviewed in the final merged manifest. Phase 0 must establish whether a production local transport can provide an acceptable server-identity guarantee against port pre-emption by a malicious app. Pin a paired local TLS identity or keep the loopback transport fixture-only if that risk remains. Do not expose a privileged connector port or credential to an arbitrary browser page.

Paired LAN requires manually verified pairing proof, a server-authenticated TLS channel using a pinned paired key or an explicitly trusted authority, and per-client application credentials. Starting without a matching validated private interface fails closed. On interface or certificate rotation close/drain the listener, invalidate channel authentication as needed, then explicitly re-establish owner-configured pairing. No arbitrary hostnames in a PIN/QR bootstrap. Cert fingerprint and enrollment proof must be bound to the actual channel. Version the endpoint and pin policy separately from the login secret. Test IPv4/IPv6, access point isolation, guest Wi-Fi, tethering, roaming and untrusted interfaces. No LAN availability guarantee on mobile networks.

## Owner-operated bridge

```mermaid
flowchart LR
  subgraph H["Caller or selected AI provider"]
    C["MCP / REST client"]
  end
  subgraph G["Owner-operated ingress"]
    O["OAuth AS"]
    B["MCP resource server / REST gateway"]
  end
  subgraph D["Phone trust boundary"]
    T["Native connection manager"]
    P["Current per-client policy"]
    S["OS SMS provider"]
  end
  C -->|"Delegated token"| O
  C -->|"HTTPS, gateway-audience token"| B
  T -->|"Outbound authenticated channel"| B
  B -->|"Mapped operation over channel"| T
  T --> P
  P --> S
```

The owner creates a bridge enrollment with explicit per-connection and per-consumer phone grants. A bridge may be an OAuth resource server with a separately deployed owner-selected authorization server. Validate issuer, resource/audience and scope at the gateway and map the authenticated consumer to a particular local enrollment over the paired device link. Phone persistence of policy, approval and revocation remains authoritative. Host audience tokens never become device bearer credentials. Channel credentials and consumer grants are independently revocable; a compromised bridge must not gain another consumer's grants through an unrestricted device master token. Require authenticated channel binding, bounded replay windows and unique request IDs. Test compromised bridge, token passthrough, consumer swaps, stale grants and owner emergency stop. [MCP authorization](https://modelcontextprotocol.io/specification/2026-07-28/basic/authorization) · [MCP security best practices](https://modelcontextprotocol.io/specification/2026-07-28/basic/security_best_practices)

A bridge may see plaintext authorized data when it terminates protocol encryption. Run a minimal gateway with no SMS body storage, request-body logging, analytics, buffer retention after deadline, or offline queues for sends. Show the exact destination and trust operator in the owner UI. Customer networks and providers may retain their own logs or replies. No operator-controlled AndHub relay or DNS account is needed. Verify approach, operating cost, certificates, Android lifecycle and Ethiopian cross-border implications before promoting this research. [Privacy](../security/DATA_PRIVACY.md) · [Regulatory and platform compliance](../security/REGULATORY_AND_PLATFORM_COMPLIANCE.md)

A private overlay/VPN is appropriate only when both peers can join the private network. It validates a device/network hop, and application authorization still applies. A cloud host such as Claude is not a member of the owner's overlay by default. OpenAI's Secure MCP Tunnel is a separate optional provider-controlled route where a reachable customer-side process uses outbound HTTPS and returns MCP responses through the provider. It is not a general client transport; lab only pending the host or owner choice. [Secure MCP Tunnel](https://developers.openai.com/api/docs/guides/secure-mcp-tunnels) · [Cloudflare Tunnel](https://developers.cloudflare.com/cloudflare-one/networks/connectors/cloudflare-tunnel/) is an alternative reference for a managed outbound ingress, with independent operator and TLS trust to assess.

## Lifecycle and recovery

Use `stopped`, `starting`, `running`, `degraded`, `stopping` and `blocked` for the owner service UI. Default is stopped, owner initiates and selects reachability, interface and duration. For a tested long-running mode, the Android lifecycle gate must identify a truthful foreground service type, background-start eligibility and an owner-visible notification/stop action. Build an owner-active foreground/UI-only fallback. WorkManager is for deferrable cleanup, not persistent sockets or command execution. Do not promise launch at boot, keepalive after force stop, wakeup on network request, or unlimited operation after screen lock. [Android foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types) · [Android foreground service start restrictions](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start)

Connection loss closes affected sessions and invalidates transport/auth caches. Do not accept new actions while disabled or inject retries into an action dispatcher. Apply short connect/read deadlines, bounded active work and jitter with caps for idempotent queries. Device recovery loads policy, revocation and any dispatch state before accepting new work. A lost client response after possible send acceptance is reconciled through the existing draft/action. Reconnect must not resubmit to Android. If network availability is intermittent, capability and diagnostic state should describe what still works on-device while the remote route is unreachable.

