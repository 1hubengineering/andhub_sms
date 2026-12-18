# ADR 003 · Explicit transport exposure

**Status:** Proposed · **Date:** 14 December 2026 · **Review:** project owner and security maintainer

Use offline Binder for MVP. Offer a separately gated, owner-started authenticated loopback listener. Ktor CIO is a loopback engine candidate, subject to minified Android tests. Its current server implementation rejects HTTPS connectors. Devices cannot use it to serve cleartext LAN. Paired LAN needs a proven TLS-capable engine and a peer-trust enrollment design. A customer-operated bridge can use an approved connection to the device and its own authorized issuer boundary. No public phone bind, automatic router configuration or vendor relay.

Alternatives include Ktor Netty or another maintained Android-compatible TLS engine if proven, or a separately authorized desktop adapter. A Dart server or Rust runtime adds a second runtime/lifecycle or JNI integration before evidence warrants it. The effect of lifecycle, captive portals, Android network permission and VPN routing is a tested capability.

**Gate:** P0-05, P5-01–P5-03 and P10-01 for the respective paths. Fall back to Binder when a network path fails. [Networking](../architecture/NETWORKING.md) · [Ktor CIO source](https://github.com/ktorio/ktor/blob/3.6.2/ktor-server/ktor-server-cio/common/src/io/ktor/server/cio/CIOApplicationEngine.kt#L212-L217)

**Phase 0 evidence (15 December 2026).** The minified Android fixture served authenticated loopback with the pinned CIO version after narrowly scoped R8 rules for the upstream debugger detector. Keep CIO a loopback candidate. Protected LAN needs its own approved engine, enrollment and lifecycle proof. [P0-05 trial](../research/P0-05_LOOPBACK_TRANSPORT.md)
