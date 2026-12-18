"""Run the offline owner/core smoke on a clean Pixel 4 emulator install."""

import argparse
import re
from pathlib import Path

from pixel4_ipc_smoke import HOST, PixelLab


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", required=True)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--access-control", action="store_true")
    args = parser.parse_args()
    lab = PixelLab(args)
    adb = lab.adb

    def visible(label):
        lab.tap(label, press=False, scroll=True)

    def tap(label):
        lab.tap(label, scroll=True)

    if not re.fullmatch(r"emulator-\d+", args.serial) or not adb("emu", "avd", "name").startswith("Pixel_4\n"):
        raise SystemExit("This smoke test requires the Pixel_4 AVD.")
    if adb("shell", "getprop", "sys.boot_completed") != "1":
        raise SystemExit("The Pixel 4 guest must finish booting first.")
    if f"package:{HOST}" in adb("shell", "pm", "list", "packages", "--user", "0", HOST).splitlines():
        raise SystemExit("An existing app installation would prevent a clean install.")

    wifi, data, airplane = (lab.setting(key) for key in ("wifi_on", "mobile_data", "airplane_mode_on"))
    if any(state not in ("0", "1") for state in (wifi, data, airplane)):
        raise SystemExit("Cannot determine the Pixel 4 network toggle states.")
    try:
        if "Success" not in adb("install", "--no-incremental", str(args.apk.resolve(strict=True)), timeout=130):
            raise RuntimeError("Could not install the foundation debug APK")
        lab.installed.add(HOST)
        lab.go_offline()

        lab.launch_owner()
        visible("Demo paused")
        tap("Start demo")
        visible("3 sample messages available on this device.")
        adb("shell", "am", "force-stop", HOST)
        lab.launch_owner()
        visible("Demo running")
        tap("Pause demo")
        visible("Demo paused")
        adb("shell", "am", "force-stop", HOST)
        lab.launch_owner()
        visible("Demo paused")
        print("P1_PIXEL_4_PASS offline_start typed_native_read enabled_and_paused_restore", flush=True)
        if args.access_control:
            tap("Apps")
            visible("Access paused")
            tap("Check access")
            visible("Access denied. All sample app access is paused.")
            lab.pair_simulated("metadata")
            visible("Metadata access")
            tap("Resume access")
            visible("Access active")
            tap("Check access")
            visible("2 sample messages available.")

            tap("Reconciliation")
            lab.pair_simulated("transactions")
            visible("Transaction metadata access")
            tap("Check access")
            visible("1 sample message available.")
            tap("Rotate pairing")
            lab.tap("Rotate pairing")
            lab.tap("Activity")
            visible("Reconciliation pairing rotated")
            lab.tap("Apps")
            tap("Expenses")
            tap("Revoke access")
            lab.tap("Revoke pairing")
            visible("Unpaired")
            tap("Check access")
            visible("Access denied. Pair this sample app first.")
            tap("Reconciliation")
            tap("Check access")
            visible("1 sample message available.")
            tap("Pause all access")
            visible("Access paused")
            adb("shell", "am", "force-stop", HOST)
            lab.owner()
            visible("Access paused")
            tap("Reconciliation")
            visible("Transaction metadata access")
            tap("Check access")
            visible("Access denied. All sample app access is paused.")
            print("P3_PIXEL_4_PASS offline_presets rotate revoke pause_restart accessible_controls", flush=True)
    finally:
        lab.cleanup(airplane, wifi, data)


if __name__ == "__main__":
    main()
