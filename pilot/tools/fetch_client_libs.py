"""Download Minecraft 1.20.1 official client libraries, LWJGL Windows natives, and minimal assets index
for running real Forge 47.4.32 and Fabric 0.20.1 headless/automated client tests (S5 and Part 3)."""

from __future__ import annotations

import concurrent.futures
import json
import os
import time
import urllib.error
import urllib.request
import zipfile
from pathlib import Path

CACHE = Path(r"e:\artynis-rotcennoc\pilot\.cache")
CLIENT_LIBS = CACHE / "mc-client-libs"
NATIVES_DIR = CACHE / "mc-natives-win"
ASSETS_DIR = CACHE / "mc-assets"
VERSION_JSON = CACHE / "downloads" / "mc-1.20.1.json"
MANIFEST_URL = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"
USER_AGENT = "artynis-rotcennoc-pilot/0.1"


def fetch_bytes(url: str, retries: int = 4) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    for attempt in range(retries):
        try:
            with urllib.request.urlopen(req, timeout=45) as r:
                return r.read()
        except (urllib.error.URLError, TimeoutError):
            if attempt == retries - 1:
                raise
            time.sleep(1.5 * (attempt + 1))
    raise RuntimeError(f"Failed to fetch {url}")


def download_if_missing(url: str, dest: Path) -> bool:
    if dest.exists() and dest.stat().st_size > 0:
        return False
    dest.parent.mkdir(parents=True, exist_ok=True)
    # Check if already present in forge-client or forge-server libraries to avoid duplicate download
    rel = dest.relative_to(CLIENT_LIBS) if CLIENT_LIBS in dest.parents else None
    if rel is not None:
        for base in [
            CACHE / "forge-client" / "libraries",
            CACHE / "forge-server" / "libraries",
        ]:
            cand = base / rel
            if cand.exists() and cand.stat().st_size > 0:
                dest.write_bytes(cand.read_bytes())
                return False
    data = fetch_bytes(url)
    tmp = dest.with_suffix(dest.suffix + ".part")
    tmp.write_bytes(data)
    tmp.replace(dest)
    return True


def rule_allows_windows(rules: list[dict] | None) -> bool:
    if not rules:
        return True
    allowed = False
    for r in rules:
        action = r.get("action", "allow")
        os_rule = r.get("os")
        matched = True
        if os_rule:
            name = os_rule.get("name")
            if name and name != "windows":
                matched = False
            arch = os_rule.get("arch")
            if arch and arch not in ("x64", "x86_64", "amd64"):
                matched = False
        if matched:
            allowed = (action == "allow")
    return allowed


def main() -> None:
    CLIENT_LIBS.mkdir(parents=True, exist_ok=True)
    NATIVES_DIR.mkdir(parents=True, exist_ok=True)
    (ASSETS_DIR / "indexes").mkdir(parents=True, exist_ok=True)
    (ASSETS_DIR / "objects").mkdir(parents=True, exist_ok=True)
    VERSION_JSON.parent.mkdir(parents=True, exist_ok=True)

    if not VERSION_JSON.exists():
        manifest = json.loads(fetch_bytes(MANIFEST_URL).decode("utf-8"))
        v1201 = next(v for v in manifest["versions"] if v["id"] == "1.20.1")
        VERSION_JSON.write_bytes(fetch_bytes(v1201["url"]))
    meta = json.loads(VERSION_JSON.read_text(encoding="utf-8"))

    # Download client.jar
    client_jar = CACHE / "downloads" / "minecraft-1.20.1-client.jar"
    if not client_jar.exists():
        # Reuse from forge-client/versions/1.20.1/1.20.1.jar if exists
        fc_jar = CACHE / "forge-client" / "versions" / "1.20.1" / "1.20.1.jar"
        if fc_jar.exists():
            client_jar.write_bytes(fc_jar.read_bytes())
        else:
            download_if_missing(meta["downloads"]["client"]["url"], client_jar)
    print(f"Client jar: {client_jar} ({client_jar.stat().st_size} bytes)")

    # Download asset index json (so Minecraft starts cleanly without crashing on missing index)
    asset_index = meta["assetIndex"]
    idx_path = ASSETS_DIR / "indexes" / f"{asset_index['id']}.json"
    if not idx_path.exists():
        idx_path.write_bytes(fetch_bytes(asset_index["url"]))

    # Collect libraries for Windows
    tasks: list[tuple[str, Path, bool]] = []
    lib_paths: list[str] = []
    for lib in meta["libraries"]:
        if not rule_allows_windows(lib.get("rules")):
            continue
        dls = lib.get("downloads", {})
        art = dls.get("artifact")
        if art:
            dest = CLIENT_LIBS / art["path"]
            is_native = "-natives-windows" in art["path"]
            tasks.append((art["url"], dest, is_native))
            lib_paths.append(str(dest))
        classifiers = dls.get("classifiers", {})
        nat_key = lib.get("natives", {}).get("windows")
        if nat_key and nat_key in classifiers:
            nat_art = classifiers[nat_key]
            dest = CLIENT_LIBS / nat_art["path"]
            tasks.append((nat_art["url"], dest, True))

    print(f"Fetching {len(tasks)} official 1.20.1 Windows client libraries...")

    def _work(item: tuple[str, Path, bool]) -> tuple[Path, bool]:
        url, dest, is_nat = item
        download_if_missing(url, dest)
        return dest, is_nat

    native_jars: list[Path] = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
        for dest, is_nat in pool.map(_work, tasks):
            if is_nat:
                native_jars.append(dest)

    # Extract Windows DLL natives
    extracted = 0
    for nj in native_jars:
        with zipfile.ZipFile(nj, "r") as zf:
            for name in zf.namelist():
                if name.endswith(".dll"):
                    out = NATIVES_DIR / Path(name).name
                    if not out.exists():
                        out.write_bytes(zf.read(name))
                    extracted += 1

    # Also ensure Forge client libraries (from forge-client/versions/1.20.1-forge-47.4.32/*.json) are downloaded
    forge_ver_json = CACHE / "forge-client" / "versions" / "1.20.1-forge-47.4.32" / "1.20.1-forge-47.4.32.json"
    forge_extra_libs: list[str] = []
    if forge_ver_json.exists():
        fmeta = json.loads(forge_ver_json.read_text(encoding="utf-8"))
        for lib in fmeta.get("libraries", []):
            art = lib.get("downloads", {}).get("artifact")
            if art and art.get("path"):
                p = CACHE / "forge-client" / "libraries" / art["path"]
                if not p.exists() and art.get("url"):
                    download_if_missing(art["url"], p)
                forge_extra_libs.append(str(p))

    out_meta = {
        "client_jar": str(client_jar),
        "natives_dir": str(NATIVES_DIR),
        "assets_dir": str(ASSETS_DIR),
        "asset_index": asset_index["id"],
        "mc_libs": lib_paths,
        "forge_extra_libs": forge_extra_libs,
    }
    (CACHE / "client_launch_meta.json").write_text(json.dumps(out_meta, indent=2), encoding="utf-8")
    print(f"Done! Libraries={len(lib_paths)}, extracted {extracted} native DLLs -> {NATIVES_DIR}")


if __name__ == "__main__":
    main()
