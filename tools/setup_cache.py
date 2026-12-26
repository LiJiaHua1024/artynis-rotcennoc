"""Prepare local .cache/ artifacts for Artynis Rotcennoc (MC 1.20.1, Forge 47.4.32, Fabric 0.20.1).

Cross-platform (Linux & Windows). Requires JAVA_HOME pointing to JDK 17 (D2).
All Forge/Fabric installer logs are written inside .cache/logs/ so the repository root stays clean.
Prefers the pinned mod list tools/top100_lock.json so Linux and Windows audit identical mod versions.
"""

from __future__ import annotations

import argparse
import concurrent.futures
import hashlib
import json
import os
import shutil
import subprocess
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile
from pathlib import Path

from env_utils import host_arch_kind, java17_exe, mojang_os_name

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
LOGS_DIR = CACHE / "logs"
DOWNLOADS = CACHE / "downloads"
TOP100_LOCK = ROOT / "tools" / "top100_lock.json"

USER_AGENT = "artynis-rotcennoc-tools/0.1"

MC_VERSION = "1.20.1"
FORGE_VERSION = "47.4.32"
FABRIC_LOADER_VERSION = "0.20.1"
FABRIC_API_VERSION = "0.92.13+1.20.1"
MCP_VERSION = "1.20.1-20230612.114412"

URLS = {
    f"forge-{MC_VERSION}-{FORGE_VERSION}-installer.jar":
        f"https://maven.minecraftforge.net/net/minecraftforge/forge/{MC_VERSION}-{FORGE_VERSION}/forge-{MC_VERSION}-{FORGE_VERSION}-installer.jar",
    f"forge-{MC_VERSION}-{FORGE_VERSION}-userdev.jar":
        f"https://maven.minecraftforge.net/net/minecraftforge/forge/{MC_VERSION}-{FORGE_VERSION}/forge-{MC_VERSION}-{FORGE_VERSION}-userdev.jar",
    f"forge-{MC_VERSION}-{FORGE_VERSION}-universal.jar":
        f"https://maven.minecraftforge.net/net/minecraftforge/forge/{MC_VERSION}-{FORGE_VERSION}/forge-{MC_VERSION}-{FORGE_VERSION}-universal.jar",
    f"mcp_config-{MCP_VERSION}.zip":
        f"https://maven.minecraftforge.net/de/oceanlabs/mcp/mcp_config/{MCP_VERSION}/mcp_config-{MCP_VERSION}.zip",
    f"intermediary-{MC_VERSION}-v2.jar":
        f"https://maven.fabricmc.net/net/fabricmc/intermediary/{MC_VERSION}/intermediary-{MC_VERSION}-v2.jar",
    f"fabric-api-{FABRIC_API_VERSION}.jar":
        f"https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/{FABRIC_API_VERSION}/fabric-api-{FABRIC_API_VERSION}.jar",
    "fabric-installer-1.0.1.jar":
        "https://maven.fabricmc.net/net/fabricmc/fabric-installer/1.0.1/fabric-installer-1.0.1.jar",
}

MANIFEST_URL = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"

RENDER_MOD_SLUGS = {
    "sodium",
    "iris",
    "embeddium",
    "indium",
    "sodium-extra",
    "reeses-sodium-options",
    "immediatelyfast",
    "entityculling",
    "moreculling",
    "distanthorizons",
    "continuity",
    "lambdynamiclights",
    "entitytexturefeatures",
    "entity-model-features",
    "euphoria-patches",
}


def sha1_file(path: Path) -> str:
    h = hashlib.sha1()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 16), b""):
            h.update(chunk)
    return h.hexdigest()


def link_or_copy(src: Path, dst: Path) -> None:
    if dst.exists() and dst.stat().st_size == src.stat().st_size:
        return
    dst.parent.mkdir(parents=True, exist_ok=True)
    if dst.exists():
        dst.unlink()
    try:
        os.link(src, dst)
    except OSError:
        shutil.copy2(src, dst)


def mirror_tree(src_dir: Path, dst_dir: Path) -> int:
    count = 0
    if not src_dir.exists():
        return 0
    for p in src_dir.rglob("*"):
        if p.is_file():
            rel = p.relative_to(src_dir)
            link_or_copy(p, dst_dir / rel)
            count += 1
    return count


def fetch_bytes(url: str, retries: int = 4) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    for attempt in range(retries):
        try:
            with urllib.request.urlopen(req, timeout=60) as resp:
                return resp.read()
        except (urllib.error.URLError, TimeoutError):
            if attempt == retries - 1:
                raise
            time.sleep(1.5 * (attempt + 1))
    raise RuntimeError(f"Failed to fetch {url}")


def download_file(url: str, dest: Path, expected_sha1: str | None = None) -> int:
    if dest.exists() and dest.stat().st_size > 0:
        if expected_sha1 is None or sha1_file(dest) == expected_sha1:
            return dest.stat().st_size
    dest.parent.mkdir(parents=True, exist_ok=True)
    data = fetch_bytes(url)
    if expected_sha1 is not None:
        actual = hashlib.sha1(data).hexdigest()
        if actual != expected_sha1:
            raise RuntimeError(f"SHA1 mismatch for {url}: expected {expected_sha1}, got {actual}")
    tmp = dest.with_suffix(dest.suffix + ".part")
    tmp.write_bytes(data)
    tmp.replace(dest)
    return len(data)


def run_forge_installer(installer_jar: Path, target_dir: Path, mode: str) -> None:
    """Run Forge installer with cwd in .cache/logs so installer logs never land in repo root."""
    LOGS_DIR.mkdir(parents=True, exist_ok=True)
    target_dir.mkdir(parents=True, exist_ok=True)
    if mode == "client":
        profiles = target_dir / "launcher_profiles.json"
        if not profiles.exists():
            profiles.write_text('{"profiles":{}}', encoding="utf-8")
        flag = "--installClient"
    else:
        flag = "--installServer"

    log_out = LOGS_DIR / f"forge-install-{mode}.stdout.log"
    cmd = [java17_exe(), "-jar", str(installer_jar.resolve()), flag, str(target_dir.resolve())]
    with log_out.open("w", encoding="utf-8", errors="replace") as lf:
        proc = subprocess.run(cmd, cwd=str(LOGS_DIR), stdout=lf, stderr=subprocess.STDOUT)
    if proc.returncode != 0:
        raise RuntimeError(f"Forge installer ({mode}) failed with exit code {proc.returncode}; see {log_out}")


def run_fabric_installer(installer_jar: Path, target_dir: Path, mode: str) -> None:
    LOGS_DIR.mkdir(parents=True, exist_ok=True)
    target_dir.mkdir(parents=True, exist_ok=True)
    if mode == "client":
        profiles = target_dir / "launcher_profiles.json"
        if not profiles.exists():
            profiles.write_text('{"profiles":{}}', encoding="utf-8")
        cmd = [
            java17_exe(), "-jar", str(installer_jar.resolve()),
            "client", "-mcversion", MC_VERSION, "-loader", FABRIC_LOADER_VERSION,
            "-dir", str(target_dir.resolve()), "-noprofile",
        ]
    else:
        cmd = [
            java17_exe(), "-jar", str(installer_jar.resolve()),
            "server", "-mcversion", MC_VERSION, "-loader", FABRIC_LOADER_VERSION,
            "-dir", str(target_dir.resolve()), "-downloadMinecraft",
        ]
    log_out = LOGS_DIR / f"fabric-install-{mode}.stdout.log"
    with log_out.open("w", encoding="utf-8", errors="replace") as lf:
        proc = subprocess.run(cmd, cwd=str(LOGS_DIR), stdout=lf, stderr=subprocess.STDOUT)
    if proc.returncode != 0:
        raise RuntimeError(f"Fabric installer ({mode}) failed with exit code {proc.returncode}; see {log_out}")


def rule_allows_current_os(rules: list[dict] | None) -> bool:
    if not rules:
        return True
    cur_os = mojang_os_name()
    cur_arch = host_arch_kind()
    allowed = False
    for r in rules:
        action = r.get("action", "allow")
        os_rule = r.get("os")
        matched = True
        if os_rule:
            name = os_rule.get("name")
            if name and name != cur_os:
                matched = False
            arch = os_rule.get("arch")
            if arch:
                arch_l = arch.lower()
                if cur_arch == "x64" and arch_l not in ("x64", "x86_64", "amd64"):
                    matched = False
                elif cur_arch == "arm64" and arch_l not in ("arm64", "aarch64"):
                    matched = False
                elif cur_arch == "x86" and arch_l not in ("x86", "i386", "i686"):
                    matched = False
        if matched:
            allowed = (action == "allow")
    return allowed


def _is_wrong_arch_native(path_str: str) -> bool:
    cur_arch = host_arch_kind()
    low = path_str.lower()
    if cur_arch == "x64":
        return any(tok in low for tok in ("-arm64", "-aarch_64", "-aarch64", "-windows-x86."))
    if cur_arch == "arm64":
        return any(tok in low for tok in ("-x86_64", "-windows-x86.", "-natives-windows.", "-natives-macos."))
    return False


def _is_native_for_current_os(path_str: str) -> bool:
    cur_os = mojang_os_name()
    if cur_os == "windows":
        return "-natives-windows" in path_str
    if cur_os == "linux":
        return "-natives-linux" in path_str
    return "-natives-macos" in path_str or "-natives-osx" in path_str


def _is_native_binary(entry_name: str) -> bool:
    cur_os = mojang_os_name()
    base = Path(entry_name).name
    if cur_os == "windows":
        return base.endswith(".dll")
    if cur_os == "linux":
        return base.endswith(".so") or ".so." in base
    return base.endswith(".dylib") or base.endswith(".jnilib")


def ensure_client_libs() -> None:
    cur_os = mojang_os_name()
    natives_subdir = "mc-natives-win" if cur_os == "windows" else f"mc-natives-{cur_os}"
    client_libs = CACHE / "mc-client-libs"
    natives_dir = CACHE / natives_subdir
    assets_dir = CACHE / "mc-assets"
    version_json = DOWNLOADS / f"mc-{MC_VERSION}.json"
    client_libs.mkdir(parents=True, exist_ok=True)
    natives_dir.mkdir(parents=True, exist_ok=True)
    (assets_dir / "indexes").mkdir(parents=True, exist_ok=True)
    (assets_dir / "objects").mkdir(parents=True, exist_ok=True)

    if not version_json.exists():
        manifest = json.loads(fetch_bytes(MANIFEST_URL).decode("utf-8"))
        v1201 = next(v for v in manifest["versions"] if v["id"] == MC_VERSION)
        version_json.write_bytes(fetch_bytes(v1201["url"]))
    meta = json.loads(version_json.read_text(encoding="utf-8"))

    client_jar = DOWNLOADS / f"minecraft-{MC_VERSION}-client.jar"
    if not client_jar.exists():
        fc_jar = CACHE / "forge-client" / "versions" / MC_VERSION / f"{MC_VERSION}.jar"
        if fc_jar.exists():
            link_or_copy(fc_jar, client_jar)
        else:
            download_file(meta["downloads"]["client"]["url"], client_jar)

    asset_index = meta["assetIndex"]
    idx_path = assets_dir / "indexes" / f"{asset_index['id']}.json"
    if not idx_path.exists():
        idx_path.write_bytes(fetch_bytes(asset_index["url"]))

    tasks: list[tuple[str, Path, bool]] = []
    lib_paths: list[str] = []
    for lib in meta["libraries"]:
        if not rule_allows_current_os(lib.get("rules")):
            continue
        dls = lib.get("downloads", {})
        art = dls.get("artifact")
        if art:
            if _is_wrong_arch_native(art["path"]):
                continue
            dest = client_libs / art["path"]
            is_native = _is_native_for_current_os(art["path"])
            tasks.append((art["url"], dest, is_native))
            lib_paths.append(str(dest))
        classifiers = dls.get("classifiers", {})
        nat_key = lib.get("natives", {}).get(cur_os)
        if nat_key and nat_key in classifiers:
            nat_art = classifiers[nat_key]
            dest = client_libs / nat_art["path"]
            tasks.append((nat_art["url"], dest, True))

    def _work(item: tuple[str, Path, bool]) -> tuple[Path, bool]:
        url, dest, is_nat = item
        if not (dest.exists() and dest.stat().st_size > 0):
            rel = dest.relative_to(client_libs)
            reused = False
            for base in (CACHE / "forge-client" / "libraries", CACHE / "forge-server" / "libraries"):
                cand = base / rel
                if cand.exists() and cand.stat().st_size > 0:
                    link_or_copy(cand, dest)
                    reused = True
                    break
            if not reused:
                download_file(url, dest)
        return dest, is_nat

    native_jars: list[Path] = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
        for dest, is_nat in pool.map(_work, tasks):
            if is_nat:
                native_jars.append(dest)

    for nj in native_jars:
        with zipfile.ZipFile(nj, "r") as zf:
            for name in zf.namelist():
                if _is_native_binary(name):
                    out = natives_dir / Path(name).name
                    if not out.exists():
                        out.write_bytes(zf.read(name))

    forge_ver_json = (
        CACHE / "forge-client" / "versions" / f"{MC_VERSION}-forge-{FORGE_VERSION}"
        / f"{MC_VERSION}-forge-{FORGE_VERSION}.json"
    )
    forge_extra_libs: list[str] = []
    if forge_ver_json.exists():
        fmeta = json.loads(forge_ver_json.read_text(encoding="utf-8"))
        for lib in fmeta.get("libraries", []):
            art = lib.get("downloads", {}).get("artifact")
            if art and art.get("path"):
                p = CACHE / "forge-client" / "libraries" / art["path"]
                if not p.exists() and art.get("url"):
                    download_file(art["url"], p)
                forge_extra_libs.append(str(p))

    out_meta = {
        "os": cur_os,
        "client_jar": str(client_jar),
        "natives_dir": str(natives_dir),
        "assets_dir": str(assets_dir),
        "asset_index": asset_index["id"],
        "mc_libs": lib_paths,
        "forge_extra_libs": forge_extra_libs,
    }
    (CACHE / "client_launch_meta.json").write_text(json.dumps(out_meta, indent=2), encoding="utf-8")


def ensure_modrinth_top100(mirror: Path | None) -> None:
    mods_dir = CACHE / "mods"
    deps_dir = CACHE / "mods-deps"
    mods_dir.mkdir(parents=True, exist_ok=True)
    deps_dir.mkdir(parents=True, exist_ok=True)
    manifest_dst = CACHE / "modrinth_top100.json"
    fapi_dst = DOWNLOADS / f"fabric-api-{FABRIC_API_VERSION}.jar"

    # Prefer deterministic lockfile checked into tools/top100_lock.json
    if TOP100_LOCK.exists():
        lock = json.loads(TOP100_LOCK.read_text(encoding="utf-8"))
        top_mods: list[dict] = []

        def _fetch_mod(entry: dict) -> dict:
            local_name = entry["local_filename"]
            dst = mods_dir / local_name
            if mirror is not None:
                m_src = mirror / "mods" / local_name
                if m_src.exists():
                    link_or_copy(m_src, dst)
            download_file(entry["download_url"], dst, expected_sha1=entry.get("sha1"))
            out_entry = dict(entry)
            out_entry["local_path"] = str(dst)
            return out_entry

        with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
            top_mods = list(pool.map(_fetch_mod, lock["top_mods"]))

        ext_index: dict[str, str] = {}
        for dep_id, dep in lock.get("external_deps", {}).items():
            dst = deps_dir / dep["local_filename"]
            if mirror is not None:
                m_src = mirror / "mods-deps" / dep["local_filename"]
                if m_src.exists():
                    link_or_copy(m_src, dst)
            download_file(dep["download_url"], dst, expected_sha1=dep.get("sha1"))
            ext_index[dep_id] = str(dst)
        (deps_dir / "deps_index.json").write_text(json.dumps(ext_index, indent=2), encoding="utf-8")

        manifest = {
            "fabric_api": {
                "version": FABRIC_API_VERSION,
                "local_path": str(fapi_dst),
                "size": fapi_dst.stat().st_size,
            },
            "top_mods": top_mods,
        }
        manifest_dst.write_text(json.dumps(manifest, indent=2, ensure_ascii=False), encoding="utf-8")
        return

    if mirror is not None and (mirror / "modrinth_top100.json").exists():
        raw = json.loads((mirror / "modrinth_top100.json").read_text(encoding="utf-8"))
        raw["fabric_api"]["local_path"] = str(fapi_dst)
        for mod in raw.get("top_mods", []):
            src_jar = Path(mod["local_path"])
            if not src_jar.exists():
                src_jar = mirror / "mods" / src_jar.name
            dst_jar = mods_dir / src_jar.name
            if src_jar.exists():
                link_or_copy(src_jar, dst_jar)
            elif mod.get("download_url"):
                download_file(mod["download_url"], dst_jar)
            mod["local_path"] = str(dst_jar)
        manifest_dst.write_text(json.dumps(raw, indent=2, ensure_ascii=False), encoding="utf-8")
        return

    if manifest_dst.exists():
        raw = json.loads(manifest_dst.read_text(encoding="utf-8"))
        all_ok = all(Path(m["local_path"]).exists() for m in raw.get("top_mods", []))
        if all_ok and len(raw.get("top_mods", [])) == 100:
            return

    # Fallback fresh Modrinth query
    facets = json.dumps([["project_type:mod"], ["categories:fabric"], [f"versions:{MC_VERSION}"]])
    candidates: list[dict] = []
    seen: set[str] = set()
    offset = 0
    while len(candidates) < 115 and offset < 300:
        params = urllib.parse.urlencode({"facets": facets, "index": "downloads", "limit": 50, "offset": offset})
        data = json.loads(fetch_bytes(f"https://api.modrinth.com/v2/search?{params}").decode("utf-8"))
        hits = data.get("hits", [])
        if not hits:
            break
        for hit in hits:
            slug = hit["slug"]
            if slug in seen or slug == "fabric-api":
                continue
            seen.add(slug)
            candidates.append({
                "project_id": hit["project_id"],
                "slug": slug,
                "title": hit["title"],
                "downloads": hit["downloads"],
                "categories": hit.get("categories", []),
                "client_side": hit.get("client_side"),
                "server_side": hit.get("server_side"),
                "is_render_mod": slug in RENDER_MOD_SLUGS,
            })
            if len(candidates) >= 115:
                break
        offset += len(hits)

    def _resolve(mod: dict) -> dict:
        params = urllib.parse.urlencode({"loaders": json.dumps(["fabric"]), "game_versions": json.dumps([MC_VERSION])})
        versions = json.loads(fetch_bytes(f"https://api.modrinth.com/v2/project/{mod['project_id']}/version?{params}").decode("utf-8"))
        if not versions:
            return mod
        chosen = next((v for v in versions if v.get("version_type") == "release"), versions[0])
        files = chosen.get("files", [])
        primary = next((f for f in files if f.get("primary") and f["filename"].endswith(".jar")), None)
        if primary is None:
            primary = next((f for f in files if f["filename"].endswith(".jar")), None)
        if primary is None:
            return mod
        mod.update({
            "version_id": chosen["id"],
            "version_number": chosen["version_number"],
            "filename": primary["filename"],
            "download_url": primary["url"],
            "size": primary["size"],
            "sha1": primary.get("hashes", {}).get("sha1"),
        })
        return mod

    resolved: list[dict] = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
        for mod in pool.map(_resolve, candidates):
            if "download_url" in mod:
                resolved.append(mod)
            if len(resolved) >= 100:
                break

    for idx, mod in enumerate(resolved, start=1):
        mod["rank"] = idx
        mod["local_path"] = str(mods_dir / f"{idx:03d}_{mod['slug']}.jar")

    with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
        list(pool.map(lambda m: download_file(m["download_url"], Path(m["local_path"])), resolved))

    manifest = {
        "fabric_api": {
            "version": FABRIC_API_VERSION,
            "local_path": str(fapi_dst),
            "size": fapi_dst.stat().st_size,
        },
        "top_mods": resolved,
    }
    manifest_dst.write_text(json.dumps(manifest, indent=2, ensure_ascii=False), encoding="utf-8")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--local-mirror", default="", help="Optional existing cache directory to hardlink/copy from")
    parser.add_argument("--skip-mods", action="store_true", help="Skip fetching Modrinth top 100 mods")
    args = parser.parse_args()

    # Validate JAVA_HOME == JDK 17 early
    java17_exe()

    mirror = Path(args.local_mirror).resolve() if args.local_mirror else None
    CACHE.mkdir(parents=True, exist_ok=True)
    LOGS_DIR.mkdir(parents=True, exist_ok=True)
    DOWNLOADS.mkdir(parents=True, exist_ok=True)

    cur_os = mojang_os_name()
    natives_subdir = "mc-natives-win" if cur_os == "windows" else f"mc-natives-{cur_os}"

    # 1. Seed or download core archives
    if mirror is not None:
        for sub in ("downloads", "forge-client", "forge-server", "fabric-client", "fabric-server", "mc-client-libs", natives_subdir, "mc-assets"):
            if (mirror / sub).exists():
                n = mirror_tree(mirror / sub, CACHE / sub)
                print(f"[setup_cache] Mirrored {sub}: {n} files", flush=True)

    for fname, url in URLS.items():
        dest = DOWNLOADS / fname
        if not (dest.exists() and dest.stat().st_size > 0):
            sz = download_file(url, dest)
            print(f"[setup_cache] Downloaded {fname}: {sz} bytes", flush=True)

    # 2. Install Forge client/server if missing (logs written into .cache/logs/)
    forge_client_jar = CACHE / "forge-client" / "libraries" / "net" / "minecraftforge" / "forge" / f"{MC_VERSION}-{FORGE_VERSION}" / f"forge-{MC_VERSION}-{FORGE_VERSION}-client.jar"
    if not forge_client_jar.exists():
        print("[setup_cache] Running Forge client installer (logs -> .cache/logs/)...", flush=True)
        run_forge_installer(DOWNLOADS / f"forge-{MC_VERSION}-{FORGE_VERSION}-installer.jar", CACHE / "forge-client", "client")

    forge_server_jar = CACHE / "forge-server" / "libraries" / "net" / "minecraftforge" / "forge" / f"{MC_VERSION}-{FORGE_VERSION}" / f"forge-{MC_VERSION}-{FORGE_VERSION}-server.jar"
    if not forge_server_jar.exists():
        print("[setup_cache] Running Forge server installer (logs -> .cache/logs/)...", flush=True)
        run_forge_installer(DOWNLOADS / f"forge-{MC_VERSION}-{FORGE_VERSION}-installer.jar", CACHE / "forge-server", "server")

    # 3. Install Fabric client/server if missing
    fabric_client_json = CACHE / "fabric-client" / "versions" / f"fabric-loader-{FABRIC_LOADER_VERSION}-{MC_VERSION}" / f"fabric-loader-{FABRIC_LOADER_VERSION}-{MC_VERSION}.json"
    if not fabric_client_json.exists():
        print("[setup_cache] Running Fabric client installer...", flush=True)
        run_fabric_installer(DOWNLOADS / "fabric-installer-1.0.1.jar", CACHE / "fabric-client", "client")

    fabric_server_jar = CACHE / "fabric-server" / "fabric-server-launch.jar"
    if not fabric_server_jar.exists():
        print("[setup_cache] Running Fabric server installer...", flush=True)
        run_fabric_installer(DOWNLOADS / "fabric-installer-1.0.1.jar", CACHE / "fabric-server", "server")

    # 4. Ensure client libraries & launch metadata pointing to .cache/
    ensure_client_libs()

    # 5. Ensure Modrinth top 100 mods + pinned external deps
    if not args.skip_mods:
        ensure_modrinth_top100(mirror)

    print(f"[setup_cache] Cache ready at {CACHE} (os={cur_os}, arch={host_arch_kind()})", flush=True)


if __name__ == "__main__":
    main()
