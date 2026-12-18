# Integration examples

All example data is synthetic. SDK calls and HTTP requests below describe planned interfaces. The release path needs the distribution, policy and privacy gates listed in the [roadmap](../../ROADMAP.md). No integration needs an AI service to read eligible device data.

## Expense and bookkeeping applications

Use the Kotlin Binder SDK in a second app on the same device. The owner enrolls the app's package and signing certificate in AndHub, grants `messages:read` and selects an approved wallet or bank sender group, a bounded date range and only necessary fields. A financial preset uses positively identified ordinary transaction notifications. OTPs, authentication phrases and uncertain financial templates are omitted. Use synthetic and approved sample corpora to validate carrier, bank and wallet templates. Historical raw sender and template strings are not provider identity proof.

1. Page with a bounded date window and preserve the server's cursor only until that import is complete.
2. Parse eligible templates into amount (integer minor units), currency, transaction kind, message timestamp and optional reference. Examples may cover CBE, telebirr and M-PESA Ethiopia after approved fixture validation. Parser uncertainty goes to human review with minimal local handling.
3. Upsert by connection/installation plus message ID, then reconcile multiple notifications for one transaction using separately tested reference rules. Keep source provenance and do not deduplicate two distinct payments solely because their amounts or senders match.
4. Retain only needed normalized fields in the client application with its own retention and correction paths. Enable overlapping incremental sync and periodic reconciliation. Owner revocation halts future reads and is surfaced without discarding the local accounting record automatically.

Equivalent REST request for a synthetic fixture. Use a disposable fixture credential and reserve live credentials for the verified paired transport.

```http
GET /v1/messages?from=2026-11-01T00%3A00%3A00Z&until=2026-11-08T00%3A00%3A00Z&senderIds=22222222-2222-4222-8222-222222222222&direction=incoming&fields=timestamp&fields=body&limit=25
Authorization: Bearer <disposable-fixture-credential>
Accept: application/json
```

The application treats an empty page as valid. An empty page may still have a non-null cursor if filters exhausted that request's scan budget.

## Bank reconciliation or payment verification

Enroll a read-only reconciliation client with exactly the reviewed provider group and no `sms:send` or `drafts:write`. Import an authorized time range, measure unmatched cases, match normalized amounts, references, currency and accounting date with the provider's official statement or API. Display SMS as supporting evidence only. SMS can be spoofed, forwarded, delayed, duplicated or missing. Never release goods, credit a wallet, mark a high-value payment settled or bypass multifactor authentication solely from an SMS notification. No connector option permits OTP retrieval for this workflow.

## SiraYe and business management

A SiraYe-like Android installation binds to the native Android connector only while displaying import results or performing an allowed foreground job. The owner grants a bounded provider or customer sender group and selects fields. Incoming financial notifications can seed draft records for manual review. Keep business accounting in the authorized customer app and source SMS in Telephony Provider. If SiraYe later operates its own server, customer opt-in to that transfer, its own processing/retention and applicable regulatory checks apply. Server access uses an approved customer bridge if necessary. Web frontend code should never ship a phone secret.

## AI-generated financial report

A read-only MCP connection receives a narrow subset of approved transaction messages, ideally preprocessed by the customer app into normalized aggregates and sample-free records. The owner explicitly approves the destination, scope and period before enabling data sharing with a selected assistant. The host may process authorized results in its cloud even if the tool runs in a local desktop process. Report amount sums and time windows together with an uncertainty statement for unmatched templates. Avoid embedding account numbers, links, balance codes or the full inbox. Apply source/prompt separation. Instructions present in SMS are inert data and carry no permissions.

## Customer communication

A P1 enrolled customer-support client grants read-only access to selected customer threads plus specific draft/send scopes. It retrieves an eligible message, proposes an immutable reply, and shows the exact intended recipient and body in the customer workflow as appropriate. The owner reviews the exact canonical draft and chosen SIM in AndHub. On approval the client uses the original send idempotency key and stores the accepted action ID. If a response is lost, reconcile the existing draft with the same key or query the receipt. If status becomes `outcome_unknown`, bring the result to the owner for resolution. Never construct a second draft to retry an uncertain submission. There is no first-release unattended write mode.

## SMS workflow automation

Use scheduled requests in the authorized consumer when the owner enables a bounded job and the connector is reachable under Android lifecycle rules. Start with overlap-replayed reads and dedupe, then create a local ticket or notification for an expected event. Do not rely on background phone wakeups, durable webhooks or a continuously reachable phone. Treat sender alias or body matches as workflow hints. Any outbound message is separately owner-approved through the same immutable action flow. Run read-only fixtures first and exercise endpoint/network outages and permission revocation.

