# ADR 013 · Android client resync candidate

**Status** — Synthetic sample experiment · **Date** — 16 December 2026 · **Decision owner** — Project owner and SDK maintainer

Use explicit, bounded pull for the next client integration. The signed Android sample opens a new SDK connection and restarts from page one, with a finite row and continuation budget. It returns typed access, service and cursor outcomes and performs no background recovery. Keep the native Binder service authoritative for caller identity, scoped output and revocation.

A Flutter partner that needs a wrapper can use a dedicated Pigeon contract over the existing Kotlin SDK. Define versions, typed errors, the cancellation boundary, ownership of connection close and the Android-only result in the wrapper. The private Pigeon owner API stays inside AndHub. React Native can use the same Kotlin SDK through its native module if a partner justifies the additional runtime and maintenance. [Flutter platform channels](https://docs.flutter.dev/platform-integration/platform-channels) · [Client SDK](../integration/CLIENT_SDK.md)

If pull proves insufficient, research bounded change hints with no message payload. Consumer death, revocation, queue overflow and generation rollover must close the subscription or signal an explicit resync. A callback is an advisory hint, and a fresh authorized pull is required. Keep polling and callbacks out of the baseline while structured partner requirements and stable channel ABI are pending. [Phase 10 evidence](../../PROJECT_STATUS.md#phase-10-evidence)
