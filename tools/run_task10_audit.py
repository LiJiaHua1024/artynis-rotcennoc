"""Task 10 sharded Mixin audit & static conflict measurement runner (Modrinth ranks 101..400).

Features:
  - Strict D24 split isolation: `--split exam` is refused unless `--allow-exam --frozen-commit <sha>` is given.
  - Verifies SHA-256 of every downloaded mod and dependency jar against tools/task10_mods_lock.json.
  - Runs symmetric pure-Fabric baseline vs Fabric+Artynis audits via Task10AuditLauncher/Runner/Extension,
    capturing BOTH explicit Mixin errors/crashes AND silent require=0 misses & call-site count changes.
  - Automatic recursive crash bisection (Criterion 1): if any group crashes, times out, or hits a fatal
    target class load error on baseline or engine, splits recursively down to individual mods so every
    single mod receives an exact conclusion (PASS, FAIL with root cause, or EXCLUDED with pure-Fabric
    baseline failure reason) and no broken mod ever blocks its groupmates.
  - Supplements runtime audit with PilotAnalyzer-equivalent static analysis (Task10StaticClassifier) to
    detect injections that succeeded on both sides but landed at a different bytecode position.
  - Strict shard merge validating 100% coverage of the split with detailed failure-type breakdown.
"""

from __future__ import annotations

import argparse
import hashlib
import io
import json
import os
import re
import shutil
import subprocess
import sys
import time
import urllib.error
import urllib.request
import zipfile
from collections import Counter
from pathlib import Path

from env_utils import (
    default_low_priority,
    default_max_threads,
    java17_exe,
    javac17_exe,
    jvm_thread_limit_args,
    parse_shard,
    require_explicit_local_full,
    select_shard_items,
)
from verify_fabric_api import (
    CACHE,
    FABRIC_API_JAR,
    KERNEL_JAR,
    PATCHES_JAR,
    ROOT,
    get_fabric_classpath,
)

LOCK_PATH = ROOT / "tools" / "task10_mods_lock.json"
CONFLICTS_PATH = ROOT / "patches" / "conflicts.json"
MANIFEST_PATH = ROOT / "patches" / "manifest.json"
JAVA_DIR = ROOT / "tools" / "java"
MODS_DIR = CACHE / "task10-mods"
DEPS_DIR = CACHE / "task10-deps"
BUILD_LAUNCHER = CACHE / "tools-build" / "task10-audit-launcher"
BUILD_AGENT = CACHE / "tools-build" / "task10-audit-agent"
BUILD_STATIC = CACHE / "tools-build" / "task10-static-classifier"
OUT_BASE = CACHE / "analysis" / "task10"
LOGS_BASE = CACHE / "logs" / "task10"

USER_AGENT = "artynis-rotcennoc-tools/0.1 (Task10-Audit)"


def download_verified(url: str, dest: Path, expected_sha256: str, retries: int = 5) -> Path:
    dest.parent.mkdir(parents=True, exist_ok=True)
    if dest.is_file() and dest.stat().st_size > 0:
        if hashlib.sha256(dest.read_bytes()).hexdigest() == expected_sha256:
            return dest
    for attempt in range(retries):
        req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
        try:
            with urllib.request.urlopen(req, timeout=90) as resp:
                data = resp.read()
            actual = hashlib.sha256(data).hexdigest()
            if actual != expected_sha256:
                raise RuntimeError(f"SHA256 mismatch for {dest.name}: expected {expected_sha256}, got {actual}")
            tmp = dest.with_suffix(dest.suffix + ".part")
            tmp.write_bytes(data)
            tmp.replace(dest)
            return dest
        except (urllib.error.URLError, TimeoutError):
            if attempt == retries - 1:
                raise
            time.sleep(2.0 * (attempt + 1))
    raise RuntimeError(f"Failed download {url}")


def ensure_jars_for_mods(mods: list[dict], deps_catalog: dict[str, dict]) -> tuple[dict[str, Path], dict[str, Path]]:
    mod_paths: dict[str, Path] = {}
    dep_paths: dict[str, Path] = {}
    for m in mods:
        p = download_verified(m["download_url"], MODS_DIR / m["local_filename"], m["sha256"])
        mod_paths[m["project_id"]] = p
        for dpid in m.get("resolved_dep_pids", []):
            if dpid in dep_paths:
                continue
            d = deps_catalog.get(dpid)
            if d is None:
                continue
            # Reuse MODS_DIR if dep is also in mods
            if dpid in mod_paths:
                dep_paths[dpid] = mod_paths[dpid]
            else:
                dp = download_verified(d["download_url"], DEPS_DIR / d["local_filename"], d["sha256"])
                dep_paths[dpid] = dp
    return mod_paths, dep_paths


def jar_has_server_only_mixins(jar_path: Path) -> bool:
    try:
        with zipfile.ZipFile(jar_path, "r") as zf:
            names = set(zf.namelist())
            if "fabric.mod.json" not in names:
                return False
            fmj = json.loads(zf.read("fabric.mod.json").decode("utf-8", errors="replace"), strict=False)
            for el in fmj.get("mixins", []) or []:
                cfg = el if isinstance(el, str) else (el.get("config") if isinstance(el, dict) else None)
                if cfg and cfg in names:
                    cobj = json.loads(zf.read(cfg).decode("utf-8", errors="replace"), strict=False)
                    srv = cobj.get("server")
                    if isinstance(srv, list) and len(srv) > 0:
                        return True
    except Exception:
        return False
    return False


def compile_task10_audit_harness(low_priority: bool) -> None:
    javac = javac17_exe()
    cp_entries, _ = get_fabric_classpath("client")
    cp = os.pathsep.join(cp_entries)

    BUILD_LAUNCHER.mkdir(parents=True, exist_ok=True)
    BUILD_AGENT.mkdir(parents=True, exist_ok=True)

    subprocess.run(
        [javac, "-encoding", "UTF-8", "-cp", cp, "-d", str(BUILD_LAUNCHER),
         str(JAVA_DIR / "Task10AuditLauncher.java")],
        check=True,
    )
    subprocess.run(
        [javac, "-encoding", "UTF-8", "-cp", cp, "-d", str(BUILD_AGENT),
         str(JAVA_DIR / "Task10AuditErrorHandler.java"),
         str(JAVA_DIR / "Task10AuditExtension.java"),
         str(JAVA_DIR / "Task10AuditRunner.java")],
        check=True,
    )


def get_static_classifier_classpath() -> list[str]:
    cp_entries, _ = get_fabric_classpath("client")
    out: list[str] = [str(KERNEL_JAR)]
    seen_names: set[str] = {KERNEL_JAR.name}
    for p in cp_entries:
        name = Path(p).name
        if name not in seen_names:
            seen_names.add(name)
            out.append(p)
    # Add Forge/Nashorn/CoreMods/NightConfig libs needed by PatchEngine (skip ASM to keep Fabric's ASM 9.9)
    forge_libs = CACHE / "forge-client" / "libraries"
    if forge_libs.is_dir():
        for jar in sorted(forge_libs.rglob("*.jar")):
            n = jar.name
            if n.startswith("asm-") or n.startswith("client-1.20.1-") or n.startswith("forge-1.20.1-"):
                continue
            if n not in seen_names:
                seen_names.add(n)
                out.append(str(jar))
    return out


def run_static_classifier(mods: list[dict], mod_paths: dict[str, Path], out_path: Path) -> dict:
    javac = javac17_exe()
    cp_list = get_static_classifier_classpath()
    cp = os.pathsep.join(cp_list)

    BUILD_STATIC.mkdir(parents=True, exist_ok=True)
    subprocess.run(
        [javac, "-encoding", "UTF-8", "-cp", cp, "-d", str(BUILD_STATIC),
         str(JAVA_DIR / "Task10StaticClassifier.java")],
        check=True,
    )

    req_file = out_path.with_suffix(".input.json")
    req_file.parent.mkdir(parents=True, exist_ok=True)
    req_payload = {
        "fabric_api_jar": str(FABRIC_API_JAR),
        "mods": [
            {
                "slug": m["slug"],
                "is_render_mod": bool(m["is_render_mod"]),
                "jar_path": str(mod_paths[m["project_id"]]),
            }
            for m in mods
        ],
    }
    req_file.write_text(json.dumps(req_payload, indent=2), encoding="utf-8")

    cmd = [
        java17_exe(),
        "-Xmx3G",
        f"-Dartynis.cache.dir={CACHE}",
        "-cp", os.pathsep.join([str(BUILD_STATIC), *cp_list]),
        "Task10StaticClassifier",
        str(MANIFEST_PATH),
        str(CONFLICTS_PATH),
        str(req_file),
        str(out_path),
    ]
    subprocess.run(cmd, cwd=ROOT, check=True)
    return json.loads(out_path.read_text(encoding="utf-8"))


def run_single_audit_jvm(
    *,
    tag: str,
    side: str,
    mod_jars: list[Path],
    with_engine: bool,
    adapt_on: bool,
    fallback_on: bool,
    strict_errors: bool,
    timeout_s: int,
    max_threads: int,
) -> dict:
    variant = "engine" if with_engine else "baseline"
    run_dir = CACHE / "task10-runs" / f"{tag}_{side}_{variant}"
    if run_dir.exists():
        shutil.rmtree(run_dir)
    mods_dir = run_dir / "mods"
    mods_dir.mkdir(parents=True, exist_ok=True)

    for jar in mod_jars:
        shutil.copy2(jar, mods_dir / jar.name)
    if with_engine:
        shutil.copy2(KERNEL_JAR, mods_dir / KERNEL_JAR.name)
        shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)

    out_json = OUT_BASE / "raw" / f"{tag}_{side}_{variant}.json"
    adapt_json = OUT_BASE / "raw" / f"{tag}_{side}_{variant}_adapt.json"
    log_file = LOGS_BASE / f"{tag}_{side}_{variant}.log"
    out_json.parent.mkdir(parents=True, exist_ok=True)
    log_file.parent.mkdir(parents=True, exist_ok=True)
    for p in (out_json, adapt_json):
        if p.exists():
            p.unlink()

    cp_entries, meta = get_fabric_classpath(side)
    full_cp = [str(BUILD_LAUNCHER)] + cp_entries

    cmd = [
        java17_exe(),
        "-Xmx3G",
        *jvm_thread_limit_args(max_threads),
        "-Djava.awt.headless=true",
        f"-Djava.library.path={meta['natives_dir']}",
        f"-Dartynis.audit.side={side}",
        f"-Dartynis.audit.out={out_json}",
        f"-Dartynis.audit.agentDir={BUILD_AGENT}",
        f"-Dartynis.audit.strictErrors={'true' if strict_errors else 'false'}",
    ]
    if side == "client":
        cmd.append("-DFabricMcEmu= net.minecraft.client.main.Main ")
    if with_engine:
        cmd.extend([
            f"-Dartynis.cache.dir={CACHE}",
            f"-Dartynis.remapped.dir={run_dir / 'remapped'}",
            f"-Dartynis.manifest.path={MANIFEST_PATH}",
            f"-Dartynis.conflicts.path={CONFLICTS_PATH}",
            f"-Dartynis.audit.collectAll={'false' if strict_errors else 'true'}",
            f"-Dartynis.adapt.enabled={'true' if adapt_on else 'false'}",
            f"-Dartynis.adapt.fallback.enabled={'true' if fallback_on else 'false'}",
            f"-Dartynis.adapt.reportOut={adapt_json}",
        ])

    cmd.extend(["-cp", os.pathsep.join(full_cp), "Task10AuditLauncher"])
    if side == "client":
        cmd.extend([
            "--username", "ArtynisT10",
            "--version", "fabric-loader-0.20.1-1.20.1",
            "--gameDir", str(run_dir),
            "--assetsDir", meta["assets_dir"],
            "--assetIndex", meta["asset_index"],
            "--uuid", "00000000000030009000000000000010",
            "--accessToken", "0",
            "--userType", "legacy",
            "--versionType", "release",
        ])
    else:
        cmd.append("--nogui")

    timed_out = False
    t0 = time.monotonic()
    with log_file.open("w", encoding="utf-8", errors="replace") as lf:
        try:
            proc = subprocess.run(
                cmd,
                cwd=run_dir,
                stdout=lf,
                stderr=subprocess.STDOUT,
                timeout=timeout_s,
            )
            exit_code = proc.returncode
        except subprocess.TimeoutExpired:
            timed_out = True
            exit_code = -9
    elapsed_ms = int((time.monotonic() - t0) * 1000)

    # Clean temporary run_dir to avoid blowing disk space across many shards/bisections
    shutil.rmtree(run_dir, ignore_errors=True)

    result = json.loads(out_json.read_text(encoding="utf-8")) if out_json.is_file() else None
    adapt_report = json.loads(adapt_json.read_text(encoding="utf-8")) if adapt_json.is_file() else None
    tail = _extract_log_error_summary(log_file)
    return {
        "tag": tag,
        "side": side,
        "variant": variant,
        "exit_code": exit_code,
        "timed_out": timed_out,
        "elapsed_ms": elapsed_ms,
        "result": result,
        "adapt_report": adapt_report,
        "log_tail": tail,
        "log_file": str(log_file),
    }


def _extract_log_error_summary(log_file: Path) -> list[str]:
    if not log_file.is_file():
        return []
    lines = log_file.read_text(encoding="utf-8", errors="replace").splitlines()
    picked = [
        ln.strip()
        for ln in lines
        if any(tok in ln for tok in (
            "MIXIN_FAILURE", "Incompatible mods found", "Mod resolution failed",
            "Exception", "Error", "FATAL", "UnsupportedClassVersionError",
            "ArtynisAdapt", "FALLBACK"
        ))
    ]
    if picked:
        return picked[-20:]
    return [ln.strip() for ln in lines[-15:]]


def collect_jars_for_subset(
    mods: list[dict],
    deps_catalog: dict[str, dict],
    mod_paths: dict[str, Path],
    dep_paths: dict[str, Path],
) -> list[Path]:
    jars: list[Path] = [FABRIC_API_JAR]
    seen_pids: set[str] = set()
    seen_top_ids: set[str] = {"fabric-api", "fabric"}
    # Primary mods first so they always win
    for m in mods:
        pid = m["project_id"]
        if pid in seen_pids:
            continue
        seen_pids.add(pid)
        if m.get("fmj_mod_id"):
            seen_top_ids.add(m["fmj_mod_id"])
        jars.append(mod_paths[pid])
    # Required deps next (deduplicated by pid and top-level mod_id)
    for m in mods:
        for dpid in m.get("resolved_dep_pids", []):
            if dpid in seen_pids:
                continue
            d = deps_catalog.get(dpid)
            if d is None or dpid not in dep_paths:
                continue
            top_id = d.get("fmj_mod_id", "")
            if top_id and top_id in seen_top_ids:
                continue
            seen_pids.add(dpid)
            if top_id:
                seen_top_ids.add(top_id)
            jars.append(dep_paths[dpid])
    return jars


def collect_fabric_api_ids() -> set[str]:
    ids: set[str] = {"fabric", "fabric-api"}
    if not FABRIC_API_JAR.is_file():
        return ids
    def _walk(raw: bytes) -> None:
        with zipfile.ZipFile(io.BytesIO(raw), "r") as zf:
            names = zf.namelist()
            if "fabric.mod.json" in names:
                try:
                    fmj = json.loads(zf.read("fabric.mod.json").decode("utf-8", errors="replace"), strict=False)
                    if fmj.get("id"):
                        ids.add(str(fmj["id"]))
                    for p in fmj.get("provides", []) or []:
                        if isinstance(p, str):
                            ids.add(p)
                except Exception:
                    pass
            for n in names:
                if n.startswith("META-INF/jars/") and n.endswith(".jar"):
                    _walk(zf.read(n))
    try:
        _walk(FABRIC_API_JAR.read_bytes())
    except Exception:
        pass
    return ids


def is_baseline_unhealthy(run: dict) -> tuple[bool, str]:
    if run["timed_out"]:
        return True, "baseline timed out"
    if run["exit_code"] != 0 or run["result"] is None:
        return True, f"baseline crashed (exit={run['exit_code']}): {' | '.join(run['log_tail'][-4:])}"
    res = run["result"]
    if res.get("audit_top_exception") and not res.get("audit_top_exception_optional_dep"):
        return True, f"baseline audit_top_exception: {res['audit_top_exception']}"
    if res.get("non_cnfe_load_error_count", 0) > 0:
        le = next(x for x in res["load_errors"] if x.get("kind") not in ("ClassNotFoundException", "OptionalDepMissing"))
        return True, f"baseline load error on {le['target_class']}: {le.get('root_kind', le['kind'])}: {le.get('root_message', le.get('message', ''))[:200]}"
    fatal_mf = [f for f in res.get("mixin_failures", []) if f.get("original_action") == "ERROR"]
    if fatal_mf:
        f0 = fatal_mf[0]
        return True, f"baseline fatal mixin failure {f0['mixin_class']} -> {f0['target_class']}: {f0['exception']}: {f0['message'][:200]}"
    return False, ""


def engine_needs_bisection(base_run: dict, eng_run: dict, strict_errors: bool) -> tuple[bool, str]:
    if eng_run["timed_out"]:
        return True, "engine timed out"
    if eng_run["exit_code"] != 0 or eng_run["result"] is None:
        return True, f"engine crashed (exit={eng_run['exit_code']})"
    br = base_run["result"]
    er = eng_run["result"]
    if er.get("audit_top_exception") and not er.get("audit_top_exception_optional_dep"):
        return True, f"engine audit_top_exception: {er['audit_top_exception']}"
    if er.get("non_cnfe_load_error_count", 0) > br.get("non_cnfe_load_error_count", 0):
        return True, "engine had new non-CNFE class load error(s)"
    if er.get("loaded_ok", 0) < br.get("loaded_ok", 0):
        return True, f"engine loaded fewer target classes ({er.get('loaded_ok')} < {br.get('loaded_ok')})"
    if strict_errors and er.get("mixin_failure_count", 0) > br.get("mixin_failure_count", 0):
        return True, "engine had new mixin failure(s) in strict mode"
    return False, ""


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


def _le_sig(le: dict) -> tuple[str, str, str]:
    return (
        le.get("target_class", ""),
        le.get("kind", ""),
        le.get("root_kind", ""),
    )


def extract_mod_outcomes_from_pair(
    mods: list[dict],
    side: str,
    tag: str,
    base_run: dict,
    eng_run: dict,
    adapt_on: bool,
) -> list[dict]:
    br = base_run["result"]
    er = eng_run["result"]
    assert br is not None

    fapi_ids = collect_fabric_api_ids()

    # Build mod_id -> primary mod slug lookup (excluding bundled Fabric API sub-modules!)
    modid_to_primary: dict[str, str] = {}
    for m in mods:
        top_id = m.get("fmj_mod_id", "")
        if top_id and top_id not in fapi_ids:
            modid_to_primary[top_id] = m["slug"]
        for mid in m.get("fmj_all_ids", []):
            if mid not in fapi_ids:
                modid_to_primary.setdefault(mid, m["slug"])

    # If engine crashed on a solo mod (er is None or non-zero exit), report crash directly
    if er is None or eng_run["exit_code"] != 0 or eng_run["timed_out"]:
        assert len(mods) == 1
        m = mods[0]
        return [{
            "slug": m["slug"],
            "project_id": m["project_id"],
            "rank": m["rank"],
            "split": m["split"],
            "is_render_mod": bool(m["is_render_mod"]),
            "side": side,
            "run_tag": tag,
            "status": "FAIL",
            "excluded_reason": "",
            "engine_crashed": True,
            "engine_crash_is_mixin_conflict": _is_mixin_conflict_crash(eng_run["log_tail"]),
            "crash_detail": f"exit={eng_run['exit_code']} timeout={eng_run['timed_out']} | {' | '.join(eng_run['log_tail'][-6:])}",
            "baseline_injection_count": sum(1 for x in br.get("injections", []) if modid_to_primary.get(x["mod_id"]) == m["slug"] and x["applied_total_sites"] > 0),
            "new_mixin_failures": [],
            "new_load_errors": [],
            "silent_misses": [],
            "site_count_changes": [],
            "dep_new_failures": [],
            "adapt_summary": _extract_adapt_summary(eng_run.get("adapt_report"), modid_to_primary, m["slug"]),
        }]

    base_mf_sigs = {_mf_sig(f) for f in br.get("mixin_failures", [])}
    new_mfs = [f for f in er.get("mixin_failures", []) if _mf_sig(f) not in base_mf_sigs]

    base_le_sigs = {
        _le_sig(x) for x in br.get("load_errors", [])
        if x.get("kind") not in ("ClassNotFoundException", "OptionalDepMissing")
    }
    new_les = [
        x for x in er.get("load_errors", [])
        if x.get("kind") not in ("ClassNotFoundException", "OptionalDepMissing") and _le_sig(x) not in base_le_sigs
    ]

    base_inj_by_key = {_inj_key(x): x for x in br.get("injections", [])}
    eng_inj_by_key = {_inj_key(x): x for x in er.get("injections", [])}
    eng_inj_by_3: dict[tuple[str, str, str], dict] = {
        (x.get("mixin_class", ""), x.get("handler_name", ""), x.get("target_class", "")): x
        for x in er.get("injections", [])
    }

    # Index failed target classes (those that threw in load_errors before postApply ran)
    failed_targets = {x["target_class"] for x in new_les}

    outcomes: list[dict] = []
    for m in mods:
        slug = m["slug"]
        m_ids = {mid for mid in m.get("fmj_all_ids", []) if mid not in fapi_ids}
        if m.get("fmj_mod_id") and m["fmj_mod_id"] not in fapi_ids:
            m_ids.add(m["fmj_mod_id"])

        m_adapt_summary = _extract_adapt_summary(eng_run.get("adapt_report"), modid_to_primary, slug)
        adapted_by_orig: dict[tuple[str, str, str], dict] = {}
        for a in m_adapt_summary.get("adapted", []):
            adapted_by_orig[(a.get("mixin_class", ""), a.get("handler_name", ""), a.get("target_class", ""))] = a

        m_new_mfs = [
            f for f in new_mfs
            if f.get("mod_id") in m_ids and not f.get("mixin_class", "").startswith("net.fabricmc.fabric.mixin.")
        ]
        dep_new_mfs = [
            f for f in new_mfs
            if f.get("mod_id") not in m_ids and not f.get("mixin_class", "").startswith("net.fabricmc.fabric.mixin.")
        ]

        m_new_les = []
        dep_new_les = []
        for le in new_les:
            mods_str = le.get("mods", "")
            le_mods = {x.strip() for x in mods_str.split(",") if x.strip()}
            msg = (le.get("root_message") or "") + " " + (le.get("message") or "")
            attributed_mod = None
            mm = re.search(r"from mod \[?([a-zA-Z0-9_.-]+?)\]?(?=->|\s|$)", msg)
            if mm:
                attributed_mod = mm.group(1)
            if attributed_mod and attributed_mod in m_ids:
                m_new_les.append(le)
            elif not attributed_mod and (le_mods & m_ids):
                m_new_les.append(le)
            elif len(mods) == 1:
                dep_new_les.append(le)

        silent_misses: list[dict] = []
        site_changes: list[dict] = []
        baseline_applied_cnt = 0

        for k, bi in base_inj_by_key.items():
            if bi.get("mod_id") not in m_ids or bi.get("mixin_class", "").startswith("net.fabricmc.fabric.mixin."):
                continue
            b_sites = int(bi.get("applied_total_sites", 0))
            if b_sites <= 0:
                continue
            baseline_applied_cnt += 1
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
                # Target class failed to reach postApply (crashed) -> tracked separately so healthy
                # sibling injections on the same class are never falsely inflated as conflicts.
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
                        "engine_merged_present": bool(ei.get("merged_handler_present")),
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

        fatal_mfs = [f for f in m_new_mfs if f.get("original_action") == "ERROR"]
        dep_fatal_mixin = [
            x for x in dep_new_les
            if _is_mixin_conflict_crash([str(x.get("root_kind", "")), str(x.get("root_message", "")), str(x.get("message", ""))])
        ]
        has_crash = bool(m_new_les or fatal_mfs or (len(mods) == 1 and dep_new_les))
        has_mixin_crash = bool(m_new_les or fatal_mfs or (len(mods) == 1 and dep_fatal_mixin))
        has_any_runtime_issue = bool(has_crash or m_new_mfs or silent_misses or site_changes)
        status = "FAIL" if has_any_runtime_issue else "PASS"

        outcomes.append({
            "slug": slug,
            "project_id": m["project_id"],
            "rank": m["rank"],
            "split": m["split"],
            "is_render_mod": bool(m["is_render_mod"]),
            "side": side,
            "run_tag": tag,
            "status": status,
            "excluded_reason": "",
            "engine_crashed": has_crash,
            "engine_crash_is_mixin_conflict": has_mixin_crash,
            "crash_detail": _summarize_crash(m_new_les, fatal_mfs, dep_new_les),
            "baseline_injection_count": baseline_applied_cnt,
            "new_mixin_failures": m_new_mfs,
            "new_load_errors": m_new_les,
            "silent_misses": silent_misses,
            "site_count_changes": site_changes,
            "dep_new_failures": (dep_new_mfs + dep_new_les) if len(mods) == 1 else [],
            "adapt_summary": m_adapt_summary,
        })
    return outcomes


def _is_mixin_conflict_crash(log_tail: list[str]) -> bool:
    txt = "\n".join(log_tail)
    return any(tok in txt for tok in (
        "InjectionError", "InvalidInjectionException", "MixinApplyError",
        "MixinTransformerError", "InvalidMixinException", "MIXIN_FAILURE"
    ))


def _summarize_crash(new_les: list[dict], fatal_mfs: list[dict], dep_les: list[dict]) -> str:
    if new_les:
        x = new_les[0]
        return f"load_error {x['target_class']}: {x.get('root_kind', x['kind'])}: {str(x.get('root_message') or x.get('message', ''))[:220]}"
    if fatal_mfs:
        f = fatal_mfs[0]
        return f"mixin_error {f['mixin_class']} -> {f['target_class']}: {f['exception']}: {f['message'][:220]}"
    if dep_les:
        x = dep_les[0]
        return f"dep_load_error {x['target_class']}: {x.get('root_kind', x['kind'])}: {str(x.get('root_message') or x.get('message', ''))[:220]}"
    return ""


def _extract_adapt_summary(adapt_report: dict | None, modid_to_primary: dict[str, str], slug: str) -> dict:
    if not adapt_report:
        return {"adapted": [], "fallbacks": [], "run_fallback_methods": []}
    adapted = [a for a in adapt_report.get("adapted", []) if modid_to_primary.get(a.get("mod_id", "")) == slug]
    fallbacks = [fb for fb in adapt_report.get("fallbacks", []) if modid_to_primary.get(fb.get("mod_id", "")) == slug]
    run_fb_set: set[str] = set()
    for fb in adapt_report.get("fallbacks", []):
        if fb.get("method_key"):
            run_fb_set.add(fb["method_key"])
        for rm in fb.get("reverted_methods", []) or []:
            if rm:
                run_fb_set.add(rm)
    return {"adapted": adapted, "fallbacks": fallbacks, "run_fallback_methods": sorted(run_fb_set)}


def audit_mod_subset(
    *,
    mods: list[dict],
    side: str,
    tag: str,
    deps_catalog: dict[str, dict],
    mod_paths: dict[str, Path],
    dep_paths: dict[str, Path],
    adapt_on: bool,
    fallback_on: bool,
    strict_errors: bool,
    timeout_s: int,
    max_threads: int,
) -> list[dict]:
    jars = collect_jars_for_subset(mods, deps_catalog, mod_paths, dep_paths)
    slugs_str = ",".join(m["slug"] for m in mods[:4]) + (f"+{len(mods)-4}" if len(mods) > 4 else "")
    print(f"[t10-audit] {tag} ({side}, n={len(mods)}: {slugs_str}) -> baseline...", flush=True)

    base = run_single_audit_jvm(
        tag=tag, side=side, mod_jars=jars, with_engine=False,
        adapt_on=False, fallback_on=False, strict_errors=False,
        timeout_s=timeout_s, max_threads=max_threads,
    )
    bad_base, base_reason = is_baseline_unhealthy(base)
    if bad_base:
        if len(mods) > 1:
            mid = len(mods) // 2
            print(f"[t10-bisect] {tag} BASELINE failed ({base_reason[:120]}); splitting {len(mods)} -> {mid} + {len(mods)-mid}", flush=True)
            left = audit_mod_subset(
                mods=mods[:mid], side=side, tag=f"{tag}L", deps_catalog=deps_catalog,
                mod_paths=mod_paths, dep_paths=dep_paths, adapt_on=adapt_on,
                fallback_on=fallback_on, strict_errors=strict_errors,
                timeout_s=timeout_s, max_threads=max_threads,
            )
            right = audit_mod_subset(
                mods=mods[mid:], side=side, tag=f"{tag}R", deps_catalog=deps_catalog,
                mod_paths=mod_paths, dep_paths=dep_paths, adapt_on=adapt_on,
                fallback_on=fallback_on, strict_errors=strict_errors,
                timeout_s=timeout_s, max_threads=max_threads,
            )
            return left + right
        m = mods[0]
        print(f"[t10-excluded] {m['slug']} ({side}): {base_reason[:180]}", flush=True)
        return [{
            "slug": m["slug"],
            "project_id": m["project_id"],
            "rank": m["rank"],
            "split": m["split"],
            "is_render_mod": bool(m["is_render_mod"]),
            "side": side,
            "run_tag": tag,
            "status": "EXCLUDED",
            "excluded_reason": base_reason,
            "engine_crashed": False,
            "engine_crash_is_mixin_conflict": False,
            "crash_detail": "",
            "baseline_injection_count": 0,
            "new_mixin_failures": [],
            "new_load_errors": [],
            "silent_misses": [],
            "site_count_changes": [],
            "dep_new_failures": [],
            "adapt_summary": {"adapted": [], "fallbacks": []},
        }]

    print(f"[t10-audit] {tag} ({side}, n={len(mods)}) baseline OK (targets={base['result']['total_target_classes']}, inj={base['result']['observed_injection_count']}) -> engine...", flush=True)
    eng = run_single_audit_jvm(
        tag=tag, side=side, mod_jars=jars, with_engine=True,
        adapt_on=adapt_on, fallback_on=fallback_on, strict_errors=strict_errors,
        timeout_s=timeout_s, max_threads=max_threads,
    )
    need_split, eng_reason = engine_needs_bisection(base, eng, strict_errors)
    if need_split and len(mods) > 1:
        mid = len(mods) // 2
        print(f"[t10-bisect] {tag} ENGINE issue ({eng_reason[:120]}); splitting {len(mods)} -> {mid} + {len(mods)-mid}", flush=True)
        left = audit_mod_subset(
            mods=mods[:mid], side=side, tag=f"{tag}L", deps_catalog=deps_catalog,
            mod_paths=mod_paths, dep_paths=dep_paths, adapt_on=adapt_on,
            fallback_on=fallback_on, strict_errors=strict_errors,
            timeout_s=timeout_s, max_threads=max_threads,
        )
        right = audit_mod_subset(
            mods=mods[mid:], side=side, tag=f"{tag}R", deps_catalog=deps_catalog,
            mod_paths=mod_paths, dep_paths=dep_paths, adapt_on=adapt_on,
            fallback_on=fallback_on, strict_errors=strict_errors,
            timeout_s=timeout_s, max_threads=max_threads,
        )
        return left + right

    outcomes = extract_mod_outcomes_from_pair(mods, side, tag, base, eng, adapt_on)
    fails = sum(1 for o in outcomes if o["status"] == "FAIL")
    print(f"[t10-done]  {tag} ({side}, n={len(mods)}): pass={len(outcomes)-fails} fail={fails}", flush=True)
    return outcomes


def build_initial_groups(mods: list[dict], deps_catalog: dict[str, dict], group_size: int = 8) -> list[dict]:
    # Build breaks/conflicts adjacency
    def all_ids_with_deps(m: dict) -> set[str]:
        s = set(m.get("fmj_all_ids", []))
        if m.get("fmj_mod_id"):
            s.add(m["fmj_mod_id"])
        for dpid in m.get("resolved_dep_pids", []):
            d = deps_catalog.get(dpid)
            if d:
                s |= set(d.get("fmj_all_ids", []))
        return s

    def breaks_ids(m: dict) -> set[str]:
        return set(m.get("fmj_breaks", [])) | set(m.get("fmj_conflicts", []))

    mod_ids_map = {m["slug"]: all_ids_with_deps(m) for m in mods}
    mod_breaks_map = {m["slug"]: breaks_ids(m) for m in mods}

    def incompatible(a: dict, b: dict) -> bool:
        sa, sb = a["slug"], b["slug"]
        if (mod_ids_map[sa] & mod_breaks_map[sb]) or (mod_ids_map[sb] & mod_breaks_map[sa]):
            return True
        return False

    buckets_by_cat: dict[tuple[str, bool], list[dict]] = {}
    for m in mods:
        env = m.get("fmj_environment", "*")
        side = "server" if (env == "server" or m.get("client_side") == "unsupported") else "client"
        buckets_by_cat.setdefault((side, bool(m["is_render_mod"])), []).append(m)

    groups: list[dict] = []
    g_idx = 0
    for (side, is_render), cat_mods in sorted(buckets_by_cat.items()):
        cat_groups: list[list[dict]] = []
        for m in cat_mods:
            placed = False
            for cg in cat_groups:
                if len(cg) >= group_size:
                    continue
                if any(incompatible(m, other) for other in cg):
                    continue
                cg.append(m)
                placed = True
                break
            if not placed:
                cat_groups.append([m])
        prefix = ("R" if is_render else "NR") + ("S" if side == "server" else "C")
        for i, cg in enumerate(cat_groups, start=1):
            g_idx += 1
            groups.append({
                "name": f"{prefix}{i}",
                "side": side,
                "is_render_group": is_render,
                "mods": cg,
            })
    return groups


def classify_failure_type(
    *,
    static_cat: str,
    static_detail: str,
    runtime_msg: str,
    runtime_exc: str,
    annotation: str,
) -> str:
    if static_cat in ("TARGET_DISAPPEARED", "SLICE_DISAPPEARED"):
        return "TARGET_DISAPPEARED_OR_MOVED" if static_cat == "TARGET_DISAPPEARED" else "SLICE_BROKEN"
    if static_cat == "METHOD_REMOVED_OR_RENAMED":
        return "METHOD_REMOVED_OR_SIG_CHANGED"
    if static_cat in ("MATCH_COUNT_CHANGED", "RETURN_COUNT_CHANGED", "ORDINAL_OUT_OF_RANGE", "ORDINAL_SHIFTED", "ORDINAL_SHIFT_RISK"):
        return "MATCH_OR_RETURN_COUNT_CHANGED"
    if static_cat in ("LOCAL_CAPTURE_CHANGED", "LOCAL_VAR_CHANGED"):
        return "LOCAL_VAR_OR_CAPTURE_CHANGED"
    if static_cat == "OVERWRITE":
        return "OVERWRITE_OR_METHOD_COLLISION"

    msg = f"{runtime_exc} {runtime_msg} {static_detail}"
    if "LocalCapture" in msg or "LVT in " in msg or "ModifyVariable" in msg or "Unable to locate local" in msg or "Local variable" in msg or "@Local" in msg:
        return "LOCAL_VAR_OR_CAPTURE_CHANGED"
    if "@Shadow" in msg or "@Accessor" in msg or "shadow field" in msg.lower():
        return "FIELD_OR_SHADOW_CHANGED"
    if "Overwrite" in msg or "already exists" in msg or "@Intrinsic" in msg or annotation == "@Overwrite":
        return "OVERWRITE_OR_METHOD_COLLISION"
    if "before this()" in msg or "super()" in msg or "constructor" in msg.lower() and "before" in msg.lower():
        return "CTOR_DELEGATION_BEFORE_SUPER"
    if "target method" in msg.lower() and ("not found" in msg.lower() or "could not locate" in msg.lower() or "Unable to locate obfuscation mapping" in msg):
        return "METHOD_REMOVED_OR_SIG_CHANGED"
    if "Scanned 0 target" in msg or "succeeded" in msg or "Unable to locate" in msg or "could not be located" in msg:
        return "TARGET_DISAPPEARED_OR_MOVED"
    if "count" in msg.lower() or "ordinal" in msg.lower():
        return "MATCH_OR_RETURN_COUNT_CHANGED"
    return "OTHER_MIXIN_ERROR"


def load_active_conflict_methods() -> set[str]:
    obj = json.loads(CONFLICTS_PATH.read_text(encoding="utf-8"))
    return {
        c["method_inter"]
        for c in obj.get("conflicts", [])
        if c.get("active")
    }


def merge_and_analyze(
    *,
    split: str,
    merge_dir: Path,
    expected_shards: int,
    static_json_path: Path | None,
    baseline_off_json_path: Path | None,
    out_path: Path,
    adapt_on: bool,
    frozen_commit: str,
) -> dict:
    lock = json.loads(LOCK_PATH.read_text(encoding="utf-8"))
    expected_mods = [m for m in lock["mods"] if m["split"] == split]
    expected_slugs = {m["slug"] for m in expected_mods}
    active_conflicts = load_active_conflict_methods()

    errors: list[str] = []
    mod_outcomes: dict[str, dict] = {}
    found_shards = 0

    for idx in range(1, expected_shards + 1):
        sf = merge_dir / f"shard-{idx}-of-{expected_shards}.json"
        if not sf.is_file():
            errors.append(f"Missing shard file: {sf.name}")
            continue
        payload = json.loads(sf.read_text(encoding="utf-8"))
        if payload.get("shard_index") != idx or payload.get("shard_total") != expected_shards:
            errors.append(f"Shard metadata mismatch in {sf.name}")
            continue
        found_shards += 1
        for o in payload.get("mod_outcomes", []):
            slug = o["slug"]
            if slug in mod_outcomes:
                # Merge secondary side (e.g. server-mixin pass on universal mod)
                prev = mod_outcomes[slug]
                if o["status"] == "FAIL":
                    prev["status"] = "FAIL"
                if o.get("engine_crashed"):
                    prev["engine_crashed"] = True
                if o.get("engine_crash_is_mixin_conflict"):
                    prev["engine_crash_is_mixin_conflict"] = True
                prev["new_mixin_failures"].extend(o.get("new_mixin_failures", []))
                prev["new_load_errors"].extend(o.get("new_load_errors", []))
                prev["silent_misses"].extend(o.get("silent_misses", []))
                prev["site_count_changes"].extend(o.get("site_count_changes", []))
                prev["adapt_summary"]["adapted"].extend(o.get("adapt_summary", {}).get("adapted", []))
                prev["adapt_summary"]["fallbacks"].extend(o.get("adapt_summary", {}).get("fallbacks", []))
                prev_rfb = set(prev["adapt_summary"].get("run_fallback_methods", []))
                prev_rfb.update(o.get("adapt_summary", {}).get("run_fallback_methods", []))
                prev["adapt_summary"]["run_fallback_methods"] = sorted(prev_rfb)
            else:
                mod_outcomes[slug] = o

    missing = sorted(expected_slugs - set(mod_outcomes.keys()))
    extra = sorted(set(mod_outcomes.keys()) - expected_slugs)
    if missing:
        errors.append(f"Missing mods across shards ({len(missing)}): {missing[:15]}")
    if extra:
        errors.append(f"Unexpected mods across shards ({len(extra)}): {extra[:15]}")

    static_findings: list[dict] = []
    if static_json_path and static_json_path.is_file():
        static_findings = json.loads(static_json_path.read_text(encoding="utf-8")).get("findings", [])

    # Index static findings by (mod_slug, mixin_class, handler_name, target_class) AND by short mixin suffix
    # so runtime InjectionError messages (which use short mixin names and may fire on subclasses) merge 1:1.
    static_by_key: dict[tuple[str, str, str, str], list[dict]] = {}
    static_by_mod_short_handler: dict[tuple[str, str, str], list[dict]] = {}
    static_by_global_short_handler: dict[tuple[str, str], list[dict]] = {}
    for sf_row in static_findings:
        k = (sf_row["mod_slug"], sf_row["mixin_class"], sf_row["handler_name"], sf_row["target_class"])
        static_by_key.setdefault(k, []).append(sf_row)
        mc = sf_row["mixin_class"]
        # Match any trailing dotted suffix (e.g. "client.entity.FabricClientEntityMixin")
        parts = mc.split(".")
        for i in range(len(parts)):
            suf = ".".join(parts[i:])
            static_by_mod_short_handler.setdefault((sf_row["mod_slug"], suf, sf_row["handler_name"]), []).append(sf_row)
            static_by_global_short_handler.setdefault((suf, sf_row["handler_name"]), []).append(sf_row)

    # Combine runtime + static conflicts for all TESTED (non-excluded) mods,
    # deduplicated by (mod_slug, full_mixin_class, handler_name, handler_desc, canonical_target_class).
    all_conflicts: dict[tuple[str, str, str, str, str], dict] = {}

    def record_conflict(
        *,
        slug: str,
        is_render: bool,
        mixin_class: str,
        handler_name: str,
        handler_desc: str,
        target_class: str,
        target_method: str,
        annotation: str,
        detection_source: str,
        in_conflict_list: bool,
        failure_type: str,
        detail: str,
    ) -> None:
        key = (slug, mixin_class, handler_name, handler_desc, target_class)
        # If handler_desc is empty, merge into an existing entry with the same 4-tuple if unique
        if not handler_desc and key not in all_conflicts:
            matches = [k for k in all_conflicts if k[0] == slug and k[1] == mixin_class and k[2] == handler_name and k[4] == target_class]
            if len(matches) == 1:
                key = matches[0]
        elif handler_desc and key not in all_conflicts:
            empty_key = (slug, mixin_class, handler_name, "", target_class)
            if empty_key in all_conflicts:
                rec = all_conflicts.pop(empty_key)
                rec["handler_desc"] = handler_desc
                all_conflicts[key] = rec
        if key not in all_conflicts:
            all_conflicts[key] = {
                "mod_slug": slug,
                "is_render_mod": is_render,
                "mixin_class": mixin_class,
                "handler_name": handler_name,
                "handler_desc": handler_desc,
                "target_class": target_class,
                "target_method": target_method,
                "annotation": annotation,
                "detection_sources": [detection_source],
                "in_active_conflict_list": in_conflict_list,
                "failure_type": failure_type,
                "detail": detail[:300],
            }
        else:
            rec = all_conflicts[key]
            if detection_source not in rec["detection_sources"]:
                rec["detection_sources"].append(detection_source)
            if in_conflict_list:
                rec["in_active_conflict_list"] = True
            if not rec["target_method"] and target_method:
                rec["target_method"] = target_method
            if not rec["annotation"] and annotation:
                rec["annotation"] = annotation

    tested_slugs = {s for s, o in mod_outcomes.items() if o["status"] != "EXCLUDED"}

    for slug, o in sorted(mod_outcomes.items()):
        if o["status"] == "EXCLUDED":
            continue
        is_render = bool(o["is_render_mod"])

        # 1. Runtime silent misses (only true silent_zero_sites / missing_in_engine_postapply, NOT collateral target_class_failed_load)
        for sm in o.get("silent_misses", []):
            if sm.get("reason") == "target_class_failed_load":
                continue
            if sm.get("mixin_class", "").startswith("net.fabricmc.fabric.mixin."):
                continue
            k4 = (slug, sm["mixin_class"], sm["handler_name"], sm["target_class"])
            srows = static_by_key.get(k4, [])
            in_cl = any(r["in_active_conflict_list"] for r in srows)
            if not in_cl:
                tc_int = sm["target_class"].replace(".", "/")
                for tsig in sm.get("applied_target_methods", {}).keys():
                    if f"{tc_int}#{tsig}" in active_conflicts:
                        in_cl = True
            s_cat = srows[0]["failure_category"] if srows else ""
            s_det = srows[0]["detail"] if srows else ""
            t_meth = srows[0]["target_method"] if srows else (next(iter(sm.get("applied_target_methods", {}).keys()), ""))
            ftype = classify_failure_type(
                static_cat=s_cat, static_detail=s_det,
                runtime_msg=sm.get("reason", ""), runtime_exc="", annotation=sm.get("annotation", ""),
            )
            record_conflict(
                slug=slug, is_render=is_render,
                mixin_class=sm["mixin_class"], handler_name=sm["handler_name"], handler_desc=sm.get("handler_desc", ""),
                target_class=sm["target_class"], target_method=t_meth, annotation=sm.get("annotation", ""),
                detection_source="RUNTIME_SILENT_MISS",
                in_conflict_list=in_cl, failure_type=ftype,
                detail=f"{sm.get('reason')} (base={sm.get('baseline_sites')}->eng=0) {s_det}",
            )

        # 2. Runtime site count changes (excluding Fabric API)
        for sc in o.get("site_count_changes", []):
            if sc.get("mixin_class", "").startswith("net.fabricmc.fabric.mixin."):
                continue
            k4 = (slug, sc["mixin_class"], sc["handler_name"], sc["target_class"])
            srows = static_by_key.get(k4, [])
            in_cl = any(r["in_active_conflict_list"] for r in srows)
            s_cat = srows[0]["failure_category"] if srows else "MATCH_COUNT_CHANGED"
            s_det = srows[0]["detail"] if srows else ""
            t_meth = srows[0]["target_method"] if srows else (next(iter(sc.get("baseline_targets", {}).keys()), ""))
            ftype = classify_failure_type(
                static_cat=s_cat, static_detail=s_det,
                runtime_msg="", runtime_exc="", annotation=sc.get("annotation", ""),
            )
            record_conflict(
                slug=slug, is_render=is_render,
                mixin_class=sc["mixin_class"], handler_name=sc["handler_name"], handler_desc=sc.get("handler_desc", ""),
                target_class=sc["target_class"], target_method=t_meth, annotation=sc.get("annotation", ""),
                detection_source="RUNTIME_SITE_COUNT_CHANGED",
                in_conflict_list=in_cl, failure_type=ftype,
                detail=f"sites {sc.get('baseline_sites')}->{sc.get('engine_sites')} {s_det}",
            )

        # 3. Runtime explicit Mixin failures (prepare/apply)
        for mf in o.get("new_mixin_failures", []):
            mc = mf.get("mixin_class", "")
            if mc.startswith("net.fabricmc.fabric.mixin."):
                continue
            tc = mf.get("target_class", "")
            msg = mf.get("message", "")
            hm = _extract_handler_from_msg(msg)
            srows = static_by_key.get((slug, mc, hm, tc)) or static_by_mod_short_handler.get((slug, mc, hm), [])
            in_cl = any(r["in_active_conflict_list"] for r in srows)
            if not in_cl:
                in_cl = _msg_matches_active_conflict(tc, msg, active_conflicts)
            s_cat = srows[0]["failure_category"] if srows else ""
            s_det = srows[0]["detail"] if srows else ""
            t_meth = srows[0]["target_method"] if srows else ""
            canon_mc = srows[0]["mixin_class"] if srows else mc
            canon_tc = srows[0]["target_class"] if srows else tc
            ftype = classify_failure_type(
                static_cat=s_cat, static_detail=s_det,
                runtime_msg=msg, runtime_exc=mf.get("exception", ""), annotation="",
            )
            record_conflict(
                slug=slug, is_render=is_render,
                mixin_class=canon_mc, handler_name=hm, handler_desc=srows[0]["handler_desc"] if srows else "",
                target_class=canon_tc, target_method=t_meth, annotation=srows[0]["annotation"] if srows else "",
                detection_source="RUNTIME_MIXIN_FAILURE",
                in_conflict_list=in_cl, failure_type=ftype,
                detail=f"{mf.get('exception')}: {msg[:240]}",
            )

        # 4. Runtime non-CNFE load errors — resolve short mixin name + collapse subclass cascades onto the true target class!
        seen_le_keys: set[tuple[str, str, str, str]] = set()
        for le in o.get("new_load_errors", []):
            tc = le.get("target_class", "")
            msg = le.get("root_message") or le.get("message", "")
            mc_short = _extract_mixin_from_msg(msg)
            hm, hdesc = _extract_handler_and_desc_from_msg(msg)
            msg_tc = _extract_target_class_from_msg(msg)
            srows = (
                static_by_mod_short_handler.get((slug, mc_short, hm), [])
                or static_by_global_short_handler.get((mc_short, hm), [])
            ) if mc_short else []
            # Prefer exact static match on handler_desc + msg_tc, then msg_tc, then tc, else first static row
            matched_row = (
                next((r for r in srows if hdesc and r["handler_desc"] == hdesc and msg_tc and r["target_class"] == msg_tc), None)
                or next((r for r in srows if hdesc and r["handler_desc"] == hdesc), None)
                or next((r for r in srows if msg_tc and r["target_class"] == msg_tc), None)
                or next((r for r in srows if r["target_class"] == tc), None)
                or (srows[0] if srows else None)
            )
            canon_mc = matched_row["mixin_class"] if matched_row else (mc_short or f"<load_error:{tc}>")
            canon_tc = matched_row["target_class"] if matched_row else (msg_tc or tc)
            canon_hdesc = matched_row["handler_desc"] if matched_row else hdesc
            # Collapse cascaded subclass load errors from the exact same (mixin, handler, desc, canonical_target)
            if mc_short and hm:
                le_dedup = (mc_short, hm, canon_hdesc, canon_tc)
                if le_dedup in seen_le_keys:
                    continue
                seen_le_keys.add(le_dedup)
            in_cl = (matched_row["in_active_conflict_list"] if matched_row else False) or _msg_matches_active_conflict(canon_tc, msg, active_conflicts)
            s_cat = matched_row["failure_category"] if matched_row else ""
            s_det = matched_row["detail"] if matched_row else ""
            t_meth = matched_row["target_method"] if matched_row else ""
            ftype = classify_failure_type(
                static_cat=s_cat, static_detail=s_det,
                runtime_msg=msg, runtime_exc=le.get("root_kind", le.get("kind", "")),
                annotation=matched_row["annotation"] if matched_row else "",
            )
            record_conflict(
                slug=slug, is_render=is_render,
                mixin_class=canon_mc, handler_name=hm, handler_desc=canon_hdesc,
                target_class=canon_tc, target_method=t_meth, annotation=matched_row["annotation"] if matched_row else "",
                detection_source="RUNTIME_LOAD_ERROR",
                in_conflict_list=in_cl, failure_type=ftype,
                detail=f"{le.get('root_kind', le.get('kind'))}: {msg[:240]}",
            )

    # 5. Supplement with static position shifts / broken / overwrite from Task10StaticClassifier
    #    ONLY when adapt_on=False (or when not adapted by a rule when adapt_on=True)
    adapted_keys: set[tuple[str, str, str, str]] = set()
    fallback_methods: set[tuple[str, str]] = set()
    fallback_classes: set[tuple[str, str]] = set()
    for slug, o in mod_outcomes.items():
        asum = o.get("adapt_summary", {})
        for a in asum.get("adapted", []):
            adapted_keys.add((slug, a.get("mixin_class", ""), a.get("handler_name", ""), a.get("target_class", "")))
        for fb in asum.get("fallbacks", []):
            mk = fb.get("method_key", "")
            if mk:
                fallback_methods.add((slug, mk))
                fallback_classes.add((slug, mk.split("#", 1)[0].replace("/", ".")))
        for mk in asum.get("run_fallback_methods", []):
            if mk:
                fallback_methods.add((slug, mk))
                fallback_classes.add((slug, mk.split("#", 1)[0].replace("/", ".")))

    for sf_row in static_findings:
        slug = sf_row["mod_slug"]
        if slug not in tested_slugs:
            continue
        verdict = sf_row["verdict"]
        if verdict not in ("BROKEN", "POSITION_SHIFTED", "OVERWRITE"):
            continue
        if sf_row["in_active_conflict_list"]:
            continue
        k4 = (slug, sf_row["mixin_class"], sf_row["handler_name"], sf_row["target_class"])
        if adapt_on and (k4 in adapted_keys or (slug, sf_row["method_key"]) in fallback_methods):
            continue
        ftype = classify_failure_type(
            static_cat=sf_row["failure_category"], static_detail=sf_row["detail"],
            runtime_msg="", runtime_exc="", annotation=sf_row["annotation"],
        )
        record_conflict(
            slug=slug, is_render=bool(sf_row["is_render_mod"]),
            mixin_class=sf_row["mixin_class"], handler_name=sf_row["handler_name"], handler_desc=sf_row["handler_desc"],
            target_class=sf_row["target_class"], target_method=sf_row["target_method"], annotation=sf_row["annotation"],
            detection_source=f"STATIC_{verdict}",
            in_conflict_list=False, failure_type=ftype,
            detail=sf_row["detail"],
        )

    # Mark mods that had out-of-list static position-shifted conflicts as FAIL too
    for rec in all_conflicts.values():
        if not rec["in_active_conflict_list"]:
            o = mod_outcomes.get(rec["mod_slug"])
            if o and o["status"] == "PASS":
                o["status"] = "FAIL"

    # Compute summaries separately for non-render (judgment cohort) and render (D3)
    def summarize_cohort(is_render_val: bool) -> dict:
        cohort_mods = [o for o in mod_outcomes.values() if bool(o["is_render_mod"]) == is_render_val]
        excluded = [o for o in cohort_mods if o["status"] == "EXCLUDED"]
        tested = [o for o in cohort_mods if o["status"] != "EXCLUDED"]
        passed = [o for o in tested if o["status"] == "PASS"]
        failed = [o for o in tested if o["status"] == "FAIL"]
        crashed_mixin = [o for o in tested if o.get("engine_crash_is_mixin_conflict")]
        crashed_any = [o for o in tested if o.get("engine_crashed")]

        ool_conflicts = [
            c for c in all_conflicts.values()
            if bool(c["is_render_mod"]) == is_render_val and not c["in_active_conflict_list"]
        ]
        inlist_conflicts = [
            c for c in all_conflicts.values()
            if bool(c["is_render_mod"]) == is_render_val and c["in_active_conflict_list"]
        ]
        by_type = Counter(c["failure_type"] for c in ool_conflicts)
        by_src = Counter(s for c in ool_conflicts for s in c["detection_sources"])
        mods_with_ool = sorted({c["mod_slug"] for c in ool_conflicts})
        unique_ool_across_mods = len({(c["mixin_class"], c["handler_name"], c["handler_desc"], c["target_class"]) for c in ool_conflicts})

        adapted_list = [
            {**a, "mod_slug": o["slug"]}
            for o in tested
            for a in o.get("adapt_summary", {}).get("adapted", [])
        ]
        fallback_list = [
            {**fb, "mod_slug": o["slug"]}
            for o in tested
            for fb in o.get("adapt_summary", {}).get("fallbacks", [])
        ]
        adapted_by_rule = Counter(a.get("rule_id", "unknown") for a in adapted_list)

        return {
            "mods_total": len(cohort_mods),
            "mods_excluded": len(excluded),
            "mods_tested": len(tested),
            "mods_passed": len(passed),
            "mods_failed": len(failed),
            "mods_crashed_any": len(crashed_any),
            "mods_crashed_mixin_conflict": len(crashed_mixin),
            "mixin_crash_rate_pct": round(100.0 * len(crashed_mixin) / len(tested), 2) if tested else 0.0,
            "out_of_list_conflict_injections": len(ool_conflicts),
            "out_of_list_unique_mixin_injections": unique_ool_across_mods,
            "out_of_list_conflict_mods": len(mods_with_ool),
            "in_list_conflict_injections": len(inlist_conflicts),
            "failure_types": dict(sorted(by_type.items(), key=lambda kv: (-kv[1], kv[0]))),
            "detection_sources": dict(sorted(by_src.items(), key=lambda kv: (-kv[1], kv[0]))),
            "adapted_injections_count": len(adapted_list),
            "adapted_by_rule": dict(sorted(adapted_by_rule.items(), key=lambda kv: (-kv[1], kv[0]))),
            "fallback_methods_count": len(fallback_list),
        }

    non_render_sum = summarize_cohort(False)
    render_sum = summarize_cohort(True)

    # If comparing an adapt_on run against a baseline adapt_off merged report, compute exact D24 resolution rate!
    d24_comparison: dict | None = None
    if adapt_on and baseline_off_json_path and baseline_off_json_path.is_file():
        off_data = json.loads(baseline_off_json_path.read_text(encoding="utf-8"))
        off_ool = [
            c for c in off_data.get("conflicts", [])
            if not c["is_render_mod"] and not c["in_active_conflict_list"]
        ]
        resolved_by_rule = 0
        resolved_by_fallback = 0
        resolved_other = 0
        still_conflicting = 0
        details_cmp: list[dict] = []
        # Build 4-tuple set of active conflicts for adapt comparison (matching with or without desc)
        active_conflict_k5 = set(all_conflicts.keys())
        active_conflict_k4 = {(k[0], k[1], k[2], k[4]) for k in all_conflicts.keys()}
        for c in off_ool:
            k5 = (c["mod_slug"], c["mixin_class"], c["handler_name"], c.get("handler_desc", ""), c["target_class"])
            k4 = (c["mod_slug"], c["mixin_class"], c["handler_name"], c["target_class"])
            c_mkey = (
                f"{c['target_class'].replace('.', '/')}#{c['target_method']}"
                if c.get("target_class") and c.get("target_method")
                else ""
            )
            still_bad = (k5 in active_conflict_k5) if c.get("handler_desc") else (k4 in active_conflict_k4)
            was_adapted = k4 in adapted_keys
            was_fallback = (
                (bool(c_mkey) and (c["mod_slug"], c_mkey) in fallback_methods)
                or (not c_mkey and (c["mod_slug"], c["target_class"]) in fallback_classes)
            )
            if was_adapted and not still_bad and not was_fallback:
                resolved_by_rule += 1
                outcome = "RESOLVED_BY_RULE"
            elif not still_bad and was_fallback:
                resolved_by_fallback += 1
                outcome = "FALLBACK_TO_VANILLA"
            elif not still_bad:
                resolved_other += 1
                outcome = "RESOLVED_OTHER"
            else:
                still_conflicting += 1
                outcome = "UNRESOLVED"
            details_cmp.append({**c, "adapt_outcome": outcome})
        total_ool = len(off_ool)
        d24_comparison = {
            "total_off_out_of_list_conflicts": total_ool,
            "resolved_by_rule": resolved_by_rule,
            "resolved_by_fallback": resolved_by_fallback,
            "resolved_other": resolved_other,
            "still_unresolved": still_conflicting,
            "rule_resolution_rate_pct": round(100.0 * resolved_by_rule / total_ool, 2) if total_ool else 0.0,
            "crash_rate_pct": non_render_sum["mixin_crash_rate_pct"],
            "details": details_cmp,
        }

    out = {
        "schema_version": 1,
        "split": split,
        "adapt_on": adapt_on,
        "frozen_commit": frozen_commit,
        "merge": {
            "expected_shards": expected_shards,
            "found_shards": found_shards,
            "passed": len(errors) == 0,
            "errors": errors,
        },
        "non_render_summary": non_render_sum,
        "render_summary": render_sum,
        "d24_comparison": d24_comparison,
        "excluded_mods": [
            {"slug": o["slug"], "rank": o["rank"], "is_render_mod": o["is_render_mod"], "reason": o["excluded_reason"]}
            for o in sorted(mod_outcomes.values(), key=lambda x: x["rank"])
            if o["status"] == "EXCLUDED"
        ],
        "conflicts": sorted(
            all_conflicts.values(),
            key=lambda c: (c["is_render_mod"], c["in_active_conflict_list"], c["failure_type"], c["mod_slug"], c["mixin_class"]),
        ),
        "mod_outcomes": [mod_outcomes[k] for k in sorted(mod_outcomes.keys(), key=lambda s: mod_outcomes[s]["rank"])],
    }

    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(out, indent=2, ensure_ascii=False), encoding="utf-8")

    print(f"\n================ TASK 10 AUDIT SUMMARY ({split.upper()}, adapt={'ON' if adapt_on else 'OFF'}) ================")
    print(f"  Shards: {found_shards}/{expected_shards} | Merge errors: {len(errors)}")
    print(f"  NON-RENDER: total={non_render_sum['mods_total']} excluded={non_render_sum['mods_excluded']} "
          f"tested={non_render_sum['mods_tested']} pass={non_render_sum['mods_passed']} fail={non_render_sum['mods_failed']} "
          f"mixin_crash={non_render_sum['mods_crashed_mixin_conflict']} ({non_render_sum['mixin_crash_rate_pct']}%)")
    print(f"  NON-RENDER OOL CONFLICTS: {non_render_sum['out_of_list_conflict_injections']} injections across {non_render_sum['out_of_list_conflict_mods']} mods")
    print(f"  Failure types: {non_render_sum['failure_types']}")
    print(f"  Detection sources: {non_render_sum['detection_sources']}")
    print(f"  RENDER (D3): total={render_sum['mods_total']} excluded={render_sum['mods_excluded']} "
          f"tested={render_sum['mods_tested']} pass={render_sum['mods_passed']} fail={render_sum['mods_failed']} "
          f"ool_conflicts={render_sum['out_of_list_conflict_injections']}")
    if d24_comparison:
        print(f"  D24 RULE RESOLUTION: {d24_comparison['resolved_by_rule']}/{d24_comparison['total_off_out_of_list_conflicts']} "
              f"({d24_comparison['rule_resolution_rate_pct']}%) | fallback={d24_comparison['resolved_by_fallback']} "
              f"unresolved={d24_comparison['still_unresolved']}")
    for err in errors:
        print(f"  [FAIL] {err}")
    print(f"  Written -> {out_path}")
    return out


def _extract_handler_and_desc_from_msg(msg: str) -> tuple[str, str]:
    m_arrow = re.search(r"->@[A-Za-z0-9_]+(?:\[[^\]]*\])?::([a-zA-Z0-9_$<>]+)(\([^)]*\)[^\s\],;'\"]*)?", msg)
    if m_arrow:
        return m_arrow.group(1), (m_arrow.group(2) or "")
    m = re.search(
        r"(?:Callback|Redirector|Redirect|Multi-argument modifier|Argument modifier|Arguments modifier|Variable modifier|Constant modifier|handler|Modify\w+|Wrap\w+)(?:\s+method)?\s+([a-zA-Z0-9_$<>]+)(\([^)]*\)[^\s\],;'\"]*)?",
        msg,
    )
    if m:
        return m.group(1), (m.group(2) or "")
    m2 = re.search(r"::([a-zA-Z0-9_$<>]+)(\([^)]*\)[^\s\],;'\"]*)?", msg)
    if m2:
        return m2.group(1), (m2.group(2) or "")
    return "", ""


def _extract_handler_from_msg(msg: str) -> str:
    return _extract_handler_and_desc_from_msg(msg)[0]


def _extract_mixin_from_msg(msg: str) -> str:
    m = re.search(r"(?:\bin\s+|callback\s+)[^\s:\]]+\.json:([A-Za-z0-9_$.]+)", msg)
    return m.group(1) if m else ""


def _extract_target_class_from_msg(msg: str) -> str:
    for pat in (
        r"LVT in ([a-zA-Z0-9_/$]+)::",
        r"(?:in|for|on)\s+([a-zA-Z0-9_/$]+)::[a-zA-Z0-9_$<>]+\(",
        r"target(?:ing)?\s+([a-zA-Z0-9_/$]+)(?:::|\b)",
    ):
        m = re.search(pat, msg)
        if m:
            cls = m.group(1).replace("/", ".")
            if cls.startswith("net.minecraft.") or cls.startswith("com.mojang."):
                return cls
    return ""


def _msg_matches_active_conflict(target_dot: str, msg: str, active_conflicts: set[str]) -> bool:
    m = re.search(r"([a-zA-Z0-9_/$\\.]+)::([a-zA-Z0-9_$<>]+)(\([^)]*\)[^\s\],;'\"]*)?", msg)
    if m:
        owner = m.group(1).replace(".", "/")
        meth = m.group(2)
        desc = m.group(3) or ""
        if desc and f"{owner}#{meth}{desc}" in active_conflicts:
            return True
        prefix = f"{owner}#{meth}("
        if any(c.startswith(prefix) for c in active_conflicts):
            return True
    return False


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--split", choices=("dev", "exam"), required=True)
    parser.add_argument("--adapt", choices=("off", "on"), default="off")
    parser.add_argument("--fallback", choices=("auto", "off", "on"), default="auto")
    parser.add_argument("--allow-exam", action="store_true", help="Required guard to run exam half (D24)")
    parser.add_argument("--frozen-commit", default="", help="Frozen rule commit SHA (required with --split exam)")
    parser.add_argument("--shard", default="", help="1-based shard, e.g. 1/6")
    parser.add_argument("--static-only", action="store_true", help="Run Task10StaticClassifier only")
    parser.add_argument("--merge-dir", default="")
    parser.add_argument("--expected-shards", type=int, default=0)
    parser.add_argument("--static-json", default="")
    parser.add_argument("--baseline-off-json", default="", help="Optional adapt=off merged JSON for D24 resolution comparison")
    parser.add_argument("--mod-slugs", default="", help="Optional comma-separated subset of slugs")
    parser.add_argument("--group-size", type=int, default=8)
    parser.add_argument("--timeout", type=int, default=180)
    parser.add_argument("--out", default="")
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    parser.add_argument("--allow-local-full", action="store_true")
    args = parser.parse_args()

    if args.split == "exam" and (not args.allow_exam or not args.frozen_commit.strip()):
        print("[BLOCKED] D24 guard: --split exam requires both --allow-exam and --frozen-commit <sha> after rule freeze.", file=sys.stderr)
        sys.exit(2)

    adapt_on = args.adapt == "on"
    if args.fallback == "auto":
        fallback_on = adapt_on
    else:
        fallback_on = args.fallback == "on"
    strict_errors = adapt_on and fallback_on

    if args.merge_dir:
        if args.expected_shards < 1:
            raise SystemExit("--merge-dir requires --expected-shards >= 1")
        out_path = Path(args.out) if args.out else (OUT_BASE / f"task10_{args.split}_{args.adapt}.json")
        res = merge_and_analyze(
            split=args.split,
            merge_dir=Path(args.merge_dir),
            expected_shards=args.expected_shards,
            static_json_path=Path(args.static_json) if args.static_json else None,
            baseline_off_json_path=Path(args.baseline_off_json) if args.baseline_off_json else None,
            out_path=out_path,
            adapt_on=adapt_on,
            frozen_commit=args.frozen_commit,
        )
        sys.exit(0 if res["merge"]["passed"] else 1)

    lock = json.loads(LOCK_PATH.read_text(encoding="utf-8"))
    deps_catalog: dict[str, dict] = lock["deps"]
    split_mods = [m for m in lock["mods"] if m["split"] == args.split]
    if args.mod_slugs:
        wanted = {s.strip() for s in args.mod_slugs.split(",") if s.strip()}
        split_mods = [m for m in split_mods if m["slug"] in wanted]

    if args.static_only:
        mod_paths, _ = ensure_jars_for_mods(split_mods, deps_catalog)
        out_path = Path(args.out) if args.out else (OUT_BASE / f"static_{args.split}.json")
        run_static_classifier(split_mods, mod_paths, out_path)
        return

    shard = parse_shard(args.shard)
    if shard is None and not args.mod_slugs:
        require_explicit_local_full(
            args.allow_local_full,
            f"tools/run_task10_audit.py (--split {args.split})",
            hint="Use --shard 1/6 or run on GitHub Actions.",
        )

    compile_task10_audit_harness(args.low_priority)
    all_groups = build_initial_groups(split_mods, deps_catalog, group_size=args.group_size)
    selected_groups = select_shard_items(all_groups, shard[0], shard[1]) if shard else all_groups

    needed_mods = [m for g in selected_groups for m in g["mods"]]
    mod_paths, dep_paths = ensure_jars_for_mods(needed_mods, deps_catalog)

    print(
        f"=== TASK 10 AUDIT ({args.split.upper()}, adapt={args.adapt}, fallback={'on' if fallback_on else 'off'}, "
        f"strict={strict_errors}) groups={len(selected_groups)}/{len(all_groups)} mods={len(needed_mods)} ===",
        flush=True,
    )

    shard_outcomes: list[dict] = []
    for g in selected_groups:
        outs = audit_mod_subset(
            mods=g["mods"],
            side=g["side"],
            tag=f"{args.split}_{args.adapt}_{g['name']}",
            deps_catalog=deps_catalog,
            mod_paths=mod_paths,
            dep_paths=dep_paths,
            adapt_on=adapt_on,
            fallback_on=fallback_on,
            strict_errors=strict_errors,
            timeout_s=args.timeout,
            max_threads=args.max_threads,
        )
        shard_outcomes.extend(outs)

        # Also audit server-only mixins of universal mods that declare a non-empty "server" section
        if g["side"] == "client":
            srv_extra = [m for m in g["mods"] if jar_has_server_only_mixins(mod_paths[m["project_id"]])]
            if srv_extra:
                srv_outs = audit_mod_subset(
                    mods=srv_extra,
                    side="server",
                    tag=f"{args.split}_{args.adapt}_{g['name']}_srv",
                    deps_catalog=deps_catalog,
                    mod_paths=mod_paths,
                    dep_paths=dep_paths,
                    adapt_on=adapt_on,
                    fallback_on=fallback_on,
                    strict_errors=strict_errors,
                    timeout_s=args.timeout,
                    max_threads=args.max_threads,
                )
                shard_outcomes.extend(srv_outs)

    payload = {
        "schema_version": 1,
        "split": args.split,
        "adapt_on": adapt_on,
        "fallback_on": fallback_on,
        "strict_errors": strict_errors,
        "shard_index": shard[0] if shard else 1,
        "shard_total": shard[1] if shard else 1,
        "group_names": [g["name"] for g in selected_groups],
        "mod_outcomes": shard_outcomes,
    }
    out_path = Path(args.out) if args.out else (
        OUT_BASE / f"{args.split}-{args.adapt}-shards" / f"shard-{payload['shard_index']}-of-{payload['shard_total']}.json"
    )
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(payload, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"[t10-shard] Written {len(shard_outcomes)} mod outcome records -> {out_path}", flush=True)


if __name__ == "__main__":
    main()
