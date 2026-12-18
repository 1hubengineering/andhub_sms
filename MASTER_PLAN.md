# Implementation master plan

**Edition:** 14 December 2026 · **Design baseline:** proposed, pre-feasibility

## Executive architecture

Build the experience in Flutter and use a Kotlin application core to read the Android telephony provider and run permission, grant, and send decisions. Flutter hosts the owner interface and talks to Kotlin through private Pigeon bindings. The native core can serve an explicitly bound Android client with no Flutter engine. Keep the core and adapters in one Android application process initially so policy, approval, and execution share one authority. Treat process lifetime, distribution eligibility, and available permissions as observable capabilities.

The first useful slice pairs a separately signed Android expense app and gives it a bounded, read-only view. An Android Binder/AIDL contract and a Kotlin SDK make this integration independent of networking and AI. REST and MCP use the same use cases, read projections, limits, and approval ledger. A separately gated, authenticated loopback REST preview can broaden local integration. A desktop companion or customer-controlled bridge can connect hosts after certification of that exact path.

## Decisions and evidence

| Kind | Current position |
| --- | --- |
| Confirmed product requirements | Local-first Android SMS ownership, no AndHub backend or account, no billing or AI inference, direct developer access, owner-controlled policy, independent adapters, Ethiopia first. |
| Proposed decisions | Native single-process service, Flutter management UI, authenticated Binder read slice, denied-by-default policy, explicit active listener sessions, immutable approval journal, Android API 26 candidate floor. |
| Verified external capabilities | Android documents an SMS content provider and subscription-aware sends. SMS permissions can be installer-allowlisted and Play separately restricts eligibility. Apple public messaging APIs have distinct purposes and eligibility. MCP host transport, account and region support vary. See the linked evidence. |
| Unverified assumptions | Retail installs can obtain intended SMS capabilities, API 26 can run selected minified dependencies, idle service stays within budget, financial templates adequately exclude codes, and AI hosts can reliably reach the chosen authorization boundary. |
| Technical limitations | No guaranteed always-on service or carrier delivery, local sockets are not per-app identity, SMS sender text is not proof of origin or payment, a network timeout cannot resolve a send, remote consumers can retain authorized results. |
| Deferred decisions | Owner-approved licensing/distribution, exact supported Android floor, public MCP host list, LAN implementation, optional iOS workflows, anonymous access and unattended sending. |

Sources and decision history are in [research](docs/research/README.md) and [ADRs](docs/decisions/README.md).

## Release slices and dependency order

1. **Phase 0** confirms the actual installer, lower Android tier, background lifecycle, official SDK feasibility, protected host path and synthetic fixture plan.
2. **Phases 1–4** deliver the foundation, bounded SMS engine, authorization, and a two-app native integration. Draft and send work remains behind a separate capability flag and release gate.
3. **Phases 5–6** add authenticated transport previews and verify parity across adapters. The app remains usable with every listener off. The live loopback candidate must verify server identity, since another app could otherwise impersonate the service at a known port.
4. **Phases 7–9** complete owner experience, prove release safety and device budgets, then make an owner-approved release through verified channels. Implement the minimal consent/revocation UX in Phase 3 and iterate before Phase 7.
5. **Phase 10** evaluates optional iOS, remote access, automation and SDK surfaces against their own gates.

The [roadmap](ROADMAP.md) lists dependencies and gates. The [task register](docs/development/IMPLEMENTATION_TASKS.md) is authoritative for individual work IDs.

## Major risks and fallback decisions

| Risk | Stop or fallback |
| --- | --- |
| Ordinary installation cannot obtain the hard-restricted grants | Stop SMS gateway distribution on that channel. Prove another legitimate channel or pursue an explicitly scoped import/picker product if the owner approves. No default-role shortcut or permission bypass. |
| Generic Android service exceeds OEM or foreground restrictions | Support explicit finite sessions and best-effort availability. If required, ship Binder alone and keep sockets off. |
| CIO or Kotlin MCP SDK fails minSdk, R8, conformance, or headroom | Keep testable native MVP. Compare one supported engine or a customer desktop adapter, and record the result before adding a runtime. |
| Financial or OTP classification is unsafe or untested | Keep body export gated by tested rules and eligible content. Use synthetic data and authorized projected fields for validation. |
| Irreversible send is ambiguous | Keep a durable action record, return an uncertain outcome, and require owner review. Do not resend automatically. |
| AI host enrollment, auth, region, or confirmation is unsupported | Publish only the tested support tuple. Use read-only or device approval where supported. A remote path remains optional. |
| Platform or legal rules prohibit the selected deployment | Withhold that release mode or channel until the risk is resolved through the documented distribution and legal review. |

## Decisions for the owner

| ID | Decision and proposed choice | Needed by |
| --- | --- | --- |
| OWN-01 | Approve ordinary signed APK feasibility trials, keeping the default SMS role outside initial scope. Release only through channels with evidence. | Before retail trials and distribution commitments |
| OWN-02 | Approve test-device access, test-only SIMs/cost cap, and the Ethiopia-first device and host account matrix. | Before carrier tests or purchasing |
| OWN-03 | Approve a narrower Mode B candidate. Anonymous read-only loopback with safety rules differs from the requested unrestricted read/send mode. Public phone exposure and unrestricted send require a separate design and explicit decision. | Before Mode B planning advances |
| OWN-04 | Approve Apache-2.0, project identity/application ID, signing-key custody, and the reporting channel. | Identity before signed trials where continuity matters, licensing and keys before release |
| OWN-05 | Approve body-export policy and later integration boundaries. Confirm financial presets and export fields, device-reviewed send, paired LAN, and customer-operated cloud connections independently. | Before releasing each surface |
| OWN-06 | Approve release jurisdiction and distribution after channel, telecom, and privacy review. | Before external pilot or publication |

The Pixel 4 emulator has verified the synthetic foundation, SMS core, owner access control, Android Binder integration and the gated Phase 5 loopback HTTP preview. Retail-device acceptance, carrier sending, real provider HTTP, protected transport and publication follow their individual evidence gates. [Current status](PROJECT_STATUS.md) · [Phase 0 gate review](docs/research/P0-09_FEASIBILITY_REVIEW.md)
