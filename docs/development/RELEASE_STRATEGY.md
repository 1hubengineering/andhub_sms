# Release strategy

The first candidate is a free Android release with verified install/grant behavior. Evaluate direct signed APK distribution first. F-Droid or Google Play need distinct eligibility and package signing decisions. Do not promise Play approval or treat a test role as a distribution workaround. [Platform and regulatory evidence](../security/REGULATORY_AND_PLATFORM_COMPLIANCE.md)

## Release checklist

1. Approve application identity, signing-key custody and recovery, Apache-2.0 proposal and dependency notices, distribution policy, reporting details and supported regions. Include `LICENSE`, applicable `NOTICE`, SPDX identifiers and third-party acknowledgments after owner approval. Apache-2.0 includes an express contributor patent license. [Apache Software Foundation license text](https://www.apache.org/licenses/LICENSE-2.0)
2. Record reproducible inputs using exact source tag, SDK/Gradle/JDK and dependency locks. Run two isolated clean builds. Compare unsigned outputs or documented normalized contents, then record any nondeterminism. Report byte-level reproducibility only for a pipeline proven byte-for-byte.
3. Produce signed per-ABI APKs or the expected package for the approved channel. Verify signer and hashes, provide artifact provenance and SBOM, keep the offline signing key outside normal CI, and protect release verification materials. Test update continuity on minimum tiers. [Android signing](https://developer.android.com/studio/publish/app-signing) · [apksigner](https://developer.android.com/tools/apksigner)
4. Confirm a clean retail install can request exactly the SMS capability claimed. Verify revocation, upgrade and safe restart. Publish the scope of supported environments, experimental features and feature-off conditions.
5. Provide offline installation instructions, authentic verification data, owner onboarding, privacy and backup behavior, signed upgrade and recovery paths, changes and known limits. Keep release version and public wire major independent.
6. Set up vulnerability handling and maintenance ownership. If a release needs withdrawal, stop distributing that artifact, document affected versions and exposure, and issue a signed forward fix when possible. Test migrations before any recovery path that would use a previous data schema.

For APK distribution, build per ABI using Flutter's `--split-per-abi` option. Check the actual ZIP using `python3 tool/check_foundation_manifests.py --release-apk <apk> --abi <abi>` before signing or staging. A limited Flutter `target-platform` build may still contain native library entries for other ABIs from Android dependencies. Each advertised ABI needs both the Flutter engine and the compiled app library. Verify 16 KiB ZIP and ELF alignment for each intended ABI. [Flutter Android packaging](https://docs.flutter.dev/deployment/android#build-an-apk) · [Android 16 KiB guidance](https://developer.android.com/guide/practices/page-sizes)

The Phase 9 local rehearsal uses the x86_64 synthetic owner demo and disposable signing identities. The owner must grant publication authorization separately. [Phase 9 handoff](RELEASE_HANDOFF.md) · [Security reporting](../../SECURITY.md)
