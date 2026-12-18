# Phase 9 · Distribution

| Area | Plan |
| --- | --- |
| Objective | Prepare a signed, auditable release and maintenance workflow. |
| Dependencies | P8-01/P8-02, relevant optional gates, eligible install channel and owner approval. |
| Tasks | P9-01 license, signing and channel, P9-02 validate release candidate, P9-03 authorized release handoff. See the [task register](../development/IMPLEMENTATION_TASKS.md) for task-level dependencies and acceptance. |
| Deliverables | Signed build, source tag, hashes, SBOM, provenance, install/upgrade guide and security reporting path. |
| Testing and acceptance | Verify clean builds, signatures, channel installation/upgrade and recovery on supported tiers. Confirm privacy notices, feature flags and channel disclosures. |
| Risk | Signing mismatch, store rejection, installer allowlist or inaccurate claims. |
| Estimated complexity | Large |
| Completion gate | All supported capabilities pass clean-install tests and release review. Publication requires owner authorization. |

The synthetic Pixel 4 rehearsal is tracked in the [local release handoff](../development/RELEASE_HANDOFF.md) and [Phase 9 evidence](../../PROJECT_STATUS.md#phase-9-evidence).
