# P0-04 · Android SMS provider lab

A separate Android test APK reads only exact, manufactured fixture bodies from the Android inbox. It requests read permission through Android and reports only verification counts and timings. Its public activity belongs to the experiment. It has no network or send permission.

```powershell
.\android\gradlew.bat --project-dir .\experiments\p0-04 --offline assembleDebug
.\experiments\p0-04\verify.ps1 -Serial <emulator-serial> -Sdk <android-sdk> -Seed
```

Use the Pixel 4 AVD. Pass `-Seed` once for a fresh virtual inbox. Subsequent runs reuse those exact synthetic rows by omitting the switch. Android's runtime prompt is exercised on the emulator. The runner revokes access, uninstalls only its APK and leaves the synthetic SMS fixture rows in the emulator. For timing, the lab exercises the real provider on a small inbox slice and traverses a separate 100,000-row in-memory model.

For the separately owner-approved physical trial, install through the route under test and grant the read permission in Android. Tap **Arm physical fixture check**, then have the approved test line transmit `ANDHUB-P004-R3-9D71` by plain SMS. Tap **Verify physical fixture**. The provider query selects only that exact body received after arming, and the app verifies the returned body locally. It reports a match count, whether the provider supplies an available subscription field, and timing. It does not expose the subscription value. Revoke SMS access and verify the query is skipped. The emulator runner still uses the original four-fixture matrix and must only target the AVD.

[Provider observations](../../docs/research/P0-04_PROVIDER_EMULATOR.md)
