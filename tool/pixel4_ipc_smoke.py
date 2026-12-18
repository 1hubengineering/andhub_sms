"""Verify the separately signed Android IPC preview on the Pixel_4 AVD."""

import argparse
import re
import subprocess
import time
import uuid
from pathlib import Path
from xml.etree import ElementTree


HOST = "com.example.andhub_sms"
EXPENSES = "org.andhub.samples.expenses"
RECONCILIATION = "org.andhub.samples.reconciliation"
UNKNOWN = "org.andhub.samples.unknown"
SNAPSHOT = "/data/local/tmp/andhub-p4-view.xml"


class PixelLab:
    host = HOST

    def __init__(self, args):
        self.args = args
        self.installed = set()

    def adb(self, *command, check=True, timeout=45):
        return subprocess.run(
            [self.args.adb, "-s", self.args.serial, *command],
            capture_output=True, text=True, encoding="utf-8", errors="replace",
            timeout=timeout, check=check,
        ).stdout.strip()

    def install(self, package, name, update=False):
        apk = (self.args.apks / f"{name}.apk").resolve(strict=True)
        flags = ["--no-incremental"] + (["-r"] if update else [])
        if "Success" not in self.adb("install", *flags, str(apk)):
            raise RuntimeError(f"Fixture installation failed for {name}")
        self.installed.add(package)

    def remove(self, package):
        if package in self.installed:
            if "Success" not in self.adb("uninstall", package):
                raise RuntimeError("Fixture uninstall failed")
            self.installed.remove(package)

    def tap(self, label, *, press=True, scroll=False, contains=False):
        for attempt in range(8):
            tree = self.owner_tree()
            if tree is None:
                time.sleep(0.5)
                continue
            for node in tree.iter("node"):
                if node.get("package") != self.host:
                    continue
                labels = (node.get("text"), node.get("content-desc"))
                if not any((label in value if contains else label in value.splitlines()) for value in labels if value):
                    continue
                if not press:
                    return
                if self._tap_node(node):
                    return
            if scroll:
                self.scroll(forward=attempt < 3)
        raise RuntimeError(f"Missing owner control: {label}")

    def owner_tree(self):
        dump = self.adb("shell", f"uiautomator dump {SNAPSHOT} >/dev/null && cat {SNAPSHOT}", check=False)
        if not dump.startswith("<?xml"):
            return None
        tree = ElementTree.fromstring(dump)
        return None if self._wait_for_system_ui(tree) else tree

    def _tap_node(self, node):
        bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
        if not bounds:
            return False
        a, b, c, d = map(int, bounds.groups())
        self.adb("shell", "input", "tap", str((a + c) // 2), str((b + d) // 2))
        return True

    def _wait_for_system_ui(self, tree):
        system = [node for node in tree.iter("node") if node.get("package") == "android"]
        if not any((node.get("text") or "").startswith("System UI isn't responding") for node in system):
            return False
        for node in system:
            if node.get("resource-id") == "android:id/aerr_wait" and self._tap_node(node):
                print("PIXEL_SYSTEM_UI_WAIT", flush=True)
                return True
        return False

    def scroll(self, *, forward):
        dimensions = re.findall(r"(\d+)x(\d+)", self.adb("shell", "wm", "size"))
        width, height = map(int, dimensions[-1])
        start, end = height * 73 // 100, height * 28 // 100
        if not forward:
            start, end = end, start
        self.adb("shell", "input", "swipe", str(width // 2), str(start), str(width // 2), str(end), "450")

    def launch_owner(self):
        self.adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
        self.adb("shell", "cmd", "statusbar", "collapse")
        self.adb("shell", "wm", "dismiss-keyguard")
        result = self.adb(
            "shell", "am", "start", "-W", "-n", f"{self.host}/{HOST}.MainActivity",
            "--ez", "enable-impeller", "false", "--ez", "enable-software-rendering", "true",
            timeout=75,
        )
        if "Status: timeout" in result:
            print("PIXEL_OWNER_LAUNCH Android wait timed out, checking owner UI", flush=True)
        elif "Status: ok" not in result:
            raise RuntimeError("Owner activity did not start successfully")

    def owner(self):
        self.launch_owner()
        self.tap("Apps")
        self.tap("Expenses", scroll=True)

    def pair_simulated(self, preset):
        self.tap(f"Pair {preset}", scroll=True)
        self.tap("Allow access")

    def pair(self, preset, expected):
        self.tap("Review Android app", scroll=True)
        self.tap("Signing certificate SHA-256", press=False)
        self.tap(f"Pair Android {preset}")
        self.tap(expected, press=False)
        self.tap("Android app paired", press=False)

    def sample(self, package, command, expected):
        result = self.sample_result(package, command)
        if command == "connect" and expected != "SERVICE_UNAVAILABLE" and result == "SERVICE_UNAVAILABLE":
            print(f"P4_RETRY {package} cold bind unavailable", flush=True)
            result = self.sample_result(package, command)
        if result != expected:
            raise RuntimeError(f"{package} {command} returned {result}, expected {expected}")
        print(f"P4_SAMPLE {package} {command} {result}", flush=True)

    def sample_result(self, package, command):
        marker = "P4_CHECK_" + uuid.uuid4().hex[:10]
        self.adb("shell", "log", "-t", "AndHubIpcSample", marker)
        self.adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
        self.adb("shell", "cmd", "statusbar", "collapse")
        self.adb("shell", "wm", "dismiss-keyguard")
        self.adb("shell", "am", "start", "-W", "-n", f"{package}/org.andhub.samples.SampleActivity", "--es", "ipc_check", command)
        deadline = time.monotonic() + 30
        while time.monotonic() < deadline:
            logs = self.adb("logcat", "-d", "-s", "AndHubIpcSample:I", "*:S")
            after = logs.rpartition(marker)[2]
            outcome = re.search(rf"IPC_SAMPLE {re.escape(command)} ([A-Z0-9_]+)", after)
            if outcome:
                return outcome[1]
            time.sleep(0.35)
        raise RuntimeError(f"No result for {package} {command}")

    def go_offline(self):
        self.adb("shell", "cmd", "connectivity", "airplane-mode", "enable")
        self.adb("shell", "svc", "wifi", "disable")
        for _ in range(20):
            if self.setting("airplane_mode_on") == "1" and self.setting("wifi_on") == "0":
                break
            time.sleep(0.5)
        else:
            raise RuntimeError("Could not verify offline mode")

    def run(self):
        self.install(HOST, "host")
        self.install(EXPENSES, "expenses")
        self.install(RECONCILIATION, "reconciliation")
        self.install(UNKNOWN, "unknown")
        self.go_offline()

        self.owner()
        self.tap("Access paused", press=False)
        self.sample(EXPENSES, "connect", "ACCESS_DENIED")
        self.owner()
        self.pair("metadata", "Metadata access")
        self.tap("Reconciliation")
        self.pair("transactions", "Transaction metadata access")
        self.tap("Resume access")
        self.tap("Access active", press=False)
        self.adb("shell", "am", "force-stop", HOST)

        headless = "P4_HEADLESS_" + uuid.uuid4().hex[:10]
        self.adb("shell", "log", "-t", "AndHubIpc", headless)
        self.sample(EXPENSES, "connect", "COUNT_2")
        logs = self.adb("logcat", "-d", "-s", "AndHubIpc:I", "*:S")
        if "OWNER_ENGINE_ABSENT" not in logs.rpartition(headless)[2]:
            raise RuntimeError("Headless native read was not observed")
        if self.args.report_memory:
            memory = re.search(r"TOTAL PSS:\s+(\d+)", self.adb("shell", "dumpsys", "meminfo", HOST))
            if memory:
                print(f"P8_IPC_HEADLESS_PSS_KIB {memory[1]}", flush=True)
        self.sample(EXPENSES, "pages", "PAGES_2")
        self.sample(EXPENSES, "parallel", "PARALLEL_4")
        self.sample(EXPENSES, "outside", "COUNT_0")
        self.sample(EXPENSES, "oversize", "BAD_REQUEST")
        self.sample(EXPENSES, "read", "COUNT_2")
        self.sample(RECONCILIATION, "connect", "COUNT_1")
        self.sample(UNKNOWN, "connect", "ACCESS_DENIED")

        self.owner()
        self.tap("Revoke access", scroll=True)
        self.tap("Revoke pairing")
        self.tap("Unpaired", press=False)
        self.sample(EXPENSES, "read", "ACCESS_DENIED")
        self.sample(RECONCILIATION, "read", "COUNT_1")
        self.owner()
        self.tap("Reconciliation")
        self.tap("Rotate pairing", scroll=True)
        self.tap("Rotate pairing")
        self.tap("Activity")
        self.tap("Reconciliation pairing rotated", press=False)
        self.sample(RECONCILIATION, "read", "ACCESS_DENIED")
        self.sample(RECONCILIATION, "version", "UNSUPPORTED_VERSION")
        self.sample(RECONCILIATION, "pin", "UNTRUSTED_INSTALL")
        self.sample(RECONCILIATION, "connect", "COUNT_1")
        self.adb("shell", "am", "force-stop", HOST)
        self.sample(RECONCILIATION, "read", "SERVICE_UNAVAILABLE")
        self.sample(RECONCILIATION, "connect", "COUNT_1")

        self.owner()
        self.pair("metadata", "Metadata access")
        self.install(EXPENSES, "expenses-update", update=True)
        self.sample(EXPENSES, "connect", "COUNT_2")
        self.remove(EXPENSES)
        self.install(EXPENSES, "wrong-signer")
        self.sample(EXPENSES, "connect", "ACCESS_DENIED")
        self.remove(EXPENSES)
        self.install(EXPENSES, "shared")
        self.sample(EXPENSES, "connect", "ACCESS_DENIED")
        self.check_disabled_host()
        print("P4_PIXEL_4_PASS offline independent_apps headless scope partition live_revocation rotation death_rebind update wrong_signer shared_uid disabled_host caps", flush=True)

    def check_disabled_host(self):
        self.adb("shell", "pm", "disable-user", "--user", "0", HOST)
        try:
            if f"package:{HOST}" not in self.adb("shell", "pm", "list", "packages", "-d", HOST).splitlines():
                raise RuntimeError("The fixture host was not disabled")
            for _ in range(2):
                self.sample(RECONCILIATION, "connect", "SERVICE_UNAVAILABLE")
        finally:
            self.adb("shell", "pm", "default-state", "--user", "0", HOST)

    def run_unavailable_host_only(self):
        self.install(HOST, "host")
        self.install(RECONCILIATION, "reconciliation")
        self.go_offline()
        self.check_disabled_host()
        self.sample(RECONCILIATION, "connect", "ACCESS_DENIED")
        print("P4_DISABLED_HOST_PASS service_unavailable enabled_unpaired_denied", flush=True)

    def run_resync_only(self):
        self.install(HOST, "host")
        self.install(EXPENSES, "expenses")
        self.go_offline()
        self.sample(EXPENSES, "resync", "ACCESS_DENIED")
        self.owner()
        self.pair("metadata", "Metadata access")
        self.tap("Resume access")
        self.tap("Access active", press=False)
        self.sample(EXPENSES, "resync", "PAGES_2")
        self.sample(EXPENSES, "hold_cursor", "CURSOR_HELD")
        self.sample(EXPENSES, "check_cursor", "COUNT_1")
        self.adb("shell", "am", "force-stop", HOST)
        self.sample(EXPENSES, "check_cursor", "SERVICE_UNAVAILABLE")
        self.sample(EXPENSES, "connect", "COUNT_2")
        self.sample(EXPENSES, "check_cursor", "INVALID_CURSOR")
        self.sample(EXPENSES, "resync", "PAGES_2")
        self.install(EXPENSES, "expenses-update", update=True)
        self.sample(EXPENSES, "resync", "PAGES_2")
        self.owner()
        self.tap("Pause all access", scroll=True)
        self.tap("Access paused", press=False)
        self.sample(EXPENSES, "resync", "ACCESS_DENIED")
        self.owner()
        self.tap("Resume access", scroll=True)
        self.tap("Access active", press=False)
        self.sample(EXPENSES, "resync", "PAGES_2")
        self.owner()
        self.tap("Revoke access", scroll=True)
        self.tap("Revoke pairing")
        self.tap("Unpaired", press=False)
        self.sample(EXPENSES, "resync", "ACCESS_DENIED")
        print("P10_IPC_RESYNC_PASS offline bounded_pages service_death stale_cursor update pause revoke", flush=True)

    def setting(self, key):
        return self.adb("shell", "settings", "get", "global", key)

    def cleanup(self, airplane, wifi, data):
        def restore(key, saved, *command):
            if self.setting(key) != saved:
                self.adb("shell", *command, "enable" if saved == "1" else "disable")

        actions = [
            ("airplane mode", lambda: restore("airplane_mode_on", airplane, "cmd", "connectivity", "airplane-mode")),
            ("Wi-Fi", lambda: restore("wifi_on", wifi, "svc", "wifi")),
            ("mobile data", lambda: restore("mobile_data", data, "svc", "data")),
            ("UI snapshot", lambda: self.adb("shell", "rm", "-f", SNAPSHOT)),
        ]
        for package in sorted(self.installed):
            actions.append((package, lambda package=package: self.remove(package)))
        errors = []
        for name, action in actions:
            try:
                action()
            except (OSError, RuntimeError, subprocess.SubprocessError) as error:
                errors.append(RuntimeError(f"Cleanup failed for {name}: {type(error).__name__}"))
        if errors:
            raise ExceptionGroup("Pixel 4 fixture cleanup", errors)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", required=True)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--apks", type=Path, default=Path("build/ipc-preview"))
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--unavailable-host-only", action="store_true")
    mode.add_argument("--resync-only", action="store_true", help="Run the Phase 10 explicit resync fixture")
    parser.add_argument("--report-memory", action="store_true", help="Sample headless host PSS after the first SDK read")
    args = parser.parse_args()
    lab = PixelLab(args)
    if not re.fullmatch(r"emulator-\d+", args.serial) or not lab.adb("emu", "avd", "name").startswith("Pixel_4\n"):
        raise SystemExit("This trial requires the Pixel_4 emulator.")
    if lab.adb("shell", "getprop", "sys.boot_completed") != "1":
        raise SystemExit("Wait for the Pixel_4 guest to boot.")
    for package in (HOST, EXPENSES, RECONCILIATION, UNKNOWN):
        if f"package:{package}" in lab.adb("shell", "pm", "list", "packages", package).splitlines():
            raise SystemExit("An existing workspace app prevents a clean IPC trial.")
    airplane, wifi, data = map(lab.setting, ("airplane_mode_on", "wifi_on", "mobile_data"))
    if any(state not in ("0", "1") for state in (airplane, wifi, data)):
        raise SystemExit("Could not record the Pixel_4 network settings.")
    try:
        if args.unavailable_host_only:
            lab.run_unavailable_host_only()
        elif args.resync_only:
            lab.run_resync_only()
        else:
            lab.run()
    finally:
        lab.cleanup(airplane, wifi, data)


if __name__ == "__main__":
    main()
