"""Fetch Fabric API 0.92.13+1.20.1 and top 100 Modrinth 1.20.1 Fabric mods by downloads."""

from __future__ import annotations

import concurrent.futures
import json
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

CACHE_DIR = Path(r"e:\artynis-rotcennoc\pilot\.cache")
MODS_DIR = CACHE_DIR / "mods"
MANIFEST_PATH = CACHE_DIR / "modrinth_top100.json"

FABRIC_API_URL = (
    "https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/"
    "0.92.13+1.20.1/fabric-api-0.92.13+1.20.1.jar"
)
USER_AGENT = "artynis-rotcennoc-pilot/0.1 (research static analysis)"

# Strictly rendering-pipeline / shader / culling / rendering-extension mods (per D3)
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


def api_get_json(url: str, retries: int = 4) -> object:
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    for attempt in range(retries):
        try:
            with urllib.request.urlopen(req, timeout=25) as resp:
                return json.loads(resp.read().decode("utf-8"))
        except (urllib.error.URLError, TimeoutError) as exc:
            if attempt == retries - 1:
                raise
            time.sleep(1.5 * (attempt + 1))
    raise RuntimeError(f"Failed GET {url}")


def download_file(url: str, dest: Path, retries: int = 4) -> int:
    if dest.exists() and dest.stat().st_size > 0:
        return dest.stat().st_size
    tmp = dest.with_suffix(dest.suffix + ".part")
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    for attempt in range(retries):
        try:
            with urllib.request.urlopen(req, timeout=60) as resp:
                data = resp.read()
            tmp.write_bytes(data)
            tmp.replace(dest)
            return len(data)
        except (urllib.error.URLError, TimeoutError):
            if attempt == retries - 1:
                raise
            time.sleep(1.5 * (attempt + 1))
    raise RuntimeError(f"Failed download {url}")


def fetch_top_mods(target_count: int = 100) -> list[dict]:
    facets = json.dumps([["project_type:mod"], ["categories:fabric"], ["versions:1.20.1"]])
    collected: list[dict] = []
    seen_slugs: set[str] = set()
    offset = 0
    while len(collected) < target_count and offset < 300:
        params = urllib.parse.urlencode(
            {
                "facets": facets,
                "index": "downloads",
                "limit": 50,
                "offset": offset,
            }
        )
        data = api_get_json(f"https://api.modrinth.com/v2/search?{params}")
        hits = data.get("hits", [])
        if not hits:
            break
        for hit in hits:
            slug = hit["slug"]
            if slug in seen_slugs:
                continue
            seen_slugs.add(slug)
            # Exclude fabric-api itself since we analyze pinned Fabric API 0.92.13+1.20.1 separately
            if slug == "fabric-api":
                continue
            collected.append(
                {
                    "rank": len(collected) + 1,
                    "project_id": hit["project_id"],
                    "slug": slug,
                    "title": hit["title"],
                    "downloads": hit["downloads"],
                    "categories": hit.get("categories", []),
                    "client_side": hit.get("client_side"),
                    "server_side": hit.get("server_side"),
                    "is_render_mod": slug in RENDER_MOD_SLUGS,
                }
            )
            if len(collected) >= target_count:
                break
        offset += len(hits)
    return collected


def resolve_version_for_mod(mod: dict) -> dict:
    params = urllib.parse.urlencode(
        {
            "loaders": json.dumps(["fabric"]),
            "game_versions": json.dumps(["1.20.1"]),
        }
    )
    url = f"https://api.modrinth.com/v2/project/{mod['project_id']}/version?{params}"
    versions = api_get_json(url)
    if not versions:
        mod["error"] = "no_1.20.1_fabric_version"
        return mod
    # Prefer release, otherwise latest matching 1.20.1 fabric
    chosen = None
    for v in versions:
        if v.get("version_type") == "release":
            chosen = v
            break
    if chosen is None:
        chosen = versions[0]
    files = chosen.get("files", [])
    primary = next((f for f in files if f.get("primary")), files[0] if files else None)
    if primary is None or not primary["filename"].endswith(".jar"):
        jar_file = next((f for f in files if f["filename"].endswith(".jar")), None)
        primary = jar_file
    if primary is None:
        mod["error"] = "no_jar_file"
        return mod
    mod["version_id"] = chosen["id"]
    mod["version_number"] = chosen["version_number"]
    mod["filename"] = primary["filename"]
    mod["download_url"] = primary["url"]
    mod["size"] = primary["size"]
    mod["sha1"] = primary.get("hashes", {}).get("sha1")
    return mod


def main() -> None:
    MODS_DIR.mkdir(parents=True, exist_ok=True)
    fapi_dest = CACHE_DIR / "downloads" / "fabric-api-0.92.13+1.20.1.jar"
    fapi_dest.parent.mkdir(parents=True, exist_ok=True)
    fapi_size = download_file(FABRIC_API_URL, fapi_dest)
    print(f"Fabric API 0.92.13+1.20.1: {fapi_size} bytes")

    print("Querying Modrinth top 100 1.20.1 Fabric mods (excluding fabric-api)...")
    # Fetch 115 candidates in case any project lacks a downloadable .jar
    candidates = fetch_top_mods(115)
    print(f"Fetched {len(candidates)} candidate projects, resolving versions...")

    resolved: list[dict] = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
        for mod in pool.map(resolve_version_for_mod, candidates):
            if "download_url" in mod:
                resolved.append(mod)
            else:
                print(f"  Skipped {mod['slug']}: {mod.get('error')}")
            if len(resolved) >= 100:
                break

    # Re-assign ranks 1..100 cleanly
    for idx, mod in enumerate(resolved, start=1):
        mod["rank"] = idx
        mod["local_path"] = str(MODS_DIR / f"{idx:03d}_{mod['slug']}.jar")

    print(f"Downloading {len(resolved)} mod jars...")

    def _dl(m: dict) -> tuple[str, int]:
        sz = download_file(m["download_url"], Path(m["local_path"]))
        return m["slug"], sz

    ok = 0
    with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
        for slug, sz in pool.map(_dl, resolved):
            ok += 1
            if ok % 20 == 0 or ok == len(resolved):
                print(f"  Downloaded {ok}/{len(resolved)} (last: {slug}, {sz} bytes)")

    manifest = {
        "fabric_api": {
            "version": "0.92.13+1.20.1",
            "local_path": str(fapi_dest),
            "size": fapi_size,
        },
        "top_mods": resolved,
    }
    MANIFEST_PATH.write_text(json.dumps(manifest, indent=2, ensure_ascii=False), encoding="utf-8")
    render_cnt = sum(1 for m in resolved if m["is_render_mod"])
    print(f"Saved manifest to {MANIFEST_PATH}: {len(resolved)} mods ({render_cnt} marked render)")


if __name__ == "__main__":
    main()
