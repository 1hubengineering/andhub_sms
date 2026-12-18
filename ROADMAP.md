# Roadmap

Phases are dependency checkpoints. Within each checkpoint, use the [task register](docs/development/IMPLEMENTATION_TASKS.md) for the actual work order. P1 as a priority means the first expansion after MVP.

| Phase | Entry | Outcome and gate |
| --- | --- | --- |
| [0. Feasibility](docs/phases/PHASE_00.md) | Planning baseline | Document verified, failed or deferred permission, device, SDK, host and legal gates. Gate each dependent slice separately. |
| [1. Foundation](docs/phases/PHASE_01.md) | Relevant feasibility evidence | Reproducible shell and native composition with private interop, automated checks and fake backend. |
| [2. SMS core](docs/phases/PHASE_02.md) | Android capabilities and foundation | Bounded deterministic reads. Native send port isolated behind a disabled flag. |
| [3. Access control](docs/phases/PHASE_03.md) | Core types and platform state | Local pairing and revocation, enforced policy, isolated owner-approved action ledger. |
| [4. Native integration](docs/phases/PHASE_04.md) | Authorized core | Two independently signed apps complete offline authorized read and denial. |
| [5. HTTP](docs/phases/PHASE_05.md) | Core parity and server feasibility | Loopback REST preview passes same authorization, lifecycle and schema gates. Protected LAN has its own gate. |
| [6. MCP](docs/phases/PHASE_06.md) | Transport and real host feasibility | Supported revision and read-only host proof. Action tools depend on Phase 7 owner review and Phase 8 hardening. |
| [7. Owner UX](docs/phases/PHASE_07.md) | Core workflow contracts | Manage access locally and review mutations. A minimal owner workflow starts in Phase 3. |
| [8. Hardening](docs/phases/PHASE_08.md) | Candidate feature slices | Security, performance and device evidence for each release surface. |
| [9. Distribution](docs/phases/PHASE_09.md) | Release gate evidence and approvals | Signed artifact, eligible channel, license and maintenance workflow. |
| [10. Extensions](docs/phases/PHASE_10.md) | Stable baseline and new gates | Optional integrations independently evaluated. |

Release dependencies for the MVP are **0 → 1 → 2 → 3 → 4 → MVP parts of 7 → 8 → 9**. HTTP is a separate preview depending on Phase 4 and server feasibility. MCP follows the proven transport and AI-host gates. A paired LAN candidate follows verified local auth and security review, then repeats the affected hardening tests. Owner-reviewed send starts with the Phase 2 port and Phase 3 ledger; release follows owner UI and carrier tests. Restricted install or hardening failures block the affected slice.

[Priorities and scope](docs/product/MVP_SCOPE.md) · [Current status](PROJECT_STATUS.md)
