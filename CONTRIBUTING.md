# Contributing

Start with the [status](PROJECT_STATUS.md) and choose a task from the [register](docs/development/IMPLEMENTATION_TASKS.md). During feasibility work, submit evidence and narrowly scoped decisions with a device or host matrix row and a repeatable result. The [development guide](docs/development/DEVELOPMENT_GUIDE.md) covers tools and local workflows.

- Give proposals a concrete user, capability, and release slice. Include Android OS/version, install channel or host version where relevant.
- Use one task per review where feasible. Include acceptance checks, results, affected contracts and an ADR for changed decisions. Link any follow-up work.
- Add negative tests when an authorization, storage, transport or side-effect boundary changes. Use synthetic data.
- Use [private vulnerability reporting](SECURITY.md) for potential leaks or unauthorized sends. Keep all public reports free of SMS content, credentials, and full phone numbers.
- The project uses [Apache-2.0](LICENSE). If you include third-party code or fixtures, identify their source and preserve their applicable notices.

See the [agent and reviewer guide](AGENTS.md), [test strategy](docs/development/TESTING_STRATEGY.md), and [release strategy](docs/development/RELEASE_STRATEGY.md).
