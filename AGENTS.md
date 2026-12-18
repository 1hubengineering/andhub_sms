# Agent guide

## Starting a task

Read [PROJECT_STATUS.md](PROJECT_STATUS.md), [MASTER_PLAN.md](MASTER_PLAN.md), the [task register](docs/development/IMPLEMENTATION_TASKS.md), the current [phase plan](docs/phases/README.md), and applicable [ADRs](docs/decisions/README.md). Before changing a boundary, read the system architecture and the policy, approval, data or integration contract being touched. Work by task ID within the owner-authorized phase and verified slice recorded in project status.

## Boundaries and invariants

- Flutter owns the local management experience and permission prompts. Pigeon is a private Flutter/native contract. Kotlin is authoritative for platform capability, authentication, data policy, audit, and send.
- Keep domain/use-case code independent of Flutter, Room, Android Telephony, Ktor, MCP and AIDL types. Put those types in adapters and preserve one operation contract.
- The approved starting stack is Flutter/Dart Material 3 and Kotlin/coroutines with Gradle Kotlin DSL. Riverpod, Pigeon, Room, DataStore, Ktor CIO, kotlinx.serialization and the Kotlin MCP SDK are candidates subject to the relevant gates. Keep dependencies pinned and record additions that affect runtime, permissions, security or licensing.
- Fail closed on policy and permission errors. Honor actual transport exposure, per-client grants, sender/date/field scope, and the sensitive-content floor. Preserve policy enforcement through every adapter and alongside side effects.
- Keep consent, caller identity and approval distinct. Only native owner approval can satisfy the initial send workflow. Require immutable, bound and expiring actions with durable idempotency. Treat uncertain dispatch as terminal for automation.
- Use only synthetic fixtures and approved test-only devices/accounts. Use redacted evidence. Never include inbox copies, bodies, secrets, carrier IDs, real phone numbers, or customer samples in logs, fixtures, issues, PRs, artifacts, or assistant prompts.
- No permission bypasses, cloud relay by AndHub, embedded AI, hidden listeners, surprise foreground starts, release debug signing, content telemetry, privileged administrative client tools, or secret-bearing links.

## Working agreement

Follow [coding standards](docs/development/CODING_STANDARDS.md), [testing](docs/development/TESTING_STRATEGY.md), and [CI](docs/development/CI_CD.md). Write cohesive reviewable changes and preserve unrelated scaffold files. If Git exists, branch as `pNN/task-id-short-name` and reference the task ID in commits and PRs. Confirm repository initialization with the owner or existing workflow before promising branches, remote operations or protection rules.

For parallel work, the task owner records touched modules and acceptance tests. An integration owner controls the common operation model, generated contracts, build graph and cross-adapter parity tests. Separate UI, native engine, security, adapters and documentation by file ownership. Agree on contract IDs and version before a dependent agent writes adapter or SDK code. Resolve shared-file edits sequentially. The last integrator runs all affected suites and updates status.

Propose an ADR before changing the stack, data retention or schema boundary, transport/exposure, release permissions, approval proof, trust boundary or API compatibility. Cite official evidence or experiment results and name the rollout/fallback. Do not interpret a proposed ADR as permission to ship.

## Definition of done and handoff

A task is done when its acceptance tests run, cross-boundary contracts and docs agree, errors and failure recovery are exercised, security/release gates remain intact, and [PROJECT_STATUS.md](PROJECT_STATUS.md) lists the evidence and the next dependency. A blocked task records the exact failing command or scenario, redacted evidence, impact, attempted alternatives, and work that can proceed. When resuming, inspect the actual diff and artifacts before continuing. Incomplete evidence stays marked pending.
