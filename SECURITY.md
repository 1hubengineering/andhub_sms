# Security policy

AndHub SMS is preparing a local release rehearsal with synthetic fixtures. There is no supported release or active project reporting service yet.

## Report a vulnerability

Once this repository is published, use **Security → Advisories → Report a vulnerability** if private vulnerability reporting is enabled. Report security issues to the project maintainer through an established private channel if you already have one. The release gate requires the maintainers to verify a functioning private reporting route and name a backup route. [GitHub private vulnerability reporting](https://docs.github.com/en/code-security/how-tos/report-and-fix-vulnerabilities/report-privately).

Include the affected commit or release, Android version and install channel, enabled integration surface, impact and minimal safe reproduction using synthetic SMS and test clients. Redact tokens, phone numbers, names, personal messages, real financial details and credential material. Share unpatched details privately while maintainers assess the fix and coordinate an advisory. Never test a deployment or device without its owner's authorization.

Maintainers will review the severity and affected configurations, establish a safe test fixture, coordinate a release or containment plan, and acknowledge the reporter with permission. A formal response target and supported versions table will be published when the first release can be maintained.

## Owner emergency action

If exposure is suspected in a future installed build, use emergency stop and revoke impacted integrations. Disable any customer-operated bridge or forwarding configuration as appropriate. Treat delivered data and already dispatched SMS as outside AndHub's ability to recall. Use sanitized audit metadata to identify affected integrations. See the [threat model](docs/security/THREAT_MODEL.md) and [data lifecycle](docs/security/DATA_PRIVACY.md).
