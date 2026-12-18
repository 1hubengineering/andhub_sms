# Product vision

AndHub SMS gives a device owner a reusable SMS integration service. A bookkeeping tool can read the owner's authorized wallet notifications on the same phone. The owner can also choose an AI service for a report or conversation draft, subject to an explicit data grant and a verified connector.

| Audience | Outcome |
| --- | --- |
| Individual or shop owner | Choose who can see specific messages, see active access, stop sharing locally, and review outgoing SMS on the phone. |
| Business app developer | Integrate with a bounded API and SDK independent of the UI or an AI provider. |
| AI assistant user | Query approved context and prepare an immutable draft with explicit human review where the host and transport support the workflow. |
| Maintainer | Test and release artifacts with no AndHub application backend or personal inbox data. |

Android retains the original SMS in its provider and AndHub reads bounded projections as needed. The owner's approved consumer may receive data over IPC or a network session. That consumer can retain or transfer copies according to its own implementation and terms. Revocation blocks future access. The owner can review existing exports with the recipient.

Start in Addis Ababa with intermittent or absent internet, low memory, older Android devices, dual SIM, and people unfamiliar with developer terms. Use a region-aware phone parser and exact sender selectors. Evaluate wallet examples using synthetic layouts for categories such as Telebirr and M-PESA. Provider licensing does not validate an SMS sender or template. Prepare Amharic and Afaan Oromo localization with native-speaker review. [National Bank of Ethiopia's issuer directory](https://nbe.gov.et/payment-instrument-issuers-system-operators/)

Success starts with a nontechnical owner pairing a legitimate Android expense app, limiting it to a useful sender and timeframe, working without internet, and revoking access. Additional connectors earn support through the [roadmap](../../ROADMAP.md).
