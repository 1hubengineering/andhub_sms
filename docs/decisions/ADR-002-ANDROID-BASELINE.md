# ADR 002 · Android first and install-channel gates

**Status:** Proposed · **Date:** 14 December 2026 · **Review:** project owner and release maintainer

Target Android first, with API 26 as a measured candidate floor. Support only handset/install combinations demonstrated in Phase 0 and hardened in Phase 8. Check current target SDK rules separately. Use narrowly scoped OS grants. Test clean, legitimate installer paths since restricted SMS permissions depend on installer and OS behavior. A direct signed APK is a hypothesis. Store entitlement and policy eligibility need separate confirmation.

Alternatives include acquiring default SMS role with a genuine full SMS application, or shipping narrower user-mediated import/compose. The former substantially changes scope and needs explicit owner approval and policy review. The latter may be a different product slice if retail access fails. Current iOS features have eligibility and scope restrictions.

**Gate:** P0-02, P0-07, P0-08 and P9-01. If no legitimate retail grant route passes, hold the real-inbox release while preserving fake/demo readiness. [Compatibility](../architecture/PLATFORM_COMPATIBILITY.md) · [Compliance](../security/REGULATORY_AND_PLATFORM_COMPLIANCE.md)

**Phase 0 evidence (15 December 2026).** The earlier Samsung trial verified a signed version 1 install, synthetic row presence and grant/revocation cases. The version 2 retail update stalled. The API 37 emulator verified a bounded synthetic body read. The owner deferred the remaining retail, carrier and hardware trials. Reconfirm the selected installer and the 2027 Android developer verification rollout before distribution. [Retail trial](../research/P0-02_CLEAN_INSTALL_TRIAL.md) · [Platform review](../research/P0-08_PLATFORM_REVIEW.md)
