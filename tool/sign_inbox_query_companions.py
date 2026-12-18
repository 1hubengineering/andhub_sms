"""Sign the read-only inbox trial companion and separately signed emulator controls."""

import argparse
import hashlib
import json
import os
import re
import secrets
from pathlib import Path
from tempfile import TemporaryDirectory

from sign_pixel4_release_fixtures import PASSWORD_VARIABLE, run


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("companion", "expenses", "reconciliation", "output", "jdk", "build-tools"):
        parser.add_argument(f"--{name}", type=Path, required=True)
    args = parser.parse_args()
    env = dict(os.environ, JAVA_HOME=str(args.jdk.resolve(strict=True)))
    env[PASSWORD_VARIABLE] = secrets.token_hex(24)
    aapt = args.build_tools / "aapt.exe"
    signer = args.build_tools / "apksigner.bat"
    align = args.build_tools / "zipalign.exe"
    host_records = json.loads((args.output / "lab-signatures.json").read_text(encoding="utf-8"))
    host_signer = host_records[0]["certificateSha256"]
    fingerprints = {}
    records = []
    with TemporaryDirectory(prefix="andhub-inbox-companions-") as directory:
        temp = Path(directory)
        for role in ("expenses", "reconciliation"):
            run(args.jdk / "bin/keytool.exe", "-genkeypair", "-keystore", temp / f"{role}.p12",
                "-storetype", "PKCS12", "-storepass:env", PASSWORD_VARIABLE, "-alias", "lab", "-keyalg", "RSA",
                "-keysize", 2048, "-validity", 30, "-dname", f"CN=AndHub Inbox Trial {role}", env=env)
        for name, source, role in (("companion", args.companion, "expenses"), ("expenses", args.expenses, "expenses"),
                                   ("reconciliation", args.reconciliation, "reconciliation")):
            expected = f"org.andhub.samples.{role}"
            description = run(aapt, "dump", "badging", source, env=env).stdout
            if not description.startswith(f"package: name='{expected}'") or ("application-debuggable" in description) != (name != "companion"):
                raise RuntimeError("Unexpected companion package or debuggable status")
            permissions = run(aapt, "dump", "permissions", source, env=env).stdout
            requested = {line for line in permissions.splitlines() if line.startswith("uses-permission")}
            if requested - {f"uses-permission: name='{expected}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION'"}:
                raise RuntimeError("The companion requested an unexpected permission")
            aligned = temp / f"{name}-aligned.apk"
            output = args.output / f"{name}.apk"
            run(align, "-P", "16", "4", source, aligned, env=env)
            run(signer, "sign", "--ks", temp / f"{role}.p12", "--ks-key-alias", "lab", "--ks-pass",
                f"env:{PASSWORD_VARIABLE}", "--out", output, aligned, env=env)
            description = run(signer, "verify", "--verbose", "--print-certs", output, env=env).stdout
            fingerprint, = re.findall(r"Signer #\d+ certificate SHA-256 digest: ([\da-f]{64})", description)
            if "Verified using v2 scheme (APK Signature Scheme v2): true" not in description:
                raise RuntimeError("The companion is missing its v2 signature")
            run(align, "-c", "-P", "16", "4", output, env=env)
            fingerprints[name] = fingerprint
            with output.open("rb") as stream:
                records.append({"fixture": name, "certificateSha256": fingerprint,
                                "apkSha256": hashlib.file_digest(stream, "sha256").hexdigest()})
    if fingerprints["companion"] != fingerprints["expenses"] or len({host_signer, *fingerprints.values()}) != 3:
        raise RuntimeError("Expected independent host, Expenses and Reconciliation identities")
    (args.output / "companion-signatures.json").write_text(json.dumps(records, indent=2) + "\n", encoding="utf-8")
    print("INBOX_COMPANION_SIGNATURES_PASS release_no_sms_or_network_permissions independent_signers")


if __name__ == "__main__":
    main()
