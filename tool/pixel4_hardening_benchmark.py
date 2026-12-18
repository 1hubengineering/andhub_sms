"""Collect redacted synthetic-preview measurements on the Pixel_4 AVD only."""

import argparse
from concurrent.futures import ThreadPoolExecutor
import hashlib
import http.client
import json
import math
import re
import statistics
import subprocess
import time
from pathlib import Path

from pixel4_http_smoke import assert_closed, get, host_forward_is_local, open_lease, read_port, WINDOW
from pixel4_ipc_smoke import HOST, PixelLab


ACTIVITY = f"{HOST}/.MainActivity"
MCP_WINDOW = {"from": "1970-01-01T00:00:00Z", "until": "1970-01-01T00:00:10Z"}


def summary(values):
    if not values:
        return {"count": 0}
    ranked = sorted(values)
    return {"count": len(values), "p50": round(statistics.median(ranked), 2),
            "p95": round(ranked[math.ceil(0.95 * len(ranked)) - 1], 2)}


def measure_cold_starts(lab, runs):
    samples = []
    for _ in range(runs):
        lab.adb("shell", "am", "force-stop", HOST)
        result = lab.adb("shell", "am", "start", "-W", "-n", ACTIVITY,
                         "--ez", "enable-impeller", "false", "--ez", "enable-software-rendering", "true", timeout=45)
        total = re.search(r"^TotalTime:\s+(\d+)$", result, re.MULTILINE)
        if "Status: ok" in result and total and int(total[1]) > 0:
            samples.append(int(total[1]))
    return {"total_time_ms": summary(samples), "attempts": runs, "failed": runs - len(samples)}


def pss_mib(lab):
    value = re.search(r"TOTAL PSS:\s+(\d+)", lab.adb("shell", "dumpsys", "meminfo", HOST))
    return round(int(value[1]) / 1024, 2) if value else None


def proc_value(lab, *command):
    return lab.adb("shell", "run-as", HOST, *command, check=False)


def cpu_ticks(lab, pid):
    tail = proc_value(lab, "cat", f"/proc/{pid}/stat").rpartition(") ")[2].split()
    return int(tail[11]) + int(tail[12]) if len(tail) > 12 and tail[11].isdecimal() and tail[12].isdecimal() else None


def accept_switches(lab, pid):
    threads = lab.adb("shell", "ps", "-T", "-p", pid, "-o", "TID,CMD", check=False)
    name = re.search(r"^\s*(\d+)\s+andhub-loopback\s*$", threads, re.MULTILINE)
    if not name:
        return None
    status = proc_value(lab, "cat", f"/proc/{pid}/task/{name[1]}/status")
    value = re.search(r"^voluntary_ctxt_switches:\s+(\d+)", status, re.MULTILINE)
    return int(value[1]) if value else None


def idle_metrics(lab, seconds):
    pid = lab.adb("shell", "pidof", HOST)
    if not pid.isdecimal():
        raise RuntimeError("The owner process is unavailable for measurement")
    hertz = lab.adb("shell", "getconf", "CLK_TCK", check=False)
    memory = pss_mib(lab)
    ticks = cpu_ticks(lab, pid)
    switches = accept_switches(lab, pid)
    started = time.monotonic()
    time.sleep(seconds)
    final_ticks = cpu_ticks(lab, pid)
    final_switches = accept_switches(lab, pid)
    elapsed = time.monotonic() - started
    cpu = None
    if ticks is not None and final_ticks is not None and hertz.isdecimal() and lab.adb("shell", "pidof", HOST) == pid:
        cpu = round((final_ticks - ticks) * 100 / (elapsed * int(hertz)), 2)
    return {"pss_mib": memory, "seconds": round(elapsed, 2), "cpu_pct_one_core": cpu,
            "accept_voluntary_switches": None if switches is None or final_switches is None else final_switches - switches}


def rate_sample(call, count):
    samples = []
    sizes = []
    failures = 0
    for _ in range(count):
        started = time.perf_counter_ns()
        try:
            result = call()
        except (RuntimeError, OSError, http.client.HTTPException):
            failures += 1
            continue
        samples.append((time.perf_counter_ns() - started) / 1_000_000)
        sizes.append(len(json.dumps(result, separators=(",", ":")).encode("utf-8")))
    return samples, sizes, failures


def measure_surface(lab, port, surface, count):
    # A fresh owner lease per batch keeps the measurements below the normal shared quota.
    samples, sizes, failures = [], [], 0
    for offset in range(0, count, 50):
        bearer = open_lease(lab)
        if surface == "rest":
            call = lambda: get(port, "/v1/messages?" + WINDOW, 200, bearer)
        else:
            from pixel4_mcp_smoke import Wire, handshake
            wire = Wire(port, bearer)
            handshake(wire)
            call = lambda: wire.call("sms_list_messages", MCP_WINDOW)
        batch, byte_sizes, errors = rate_sample(call, min(50, count - offset))
        samples.extend(batch)
        sizes.extend(byte_sizes)
        failures += errors
        lab.tap("Stop HTTP preview", scroll=True)
        assert_closed(port)
    return {"latency_ms": summary(samples), "normalized_json_bytes": summary(sizes), "failures": failures}


def measure_admission(port, bearer):
    def one_request():
        try:
            get(port, "/v1/messages?" + WINDOW, 200, bearer)
            return True
        except (OSError, RuntimeError, http.client.HTTPException):
            return False

    outcomes = {}
    for clients in (1, 2, 4):
        with ThreadPoolExecutor(max_workers=clients) as workers:
            results = list(workers.map(lambda _: one_request(), range(clients * 4)))
        outcomes[str(clients)] = {"successful": sum(results), "other": len(results) - sum(results)}
    return outcomes


def verify_preview_security(lab, port):
    bearer = open_lease(lab)
    get(port, "/v1/status", 200, bearer)
    get(port, "/v1/status", 401)
    windows = lab.adb("shell", "dumpsys", "window", "windows")
    entries = re.split(r"(?m)^\s*Window #\d+ ", windows)
    assert any(HOST in entry.splitlines()[0] and "MainActivity" in entry.splitlines()[0]
               and re.search(r"\bSECURE\b", entry) for entry in entries if entry.splitlines()), "Owner window is not secure"
    managed = subprocess.run([lab.args.adb, "-s", lab.args.serial, "shell", "run-as", HOST,
                              "cat", "no_backup/access.preferences_pb"], capture_output=True, timeout=15, check=True).stdout
    assert managed and bearer.encode("ascii") not in managed, "Unexpected persistent preview credential"
    pid = lab.adb("shell", "pidof", HOST)
    assert pid.isdecimal()
    log = lab.adb("logcat", "-d", f"--pid={pid}")
    assert bearer not in log, "Fixture preview credential appeared in Android logs"
    print("P8_PRIVACY_PASS secure_window no_backup_scope bearer_absent_from_grant_store_and_log", flush=True)

    # Keep the foreground preview free of probes while Android's lease expires.
    print("P8_WAITING_FOR_LEASE_EXPIRY", flush=True)
    time.sleep(183)
    assert_closed(port)
    lab.tap("Preview expired", press=False, contains=True, scroll=True)
    replacement = open_lease(lab)
    get(port, "/v1/status", 401, bearer)
    get(port, "/v1/status", 200, replacement)
    lab.adb("shell", "input", "keyevent", "KEYCODE_SLEEP")
    assert_closed(port)
    lab.adb("shell", "am", "force-stop", HOST)
    lab.owner()
    assert_closed(port)
    print("P8_LIFECYCLE_PASS expiry rotation screen_off process_stop no_auto_restart", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", required=True)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--starts", type=int, default=30)
    parser.add_argument("--requests", type=int, default=100, help="Sample count per HTTP surface")
    parser.add_argument("--idle", type=int, default=20)
    parser.add_argument("--security", action="store_true", help="Check hardened window, privacy and lease lifecycle")
    args = parser.parse_args()
    if not (0 <= args.starts <= 30 and 0 <= args.requests <= 100 and 5 <= args.idle <= 60):
        parser.error("Use up to 30 starts, 100 reads per surface, and 5–60 idle seconds.")
    lab = PixelLab(args)
    adb = lab.adb
    if not re.fullmatch(r"emulator-\d+", args.serial) or not adb("emu", "avd", "name").startswith("Pixel_4\n"):
        raise SystemExit("This benchmark requires the Pixel_4 AVD.")
    if adb("shell", "getprop", "sys.boot_completed") != "1":
        raise SystemExit("Wait for Pixel_4 to boot.")
    if f"package:{HOST}" in adb("shell", "pm", "list", "packages", "--user", "0", HOST).splitlines():
        raise SystemExit("An existing installation prevents a clean benchmark.")
    before = [lab.setting(key) for key in ("airplane_mode_on", "wifi_on", "mobile_data")]
    if any(value not in ("0", "1") for value in before):
        raise RuntimeError("Cannot record emulator network settings")
    port = None
    try:
        apk = args.apk.resolve(strict=True)
        with apk.open("rb") as source:
            digest = hashlib.file_digest(source, "sha256").hexdigest()
        print("P8_BENCH_ARTIFACT", json.dumps({"sha256": digest, "apk_mib": round(apk.stat().st_size / 1024**2, 2),
              "android_api": adb("shell", "getprop", "ro.build.version.sdk"),
              "kernel_page_size": adb("shell", "getconf", "PAGESIZE")}), flush=True)
        if "Success" not in adb("install", "--no-incremental", "--no-streaming", str(apk), timeout=130):
            raise RuntimeError("Could not install the benchmark APK")
        lab.installed.add(HOST)
        lab.go_offline()
        lab.owner()
        lab.pair_simulated("metadata")
        lab.tap("Resume access", scroll=True)
        if args.starts:
            print("P8_BENCH_STARTUP", json.dumps(measure_cold_starts(lab, args.starts)), flush=True)
            lab.owner()
        lab.tap("Local HTTP preview", scroll=True)
        port = read_port(lab)
        host_forward_is_local(port)
        assert_closed(port)
        print("P8_BENCH_STOPPED_IDLE", json.dumps(idle_metrics(lab, args.idle)), flush=True)
        bearer = open_lease(lab)
        get(port, "/v1/status", 200, bearer)
        print("P8_BENCH_PREVIEW_IDLE", json.dumps(idle_metrics(lab, args.idle)), flush=True)
        print("P8_BENCH_ADMISSION", json.dumps(measure_admission(port, bearer)), flush=True)
        lab.tap("Stop HTTP preview", scroll=True)
        assert_closed(port)
        if args.requests:
            for surface in ("rest", "mcp"):
                print(f"P8_BENCH_{surface.upper()}", json.dumps(measure_surface(lab, port, surface, args.requests)), flush=True)
        if args.security:
            verify_preview_security(lab, port)
        print("P8_BENCH_COMPLETE", flush=True)
    finally:
        try:
            if port is not None:
                adb("forward", "--remove", f"tcp:{port}")
        finally:
            lab.cleanup(*before)


if __name__ == "__main__":
    main()
