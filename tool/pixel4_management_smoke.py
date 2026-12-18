"""Exercise the owner management UI on the Pixel_4 AVD using only synthetic data."""

import argparse
import http.client
import json
import re
import subprocess
from pathlib import Path

from pixel4_http_smoke import AUTHORITY, assert_closed, get, host_forward_is_local, open_lease, read_port
from pixel4_ipc_smoke import HOST, PixelLab


def capture_dashboard(lab, destination):
    if destination is None:
        return
    with destination.open("wb") as screenshot:
        subprocess.run([lab.args.adb, "-s", lab.args.serial, "exec-out", "screencap", "-p"],
                       stdout=screenshot, check=True, timeout=15)


def check_preview_wire(port, bearer):
    assert get(port, "/v1/status", 200, bearer)["features"] == ["sms_read"]
    headers = {"Host": AUTHORITY, "Authorization": "Bearer " + bearer,
               "Accept": "application/json, text/event-stream", "Content-Type": "application/json",
               "MCP-Protocol-Version": "2025-11-25"}

    def post(expected, payload):
        connection = http.client.HTTPConnection("127.0.0.1", port, timeout=5)
        try:
            connection.request("POST", "/mcp/v1", json.dumps({"jsonrpc": "2.0", **payload}), headers)
            response = connection.getresponse()
            assert response.status == expected
            return response.read(48 * 1024)
        finally:
            connection.close()

    initialized = json.loads(post(200, {"id": 1, "method": "initialize", "params": {
        "protocolVersion": "2025-11-25", "capabilities": {}, "clientInfo": {"name": "owner-smoke", "version": "1"},
    }}))
    assert initialized["result"]["protocolVersion"] == "2025-11-25"
    assert post(202, {"method": "notifications/initialized"}) == b""
    tools = json.loads(post(200, {"id": 2, "method": "tools/list"}))["result"]["tools"]
    assert len(tools) == 6 and tools[0]["name"] == "sms_status"


def check_management(lab, dashboard):
    adb = lab.adb
    capture_dashboard(lab, dashboard)
    lab.tap("Getting started")
    lab.tap("Device permissions", scroll=True)
    lab.tap("Read SMS", press=False)
    lab.tap("Permission not requested", press=False)
    print("P7_ONBOARDING_PASS permission status on the offline preview", flush=True)
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    lab.tap("Apps")
    lab.tap("Check access", scroll=True)
    lab.tap("Access denied. All sample app access is paused.", press=False, scroll=True)
    lab.tap("Pair metadata", scroll=True)
    lab.tap("Cancel")
    lab.tap("Unpaired", press=False, scroll=True)
    lab.pair_simulated("metadata")
    lab.tap("Resume access", scroll=True)
    lab.tap("Check access", scroll=True)
    lab.tap("2 sample messages available.", press=False, scroll=True)
    lab.pair_simulated("transactions")
    lab.tap("Check access", scroll=True)
    lab.tap("1 sample message available.", press=False, scroll=True)
    print("P7_GRANT_PASS pause denial cancel pairing and narrow scope", flush=True)
    lab.tap("Activity")
    lab.tap("Reads")
    lab.tap("Expenses read allowed", press=False)
    lab.tap("Settings")
    lab.tap("Connections")
    lab.tap("Local HTTP preview off", press=False)
    lab.tap("MCP tool explorer", scroll=True)
    lab.tap("sms_status", press=False, contains=True)
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    lab.tap("REST endpoint explorer", scroll=True)
    lab.tap("/v1/status", press=False, contains=True)
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    print("P7_MANAGEMENT_PASS offline permissions denied cancel grant_change activity explorer", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", required=True)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--dashboard", type=Path)
    parser.add_argument("--preview-only", action="store_true", help="Run the preview, revocation and large-text checks with a fresh pairing")
    args = parser.parse_args()
    lab = PixelLab(args)
    adb = lab.adb
    if not re.fullmatch(r"emulator-\d+", args.serial) or not adb("emu", "avd", "name").startswith("Pixel_4\n"):
        raise SystemExit("This smoke test requires the Pixel_4 AVD.")
    if adb("shell", "getprop", "sys.boot_completed") != "1":
        raise SystemExit("Wait for the Pixel_4 guest to boot.")
    if f"package:{HOST}" in adb("shell", "pm", "list", "packages", "--user", "0", HOST).splitlines():
        raise SystemExit("An existing installation prevents a clean management UI smoke test.")
    before = {key: lab.setting(key) for key in ("airplane_mode_on", "wifi_on", "mobile_data")}
    if any(value not in ("0", "1") for value in before.values()):
        raise RuntimeError("Cannot record the emulator network settings")
    font = adb("shell", "settings", "get", "system", "font_scale")
    forwarded = None
    try:
        if "Success" not in adb("install", "--no-incremental", "--no-streaming", str(args.apk.resolve(strict=True)), timeout=130):
            raise RuntimeError("Could not install the debug APK")
        lab.installed.add(HOST)
        print("P7_FIXTURE_INSTALLED", flush=True)
        lab.go_offline()
        lab.launch_owner()
        lab.tap("Access paused", press=False)
        if args.preview_only:
            lab.tap("Apps")
            lab.pair_simulated("metadata")
            lab.tap("Resume access", scroll=True)
        else:
            check_management(lab, args.dashboard)

        forwarded = read_port(lab)
        host_forward_is_local(forwarded)
        lab.tap("Apps")
        lab.tap("Local HTTP preview", scroll=True)
        bearer = open_lease(lab)
        check_preview_wire(forwarded, bearer)
        print("P7_LOCALHOST_WIRE_PASS REST status and six MCP tools", flush=True)
        lab.tap("Check preview access", scroll=True)
        lab.tap("The preview credential and read grant are active.", press=False, scroll=True)
        lab.tap("Pause all access", scroll=True)
        lab.tap("Access paused", press=False, scroll=True)
        assert_closed(forwarded)
        lab.tap("Reconciliation", scroll=True)
        lab.pair_simulated("metadata")
        lab.tap("Settings")
        lab.tap("Revoke all pairings", scroll=True)
        lab.tap("Revoke all")
        lab.tap("Activity")
        lab.tap("All pairings revoked", press=False)
        adb("shell", "am", "force-stop", HOST)
        lab.owner()
        lab.tap("Access paused", press=False)
        lab.tap("Unpaired", press=False)
        lab.tap("Reconciliation")
        lab.tap("Unpaired", press=False)
        print("P7_EMERGENCY_PASS live_grant_check closes_localhost revoke_all persisted", flush=True)

        adb("shell", "settings", "put", "system", "font_scale", "1.5")
        adb("shell", "am", "force-stop", HOST)
        lab.launch_owner()
        lab.tap("Access paused", press=False)
        lab.tap("Settings")
        lab.tap("Device permissions", scroll=True)
        lab.tap("Permission not requested", press=False, scroll=True)
        print("P7_PIXEL_4_PASS increased_system_text navigation device_permissions", flush=True)
    finally:
        try:
            if forwarded is not None:
                adb("forward", "--remove", f"tcp:{forwarded}")
        finally:
            try:
                if font == "null":
                    adb("shell", "settings", "delete", "system", "font_scale")
                else:
                    adb("shell", "settings", "put", "system", "font_scale", font)
            finally:
                lab.cleanup(before["airplane_mode_on"], before["wifi_on"], before["mobile_data"])


if __name__ == "__main__":
    main()
