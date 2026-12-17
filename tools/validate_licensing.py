#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (c) 2026 New Frontiers contributors
"""Validate New Frontiers licensing files, metadata and distributable JAR rules.

Development mode checks repository policy/header/metadata consistency and fails on
genuine errors. Release mode additionally inspects the built mod JAR and treats
warnings as release-blocking. Unknown external-license material is never waived.
"""
import argparse
import hashlib
import re
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ERRORS = []
WARNINGS = []
NOTES = []

OFFICIAL = {
    "LICENSES/GPL-3.0-or-later.txt": (
        "3972dc9744f6499f0f9b2dbf76696f2ae7ad8af9b23dde66d6af86c9dfb36986",
        ["GNU GENERAL PUBLIC LICENSE", "Version 3, 29 June 2007"],
    ),
    "LICENSES/CC-BY-SA-4.0.txt": (
        "28a9529c7d0bb4dc51f4bf5c116a3d16ef247a052f7591466768ddf563fd1cf5",
        ["Attribution-ShareAlike 4.0 International", "Creative Commons"],
    ),
    "LICENSES/Apache-2.0.txt": (
        "cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30",
        ["Apache License", "Version 2.0"],
    ),
}

REQUIRED_FILES = [
    "LICENSE", "LICENSE-ASSETS", "NOTICE", "THIRD_PARTY_NOTICES.md",
    "LICENSES/GPL-3.0-or-later.txt", "LICENSES/CC-BY-SA-4.0.txt",
    "LICENSES/Apache-2.0.txt", "LICENSES/MIT.txt", "TEMPLATE_LICENSE.txt",
    "REUSE.toml", "docs/LICENSING_AND_PROVENANCE.md",
    "docs/licensing/ASSET_ATTRIBUTION.md", "docs/audits/LICENSE_MIGRATION_AUDIT.md",
]

JAR_REQUIRED = {
    "LICENSE", "LICENSE-ASSETS", "NOTICE", "THIRD_PARTY_NOTICES.md",
    "TEMPLATE_LICENSE.txt", "ASSET_ATTRIBUTION.md",
    "LICENSES/GPL-3.0-or-later.txt", "LICENSES/CC-BY-SA-4.0.txt",
    "LICENSES/Apache-2.0.txt", "LICENSES/MIT.txt",
}


def err(message):
    ERRORS.append(message)


def warn(message):
    WARNINGS.append(message)


def read(path):
    try:
        return (ROOT / path).read_text(encoding="utf-8", errors="replace")
    except OSError:
        return ""


def norm(text):
    return text.replace("\r\n", "\n").replace("\r", "\n")


def require_text(path, needles, label=None):
    text = read(path)
    if not text:
        err(f"required file missing or empty: {path}")
        return ""
    for needle in needles:
        if needle not in text:
            err(f"{label or path} missing required marker: {needle!r}")
    return text


def check_required_files():
    for path in REQUIRED_FILES:
        if not (ROOT / path).is_file():
            err(f"required licensing file missing: {path}")
        elif (ROOT / path).stat().st_size == 0:
            err(f"required licensing file is empty: {path}")


def check_official_texts():
    for path, (sha, markers) in OFFICIAL.items():
        p = ROOT / path
        if not p.is_file():
            continue
        data = p.read_bytes()
        actual = hashlib.sha256(data).hexdigest()
        if actual != sha:
            err(f"official license text hash mismatch for {path}: {actual} != {sha}")
        text = norm(data.decode("utf-8", errors="replace"))
        for marker in markers:
            if marker not in text:
                err(f"official license text {path} missing marker {marker!r}")
    gpl = norm(read("LICENSES/GPL-3.0-or-later.txt")).strip()
    cc = norm(read("LICENSES/CC-BY-SA-4.0.txt")).strip()
    root_license = norm(read("LICENSE"))
    assets_license = norm(read("LICENSE-ASSETS"))
    for marker in ["GPL-3.0-or-later", "Copyright (c) 2026 New Frontiers contributors",
                   "GNU GENERAL PUBLIC LICENSE", "Version 3, 29 June 2007"]:
        if marker not in root_license:
            err(f"LICENSE missing required marker {marker!r}")
    if gpl and gpl not in root_license:
        err("LICENSE does not contain the complete verbatim GPL-3.0 text")
    if "MIT License" in root_license:
        err("LICENSE still contains an MIT License statement")
    for marker in ["CC-BY-SA-4.0", "Attribution-ShareAlike 4.0 International",
                   "does NOT apply to Java source code", "ShareAlike",
                   "Copyright (c) 2026 New Frontiers contributors"]:
        if marker not in assets_license:
            err(f"LICENSE-ASSETS missing required marker {marker!r}")
    if cc and cc not in assets_license:
        err("LICENSE-ASSETS does not contain the complete verbatim CC-BY-SA-4.0 legal code")
    if "MIT License" in assets_license:
        err("LICENSE-ASSETS must not claim MIT licensing")


def check_policy_metadata():
    props = read("gradle.properties")
    if "mod_license=GPL-3.0-or-later" not in props:
        err("gradle.properties must declare mod_license=GPL-3.0-or-later")
    if "mod_license=MIT" in props:
        err("gradle.properties still declares mod_license=MIT")
    template = read("src/main/templates/META-INF/neoforge.mods.toml")
    if 'license="${mod_license}"' not in template:
        err("mods.toml template must expand license from mod_license")
    if 'license="MIT"' in template:
        err("mods.toml template still hardcodes license MIT")
    require_text("REUSE.toml", ["version = 1", "GPL-3.0-or-later", "CC-BY-SA-4.0",
                                "Apache-2.0", "TEMPLATE_LICENSE.txt"])
    notice = require_text("NOTICE", ["GPL-3.0-or-later", "CC-BY-SA-4.0",
                                     "THIRD_PARTY_NOTICES.md", "not relicensed"])
    notices = require_text("THIRD_PARTY_NOTICES.md", [
        "Minecraft", "NeoForge", "Create", "Kotlin for Forge", "Superb Warfare",
        "Gradle", "JUnit", "NeoForged", "Bread Farm", "Millénaire", "UNKNOWN",
        "not relicensed", "GPL-3.0-or-later", "CC-BY-SA-4.0"])
    attribution = require_text("docs/licensing/ASSET_ATTRIBUTION.md", [
        "CC-BY-SA-4.0", "GPL-3.0-or-later", "Bread Farm", "Bloxelizer",
        "Planet Minecraft", "PhantomMarket", "Millénaire", "UNKNOWN",
        "Public build inclusion", "New Frontiers contributors"])
    audit = require_text("docs/audits/LICENSE_MIGRATION_AUDIT.md", [
        "Previous licensing state", "New intended licensing state",
        "Third-party materials", "Required actions", "Unresolved blockers"])
    active_policy = require_text("docs/LICENSING_AND_PROVENANCE.md", [
        "GPL-3.0-or-later", "CC-BY-SA-4.0", "Private modifications that are not distributed",
        "Commercial redistribution", "does **not** endorse", "retain their own terms",
        "unclear redistribution permissions must not be included"])
    readme = require_text("README.md", [
        "GPL-3.0-or-later", "CC-BY-SA-4.0", "commercial redistribution is permitted",
        "Private modifications that are not distributed", "does not endorse",
        "Third-party", "Unresolved-redistribution materials are excluded",
        "THIRD_PARTY_NOTICES.md", "docs/licensing/ASSET_ATTRIBUTION.md"])
    for label, text in [("README.md", readme), ("docs/LICENSING_AND_PROVENANCE.md", active_policy)]:
        for forbidden in ["SPDX: MIT", "mod_license=MIT", "licensed under the **MIT License**"]:
            if forbidden in text:
                err(f"{label} contains contradictory active MIT policy text: {forbidden!r}")
    # Historical MIT references must be clearly marked historical/superseded.
    for path in sorted(ROOT.glob("docs/**/*.md")):
        rel = path.relative_to(ROOT).as_posix()
        if rel in {"docs/audits/LICENSE_MIGRATION_AUDIT.md", "docs/reports/LICENSE_MIGRATION_REPORT.md"}:
            continue
        text = path.read_text(encoding="utf-8", errors="replace")
        if re.search(r"MIT License|SPDX: MIT|mod_license=MIT", text, re.I):
            lowered = text.lower()
            if "historical" not in lowered and "superseded" not in lowered and "third-party" not in lowered and "create" not in lowered:
                warn(f"MIT mention in {rel} is not marked historical/superseded or third-party")
    if not notices or not attribution or not notice or not audit:
        return
    # Build script must wire license files into resources and expose validation tasks.
    build = read("build.gradle")
    for marker in ["LICENSE-ASSETS", "THIRD_PARTY_NOTICES.md", "LICENSES",
                   "validateLicensing", "validateReleaseLicensing", "ASSET_ATTRIBUTION.md"]:
        if marker not in build:
            err(f"build.gradle missing packaging/validation wiring marker: {marker}")


def check_source_headers():
    files = []
    for base in ["src/main/java", "src/test/java", "tools"]:
        files.extend(sorted((ROOT / base).rglob("*.java")))
        files.extend(sorted((ROOT / base).rglob("*.py")))
    files.extend(ROOT / p for p in ["build.gradle", "settings.gradle", "gradle.properties"])
    missing = []
    wrong = []
    for path in files:
        if not path.is_file():
            continue
        rel = path.relative_to(ROOT).as_posix()
        if rel == "tools/validate_licensing.py" or rel in {
            "build.gradle", "settings.gradle", "gradle.properties"
        } or path.suffix in {".java", ".py"}:
            text = path.read_text(encoding="utf-8", errors="replace")
            head = text[:1200]
            if "SPDX-License-Identifier: GPL-3.0-or-later" not in head:
                missing.append(rel)
            if "Copyright (c) 2026 New Frontiers contributors" not in head:
                missing.append(rel + " (copyright)")
            if re.search(r"SPDX-License-Identifier:\s*(MIT|CC-BY-SA-4\.0)", head):
                wrong.append(rel)
    for item in sorted(set(missing)):
        err(f"covered source file missing GPL-3.0-or-later SPDX/copyright header: {item}")
    for item in sorted(set(wrong)):
        err(f"source file has wrong SPDX identifier: {item}")
    NOTES.append(f"checked SPDX headers on {len(files)} source/config files")


def tracked_files():
    try:
        import subprocess
        out = subprocess.check_output(["git", "ls-files"], cwd=ROOT, text=True)
        return out.splitlines()
    except Exception:
        return []


def check_assets():
    reuse = read("REUSE.toml")
    files = tracked_files()
    resources = [f for f in files if f.startswith("src/main/resources/")]
    if not resources:
        resources = [p.relative_to(ROOT).as_posix() for p in (ROOT / "src/main/resources").rglob("*") if p.is_file()]
    allowed_nbt = {
        "src/main/resources/data/newfrontiers/structure/empty.nbt",
        "src/main/resources/data/newfrontiers/structure/gametest_large_empty.nbt",
        "src/main/resources/data/newfrontiers/structure/railway_curve_large.nbt",
        "src/main/resources/data/newfrontiers/structure/railway_platform.nbt",
    }
    functional_prefixes = ("src/main/resources/data/newfrontiers/armory/",
                           "src/main/resources/data/newfrontiers/bridges/",
                           "src/main/resources/data/newfrontiers/blocs/",
                           "src/main/resources/data/newfrontiers/cultures/",
                           "src/main/resources/data/newfrontiers/diplomacy/",
                           "src/main/resources/data/newfrontiers/infrastructure/",
                           "src/main/resources/data/newfrontiers/market/",
                           "src/main/resources/data/newfrontiers/production/",
                           "src/main/resources/data/newfrontiers/railway/")
    for rel in resources:
        suffix = Path(rel).suffix.lower()
        if rel.startswith("src/main/resources/data/newfrontiers/buildings/") and suffix == ".json":
            text = read(rel)
            low = text.lower()
            if '"source_license"' in low and (
                '"source_license": "mit' in low
                or "not verified" in low
                or "external local asset" in low
            ):
                err(f"building asset has stale MIT or unverified external source_license: {rel}")
            continue
        if rel.startswith("src/main/resources/data/newfrontiers/structure/") and suffix == ".nbt":
            if rel not in allowed_nbt:
                err(f"unclassified/unknown structure NBT asset: {rel} (add attribution/license metadata)")
            else:
                if Path(rel).name not in read("docs/licensing/ASSET_ATTRIBUTION.md"):
                    err(f"original NBT template missing from ASSET_ATTRIBUTION.md: {rel}")
            continue
        if any(rel.startswith(pref) for pref in functional_prefixes) and suffix == ".json":
            continue
        if rel.startswith("src/main/resources/data/newfrontiers/"):
            err(f"unclassified resource asset: {rel}")
            continue
        # Future artwork/binary assets must be explicitly classified in REUSE.toml.
        top = "/".join(rel.split("/")[:4])
        if top not in reuse and rel not in reuse:
            err(f"unclassified resource file (add REUSE.toml annotation/attribution): {rel}")
    forbidden = ["bread_farm", "external_schematics", ".litematic", ".schem", ".bbmodel"]
    for rel in files:
        low = rel.lower()
        for token in forbidden:
            if token in low:
                err(f"restricted/unresolved external asset path tracked: {rel}")
    for rel in resources:
        low = rel.lower()
        for token in forbidden:
            if token in low:
                err(f"restricted/unresolved external asset path in resources: {rel}")
    NOTES.append(f"checked {len(resources)} resource files for classification/restricted assets")


def check_jar(jar_path):
    p = Path(jar_path)
    if not p.is_absolute():
        p = ROOT / p
    if not p.is_file():
        err(f"distributable JAR not found: {jar_path}")
        return
    with zipfile.ZipFile(p) as z:
        names = set(z.namelist())
        for required in sorted(JAR_REQUIRED):
            if required not in names:
                err(f"JAR missing required license/notice entry: {required}")
        for name in sorted(names):
            low = name.lower()
            if any(tok in low for tok in ["bread_farm", "external_schematics", ".litematic", ".schem", ".bbmodel"]):
                err(f"JAR contains restricted/foreign asset entry: {name}")
            if name.endswith(".java") or name.startswith("docs/evidence/") or name.startswith("run/"):
                err(f"JAR contains source/evidence/local-only entry: {name}")
            if name.endswith(".jar"):
                err(f"JAR bundles a nested third-party jar: {name}")
            if name.endswith(".class") and not name.startswith("com/newfrontiers/"):
                err(f"JAR contains class outside project namespace: {name}")
            if name.endswith(".nbt") and not name.startswith("data/newfrontiers/structure/"):
                err(f"JAR contains unclassified NBT asset: {name}")
        for required in ["LICENSE", "LICENSE-ASSETS", "ASSET_ATTRIBUTION.md", "THIRD_PARTY_NOTICES.md"]:
            if required in names:
                text = z.read(required).decode("utf-8", errors="replace")
                if required == "LICENSE":
                    for marker in ["GNU GENERAL PUBLIC LICENSE", "GPL-3.0-or-later"]:
                        if marker not in text:
                            err(f"packaged LICENSE missing marker {marker!r}")
                    if "LICENSES/GPL-3.0-or-later.txt" in names:
                        gpl_text = norm(z.read("LICENSES/GPL-3.0-or-later.txt").decode("utf-8", errors="replace")).strip()
                        if gpl_text not in norm(text):
                            err("packaged LICENSE does not contain complete official GPL-3.0 text")
                if required == "LICENSE-ASSETS":
                    for marker in ["Attribution-ShareAlike 4.0 International", "CC-BY-SA-4.0"]:
                        if marker not in text:
                            err(f"packaged LICENSE-ASSETS missing marker {marker!r}")
                    if "LICENSES/CC-BY-SA-4.0.txt" in names:
                        cc_text = norm(z.read("LICENSES/CC-BY-SA-4.0.txt").decode("utf-8", errors="replace")).strip()
                        if cc_text not in norm(text):
                            err("packaged LICENSE-ASSETS does not contain complete official CC-BY-SA-4.0 legal code")
                if required == "ASSET_ATTRIBUTION.md" and "Bread Farm" not in text:
                    err("packaged ASSET_ATTRIBUTION.md missing quarantine inventory")
                if required == "THIRD_PARTY_NOTICES.md" and "Superb Warfare" not in text:
                    err("packaged THIRD_PARTY_NOTICES.md missing third-party notices")
        if "META-INF/neoforge.mods.toml" not in names:
            err("JAR missing META-INF/neoforge.mods.toml")
        else:
            meta = z.read("META-INF/neoforge.mods.toml").decode("utf-8", errors="replace")
            if 'license="GPL-3.0-or-later"' not in meta:
                err("packaged mods.toml does not declare license=\"GPL-3.0-or-later\"")
            if 'license="MIT"' in meta:
                err("packaged mods.toml still declares MIT")
        for lic in ["LICENSES/GPL-3.0-or-later.txt", "LICENSES/CC-BY-SA-4.0.txt"]:
            if lic in names:
                if hashlib.sha256(z.read(lic)).hexdigest() != OFFICIAL[lic][0]:
                    err(f"packaged official license text differs from authoritative source: {lic}")
        NOTES.append(f"inspected JAR {p} ({p.stat().st_size} bytes, {len(names)} entries)")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--mode", choices=["dev", "release"], default="dev")
    parser.add_argument("--jar", default="")
    args = parser.parse_args()
    check_required_files()
    check_official_texts()
    check_policy_metadata()
    check_source_headers()
    check_assets()
    if args.mode == "release":
        report = ROOT / "docs/reports/LICENSE_MIGRATION_REPORT.md"
        if not report.is_file():
            err("release validation requires docs/reports/LICENSE_MIGRATION_REPORT.md")
        if not args.jar:
            err("release validation requires --jar path")
        else:
            check_jar(args.jar)
    elif not (ROOT / "docs/reports/LICENSE_MIGRATION_REPORT.md").is_file():
        warn("final migration report docs/reports/LICENSE_MIGRATION_REPORT.md not present yet")
    if args.mode == "release" and WARNINGS:
        for warning in WARNINGS:
            err(f"release-blocking warning: {warning}")
    print(f"License validation mode={args.mode}: errors={len(ERRORS)} warnings={len(WARNINGS)}")
    for note in NOTES:
        print(f"  note: {note}")
    for warning in WARNINGS:
        print(f"  WARNING: {warning}")
    for error in ERRORS:
        print(f"  ERROR: {error}", file=sys.stderr)
    return 1 if ERRORS else 0


if __name__ == "__main__":
    sys.exit(main())
