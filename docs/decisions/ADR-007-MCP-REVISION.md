# ADR 007 · Certify an MCP profile and host tuple

**Status:** Proposed · **Date:** 14 December 2026 · **Review:** integration and security maintainers

Use Streamable HTTP with an official Kotlin SDK where the Android, lifecycle and conformance spike passes. Select a dated protocol revision per supported server profile and publish its certified host/client, account, capabilities, transport and auth evidence. Compare the released 2026-07-28 profile with SDK/host support and 2025-11-25 as a candidate compatibility baseline. The profiles differ in discovery, sessions and request metadata. Treat them as explicit profiles.

Host confirmation is supplemental. Device review remains authoritative. A desktop standard-I/O adapter is optional if a verified first host needs it, with no direct Android permission authority and no broad synthetic/personal data retention. If no end-to-end profile passes, hold MCP while preserving native and REST readiness.

**Gate:** P0-05, P0-06, P6-01 and P8-04. Add P6-02 and P8-03 before advertising action tools. [MCP specification revision change](https://modelcontextprotocol.io/specification/2026-07-28/changelog) · [AndHub MCP specification](../integration/MCP_SPECIFICATION.md)

**Phase 0 evidence (15 December 2026).** Kotlin SDK 0.16.0 with Ktor CIO 3.6.2 negotiated the legacy `2025-11-25` profile on the API 37 Pixel 4 AVD. `2026-07-28` stateless discovery returned HTTP 400. Official Inspector CLI 2.19.0 passed fixture read, invalid-credential and reconnect checks. Continue treating `2025-11-25` as a local development candidate. Keep external compatibility and send off pending a certified host, authenticated deployment profile and device-side approval test. [Transport trial](../research/P0-05_LOOPBACK_TRANSPORT.md) · [Inspector trial](../research/P0-06_MCP_CLIENT_TRIAL.md)
