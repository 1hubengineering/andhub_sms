# Research register

Baseline date 14 December 2026. Source links are located next to the claims in each report.

Phase 0 runs use the [evidence template](PHASE_0_EVIDENCE_TEMPLATE.md). The [P0-01 baseline](P0-01_TOOLCHAIN_BASELINE.md) records the toolchain and scaffold checks. The [P0-02 clean-install trial](P0-02_CLEAN_INSTALL_TRIAL.md) records the permission probes and installer matrix. Follow the [phase review](P0-09_FEASIBILITY_REVIEW.md) for the gate-by-gate handoff.

| Area | Evidence and status |
| --- | --- |
| Android/iOS, local market and install | [Platform and distribution research](PLATFORM_AND_DISTRIBUTION.md), [platform matrix](../architecture/PLATFORM_COMPATIBILITY.md), and [P0-08 platform review](P0-08_PLATFORM_REVIEW.md). Retail update and additional channel/device checks remain open. |
| Protocol and assistant hosts | [P0-05 loopback transport](P0-05_LOOPBACK_TRANSPORT.md), [P0-06 Inspector trial](P0-06_MCP_CLIENT_TRIAL.md), [AI host research](AI_HOSTS.md) and the [compatibility matrix](../integration/AI_COMPATIBILITY.md). AI-host enrollment and action confirmation remain open. |
| Telecom, privacy and distribution obligations | [Compliance review](../security/REGULATORY_AND_PLATFORM_COMPLIANCE.md). Pending fact-specific classification and owner review. |
| Android stack and device budgets | [Stack](../architecture/TECH_STACK.md), [performance](../architecture/PERFORMANCE_STRATEGY.md) and [benchmarking](../development/BENCHMARKING.md). Candidates only until measured. |
| Ethiopian financial sender rules | [NBE issuer list](https://nbe.gov.et/payment-instrument-issuers-system-operators/) and [ECA numbering service](https://www.eca.et/services/) anchor provider/numbering examples. Provider-template recognition, carrier behavior and deployment permissions are unverified. |

## Capturing new evidence

Keep a record named by experiment task and date. Include question, distinction between official statement and observation, source date/link, harness revision, device/OS/app or host version, geographic/account eligibility, install route/build, setup and data category, expected and actual result, gaps and the decision owner. Use **Verified externally**, **Observed in lab**, **Hypothesis**, **Unsupported in scenario**, or **Deferred**. Include reproduction steps from synthetic inputs. Strip personal data and keys. Link the entry from [project status](../../PROJECT_STATUS.md) and the corresponding [ADR](../decisions/README.md).
