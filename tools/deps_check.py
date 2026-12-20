#!/usr/bin/env python3
"""Inventory of the third-party jars bundled in WEB-INF/lib, and the advisories published against them on OSV
(https://osv.dev, the public vulnerability database). Standard library only.

    python3 -I tools/deps_check.py                 inventory + OSV; exit 1 on an advisory not accepted in tools/DEPS-KNOWN.txt
    python3 -I tools/deps_check.py --offline       inventory only (no network)
    python3 -I tools/deps_check.py --require-osv   fail when OSV cannot be reached (use for a release)

Only Maven coordinates and versions are sent to OSV. tools/DEPS-KNOWN.txt lists advisories reviewed and accepted, one per
line: "<advisory id> <groupId:artifactId> <reason>"; an accepted advisory is still printed.
"""
import json
import re
import sys
import urllib.error
import urllib.request
import zipfile
from pathlib import Path

OSV = "https://api.osv.dev/v1/querybatch"
MODULE = Path(__file__).resolve().parent.parent
LIB = MODULE / "src" / "main" / "webapp" / "WEB-INF" / "lib"
KNOWN = MODULE / "tools" / "DEPS-KNOWN.txt"
# jars without pom.properties: their Maven group
GROUPS = {"SparseBitSet": "com.zaxxer", "curvesapi": "com.github.virtuald", "poi": "org.apache.poi", "poi-ooxml": "org.apache.poi",
          "poi-ooxml-lite": "org.apache.poi", "xmlbeans": "org.apache.xmlbeans"}


def coordinates(jar):
    """(group, artifact, version) from META-INF/maven/**/pom.properties, else from the file name."""
    with zipfile.ZipFile(jar) as z:
        for name in z.namelist():
            if name.startswith("META-INF/maven/") and name.endswith("/pom.properties"):
                props = {}
                for line in z.read(name).decode("utf-8", "replace").splitlines():
                    if "=" in line and not line.startswith("#"):
                        k, v = line.split("=", 1)
                        props[k.strip()] = v.strip()
                if {"groupId", "artifactId", "version"} <= set(props):
                    return props["groupId"], props["artifactId"], props["version"]
    m = re.match(r"^(.*?)-(\d[\w.\-]*)$", jar.stem)
    artifact, version = (m.group(1), m.group(2)) if m else (jar.stem, "?")
    return GROUPS.get(artifact), artifact, version


def known():
    out = {}
    if KNOWN.exists():
        for line in KNOWN.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if line and not line.startswith("#"):
                parts = line.split(None, 2)
                if len(parts) >= 2:
                    out[(parts[0], parts[1])] = parts[2] if len(parts) > 2 else ""
    return out


def osv(packages):
    queries = [{"package": {"name": f"{g}:{a}", "ecosystem": "Maven"}, "version": v} for g, a, v in packages]
    request = urllib.request.Request(OSV, data=json.dumps({"queries": queries}).encode("utf-8"),
                                     headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(request, timeout=30) as response:
        return json.load(response)["results"]


def main(args):
    jars = sorted(LIB.glob("*.jar"))
    if not jars:
        print(f"no jar in {LIB}: run ./build.sh first")
        return 1
    rows = [(jar.name,) + coordinates(jar) for jar in jars]
    print(f"{len(rows)} bundled jar(s):")
    for name, g, a, v in rows:
        print(f"  {name:40} {g or '?'}:{a} {v}")
    if "--offline" in args:
        return 0
    packages = [(g, a, v) for _, g, a, v in rows if g]
    try:
        results = osv(packages)
    except (urllib.error.URLError, OSError, ValueError) as ex:
        print(f"\nOSV could not be reached ({ex}): advisories not checked.")
        return 1 if "--require-osv" in args else 0
    accepted = known()
    failing = 0
    print("\nAdvisories (OSV):")
    for (g, a, v), result in zip(packages, results):
        for vuln in result.get("vulns", []):
            key = (vuln["id"], f"{g}:{a}")
            note = accepted.get(key)
            if note is None:
                failing += 1
            print(f"  {'accepted' if note is not None else 'OPEN    '} {vuln['id']:24} {g}:{a} {v}" + (f"  ({note})" if note else ""))
    if not any(r.get("vulns") for r in results):
        print("  none")
    return 1 if failing else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
