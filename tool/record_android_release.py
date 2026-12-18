"""Record unsigned APK comparisons, resolved runtime inventory and embedded notices."""

import argparse
import gzip
import hashlib
import json
from pathlib import Path
from urllib.parse import quote
from zipfile import ZipFile


APK = "build/app/outputs/apk/release/app-x86_64-release-unsigned.apk"


def sha256(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def read_json(path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def write_json(path, data):
    path.write_text(json.dumps(data, indent=2, sort_keys=True) + "\n", encoding="utf-8")


def apk_entries(path):
    with ZipFile(path) as apk:
        entries = {}
        for entry in apk.infolist():
            if entry.filename in entries:
                raise ValueError("Duplicate APK entry")
            with apk.open(entry) as stream:
                entries[entry.filename] = hashlib.file_digest(stream, "sha256").hexdigest()
        return entries


def dependency_graph(stage, flutter_version, app_ref):
    maven = read_json(stage / "android-runtime.json")
    graph = read_json(stage / ".dart_tool/package_graph.json")
    dart = {package["name"]: package for package in graph["packages"]}
    dart_root, = graph["roots"]
    components = []
    edges = {app_ref: set()}

    def add(ref, name, version, package_url=None, group=None):
        component = {"type": "library", "bom-ref": ref, "name": name, "version": version}
        if package_url:
            component["purl"] = package_url
        if group:
            component["group"] = group
        components.append(component)
        edges[ref] = set()

    maven_refs = {}
    for module in maven:
        if "group" in module:
            group, name, version = (module[key] for key in ("group", "name", "version"))
            ref = "pkg:maven/" + "/".join(quote(part, safe="") for part in (group, name)) + "@" + quote(version, safe="")
            add(ref, name, version, ref, group)
        elif module["id"] in ("project ':app'", "project :app"):
            ref = app_ref
        else:
            ref = f"andhub:gradle:{module['id']}"
            add(ref, module["id"], dart[dart_root]["version"])
        maven_refs[module["id"]] = ref
    if app_ref not in maven_refs.values():
        raise ValueError("Android runtime graph lacks its application root")
    for module in maven:
        edges[maven_refs[module["id"]]].update(maven_refs[child] for child in module["dependencies"])

    dart_refs = {dart_root: app_ref}

    def add_dart(name):
        if name in dart_refs:
            return dart_refs[name]
        package = dart[name]
        version = package["version"]
        sdk = version == "0.0.0" and name in ("flutter", "flutter_localizations", "sky_engine")
        purl = None if sdk else f"pkg:pub/{quote(name, safe='')}@{quote(version, safe='')}"
        ref = purl or f"andhub:flutter-sdk:{name}@{flutter_version}"
        dart_refs[name] = ref
        add(ref, name, flutter_version if sdk else version, purl)
        edges[ref].update(add_dart(child) for child in package["dependencies"])
        return ref

    edges[app_ref].update(add_dart(child) for child in dart[dart_root]["dependencies"])
    dependencies = [
        {"ref": ref, "dependsOn": sorted(children - {ref})} for ref, children in sorted(edges.items())
    ]
    return sorted(components, key=lambda item: item["bom-ref"]), dependencies, len(dart_refs) - 1


def record(first, second, output, flutter_version):
    fingerprint = sha256(first / "source-inputs.sha256.json")
    if fingerprint != sha256(second / "source-inputs.sha256.json"):
        raise ValueError("The staged source inputs differ")
    primary = first / APK
    repeated = second / APK
    primary_sha = sha256(primary)
    repeated_sha = sha256(repeated)
    primary_entries = apk_entries(primary)
    repeated_entries = apk_entries(repeated)
    comparison = {
        "sourceManifestSha256": fingerprint,
        "firstUnsignedApkSha256": primary_sha,
        "secondUnsignedApkSha256": repeated_sha,
        "unsignedApkBytes": primary.stat().st_size,
        "byteIdentical": primary_sha == repeated_sha,
        "changedEntryContents": sorted(
            name for name in primary_entries.keys() | repeated_entries.keys()
            if primary_entries.get(name) != repeated_entries.get(name)
        ),
        "entriesInFirstApk": len(primary_entries),
    }
    write_json(output / "build-comparison.json", comparison)

    app_ref = f"andhub:unsigned-android-x86_64:{primary_sha}"
    components, dependencies, dart_count = dependency_graph(first, flutter_version, app_ref)
    with ZipFile(primary) as package:
        embedded = package.read("assets/flutter_assets/NOTICES.Z")
        (output / "flutter-embedded-notices.txt").write_bytes(gzip.decompress(embedded))
    roots = read_json(first / ".dart_tool/package_graph.json")
    root, = roots["roots"]
    app_version = next(item["version"] for item in roots["packages"] if item["name"] == root)
    write_json(output / "andhub-android-x86_64.cdx.json", {
        "bomFormat": "CycloneDX", "specVersion": "1.6", "version": 1,
        "metadata": {
            "component": {
                "type": "application", "bom-ref": app_ref, "name": "AndHub SMS", "version": app_version,
                "hashes": [{"alg": "SHA-256", "content": primary_sha}],
            },
            "properties": [
                {"name": "andhub:release:scope", "value": "Resolved Android and Flutter release runtime; pre-link inventory"},
                {"name": "andhub:release:source-manifest-sha256", "value": fingerprint},
            ],
        },
        "components": components,
        "dependencies": dependencies,
        "compositions": [{"aggregate": "incomplete", "assemblies": [app_ref]}],
    })
    print(f"P9_UNSIGNED_COMPARISON identical={comparison['byteIdentical']} entries={len(primary_entries)}")
    print(f"P9_RUNTIME_INVENTORY components={len(components)} dart={dart_count} notices_extracted")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--first", type=Path, required=True)
    parser.add_argument("--second", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--flutter-version", required=True)
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    record(args.first, args.second, args.output, args.flutter_version)


if __name__ == "__main__":
    main()
