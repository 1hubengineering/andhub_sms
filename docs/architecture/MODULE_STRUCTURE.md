# Repository and proposed modules

The Flutter application lives at the root. Phase 1 added `android/core`, `android/platform` and `pigeons`. Phase 4 adds the Android IPC contract, SDK and samples. The HTTP, MCP, benchmark and Flutter wrapper paths are planned.

```text
andhub_sms/
  android/
    app/                   Composition root, Flutter activity, Pigeon and debug IPC service
    core/                  Plain Kotlin models, policy and operation use cases
    platform/              Telephony, permission checks, storage and Keystore
    ipc-contract/          Public AIDL and versioned wire parcelables
    ipc-sdk/               Kotlin Android client and typed results
    ipc-sample/            Separately signed synthetic consumers and controls
    http-adapter/          REST and embedded listener lifecycle
    mcp-adapter/           MCP tool mapping and protocol profile
    benchmark/             Physical device benchmark harness
  lib/                     Flutter owner screens and state management
  pigeons/                 Private schema and generation inputs
  packages/
    andhub_sms_flutter/    Optional wrapper over public SDK
  test/                    Flutter unit/widget tests
  docs/                    ADRs, phases, research, integration and wire contracts
```

Feature modules depend inward on `core`. The debug service lives in `app/src/debug`, depends on `ipc-contract` and uses platform package verification. The SDK depends on `ipc-contract`, and the sample apps use the SDK. The MCP and REST adapters can share a verified HTTP host. The core imports no Flutter, Android, Room, AIDL-generated or server types. Keep Pigeon internal. Contract generation must be repeatable and checked for diff.

Choose inclusion paths and artifact coordinates via P1-01. Add another process only when a measured gain justifies extra identity and state coordination. Preserve scaffold targets until a phase explicitly owns them.
