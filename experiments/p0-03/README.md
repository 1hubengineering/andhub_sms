# P0-03 · Pigeon and Binder lab

Synthetic-only Flutter owner screen, a Kotlin bound service in the same process, and small Android Binder clients. The package names and AIDL interface belong to this experiment.

From the lab directory, resolve the locked Flutter dependencies and generate both sides of the private channel.

```powershell
flutter pub get --enforce-lockfile
dart run pigeon --input pigeons/owner.dart
flutter analyze --no-pub
```

Set local Android build properties in `android/local.properties` using forward slashes. Supply `flutter.sdk`, `sdk.dir`, and the debug Flutter build mode, version name and code if invoking Gradle directly rather than Flutter. Use SDK Platform 36, Build Tools 36.0.0, the pinned Flutter NDK, and CMake 3.22.1. The small wrapper forwards to the repository's Gradle 9.5.0 wrapper.

Generate two disposable lab PKCS12 keys in the ignored build directory. The passwords below are public test values. These files are used only for this emulator experiment.

```powershell
New-Item -ItemType Directory -Force build/lab-keys | Out-Null
foreach ($role in 'client','wrong') {
  keytool -genkeypair -storetype PKCS12 -keystore "build/lab-keys/$role.p12" -storepass android -alias lab -dname "CN=AndHub P0-03 lab $role" -keyalg RSA -keysize 2048 -validity 365 -noprompt
}
keytool -exportcert -keystore build/lab-keys/client.p12 -storepass android -alias lab -file build/lab-keys/client.der
$env:ORG_GRADLE_PROJECT_p003ClientSha256 = (Get-FileHash build/lab-keys/client.der).Hash.ToLowerInvariant()
Push-Location android
.\gradlew.bat -Ptarget-platform=android-x64 :app:assembleDebug :client:assembleAuthenticDebug :client:assembleUnknownDebug :client:assembleSharedDebug
Pop-Location
.\verify.ps1 -Serial <emulator-serial> -Sdk <android-sdk>
```

The runner checks AVD identity, APK signer relationships, the typed owner channel, the headless call in the same process, disconnect and rebind, and rejection of each unauthorized client. It installs and removes only the three lab application IDs. It retains fixture APKs and development keys under the ignored build directory. [Observed results](../../docs/research/P0-03_NATIVE_INTEROP.md)
