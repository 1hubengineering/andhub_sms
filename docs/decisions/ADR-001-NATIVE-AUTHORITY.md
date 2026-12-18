# ADR 001 · Native authority and Flutter management

**Status:** Proposed · **Date:** 14 December 2026 · **Review:** project owner and Android maintainer

Use one native Kotlin authority assembled in the Android app, accessed through internal Pigeon and separately through external adapters. Use Flutter for owner management. Keep domain models independent of UI, DB and wire/generated types. Start in the same app process and measure native behavior after the Flutter engine is gone.

The owner can reuse Flutter experience. Provider/role/permission checks and Binder caller identity are naturally Android responsibilities. A Dart-hosted server couples lifetime to engine startup and duplicates part of native policy unless the call crosses into Kotlin. Native-only Compose reduces the UI dependency but would set aside Flutter experience and anticipated reuse. A separate native process requires new migration/transaction/IPC coordination.

**Gate:** P0-03 proves private interop and a headless two-app bind. P0-07 measures actual footprint. Revisit engine lifecycle and process layout if the measured cost violates budgets. [System design](../architecture/SYSTEM_ARCHITECTURE.md)

**Phase 0 evidence (15 December 2026).** The Pixel 4 fixture exercised Pigeon and a same-process Binder service with the Flutter engine destroyed, then rebound after process death. Unrecognized package, signer mismatch and shared-UID cases were denied. [P0-03 evidence](../research/P0-03_NATIVE_INTEROP.md)
