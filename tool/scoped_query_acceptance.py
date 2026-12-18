"""Exercise the scoped synthetic query acceptance matrix on an approved Android lab target."""

import argparse
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
import hashlib
import re
import subprocess
import time
import uuid
from pathlib import Path
from urllib.parse import urlencode

from pixel4_http_smoke import assert_closed, get, host_forward_is_local, read_port
from pixel4_ipc_smoke import EXPENSES, HOST, RECONCILIATION, PixelLab
from pixel4_mcp_smoke import Wire, direct_guest, handshake
from pixel4_query_smoke import VERIFICATION, issue


MISSING = "00000000-0000-0000-0000-000000000000"


class ScopedLab(PixelLab):
    def install(self, package, name, update=False):
        if not self.args.samsung:
            return super().install(package, name, update)
        apk = (self.args.apks / f"{name}.apk").resolve(strict=True)
        flags = ["--no-incremental", "--no-streaming", "--user", "0"] + (["-r"] if update else [])
        result = subprocess.run([self.args.adb, "-s", self.args.serial, "install", *flags, str(apk)],
                                capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=120)
        if result.returncode or "Success" not in result.stdout:
            failure = re.search(r"INSTALL_FAILED_[A-Z_]+", result.stdout + result.stderr)
            raise RuntimeError(f"Samsung fixture install failed for {name}: {failure[0] if failure else result.returncode}")
        self.installed.add(package)


def review(lab, name, *, existing=False, changes=()):
    if name != "Expenses" or existing:
        lab.tap(f"{'Edit' if existing else 'Add'} {name} {'access' if existing else 'client'}", scroll=True)
    else:
        lab.tap("Requested access", press=False, contains=True, scroll=True)
    lab.tap(f"Review {name} access", press=False)
    if not existing:
        lab.tap("Bank A", scroll=True)
        lab.tap("SIM in results", scroll=True)
        lab.tap("Allowed queries", scroll=True, contains=True)
        lab.tap("Search message text", scroll=True)
    for label in changes:
        lab.tap(label, scroll=True, contains=label == "Allowed queries")
    lab.tap("Allow selected access")
    title = f"Review {name} access"
    for _ in range(6):
        tree = lab.owner_tree()
        if tree is not None and not any(title in (node.get("text"), node.get("content-desc"))
                                        for node in tree.iter("node")):
            return
    raise RuntimeError(f"The owner review for {name} did not close after approval")


def revoke(lab, name):
    lab.tap(f"Revoke {name} access", scroll=True)
    lab.tap(f"Revoke {name}")


def android(lab, command, expected, timeout=25):
    marker = "QRY03_CHECK_" + uuid.uuid4().hex[:12]
    lab.adb("shell", "log", "-t", "AndHubIpcSample", marker)
    lab.adb("shell", "am", "broadcast", "-a", f"{EXPENSES}.SCOPED_LAB_CHECK", "-p", EXPENSES,
            "--es", "ipc_check", command)
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        logs = lab.adb("logcat", "-d", "-s", "AndHubIpcSample:I", "*:S").rpartition(marker)[2]
        if match := re.search(rf"IPC_SAMPLE {re.escape(command)} ([A-Z0-9_]+)", logs):
            if match[1] != expected:
                raise RuntimeError(f"{command} returned {match[1]}, expected {expected}")
            return
        time.sleep(0.3)
    raise RuntimeError(f"No sample result for {command}")


class Network:
    def __init__(self, port, token, mcp):
        self.port, self.token, self.mcp = port, token, mcp
        self.wire = Wire(port, token, timeout=55)
        if mcp:
            handshake(self.wire)
        access = self.access()
        self.window = {key: access[key] for key in ("from", "until")}
        self.sims = {item["slot"]: item["id"] for item in access["sims"]}

    def access(self):
        return self.wire.call("sms_access") if self.mcp else get(self.port, "/v1/access", 200, self.token)

    def list(self, status=200, *, error=None, **filters):
        args = {**self.window, **filters}
        if self.mcp:
            if status == 401:
                return self.wire.send(401, self.list_call(args))
            return self.wire.call("sms_list_messages", args, error=error)
        return self.wire.send(status, method="GET", path="/v1/messages?" + urlencode(args, doseq=True),
                              extra={"Content-Type": None})

    def list_call(self, args):
        return {"jsonrpc": "2.0", "id": 1, "method": "tools/call",
                "params": {"name": "sms_list_messages", "arguments": args}}

    def search(self, term, denied=False, **filters):
        args = {**self.window, "query": term, **filters}
        if self.mcp:
            return self.wire.call("sms_search_messages", args, error="ACCESS_DENIED" if denied else None)
        return self.wire.send(403 if denied else 200, args, path="/v1/messages/search")

    def missing(self, message_id):
        if self.mcp:
            self.wire.call("sms_get_message", {"messageId": message_id}, error="NOT_FOUND")
        else:
            assert get(self.port, f"/v1/messages/{message_id}", 404, self.token)["error"]["code"] == "NOT_FOUND"


def start_leases(lab, port):
    return Network(port, issue(lab, "REST"), False), Network(port, issue(lab, "MCP"), True)


def stop_leases(lab, port):
    lab.tap("Stop query preview", scroll=True)
    assert_closed(port)


def hold_response(lab, surface, action, revoke_grant):
    def control(command):
        lab.adb("shell", "am", "broadcast", "-a", f"{HOST}.SCOPED_LAB_RESPONSE", "-p", HOST,
                "--es", "command", command, "--es", "surface", surface)

    marker = "QRY03_HOLD_" + uuid.uuid4().hex[:12]
    lab.adb("shell", "log", "-t", "AndHubScopedLab", marker)
    control("arm")
    with ThreadPoolExecutor(max_workers=1) as executor:
        pending = executor.submit(action)
        try:
            end = time.monotonic() + 12
            while time.monotonic() < end:
                logs = lab.adb("logcat", "-d", "-s", "AndHubScopedLab:I", "*:S").rpartition(marker)[2]
                if f"QUERY_RESPONSE_HELD_{surface}" in logs:
                    break
                if pending.done():
                    raise RuntimeError(f"{surface} returned before the checkpoint was reached")
                time.sleep(0.25)
            else:
                raise RuntimeError(f"No {surface} pre-response checkpoint")
            revoke_grant()
        finally:
            control("release")
        result = pending.result(timeout=54)
    if surface != "ANDROID":
        assert result["error"]["code"] == "INVALID_CREDENTIAL" and "items" not in result


def verify_network_scope(lab, network, name):
    baseline = network.list()["items"]
    assert len(baseline) == 2 and {row["sender"] for row in baseline} == {"BANK-A"}
    assert all("body" not in row for row in baseline)
    for filters in ({"senders": ["WALLET-B"]}, {"direction": "outgoing"},
                    {"simId": MISSING}, {"from": "1970-01-01T00:00:00Z", "until": "1970-02-01T00:00:00Z"}):
        assert network.list(**filters)["items"] == []
    network.search("verification", denied=True)
    review(lab, name, existing=True, changes=("Include verification codes",))
    if not network.access()["verificationMessages"]:
        review(lab, name, existing=True, changes=("Include verification codes",))
    assert network.access()["verificationMessages"], f"The {name} verification switch did not enable"
    assert {row["body"] for row in network.search("VERIFICATION")["items"]} == VERIFICATION
    assert network.search("865632")["items"] == []
    outside = network.search("verification", simId=network.sims[2])["items"][0]["id"]
    cursor = network.list(limit=1)["nextCursor"]
    review(lab, name, existing=True, changes=("SIM 2",))
    assert len(network.list()["items"]) == 2 and len(network.search("verification")["items"]) == 1
    assert network.list(simId=network.sims[2])["items"] == []
    assert network.search("verification", simId=network.sims[2])["items"] == []
    network.missing(outside)
    response = network.list(400, error="INVALID_CURSOR", limit=1, cursor=cursor)
    if not network.mcp:
        assert response["error"]["code"] == "INVALID_CURSOR"
    verification = network.search("verification")["items"][0]["id"]
    review(lab, name, existing=True, changes=("Include verification codes", "Message text"))
    assert len(network.list()["items"]) == 1 and network.search("verification")["items"] == []
    network.missing(verification)
    assert len(network.search("payment")["items"]) == 1
    review(lab, name, existing=True, changes=("Allowed queries", "Search message text"))
    network.search("payment", denied=True)
    review(lab, name, existing=True, changes=("SIM 2", "Allowed queries", "Search message text"))


def wrong_signer(lab):
    lab.sample(EXPENSES, "scoped-pair", "REVIEW_OPENED")
    review(lab, "Expenses")
    lab.sample(EXPENSES, "scoped-connect", "SCOPED_2_FULL_0_OTHER_BODY_0")
    lab.remove(EXPENSES)
    lab.install(EXPENSES, "wrong-signer")
    lab.sample(EXPENSES, "scoped-connect", "ACCESS_DENIED")
    print("QRY03_WRONG_SIGNER_PASS scoped_android_previous_grant", flush=True)


def screen_lock(lab, port):
    Network(port, issue(lab, "REST"), False)
    try:
        lab.adb("shell", "input", "keyevent", "KEYCODE_SLEEP")
        assert_closed(port)
        print("QRY03_SCREEN_LOCK_PASS active_localhost_lease_closed", flush=True)
    finally:
        lab.adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
        lab.adb("shell", "wm", "dismiss-keyguard")


def exercise_tail(lab, port):
    if HOST not in lab.installed:
        lab.install(HOST, "host")
    lab.install(EXPENSES, "expenses")
    lab.go_offline()
    lab.launch_owner()
    lab.tap("Resume access", scroll=True)
    wrong_signer(lab)
    lab.launch_owner()
    lab.tap("SMS query clients", scroll=True)
    review(lab, "REST")
    screen_lock(lab, port)


def exercise(lab, port):
    if not lab.args.samsung:
        lab.go_offline()
    if HOST not in lab.installed:
        lab.install(HOST, "host")
    lab.install(EXPENSES, "expenses")
    lab.install(RECONCILIATION, "reconciliation")
    if lab.args.samsung:
        lab.go_offline()
    lab.launch_owner()
    lab.tap("Resume access", scroll=True)
    lab.sample(EXPENSES, "scoped-connect", "ACCESS_DENIED")
    lab.sample(RECONCILIATION, "scoped-connect", "ACCESS_DENIED")
    lab.sample(EXPENSES, "scoped-pair", "REVIEW_OPENED")
    review(lab, "Expenses")
    lab.sample(EXPENSES, "scoped-connect", "SCOPED_2_FULL_0_OTHER_BODY_0")
    lab.launch_owner()
    lab.tap("SMS query clients", scroll=True)
    review(lab, "REST")
    review(lab, "MCP")

    if not lab.args.resume_network:
        review(lab, "Expenses", existing=True, changes=("Include verification codes",))
        android(lab, "scoped-access", "APPROVED_SCOPE_PASS")
        android(lab, "scoped-save-sim2", "DETAIL_HELD")
        android(lab, "scoped-detail", "DETAIL_PASS")
        android(lab, "scoped-hold", "CURSOR_HELD")
        review(lab, "Expenses", existing=True, changes=("SIM 2",))
        android(lab, "scoped-list", "SCOPED_2_FULL_1_OTHER_BODY_0")
        android(lab, "scoped-search", "SCOPED_1_FULL_1_OTHER_BODY_0")
        android(lab, "scoped-saved-detail", "NOT_FOUND")
        android(lab, "scoped-continue", "INVALID_CURSOR")
        android(lab, "scoped-save-verification", "DETAIL_HELD")
        review(lab, "Expenses", existing=True, changes=("Include verification codes", "Message text"))
        android(lab, "scoped-list", "SCOPED_1_FULL_0_OTHER_BODY_1")
        android(lab, "scoped-search", "SCOPED_0_FULL_0_OTHER_BODY_0")
        android(lab, "scoped-saved-detail", "NOT_FOUND")
        review(lab, "Expenses", existing=True, changes=("SIM 2",))
        print("QRY03_ANDROID_PASS proposed_effective_scope sim_edit stale_id cursor verification_independence", flush=True)

    rest, mcp = start_leases(lab, port)
    direct_guest(lab, mcp.token)
    get(port, "/v1/access", 401, "0" * 43)
    get(port, "/v1/access", 401, mcp.token)
    Wire(port, "0" * 43).send(401, {"jsonrpc": "2.0", "id": 1, "method": "ping"})
    Wire(port, rest.token).send(401, {"jsonrpc": "2.0", "id": 1, "method": "ping"})
    verify_network_scope(lab, rest, "REST")
    assert len(mcp.list()["items"]) == 2 and not mcp.access()["verificationMessages"]
    stop_leases(lab, port)
    rest, mcp = start_leases(lab, port)
    verify_network_scope(lab, mcp, "MCP")
    assert not rest.access()["verificationMessages"]
    print("QRY03_NETWORK_SCOPE_PASS forged_wrong_route_credentials sim_edit stale_id cursor verification", flush=True)

    stop_leases(lab, port)
    rest, mcp = start_leases(lab, port)
    rest_cursor = rest.list(limit=1)["nextCursor"]
    mcp_cursor = mcp.list(limit=1)["nextCursor"]
    assert rest_cursor and mcp_cursor
    hold_response(lab, "REST", lambda: rest.list(401), lambda: revoke(lab, "REST"))
    rest.list(401, limit=1, cursor=rest_cursor)
    assert mcp.list(limit=1, cursor=mcp_cursor)["items"]
    android(lab, "scoped-hold", "CURSOR_HELD")
    hold_response(lab, "MCP", lambda: mcp.list(401), lambda: revoke(lab, "MCP"))
    mcp.list(401, limit=1, cursor=mcp_cursor)
    android(lab, "scoped-continue", "CONTINUED_1")
    review(lab, "REST")
    rest = Network(port, issue(lab, "REST"), False)
    hold_response(lab, "ANDROID", lambda: android(lab, "scoped-list", "ACCESS_DENIED", timeout=55),
                  lambda: revoke(lab, "Expenses"))
    android(lab, "scoped-continue", "ACCESS_DENIED")
    assert rest.list()["items"]
    print("QRY03_IN_FLIGHT_PASS android_rest_mcp held_response revoked_cursor surviving_client", flush=True)

    review(lab, "MCP")
    mcp = Network(port, issue(lab, "MCP"), True)
    previous = mcp.token
    mcp = Network(port, issue(lab, "MCP"), True)
    assert mcp.token != previous
    Wire(port, previous).send(401, {"jsonrpc": "2.0", "id": 1, "method": "ping"})
    stop_leases(lab, port)
    rest, mcp = start_leases(lab, port)
    old = rest.token, mcp.token
    lab.adb("shell", "am", "force-stop", HOST)
    assert_closed(port)
    lab.launch_owner()
    lab.tap("SMS query clients", scroll=True)
    rest, mcp = start_leases(lab, port)
    get(port, "/v1/access", 401, old[0])
    Wire(port, old[1]).send(401, {"jsonrpc": "2.0", "id": 1, "method": "ping"})
    expires = rest.access()["expiresAt"]
    deadline = datetime.fromisoformat(expires).astimezone(timezone.utc)
    remaining = (deadline - datetime.now(timezone.utc)).total_seconds()
    assert 0 < remaining <= 180
    print("QRY03_LEASE_WAIT verified_three_minute_deadline", flush=True)
    time.sleep(remaining + 1)
    assert_closed(port)
    print("QRY03_LIFECYCLE_PASS owner_stop restart_stale_tokens mcp_rotation expiry", flush=True)
    wrong_signer(lab)
    lab.launch_owner()
    lab.tap("SMS query clients", scroll=True)
    screen_lock(lab, port)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", required=True)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--samsung", action="store_true", help="Use the owner-approved S20 FE for built-in SMS fixtures")
    parser.add_argument("--reuse-staged-host", action="store_true", help="Adopt the exact Samsung APK left by a late installer completion")
    parser.add_argument("--resume-network", action="store_true", help="Skip the already recorded detailed Android scope checks")
    parser.add_argument("--finish-lock-and-signer", action="store_true", help="Run the remaining lock and signer checks only")
    parser.add_argument("--apks", type=Path, default=Path("build/query-close/ipc"))
    lab = ScopedLab(parser.parse_args())
    if lab.args.samsung:
        if lab.args.serial.startswith("emulator-") or lab.adb("shell", "getprop", "ro.product.model") != "SM-G781U1":
            raise SystemExit("The Samsung trial requires the approved Galaxy S20 FE.")
    elif not re.fullmatch(r"emulator-\d+", lab.args.serial) or not lab.adb("emu", "avd", "name").startswith("Pixel_4\n"):
        raise SystemExit("Use Pixel_4 or explicitly select the Samsung trial.")
    for package in (HOST, EXPENSES, RECONCILIATION):
        path = lab.adb("shell", "pm", "path", "--user", "0", package, check=False)
        if not path:
            continue
        if package != HOST or not (lab.args.samsung and lab.args.reuse_staged_host) or not path.startswith("package:") or "\n" in path:
            raise SystemExit("The synthetic acceptance APKs require clean package slots.")
        remote = lab.adb("shell", "sha256sum", path.removeprefix("package:")).split()[0]
        with (lab.args.apks / "host.apk").open("rb") as stream:
            if remote != hashlib.file_digest(stream, "sha256").hexdigest():
                raise SystemExit("The staged Samsung host does not match this synthetic APK.")
        lab.installed.add(HOST)
    settings = [lab.setting(key) for key in ("airplane_mode_on", "wifi_on", "mobile_data")]
    stay_awake = lab.setting("stay_on_while_plugged_in")
    port = None
    try:
        lab.adb("shell", "settings", "put", "global", "stay_on_while_plugged_in", "7")
        port = read_port(lab)
        host_forward_is_local(port)
        if lab.args.finish_lock_and_signer:
            exercise_tail(lab, port)
        else:
            exercise(lab, port)
    finally:
        if port is not None:
            lab.adb("forward", "--remove", f"tcp:{port}")
        if stay_awake == "null":
            lab.adb("shell", "settings", "delete", "global", "stay_on_while_plugged_in")
        elif stay_awake.isdecimal():
            lab.adb("shell", "settings", "put", "global", "stay_on_while_plugged_in", stay_awake)
        lab.cleanup(*settings)


if __name__ == "__main__":
    main()
