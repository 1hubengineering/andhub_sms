# AndHub SMS

AndHub SMS is an open-source Android gateway for owner-authorized SMS access. The read-only Android beta candidate lets one paired expense app read recognized messages from approved senders. The REST API and Model Context Protocol (MCP) integrations have local previews using synthetic data.

**Current development build.** The Flutter owner app runs an offline demo through the Kotlin SMS core. In the Android debug preview, open **Sample app access** to review and pair the independently signed expense and reconciliation apps, or select a simulated grant for the localhost REST and MCP preview. These integrations use scoped synthetic history. [SDK quickstart](docs/integration/CLIENT_SDK.md#run-the-phase-4-preview) · [Local REST](docs/integration/API_SPECIFICATION.md#android-debug-preview) · [Local MCP](docs/integration/MCP_SPECIFICATION.md#android-debug-preview) · [Project status](PROJECT_STATUS.md)

Use **Home** to pause sharing, **Apps** to review pairings, **Activity** to inspect recent access, and **Settings** for permission status, diagnostics, connection guides and emergency revocation. [Owner management preview](docs/product/UX_SPECIFICATION.md#android-management-preview)

- [Master plan](MASTER_PLAN.md) and [roadmap](ROADMAP.md)
- [Product requirements](docs/product/REQUIREMENTS.md) and [MVP scope](docs/product/MVP_SCOPE.md)
- [System architecture](docs/architecture/SYSTEM_ARCHITECTURE.md), [diagram index](docs/diagrams/README.md), and [decision records](docs/decisions/README.md)
- [Security architecture](docs/security/SECURITY_ARCHITECTURE.md), [privacy](docs/security/DATA_PRIVACY.md), and [reporting vulnerabilities](SECURITY.md)
- [Android IPC](docs/integration/ANDROID_IPC.md), [REST](docs/integration/API_SPECIFICATION.md), [MCP](docs/integration/MCP_SPECIFICATION.md), and [AI host compatibility](docs/integration/AI_COMPATIBILITY.md)
- [Development guide](docs/development/DEVELOPMENT_GUIDE.md), [task register](docs/development/IMPLEMENTATION_TASKS.md), and [contribution guide](CONTRIBUTING.md)

The Android SMS provider retains the original inbox. Selecting an external application, bridge, or AI provider can transfer fields the owner authorized. That recipient has its own retention and processing policies. The design uses no AndHub account, backend, analytics, or model inference.

The project source is licensed under [Apache-2.0](LICENSE). See the [third-party notices](THIRD_PARTY_NOTICES.md) for upstream materials. The signed Android beta remains a local acceptance build. Its [Samsung carrier read](PROJECT_STATUS.md#read-only-android-inbox-beta) and app distribution qualification are pending.
