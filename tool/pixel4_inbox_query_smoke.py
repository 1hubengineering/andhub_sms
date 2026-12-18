"""Verify the signed ARM64 Binder inbox candidate using synthetic modem SMS on Pixel_4."""

import argparse
import json
import re
import time
from pathlib import Path

from pixel4_ipc_smoke import EXPENSES, RECONCILIATION, PixelLab


HOST = "com.example.andhub_sms.inboxquery"
SENDER = "+14155550101"
OTHER = "+14155550102"
PERMISSIONS = ("android.permission.READ_SMS", "android.permission.READ_PHONE_STATE")


class InboxLab(PixelLab):
    host = HOST

    def permission(self, name, granted):
        state = self.adb("shell", "dumpsys", "package", HOST)
        return bool(re.search(rf"\b{re.escape(name)}: granted={str(granted).lower()}\b", state))

    def allow_permissions(self):
        self.tap("Allow SMS and SIM access")
        for _ in range(10):
            if all(self.permission(name, True) for name in PERMISSIONS):
                return
            tree = self.owner_tree()
            if tree is not None:
                for node in tree.iter("node"):
                    if (node.get("package", "").endswith("permissioncontroller") and
                            node.get("resource-id", "").endswith(":id/permission_allow_button")):
                        self._tap_node(node)
                        break
            time.sleep(0.3)
        raise RuntimeError("The emulator did not grant both runtime permissions via its prompts")

    def read_trial_tag(self):
        for _ in range(6):
            tree = self.owner_tree()
            if tree is not None:
                for node in tree.iter("node"):
                    if node.get("package") == HOST:
                        for attribute in ("text", "content-desc"):
                            if match := re.search(r"ANDHUB-Q2-[A-F0-9]{16}", node.get(attribute, "")):
                                return match[0]
            time.sleep(0.3)
        raise RuntimeError("The inbox trial tag was not visible")

    def review(self, sender, *, verification):
        self.tap("Review Expenses access", press=False)
        for _ in range(5):
            tree = self.owner_tree()
            if tree is not None:
                inputs = [node for node in tree.iter("node") if node.get("package") == HOST and
                          node.get("class") == "android.widget.EditText"]
                if len(inputs) == 1 and self._tap_node(inputs[0]):
                    break
            self.scroll(forward=True)
        else:
            raise RuntimeError("No sender input was visible in the inbox grant review")
        self.adb("shell", "input", "text", sender)
        self.adb("shell", "input", "keyevent", "KEYCODE_BACK")
        self.tap("Add sender", scroll=True)
        self.tap("SIM 1", press=False, scroll=True)
        if verification:
            self.tap("Include verification codes", scroll=True)
        self.tap("Allowed queries", contains=True, scroll=True)
        self.tap("Search message text", scroll=True)
        self.tap("Allow selected access")

    def inject(self, sender, body):
        result = self.adb("emu", "sms", "send", sender, body)
        if "OK" not in result:
            raise RuntimeError("Emulated modem could not inject a synthetic SMS")

    def expect_sample(self, command, expected):
        for _ in range(3):
            result = self.sample_result(EXPENSES, command)
            if result == expected:
                print(f"QRY02_{command} {result}", flush=True)
                return
            time.sleep(0.8)
        raise RuntimeError(f"{command} returned {result}, expected {expected}")


def exercise(lab):
    lab.adb("shell", "cmd", "connectivity", "airplane-mode", "disable")
    lab.adb("shell", "svc", "wifi", "disable")
    lab.adb("shell", "svc", "data", "disable")
    for _ in range(20):
        if lab.setting("wifi_on") == "0" and lab.setting("mobile_data") == "0":
            break
        time.sleep(0.5)
    else:
        raise RuntimeError("The emulator did not disable Wi-Fi and mobile data")
    lab.install(HOST, "first")
    lab.install(EXPENSES, "expenses")
    lab.install(RECONCILIATION, "reconciliation")
    assert all(lab.permission(name, False) for name in PERMISSIONS)

    lab.launch_owner()
    lab.tap("SMS query clients")
    lab.allow_permissions()
    try:
        lab.tap("Arm inbox trial")
    except RuntimeError:
        lab.tap("Refresh permissions")
        lab.tap("Arm inbox trial")
    tag = lab.read_trial_tag()
    lab.adb("shell", "input", "keyevent", "KEYCODE_BACK")
    lab.tap("Resume access", scroll=True)
    lab.tap("Access active", press=False, scroll=True)

    lab.sample(EXPENSES, "scoped-connect", "ACCESS_DENIED")
    lab.sample(EXPENSES, "scoped-pair", "REVIEW_OPENED")
    lab.review(SENDER, verification=True)
    time.sleep(1)
    lab.expect_sample("scoped-connect", "SCOPED_0_FULL_0_OTHER_BODY_0")
    lab.sample(RECONCILIATION, "scoped-connect", "ACCESS_DENIED")

    for sender, suffix in ((SENDER, "payment A"), (SENDER, "payment B"), (SENDER, "verification 824163"),
                           (SENDER, "protected 246810"), (OTHER, "payment A"), (SENDER, "unrecognized")):
        lab.inject(sender, f"{tag} {suffix}")
    time.sleep(3)
    lab.expect_sample("scoped-list", "SCOPED_3_FULL_1_OTHER_BODY_0")
    lab.expect_sample("scoped-sim1", "SCOPED_3_FULL_1_OTHER_BODY_0")
    lab.expect_sample("scoped-other-sim", "SCOPED_0_FULL_0_OTHER_BODY_0")
    lab.expect_sample("scoped-search", "SCOPED_1_FULL_1_OTHER_BODY_0")
    lab.expect_sample("scoped-search-payment", "SCOPED_0_FULL_0_OTHER_BODY_0")
    lab.expect_sample("scoped-detail", "DETAIL_PASS")
    lab.expect_sample("scoped-hold", "CURSOR_HELD")
    lab.expect_sample("scoped-continue", "CONTINUED_1")
    lab.adb("shell", "am", "force-stop", HOST)
    lab.expect_sample("scoped-connect", "SCOPED_3_FULL_1_OTHER_BODY_0")
    print("QRY02_PROVIDER_PASS synthetic_modem_inbox sender_scope sim1 lookup paging full_verification", flush=True)

    lab.install(HOST, "upgrade", update=True)
    expected_version = json.loads((lab.args.apks / "lab-signatures.json").read_text(encoding="utf-8"))[1]["versionCode"]
    package = lab.adb("shell", "dumpsys", "package", HOST)
    assert re.search(rf"\bversionCode={expected_version}\b", package)
    assert all(lab.permission(name, True) for name in PERMISSIONS)
    lab.expect_sample("scoped-connect", "SCOPED_3_FULL_1_OTHER_BODY_0")
    lab.launch_owner()
    lab.tap("SMS query clients")
    lab.tap("Edit Expenses access", scroll=True)
    lab.tap("Include verification codes", scroll=True)
    lab.tap("Allow selected access")
    lab.expect_sample("scoped-list", "SCOPED_2_FULL_0_OTHER_BODY_0")
    lab.expect_sample("scoped-search", "ACCESS_DENIED")
    lab.launch_owner()
    lab.tap("SMS query clients")
    lab.tap("Edit Expenses access", scroll=True)
    lab.tap("Message text", scroll=True)
    lab.tap("Allow selected access")
    lab.expect_sample("scoped-search-payment", "SCOPED_2_FULL_0_OTHER_BODY_2")
    lab.expect_sample("scoped-search", "SCOPED_0_FULL_0_OTHER_BODY_0")

    lab.install(EXPENSES, "companion", update=True)
    lab.adb("shell", "am", "start", "-W", "-n", f"{EXPENSES}/org.andhub.samples.SampleActivity")
    lab.host = EXPENSES
    try:
        lab.tap("Read approved messages")
        lab.tap("2 approved sample messages", press=False)
    finally:
        lab.host = HOST
    print("QRY02_UPGRADE_PASS signed_arm64 permission_scope_and_fixture_preserved release_companion", flush=True)

    # Reinstall the signed lab sample to observe outcomes without reading any inbox rows from ADB.
    lab.remove(EXPENSES)
    lab.install(EXPENSES, "expenses")
    lab.expect_sample("scoped-connect", "ACCESS_DENIED")
    lab.sample(EXPENSES, "scoped-pair", "REVIEW_OPENED")
    lab.review(SENDER, verification=True)
    lab.expect_sample("scoped-connect", "SCOPED_3_FULL_1_OTHER_BODY_0")
    lab.launch_owner()
    lab.tap("SMS query clients")
    lab.tap("Revoke Expenses access", scroll=True)
    lab.tap("Revoke Expenses")
    lab.expect_sample("scoped-list", "ACCESS_DENIED")
    lab.sample(EXPENSES, "scoped-pair", "REVIEW_OPENED")
    lab.review(SENDER, verification=True)
    lab.expect_sample("scoped-connect", "SCOPED_3_FULL_1_OTHER_BODY_0")
    lab.adb("shell", "pm", "revoke", HOST, PERMISSIONS[0])
    assert lab.permission(PERMISSIONS[0], False)
    lab.expect_sample("scoped-connect", "SERVICE_UNAVAILABLE")
    print("QRY02_REVOCATION_PASS reinstall_denied live_grant_revoked os_sms_revoked", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", required=True)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--apks", type=Path, default=Path("build/inbox-query/artifacts/signed"))
    lab = InboxLab(parser.parse_args())
    if not re.fullmatch(r"emulator-\d+", lab.args.serial) or not lab.adb("emu", "avd", "name").startswith("Pixel_4\n"):
        raise SystemExit("This trial requires the Pixel_4 emulator.")
    if lab.adb("shell", "getprop", "sys.boot_completed") != "1":
        raise SystemExit("Wait for the Pixel_4 guest to boot.")
    if any(lab.adb("shell", "pm", "path", package, check=False) for package in (HOST, EXPENSES, RECONCILIATION)):
        raise SystemExit("Clean trial packages are required on Pixel_4.")
    settings = tuple(lab.setting(key) for key in ("airplane_mode_on", "wifi_on", "mobile_data"))
    if not all(value in ("0", "1") for value in settings):
        raise SystemExit("Could not record the emulator network settings.")
    try:
        exercise(lab)
    finally:
        lab.cleanup(*settings)


if __name__ == "__main__":
    main()
