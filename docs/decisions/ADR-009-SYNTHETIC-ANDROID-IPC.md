# ADR 009 · Android IPC preview for synthetic reads

**Status** — Verified for the Phase 4 debug preview · **Date** — 16 December 2026

Expose the versioned AIDL bound service in Android debug builds for the two known sample package names. The owner reviews the installed package and signing certificate in the private UI. Store that installation binding with the existing synthetic grant. Capture the Binder UID at each transaction and verify the same Android user, one package, a current single signer, and installation continuity. Enroll again after removal, replacement with a different signer, or an installation stamp mismatch. Previously simulated grants have no Android installation binding. [Android AIDL](https://developer.android.com/develop/background-work/services/aidl) · [ADR 008](ADR-008-SYNTHETIC-PAIRING.md)

The preview uses the Kotlin policy, bounded synthetic read engine and a process-local Binder session. The session ties an authenticated caller to the current pairing generation. The SDK pins the connector signer. Test release eligibility and supported installers separately before exposing the service in release builds. [IPC contract](../integration/ANDROID_IPC.md)

The project owner authorized this preview using separately signed apps on the Pixel 4 emulator. A manifest permission limited to one signer would exclude independent partner apps. A loopback listener would require a separate client identity and network exposure decision. Keeping the service in the debug variant makes the preview independently testable and provides a build-time fallback if the IPC acceptance or release gate is held. [Phase 4](../phases/PHASE_04.md)
