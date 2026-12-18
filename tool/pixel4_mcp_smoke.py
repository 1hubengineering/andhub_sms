"""Verify the debug MCP profile and Android bind on the Pixel_4 AVD only."""

import argparse
import base64
import http.client
import json
import os
import re
import subprocess
from pathlib import Path

from jsonschema import Draft202012Validator, FormatChecker

from pixel4_http_smoke import AUTHORITY, DEVICE_PORT, WINDOW, assert_closed, get, host_forward_is_local, open_lease, prove_bind
from pixel4_ipc_smoke import HOST, PixelLab


ENDPOINT = "/mcp/v1"
VERSION = "2025-11-25"
ACCEPT = "application/json, text/event-stream"
QUERY = {"from": "1970-01-01T00:00:00Z", "until": "1970-01-01T00:00:10Z"}
TOOLS = {
    "sms_status": ("/v1/status", "Status"),
    "sms_permission_status": ("/v1/permissions", "PermissionStatus"),
    "sms_current_client": ("/v1/client", "CurrentClient"),
    "sms_access": ("/v1/access", "Access"),
    "sms_list_messages": ("/v1/messages?" + WINDOW, "MessagePage"),
    "sms_get_message": (None, "Message"),
}


class Wire:
    def __init__(self, port, bearer, timeout=5):
        self.port = port
        self.bearer = bearer
        self.timeout = timeout

    def send(self, status, body=None, *, extra=None, method="POST", credentials=True, path=ENDPOINT):
        headers = {"Host": AUTHORITY, "Accept": ACCEPT, "Content-Type": "application/json",
                   "MCP-Protocol-Version": VERSION}
        if credentials:
            headers["Authorization"] = "Bearer " + self.bearer
        for key, value in (extra or {}).items():
            if value is None:
                del headers[key]
            else:
                headers[key] = value
        if body is not None and not isinstance(body, bytes):
            body = json.dumps(body).encode()
        conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=self.timeout)
        try:
            conn.request(method, path, body=body, headers=headers)
            response = conn.getresponse()
            if response.status != status:
                raise RuntimeError(f"MCP HTTP {response.status}, expected {status}")
            assert response.getheader("Cache-Control") == "no-store"
            assert response.getheader("Connection") == "close"
            assert response.getheader("MCP-Session-Id") is None
            assert response.getheader("Access-Control-Allow-Origin") is None
            payload = response.read(48 * 1024 + 1)
            if status == 202:
                assert not payload and response.getheader("Content-Type") is None
                return None
            assert len(payload) <= 48 * 1024 and response.getheader("Content-Type") == "application/json"
            return json.loads(payload)
        finally:
            conn.close()

    def rpc(self, method, params=None, *, request_id=1, error=None):
        body = {"jsonrpc": "2.0", "id": request_id, "method": method}
        if params is not None:
            body["params"] = params
        result = self.send(200, body)
        assert result["jsonrpc"] == "2.0" and result["id"] == request_id
        if error is not None:
            assert result["error"]["code"] == error and "result" not in result
            return None
        assert "error" not in result
        return result["result"]

    def call(self, tool, arguments=None, *, error=None):
        params = {"name": tool}
        if arguments is not None:
            params["arguments"] = arguments
        result = self.rpc("tools/call", params, request_id="fixture-call")
        assert len(result["content"]) == 1 and result["content"][0]["type"] == "text"
        text = json.loads(result["content"][0]["text"])
        if error is not None:
            assert result["isError"] is True and "structuredContent" not in result
            assert text["error"]["code"] == error
            return None
        assert not result.get("isError") and text == result["structuredContent"]
        return result["structuredContent"]


def handshake(wire):
    initialize = {"jsonrpc": "2.0", "id": 19, "method": "initialize", "params": {
        "protocolVersion": "2026-07-28", "capabilities": {}, "clientInfo": {"name": "fixture", "version": "1"},
    }}
    result = wire.send(200, initialize, extra={"MCP-Protocol-Version": None})
    assert result["id"] == 19 and result["result"]["protocolVersion"] == VERSION
    assert result["result"]["capabilities"] == {"tools": {"listChanged": False}}
    wire.send(202, {"jsonrpc": "2.0", "method": "notifications/initialized"})
    wire.send(202, {"jsonrpc": "2.0", "method": "notifications/cancelled", "params": {"requestId": 99}})
    assert wire.rpc("ping") == {}


def rejection_checks(wire):
    ping = {"jsonrpc": "2.0", "id": 3, "method": "ping"}
    wire.send(401, ping, credentials=False)
    wire.send(401, ping, extra={"Authorization": "Bearer " + "0" * 43})
    for headers in ({"Host": "localhost:18765"}, {"Origin": "http://127.0.0.1:18765"},
                    {"X-Forwarded-Host": AUTHORITY}, {"Cookie": "session=fixture"}):
        wire.send(403, ping, extra=headers)
    for headers in ({"MCP-Protocol-Version": "2026-07-28"}, {"MCP-Protocol-Version": None},
                    {"MCP-Session-Id": "unexpected"}, {"Transfer-Encoding": "chunked"}):
        wire.send(400, ping, extra=headers)
    wire.send(406, ping, extra={"Accept": "application/json"})
    wire.send(415, ping, extra={"Content-Type": "text/plain"})
    wire.send(413, b"0" * 16_385)
    wire.send(431, ping, extra={"X-Padding": "a" * 8192})
    wire.send(405, ping, path="/v1/status")
    wire.send(405, method="GET")
    wire.send(405, method="DELETE")
    for malformed in (b'{"jsonrpc":', b'{"id":1,"id":2}', b'{"id":"\xff"}', br'{"id":"\q"}', b'{"id":"\x01"}', b"{}{}",
                      b'{"meta":' + b"[" * 20 + b"0" + b"]" * 20 + b"}"):
        assert wire.send(200, malformed)["error"]["code"] == -32700
    assert wire.send(200, [ping])["error"]["code"] == -32600
    wire.rpc("server/discover", error=-32601)
    wire.rpc("tools/list", {"cursor": "unexpected"}, error=-32602)
    wire.rpc("tools/call", {"name": "sms_send_draft", "arguments": {"approved": True}}, error=-32602)
    wire.rpc("tools/call", {"name": "sms_status", "arguments": []}, error=-32602)


def parity_checks(wire):
    listed = wire.rpc("tools/list")["tools"]
    assert list(TOOLS) == [item["name"] for item in listed]
    schemas = Path(__file__).resolve().parents[1] / "docs/integration/contracts/schemas.json"
    contract = json.loads(schemas.read_text(encoding="utf-8"))
    contract_validator = Draft202012Validator(contract, format_checker=FormatChecker())
    fields = ["direction", "body"]
    message_id = None
    for tool in listed:
        name = tool["name"]
        path, contract_type = TOOLS[name]
        assert tool["annotations"]["readOnlyHint"] is True
        for key in ("inputSchema", "outputSchema"):
            assert tool[key]["type"] == "object" and not tool[key]["additionalProperties"]
            Draft202012Validator.check_schema(tool[key])
        if name == "sms_list_messages":
            arguments = QUERY
        elif name == "sms_get_message":
            assert message_id is not None
            path, arguments = f"/v1/messages/{message_id}?fields=direction&fields=body", {"messageId": message_id, "fields": fields}
        else:
            arguments = {}
        assert Draft202012Validator(tool["inputSchema"], format_checker=FormatChecker()).is_valid(arguments), name
        output = wire.call(name, arguments)
        assert Draft202012Validator(tool["outputSchema"], format_checker=FormatChecker()).is_valid(output), name
        assert contract_validator.evolve(schema=contract["$defs"][contract_type]).is_valid(output), name
        assert output == get(wire.port, path, 200, wire.bearer)
        if name == "sms_list_messages":
            assert len(output["items"]) == 2 and all(set(row) == {"id", "timestamp", "direction"} for row in output["items"])
            message_id = output["items"][0]["id"]
        if name == "sms_get_message":
            assert set(output) == {"id", "direction"}
    page = wire.call("sms_list_messages", {**QUERY, "limit": 1})
    cursor = page["nextCursor"]
    assert len(page["items"]) == 1 and cursor
    next_page = get(wire.port, "/v1/messages?" + WINDOW + f"&limit=1&cursor={cursor}", 200, wire.bearer)
    assert len(next_page["items"]) == 1 and next_page["items"][0]["id"] != page["items"][0]["id"]
    assert not wire.call("sms_list_messages", {**QUERY, "direction": "outgoing"})["items"]
    assert not wire.call("sms_list_messages", {**QUERY, "senderIds": ["00000000-0000-0000-0000-000000000000"]})["items"]
    for bad in ({"limit": "1"}, {"fields": []}, {"senderIds": "none"}, {"from": QUERY["until"]}, {"unknown": "field"}):
        wire.call("sms_list_messages", {**QUERY, **bad}, error="INVALID_REQUEST")
    wire.call("sms_list_messages", {**QUERY, "cursor": "00000000-0000-0000-0000-000000000000"}, error="INVALID_CURSOR")
    wire.call("sms_get_message", {"messageId": "00000000-0000-0000-0000-000000000000"}, error="NOT_FOUND")
    return cursor


def direct_guest(lab, bearer):
    rpc = b'{"jsonrpc":"2.0","id":7,"method":"ping"}'
    packet = (f"POST {ENDPOINT} HTTP/1.1\r\nHost: {AUTHORITY}\r\nAccept: {ACCEPT}\r\n"
              f"MCP-Protocol-Version: {VERSION}\r\nContent-Type: application/json\r\n"
              f"Authorization: Bearer {bearer}\r\nContent-Length: {len(rpc)}\r\n\r\n").encode() + rpc
    # The Windows ADB shell normalizes line endings even with a pipe. Wrap the
    # bytes in base64 and pass them on stdin so the bearer stays out of argv.
    command = [lab.args.adb, "-s", lab.args.serial, "shell", "-T",
               f"base64 -d | nc -q 3 -w 3 127.0.0.1 {DEVICE_PORT} | base64"]
    result = subprocess.run(command, input=base64.b64encode(packet) + b"\n", capture_output=True, timeout=8)
    head, _, data = base64.b64decode(result.stdout).partition(b"\r\n\r\n")
    if result.returncode != 0 or not head.startswith(b"HTTP/1.1 200 OK\r\n"):
        code = re.match(rb"HTTP/1\.1 (\d{3})", head)
        raise RuntimeError(f"Direct Android localhost request failed (HTTP {code[1].decode() if code else 'no response'})")
    assert json.loads(data)["result"] == {}


def run_inspector(inspector, bearer):
    subprocess.run(
        ["node", str(Path(__file__).with_name("pixel4_mcp_inspector.mjs")), str(inspector)],
        env={**os.environ, "ANDHUB_MCP_FIXTURE_BEARER": bearer}, check=True, timeout=65,
    )


def extension_checks(lab, inspector):
    lab.go_offline()
    functions = lab.adb("shell", "cmd", "app_function", "list-app-functions", "--package", HOST)
    if json.loads(functions) != {}:
        raise RuntimeError("The preview unexpectedly registers AppFunctions")
    print("P10_APPFUNCTIONS_BASELINE platform_shell_available no_andhub_registration", flush=True)
    lab.owner()
    assert_closed(DEVICE_PORT, ENDPOINT)
    lab.pair_simulated("metadata")
    lab.tap("Resume access", scroll=True)
    lab.tap("Local HTTP preview", scroll=True)
    wire = Wire(DEVICE_PORT, open_lease(lab))
    handshake(wire)
    direct_guest(lab, wire.bearer)
    run_inspector(inspector, wire.bearer)

    list_rpc = {"jsonrpc": "2.0", "id": 1, "method": "tools/call",
                "params": {"name": "sms_list_messages", "arguments": QUERY}}
    window = "/v1/messages?" + WINDOW
    assert wire.send(401, list_rpc, credentials=False)["error"]["code"] == "AUTH_REQUIRED"
    assert get(DEVICE_PORT, window, 401)["error"]["code"] == "AUTH_REQUIRED"
    assert wire.send(401, list_rpc, extra={"Authorization": "Bearer " + "0" * 43})["error"]["code"] == "INVALID_CREDENTIAL"
    assert get(DEVICE_PORT, window, 401, "0" * 43)["error"]["code"] == "INVALID_CREDENTIAL"
    authorized = wire.call("sms_list_messages", QUERY)
    assert authorized == get(DEVICE_PORT, window, 200, wire.bearer)
    assert len(authorized["items"]) == 2
    for tool in ("sms_prepare_draft", "sms_send_draft"):
        wire.rpc("tools/call", {"name": tool, "arguments": {"approved": True}}, error=-32602)
    fake_draft = "00000000-0000-0000-0000-000000000000"
    get(DEVICE_PORT, f"/v1/drafts/{fake_draft}/send", 405, wire.bearer, method="POST")
    print("P10_POLICY_CONTROL_PASS rest_mcp_missing_invalid_bearer send_unavailable", flush=True)

    lab.tap("Pause all access", scroll=True)
    lab.tap("Access paused", press=False)
    assert_closed(DEVICE_PORT, ENDPOINT)
    lab.tap("Resume access", scroll=True)
    assert_closed(DEVICE_PORT, ENDPOINT)
    lab.tap("Local HTTP preview", scroll=True)
    replacement = Wire(DEVICE_PORT, open_lease(lab))
    assert wire.send(401, list_rpc)["error"]["code"] == "INVALID_CREDENTIAL"
    assert get(DEVICE_PORT, window, 401, wire.bearer)["error"]["code"] == "INVALID_CREDENTIAL"
    handshake(replacement)
    assert len(replacement.call("sms_list_messages", QUERY)["items"]) == 2
    lab.tap("Pause all access", scroll=True)
    assert_closed(DEVICE_PORT, ENDPOINT)
    print("P10_DESKTOP_LOCAL_PASS offline loopback_only owner_stop no_auto_restart stale_bearer_denied", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", required=True)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--inspector", type=Path, required=True)
    parser.add_argument("--phase10-local", action="store_true", help="Run the offline desktop and policy checks")
    args = parser.parse_args()
    inspector = args.inspector.resolve(strict=True)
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
        raise RuntimeError("Cannot record emulator network settings")
    forwarded = False
    try:
        if "Success" not in adb("install", "--no-incremental", str(args.apk.resolve(strict=True))):
            raise RuntimeError("Could not install the debug APK")
        lab.installed.add(HOST)
        adb("forward", "--no-rebind", f"tcp:{DEVICE_PORT}", f"tcp:{DEVICE_PORT}")
        forwarded = True
        host_forward_is_local(DEVICE_PORT)
        if args.phase10_local:
            extension_checks(lab, inspector)
            return
        lab.owner()
        assert_closed(DEVICE_PORT, ENDPOINT)
        lab.pair_simulated("metadata")
        lab.tap("Resume access", scroll=True)
        lab.tap("Local HTTP preview", scroll=True)
        wire = Wire(DEVICE_PORT, open_lease(lab))
        handshake(wire)
        rejection_checks(wire)
        cursor = parity_checks(wire)
        print("P6_WIRE_PASS negotiation JSON framing auth schema REST parity scope pagination send_absent", flush=True)
        run_inspector(inspector, wire.bearer)
        prove_bind(lab, "P6_ANDROID_BIND_PASS")
        lab.tap("Stop HTTP preview", scroll=True)
        assert_closed(DEVICE_PORT, ENDPOINT)
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        lab.tap("Reconciliation")
        lab.pair_simulated("transactions")
        lab.tap("Local HTTP preview", scroll=True)
        replacement = Wire(DEVICE_PORT, open_lease(lab))
        wire.send(401, {"jsonrpc": "2.0", "id": 1, "method": "tools/list"})
        handshake(replacement)
        lab.go_offline()
        direct_guest(lab, replacement.bearer)
        assert replacement.rpc("ping") == {}
        print("P6_LOCALHOST_PASS direct Android offline and host loopback", flush=True)
        assert len(replacement.call("sms_list_messages", QUERY)["items"]) == 1
        replacement.call("sms_list_messages", {**QUERY, "cursor": cursor, "limit": 1}, error="INVALID_CURSOR")
        # Exhaust the shared budget through REST and verify the MCP surface observes it.
        for _ in range(60):
            result = get(DEVICE_PORT, "/v1/status", (200, 429), replacement.bearer)
            if result.get("error", {}).get("code") == "RATE_LIMITED":
                break
        else:
            raise RuntimeError("Shared read budget was not enforced")
        replacement.send(429, {"jsonrpc": "2.0", "id": 1, "method": "tools/list"})
        adb("shell", "input", "keyevent", "KEYCODE_SLEEP")
        assert_closed(DEVICE_PORT, ENDPOINT)
        adb("shell", "am", "force-stop", HOST)
        lab.owner()
        assert_closed(DEVICE_PORT, ENDPOINT)
        print("P6_PIXEL_4_PASS fixture leases scope_rotation shared_budget stop lock no_restart", flush=True)
    finally:
        try:
            if forwarded:
                adb("forward", "--remove", f"tcp:{DEVICE_PORT}")
        finally:
            lab.cleanup(before["airplane_mode_on"], before["wifi_on"], before["mobile_data"])


if __name__ == "__main__":
    main()
