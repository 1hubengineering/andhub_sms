# Phase 1 · Foundation

| Area | Plan |
| --- | --- |
| Objective | Build a reproducible shell and native composition boundary. |
| Dependencies | Phase 0 gate for shell, minSdk and private interop. |
| Tasks | P1-01 toolchain and modules, P1-02 private Pigeon and storage foundations, P1-03 CI and fixtures. See the [task register](../development/IMPLEMENTATION_TASKS.md) for task-level dependencies and acceptance. |
| Deliverables | Pinned Gradle/Dart graph, fake operation core, owner shell, generated schema and developer commands. |
| Testing and acceptance | A fresh checkout builds and runs a fake use case with generated parity. Repeat storage migration and unavailable-key tests. |
| Risk | Version mismatch between Flutter, AGP, Kotlin and SDK; pick compatible exact versions from evidence. |
| Estimated complexity | Medium |
| Completion gate | Build and private-interop checks pass. No third-party real SMS service is enabled. |

Record task evidence and the next eligible slice in [project status](../../PROJECT_STATUS.md).
