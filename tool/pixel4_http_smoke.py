"""Run the synthetic HTTP preview checks on the Pixel_4 AVD only."""

import argparse
import http.client
import json
import re
import socket
import subprocess
import time
from pathlib import Path

from pixel4_ipc_smoke import HOST, SNAPSHOT, PixelLab


DEVICE_PORT = 18765
AUTHORITY = f"127.0.0.1:{DEVICE_PORT}"
WINDOW = "from=1970-01-01T00:00:00Z&until=1970-01-01T00:00:10Z"


def read_port(lab):
    output = lab.adb("forward", "--no-rebind", "tcp:0", f"tcp:{DEVICE_PORT}")
    if not output.isdecimal() or not 1 <= int(output) <= 65535:
        raise RuntimeError("ADB did not allocate a local test port")
    return int(output)


def host_forward_is_local(port):
    # This repository's device lab runs on Windows. Inspect the host-side ADB
    # listener independently of the Android connector.
    result = subprocess.run(["netstat", "-ano", "-p", "tcp"], capture_output=True, text=True, check=True)
    listeners = []
    for line in result.stdout.splitlines():
        parts = line.split()
        if len(parts) == 5 and parts[3] == "LISTENING" and parts[1].endswith(f":{port}"):
            listeners.append(parts[1].rsplit(":", 1)[0])
    if not listeners or any(host not in ("127.0.0.1", "[::1]") for host in listeners):
        raise RuntimeError("The ADB test forward was not verified as host-loopback-only")


def get(port, target, expected, bearer=None, *, headers=None, method="GET"):
    connection = http.client.HTTPConnection("127.0.0.1", port, timeout=5)
    fields = {"Host": AUTHORITY, **(headers or {})}
    if bearer:
        fields["Authorization"] = "Bearer " + bearer
    try:
        connection.request(method, target, headers=fields)
        response = connection.getresponse()
        expected_codes = (expected,) if isinstance(expected, int) else expected
        if response.status not in expected_codes:
            raise RuntimeError(f"Unexpected HTTP status {response.status}, expected {expected}")
        if response.getheader("Cache-Control") != "no-store":
            raise RuntimeError("Missing no-store response policy")
        if response.getheader("Connection") != "close" or response.getheader("Access-Control-Allow-Origin") is not None:
            raise RuntimeError("Unexpected connection reuse or CORS response")
        return json.loads(response.read(96 * 1024))
    finally:
        connection.close()


def assert_closed(port, target="/v1/status"):
    for _ in range(15):
        try:
            get(port, target, 401)
        except (ConnectionError, http.client.RemoteDisconnected):
            return
        time.sleep(0.2)
    raise RuntimeError("The Android listener still accepts requests")


def open_lease(lab):
    lab.tap("Start HTTP preview", scroll=True)
    try:
        for attempt in range(8):
            tree = lab.owner_tree()
            if tree is None:
                time.sleep(0.5)
                continue
            for node in tree.iter("node"):
                if node.get("package") != HOST:
                    continue
                for label in (node.get("text", ""), node.get("content-desc", "")):
                    match = re.search(r"\bBearer ([A-Za-z0-9_-]{43})(?![A-Za-z0-9_-])", label)
                    if match:
                        return match[1]
            lab.scroll(forward=attempt < 3)
        raise RuntimeError("The fixture lease credential was not observable")
    finally:
        lab.adb("shell", "rm", "-f", SNAPSHOT)


def prove_bind(lab, marker="P5_ANDROID_LOOPBACK_PASS"):
    addresses = re.findall(r"\binet (\d+(?:\.\d+){3})/", lab.adb("shell", "ip", "-o", "-4", "addr", "show", "scope", "global"))
    if not addresses:
        raise RuntimeError("No non-loopback Android IPv4 address available to test")
    for address in [*addresses, "::1"]:
        result = subprocess.run(
            [lab.args.adb, "-s", lab.args.serial, "shell", "nc", "-w", "2", address, str(DEVICE_PORT)],
            capture_output=True, text=True, timeout=6,
        )
        if result.returncode == 0 or "refused" not in (result.stdout + result.stderr).lower():
            raise RuntimeError("A direct non-preview Android address did not demonstrably refuse the connection")
    print(f"{marker} non_loopback_ipv4_refused={len(addresses)} ipv6_loopback_refused=1", flush=True)


def schema_check(port, bearer):
    for headers in ({"Host": "localhost:18765"}, {"Origin": "http://127.0.0.1:18765"}, {"X-Forwarded-For": "127.0.0.1"}):
        get(port, "/v1/status", 403, bearer, headers=headers)
    get(port, "/v1/status", 401)
    get(port, "/v1/status", 401, "0" * 43)
    assert get(port, "/v1/status", 200, bearer)["features"] == ["sms_read"]
    assert get(port, "/v1/access", 200, bearer)["fields"] == ["timestamp", "direction"]
    assert get(port, "/v1/permissions", 200, bearer)["permissions"][0]["state"] == "not_applicable"
    assert get(port, "/v1/client", 200, bearer)["kind"] == "authenticated"
    get(port, "/v2/status", 404, bearer)
    get(port, "/v1/messages/search", 405, bearer, method="POST")
    get(port, "/v1/drafts", 403, bearer)
    get(port, "/v1/messages?" + WINDOW + "&limit=1&limit=2", 400, bearer)
    get(port, "/v1/messages?" + WINDOW + "&unknown=1", 400, bearer)
    get(port, "/v1/messages?" + WINDOW + "&cursor=bad", 400, bearer)
    get(port, "/v1/messages?" + WINDOW + "&cursor=00000000-0000-0000-0000-000000000000", 400, bearer)
    get(port, "/v1/messages?" + WINDOW + "&limit=51", 400, bearer)
    get(port, "/v1/messages?from=1970-01-01T00:00:00.000000001Z&until=1970-01-01T00:00:10Z", 400, bearer)
    get(port, "/v1/status", 431, bearer, headers={"X-Padding": "a" * 8192})
    get(port, "/v1/status", 413, bearer, headers={"Content-Length": "16385"})
    get(port, "/v1/status", 400, bearer, headers={"Transfer-Encoding": "chunked"})
    items = get(port, "/v1/messages?" + WINDOW, 200, bearer)["items"]
    assert len(items) == 2 and all(set(item) == {"id", "timestamp", "direction"} for item in items)
    assert all(item["direction"] == "incoming" for item in items)
    assert not get(port, "/v1/messages?" + WINDOW + "&direction=outgoing", 200, bearer)["items"]
    assert not get(port, "/v1/messages?" + WINDOW + "&senderIds=00000000-0000-0000-0000-000000000000", 200, bearer)["items"]
    detail = get(port, f"/v1/messages/{items[0]['id']}?fields=body&fields=direction", 200, bearer)
    assert set(detail) == {"id", "direction"}
    get(port, "/v1/messages/00000000-0000-0000-0000-000000000000", 404, bearer)
    ids = []
    cursor = None
    for _ in range(8):
        page = get(port, "/v1/messages?" + WINDOW + "&limit=1" + (f"&cursor={cursor}" if cursor else ""), 200, bearer)
        assert len(page["items"]) <= 1
        ids.extend(item["id"] for item in page["items"])
        cursor = page["nextCursor"]
        if not cursor:
            break
    assert not cursor and ids == [item["id"] for item in items]
    print("P5_HTTP_READ_PASS strict_input cache auth version metadata pagination detail scope", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", required=True)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--apk", type=Path, required=True)
    args = parser.parse_args()
    lab = PixelLab(args)
    adb = lab.adb
    if not re.fullmatch(r"emulator-\d+", args.serial) or not adb("emu", "avd", "name").startswith("Pixel_4\n"):
        raise SystemExit("This smoke test requires the Pixel_4 AVD.")
    if adb("shell", "getprop", "sys.boot_completed") != "1":
        raise SystemExit("Wait for the Pixel_4 guest to boot.")
    if f"package:{HOST}" in adb("shell", "pm", "list", "packages", "--user", "0", HOST).splitlines():
        raise SystemExit("An existing app installation prevents a clean smoke test.")
    before = {key: lab.setting(key) for key in ("airplane_mode_on", "wifi_on", "mobile_data")}
    if any(value not in ("0", "1") for value in before.values()):
        raise RuntimeError("Cannot record the emulator network settings")
    port = None
    try:
        if "Success" not in adb("install", "--no-incremental", str(args.apk.resolve(strict=True))):
            raise RuntimeError("Could not install the debug APK")
        lab.installed.add(HOST)
        port = read_port(lab)
        host_forward_is_local(port)
        lab.owner()
        assert_closed(port)
        lab.pair_simulated("metadata")
        lab.tap("Resume access", scroll=True)
        lab.tap("Local HTTP preview", scroll=True)
        bearer = open_lease(lab)
        schema_check(port, bearer)
        prove_bind(lab)
        adb("shell", "cmd", "connectivity", "airplane-mode", "enable")
        adb("shell", "svc", "wifi", "disable")
        for _ in range(20):
            if lab.setting("wifi_on") == "0" and lab.setting("airplane_mode_on") == "1":
                break
            time.sleep(0.3)
        else:
            raise RuntimeError("Offline Android prerequisites did not settle")
        get(port, "/v1/status", 200, bearer)
        lab.tap("Stop HTTP preview", scroll=True)
        assert_closed(port)
        new = open_lease(lab)
        assert new != bearer
        get(port, "/v1/status", 401, bearer)
        get(port, "/v1/status", 200, new)
        adb("shell", "input", "keyevent", "KEYCODE_SLEEP")
        assert_closed(port)
        adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
        adb("shell", "cmd", "statusbar", "collapse")
        adb("shell", "wm", "dismiss-keyguard")
        adb("shell", "am", "start", "-W", "-n", f"{HOST}/.MainActivity",
            "--ez", "enable-impeller", "false", "--ez", "enable-software-rendering", "true")
        assert_closed(port)
        adb("shell", "am", "force-stop", HOST)
        lab.owner()
        lab.tap("Reconciliation")
        lab.pair_simulated("transactions")
        lab.tap("Local HTTP preview", scroll=True)
        third = open_lease(lab)
        assert len(get(port, "/v1/messages?" + WINDOW, 200, third)["items"]) == 1
        for _ in range(64):
            response = get(port, "/v1/status", (200, 429), third)
            if response.get("error", {}).get("code") == "RATE_LIMITED":
                break
        else:
            raise RuntimeError("The preview did not enforce its read budget")
        print("P5_HTTP_READ_BUDGET_PASS", flush=True)
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        assert_closed(port)
        lab.tap("Local HTTP preview", scroll=True)
        fourth = open_lease(lab)
        get(port, "/v1/status", 200, fourth)
        adb("shell", "am", "force-stop", HOST)
        assert_closed(port)
        lab.owner()
        assert_closed(port)
        print("P5_PIXEL_4_PASS localhost owner_explicit_stop lease_rotation screen_off death_no_restart offline two_scopes", flush=True)
    finally:
        try:
            if port is not None:
                adb("forward", "--remove", f"tcp:{port}")
        finally:
            lab.cleanup(before["airplane_mode_on"], before["wifi_on"], before["mobile_data"])


if __name__ == "__main__":
    main()
