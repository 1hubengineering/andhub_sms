"""Stage a clean Android build input tree and fingerprint its source files."""

import argparse
import hashlib
import json
from pathlib import Path
import re
from shutil import copyfile


ROOT = Path(__file__).resolve().parents[1]
MODULES = ("app", "core", "platform", "ipc-contract", "ipc-sdk", "ipc-sample")


def input_files():
    yield from (
        "pubspec.yaml", "pubspec.lock", "l10n.yaml", "analysis_options.yaml",
        "android/settings.gradle.kts", "android/build.gradle.kts", "android/gradle.properties",
        "android/gradlew", "android/gradlew.bat", "android/gradle/wrapper/gradle-wrapper.jar",
        "android/gradle/wrapper/gradle-wrapper.properties",
    )
    for module in MODULES:
        yield f"android/{module}/build.gradle.kts"
        yield f"android/{module}/gradle.lockfile"
    for directory in ("lib", "pigeons", "test", *(f"android/{module}/src" for module in MODULES)):
        for path in (ROOT / directory).rglob("*"):
            relative = path.relative_to(ROOT).as_posix()
            if path.is_file() and not relative.startswith("lib/l10n/generated/"):
                yield relative


def java_path(path):
    return path.resolve(strict=True).as_posix().replace(":", r"\:")


def stage(destination, flutter_sdk, android_sdk, version_code):
    pubspec = (ROOT / "pubspec.yaml").read_text(encoding="utf-8")
    version = re.search(r"^version:\s*([0-9]+\.[0-9]+\.[0-9]+)\+([0-9]+)\s*$", pubspec, re.MULTILINE)
    if not version:
        raise ValueError("Expected a numeric app version and build counter in pubspec.yaml")
    overrides = {
        "flutter.sdk": java_path(flutter_sdk), "sdk.dir": java_path(android_sdk),
        "flutter.versionName": version[1], "flutter.versionCode": str(version_code or version[2]),
    }
    files = sorted(set(input_files()))
    destination.mkdir(parents=True, exist_ok=False)
    manifest = {}
    for relative in files:
        output = destination / relative
        output.parent.mkdir(parents=True, exist_ok=True)
        copyfile(ROOT / relative, output)
        with output.open("rb") as copied:
            manifest[relative] = hashlib.file_digest(copied, "sha256").hexdigest()
    encoded = json.dumps(manifest, indent=2, sort_keys=True).encode("utf-8") + b"\n"
    (destination / "source-inputs.sha256.json").write_bytes(encoded)
    (destination / "android/local.properties").write_text(
        "".join(f"{key}={value}\n" for key, value in overrides.items()), encoding="utf-8", newline="\n",
    )
    print(f"P9_SOURCE_STAGE {len(files)} files sha256={hashlib.sha256(encoded).hexdigest()}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True, help="A new build directory")
    parser.add_argument("--flutter-sdk", type=Path, required=True)
    parser.add_argument("--android-sdk", type=Path, required=True)
    parser.add_argument("--version-code", type=int, help="Override the build counter for a local upgrade fixture")
    args = parser.parse_args()
    if args.version_code is not None and not 1 <= args.version_code <= 2_100_000_000:
        parser.error("version code must be in Android's positive version-code range")
    stage(args.output, args.flutter_sdk, args.android_sdk, args.version_code)


if __name__ == "__main__":
    main()
