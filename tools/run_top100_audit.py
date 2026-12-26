"""Grouped baseline vs engine Mixin audit across all 100 Modrinth 1.20.1 Fabric mods + Fabric API.

Supports:
  - Single-machine execution (local default: parallel=1, max-threads=2, low-priority; requires --allow-local-full)
  - Sharded execution: --shard <index>/<total> [--out <shard-json>]
  - Strict shard merge: --merge-dir <dir> --expected-shards <total> [--out <merged-json>]
    (fails if any shard is missing, unreadable, empty, or omits any expected group, or if checks fail)
"""

from __future__ import annotations

import argparse
import concurrent.futures
import io
import json
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile
from pathlib import Path

from env_utils import (
    default_low_priority,
    default_max_threads,
    parse_shard,
    require_explicit_local_full,
    select_shard_items,
)
from verify_fabric_api import (
    CACHE,
    FABRIC_API_JAR,
    ROOT,
    compile_audit_harness,
    diff_baseline_vs_engine,
    run_single_audit,
)

MODRINTH_MANIFEST = CACHE / "modrinth_top100.json"
TOP100_LOCK = ROOT / "tools" / "top100_lock.json"
DEPS_DIR = CACHE / "mods-deps"
STATIC_OVERLAP_PATH = CACHE / "analysis" / "static_overlap.json"
RUNTIME_CONFLICTS_PATH = ROOT / "patches" / "runtime_conflicts.json"
OUT_JSON = CACHE / "analysis" / "top100_audit_results.json"
SHARDS_DEFAULT_DIR = CACHE / "analysis" / "top100-shards"

USER_AGENT = "artynis-rotcennoc-tools/0.1"

EXTERNAL_DEP_PROJECTS = {
    "silk-all": ("aTaCgKLW", "silk"),
    "glitchcore": ("s3dmwKy5", "glitchcore"),
    "mezz_config": ("7tEfOcA7", "mezz-config"),
}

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


def resolve_mod_jar_path(raw_path: str, fallback_dir: Path) -> Path:
    p = Path(raw_path)
    if p.exists():
        return p
    base = raw_path.replace("\\", "/").rsplit("/", 1)[-1]
    cand = fallback_dir / base
    if cand.exists():
        return cand
    return p


def ensure_external_deps() -> dict[str, Path]:
    DEPS_DIR.mkdir(parents=True, exist_ok=True)
    index_path = DEPS_DIR / "deps_index.json"
    index: dict[str, str] = json.loads(index_path.read_text(encoding="utf-8")) if index_path.exists() else {}
    lock_deps: dict[str, dict] = {}
    if TOP100_LOCK.exists():
        lock_deps = json.loads(TOP100_LOCK.read_text(encoding="utf-8")).get("external_deps", {})

    result: dict[str, Path] = {}
    changed = False
    for dep_id, (proj_id, label) in EXTERNAL_DEP_PROJECTS.items():
        if dep_id in index:
            p = resolve_mod_jar_path(index[dep_id], DEPS_DIR)
            if p.exists():
                result[dep_id] = p
                continue
        if dep_id in lock_deps:
            dep_meta = lock_deps[dep_id]
            dest = DEPS_DIR / dep_meta["local_filename"]
            download_file(dep_meta["download_url"], dest)
            index[dep_id] = str(dest)
            result[dep_id] = dest
            changed = True
            print(f"[deps] Downloaded pinned {dep_id} -> {dest.name}", flush=True)
            continue

        params = urllib.parse.urlencode({"loaders": json.dumps(["fabric"]), "game_versions": json.dumps(["1.20.1"])})
        versions = fetch_json(f"https://api.modrinth.com/v2/project/{proj_id}/version?{params}")
        if not versions:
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

    for m in top_mods:
        p = resolve_mod_jar_path(m["local_path"], CACHE / "mods")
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

    num_nr_groups = 6
    nr_buckets: list[list[str]] = [[] for _ in range(num_nr_groups)]
    for idx, slug in enumerate(non_render_slugs):
        placed = False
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


def run_group(group: dict, max_threads: int, low_priority: bool) -> dict:
    name = group["name"]
    side = group["side"]
    jars = group["jars"]
    base = run_single_audit(
        f"top100_{name}", side, jars, with_engine=False, timeout_s=240,
        max_threads=max_threads, low_priority=low_priority,
    )
    eng = run_single_audit(
        f"top100_{name}", side, jars, with_engine=True, timeout_s=240,
        max_threads=max_threads, low_priority=low_priority,
    )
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


def summarize_group_results(group_results: list[dict], top_mods: list[dict]) -> dict:
    mod_id_to_slug: dict[str, str] = {}
    render_slugs = {m["slug"] for m in top_mods if m["is_render_mod"]}
    if FABRIC_API_JAR.exists():
        _, fapi_ids = collect_mod_ids_from_jar(FABRIC_API_JAR)
        for fid in fapi_ids:
            mod_id_to_slug[fid] = "fabric-api"
    for m in top_mods:
        p = resolve_mod_jar_path(m["local_path"], CACHE / "mods")
        if p.exists():
            fmj, all_ids = collect_mod_ids_from_jar(p)
            if fmj:
                mod_id_to_slug[fmj["id"]] = m["slug"]
            for nid in all_ids:
                mod_id_to_slug.setdefault(nid, m["slug"])

    static_by_mixin_target: dict[tuple[str, str], list[dict]] = {}
    if STATIC_OVERLAP_PATH.exists():
        static_overlap = json.loads(STATIC_OVERLAP_PATH.read_text(encoding="utf-8"))
        for row in static_overlap:
            mc = row["mixin_class"].replace("/", ".")
            tc = row["method_inter"].split("#", 1)[0].replace("/", ".")
            static_by_mixin_target.setdefault((mc, tc), []).append(row)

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

    return {
        "groups": group_results,
        "summary": {
            "groups_total": len(group_results),
            "groups_crashed": sum(1 for r in group_results if r["diff"]["status"] != "ok"),
            "unique_new_failures_total": len(unique_new_failures),
            "unique_new_failures_non_render": len(non_render_new),
            "unique_new_failures_render": len(render_new),
        },
        "non_render_new_failures": non_render_new,
        "render_new_failures": render_new,
    }


def merge_shards(merge_dir: Path, expected_shards: int, out_path: Path, expected_group_names: list[str] | None = None) -> dict:
    errors: list[str] = []
    if expected_shards < 1:
        errors.append(f"expected_shards must be >= 1, got {expected_shards}")

    merged_groups: list[dict] = []
    seen_group_names: set[str] = set()
    declared_all_names: list[str] | None = expected_group_names
    found_shards = 0

    for idx in range(1, expected_shards + 1):
        shard_file = merge_dir / f"shard-{idx}-of-{expected_shards}.json"
        if not shard_file.exists():
            errors.append(f"Missing shard file: {shard_file.name}")
            continue
        raw_text = shard_file.read_text(encoding="utf-8", errors="replace").strip()
        if not raw_text:
            errors.append(f"Empty shard file: {shard_file.name}")
            continue
        try:
            payload = json.loads(raw_text)
        except json.JSONDecodeError as exc:
            errors.append(f"Corrupt JSON in {shard_file.name}: {exc}")
            continue

        if payload.get("shard_index") != idx or payload.get("shard_total") != expected_shards:
            errors.append(
                f"Shard metadata mismatch in {shard_file.name}: "
                f"got {payload.get('shard_index')}/{payload.get('shard_total')}, expected {idx}/{expected_shards}"
            )
            continue

        found_shards += 1
        all_names = payload.get("all_group_names")
        if isinstance(all_names, list):
            if declared_all_names is None:
                declared_all_names = list(all_names)
            elif list(all_names) != declared_all_names:
                errors.append(f"Shard {idx}/{expected_shards} disagrees on all_group_names")

        expected_in_shard = payload.get("expected_group_names")
        shard_groups = payload.get("groups")
        if not isinstance(shard_groups, list):
            errors.append(f"Shard {idx}/{expected_shards} has invalid 'groups' field")
            continue

        actual_shard_names = [g.get("name") for g in shard_groups if isinstance(g, dict)]
        if isinstance(expected_in_shard, list) and sorted(actual_shard_names) != sorted(expected_in_shard):
            errors.append(
                f"Shard {idx}/{expected_shards} group mismatch: expected={expected_in_shard}, actual={actual_shard_names}"
            )

        for g in shard_groups:
            gname = g.get("name")
            if gname in seen_group_names:
                errors.append(f"Duplicate group across shards: {gname}")
                continue
            seen_group_names.add(gname)
            merged_groups.append(g)

    if declared_all_names is None:
        errors.append("No valid shard reported all_group_names")
    else:
        missing = sorted(set(declared_all_names) - seen_group_names)
        extra = sorted(seen_group_names - set(declared_all_names))
        if missing:
            errors.append(f"Missing mod audit groups across shards: {missing}")
        if extra:
            errors.append(f"Unexpected mod audit groups across shards: {extra}")
        order_idx = {name: i for i, name in enumerate(declared_all_names)}
        merged_groups.sort(key=lambda g: order_idx.get(g["name"], 9999))

    top_mods: list[dict] = []
    if MODRINTH_MANIFEST.exists():
        top_mods = json.loads(MODRINTH_MANIFEST.read_text(encoding="utf-8")).get("top_mods", [])
    elif TOP100_LOCK.exists():
        lock = json.loads(TOP100_LOCK.read_text(encoding="utf-8"))
        top_mods = [{**m, "local_path": str(CACHE / "mods" / m["local_filename"])} for m in lock.get("top_mods", [])]

    out = summarize_group_results(merged_groups, top_mods)
    rt_count = 0
    if RUNTIME_CONFLICTS_PATH.exists():
        rt_count = len(json.loads(RUNTIME_CONFLICTS_PATH.read_text(encoding="utf-8")))
    if out["summary"]["groups_crashed"] != 0:
        errors.append(f"{out['summary']['groups_crashed']} mod group(s) crashed")
    if out["summary"]["unique_new_failures_non_render"] != 0:
        errors.append(f"{out['summary']['unique_new_failures_non_render']} unrecorded non-render failure(s) remain")
    if rt_count > 20:
        errors.append(f"D8 threshold exceeded: {rt_count} runtime conflicts (> 20)")

    out["merge"] = {
        "expected_shards": expected_shards,
        "found_shards": found_shards,
        "passed": len(errors) == 0,
        "errors": errors,
    }
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(out, indent=2, ensure_ascii=False), encoding="utf-8")

    print("\n================ TOP 100 AUDIT MERGE SUMMARY ================")
    print(f"  Shards found:               {found_shards} / {expected_shards}")
    print(f"  Groups merged:              {out['summary']['groups_total']} (crashed={out['summary']['groups_crashed']})")
    print(f"  Unique NEW (non-render):    {out['summary']['unique_new_failures_non_render']}")
    print(f"  Unique NEW (render):        {out['summary']['unique_new_failures_render']}")
    print(f"  Merge errors:               {len(errors)}")
    for err in errors:
        print(f"    [FAIL] {err}")
    print(f"  Report written to:          {out_path}")
    return out


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--shard", default="", help="Run a single 1-based shard, e.g. 1/3")
    parser.add_argument("--merge-dir", default="", help="Merge shard-*.json files from this directory")
    parser.add_argument("--expected-shards", type=int, default=0, help="Required with --merge-dir")
    parser.add_argument("--out", default="", help="Output JSON path")
    parser.add_argument("--groups", default="", help="Comma-separated subset of group names (e.g. NR1,SRV_server_mixins)")
    parser.add_argument("--parallel", type=int, default=1, help="Max concurrent group audits (default: 1)")
    parser.add_argument("--max-threads", type=int, default=default_max_threads(), help="Max CPU threads per game JVM")
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    parser.add_argument("--allow-local-full", action="store_true", help="Required locally when auditing all groups without --shard/--groups")
    args = parser.parse_args()

    if args.merge_dir:
        if args.expected_shards < 1:
            print("[FAIL] --merge-dir requires --expected-shards >= 1", file=sys.stderr)
            sys.exit(2)
        out_path = Path(args.out) if args.out else OUT_JSON
        merged = merge_shards(Path(args.merge_dir), args.expected_shards, out_path)
        sys.exit(0 if merged["merge"]["passed"] else 1)

    shard = parse_shard(args.shard)
    explicit_groups = [g.strip() for g in args.groups.split(",") if g.strip()] if args.groups else []
    if shard is None and not explicit_groups:
        require_explicit_local_full(
            args.allow_local_full,
            "tools/run_top100_audit.py (all 9 Top-100 mod groups)",
            hint="Use --shard 1/3 or --groups NR1 for a small local run.",
        )

    compile_audit_harness(low_priority=args.low_priority)
    top_manifest = json.loads(MODRINTH_MANIFEST.read_text(encoding="utf-8"))
    top_mods = top_manifest["top_mods"]
    ext_deps = ensure_external_deps()
    all_groups = build_groups(top_mods, ext_deps)
    all_group_names = [g["name"] for g in all_groups]

    if explicit_groups:
        selected = [g for g in all_groups if g["name"] in explicit_groups]
        missing_names = sorted(set(explicit_groups) - {g["name"] for g in selected})
        if missing_names:
            raise ValueError(f"Unknown --groups names: {missing_names} (valid: {all_group_names})")
    elif shard is not None:
        selected = select_shard_items(all_groups, shard[0], shard[1])
    else:
        selected = all_groups

    workers = max(1, args.parallel)
    shard_tag = f" [shard {shard[0]}/{shard[1]}]" if shard else ""
    print(f"=== RUNNING TOP 100 AUDIT{shard_tag} ({len(selected)}/{len(all_groups)} groups, parallel={workers}) ===", flush=True)
    for g in selected:
        print(f"  {g['name']:18s} [{g['side']:6s}] primary={len(g['primary_slugs']):2d}, +deps={len(g['added_dep_slugs'])}, +ext={g['external_deps']}", flush=True)

    group_results: list[dict] = []
    if workers == 1:
        for g in selected:
            res = run_group(g, args.max_threads, args.low_priority)
            group_results.append(res)
            _log_group_done(res)
    else:
        with concurrent.futures.ThreadPoolExecutor(max_workers=workers) as pool:
            futs = [pool.submit(run_group, g, args.max_threads, args.low_priority) for g in selected]
            for fut in futs:
                res = fut.result()
                group_results.append(res)
                _log_group_done(res)

    out = summarize_group_results(group_results, top_mods)
    if shard is not None:
        shard_payload = {
            "schema_version": 1,
            "shard_index": shard[0],
            "shard_total": shard[1],
            "all_group_names": all_group_names,
            "expected_group_names": [g["name"] for g in selected],
            **out,
        }
        out_path = Path(args.out) if args.out else (SHARDS_DEFAULT_DIR / f"shard-{shard[0]}-of-{shard[1]}.json")
        out_path.parent.mkdir(parents=True, exist_ok=True)
        out_path.write_text(json.dumps(shard_payload, indent=2, ensure_ascii=False), encoding="utf-8")
        print(f"Shard {shard[0]}/{shard[1]} report written to {out_path}", flush=True)
        if out["summary"]["groups_crashed"] != 0 or out["summary"]["unique_new_failures_non_render"] != 0:
            sys.exit(1)
        return

    out_path = Path(args.out) if args.out else OUT_JSON
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(out, indent=2, ensure_ascii=False), encoding="utf-8")

    print("\n================ TOP 100 AUDIT SUMMARY ================")
    print(f"  Groups run:                 {len(selected)} (crashed={out['summary']['groups_crashed']})")
    print(f"  Unique NEW failures (all):  {out['summary']['unique_new_failures_total']}")
    print(f"  Unique NEW (non-render):    {out['summary']['unique_new_failures_non_render']}")
    print(f"  Unique NEW (render):        {out['summary']['unique_new_failures_render']}")
    print("\n--- NON-RENDER NEW FAILURES ---")
    for i, f in enumerate(out["non_render_new_failures"], start=1):
        print(f"  {i:2d}. [{f['mod_slug']}] {f['target_class']} | {f['target_hint']} | static={f['static_verdicts']} | {f['exception']}: {f['message'][:160]}")
    print("\n--- RENDER NEW FAILURES ---")
    for i, f in enumerate(out["render_new_failures"], start=1):
        print(f"  {i:2d}. [{f['mod_slug']}] {f['target_class']} | {f['target_hint']} | static={f['static_verdicts']} | {f['exception']}: {f['message'][:160]}")
    print(f"\nFull report written to {out_path}")

    if out["summary"]["groups_crashed"] != 0 or out["summary"]["unique_new_failures_non_render"] != 0:
        sys.exit(1)


def _log_group_done(res: dict) -> None:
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


if __name__ == "__main__":
    main()
