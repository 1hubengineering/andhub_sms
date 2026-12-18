# ADR 012 · Customer-operated bridge candidate

**Status** — Local feasibility only · **Date** — 16 December 2026 · **Decision owner** — Project owner and security maintainer

Keep Android app integrations on authenticated Binder. Use the existing Inspector and a localhost ADB forward to evaluate a desktop client's tool discovery and emergency stop with fixtures. ADB is a development link. It supplies neither a deployment enrollment protocol nor the production peer identity needed for real SMS access.

If a partner host requires stdio, prefer a disposable process started by that desktop host. It may translate MCP framing over a separately approved phone link. Require a fixed enrolled destination, verified peer key, per-consumer device grant and bounded requests. Keep credentials out of tool arguments and logs. Close on peer or grant failure and require active owner enrollment after reset. A desktop host already able to use Streamable HTTP over an approved link needs no stdio adapter. [MCP transports](https://modelcontextprotocol.io/specification/2025-11-25/basic/transports)

For a customer-operated HTTPS gateway, approve the operator and the onward transfer first. The gateway is a distinct resource and validates issuer, audience and scope. The phone uses an outbound authenticated link with individual local grants. A gateway token remains at the gateway, and phone revocation remains authoritative. Validate wrong issuer, wrong audience, bad TLS peer, disconnected device, grant rotation and emergency stop before deployment. The current debug lease cannot satisfy these requirements. [MCP authorization](https://modelcontextprotocol.io/specification/2025-11-25/basic/authorization) · [Networking](../architecture/NETWORKING.md)

Reassess at P10-01 after the channel candidate passes P9-02 and an exact host/operator/link is selected for a new lab. Until then the synthetic localhost fixture and offline Binder provide the available paths. [Phase 10 evidence](../../PROJECT_STATUS.md#phase-10-evidence)
