# ADR 016 · Signed Android inbox acceptance build

**Status** — Verified on one owner-authorized Samsung trial · **Date** — 16 December 2026 · **Scope** — P2-02 and P9-02

Build an opt-in ARM64 release variant under a separate development application ID. The owner uses the app's Flutter settings to request `READ_SMS`, arm the trial and check one synthetic incoming SMS. The Android adapter queries the inbox with bound exact-body and date predicates. It verifies those constraints again against the result and returns an outcome enum to Flutter. The only data saved is the manufactured marker and its window, so both can survive a normal signed update. The query runs only from the unlocked foreground app and rechecks permission before reporting. There are no read operations for other apps in this variant.

The separate application ID prevents a rehearsal from replacing another AndHub installation. Only the opt-in release source set declares `READ_SMS`. Normal debug and release builds keep their existing permission policy. The trial uses a disposable certificate and the phone's ordinary package installer. If that installer denies the grant, treat the route as blocked. [Android permissions](https://developer.android.com/reference/android/Manifest.permission#READ_SMS) · [Android signing](https://developer.android.com/studio/publish/app-signing)

The fallback is the synthetic on-device demo. General inbox queries, protected-content policy, authorized Binder access to provider rows, representative physical tiers, final signing, and publication each require their existing evidence and decisions. [Data minimization](ADR-006-DATA-MINIMIZATION.md) · [Project status](../../PROJECT_STATUS.md)
