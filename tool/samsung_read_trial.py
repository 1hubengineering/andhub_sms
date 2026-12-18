"""Drive the owner-approved read trial through Samsung's ordinary on-device UI."""

import argparse
import json
from pathlib import Path
import re
import subprocess
import time
from xml.etree import ElementTree


APP = "com.example.andhub_sms.readtrial"
FILES = "com.sec.android.app.myfiles"
INSTALLERS = {"com.google.android.packageinstaller", "com.android.packageinstaller"}
PERMISSION_UI = {"com.google.android.permissioncontroller", "com.android.permissioncontroller"}
SETTINGS = "com.android.settings"
DOWNLOAD = "/sdcard/Download/AndHub-Read-Trial"
SNAPSHOT = "/data/local/tmp/andhub-read-trial-ui.xml"
PERMISSION_REQUIRED = "SMS read permission required. No inbox query ran."


class TrialPhone:
    def __init__(self, args):
        self.args = args
        self.builds = json.loads((args.apks / "lab-signatures.json").read_text(encoding="utf-8"))
        if self.adb("shell", "getprop", "ro.product.model") != "SM-G781U1":
            raise RuntimeError("Expected the owner-approved Samsung handset")
        if self.adb("shell", "am", "get-current-user") != "0":
            raise RuntimeError("Expected the Samsung owner profile")

    def adb(self, *command, check=True, timeout=45):
        return subprocess.run(
            [self.args.adb, "-s", self.args.serial, *command], capture_output=True,
            text=True, encoding="utf-8", errors="replace", check=check, timeout=timeout,
        ).stdout.strip()

    def focus(self):
        info = self.adb("shell", "dumpsys", "window")
        match = re.search(r"mCurrentFocus=Window\{[^}]*\bu0\s+([\w.]+)/", info)
        return match[1] if match else None

    def tree(self, packages):
        if self.focus() not in packages:
            return None
        dump = self.adb(
            "shell", f"uiautomator dump {SNAPSHOT} >/dev/null && cat {SNAPSHOT}; rm -f {SNAPSHOT}",
            check=False,
        )
        return ElementTree.fromstring(dump) if dump.startswith("<?xml") else None

    def tap(self, label, packages, *, press=True):
        for _ in range(12):
            tree = self.tree(packages)
            if tree is not None:
                for node in tree.iter("node"):
                    labels = (node.get("text") or "").splitlines() + (node.get("content-desc") or "").splitlines()
                    if node.get("package") not in packages or label not in [value.replace("\u2019", "'") for value in labels]:
                        continue
                    if not press:
                        return
                    bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
                    if bounds:
                        left, top, right, bottom = map(int, bounds.groups())
                        self.adb("shell", "input", "tap", str((left + right) // 2), str((top + bottom) // 2))
                        return
            time.sleep(0.4)
        raise RuntimeError(f"Expected control {label!r} in the approved app (focus: {self.focus()})")

    def candidate_snapshot(self, index):
        path = self.adb("shell", "pm", "path", APP, check=False).removeprefix("package:")
        if not re.fullmatch(r"/data/app/[A-Za-z0-9_~=./-]+/base\.apk", path):
            raise RuntimeError("The expected trial installation is missing")
        report = self.adb("shell", "dumpsys", "package", APP)
        build = self.builds[index]
        code = re.search(r"\bversionCode=(\d+)\b", report)
        if not code or int(code[1]) != build["versionCode"]:
            raise RuntimeError("Unexpected installed trial version")
        installer = re.search(r"installerPackageName=([\w.]+)", report)
        if not installer or installer[1] not in INSTALLERS:
            raise RuntimeError("The trial APK did not come from the ordinary package installer")
        digest = self.adb("shell", "sha256sum", path).split(maxsplit=1)[0]
        if digest != build["apkSha256"]:
            raise RuntimeError("The installed trial APK hash differs")
        owner = re.search(r"(?ms)^\s+User 0: .*?(?=^\s+User \d+:|\Z)", report)
        if not owner:
            raise RuntimeError("Could not verify the owner profile package state")
        grant = re.search(r"android\.permission\.READ_SMS: granted=(true|false)", owner[0])
        return grant is not None and grant[1] == "true"

    def install(self, index):
        if index == 0 and self.adb("shell", "pm", "path", APP, check=False):
            raise RuntimeError("The trial package must start absent")
        if index == 1 and not self.candidate_snapshot(0):
            raise RuntimeError("Expected a granted v1 before the upgrade")
        local = self.args.apks / ("first.apk" if index == 0 else "upgrade.apk")
        filename = f"AndHub-Read-Candidate-v{index + 1}.apk"
        self.adb("shell", "mkdir", "-p", DOWNLOAD)
        self.adb("push", str(local.resolve(strict=True)), f"{DOWNLOAD}/{filename}")
        if self.adb("shell", "sha256sum", f"{DOWNLOAD}/{filename}").split(maxsplit=1)[0] != self.builds[index]["apkSha256"]:
            raise RuntimeError("The downloaded APK hash differs")
        self.adb("shell", "am", "start", "-a", "android.intent.action.MAIN", "-c",
                 "android.intent.category.LAUNCHER", "-f", "0x14000000", "-n", f"{FILES}/.external.ui.MainActivity")
        self.tap("Downloads", {FILES})
        self.tap("AndHub-Read-Trial", {FILES})
        self.tap(filename, {FILES})
        self.tap("Install" if index == 0 else "Update", INSTALLERS)
        for _ in range(16):
            try:
                granted = self.candidate_snapshot(index)
                print(f"READ_TRIAL_INSTALL version={self.builds[index]['versionCode']} read_granted={int(granted)}")
                if granted != (index == 1):
                    raise RuntimeError("The installed trial has an unexpected permission state")
                return
            except RuntimeError as error:
                if str(error) not in (
                    "Unexpected installed trial version", "The expected trial installation is missing",
                ):
                    raise
            time.sleep(1)
        raise RuntimeError("The ordinary installer did not complete the trial installation")

    def open_trial(self):
        self.adb("shell", "am", "force-stop", APP)
        self.adb("shell", "am", "start", "-W", "-n", f"{APP}/com.example.andhub_sms.MainActivity")
        self.tap("SMS read trial", {APP})

    def marker(self):
        for _ in range(8):
            tree = self.tree({APP})
            if tree is not None:
                for node in tree.iter("node"):
                    if node.get("package") != APP:
                        continue
                    for value in (node.get("text", ""), node.get("content-desc", "")):
                        if re.fullmatch(r"ANDHUB-READ-[0-9A-F]{16}", value):
                            return value
        raise RuntimeError("Could not identify the synthetic marker on the trial screen")

    def check_outcome(self, label):
        if self.args.screenshot is None:
            self.tap(label, {APP}, press=False)
            return True
        time.sleep(1.5)
        if self.focus() != APP:
            raise RuntimeError("The trial screen must be in the foreground for its evidence capture")
        capture = subprocess.check_output([self.args.adb, "-s", self.args.serial, "exec-out", "screencap", "-p"])
        self.args.screenshot.write_bytes(capture)
        print("READ_TRIAL_VISUAL_CHECK screenshot_saved")
        return False

    def arm(self):
        if self.candidate_snapshot(0):
            raise RuntimeError("Expected v1 to start without the SMS grant")
        self.open_trial()
        self.tap("Verify synthetic SMS", {APP})
        self.tap(PERMISSION_REQUIRED, {APP}, press=False)
        self.tap("Request SMS read permission", {APP})
        self.tap("Allow", PERMISSION_UI)
        self.tap("Refresh trial status", {APP})
        if not self.candidate_snapshot(0):
            raise RuntimeError("The ordinary permission prompt left READ_SMS denied")
        self.tap("Arm synthetic SMS check", {APP})
        marker = self.marker()
        self.tap("Verify synthetic SMS", {APP})
        self.check_outcome("Synthetic SMS absent.")
        print(f"READ_TRIAL_ARMED marker={marker}")

    def verify(self, index):
        if not self.candidate_snapshot(index):
            raise RuntimeError("The required SMS permission is off")
        self.open_trial()
        if self.args.expected_marker and self.marker() != self.args.expected_marker:
            raise RuntimeError("The persisted synthetic marker differs")
        self.tap("Verify synthetic SMS", {APP})
        if self.check_outcome("Synthetic SMS matched."):
            print(f"READ_TRIAL_MATCHED version={self.builds[index]['versionCode']} exact_fixture")

    def revoke(self):
        def installed_index():
            report = self.adb("shell", "dumpsys", "package", APP)
            code = re.search(r"\bversionCode=(\d+)\b", report)
            if code:
                for index, build in enumerate(self.builds):
                    if int(code[1]) == build["versionCode"]:
                        return index
            raise RuntimeError("The installed version is outside the signed trial pair")

        before = installed_index()
        if not self.candidate_snapshot(before):
            raise RuntimeError("Expected a current trial grant before revocation")
        self.adb(
            "shell", "am", "start", "-a", "android.settings.APPLICATION_DETAILS_SETTINGS",
            "-d", f"package:{APP}",
        )
        self.tap("Permissions", {SETTINGS})
        self.tap("SMS", PERMISSION_UI | {SETTINGS})
        self.tap("Don't allow", PERMISSION_UI | {SETTINGS})
        after = installed_index()
        if self.candidate_snapshot(after):
            raise RuntimeError("READ_SMS is still granted after revocation")
        self.open_trial()
        self.tap("Verify synthetic SMS", {APP})
        if self.check_outcome(PERMISSION_REQUIRED):
            print(f"READ_TRIAL_REVOKED version={self.builds[after]['versionCode']} grant_denied query_skipped")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", required=True)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--apks", type=Path, required=True)
    parser.add_argument("--expected-marker", help="Require the same synthetic marker from the earlier build")
    parser.add_argument("--screenshot", type=Path, help="Capture the fixture screen for manual outcome verification")
    parser.add_argument("action", choices=("install", "arm", "verify", "upgrade", "verify-upgrade", "revoke"))
    args = parser.parse_args()
    phone = TrialPhone(args)
    actions = {
        "install": lambda: phone.install(0), "arm": phone.arm, "verify": lambda: phone.verify(0),
        "upgrade": lambda: phone.install(1), "verify-upgrade": lambda: phone.verify(1), "revoke": phone.revoke,
    }
    actions[args.action]()


if __name__ == "__main__":
    main()
