"""Rehearse an offline clean install and signed upgrade of the synthetic APK."""

import argparse
from pathlib import Path
import re
import subprocess

from pixel4_ipc_smoke import EXPENSES, HOST, RECONCILIATION, UNKNOWN, PixelLab


def install(lab, apk, *, update):
    flags = ["--no-incremental", "--no-streaming"]
    if update:
        flags.append("-r")
    return subprocess.run(
        [lab.args.adb, "-s", lab.args.serial, "install", *flags, str(apk.resolve(strict=True))],
        capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=90,
    )


def verify_package(lab, expected):
    installed = lab.adb("shell", "dumpsys", "package", HOST)
    if not re.search(rf"\bversionCode={expected}\b", installed):
        raise RuntimeError(f"Expected installed version code {expected}")
    if re.search(r"android\.permission\.(?:INTERNET|READ_SMS|SEND_SMS|RECEIVE_SMS|READ_CONTACTS)\b", installed):
        raise RuntimeError("A release package requested network, SMS or contacts access")
    services = lab.adb(
        "shell", "cmd", "package", "query-services", "--brief",
        "-n", f"{HOST}/.ipc.SyntheticSmsService",
    )
    if HOST in services:
        raise RuntimeError("Release IPC preview service is present")


def exercise(lab):
    args = lab.args
    lab.go_offline()
    first = install(lab, args.first, update=False)
    if first.returncode or "Success" not in first.stdout:
        raise RuntimeError(f"Clean install failed: {first.stderr.strip()}")
    lab.installed.add(HOST)
    verify_package(lab, args.first_code)
    lab.launch_owner()
    lab.tap("Access paused", press=False, scroll=True)
    lab.tap("Start demo", scroll=True)
    lab.tap("3 sample messages available on this device.", press=False, scroll=True)
    lab.tap("Settings")
    lab.tap("Connections", scroll=True)
    lab.tap("The local HTTP preview is available in Android debug builds.", press=False, scroll=True)
    lab.tap("Pairing installed Android samples is unavailable in this build.", press=False, scroll=True)
    lab.adb("shell", "input", "keyevent", "KEYCODE_BACK")
    lab.owner()
    lab.pair_simulated("metadata")
    lab.tap("Simulated app paired", press=False, scroll=True)
    print("P9_PIXEL4_CLEAN_INSTALL offline synthetic_demo release_adapters_disabled", flush=True)

    wrong_signer = install(lab, args.wrong_signer, update=True)
    if wrong_signer.returncode == 0 or "INSTALL_FAILED_UPDATE_INCOMPATIBLE" not in (
        wrong_signer.stdout + wrong_signer.stderr
    ):
        raise RuntimeError("Expected Android to reject the differently signed update")
    verify_package(lab, args.first_code)
    print("P9_PIXEL4_WRONG_SIGNER INSTALL_FAILED_UPDATE_INCOMPATIBLE version_retained", flush=True)

    upgrade = install(lab, args.upgrade, update=True)
    if upgrade.returncode or "Success" not in upgrade.stdout:
        raise RuntimeError(f"Signed upgrade failed: {upgrade.stderr.strip()}")
    verify_package(lab, args.upgrade_code)
    lab.owner()
    lab.tap("Simulated app paired", press=False, scroll=True)
    lab.tap("Access paused", press=False, scroll=True)
    lab.tap("Resume access", scroll=True)
    lab.tap("Check access", scroll=True)
    lab.tap("2 sample messages available.", press=False, scroll=True)
    lab.tap("Revoke access", scroll=True)
    lab.tap("Revoke pairing")
    lab.tap("Unpaired", press=False, scroll=True)
    print("P9_PIXEL4_SIGNED_UPGRADE offline persisted_grant paused_default scoped_read revocation", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", required=True)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--first", type=Path, required=True)
    parser.add_argument("--first-code", type=int, required=True)
    parser.add_argument("--upgrade", type=Path, required=True)
    parser.add_argument("--upgrade-code", type=int, required=True)
    parser.add_argument("--wrong-signer", type=Path, required=True)
    args = parser.parse_args()
    if args.first_code >= args.upgrade_code:
        parser.error("The update version code must exceed the installed version code")
    lab = PixelLab(args)
    if not re.fullmatch(r"emulator-\d+", args.serial) or not lab.adb("emu", "avd", "name").startswith("Pixel_4\n"):
        raise SystemExit("This trial requires the Pixel_4 emulator.")
    if lab.adb("shell", "getprop", "sys.boot_completed") != "1":
        raise SystemExit("Wait for the Pixel_4 guest to boot.")
    if any(lab.adb("shell", "pm", "path", app, check=False) for app in (HOST, EXPENSES, RECONCILIATION, UNKNOWN)):
        raise SystemExit("An existing workspace app prevents a clean release trial.")
    keys = ("airplane_mode_on", "wifi_on", "mobile_data")
    settings = tuple(map(lab.setting, keys))
    if any(state not in ("0", "1") for state in settings):
        raise SystemExit("Could not record the Pixel_4 network settings.")
    try:
        exercise(lab)
    finally:
        lab.cleanup(*settings)
    if lab.adb("shell", "pm", "path", HOST, check=False) or tuple(map(lab.setting, keys)) != settings:
        raise RuntimeError("Fixture clean-up did not restore the prior emulator state")
    print("P9_PIXEL4_RELEASE_PASS fixture_removed network_restored", flush=True)


if __name__ == "__main__":
    main()
