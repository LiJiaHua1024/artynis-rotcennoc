"""Target gate: the files the adapter is judged against are exactly the public-group mods it names.

Modrinth sources are checked against the Modrinth API (project, version, url, sha512) before download.
Fixture sources are the judge's own test mods, built from the trusted checkout; they are accepted only by
self-tests and rehearsals.
"""

from __future__ import annotations

import hashlib
import json
import re
import shutil
import tomllib
import urllib.error
import urllib.request
import zipfile
from pathlib import Path

from compat_lib.common import FIXTURES_DIR, GateFailure, Infrastructure, ROOT, read_json, reserved_group
from judge_lib.common import git

API = "https://api.modrinth.com/v2"
USER_AGENT = "artynis-rotcennoc-compat-judge (github.com/LiJiaHua1024/artynis-rotcennoc)"
MAX_JAR_BYTES = 64 * 1024 * 1024
BUILT_IN = {"minecraft", "java", "forge", "fabricloader", "fabric", "fabric-api"}


def fail(message: str) -> None:
    raise GateFailure("target", [message])


def http_get(url: str, limit: int = MAX_JAR_BYTES) -> bytes:
    last = None
    for _ in range(3):
        try:
            request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
            with urllib.request.urlopen(request, timeout=60) as response:
                data = response.read(limit + 1)
            if len(data) > limit:
                fail(f"{url}: larger than {limit} bytes")
            return data
        except urllib.error.HTTPError as exc:
            if exc.code in (400, 404, 410):
                fail(f"{url}: HTTP {exc.code}")
            last = exc
        except (urllib.error.URLError, TimeoutError, ConnectionError) as exc:
            last = exc
    raise Infrastructure(f"{url}: {last}")


def version_info(version_id: str) -> dict:
    return json.loads(http_get(f"{API}/version/{version_id}", 4 * 1024 * 1024))


def _manifest_value(archive: zipfile.ZipFile, key: str) -> str | None:
    if "META-INF/MANIFEST.MF" not in archive.namelist():
        return None
    text = archive.read("META-INF/MANIFEST.MF").decode("utf-8", "replace")
    match = re.search(rf"^{key}:[ \t]*([^\r\n]*)", text, re.M)
    return match.group(1).strip() if match else None


def jar_metadata(path: Path, loader: str) -> dict:
    """{mods: {id: version}, depends: {ids}, classes: {internal names}} as the mod itself declares."""
    try:
        with zipfile.ZipFile(path) as archive:
            names = archive.namelist()
            classes = {n[:-6] for n in names if n.endswith(".class")}
            if loader == "fabric":
                if "fabric.mod.json" not in names:
                    fail(f"{path.name}: not a Fabric mod (no fabric.mod.json)")
                data = json.loads(archive.read("fabric.mod.json").decode("utf-8-sig", "replace"), strict=False)
                return {"mods": {str(data["id"]): str(data["version"])},
                        "depends": set(data.get("depends") or {}), "classes": classes}
            if "META-INF/mods.toml" not in names:
                fail(f"{path.name}: not a Forge mod (no META-INF/mods.toml)")
            toml = tomllib.loads(archive.read("META-INF/mods.toml").decode("utf-8-sig", "replace"))
            jar_version = _manifest_value(archive, "Implementation-Version")
            mods = {}
            for mod in toml.get("mods", []):
                version = str(mod.get("version", "1"))
                if version == "${file.jarVersion}":
                    version = jar_version or "0.0NONE"
                mods[str(mod.get("modId"))] = version
            depends = {str(d.get("modId")) for entries in (toml.get("dependencies") or {}).values()
                       for d in entries if isinstance(d, dict) and d.get("mandatory")}
            return {"mods": mods, "depends": depends, "classes": classes}
    except (zipfile.BadZipFile, KeyError, ValueError, tomllib.TOMLDecodeError) as exc:
        fail(f"{path.name}: unreadable mod metadata ({exc})")


def _fetch_modrinth(source: dict, loader: str, dest: Path, *, is_target: bool) -> set[str]:
    """Downloads one file after checking it. Returns the projects the version requires."""
    project = source["project_id"]
    if is_target and reserved_group(project):
        fail(f"project {project} is in the D22 reserved group; adapters for it wait until stage 6")
    info = version_info(source["version_id"])
    if info.get("project_id") != project:
        fail(f"version {source['version_id']} belongs to project {info.get('project_id')}, not {project}")
    matches = [f for f in info.get("files", [])
               if f.get("url") == source["url"] and f.get("hashes", {}).get("sha512") == source["sha512"]]
    if not matches:
        fail(f"url and sha512 are not a file of Modrinth version {source['version_id']}")
    if loader not in info.get("loaders", []) or "1.20.1" not in info.get("game_versions", []):
        fail(f"version {source['version_id']} is not published for {loader} on 1.20.1")
    data = http_get(source["url"])
    if hashlib.sha512(data).hexdigest() != source["sha512"]:
        fail(f"{source['url']}: downloaded bytes do not have the declared sha512")
    dest.write_bytes(data)
    return {d.get("project_id") for d in info.get("dependencies", []) if d.get("dependency_type") == "required"}


def _fetch_fixture(source: dict, loader: str, dest: Path, allow_fixtures: bool) -> None:
    from compat_lib.build import fixture_jar

    if not allow_fixtures:
        fail("fixture sources are only accepted by self-tests and rehearsals, not by pull requests into main")
    name = source["name"]
    if not (FIXTURES_DIR / name / "fixture.json").is_file():
        fail(f"no fixture named {name}")
    tree = git("rev-parse", f"HEAD:verifier/compat-fixtures/{name}", cwd=ROOT).stdout.strip()
    if tree != source["tree"]:
        fail(f"fixture {name}: tree hash {source['tree']} does not name its sources ({tree})")
    if read_json(FIXTURES_DIR / name / "fixture.json")["loader"] != loader:
        fail(f"fixture {name} is not a {loader} mod")
    shutil.copyfile(fixture_jar(name), dest)


def resolve(spec: dict, mods_dir: Path, *, allow_fixtures: bool) -> dict:
    """Downloads and verifies every target and dependency.

    Returns {loader, targets: [{mod_id, version, file}], deps: [file], classes: set}.
    """
    mods_dir.mkdir(parents=True, exist_ok=True)
    loader = spec["targets"][0]["loader"]
    entries = [("target", t) for t in spec["targets"]] + [("dependency", d) for d in spec.get("dependencies", [])]
    fetched = []
    for role, entry in entries:
        source = entry["source"]
        dest = mods_dir / f"{role}-{entry['mod_id']}.jar"
        required: set[str] = set()
        if source["type"] == "fixture":
            _fetch_fixture(source, loader, dest, allow_fixtures)
        else:
            required = _fetch_modrinth(source, loader, dest, is_target=role == "target")
        meta = jar_metadata(dest, loader)
        declared = meta["mods"].get(entry["mod_id"])
        if declared is None:
            fail(f"{dest.name}: the file is {sorted(meta['mods'])}, not {entry['mod_id']}")
        if declared != entry["version"]:
            fail(f"{entry['mod_id']}: the file declares version {declared}, the spec says {entry['version']}")
        fetched.append({"role": role, "entry": entry, "file": dest.name, "meta": meta, "requires": required,
                        "project": source.get("project_id")})
    check_dependencies(fetched)
    targets = [f for f in fetched if f["role"] == "target"]
    return {
        "loader": loader,
        "targets": [{"mod_id": f["entry"]["mod_id"], "version": f["entry"]["version"], "file": f["file"]}
                    for f in targets],
        "deps": [f["file"] for f in fetched if f["role"] == "dependency"],
        "classes": set().union(*(f["meta"]["classes"] for f in targets)),
    }


def check_dependencies(fetched: list[dict]) -> None:
    """Only mods that a target (transitively) declares as required may come along."""
    needed_ids: set[str] = set()
    needed_projects: set[str] = set()
    pending = [f for f in fetched if f["role"] == "dependency"]
    for f in fetched:
        if f["role"] == "target":
            needed_ids |= f["meta"]["depends"]
            needed_projects |= f["requires"]
    progressed = True
    while pending and progressed:
        progressed = False
        for f in list(pending):
            if f["entry"]["mod_id"] in needed_ids - BUILT_IN or f["project"] in needed_projects:
                needed_ids |= f["meta"]["depends"]
                needed_projects |= f["requires"]
                pending.remove(f)
                progressed = True
    if pending:
        fail("not a declared dependency of any target: " + ", ".join(f["entry"]["mod_id"] for f in pending))


def _set_toml_versions(text: str, version: str) -> str:
    lines: list[str] = []
    in_mods = False
    for line in text.splitlines():
        stripped = line.strip()
        if stripped.startswith("["):
            in_mods = stripped.replace(" ", "") == "[[mods]]"
            lines.append(line)
            if in_mods:
                lines.append(f'version="{version}"')
            continue
        if in_mods and re.match(r"version\s*=", stripped):
            continue
        lines.append(line)
    return "\n".join(lines) + "\n"


def mutate_version(source: Path, dest: Path, loader: str, version: str = "999999.0.0") -> None:
    """A copy of the mod that declares another version, to check the adapter stays off."""
    with zipfile.ZipFile(source) as zin, zipfile.ZipFile(dest, "w", zipfile.ZIP_DEFLATED) as zout:
        for info in zin.infolist():
            name = info.filename
            upper = name.upper()
            if upper.startswith("META-INF/") and upper.endswith((".SF", ".RSA", ".DSA", ".EC")):
                continue
            data = zin.read(info)
            if loader == "fabric" and name == "fabric.mod.json":
                doc = json.loads(data.decode("utf-8-sig", "replace"), strict=False)
                doc["version"] = version
                data = json.dumps(doc).encode("utf-8")
            elif loader == "forge" and name == "META-INF/mods.toml":
                data = _set_toml_versions(data.decode("utf-8-sig", "replace"), version).encode("utf-8")
            elif loader == "forge" and name == "META-INF/MANIFEST.MF":
                data = re.sub(rb"(?m)^Implementation-Version:[^\r\n]*",
                              b"Implementation-Version: " + version.encode("ascii"), data)
            zout.writestr(info, data)
