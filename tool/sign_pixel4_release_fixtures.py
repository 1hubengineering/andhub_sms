"""Use short-lived lab keys to sign local Android acceptance APKs."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import subprocess
from tempfile import TemporaryDirectory

from check_foundation_manifests import check_release_abis


PASSWORD_VARIABLE = "ANDHUB_PIXEL4_LAB_PASSWORD"
PACKAGE = "com.example.andhub_sms"


def run(command, *args, env, check=True):
    return subprocess.run(
        [str(command), *map(str, args)], check=check, env=env,
        capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=90,
    )


def fixture_code(apk, aapt, apksigner, env, *, read_trial, inbox_query=False):
    description = run(aapt, "dump", "badging", apk, env=env).stdout
    package = re.search(r"^package: name='([^']+)' versionCode='(\d+)'", description)
    expected_package = PACKAGE + (".readtrial" if read_trial else ".inboxquery" if inbox_query else "")
    if not package or package[1] != expected_package:
        raise ValueError("Expected the synthetic development package")
    permission_dump = run(aapt, "dump", "permissions", apk, env=env).stdout
    requested = [line for line in permission_dump.splitlines() if line.startswith("uses-permission")]
    allowed = {f"uses-permission: name='{expected_package}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION'"}
    if read_trial or inbox_query:
        allowed.add("uses-permission: name='android.permission.READ_SMS'")
    if inbox_query:
        allowed.add("uses-permission: name='android.permission.READ_PHONE_STATE'")
        allowed.add("uses-permission: name='android.permission.READ_CONTACTS'")
    if set(requested) != allowed:
        raise ValueError("Unexpected permissions in fixture")
    check_release_abis(apk, "arm64-v8a" if read_trial or inbox_query else "x86_64")
    if run(apksigner, "verify", apk, env=env, check=False).returncode == 0:
        raise ValueError("Expected an unsigned fixture")
    return int(package[2])


def sign(args):
    keytool = args.jdk / "bin/keytool.exe"
    aapt = args.build_tools / "aapt.exe"
    apksigner = args.build_tools / "apksigner.bat"
    zipalign = args.build_tools / "zipalign.exe"
    env = dict(os.environ, JAVA_HOME=str(args.jdk.resolve(strict=True)))
    versions = [
        fixture_code(apk, aapt, apksigner, env, read_trial=args.read_trial, inbox_query=args.inbox_query)
        for apk in (args.first, args.upgrade)
    ]
    if versions[0] >= versions[1]:
        raise ValueError("Expected an increase in version code")
    args.output.mkdir(parents=True, exist_ok=False)
    results = []
    with TemporaryDirectory(prefix="andhub-release-lab-") as work:
        temp = Path(work)
        keys = []
        env[PASSWORD_VARIABLE] = secrets.token_hex(24)
        for label in (("read-trial",) if args.read_trial or args.inbox_query else ("primary", "mismatch")):
            key = temp / f"{label}.p12"
            run(
                keytool, "-genkeypair", "-keystore", key, "-storetype", "PKCS12",
                "-storepass:env", PASSWORD_VARIABLE, "-alias", "fixture", "-keyalg", "RSA",
                "-keysize", 2048, "-validity", 30, "-dname", f"CN=AndHub Android Lab {label}", env=env,
            )
            keys.append(key)
        cases = (
            ("first", args.first, keys[0], versions[0]),
            ("upgrade", args.upgrade, keys[0], versions[1]),
        )
        if not (args.read_trial or args.inbox_query):
            cases += (("wrong-signer", args.upgrade, keys[1], versions[1]),)
        for name, source, key, version in cases:
            aligned = temp / f"{name}-aligned.apk"
            output = args.output / f"{name}.apk"
            run(zipalign, "-P", "16", "4", source, aligned, env=env)
            run(apksigner, "sign", "--ks", key, "--ks-key-alias", "fixture",
                "--ks-pass", f"env:{PASSWORD_VARIABLE}", "--out", output, aligned, env=env)
            report = run(apksigner, "verify", "--verbose", "--print-certs", output, env=env).stdout
            certificates = re.findall(r"Signer #\d+ certificate SHA-256 digest: ([\da-f]{64})", report)
            if len(certificates) != 1 or "Verified using v2 scheme (APK Signature Scheme v2): true" not in report:
                raise RuntimeError("Expected one v2 APK signing identity")
            run(zipalign, "-c", "-P", "16", "4", output, env=env)
            with output.open("rb") as stream:
                apk_hash = hashlib.file_digest(stream, "sha256").hexdigest()
            results.append({
                "fixture": name, "versionCode": version, "apkSha256": apk_hash,
                "certificateSha256": certificates[0],
            })
    first, upgrade, *others = [result["certificateSha256"] for result in results]
    if first != upgrade or first in others:
        raise RuntimeError("Fixture signing identities do not match the planned test cases")
    (args.output / "lab-signatures.json").write_text(json.dumps(results, indent=2) + "\n", encoding="utf-8")
    print("ANDROID_LAB_SIGNATURES_PASS same_signer_upgrade temporary_keys_removed")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--first", type=Path, required=True)
    parser.add_argument("--upgrade", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--jdk", type=Path, required=True)
    parser.add_argument("--build-tools", type=Path, required=True)
    trial = parser.add_mutually_exclusive_group()
    trial.add_argument("--read-trial", action="store_true", help="Sign the ARM64 read-only trial pair")
    trial.add_argument("--inbox-query", action="store_true", help="Sign the ARM64 Binder inbox trial pair")
    sign(parser.parse_args())


if __name__ == "__main__":
    main()
