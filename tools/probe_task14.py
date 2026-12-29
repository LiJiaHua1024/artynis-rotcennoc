"""Task 14 static, Mixin audit, and bytecode probe for Sodium, Indium, Iris, and Forge Embeddium+Oculus.

Runs on GitHub Actions against cached MC 1.20.1 / Forge 47.4.32 / Fabric 0.20.1 and dumps
structured ground-truth reports and javap disassemblies to .cache/probe-task14/.
"""

from __future__ import annotations

import hashlib
import io
import json
import os
import re
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
import zipfile
from collections import Counter
from pathlib import Path

from env_utils import default_max_threads, exe_name, find_jdk17
from run_task10_audit import (
    compile_task10_audit_harness,
    run_single_audit_jvm,
    run_static_classifier,
)
from verify_fabric_api import (
    CACHE,
    FABRIC_API_JAR,
    KERNEL_JAR,
    PATCHES_JAR,
    ROOT,
)

OUT = CACHE / "probe-task14"
DOWNLOADS = CACHE / "downloads"
MODS_DIR = CACHE / "mods"
FORGE_MODS_DIR = CACHE / "task14-forge-mods"
FORGE_LIBS = CACHE / "forge-client" / "libraries"

USERDEV_JAR = DOWNLOADS / "forge-1.20.1-47.4.32-userdev.jar"
UNIVERSAL_JAR = DOWNLOADS / "forge-1.20.1-47.4.32-universal.jar"
FORGE_CLIENT_JAR = FORGE_LIBS / "net/minecraftforge/forge/1.20.1-47.4.32/forge-1.20.1-47.4.32-client.jar"
VANILLA_SRG_CLIENT_JAR = FORGE_LIBS / "net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-srg.jar"

TOP100_LOCK = ROOT / "tools" / "top100_lock.json"
CONFLICTS_PATH = ROOT / "patches" / "conflicts.json"
PATCHES_MIXINS_JSON = ROOT / "patches" / "src" / "main" / "resources" / "artynis_rotcennoc_patches.mixins.json"
PATCHES_JAVA_DIR = ROOT / "patches" / "src" / "main" / "java"

USER_AGENT = "artynis-rotcennoc-tools/0.1 (Task14-RenderProbe)"


def javap_exe() -> str:
    return str(find_jdk17() / "bin" / exe_name("javap"))


def run_javap(jar_paths: list[Path], classes: list[str], flags: list[str] | None = None) -> str:
    if not classes:
        return "<NO CLASSES>\n"
    if flags is None:
        flags = ["-p", "-c"]
    cp = os.pathsep.join(str(p) for p in jar_paths if p.exists())
    cmd = [javap_exe(), *flags, "-cp", cp, *classes]
    proc = subprocess.run(cmd, capture_output=True, text=True, errors="replace")
    out = proc.stdout
    if proc.stderr:
        out += "\n--- STDERR ---\n" + proc.stderr
    return out


def fetch_bytes(url: str, retries: int = 5) -> bytes:
    for attempt in range(retries):
        req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
        try:
            with urllib.request.urlopen(req, timeout=90) as resp:
                return resp.read()
        except (urllib.error.URLError, TimeoutError):
            if attempt == retries - 1:
                raise
            time.sleep(2.0 * (attempt + 1))
    raise RuntimeError(f"Failed to download {url}")


def ensure_top100_mod(slug: str) -> tuple[dict, Path]:
    lock = json.loads(TOP100_LOCK.read_text(encoding="utf-8"))
    entry = next((m for m in lock["top_mods"] if m["slug"] == slug), None)
    if entry is None:
        raise KeyError(f"Slug {slug!r} not found in top100_lock.json")
    dest = MODS_DIR / entry["local_filename"]
    dest.parent.mkdir(parents=True, exist_ok=True)
    if dest.is_file() and dest.stat().st_size > 0:
        actual_sha1 = hashlib.sha1(dest.read_bytes()).hexdigest()
        if actual_sha1 == entry["sha1"]:
            return entry, dest
    data = fetch_bytes(entry["download_url"])
    actual_sha1 = hashlib.sha1(data).hexdigest()
    if actual_sha1 != entry["sha1"]:
        raise RuntimeError(f"SHA1 mismatch for {slug}: expected {entry['sha1']}, got {actual_sha1}")
    dest.write_bytes(data)
    return entry, dest


def ensure_forge_mod_from_modrinth(project_id: str, slug_label: str) -> tuple[dict, Path]:
    """Downloads the latest 1.20.1 Forge version of a Modrinth project."""
    FORGE_MODS_DIR.mkdir(parents=True, exist_ok=True)
    url = (
        f"https://api.modrinth.com/v2/project/{project_id}/version"
        "?loaders=%5B%22forge%22%5D&game_versions=%5B%221.20.1%22%5D"
    )
    versions = json.loads(fetch_bytes(url).decode("utf-8"))
    if not versions:
        raise RuntimeError(f"No 1.20.1 Forge version found for {project_id} ({slug_label})")
    # Prefer release, otherwise first matching version
    chosen = next((v for v in versions if v.get("version_type") == "release"), versions[0])
    primary = next((f for f in chosen["files"] if f.get("primary")), chosen["files"][0])
    dest = FORGE_MODS_DIR / primary["filename"]
    expected_sha1 = primary.get("hashes", {}).get("sha1", "")
    if not (dest.is_file() and expected_sha1 and hashlib.sha1(dest.read_bytes()).hexdigest() == expected_sha1):
        data = fetch_bytes(primary["url"])
        if expected_sha1 and hashlib.sha1(data).hexdigest() != expected_sha1:
            raise RuntimeError(f"SHA1 mismatch downloading {primary['filename']}")
        dest.write_bytes(data)
    d22_hash = hashlib.sha256(project_id.encode("utf-8")).hexdigest()
    meta = {
        "project_id": project_id,
        "slug": slug_label,
        "d22_sha256_prefix": d22_hash[:8],
        "d22_group": "holdout" if d22_hash[0] in "0123" else "public",
        "version_id": chosen["id"],
        "version_number": chosen["version_number"],
        "filename": primary["filename"],
        "download_url": primary["url"],
        "sha1": expected_sha1,
        "sha256": hashlib.sha256(dest.read_bytes()).hexdigest(),
        "size": dest.stat().st_size,
    }
    return meta, dest


def extract_userdev_patches(names: list[str]) -> str:
    parts: list[str] = []
    with zipfile.ZipFile(USERDEV_JAR, "r") as zf:
        all_names = set(zf.namelist())
        for name in names:
            parts.append(f"==================== {name} ====================")
            if name in all_names:
                parts.append(zf.read(name).decode("utf-8", errors="replace"))
            else:
                parts.append("<NOT PRESENT>")
            parts.append("")
    return "\n".join(parts)


def collect_handwritten_patch_targets() -> dict[str, list[str]]:
    """Inspects patches/src/main/java to see which target classes already have handwritten mixins."""
    targets: dict[str, list[str]] = {}
    if not PATCHES_JAVA_DIR.is_dir():
        return targets
    for java_file in sorted(PATCHES_JAVA_DIR.rglob("*.java")):
        src = java_file.read_text(encoding="utf-8", errors="replace")
        m = re.search(r"@Mixin\s*\(([^)]+)\)", src, re.DOTALL)
        tgt = m.group(1).strip() if m else "<no @Mixin>"
        rel = str(java_file.relative_to(PATCHES_JAVA_DIR))
        targets[rel] = [tgt]
    return targets


def _inj_key(inj: dict) -> tuple[str, str, str, str]:
    return (
        inj.get("mixin_class", ""),
        inj.get("handler_name", ""),
        inj.get("handler_desc", ""),
        inj.get("target_class", ""),
    )


def _mf_sig(f: dict) -> tuple[str, str, str, str]:
    return (
        f.get("mod_id", ""),
        f.get("mixin_class", ""),
        f.get("target_class", ""),
        f.get("exception", ""),
    )


def compare_audit_run(
    label: str,
    base_run: dict,
    eng_run: dict,
    target_mod_ids: set[str],
    adapt_on: bool,
) -> dict:
    br = base_run["result"]
    er = eng_run["result"]
    if br is None or er is None:
        return {
            "label": label,
            "error": f"missing result: base_exit={base_run['exit_code']} eng_exit={eng_run['exit_code']}",
            "eng_log_tail": eng_run.get("log_tail", []),
        }

    base_mf_sigs = {_mf_sig(f) for f in br.get("mixin_failures", [])}
    new_mfs = [f for f in er.get("mixin_failures", []) if _mf_sig(f) not in base_mf_sigs]

    base_les = {
        (x["target_class"], x.get("kind", ""), x.get("root_kind", ""))
        for x in br.get("load_errors", [])
        if x.get("kind") not in ("ClassNotFoundException", "OptionalDepMissing")
    }
    new_les = [
        x for x in er.get("load_errors", [])
        if x.get("kind") not in ("ClassNotFoundException", "OptionalDepMissing")
        and (x["target_class"], x.get("kind", ""), x.get("root_kind", "")) not in base_les
    ]
    failed_targets = {x["target_class"] for x in new_les}

    adapt_report = eng_run.get("adapt_report") or {}
    adapted_list = adapt_report.get("adapted", [])
    fallbacks_list = adapt_report.get("fallbacks", [])
    adapted_by_orig: dict[tuple[str, str, str], dict] = {
        (a.get("mixin_class", ""), a.get("handler_name", ""), a.get("target_class", "")): a
        for a in adapted_list
    }

    base_inj_by_key = {_inj_key(x): x for x in br.get("injections", [])}
    eng_inj_by_key = {_inj_key(x): x for x in er.get("injections", [])}
    eng_inj_by_3 = {
        (x.get("mixin_class", ""), x.get("handler_name", ""), x.get("target_class", "")): x
        for x in er.get("injections", [])
    }

    silent_misses: list[dict] = []
    site_changes: list[dict] = []
    baseline_applied_render = 0
    for k, bi in base_inj_by_key.items():
        if target_mod_ids and bi.get("mod_id") not in target_mod_ids:
            continue
        b_sites = int(bi.get("applied_total_sites", 0))
        if b_sites <= 0:
            continue
        baseline_applied_render += 1
        ei = eng_inj_by_key.get(k)
        if ei is None and adapt_on:
            a_rec = adapted_by_orig.get((bi["mixin_class"], bi["handler_name"], bi["target_class"]))
            if a_rec:
                eff_h = a_rec.get("effective_handler_name") or bi["handler_name"]
                eff_d = a_rec.get("effective_handler_desc") or ""
                if eff_d:
                    ei = eng_inj_by_key.get((bi["mixin_class"], eff_h, eff_d, bi["target_class"]))
                if ei is None:
                    ei = eng_inj_by_3.get((bi["mixin_class"], eff_h, bi["target_class"]))
        if ei is None:
            if bi["target_class"] not in failed_targets:
                silent_misses.append({
                    **bi,
                    "baseline_sites": b_sites,
                    "engine_sites": 0,
                    "reason": "missing_in_engine_postapply",
                })
        else:
            e_sites = int(ei.get("applied_total_sites", 0))
            if e_sites == 0:
                silent_misses.append({
                    **bi,
                    "baseline_sites": b_sites,
                    "engine_sites": 0,
                    "reason": "silent_zero_sites",
                })
            elif e_sites != b_sites:
                site_changes.append({
                    **bi,
                    "baseline_sites": b_sites,
                    "engine_sites": e_sites,
                    "baseline_targets": bi.get("applied_target_methods", {}),
                    "engine_targets": ei.get("applied_target_methods", {}),
                })

    return {
        "label": label,
        "exit_code": eng_run["exit_code"],
        "timed_out": eng_run["timed_out"],
        "elapsed_ms": eng_run["elapsed_ms"],
        "baseline_targets": br.get("total_target_classes"),
        "engine_targets": er.get("total_target_classes"),
        "baseline_loaded_ok": br.get("loaded_ok"),
        "engine_loaded_ok": er.get("loaded_ok"),
        "baseline_applied_render_injections": baseline_applied_render,
        "new_mixin_failure_count": len(new_mfs),
        "new_mixin_failures": new_mfs,
        "new_load_error_count": len(new_les),
        "new_load_errors": new_les,
        "silent_miss_count": len(silent_misses),
        "silent_misses": silent_misses,
        "site_count_change_count": len(site_changes),
        "site_count_changes": site_changes,
        "adapted_count": len(adapted_list),
        "adapted": adapted_list,
        "fallback_count": len(fallbacks_list),
        "fallbacks": fallbacks_list,
    }


def part_a_fabric_render_mixin_audit(mod_entries: dict[str, tuple[dict, Path]]) -> None:
    print("[probe14] Part A: Fabric Sodium + Indium + Iris Mixin Audit & Static Classifier...", flush=True)
    max_threads = default_max_threads()
    compile_task10_audit_harness(low_priority=False)

    sodium_e, sodium_p = mod_entries["sodium"]
    indium_e, indium_p = mod_entries["indium"]
    iris_e, iris_p = mod_entries["iris"]

    # 1. Static classifier on sodium, indium, iris
    static_mods = [
        {"slug": "sodium", "project_id": sodium_e["project_id"], "is_render_mod": True},
        {"slug": "indium", "project_id": indium_e["project_id"], "is_render_mod": True},
        {"slug": "iris", "project_id": iris_e["project_id"], "is_render_mod": True},
    ]
    static_paths = {
        sodium_e["project_id"]: sodium_p,
        indium_e["project_id"]: indium_p,
        iris_e["project_id"]: iris_p,
    }
    static_out = OUT / "static_sodium_indium_iris.json"
    static_data = run_static_classifier(static_mods, static_paths, static_out)

    # 2. Runtime Mixin audit (baseline vs engine_off vs engine_adapt_only vs engine_full)
    jars = [FABRIC_API_JAR, sodium_p, indium_p, iris_p]
    base_run = run_single_audit_jvm(
        tag="p14_sii_base", side="client", mod_jars=jars,
        with_engine=False, adapt_on=False, fallback_on=False, strict_errors=False,
        timeout_s=240, max_threads=max_threads,
    )
    off_run = run_single_audit_jvm(
        tag="p14_sii_off", side="client", mod_jars=jars,
        with_engine=True, adapt_on=False, fallback_on=False, strict_errors=False,
        timeout_s=240, max_threads=max_threads,
    )
    adapt_only_run = run_single_audit_jvm(
        tag="p14_sii_adapt_only", side="client", mod_jars=jars,
        with_engine=True, adapt_on=True, fallback_on=False, strict_errors=False,
        timeout_s=240, max_threads=max_threads,
    )
    full_run = run_single_audit_jvm(
        tag="p14_sii_full", side="client", mod_jars=jars,
        with_engine=True, adapt_on=True, fallback_on=True, strict_errors=False,
        timeout_s=240, max_threads=max_threads,
    )

    # Save raw logs into OUT/logs
    logs_dir = OUT / "logs"
    logs_dir.mkdir(parents=True, exist_ok=True)
    for name, r in (
        ("sii_baseline.log", base_run),
        ("sii_engine_off.log", off_run),
        ("sii_engine_adapt_only.log", adapt_only_run),
        ("sii_engine_full.log", full_run),
    ):
        src_log = Path(r["log_file"])
        if src_log.is_file():
            (logs_dir / name).write_bytes(src_log.read_bytes())

    render_mod_ids = {"sodium", "indium", "iris"}
    cmp_off = compare_audit_run("engine_off", base_run, off_run, render_mod_ids, adapt_on=False)
    cmp_adapt_only = compare_audit_run("engine_adapt_only", base_run, adapt_only_run, render_mod_ids, adapt_on=True)
    cmp_full = compare_audit_run("engine_full", base_run, full_run, render_mod_ids, adapt_on=True)

    # Cross-reference with patches/conflicts.json
    conflicts_data = json.loads(CONFLICTS_PATH.read_text(encoding="utf-8"))
    sii_conflicts_active = []
    sii_conflicts_render_only = []
    for c in conflicts_data.get("conflicts", []):
        mods_in_c = set(c.get("mods", []))
        hit = sorted(mods_in_c & render_mod_ids)
        if not hit:
            continue
        item = {
            "method_inter": c["method_inter"],
            "moj_class": c["moj_class"],
            "srg_method": c["srg_method"],
            "desc_moj": c["desc_moj"],
            "active": c.get("active"),
            "render_only": c.get("render_only"),
            "all_mods": c.get("mods", []),
            "render_mods_hit": hit,
            "reason_summary": c.get("reason_summary", ""),
            "render_details": [d for d in c.get("details", []) if d.get("mod") in render_mod_ids],
        }
        if c.get("active"):
            sii_conflicts_active.append(item)
        else:
            sii_conflicts_render_only.append(item)

    handwritten = collect_handwritten_patch_targets()

    matrix = {
        "mods": {
            "sodium": {"version": sodium_e["version_number"], "filename": sodium_e["filename"]},
            "indium": {"version": indium_e["version_number"], "filename": indium_e["filename"]},
            "iris": {"version": iris_e["version_number"], "filename": iris_e["filename"]},
        },
        "conflicts_json_hits": {
            "active_count": len(sii_conflicts_active),
            "render_only_count": len(sii_conflicts_render_only),
            "active": sii_conflicts_active,
            "render_only": sii_conflicts_render_only,
        },
        "handwritten_patches_classes": handwritten,
        "static_summary": {
            "jars_scanned": static_data.get("jars_scanned"),
            "mixin_classes_scanned": static_data.get("mixin_classes_scanned"),
            "total_injections_scanned": static_data.get("total_injections_scanned"),
            "overlap_count": static_data.get("overlap_count"),
            "verdict_counts": dict(Counter(r.get("verdict") for r in static_data.get("findings", []))),
        },
        "static_all_overlaps": static_data.get("findings", []),
        "static_non_unaffected": [
            r for r in static_data.get("findings", [])
            if r.get("verdict") != "UNAFFECTED"
        ],
        "runtime_comparisons": {
            "engine_off": cmp_off,
            "engine_adapt_only": cmp_adapt_only,
            "engine_full": cmp_full,
        },
    }
    (OUT / "mixin_conflict_matrix.json").write_text(json.dumps(matrix, indent=2), encoding="utf-8")

    # Build concise human-readable report
    lines: list[str] = []
    lines.append("================ TASK 14 PART A: SODIUM + INDIUM + IRIS MIXIN CONFLICT MATRIX ================")
    lines.append(f"Mods: sodium={sodium_e['version_number']}, indium={indium_e['version_number']}, iris={iris_e['version_number']}")
    lines.append(f"Static scan: {json.dumps(matrix['static_summary'])}")
    lines.append("")
    lines.append(f"--- 1. patches/conflicts.json hits (active={len(sii_conflicts_active)}, render_only={len(sii_conflicts_render_only)}) ---")
    lines.append("  [ACTIVE (currently kept vanilla or handwritten in patches/)]")
    for c in sii_conflicts_active:
        lines.append(f"    - {c['moj_class']}#{c['srg_method']}{c['desc_moj']}  [{c['method_inter']}]")
        lines.append(f"      mods={c['all_mods']}")
        for d in c["render_details"]:
            lines.append(f"      * {d.get('mod')} {d.get('annotation')} @ {d.get('injection_point')} -> {d.get('reason')}")
    lines.append("  [RENDER_ONLY (NOT kept vanilla; Forge replacement active)]")
    for c in sii_conflicts_render_only:
        lines.append(f"    - {c['moj_class']}#{c['srg_method']}{c['desc_moj']}  [{c['method_inter']}]")
        lines.append(f"      mods={c['all_mods']}")
        for d in c["render_details"]:
            lines.append(f"      * {d.get('mod')} {d.get('annotation')} @ {d.get('injection_point')} -> {d.get('reason')}")

    lines.append("")
    lines.append(f"--- 2. Task10StaticClassifier non-UNAFFECTED ({len(matrix['static_non_unaffected'])} / {len(matrix['static_all_overlaps'])} overlaps) ---")
    for r in matrix["static_non_unaffected"]:
        lines.append(
            f"    - [{r.get('verdict')}/{r.get('failure_category')}] mod={r.get('mod_slug')} "
            f"{r.get('mixin_class')}#{r.get('handler_name')} ({r.get('annotation')}) -> {r.get('method_key')} "
            f"| in_active={r.get('in_active_conflict_list')} | at={r.get('injection_point')} | {r.get('detail')}"
        )

    for cname, cmp_obj in (
        ("3a. Runtime Audit: engine_off (adapt=OFF, fallback=OFF)", cmp_off),
        ("3b. Runtime Audit: engine_adapt_only (adapt=ON, fallback=OFF)", cmp_adapt_only),
        ("3c. Runtime Audit: engine_full (adapt=ON, fallback=ON)", cmp_full),
    ):
        lines.append("")
        lines.append(f"--- {cname} ---")
        lines.append(
            f"  exit={cmp_obj.get('exit_code')} targets={cmp_obj.get('engine_targets')}/{cmp_obj.get('baseline_targets')} "
            f"loaded_ok={cmp_obj.get('engine_loaded_ok')}/{cmp_obj.get('baseline_loaded_ok')} "
            f"render_inj_base={cmp_obj.get('baseline_applied_render_injections')} "
            f"new_mf={cmp_obj.get('new_mixin_failure_count')} new_le={cmp_obj.get('new_load_error_count')} "
            f"silent_miss={cmp_obj.get('silent_miss_count')} site_chg={cmp_obj.get('site_count_change_count')} "
            f"adapted={cmp_obj.get('adapted_count')} fallbacks={cmp_obj.get('fallback_count')}"
        )
        for f in cmp_obj.get("new_mixin_failures", []):
            lines.append(
                f"  [MF] {f.get('mod_id')} {f.get('mixin_class')} -> {f.get('target_class')} "
                f"({f.get('original_action')}) {f.get('exception')}: {f.get('message')}"
            )
        for le in cmp_obj.get("new_load_errors", []):
            lines.append(
                f"  [LE] target={le.get('target_class')} mods={le.get('mods')} "
                f"{le.get('root_kind', le.get('kind'))}: {le.get('root_message') or le.get('message')}"
            )
        for sm in cmp_obj.get("silent_misses", []):
            lines.append(
                f"  [SILENT] {sm.get('mod_id')} {sm.get('mixin_class')}#{sm.get('handler_name')} "
                f"({sm.get('annotation')}, req={sm.get('require')}) -> {sm.get('target_class')} "
                f"base_sites={sm.get('baseline_sites')} eng_sites=0 ({sm.get('reason')}) declared={sm.get('declared_methods')}"
            )
        for sc in cmp_obj.get("site_count_changes", []):
            lines.append(
                f"  [SITES] {sc.get('mod_id')} {sc.get('mixin_class')}#{sc.get('handler_name')} "
                f"({sc.get('annotation')}) -> {sc.get('target_class')} "
                f"base={sc.get('baseline_sites')}({sc.get('baseline_targets')}) -> eng={sc.get('engine_sites')}({sc.get('engine_targets')})"
            )
        for a in cmp_obj.get("adapted", []):
            lines.append(f"  [ADAPTED] {json.dumps(a, ensure_ascii=False)}")
        for fb in cmp_obj.get("fallbacks", []):
            lines.append(f"  [FALLBACK] {json.dumps(fb, ensure_ascii=False)}")

    (OUT / "mixin_conflict_matrix.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"[probe14] Part A complete. Matrix written to {OUT / 'mixin_conflict_matrix.txt'}", flush=True)


def list_jar_classes(jar_path: Path) -> list[str]:
    with zipfile.ZipFile(jar_path, "r") as zf:
        return sorted(n[:-6].replace("/", ".") for n in zf.namelist() if n.endswith(".class"))


def extract_jar_mixin_jsons(jar_path: Path) -> str:
    parts: list[str] = []
    with zipfile.ZipFile(jar_path, "r") as zf:
        for n in sorted(zf.namelist()):
            if n.endswith(".json") and ("mixin" in n.lower() or n == "fabric.mod.json"):
                parts.append(f"--- {jar_path.name}!{n} ---")
                parts.append(zf.read(n).decode("utf-8", errors="replace"))
            elif n == "META-INF/mods.toml":
                parts.append(f"--- {jar_path.name}!{n} ---")
                parts.append(zf.read(n).decode("utf-8", errors="replace"))
            elif n.startswith("META-INF/jars/") and n.endswith(".jar"):
                parts.append(f"--- JiJ embedded jar: {n} ---")
    return "\n".join(parts)


def part_b_bytecode_and_patches(mod_entries: dict[str, tuple[dict, Path]]) -> None:
    print("[probe14] Part B: Extracting Forge patches & Sodium/Indium/Iris bytecode...", flush=True)

    # 1. Forge userdev patches for render & model pipeline
    render_patches = [
        "patches/net/minecraft/client/renderer/block/model/BakedQuad.java.patch",
        "patches/net/minecraft/client/renderer/block/model/FaceBakery.java.patch",
        "patches/net/minecraft/client/renderer/block/model/BlockModel.java.patch",
        "patches/net/minecraft/client/resources/model/ModelBakery.java.patch",
        "patches/net/minecraft/client/resources/model/ModelManager.java.patch",
        "patches/net/minecraft/client/renderer/block/BlockRenderDispatcher.java.patch",
        "patches/net/minecraft/client/renderer/block/ModelBlockRenderer.java.patch",
        "patches/net/minecraft/client/renderer/block/LiquidBlockRenderer.java.patch",
        "patches/net/minecraft/client/renderer/entity/ItemRenderer.java.patch",
        "patches/net/minecraft/client/renderer/ItemBlockRenderTypes.java.patch",
        "patches/net/minecraft/client/renderer/chunk/RenderChunkRegion.java.patch",
        "patches/net/minecraft/client/renderer/chunk/ChunkRenderDispatcher.java.patch",
        "patches/net/minecraft/client/renderer/LevelRenderer.java.patch",
        "patches/net/minecraft/client/renderer/texture/SpriteContents.java.patch",
        "patches/net/minecraft/client/particle/ParticleEngine.java.patch",
        "patches/net/minecraft/client/renderer/ShaderInstance.java.patch",
        "patches/net/minecraft/client/renderer/entity/layers/HumanoidArmorLayer.java.patch",
        "patches/net/minecraft/world/level/biome/Biome.java.patch",
        "patches/com/mojang/blaze3d/platform/Window.java.patch",
    ]
    (OUT / "forge_render_patches.txt").write_text(extract_userdev_patches(render_patches), encoding="utf-8")

    # 2. Forge model API & BakedQuad javap
    forge_jars = [UNIVERSAL_JAR, FORGE_CLIENT_JAR, *sorted(FORGE_LIBS.rglob("*.jar"))]
    forge_api_classes = [
        "net.minecraft.client.renderer.block.model.BakedQuad",
        "net.minecraftforge.client.extensions.IForgeBakedModel",
        "net.minecraftforge.client.model.IDynamicBakedModel",
        "net.minecraftforge.client.model.BakedModelWrapper",
        "net.minecraftforge.client.model.data.ModelData",
        "net.minecraftforge.client.model.data.ModelDataManager",
        "net.minecraftforge.client.ChunkRenderTypeSet",
        "net.minecraftforge.client.extensions.common.IClientItemExtensions",
    ]
    (OUT / "forge_model_api_javap.txt").write_text(
        run_javap(forge_jars, forge_api_classes, ["-p", "-c"]), encoding="utf-8"
    )

    # 3. Sodium bytecode dump (all classes list + key render/mixin classes)
    _, sodium_p = mod_entries["sodium"]
    sodium_classes = list_jar_classes(sodium_p)
    sodium_key = [
        c for c in sodium_classes
        if any(tok in c for tok in (
            "BakedQuadMixin", "ChunkBuilderMeshingTask", "BlockRenderer", "FluidRenderer",
            "WorldRendererMixin", "ChunkBuilderMixin", "SpriteContentsMixin",
            "SpriteContentsInterpolationMixin", "BiomeMixin", "WindowMixin",
            "BlockRenderContext", "BakedChunkModelBuilder", "DefaultChunkRenderer",
            "SodiumWorldRenderer", "ModelQuadFacing", "ModelQuadFlags", "QuadEncoder",
        ))
    ]
    sodium_dump = [
        extract_jar_mixin_jsons(sodium_p),
        f"\n=== ALL SODIUM CLASSES ({len(sodium_classes)}) ===",
        "\n".join(sodium_classes),
        f"\n=== SODIUM KEY CLASSES ({len(sodium_key)}) ===",
        run_javap([sodium_p], sodium_key, ["-p", "-c"]),
    ]
    (OUT / "sodium_bytecode.txt").write_text("\n".join(sodium_dump), encoding="utf-8")

    # 4. Indium bytecode dump (Indium is small; dump all classes!)
    _, indium_p = mod_entries["indium"]
    indium_classes = list_jar_classes(indium_p)
    indium_dump = [
        extract_jar_mixin_jsons(indium_p),
        f"\n=== ALL INDIUM CLASSES ({len(indium_classes)}) ===",
        "\n".join(indium_classes),
        "\n=== INDIUM KEY CLASSES ===",
        run_javap([indium_p], [
            c for c in indium_classes
            if any(tok in c for tok in (
                "TerrainRenderContext", "AbstractBlockRenderContext", "ChunkBuilderMeshingTaskMixin",
                "IndiumRenderer", "VanillaModelEncoder", "BlockRenderInfo", "ItemRenderContext",
                "Indium", "BakedModel", "RenderContext", "Mixin",
            ))
        ], ["-p", "-c"]),
    ]
    (OUT / "indium_bytecode.txt").write_text("\n".join(indium_dump), encoding="utf-8")

    # 5. Iris bytecode dump (conflict mixins + sodium bridge + shadow renderer)
    _, iris_p = mod_entries["iris"]
    iris_classes = list_jar_classes(iris_p)
    iris_key = [
        c for c in iris_classes
        if any(tok in c for tok in (
            "MixinParticleEngine", "MixinLevelRenderer", "MixinShaderInstance",
            "MixinArmorFeatureRenderer", "MixinWindow", "MixinBakedQuad",
            "MixinModelBlockRenderer", "MixinBlockRenderDispatcher",
            "ShadowRenderer", "BlockMaterialMapping", "SodiumTerrainPipeline",
            "IrisChunkProgramOverrides", "IrisChunkShaderInterface",
            "MixinChunkBuilderMeshingTask", "MixinBlockRenderer", "MixinFluidRenderer",
        ))
    ]
    iris_dump = [
        extract_jar_mixin_jsons(iris_p),
        f"\n=== ALL IRIS MIXIN / SODIUM CLASSES ({len([c for c in iris_classes if 'mixin' in c.lower() or 'sodium' in c.lower()])}) ===",
        "\n".join(c for c in iris_classes if "mixin" in c.lower() or "sodium" in c.lower()),
        f"\n=== IRIS KEY CLASSES ({len(iris_key)}) ===",
        run_javap([iris_p], iris_key, ["-p", "-c"]),
    ]
    (OUT / "iris_bytecode.txt").write_text("\n".join(iris_dump), encoding="utf-8")
    print("[probe14] Part B complete.", flush=True)


def part_c_forge_embeddium_oculus() -> None:
    print("[probe14] Part C: Forge Embeddium + Forge Oculus download, Mixin inspection & audit...", flush=True)
    emb_meta, emb_jar = ensure_forge_mod_from_modrinth("sk9rgfiA", "embeddium-forge")
    ocu_meta, ocu_jar = ensure_forge_mod_from_modrinth("GchcoXML", "oculus-forge")

    # Inspect all mixin configs, mods.toml, WindowMixin, and key classes
    dump: list[str] = [
        "================ FORGE EMBEDDIUM + OCULUS METADATA ================",
        json.dumps({"embeddium_forge": emb_meta, "oculus_forge": ocu_meta}, indent=2),
        "\n================ EMBEDDIUM-FORGE CONFIGS ================",
        extract_jar_mixin_jsons(emb_jar),
        "\n================ OCULUS-FORGE CONFIGS ================",
        extract_jar_mixin_jsons(ocu_jar),
    ]

    for label, jp in (("embeddium-forge", emb_jar), ("oculus-forge", ocu_jar)):
        cls_list = list_jar_classes(jp)
        dump.append(f"\n=== {label} MIXIN CLASSES ({len([c for c in cls_list if 'mixin' in c.lower()])}) ===")
        dump.append("\n".join(c for c in cls_list if "mixin" in c.lower()))
        win_cls = [c for c in cls_list if "Window" in c and "Mixin" in c]
        dump.append(f"\n=== {label} Window Mixins ({len(win_cls)}) [javap -v -p] ===")
        dump.append(run_javap([jp], win_cls, ["-v", "-p"]))
        # Also inspect Embeddium's Forge model/BlockRenderer/ChunkBuilderMeshingTask support!
        if label == "embeddium-forge":
            model_cls = [
                c for c in cls_list
                if any(tok in c for tok in (
                    "ChunkBuilderMeshingTask", "BlockRenderer", "BakedQuadMixin",
                    "FabricModelAccess", "ForgeModelAccess", "ModelData", "Indigo", "FabricRenderer",
                ))
            ]
            dump.append(f"\n=== {label} Model/Forge-Bridge Classes ({len(model_cls)}) ===")
            dump.append(run_javap([jp], model_cls[:12], ["-p", "-c"]))

    (OUT / "forge_embeddium_oculus_inspect.txt").write_text("\n".join(dump), encoding="utf-8")

    # Run Task10AuditRunner on Fabric API + Forge Embeddium + Forge Oculus (with Artynis engine_full!)
    # This reveals EVERY Mixin failure across ALL target classes (not just Window.<init>!)
    max_threads = default_max_threads()
    fe_run = run_single_audit_jvm(
        tag="p14_forge_emb_ocu", side="client",
        mod_jars=[FABRIC_API_JAR, emb_jar, ocu_jar],
        with_engine=True, adapt_on=True, fallback_on=True, strict_errors=False,
        timeout_s=240, max_threads=max_threads,
    )
    fe_emb_only = run_single_audit_jvm(
        tag="p14_forge_emb_only", side="client",
        mod_jars=[FABRIC_API_JAR, emb_jar],
        with_engine=True, adapt_on=True, fallback_on=True, strict_errors=False,
        timeout_s=240, max_threads=max_threads,
    )
    logs_dir = OUT / "logs"
    logs_dir.mkdir(parents=True, exist_ok=True)
    for name, r in (("forge_emb_ocu_audit.log", fe_run), ("forge_emb_only_audit.log", fe_emb_only)):
        src_log = Path(r["log_file"])
        if src_log.is_file():
            (logs_dir / name).write_bytes(src_log.read_bytes())

    audit_summary = {
        "embeddium_forge": emb_meta,
        "oculus_forge": ocu_meta,
        "forge_emb_only": {
            "exit_code": fe_emb_only["exit_code"],
            "timed_out": fe_emb_only["timed_out"],
            "result_summary": {
                k: fe_emb_only["result"].get(k)
                for k in (
                    "total_configs", "total_target_classes", "loaded_ok",
                    "mixin_failure_count", "non_cnfe_load_error_count", "audit_top_exception",
                )
            } if fe_emb_only["result"] else None,
            "mixin_failures": (fe_emb_only["result"] or {}).get("mixin_failures", []),
            "non_cnfe_load_errors": [
                x for x in (fe_emb_only["result"] or {}).get("load_errors", [])
                if x.get("kind") not in ("ClassNotFoundException", "OptionalDepMissing")
            ],
            "adapt_report": fe_emb_only.get("adapt_report"),
            "log_tail": fe_emb_only.get("log_tail", []),
        },
        "forge_emb_ocu": {
            "exit_code": fe_run["exit_code"],
            "timed_out": fe_run["timed_out"],
            "result_summary": {
                k: fe_run["result"].get(k)
                for k in (
                    "total_configs", "total_target_classes", "loaded_ok",
                    "mixin_failure_count", "non_cnfe_load_error_count", "audit_top_exception",
                )
            } if fe_run["result"] else None,
            "mixin_failures": (fe_run["result"] or {}).get("mixin_failures", []),
            "non_cnfe_load_errors": [
                x for x in (fe_run["result"] or {}).get("load_errors", [])
                if x.get("kind") not in ("ClassNotFoundException", "OptionalDepMissing")
            ],
            "adapt_report": fe_run.get("adapt_report"),
            "log_tail": fe_run.get("log_tail", []),
        },
    }
    (OUT / "forge_embeddium_oculus_audit.json").write_text(json.dumps(audit_summary, indent=2), encoding="utf-8")
    print("[probe14] Part C complete.", flush=True)


def part_d_quick_extras() -> None:
    """Fast (~30s) targeted bytecode/patch dump for remaining Task 14 root causes."""
    print("[probe14] Part D: Quick extras (Embeddium ShaderLoader, KnotClassLoader, Iris/Oculus patches)...", flush=True)
    OUT.mkdir(parents=True, exist_ok=True)
    _, iris_jar = ensure_top100_mod("iris")
    _, emb_jar = ensure_forge_mod_from_modrinth("sk9rgfiA", "embeddium-forge")
    _, ocu_jar = ensure_forge_mod_from_modrinth("GchcoXML", "oculus-forge")

    lines: list[str] = []
    lines.append("=== 1. EMBEDDIUM-FORGE SHADER ENTRIES & ShaderLoader BYTECODE ===")
    with zipfile.ZipFile(emb_jar) as zf:
        shader_entries = sorted(n for n in zf.namelist() if "shader" in n.lower())
        lines.append(f"Shader-related entries in {emb_jar.name} ({len(shader_entries)}):")
        lines.extend("  " + s for s in shader_entries)
    lines.append("\n--- javap me.jellysquid.mods.sodium.client.gl.shader.ShaderLoader ---")
    lines.append(run_javap([emb_jar], ["me.jellysquid.mods.sodium.client.gl.shader.ShaderLoader"], ["-p", "-c"]))

    fabric_loader_jars = sorted((CACHE / "fabric-client" / "libraries").rglob("fabric-loader-*.jar"))
    if fabric_loader_jars:
        lines.append(f"\n=== 2. FABRIC LOADER KnotClassLoader ({fabric_loader_jars[0].name}) ===")
        lines.append(run_javap(
            [fabric_loader_jars[0]],
            [
                "net.fabricmc.loader.impl.launch.knot.KnotClassLoader",
                "net.fabricmc.loader.impl.launch.knot.KnotClassDelegate",
            ],
            ["-p", "-c"],
        ))

    lines.append("\n=== 3. FORGE PATCHES: ElytraLayer & EntityRenderer ===")
    with zipfile.ZipFile(USERDEV_JAR) as zf:
        for patch_name in (
            "patches/net/minecraft/client/renderer/entity/layers/ElytraLayer.java.patch",
            "patches/net/minecraft/client/renderer/entity/EntityRenderer.java.patch",
        ):
            lines.append(f"\n--- {patch_name} ---")
            if patch_name in zf.namelist():
                lines.append(zf.read(patch_name).decode("utf-8", errors="replace"))
            else:
                lines.append("<NOT FOUND>")

    lines.append("\n=== 4. IRIS MIXINS: ElytraLayer, EntityRenderer, HumanoidArmorLayer, ItemBlockRenderTypes ===")
    lines.append(run_javap(
        [iris_jar],
        [
            "net.irisshaders.iris.mixin.entity_render_context.MixinElytraLayer",
            "net.irisshaders.iris.mixin.entity_render_context.MixinEntityRenderer",
            "net.irisshaders.iris.mixin.entity_render_context.MixinHumanoidArmorLayer",
            "net.irisshaders.iris.mixin.MixinItemBlockRenderTypes",
            "net.irisshaders.iris.mixin.shadows.MixinLevelRenderer",
        ],
        ["-p", "-c", "-v"],
    ))

    lines.append("\n=== 5. OCULUS ShadowRenderer / MixinLevelRenderer ===")
    ocu_classes = list_jar_classes(ocu_jar)
    ocu_shadow = [c for c in ocu_classes if c.endswith(".ShadowRenderer") or c.endswith("shadows.MixinLevelRenderer") or "ForgeHooksClient" in c]
    lines.append(f"Matched Oculus classes: {ocu_shadow}")
    lines.append(run_javap([ocu_jar], ocu_shadow, ["-p", "-c"]))

    (OUT / "task14_quick_extras.txt").write_text("\n".join(lines), encoding="utf-8")
    print(f"[probe14] Part D complete -> {OUT / 'task14_quick_extras.txt'}", flush=True)


def main() -> None:
    if "--quick-extras" in sys.argv[1:]:
        part_d_quick_extras()
        return
    OUT.mkdir(parents=True, exist_ok=True)
    mod_entries = {
        slug: ensure_top100_mod(slug)
        for slug in ("sodium", "indium", "iris", "embeddium")
    }
    part_a_fabric_render_mixin_audit(mod_entries)
    part_b_bytecode_and_patches(mod_entries)
    part_c_forge_embeddium_oculus()

    print(f"[probe14] All parts complete. Files in {OUT}:", flush=True)
    for p in sorted(OUT.rglob("*")):
        if p.is_file():
            print(f"  {str(p.relative_to(OUT)):48s} {p.stat().st_size:10d} bytes", flush=True)


if __name__ == "__main__":
    main()
