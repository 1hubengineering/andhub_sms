"""Check the Android preview's permission, backup and APK packaging boundaries."""

import argparse
from pathlib import Path
from xml.etree import ElementTree
from zipfile import ZipFile


ANDROID = "{http://schemas.android.com/apk/res/android}"
BACKUP_DOMAINS = {
    "root", "file", "database", "sharedpref", "external",
    "device_root", "device_file", "device_database", "device_sharedpref",
}


def attr(name):
    return f"{ANDROID}{name}"


def require(condition, variant, message):
    if not condition:
        raise SystemExit(f"{variant}: {message}")


def check_backup_rules():
    rules = ElementTree.parse("android/app/src/main/res/xml/data_extraction_rules.xml").getroot()
    require(rules.tag == "data-extraction-rules", "backup", "unexpected backup rule root")
    for route in ("cloud-backup", "device-transfer"):
        sections = rules.findall(route)
        require(len(sections) == 1, "backup", f"expected one {route} section")
        excludes = {entry.get("domain") for entry in sections[0] if entry.tag == "exclude" and entry.get("path") == "."}
        require(BACKUP_DOMAINS <= excludes, "backup", f"incomplete {route} exclusions")
        require(sections[0].find("include") is None, "backup", f"unexpected {route} include")


def check(variant, read_trial=False, inbox_query=False, inbox_beta=False):
    path = (
        Path("build/app/intermediates/merged_manifest")
        / variant
        / f"process{variant.title()}MainManifest/AndroidManifest.xml"
    )
    manifest = ElementTree.parse(path).getroot()
    suffix = ".readtrial" if read_trial else ".inboxquery" if inbox_query else ".inboxbeta" if inbox_beta else ""
    expected_package = "com.example.andhub_sms" + suffix
    require(manifest.attrib["package"] == expected_package, variant, "unexpected package")
    permission = f"{manifest.attrib['package']}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
    allowed = {permission}
    if variant == "debug":
        allowed.add("android.permission.INTERNET")  # Flutter's debug tooling.
    requested = {
        item.get(attr("name"))
        for item in manifest
        if item.tag.startswith("uses-permission")
    }
    if read_trial or inbox_query or inbox_beta:
        allowed.add("android.permission.READ_SMS")
        require("android.permission.READ_SMS" in requested, variant, "trial read permission is missing")
    if inbox_query or inbox_beta:
        for trial_permission in ("android.permission.READ_PHONE_STATE", "android.permission.READ_CONTACTS"):
            allowed.add(trial_permission)
            require(trial_permission in requested, variant, f"trial permission {trial_permission} is missing")
    require(requested <= allowed, variant, f"unexpected permissions {requested - allowed}")
    declaration = manifest.find(f"permission[@{attr('name')}='{permission}']")
    if permission in requested:
        require(declaration is not None, variant, "app permission must be declared")
        require(declaration.get(attr("protectionLevel")) == "signature", variant,
                "app permission must be signature protected")

    app = manifest.find("application")
    require(app.get(attr("allowBackup")) == "false", variant, "backup must be disabled")
    require(app.get(attr("fullBackupContent")) == "false", variant, "legacy backup must be disabled")
    require(app.get(attr("dataExtractionRules")) == "@xml/data_extraction_rules", variant,
            "backup and transfer rules must be present")
    require(app.get(attr("backupAgent")) is None, variant, "unexpected backup agent")
    require(all(item.get(attr("directBootAware")) in (None, "false") for item in [app, *app]),
            variant, "unexpected direct boot component")
    if variant == "release":
        require(app.get(attr("debuggable")) in (None, "false"), variant, "debuggable release")
    services = app.findall("service")
    if variant == "debug" or inbox_query or inbox_beta:
        require(len(services) == 1, variant, "expected the synthetic IPC service")
        service = services[0]
        require(service.get(attr("name")) == "com.example.andhub_sms.ipc.SyntheticSmsService"
                and service.get(attr("exported")) == "true" and service.find("intent-filter") is None,
                variant, "unexpected IPC service exposure")
    else:
        require(not services, variant, "unexpected service declaration")
    if inbox_beta:
        clients = {item.get(attr("name")) for item in manifest.findall("queries/package")}
        require(clients == {"org.andhub.samples.expenses"}, variant, "unexpected Android client visibility")
    activities = app.findall("activity")
    require(len(activities) == 1 and app.find("activity-alias") is None, variant,
            "unexpected activity or alias")
    launcher = activities[0]
    require(launcher.get(attr("name")) == "com.example.andhub_sms.MainActivity", variant,
            "unexpected launcher component")
    actions = [x.get(attr("name")) for x in launcher.findall("intent-filter/action")]
    require(actions == ["android.intent.action.MAIN"], variant, "unexpected launcher action")
    for provider in app.findall("provider"):
        require(provider.get(attr("exported")) == "false", variant, "exported provider")
    for receiver in app.findall("receiver"):
        require(
            receiver.get(attr("exported")) == "false"
            or (
                receiver.get(attr("name")) == "androidx.profileinstaller.ProfileInstallReceiver"
                and receiver.get(attr("permission")) == "android.permission.DUMP"
            ),
            variant,
            "unexpected exported receiver",
        )


def check_release_abis(apk, expected_abi):
    libraries = {}
    with ZipFile(apk) as package:
        for entry in package.namelist():
            parts = entry.split("/")
            if len(parts) == 3 and parts[0] == "lib" and parts[2].endswith(".so"):
                libraries.setdefault(parts[1], set()).add(parts[2])
    require(libraries, "release APK", "no native libraries found")
    for abi, names in libraries.items():
        require({"libapp.so", "libflutter.so"} <= names, "release APK", f"incomplete Flutter libraries for {abi}")
    if expected_abi:
        require(set(libraries) == {expected_abi}, "release APK", f"expected only {expected_abi}")
    print("Release APK ABI check passed.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--release-apk", type=Path)
    parser.add_argument("--abi", choices=("armeabi-v7a", "arm64-v8a", "x86_64"))
    trial = parser.add_mutually_exclusive_group()
    trial.add_argument("--read-trial", action="store_true", help="Verify the opt-in release trial only")
    trial.add_argument("--inbox-query", action="store_true", help="Verify the opt-in Binder inbox trial only")
    trial.add_argument("--inbox-beta", action="store_true", help="Verify the opt-in read-only inbox beta only")
    options = parser.parse_args()
    if options.abi and not options.release_apk:
        parser.error("--abi requires --release-apk")
    check_backup_rules()
    if options.read_trial:
        check("release", read_trial=True)
        print("Read trial manifest and backup checks passed.")
    elif options.inbox_query:
        check("release", inbox_query=True)
        print("Inbox query trial manifest and backup checks passed.")
    elif options.inbox_beta:
        check("release", inbox_beta=True)
        print("Inbox beta manifest and backup checks passed.")
    else:
        for build_variant in ("debug", "release"):
            check(build_variant)
        print("Foundation manifest and backup checks passed for debug and release.")
    if options.release_apk:
        check_release_abis(options.release_apk, options.abi)
