# CI and CD plan

The [foundation workflow](../../.github/workflows/foundation.yml) verifies SDK and wrapper pins, Pigeon parity, Dart checks, Kotlin tests, Android lint, debug assembly and merged manifests. Its debug assembly includes all Phase 4 IPC sample flavors and checks the new module locks. The independently signed Pixel 4 matrix runs locally using the fixture runner. Hosted execution needs a configured repository. Later test, package and signing stages have separate trust boundaries.

| Stage | Trigger, permissions and output |
| --- | --- |
| PR checks | Untrusted contributor code runs with least-privilege read credentials and no release/environment secrets. Check Markdown links, Mermaid syntax, OpenAPI/schema/examples, Flutter analysis/tests, Kotlin format/lint/tests, generated diff and dependency review. |
| Merge | Reproducible Android debug and minified smoke build, manifest assertions, emulator fixture integration, dependency and secret scans, SBOM generation. Keep artifacts short-lived and sanitized. |
| Scheduled/manual hardware | Dedicated test host or manually controlled devices. Execute repeated benchmark, installer and test-only connectivity checks. Scrub logs before retention. |
| Release candidate | Protected branch/tag and environment approval. Rebuild from pinned tooling, verify source and hashes, sign only there, verify signature/install/upgrade, attach appropriate provenance and release report. |
| Release | Authorized maintainer approves after policy/legal and device evidence. Separate permissions for publishing. Record artifact, signer and recovery details. |

Pin actions at reviewed full commits or use the supported workflow dependency lockfile. Keep checkout credentials off where possible. Restrict token scope by job and avoid executing untrusted PR code with write credentials. Pin Flutter, Gradle, JDK, Android SDK and lock dependencies; turn on Gradle artifact verification before release. Scope provenance permissions to the producing job and check feature availability for the selected repository plan. [GitHub Actions secure use](https://docs.github.com/en/actions/reference/security/secure-use) · [GitHub build attestations](https://docs.github.com/en/actions/how-tos/secure-your-work/use-artifact-attestations/use-artifact-attestations)

Scan dependencies for known vulnerabilities and license changes. Require a maintainer to assess remaining findings. Make CI network traffic independent of SMS fixtures and credential handling. No implicit deploy/signed releases from pull requests.
