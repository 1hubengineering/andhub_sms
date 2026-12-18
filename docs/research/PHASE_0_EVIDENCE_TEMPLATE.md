# Phase 0 evidence template

Copy these fields into a dated experiment record. Use the same run ID on locally kept artifacts and status entries.

| Field | Record |
| --- | --- |
| Task, run ID, date and operator | P0-XX, local run ID, Africa/Nairobi date, responsible person |
| Question and expected result | Testable hypothesis and exact pass condition |
| Revision and artifacts | Git commit or input hashes, variant, APK SHA-256 and public signer fingerprint |
| Toolchain | Flutter/Dart, Gradle, AGP, JDK, SDK platform, build tools, and versions of commands used |
| Device or host | Lab alias, model/tier, OS/API, ABI, target/min SDK; for hosts, runtime, account class and region |
| Install and state | Channel, installer package, fresh/upgrade, role, permission and AppOps state, fixture type and relevant setup |
| Reproduction | Command or owner action, expected result, actual result, exit code, and artifact reference |
| Outcome | Pass, fail, blocked or deferred per device, installer and capability |
| Evidence limits and follow-up | What the observation supports, missing controls or approvals, and owner/next task |

Use fixture labels in place of message content. Omit personal messages, inbox screenshots, phone numbers, contact names, device serials, account identifiers, private build paths and signing secrets. Retain narrow sanitized outputs or numeric aggregates. Record hashes of test artifacts independently of distribution eligibility.
