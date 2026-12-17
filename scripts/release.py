"""Plan and stage a Sentinel release without credentials or network access."""

import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import xml.etree.ElementTree as ET
from zipfile import ZipFile


def export(name, value):
    line = f"{name}<<EOF\n{value}\nEOF" if "\n" in value else f"{name}={value}"
    print(line)
    if "GITHUB_ENV" in os.environ:
        with open(os.environ["GITHUB_ENV"], "a", encoding="utf-8") as env:
            print(line, file=env)


def plan(tag):
    number = r"(?:0|[1-9][0-9]*)"
    match = re.fullmatch(rf"v({number}\.{number}\.{number})(-rc\.[1-9][0-9]*)?", tag)
    if not match:
        raise SystemExit("Expected vX.Y.Z or vX.Y.Z-rc.N")
    properties = Path("gradle.properties").read_text(encoding="utf-8").splitlines()
    if f"sentinelVersion={match[1]}-SNAPSHOT" not in properties:
        raise SystemExit("Tag does not match the development version in gradle.properties")
    rc = bool(match[2])
    export("VERSION", tag[1:])
    export("CHANNEL", "beta" if rc else "release")
    export("PRERELEASE", "true" if rc else "false")


def check_databases():
    report = Path("sentinel-storage/build/test-results/test/TEST-dev.roxandi.sentinel.storage.StorageTest.xml")
    if not report.is_file():
        raise SystemExit(f"Storage tests must run before staging: missing {report}")
    cases = ET.parse(report).findall("testcase")
    for db in ("MARIADB", "POSTGRESQL"):
        runs = [case for case in cases if db in case.attrib["name"]]
        if not runs or any(case.find(tag) is not None for case in runs for tag in ("skipped", "failure", "error")):
            raise SystemExit(f"Missing, skipped or failed container tests for {db}")


def verify(jar, platform, version):
    with ZipFile(jar) as archive:
        manifest = archive.read("META-INF/MANIFEST.MF").decode().splitlines()
        if f"Implementation-Version: {version}" not in manifest:
            raise SystemExit(f"Wrong manifest version: {jar}")
        if platform == "Paper":
            if f"version: {version}" not in archive.read("plugin.yml").decode().splitlines():
                raise SystemExit("Wrong plugin.yml version")
            return
        if platform == "Velocity":
            descriptor = json.loads(archive.read("velocity-plugin.json"))
            if descriptor["version"] != version:
                raise SystemExit("Wrong velocity-plugin.json version")
            main, annotation = descriptor["main"], "com.velocitypowered.api.plugin.Plugin"
        else:
            main, annotation = "dev.roxandi.sentinel.totp.TotpAddon", "dev.roxandi.sentinel.api.addon.AddonInfo"
    output = subprocess.check_output(["javap", "-v", "-classpath", str(jar), main], encoding="utf-8", errors="replace")
    metadata = output.partition(f"{annotation}(")[2].partition("\n    )")[0]
    if f'version="{version}"' not in metadata:
        raise SystemExit(f"Wrong @{annotation} version: {jar}")


def verified_versions(platform):
    versions = set()
    for row in json.loads(os.getenv("LOGIN_TESTS") or "[]"):
        if row["platform"] != platform or row["sha"] != os.getenv("GITHUB_SHA") or row["status"] != "login-tested":
            continue
        if not all(row[key].strip() for key in ("server", "jdk", "evidence")):
            raise SystemExit("Incomplete login evidence")
        if not re.fullmatch(r"[0-9]+(?:\.[0-9]+){1,2}", row["client"]):
            raise SystemExit("Expected an exact Minecraft client version")
        versions.add(row["client"])
    return sorted(versions)


def stage(version):
    check_databases()
    dest = Path("build/release")
    if dest.exists():
        shutil.rmtree(dest)
    dest.mkdir(parents=True)
    sums = ""
    for platform, module in (("Paper", "paper"), ("Velocity", "velocity"), ("TOTP", "addon-totp")):
        name = f"Sentinel-{platform}-{version}.jar"
        jar = dest / name
        shutil.copyfile(Path(f"sentinel-{module}/build/libs") / name, jar)
        verify(jar, platform, version)
        with jar.open("rb") as stream:
            sums += f"{hashlib.file_digest(stream, 'sha256').hexdigest()}  {name}\n"
        if platform != "TOTP":
            versions = verified_versions(platform)
            export(f"{platform.upper()}_VERSIONS", "\n".join(versions))
    (dest / "SHA256SUMS.txt").write_text(sums, encoding="utf-8", newline="\n")
    log = Path("CHANGELOG.md").read_text(encoding="utf-8")
    section = f"## [{version}]"
    if section not in log:
        section = "## [Unreleased]"
    notes = log.split(section, 1)[1].partition("\n")[2].split("\n## ", 1)[0].strip()
    Path("build/notes.md").write_text(f"{notes}\n\n### SHA-256\n\n```\n{sums}```\n", encoding="utf-8")


if __name__ == "__main__":
    command, value = sys.argv[1:]
    {"plan": plan, "stage": stage}[command](value)
