"""Exercise the signed inbox beta on Pixel_4 or the owner-approved Samsung with redacted outcomes."""

import argparse
import hashlib
import re
import secrets
import time
import unicodedata
from pathlib import Path
from xml.etree import ElementTree

from pixel4_ipc_smoke import EXPENSES, PixelLab


HOST = "com.example.andhub_sms.inboxbeta"
SMS = "android.permission.READ_SMS"
PHONE = "android.permission.READ_PHONE_STATE"
CONTACTS = "android.permission.READ_CONTACTS"
RECEIPT = "Payment received: ETB 147.35. Reference: BETA7Z41."
VERIFICATION = "Your verification code is 824163. Do not share this code."
MESSAGES = "com.google.android.apps.messaging"


def labels(node):
    return tuple("".join(ch for ch in node.get(key, "") if unicodedata.category(ch) != "Cf")
                 for key in ("text", "content-desc"))


class BetaLab(PixelLab):
    host = HOST

    def owner_tree(self):
        snapshot = "/data/local/tmp/andhub-beta-window.xml"
        dump = self.adb("shell", f"uiautomator dump {snapshot} >/dev/null && cat {snapshot}; rm -f {snapshot}", check=False)
        if not dump.startswith("<?xml"):
            return None
        tree = ElementTree.fromstring(dump)
        return None if self._wait_for_system_ui(tree) else tree

    def nodes(self):
        tree = self.owner_tree()
        return list(tree.iter("node")) if tree is not None else []

    def verify_installed(self, package, artifact):
        packages = self.adb("shell", "pm", "path", "--user", "0", package).splitlines()
        if len(packages) != 1 or not packages[0].startswith("package:"):
            raise RuntimeError("The exact acceptance package is unavailable")
        with (self.args.apks / f"{artifact}.apk").open("rb") as stream:
            expected = hashlib.file_digest(stream, "sha256").hexdigest()
        result = self.adb("shell", "sha256sum", packages[0].removeprefix("package:")).split()
        if not result or result[0] != expected:
            raise RuntimeError("The installed package does not match the signed acceptance artifact")

    def permission(self, name):
        state = self.adb("shell", "dumpsys", "package", HOST)
        profile = re.search(r"(?ms)^\s*User 0:.*?(?=^\s*User [1-9][0-9]*:|\Z)", state)
        match = re.search(rf"(?m)^\s+{re.escape(name)}: granted=(true|false)", profile[0]) if profile else None
        if not match:
            raise RuntimeError("Trial permission state could not be verified for the owner profile")
        return match[1] == "true"

    def grant_prompt(self):
        for _ in range(6):
            for node in self.nodes():
                if node.get("resource-id", "").endswith(":id/permission_allow_button") and self._tap_node(node):
                    return
        raise RuntimeError("The Android permission prompt was not available")

    def owner_query(self):
        self.launch_owner()
        self.tap("SMS query clients")

    def prepare_owner(self):
        self.owner_query()
        if not all(self.permission(name) for name in (SMS, PHONE)):
            self.tap("Allow SMS and SIM access")
            for _ in range(2):
                if all(self.permission(name) for name in (SMS, PHONE)):
                    break
                self.grant_prompt()
                time.sleep(.6)
        if not all(self.permission(name) for name in (SMS, PHONE)):
            raise RuntimeError("The owner-profile SMS or Phone permission remained denied")
        self.adb("shell", "input", "keyevent", "KEYCODE_BACK")
        try:
            self.tap("Access active", press=False, scroll=True)
        except RuntimeError:
            self.tap("Resume access", scroll=True)
            self.tap("Access active", press=False, scroll=True)

    def fill(self, text):
        for _ in range(5):
            inputs = [node for node in self.nodes() if node.get("package") == HOST and
                      node.get("class") == "android.widget.EditText"]
            if len(inputs) == 1 and self._tap_node(inputs[0]):
                self.adb("shell", "input", "text", text.replace(" ", "%s"))
                self.adb("shell", "input", "keyevent", "KEYCODE_BACK")
                return
            self.scroll(forward=True)
        raise RuntimeError("The owner input was not available")

    def allow(self):
        self.tap("Allow selected access")

    def pair(self, sender):
        self.sample(EXPENSES, "scoped-connect", "ACCESS_DENIED")
        self.sample(EXPENSES, "scoped-pair", "REVIEW_OPENED")
        self.tap("Review Expenses access", press=False)
        self.fill(sender)
        self.tap("Add sender", scroll=True)

    def edit(self):
        self.owner_query()
        self.tap("Edit Expenses access", scroll=True)

    def enable_body_and_search(self):
        self.tap("Message text", scroll=True)
        self.tap("Allowed queries", scroll=True, contains=True)
        self.tap("Search message text", scroll=True)

    def client(self, action, expected):
        # The debug fixture emits only status codes and counts. Its signer is pinned by the release host.
        self.sample(EXPENSES, action, expected)

    def revoke(self):
        self.owner_query()
        self.tap("Revoke Expenses access", scroll=True)
        self.tap("Revoke Expenses")
        self.client("scoped-connect", "ACCESS_DENIED")

    def revoke_permissions(self):
        for permission in (CONTACTS, SMS, PHONE):
            if self.permission(permission):
                self.adb("shell", "pm", "revoke", "--user", "0", HOST, permission)
        if any(self.permission(permission) for permission in (CONTACTS, SMS, PHONE)):
            raise RuntimeError("An Android beta permission remains granted")
        print("INBOX_BETA_SMS_PHONE_CONTACTS_REVOKED", flush=True)


def pixel(lab):
    # Reserved fictional numbers, changed per run so earlier modem fixtures stay out of the grant.
    first_suffix = 20 + secrets.randbelow(39) * 2
    approved = f"+141555501{first_suffix:02d}"
    excluded = f"+141555501{first_suffix + 1:02d}"
    lab.prepare_owner()
    lab.install(EXPENSES, "wrong-signer")
    lab.client("scoped-pair", "ACCESS_DENIED")
    lab.client("scoped-connect", "ACCESS_DENIED")
    lab.remove(EXPENSES)
    lab.install(EXPENSES, "expenses-check")
    lab.pair(approved)
    lab.allow()
    lab.client("scoped-connect", "SCOPED_0_FULL_0_OTHER_BODY_0")
    for sender, content in ((approved, RECEIPT), (approved, "Your order is ready for pickup."),
                            (approved, VERIFICATION), (approved, "Your password reset code is 824163."),
                            (approved, "Reference 824163"), (excluded, RECEIPT)):
        if "OK" not in lab.adb("emu", "sms", "send", sender, content):
            raise RuntimeError("The emulator modem rejected a fixture")
    time.sleep(2)
    lab.client("scoped-connect", "SCOPED_2_FULL_0_OTHER_BODY_0")
    lab.client("scoped-search-payment", "ACCESS_DENIED")
    lab.client("scoped-other-sim", "SCOPED_0_FULL_0_OTHER_BODY_0")
    lab.edit()
    lab.enable_body_and_search()
    lab.allow()
    lab.client("scoped-connect", "SCOPED_2_FULL_0_OTHER_BODY_2")
    lab.client("beta-receipt", "BETA_RECEIPT_PASS")
    lab.client("scoped-search", "SCOPED_0_FULL_0_OTHER_BODY_0")
    lab.edit()
    lab.tap("Include verification codes", scroll=True)
    lab.allow()
    lab.client("scoped-connect", "SCOPED_3_FULL_1_OTHER_BODY_2")
    lab.client("scoped-detail", "DETAIL_PASS")
    lab.revoke()
    print("PIXEL_INBOX_BETA_PASS", flush=True)


def receipt_search(lab):
    lab.adb("shell", "am", "force-stop", "--user", "0", MESSAGES)
    lab.adb("shell", "am", "start", "-W", "--user", "0", "-n", MESSAGES + "/.ui.ConversationListActivity")
    search = next((node for node in lab.nodes()
                   if node.get("resource-id", "").endswith(":id/action_zero_state_search")), None)
    if search is None or not lab._tap_node(search):
        raise RuntimeError("Could not open the Samsung Messages search")
    time.sleep(.5)
    lab.adb("shell", "input", "text", "BETA7Z41")
    lab.adb("shell", "input", "keyevent", "KEYCODE_ENTER")
    candidates = []
    for _ in range(5):
        title = ()
        for node in lab.nodes():
            identifier = node.get("resource-id", "")
            if identifier.endswith(":id/conversation_name"):
                title = labels(node)
            if identifier.endswith(":id/conversation_snippet"):
                candidates.append((node, title))
        if candidates:
            break
    return candidates


def physical_sender(lab):
    candidates = receipt_search(lab)
    for index in range(len(candidates)):
        if index > 0:
            candidates = receipt_search(lab)
        if index >= len(candidates):
            break
        node, title = candidates[index]
        if not lab._tap_node(node):
            continue
        received = {value for child in lab.nodes() if child.get("resource-id", "").endswith("message_text") and
                    re.match(r"\[(?:\d|[1-9]\d),", child.get("bounds", "")) for label in labels(child)
                    if (value := " ".join(label.split())) in {RECEIPT, RECEIPT.removesuffix(".")}}
        if len(received) == 1:
            # Keep the existing contact name in memory only. The paired result also proves the selected address.
            names = {value.strip() for value in title if re.fullmatch(r"[A-Za-z0-9 ]{2,60}", value.strip()) and
                     any(ch.isalpha() for ch in value)}
            if len(names) == 1:
                return names.pop(), received.pop() == RECEIPT
            raise RuntimeError("The incoming receipt did not resolve to one existing contact name")
        lab.adb("shell", "input", "keyevent", "KEYCODE_BACK")
    raise RuntimeError("The expected carrier receipt was not identified in the inbox UI")


def select_contact(lab, name):
    lab.tap("Browse contacts", scroll=True)
    if not lab.permission(CONTACTS):
        lab.grant_prompt()
    lab.fill(name)
    for _ in range(5):
        candidates = [node for node in lab.nodes() if node.get("package") == HOST and
                      node.get("class") != "android.widget.EditText" and name in labels(node)]
        if len(candidates) == 1 and lab._tap_node(candidates[0]):
            break
        if len(candidates) > 1:
            raise RuntimeError("The sender name matched multiple contacts")
    else:
        raise RuntimeError("The sender name was absent from the Contacts search")
    choices = [node for node in lab.nodes() if node.get("package") == HOST and node.get("checkable") == "true"]
    if len(choices) != 1 or not lab._tap_node(choices[0]):
        raise RuntimeError("The contact did not have one exact address to approve")
    lab.tap("Use selected (1)")


def samsung(lab, verification_received):
    name, exact = physical_sender(lab)
    lab.prepare_owner()
    if lab.args.client_installed:
        lab.verify_installed(EXPENSES, "expenses-check")
    else:
        lab.install(EXPENSES, "expenses-check")
    lab.pair("00123")
    lab.enable_body_and_search()
    lab.allow()
    lab.client("scoped-search-payment", "SCOPED_0_FULL_0_OTHER_BODY_0")
    lab.edit()
    lab.tap("Remove 00123", scroll=True)
    select_contact(lab, name)
    lab.allow()
    if exact:
        lab.client("beta-receipt", "BETA_RECEIPT_PASS")
    else:
        lab.client("scoped-search-payment", "SCOPED_1_FULL_0_OTHER_BODY_1")
    lab.client("scoped-sim1", "SCOPED_1_FULL_0_OTHER_BODY_1")
    lab.client("scoped-sim2", "SCOPED_0_FULL_0_OTHER_BODY_0")
    lab.client("scoped-search", "SCOPED_0_FULL_0_OTHER_BODY_0")
    if verification_received:
        lab.edit()
        lab.tap("Include verification codes", scroll=True)
        lab.allow()
        lab.client("scoped-search", "SCOPED_1_FULL_1_OTHER_BODY_0")
    lab.revoke()
    print("SAMSUNG_INBOX_BETA_PASS", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", required=True)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--apks", type=Path, required=True)
    parser.add_argument("--samsung", action="store_true")
    parser.add_argument("--verification-received", action="store_true")
    parser.add_argument("--host-installed", action="store_true")
    parser.add_argument("--client-installed", action="store_true")
    args = parser.parse_args()
    lab = BetaLab(args)
    if args.samsung:
        if args.serial.startswith("emulator-") or lab.adb("shell", "getprop", "ro.product.model") != "SM-G781U1":
            raise SystemExit("This mode requires the owner-approved Galaxy S20 FE.")
    elif not args.serial.startswith("emulator-") or not lab.adb("emu", "avd", "name").startswith("Pixel_4\n"):
        raise SystemExit("Use the Pixel_4 emulator for modem fixtures.")
    if (args.client_installed and not args.samsung) or (
            not args.client_installed and lab.adb("shell", "pm", "path", EXPENSES, check=False)):
        raise SystemExit("This replay requires a clean Expenses sample installation.")
    try:
        if not args.host_installed:
            lab.install(HOST, "host")
        else:
            lab.verify_installed(HOST, "host")
        if args.samsung:
            samsung(lab, args.verification_received)
        else:
            pixel(lab)
    finally:
        try:
            if lab.adb("shell", "pm", "path", HOST, check=False):
                lab.revoke_permissions()
        finally:
            if not args.samsung:
                for package in (EXPENSES, HOST):
                    lab.remove(package)


if __name__ == "__main__":
    main()
