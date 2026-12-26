"""Grouped baseline vs engine Mixin audit across all 100 Modrinth 1.20.1 Fabric mods + Fabric API.

Fetches the 3 tiny external library dependencies required by Top 100 mods (silk, glitchcore, mezz_config)
into .cache/mods-deps/ so all 100/100 mods load cleanly under Fabric Loader 0.20.1, partitions mods into
conflict-free groups (6 non-render client groups, 2 render client groups, 1 server-mixin group), runs
baseline (no Artynis jars) and engine (kernel + patches) audits for every group, and diffs every new failure
against static_overlap.json and patches/conflicts.json.
"""

from __future__ import annotations

import concurrent.futures
import io
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile
from pathlib import Path

from verify_fabric_api import (
    CACHE,
    FABRIC_API_JAR,
    ROOT,
    compile_audit_harness,
    diff_baseline_vs_engine,
    run_single_audit,
)

MODRINTH_MANIFEST = CACHE / "modrinth_top100.json"
DEPS_DIR = CACHE / "mods-deps"
STATIC_OVERLAP_PATH = CACHE / "analysis" / "static_overlap.json"
CONFLICTS_PATH = ROOT / "patches" / "conflicts.json"
MANIFEST_PATH = ROOT / "patches" / "manifest.json"
OUT_JSON = CACHE / "analysis" / "top100_audit_results.json"

USER_AGENT = "artynis-rotcennoc-tools/0.1"

# External Modrinth library dependencies needed by 3 of the Top 100 mods (1.20.1 Fabric)
EXTERNAL_DEP_PROJECTS = {
    "silk-all": ("aTaCgKLW", "silk"),
    "glitchcore": ("s3dmwKy5", "glitchcore"),
    "mezz_config": ("7tEfOcA7", "mezz-config"),
}

# Known incompatible pairs that must not share a group (even if version range allows)
FORCED_SEPARATIONS = [
    ("sodium", "embeddium"),
    ("indium", "embeddium"),
    ("reeses-sodium-options", "embeddium"),
    ("sodium-extra", "embeddium"),
    ("iris", "embeddium"),
    ("immediatelyfast", "memoryleakfix"),
    ("fancymenu", "rrls"),
    ("puzzle", "entitytexturefeatures"),
    ("puzzle", "entity-model-features"),
]


def fetch_json(url: str, retries: int = 4) -> object:
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    for attempt in range(retries):
        try:
            with urllib.request.urlopen(req, timeout=30) as resp:
                return json.loads(resp.read().decode("utf-8"))
        except (urllib.error.URLError, TimeoutError):
            if attempt == retries - 1:
                raise
            time.sleep(1.5 * (attempt + 1))
    raise RuntimeError(f"Failed GET {url}")


def download_file(url: str, dest: Path, retries: int = 4) -> None:
    if dest.exists() and dest.stat().st_size > 0:
        return
    dest.parent.mkdir(parents=True, exist_ok=True)
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    for attempt in range(retries):
        try:
            with urllib.request.urlopen(req, timeout=60) as resp:
                data = resp.read()
            tmp = dest.with_suffix(dest.suffix + ".part")
            tmp.write_bytes(data)
            tmp.replace(dest)
            return
        except (urllib.error.URLError, TimeoutError):
            if attempt == retries - 1:
                raise
            time.sleep(1.5 * (attempt + 1))


def ensure_external_deps() -> dict[str, Path]:
    DEPS_DIR.mkdir(parents=True, exist_ok=True)
    index_path = DEPS_DIR / "deps_index.json"
    index: dict[str, str] = json.loads(index_path.read_text(encoding="utf-8")) if index_path.exists() else {}

    result: dict[str, Path] = {}
    changed = False
    for dep_id, (proj_id, label) in EXTERNAL_DEP_PROJECTS.items():
        if dep_id in index and Path(index[dep_id]).exists():
            result[dep_id] = Path(index[dep_id])
            continue
        params = urllib.parse.urlencode({"loaders": json.dumps(["fabric"]), "game_versions": json.dumps(["1.20.1"])})
        versions = fetch_json(f"https://api.modrinth.com/v2/project/{proj_id}/version?{params}")
        if not versions:
            # Fallback without game_version filter (some libs target 1.20 or 1.20.x)
            params2 = urllib.parse.urlencode({"loaders": json.dumps(["fabric"])})
            versions = fetch_json(f"https://api.modrinth.com/v2/project/{proj_id}/version?{params2}")
            versions = [v for v in versions if any(gv.startswith("1.20") for gv in v.get("game_versions", []))]
        if not versions:
            print(f"[WARN] Could not resolve external dep {dep_id} ({proj_id})", flush=True)
            continue
        chosen = next((v for v in versions if v.get("version_type") == "release"), versions[0])
        files = chosen.get("files", [])
        primary = next((f for f in files if f.get("primary") and f["filename"].endswith(".jar")), None)
        if primary is None:
            primary = next((f for f in files if f["filename"].endswith(".jar")), None)
        dest = DEPS_DIR / f"dep_{label}_{primary['filename']}"
        download_file(primary["url"], dest)
        index[dep_id] = str(dest)
        result[dep_id] = dest
        changed = True
        print(f"[deps] Downloaded {dep_id} -> {dest.name}", flush=True)

    if changed:
        index_path.write_text(json.dumps(index, indent=2), encoding="utf-8")
    return result


def collect_mod_ids_from_jar(jar_path: Path | None, raw_bytes: bytes | None = None) -> tuple[dict | None, set[str]]:
    ids: set[str] = set()
    top_fmj = None
    zf = zipfile.ZipFile(io.BytesIO(raw_bytes)) if raw_bytes is not None else zipfile.ZipFile(jar_path)
    with zf:
        if "fabric.mod.json" in zf.namelist():
            fmj = json.loads(zf.read("fabric.mod.json").decode("utf-8", errors="replace"), strict=False)
            top_fmj = fmj
            ids.add(fmj["id"])
            for p in fmj.get("provides", []):
                ids.add(p)
        for n in zf.namelist():
            if n.startswith("META-INF/jars/") and n.endswith(".jar"):
                _, sub_ids = collect_mod_ids_from_jar(None, zf.read(n))
                ids |= sub_ids
    return top_fmj, ids


def build_groups(top_mods: list[dict], ext_deps: dict[str, Path]) -> list[dict]:
    _, fapi_ids = collect_mod_ids_from_jar(FABRIC_API_JAR)
    builtin_ids = {"fabricloader", "fabric-loader", "minecraft", "java", "fabric", "fabric-api"} | fapi_ids

    by_slug: dict[str, dict] = {}
    id_to_provider_slug: dict[str, str] = {}
    mod_self_ids: dict[str, set[str]] = {}
    mod_depends: dict[str, set[str]] = {}
    breaks_edges: set[tuple[str, str]] = set()

    # First pass: index top-level mod IDs (prefer primary mod providing an ID over a mod merely bundling it)
    for m in top_mods:
        p = Path(m["local_path"])
        fmj, all_ids = collect_mod_ids_from_jar(p)
        slug = m["slug"]
        by_slug[slug] = {**m, "fmj": fmj, "path": p}
        mod_self_ids[slug] = all_ids
        id_to_provider_slug[fmj["id"]] = slug
        for prov in fmj.get("provides", []):
            id_to_provider_slug.setdefault(prov, slug)
    for m in top_mods:
        slug = m["slug"]
        for nid in mod_self_ids[slug]:
            id_to_provider_slug.setdefault(nid, slug)

    # Prefer sodium over embeddium for generic "sodium" dependency
    if "sodium" in by_slug:
        id_to_provider_slug["sodium"] = "sodium"
    if "indium" in by_slug:
        id_to_provider_slug["indium"] = "indium"
    if "cloth-config" in by_slug:
        id_to_provider_slug["cloth-config"] = "cloth-config"
    if "forge-config-api-port" in by_slug:
        id_to_provider_slug["forgeconfigapiport"] = "forge-config-api-port"
    if "yacl" in by_slug:
        id_to_provider_slug["mixinextras"] = "yacl"

    for slug, info in by_slug.items():
        deps: set[str] = set()
        for dep_id in info["fmj"].get("depends", {}).keys():
            if dep_id in builtin_ids or dep_id in mod_self_ids[slug]:
                continue
            deps.add(dep_id)
        mod_depends[slug] = deps

    for a, b in FORCED_SEPARATIONS:
        if a in by_slug and b in by_slug:
            breaks_edges.add((a, b))
            breaks_edges.add((b, a))

    # Build transitive dep closure for any slug
    def dep_jars_for(slugs: list[str]) -> tuple[list[Path], list[str], list[str]]:
        jar_map: dict[str, Path] = {"fabric-api": FABRIC_API_JAR}
        extra_slugs: list[str] = []
        ext_dep_names: list[str] = []
        queue = list(slugs)
        seen_slugs = set(slugs)
        for s in slugs:
            jar_map[s] = by_slug[s]["path"]
        while queue:
            cur = queue.pop(0)
            for dep_id in mod_depends.get(cur, set()):
                if dep_id in ext_deps:
                    jar_map[f"ext:{dep_id}"] = ext_deps[dep_id]
                    if dep_id not in ext_dep_names:
                        ext_dep_names.append(dep_id)
                elif dep_id in id_to_provider_slug:
                    ps = id_to_provider_slug[dep_id]
                    if ps not in seen_slugs:
                        seen_slugs.add(ps)
                        queue.append(ps)
                        jar_map[ps] = by_slug[ps]["path"]
                        extra_slugs.append(ps)
        return list(jar_map.values()), sorted(extra_slugs), sorted(ext_dep_names)

    non_render_slugs = [m["slug"] for m in top_mods if not m["is_render_mod"]]
    render_slugs = [m["slug"] for m in top_mods if m["is_render_mod"]]

    # Partition 85 non-render mods into 6 clean groups respecting forced separations
    num_nr_groups = 6
    nr_buckets: list[list[str]] = [[] for _ in range(num_nr_groups)]
    for idx, slug in enumerate(non_render_slugs):
        placed = False
        # Round-robin starting offset to keep sizes balanced
        for off in range(num_nr_groups):
            b_idx = (idx + off) % num_nr_groups
            bucket = nr_buckets[b_idx]
            if any((slug, other) in breaks_edges for other in bucket):
                continue
            bucket.append(slug)
            placed = True
            break
        if not placed:
            nr_buckets.append([slug])

    groups: list[dict] = []
    for i, bucket in enumerate(nr_buckets, start=1):
        jars, dep_slugs, ext_names = dep_jars_for(bucket)
        groups.append({
            "name": f"NR{i}",
            "side": "client",
            "category": "non_render",
            "primary_slugs": bucket,
            "added_dep_slugs": dep_slugs,
            "external_deps": ext_names,
            "jars": jars,
        })

    # Render groups: R1 = sodium stack (all render mods except embeddium), R2 = embeddium
    r1_slugs = [s for s in render_slugs if s != "embeddium"]
    r2_slugs = [s for s in render_slugs if s == "embeddium"]
    for name, slugs in (("R1_sodium_stack", r1_slugs), ("R2_embeddium", r2_slugs)):
        if not slugs:
            continue
        jars, dep_slugs, ext_names = dep_jars_for(slugs)
        groups.append({
            "name": name,
            "side": "client",
            "category": "render",
            "primary_slugs": slugs,
            "added_dep_slugs": dep_slugs,
            "external_deps": ext_names,
            "jars": jars,
        })

    # Dedicated server audit group for mods that declare server-section mixins
    srv_slugs = [s for s in ("no-chat-reports", "owo-lib") if s in by_slug]
    if srv_slugs:
        jars, dep_slugs, ext_names = dep_jars_for(srv_slugs)
        groups.append({
            "name": "SRV_server_mixins",
            "side": "server",
            "category": "non_render_server",
            "primary_slugs": srv_slugs,
            "added_dep_slugs": dep_slugs,
            "external_deps": ext_names,
            "jars": jars,
        })

    covered = {s for g in groups if g["side"] == "client" for s in g["primary_slugs"]}
    assert len(covered) == len(top_mods), f"Expected {len(top_mods)} covered mods, got {len(covered)}"
    return groups


def run_group(group: dict) -> dict:
    name = group["name"]
    side = group["side"]
    jars = group["jars"]
    base = run_single_audit(f"top100_{name}", side, jars, with_engine=False, timeout_s=180)
    eng = run_single_audit(f"top100_{name}", side, jars, with_engine=True, timeout_s=180)
    diff = diff_baseline_vs_engine(base, eng)
    return {
        "name": name,
        "side": side,
        "category": group["category"],
        "primary_slugs": group["primary_slugs"],
        "added_dep_slugs": group["added_dep_slugs"],
        "external_deps": group["external_deps"],
        "baseline": base,
        "engine": eng,
        "diff": diff,
    }


def extract_target_method_from_msg(target_dot: str, message: str) -> str:
    # Try common Mixin message patterns:
    #   "in net/minecraft/class_123::method_456(I)V"
    #   "on net/minecraft/class_123::method_456(I)V"
    #   "in injector net/minecraft/class_5944::modifyProgramId"
    #   "Apply Methods -> ()Ljava/util/List;:remove"
    #   "@Shadow field field_3835"
    target_int = target_dot.replace(".", "/")
    m = re.search(r"([a-zA-Z0-9_/$]+)::([a-zA-Z0-9_$<>]+)(\([^)]*\)[^\s\]]+)", message)
    if m:
        return f"{m.group(1).replace('.', '/')}#{m.group(2)}{m.group(3)}"
    m2 = re.search(r"@Shadow field ([a-zA-Z0-9_$]+)", message)
    if m2:
        return f"{target_int}.{m2.group(1)} (field @Shadow)"
    m3 = re.search(r"@Shadow method ([a-zA-Z0-9_$<>]+)", message)
    if m3:
        return f"{target_int}#{m3.group(1)} (method @Shadow)"
    m4 = re.search(r"Apply Methods -> (\([^)]*\)[^:]+):([a-zA-Z0-9_$<>]+)", message)
    if m4:
        return f"{target_int}#{m4.group(2)}{m4.group(1)} (method collision)"
    return f"{target_int} (see message)"


def main() -> None:
    compile_audit_harness()
    top_manifest = json.loads(MODRINTH_MANIFEST.read_text(encoding="utf-8"))
    top_mods = top_manifest["top_mods"]
    ext_deps = ensure_external_deps()
    groups = build_groups(top_mods, ext_deps)

    print(f"=== RUNNING TOP 100 AUDIT ACROSS {len(groups)} GROUPS (max 2 concurrent) ===", flush=True)
    for g in groups:
        print(f"  {g['name']:18s} [{g['side']:6s}] primary={len(g['primary_slugs']):2d}, +deps={len(g['added_dep_slugs'])}, +ext={g['external_deps']}", flush=True)

    # Run at most 2 groups concurrently (2 JVMs total, well within the 6-instance limit)
    group_results: list[dict] = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
        futs = [pool.submit(run_group, g) for g in groups]
        for fut in futs:
            res = fut.result()
            group_results.append(res)
            d = res["diff"]
            if d["status"] != "ok":
                print(f"  [CRASH] {res['name']}: base_exit={d['baseline_exit']} eng_exit={d['engine_exit']}", flush=True)
            else:
                print(
                    f"  [DONE]  {res['name']:18s} targets={d['engine_targets']:4d} | "
                    f"mixin_fail base={d['baseline_mixin_failures']:2d} eng={d['engine_mixin_failures']:2d} NEW={d['new_mixin_failure_count']:2d} | "
                    f"load_err base={d['baseline_load_errors']:2d} eng={d['engine_load_errors']:2d} NEW={d['new_load_error_count']:2d}",
                    flush=True,
                )

    # Map mod_id -> top_slug & is_render_mod
    mod_id_to_slug: dict[str, str] = {}
    render_slugs = {m["slug"] for m in top_mods if m["is_render_mod"]}
    _, fapi_ids = collect_mod_ids_from_jar(FABRIC_API_JAR)
    for fid in fapi_ids:
        mod_id_to_slug[fid] = "fabric-api"
    for m in top_mods:
        fmj, all_ids = collect_mod_ids_from_jar(Path(m["local_path"]))
        mod_id_to_slug[fmj["id"]] = m["slug"]
        for nid in all_ids:
            mod_id_to_slug.setdefault(nid, m["slug"])

    # Load static overlap & conflicts for comparison
    static_overlap = json.loads(STATIC_OVERLAP_PATH.read_text(encoding="utf-8"))
    static_by_mixin_target: dict[tuple[str, str], list[dict]] = {}
    for row in static_overlap:
        mc = row["mixin_class"].replace("/", ".")
        tc = row["method_inter"].split("#", 1)[0].replace("/", ".")
        static_by_mixin_target.setdefault((mc, tc), []).append(row)

    # Deduplicate all NEW failures across groups
    unique_new_failures: dict[tuple, dict] = {}
    for res in group_results:
        d = res["diff"]
        if d["status"] != "ok":
            continue
        for nf in d["new_mixin_failures"]:
            mod_id = nf["mod_id"]
            slug = mod_id_to_slug.get(mod_id, mod_id)
            is_render = slug in render_slugs or res["category"] == "render"
            key = ("mixin", slug, nf["mixin_class"], nf["target_class"], nf["message"][:120])
            if key not in unique_new_failures:
                static_rows = static_by_mixin_target.get((nf["mixin_class"], nf["target_class"]), [])
                unique_new_failures[key] = {
                    "kind": "mixin_failure",
                    "groups": [res["name"]],
                    "mod_id": mod_id,
                    "mod_slug": slug,
                    "is_render_mod": is_render,
                    "config": nf["config"],
                    "mixin_class": nf["mixin_class"],
                    "target_class": nf["target_class"],
                    "target_hint": extract_target_method_from_msg(nf["target_class"], nf["message"]),
                    "exception": nf["exception"],
                    "message": nf["message"],
                    "static_verdicts": sorted({r["verdict"] for r in static_rows}),
                    "static_methods": sorted({r["method_inter"] for r in static_rows}),
                }
            elif res["name"] not in unique_new_failures[key]["groups"]:
                unique_new_failures[key]["groups"].append(res["name"])

        for nl in d["new_load_errors"]:
            msg = nl.get("root_message") or nl.get("message", "")
            # Extract mixin class & mod from message if present
            m_mod = re.search(r"from mod ([a-zA-Z0-9_-]+)", msg)
            mod_id = m_mod.group(1) if m_mod else nl.get("mods", "")
            slug = mod_id_to_slug.get(mod_id, mod_id)
            is_render = slug in render_slugs or res["category"] == "render"
            key = ("load", slug, nl["target_class"], nl.get("root_kind", nl["kind"]), msg[:120])
            if key not in unique_new_failures:
                unique_new_failures[key] = {
                    "kind": "load_error",
                    "groups": [res["name"]],
                    "mod_id": mod_id,
                    "mod_slug": slug,
                    "is_render_mod": is_render,
                    "config": "",
                    "mixin_class": "",
                    "target_class": nl["target_class"],
                    "target_hint": extract_target_method_from_msg(nl["target_class"], msg),
                    "exception": nl.get("root_kind", nl["kind"]),
                    "message": msg,
                    "static_verdicts": [],
                    "static_methods": [],
                }
            elif res["name"] not in unique_new_failures[key]["groups"]:
                unique_new_failures[key]["groups"].append(res["name"])

    non_render_new = [v for v in unique_new_failures.values() if not v["is_render_mod"]]
    render_new = [v for v in unique_new_failures.values() if v["is_render_mod"]]

    out = {
        "groups": group_results,
        "summary": {
            "groups_total": len(groups),
            "groups_crashed": sum(1 for r in group_results if r["diff"]["status"] != "ok"),
            "unique_new_failures_total": len(unique_new_failures),
            "unique_new_failures_non_render": len(non_render_new),
            "unique_new_failures_render": len(render_new),
        },
        "non_render_new_failures": non_render_new,
        "render_new_failures": render_new,
    }
    OUT_JSON.parent.mkdir(parents=True, exist_ok=True)
    OUT_JSON.write_text(json.dumps(out, indent=2, ensure_ascii=False), encoding="utf-8")

    print("\n================ TOP 100 AUDIT SUMMARY ================")
    print(f"  Groups run:                 {len(groups)} (crashed={out['summary']['groups_crashed']})")
    print(f"  Unique NEW failures (all):  {len(unique_new_failures)}")
    print(f"  Unique NEW (non-render):    {len(non_render_new)}")
    print(f"  Unique NEW (render):        {len(render_new)}")
    print("\n--- NON-RENDER NEW FAILURES ---")
    for i, f in enumerate(non_render_new, start=1):
        print(f"  {i:2d}. [{f['mod_slug']}] {f['target_class']} | {f['target_hint']} | static={f['static_verdicts']} | {f['exception']}: {f['message'][:160]}")
    print("\n--- RENDER NEW FAILURES ---")
    for i, f in enumerate(render_new, start=1):
        print(f"  {i:2d}. [{f['mod_slug']}] {f['target_class']} | {f['target_hint']} | static={f['static_verdicts']} | {f['exception']}: {f['message'][:160]}")
    print(f"\nFull report written to {OUT_JSON}")


if __name__ == "__main__":
    main()
