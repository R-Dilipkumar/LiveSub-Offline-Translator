"""Builds a release: the full APK, small patches from older releases, and update.json.

    python scripts/release.py                 needs `pip install bsdiff4` and the GitHub CLI
    python scripts/release.py --old a.apk     patches from these files instead of the last releases

Everything lands in build/release/. Nothing is published: the command for that is printed.
Only releases with an update.json contain the updater, so only those get a patch.
"""
import argparse
import hashlib
import json
import os
import re
import subprocess
import sys
import zipfile
from pathlib import Path

import bsdiff4

REPO = "R-Dilipkumar/LiveSub-Offline-Translator"
PACKAGE = "io.github.rdilipkumar.livesub"
# Every release so far has this key; Android refuses an update signed with another one
CERTIFICATE_SHA256 = "ed5597e6"
RELEASES_WITH_PATCH = 5
BIG_PATCH_BYTES = 5_000_000

ROOT = Path(__file__).resolve().parent.parent
WHATS_NEW = ROOT / "scripts" / "whats-new.txt"
OUT = ROOT / "build" / "release"
APK = ROOT / "app" / "build" / "outputs" / "apk" / "github" / "release" / "app-github-release.apk"


def run(*command, **options):
    return subprocess.run([str(c) for c in command], cwd=ROOT, check=True, text=True, encoding="utf-8", **options)


def output(*command):
    return run(*command, stdout=subprocess.PIPE).stdout


def stop(reason):
    sys.exit(f"STOPPED: {reason}")


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def mb(size):
    return f"{size / 1e6:.1f} MB" if size >= 1e6 else f"{size / 1e3:.0f} KB"


def build_tool(name):
    sdk = os.environ.get("ANDROID_HOME")
    if not sdk:
        properties = (ROOT / "local.properties").read_text(encoding="utf-8")
        sdk = re.search(r"^sdk\.dir=(.+)$", properties, re.M).group(1).replace("\\:", ":").replace("\\\\", "/")
    version = re.search(r'buildToolsVersion = "(.+?)"', (ROOT / "app" / "build.gradle.kts").read_text(encoding="utf-8")).group(1)
    folder = Path(sdk) / "build-tools" / version
    return next(p for p in (folder / name, folder / f"{name}.exe", folder / f"{name}.bat") if p.exists())


def check(apk):
    """Package, version and key of [apk]; stops if it isn't a LiveSub release."""
    badging = output(build_tool("aapt2"), "dump", "badging", apk)
    package, code, name = re.search(r"package: name='(.+?)' versionCode='(\d+)' versionName='(.+?)'", badging).groups()
    if package != PACKAGE:
        stop(f"{apk.name} is {package}, not {PACKAGE}")
    if "application-debuggable" in badging:
        stop(f"{apk.name} is a debug build")
    certificates = output(build_tool("apksigner"), "verify", "--print-certs", apk)
    if not re.search(rf"SHA-256 digest: {CERTIFICATE_SHA256}", certificates):
        stop(f"{apk.name} is signed with another key:\n{certificates}")
    return int(code), name


def whats_new(version):
    """The changes for the app's update box; stops if they were not written for [version]."""
    lines = [line.strip() for line in WHATS_NEW.read_text(encoding="utf-8").splitlines()]
    lines = [line for line in lines if line and not line.startswith("#")]
    if not lines or lines[0] != version:
        stop(f"{WHATS_NEW.name} is for {lines[0] if lines else 'nothing'}, not for {version}")
    if len(lines) == 1:
        stop(f"{WHATS_NEW.name} names no changes")
    return [{"text": line.removeprefix("! "), "major": line.startswith("! ")} for line in lines[1:]]


def build():
    # The commit is stored in the APK, so a release must come from committed code
    if output("git", "status", "--porcelain"):
        stop("there are uncommitted changes")
    run(ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew"), ":app:clean", ":app:assembleGithubRelease", "--console=plain")
    commit = output("git", "rev-parse", "HEAD").strip()
    with zipfile.ZipFile(APK) as apk:
        if commit not in apk.read("META-INF/version-control-info.textproto").decode():
            stop("the APK was not built from the current commit")
    return commit


def last_releases(version):
    """APKs of the newest releases that contain the updater."""
    releases = json.loads(output("gh", "api", f"repos/{REPO}/releases?per_page=30"))
    old = []
    for release in releases:
        name = release["tag_name"].removeprefix("v")
        assets = {asset["name"]: asset for asset in release["assets"]}
        apk = assets.get(f"LiveSub-v{name}.apk")
        if release["draft"] or name == version or "update.json" not in assets or not apk:
            continue
        file = OUT / "old" / apk["name"]
        if not file.exists() or file.stat().st_size != apk["size"]:
            run("gh", "release", "download", release["tag_name"], "-R", REPO, "-p", apk["name"], "-D", file.parent, "--clobber")
        if apk.get("digest") not in (None, "sha256:" + sha256(file.read_bytes())):
            stop(f"{file.name} is not the published file")
        old.append(file)
        if len(old) == RELEASES_WITH_PATCH:
            break
    return old


def changed_files(old, new):
    """Files in the APK that differ, biggest first: what made a patch big."""
    with zipfile.ZipFile(old) as a, zipfile.ZipFile(new) as b:
        before = {i.filename: i.CRC for i in a.infolist()}
        changed = [i for i in b.infolist() if before.get(i.filename) != i.CRC]
    return sorted(changed, key=lambda i: -i.compress_size)


def make_patch(old, new, version):
    old_code, old_version = check(old)
    old_bytes, new_bytes = old.read_bytes(), new.read_bytes()
    patch = bsdiff4.diff(old_bytes, new_bytes)
    if bsdiff4.patch(old_bytes, patch) != new_bytes:
        stop(f"the patch from {old_version} doesn't rebuild the APK")
    file = OUT / f"LiveSub-v{old_version}-to-v{version}.patch"
    file.write_bytes(patch)
    print(f"patch from {old_version}: {mb(len(patch))}")
    if len(patch) > BIG_PATCH_BYTES:
        print(f"  WARNING: over {mb(BIG_PATCH_BYTES)}. The biggest changed files:")
        for item in changed_files(old, new)[:10]:
            print(f"    {mb(item.compress_size):>8}  {item.filename}")
    return {"fromVersionCode": old_code, "fromSha256": sha256(old_bytes), "file": file.name, "size": len(patch), "sha256": sha256(patch)}


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--old", type=Path, nargs="*", help="older APKs to make patches from")
    options = parser.parse_args()

    commit = build()
    code, version = check(APK)
    changes = whats_new(version)
    OUT.mkdir(parents=True, exist_ok=True)
    for left_over in [*OUT.glob("*.patch"), *OUT.glob("*.apk"), *OUT.glob("update.json")]:
        left_over.unlink()
    # Older versions open exactly this address
    apk = OUT / f"LiveSub-v{version}.apk"
    data = APK.read_bytes()
    apk.write_bytes(data)
    print(f"LiveSub {version} (code {code}) from {commit[:7]}: {mb(len(data))}")

    old = last_releases(version) if options.old is None else options.old
    patches = [make_patch(file, apk, version) for file in old]
    if any(p["fromVersionCode"] >= code for p in patches):
        stop(f"versionCode {code} is not higher than before")
    if not patches:
        print("no older release has the updater yet: no patches")
    release = {
        "version": version, "versionCode": code,
        "apk": {"file": apk.name, "size": len(data), "sha256": sha256(data)},
        "patches": patches,
        "changes": changes,
    }
    (OUT / "update.json").write_text(json.dumps(release, indent=2, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")

    files = " ".join(f"build/release/{name}" for name in [apk.name, "update.json", *(p["file"] for p in patches)])
    print(f"\nTo publish:\ngh release create v{version} {files} --target {commit} --latest --notes-file <file>")


main()
