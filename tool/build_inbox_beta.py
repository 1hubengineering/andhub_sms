"""Build local read-only inbox beta APKs using disposable, independently pinned signers."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import subprocess
import sys
from tempfile import TemporaryDirectory

from sign_pixel4_release_fixtures import run


ROOT = Path(__file__).resolve().parents[1]
HOST = "com.example.andhub_sms.inboxbeta"
CLIENT = "org.andhub.samples.expenses"
PASSWORD = "ANDHUB_INBOX_BETA_LAB_PASSWORD"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--sdk", default=Path("D:/Android/Sdk"), type=Path)
    parser.add_argument("--jdk", default=Path("C:/Program Files/Android/Android Studio/jbr"), type=Path)
    parser.add_argument("--flutter-cache", default=Path("build/phase5-flutter-release/maven"), type=Path)
    args = parser.parse_args()
    output = args.output.resolve()
    output.mkdir(parents=True, exist_ok=False)
    cache = args.flutter_cache.resolve(strict=True)
    jdk = args.jdk.resolve(strict=True)
    sdk = args.sdk.resolve(strict=True)
    android = ROOT / "android"
    tools = sdk / "build-tools/36.0.0"
    keytool = jdk / "bin/keytool.exe"
    apksigner = tools / "apksigner.bat"
    env = dict(os.environ, JAVA_HOME=str(jdk), ANDROID_HOME=str(sdk))
    env[PASSWORD] = secrets.token_hex(24)
    records = []

    def gradle(*arguments):
        subprocess.run([str(android / "gradlew.bat"), "--console=plain", "--offline", "--max-workers=1",
                        "-Dorg.gradle.jvmargs=-Xmx1800m -XX:MaxMetaspaceSize=750m -XX:ReservedCodeCacheSize=160m",
                        "-Pkotlin.compiler.execution.strategy=in-process", *arguments],
                       cwd=android, env=env, check=True, timeout=900)

    with TemporaryDirectory(prefix="andhub-inbox-beta-") as temporary:
        keys = {name: Path(temporary) / f"{name}.p12" for name in ("host", "client", "alternate")}
        for name, key in keys.items():
            run(keytool, "-genkeypair", "-keystore", key, "-storetype", "PKCS12", "-storepass:env", PASSWORD,
                "-alias", "lab", "-keyalg", "RSA", "-keysize", "2048", "-validity", "30",
                "-dname", f"CN=AndHub Inbox Beta Lab {name}", env=env)

        def fingerprint(key):
            report = run(keytool, "-list", "-v", "-J-Duser.language=en", "-keystore", key,
                         "-storepass:env", PASSWORD, "-alias", "lab", env=env).stdout
            digest, = re.findall(r"SHA256:\s*([A-F0-9:]{95})", report)
            return digest.replace(":", "").lower()

        digests = {name: fingerprint(key) for name, key in keys.items()}
        if len(set(digests.values())) != len(digests):
            raise RuntimeError("Expected independently generated keys")

        def sign(source, label, key, package, debuggable=False):
            description = run(tools / "aapt.exe", "dump", "badging", source, env=env).stdout
            if not description.startswith(f"package: name='{package}'") or ("application-debuggable" in description) != debuggable:
                raise RuntimeError(f"Unexpected APK identity for {label}")
            permissions = run(tools / "aapt.exe", "dump", "permissions", source, env=env).stdout
            allowed = {f"{package}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"}
            required = set()
            if package == HOST:
                required.update(f"android.permission.{name}" for name in ("READ_SMS", "READ_PHONE_STATE", "READ_CONTACTS"))
            requested = set(re.findall(r"^uses-permission: name='([^']+)'", permissions, re.MULTILINE))
            if not required <= requested <= required | allowed:
                raise RuntimeError(f"Unexpected APK permissions for {label}")
            aligned = Path(temporary) / f"{label}-aligned.apk"
            target = output / f"{label}.apk"
            zipalign = tools / "zipalign.exe"
            run(zipalign, "-P", 16, 4, source, aligned, env=env)
            run(apksigner, "sign", "--ks", keys[key], "--ks-key-alias", "lab", "--ks-pass", f"env:{PASSWORD}",
                "--out", target, aligned, env=env)
            verification = run(apksigner, "verify", "--verbose", "--print-certs", target, env=env).stdout
            if re.findall(r"Signer #\d+ certificate SHA-256 digest: ([\da-f]{64})", verification) != [digests[key]] or \
                    "Verified using v2 scheme (APK Signature Scheme v2): true" not in verification:
                raise RuntimeError(f"Unexpected signing identity for {label}")
            run(zipalign, "-c", "-P", 16, 4, target, env=env)
            with target.open("rb") as stream:
                records.append({"artifact": target.name, "package": package, "certificateSha256": digests[key],
                                "apkSha256": hashlib.file_digest(stream, "sha256").hexdigest()})

        gradle("-I", "../tool/android_release_runtime.init.gradle", f"-DandhubPhase9Android={android}",
               f"-DandhubPhase9FlutterCache={cache}", "-Ptarget-platform=android-arm64", "-Psplit-per-abi=true",
               "-PandhubInboxBeta=true", f"-PandhubInboxBetaClientSigner={digests['client']}",
               ":core:test", ":platform:testDebugUnitTest", ":app:assembleRelease")
        host = ROOT / "build/app/outputs/apk/release/app-arm64-v8a-release-unsigned.apk"
        subprocess.run([sys.executable, "tool/check_foundation_manifests.py", "--inbox-beta", "--release-apk", str(host),
                        "--abi", "arm64-v8a"], cwd=ROOT, check=True)
        sign(host, "host", "host", HOST)

        gradle(f"-PandhubPreviewHostPackage={HOST}", f"-PandhubPreviewHostSigner={digests['host']}",
               ":ipc-sample:assembleExpensesRelease", ":ipc-sample:assembleExpensesDebug")
        sample = ROOT / "build/ipc-sample/outputs/apk/expenses"
        sign(sample / "release/ipc-sample-expenses-release-unsigned.apk", "expenses", "client", CLIENT)
        debug = sample / "debug/ipc-sample-expenses-debug.apk"
        sign(debug, "expenses-check", "client", CLIENT, debuggable=True)
        sign(debug, "wrong-signer", "alternate", CLIENT, debuggable=True)

    (output / "artifacts.json").write_text(json.dumps(records, indent=2) + "\n", encoding="utf-8")
    print("INBOX_BETA_CANDIDATE_PASS arm64 manifest distinct_pins disposable_lab_keys", flush=True)


if __name__ == "__main__":
    main()
