"""Check independently granted synthetic reads through Android, REST and MCP on Pixel_4."""

import argparse
import re
import time
import uuid
from pathlib import Path
from urllib.parse import urlencode

from jsonschema import Draft202012Validator, FormatChecker

from pixel4_http_smoke import assert_closed, get, host_forward_is_local, prove_bind, read_port
from pixel4_ipc_smoke import EXPENSES, HOST, RECONCILIATION, SNAPSHOT, PixelLab
from pixel4_mcp_smoke import Wire, direct_guest, handshake


VERIFICATION = {
    "Your verification code is 824163. It is valid for five minutes.",
    "Your verification code is 599273. It is valid for five minutes.",
}
MISSING = "00000000-0000-0000-0000-000000000000"


def review(lab, client):
    lab.tap(f"Review {client} access", press=False)
    lab.tap("Bank A")
    lab.tap("SIM in results", scroll=True)
    lab.tap("Include verification codes", scroll=True)
    lab.tap("Allowed queries", scroll=True, contains=True)
    lab.tap("Search message text", scroll=True)
    lab.tap("Allow selected access")


def issue(lab, client):
    lab.tap(f"Issue {client} token", scroll=True)
    pattern = re.compile(rf"{client} Bearer ([A-Za-z0-9_-]{{43}})(?![A-Za-z0-9_-])")
    try:
        for attempt in range(6):
            tree = lab.owner_tree()
            if tree is not None:
                for node in tree.iter("node"):
                    if node.get("package") == HOST:
                        for attribute in ("text", "content-desc"):
                            if match := pattern.search(node.get(attribute, "")):
                                return match[1]
            lab.scroll(forward=attempt < 3)
        raise RuntimeError(f"The temporary {client} credential was not visible")
    finally:
        lab.adb("shell", "rm", "-f", SNAPSHOT)


def background(lab, command, expected):
    marker = "QUERY_CHECK_" + uuid.uuid4().hex[:10]
    lab.adb("shell", "log", "-t", "AndHubIpcSample", marker)
    lab.adb("shell", "am", "broadcast", "-a", f"{EXPENSES}.SCOPED_LAB_CHECK", "-p", EXPENSES,
            "--es", "ipc_check", command)
    for _ in range(32):
        logs = lab.adb("logcat", "-d", "-s", "AndHubIpcSample:I", "*:S").rpartition(marker)[2]
        if match := re.search(rf"IPC_SAMPLE {re.escape(command)} ([A-Z0-9_]+)", logs):
            if match[1] != expected:
                raise RuntimeError(f"{command} returned {match[1]}, expected {expected}")
            return
        time.sleep(0.25)
    raise RuntimeError(f"No signed background sample result for {command}")


def wire_checks(lab, port):
    rest_token = issue(lab, "REST")
    mcp_token = issue(lab, "MCP")
    assert rest_token != mcp_token
    get(port, "/v1/access", 401)
    get(port, "/v1/access", 401, mcp_token)
    Wire(port, rest_token).send(401, {"jsonrpc": "2.0", "id": 1, "method": "ping"})
    rest = Wire(port, rest_token)
    mcp = Wire(port, mcp_token)
    handshake(mcp)
    direct_guest(lab, mcp_token)
    prove_bind(lab, marker="QUERY_ANDROID_LOOPBACK_PASS")
    access = get(port, "/v1/access", 200, rest_token)
    mcp_access = mcp.call("sms_access")
    assert mcp_access["sims"] == access["sims"]
    assert access["verificationMessages"] and mcp_access["verificationMessages"]
    assert "body" not in access["fields"] and "body" not in mcp_access["fields"]
    sims = {item["slot"]: item["id"] for item in access["sims"]}
    assert set(sims) == {1, 2}
    window = {key: access[key] for key in ("from", "until")}

    def listing(expected=200, token=rest_token, **filters):
        return get(port, "/v1/messages?" + urlencode({**window, **filters}, doseq=True), expected, token)

    def search(term, status=200, **filters):
        return rest.send(status, {**window, "query": term, **filters}, path="/v1/messages/search")

    advertised = {item["name"]: item for item in mcp.rpc("tools/list")["tools"]}
    for tool in advertised.values():
        for key in ("inputSchema", "outputSchema"):
            Draft202012Validator.check_schema(tool[key])
    items = listing()["items"]
    assert len(items) == 4 and {row["sender"] for row in items} == {"BANK-A"}
    assert {row["simId"] for row in items} == set(sims.values())
    assert {row["body"] for row in items if "body" in row} == VERIFICATION
    assert mcp.call("sms_list_messages", window)["items"] == items
    for slot in (1, 2):
        on_sim = listing(simId=sims[slot])["items"]
        assert len(on_sim) == 2 and all(row["simId"] == sims[slot] for row in on_sim)
        assert mcp.call("sms_list_messages", {**window, "simId": sims[slot]})["items"] == on_sim
    for filters in ({"simId": MISSING}, {"senders": ["WALLET-B"]}, {"direction": "outgoing"},
                    {"from": "1970-01-01T00:00:00Z", "until": "1970-02-01T00:00:00Z"}):
        assert listing(**filters)["items"] == mcp.call("sms_list_messages", {**window, **filters})["items"] == []
    hits = search("VERIFICATION")
    assert {row["body"] for row in hits["items"]} == VERIFICATION
    assert mcp.call("sms_search_messages", {**window, "query": "VERIFICATION"}) == hits
    Draft202012Validator(advertised["sms_search_messages"]["outputSchema"], format_checker=FormatChecker()).validate(hits)
    for keyword in ("payment", "865632", "password reset", "unclassified"):
        assert search(keyword)["items"] == mcp.call("sms_search_messages", {**window, "query": keyword})["items"] == []
    assert rest.send(400, b'{"query":"first","query":"duplicate"}', path="/v1/messages/search")["error"]["code"] == "INVALID_REQUEST"

    known = next(row for row in hits["items"] if row["simId"] == sims[1])
    target = "/v1/messages/" + known["id"]
    assert get(port, target, 200, rest_token) == mcp.call("sms_get_message", {"messageId": known["id"]}) == known
    assert "body" not in get(port, target + "?fields=sender", 200, rest_token)
    assert get(port, target + "?simId=" + sims[2], 404, rest_token)["error"]["code"] == "NOT_FOUND"
    mcp.call("sms_get_message", {"messageId": known["id"], "simId": sims[2]}, error="NOT_FOUND")
    assert get(port, "/v1/messages/" + MISSING, 404, rest_token)["error"]["code"] == "NOT_FOUND"
    rest_cursor = listing(limit=1)["nextCursor"]
    mcp_cursor = mcp.call("sms_list_messages", {**window, "limit": 1})["nextCursor"]
    assert rest_cursor and mcp_cursor and rest_cursor != mcp_cursor
    mcp.call("sms_list_messages", {**window, "limit": 1, "cursor": rest_cursor}, error="INVALID_CURSOR")
    assert listing(limit=1, cursor=mcp_cursor, expected=400)["error"]["code"] == "INVALID_CURSOR"

    for command, expected in (
        ("scoped-list", "SCOPED_4_FULL_2_OTHER_BODY_0"), ("scoped-sim1", "SCOPED_2_FULL_1_OTHER_BODY_0"),
        ("scoped-sim2", "SCOPED_2_FULL_1_OTHER_BODY_0"), ("scoped-search", "SCOPED_2_FULL_2_OTHER_BODY_0"),
        ("scoped-search-payment", "SCOPED_0_FULL_0_OTHER_BODY_0"), ("scoped-detail", "DETAIL_PASS"),
        ("scoped-hold", "CURSOR_HELD"),
    ):
        background(lab, command, expected)
    print("QUERY_PARITY_PASS signed_android rest mcp full_verification scope_intersection masked_body id_search", flush=True)

    lab.tap("Edit REST access", scroll=True)
    lab.tap("SIM 2", scroll=True)
    lab.tap("Include verification codes", scroll=True)
    lab.tap("Allow selected access")
    assert listing(limit=1, cursor=rest_cursor, expected=400)["error"]["code"] == "INVALID_CURSOR"
    assert listing(simId=sims[2])["items"] == []
    assert len(listing()["items"]) == 1 and "body" not in listing()["items"][0]
    assert get(port, target, 404, rest_token)["error"]["code"] == "NOT_FOUND"
    assert search("verification", status=403)["error"]["code"] == "ACCESS_DENIED"
    assert mcp.call("sms_list_messages", {**window, "limit": 1, "cursor": mcp_cursor})["items"]
    background(lab, "scoped-continue", "CONTINUED_1")

    replacement = issue(lab, "REST")
    assert rest_token != replacement and listing(expected=401)["error"]["code"] == "INVALID_CREDENTIAL"
    assert listing(token=replacement)["items"]
    lab.tap("Revoke REST access", scroll=True)
    lab.tap("Revoke REST")
    assert listing(expected=401, token=replacement)["error"]["code"] == "INVALID_CREDENTIAL"
    assert mcp.call("sms_list_messages", window)["items"] == items
    background(lab, "scoped-list", "SCOPED_4_FULL_2_OTHER_BODY_0")
    lab.tap("Revoke Expenses access", scroll=True)
    lab.tap("Revoke Expenses")
    background(lab, "scoped-list", "ACCESS_DENIED")
    assert mcp.call("sms_list_messages", window)["items"] == items
    lab.tap("Revoke MCP access", scroll=True)
    lab.tap("Revoke MCP")
    mcp.send(401, {"jsonrpc": "2.0", "id": 1, "method": "ping"})
    lab.adb("shell", "input", "keyevent", "KEYCODE_HOME")
    assert_closed(port)
    print("QUERY_REVOCATION_PASS isolated_edits cursor_invalidation rotation revoke foreground_close", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", required=True)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--apks", type=Path, default=Path("build/query-preview/ipc"))
    lab = PixelLab(parser.parse_args())
    if not re.fullmatch(r"emulator-\d+", lab.args.serial) or not lab.adb("emu", "avd", "name").startswith("Pixel_4\n"):
        raise SystemExit("Use the Pixel_4 emulator for this trial.")
    if lab.adb("shell", "getprop", "sys.boot_completed") != "1":
        raise SystemExit("Wait for the Pixel_4 guest to boot.")
    settings = [lab.setting(key) for key in ("airplane_mode_on", "wifi_on", "mobile_data")]
    port = None
    try:
        for package, apk in ((HOST, "host"), (EXPENSES, "expenses"), (RECONCILIATION, "reconciliation")):
            if f"package:{package}" in lab.adb("shell", "pm", "list", "packages", package).splitlines():
                raise RuntimeError("Start with a clean Pixel 4 fixture installation")
            lab.install(package, apk)
        lab.go_offline()
        lab.launch_owner()
        lab.tap("Resume access", scroll=True)
        lab.sample(EXPENSES, "scoped-connect", "ACCESS_DENIED")
        lab.sample(RECONCILIATION, "scoped-connect", "ACCESS_DENIED")
        lab.sample(EXPENSES, "scoped-pair", "REVIEW_OPENED")
        lab.tap("Decline")
        lab.sample(EXPENSES, "scoped-connect", "ACCESS_DENIED")
        lab.sample(EXPENSES, "scoped-pair", "REVIEW_OPENED")
        review(lab, "Expenses")
        time.sleep(1.5)
        lab.sample(EXPENSES, "scoped-connect", "SCOPED_4_FULL_2_OTHER_BODY_0")
        lab.sample(RECONCILIATION, "scoped-connect", "ACCESS_DENIED")
        # Restore the emulator interface for the negative bind check. ADB forwarding remains local.
        lab.adb("shell", "cmd", "connectivity", "airplane-mode", "disable")
        lab.adb("shell", "svc", "wifi", "enable")
        lab.launch_owner()
        lab.tap("SMS query clients")
        for client in ("REST", "MCP"):
            lab.tap(f"Add {client} client", scroll=True)
            review(lab, client)
        port = read_port(lab)
        host_forward_is_local(port)
        assert_closed(port)
        wire_checks(lab, port)
    finally:
        if port is not None:
            lab.adb("forward", "--remove", f"tcp:{port}")
        lab.cleanup(*settings)


if __name__ == "__main__":
    main()
