# Phase 6 · MCP

Current implementation slice P6-01 runs on the Pixel 4 AVD with synthetic data. It adds six read tools to the existing debug loopback listener and uses Streamable HTTP `2025-11-25`. Check the dated wire protocol, the official Inspector, REST/schema parity, the Android bind and owner lifecycle. LAN and real-device tests are deferred. External host certification remains a separate gate. P6-02 remains gated by native approval and dispatch. [Protocol and reproduction](../integration/MCP_SPECIFICATION.md#android-debug-preview) · [ADR](../decisions/ADR-011-SYNTHETIC-MCP-LOOPBACK.md)

| Area | Plan |
| --- | --- |
| Objective | Map supported native operations to one verified MCP profile. |
| Dependencies | Phase 0 host/SDK gate, Phase 5 approved transport. Device-approved actions require P3-03 and P7-02. |
| Tasks | P6-01 discover/list/call and read tools, P6-02 prepare and execute under owner policy. See the [task register](../development/IMPLEMENTATION_TASKS.md) for task-level dependencies and acceptance. |
| Deliverables | Pinned revision and tool catalog, local fixture harness and sanitized per-host proof. |
| Testing and acceptance | Exercise reference client and real host. Check protocol mismatches, invalid auth, scope/effective output, fake approval, reconnect, idempotency and status. |
| Risk | Protocol revisions differ, cloud cannot reach device loopback, and host confirmation may be opaque. |
| Estimated complexity | Large |
| Completion gate | Publish only capability tuples verified end-to-end. Read-only can pass separately. Mutation remains gated by Phase 8. |

Record task evidence and the next eligible slice in [project status](../../PROJECT_STATUS.md).
