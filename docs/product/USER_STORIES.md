# User stories

| ID | Scenario | Acceptance |
| --- | --- | --- |
| US-01 | Shop owner pairs a bookkeeping app. | Offline pairing displays the verified app identity. Only owner-selected records can be read. |
| US-02 | Owner limits an expense app to approved wallet notices for 30 days. | Date floor, sender group, direction and field restrictions hold. Unknown templates and codes never appear in the financial export. |
| US-03 | Developer reconciles an account after a period offline. | Reads work as supported. The client deduplicates overlapping pages and can run reconciliation. |
| US-04 | Owner notices unfamiliar access and pauses. | The UI shows the effect and denies the next request and queued send. External copies are identifiable by recipient. |
| US-05 | Assistant prepares a reply. | Review shows exact recipient and body, SIM, origin and expiry. Changes require new approval. |
| US-06 | Dual-SIM owner removes a SIM after approval. | The approved route cannot execute. No silent fallback. |
| US-07 | Business developer wants reports without AI. | Client uses Android SDK or verified REST with no AI account. |
| US-08 | Network drops during remote use. | Clear reachability error. An uncertain send requires review and is never auto-retried. |
| US-09 | Screen-reader user configures a sender group. | Labels, focus, errors and large text work on a small display. Grants have a plain-language summary. |
| US-10 | Apple user wants to connect. | Document eligible import/compose options if shipped and show unavailable inbox capability clearly. |
