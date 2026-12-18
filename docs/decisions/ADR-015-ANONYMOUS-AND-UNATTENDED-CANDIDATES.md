# ADR 015 · Anonymous reads and unattended sends

**Status** — Hold pending owner decision · **Date** — 16 December 2026 · **Decision owner** — Project owner and security maintainer

Keep authenticated access as the baseline. Evaluate a possible anonymous profile only after OWN-03. A proposal would need an owner-visible, short-lived loopback read grant with explicit projection, a shared anonymous budget, no body or protected sender data, and a kill switch. Any local process able to reach the listener could act as that anonymous caller. The shared rate limit would constrain volume. Revocation would apply to the entire anonymous profile. A public or LAN ingress decision is outside this candidate.

Keep unattended sending a separate product and policy question. A boolean or host-provided assertion supplies no approval evidence. Any proposal needs a supported immutable action and durable duplicate prevention design, independently reviewed consent and recipient policy, and carrier/installer evidence. A synthetic denial test gives no evidence about dispatch or approval efficacy. [Access policy decision](ADR-004-ACCESS-POLICY.md) · [Action approval](../security/ACTION_APPROVAL.md)

The available fallback is owner-approved signed Binder reads and opt-in authenticated fixture loopback. Future anonymous evaluation requires formal owner approval of the exact scope and release review of disclosure, spoofed identity, local misuse, limits and stop behavior. [Phase 10 evidence](../../PROJECT_STATUS.md#phase-10-evidence)
