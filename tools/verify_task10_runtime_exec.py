"""Task 10 Criterion 4 runtime execution counter for rule-adapted injections.

Reads a merged `task10_<split>_on.json` report (containing `d24_comparison`), identifies every
tested non-render mod that had at least one `RESOLVED_BY_RULE` out-of-list injection, boots those
mods into a real Minecraft world (dedicated server or Xvfb+Mesa singleplayer client via
WorldRunDriverMod) with `-Dartynis.adapt.traceOut=<path>`, and aggregates exact runtime execution
counts for every rule-adapted `trace_id`: how many actually executed at runtime vs did not execute.

Supports sharded execution on GitHub Actions:
  --on-json <task10_exam_on.json> --shard <i>/<n> --out <shard.json>
  --on-json <task10_exam_on.json> --merge-dir <dir> --expected-shards <n> --out <merged.json>
"""

from __future__ import annotations

import argparse
import json
import os
import shutil
import subprocess
import sys
import threading
import time
from collections import Counter
from pathlib import Path

from env_utils import (
    default_low_priority,
    default_max_threads,
    java17_exe,
    jvm_thread_limit_args,
    parse_shard,
    require_explicit_local_full,
    select_shard_items,
)
from run_task10_audit import (
    LOCK_PATH,
    build_initial_groups,
    collect_jars_for_subset,
    ensure_jars_for_mods,
)
from verify_bytecode import build_fabric_client_classpath
from verify_fabric_api import (
    CACHE,
    KERNEL_JAR,
    PATCHES_JAR,
    ROOT,
    get_fabric_classpath,
)
from verify_world_run import build_driver_jar

OUT_BASE = CACHE / "analysis" / "task10" / "runtime-exec"
LOGS_BASE = CACHE / "logs" / "task10-runtime-exec"


def extract_resolved_rule_targets(on_report: dict) -> tuple[list[dict], set[str]]:
    """Returns (resolved_items_with_trace_id, unique_mod_slugs_with_resolved_rules)."""
    d24 = on_report.get("d24_comparison") or {}
    resolved_rows = [
        r for r in d24.get("details", [])
        if r.get("adapt_outcome") == "RESOLVED_BY_RULE"
    ]

    # Map (slug, mixin_class, handler_name, target_class) -> adapted record (with exact trace_id + rule_id)
    adapted_by_k4: dict[tuple[str, str, str, str], dict] = {}
    for mo in on_report.get("mod_outcomes", []):
        slug = mo["slug"]
        for a in (mo.get("adapt_summary") or {}).get("adapted", []):
            k4 = (slug, a.get("mixin_class", ""), a.get("handler_name", ""), a.get("target_class", ""))
            adapted_by_k4.setdefault(k4, a)

    items: list[dict] = []
    mod_slugs: set[str] = set()
    for r in resolved_rows:
        slug = r["mod_slug"]
        k4 = (slug, r["mixin_class"], r["handler_name"], r["target_class"])
        a = adapted_by_k4.get(k4)
        trace_id = a.get("trace_id", "") if a else ""
        rule_id = a.get("rule_id", "") if a else ""
        items.append({
            "mod_slug": slug,
            "mixin_class": r["mixin_class"],
            "handler_name": r["handler_name"],
            "handler_desc": r.get("handler_desc", ""),
            "target_class": r["target_class"],
            "target_method": r.get("target_method", ""),
            "rule_id": rule_id,
            "trace_id": trace_id,
        })
        mod_slugs.add(slug)
    return items, mod_slugs


def run_world_subset_for_trace(
    *,
    mods: list[dict],
    side: str,
    tag: str,
    deps_catalog: dict[str, dict],
    mod_paths: dict[str, Path],
    dep_paths: dict[str, Path],
    driver_jar: Path,
    ticks: int,
    timeout_s: int,
    max_threads: int,
) -> list[dict]:
    jars = collect_jars_for_subset(mods, deps_catalog, mod_paths, dep_paths)
    run_dir = CACHE / "task10-world-runs" / f"{tag}_{side}"
    if run_dir.exists():
        shutil.rmtree(run_dir)
    run_dir.mkdir(parents=True, exist_ok=True)
    mods_dir = run_dir / "mods"
    mods_dir.mkdir(exist_ok=True)

    for j in jars:
        shutil.copy2(j, mods_dir / j.name)
    shutil.copy2(driver_jar, mods_dir / driver_jar.name)
    shutil.copy2(KERNEL_JAR, mods_dir / KERNEL_JAR.name)
    shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)

    driver_out = OUT_BASE / "raw" / f"{tag}_{side}_driver.json"
    trace_out = OUT_BASE / "raw" / f"{tag}_{side}_trace.json"
    adapt_out = OUT_BASE / "raw" / f"{tag}_{side}_adapt.json"
    for p in (driver_out, trace_out, adapt_out):
        p.parent.mkdir(parents=True, exist_ok=True)
        if p.exists():
            p.unlink()

    world_name = f"t10_exec_{tag}"
    common_engine_args = [
        f"-Dartynis.cache.dir={CACHE}",
        f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
        f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
        f"-Dartynis.remapped.dir={run_dir / 'remapped'}",
        "-Dartynis.adapt.enabled=true",
        "-Dartynis.adapt.fallback.enabled=true",
        f"-Dartynis.adapt.reportOut={adapt_out}",
        f"-Dartynis.adapt.traceOut={trace_out}",
    ]

    if side == "server":
        (run_dir / "eula.txt").write_text("eula=true\n", encoding="utf-8")
        (run_dir / "server.properties").write_text(
            "\n".join([
                "online-mode=false",
                "server-port=0",
                f"level-name={world_name}",
                "level-seed=20261228",
                "difficulty=peaceful",
                "gamemode=survival",
                "spawn-protection=0",
                "max-tick-time=120000",
                "enable-status=false",
                "view-distance=4",
                "simulation-distance=4",
            ]) + "\n",
            encoding="utf-8",
        )
        cp_entries, _ = get_fabric_classpath("server")
        cmd = [
            java17_exe(),
            "-Xmx2G",
            *jvm_thread_limit_args(max_threads),
            "-Dartynis.worldrun.mode=create",
            f"-Dartynis.worldrun.ticks={ticks}",
            f"-Dartynis.worldrun.worldName={world_name}",
            "-Dartynis.worldrun.minInitialGameTime=0",
            f"-Dartynis.worldrun.out={driver_out}",
            *common_engine_args,
            "-cp", os.pathsep.join(cp_entries),
            "net.fabricmc.loader.impl.launch.knot.KnotServer",
            "nogui",
        ]
    else:
        (run_dir / "options.txt").write_text(
            "\n".join([
                "narrator:0",
                "tutorialStep:none",
                "soundCategory_master:0.0",
                "renderDistance:2",
                "simulationDistance:4",
                "maxFps:10",
                "graphicsMode:0",
                "particles:2",
                "renderClouds:\"false\"",
                "pauseOnLostFocus:false",
                "onboardAccessibility:false",
                "skipMultiplayerWarning:true",
            ]) + "\n",
            encoding="utf-8",
        )
        display = os.environ.get("DISPLAY", "")
        use_headless = not bool(display)
        cp_entries, main_class, meta = build_fabric_client_classpath()
        cmd = [
            java17_exe(),
            "-Xmx3G",
            *jvm_thread_limit_args(max_threads),
            f"-Djava.awt.headless={'true' if use_headless else 'false'}",
            f"-Djava.library.path={meta['natives_dir']}",
            "-DFabricMcEmu= net.minecraft.client.main.Main ",
            "-Dartynis.worldrun.mode=create",
            f"-Dartynis.worldrun.ticks={ticks}",
            f"-Dartynis.worldrun.worldName={world_name}",
            "-Dartynis.worldrun.minInitialGameTime=0",
            "-Dartynis.worldrun.dismissNonTitleAfterTicks=120",
            f"-Dartynis.worldrun.out={driver_out}",
            *common_engine_args,
            "-cp", os.pathsep.join(cp_entries),
            main_class,
            "--username", "ArtynisT10Exec",
            "--version", "fabric-loader-0.20.1-1.20.1",
            "--gameDir", str(run_dir),
            "--assetsDir", meta["assets_dir"],
            "--assetIndex", meta["asset_index"],
            "--uuid", "00000000000030009000000000000011",
            "--accessToken", "0",
            "--userType", "legacy",
            "--versionType", "release",
            "--width", "640",
            "--height", "360",
        ]

    LOGS_BASE.mkdir(parents=True, exist_ok=True)
    log_file = LOGS_BASE / f"{tag}_{side}.log"
    lines: list[str] = []
    t0 = time.monotonic()
    proc = subprocess.Popen(
        cmd,
        cwd=run_dir,
        stdin=subprocess.DEVNULL,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        encoding="utf-8",
        errors="replace",
        bufsize=1,
    )

    def reader() -> None:
        assert proc.stdout is not None
        with log_file.open("w", encoding="utf-8", errors="replace") as lf:
            for raw in proc.stdout:
                lf.write(raw)
                lf.flush()
                lines.append(raw.rstrip("\r\n"))

    th = threading.Thread(target=reader, daemon=True)
    th.start()
    timed_out = False
    try:
        proc.wait(timeout=timeout_s)
    except subprocess.TimeoutExpired:
        timed_out = True
        proc.kill()
        proc.wait(timeout=15)
    th.join(timeout=10)
    elapsed_ms = int((time.monotonic() - t0) * 1000)
    shutil.rmtree(run_dir, ignore_errors=True)

    driver = json.loads(driver_out.read_text(encoding="utf-8")) if driver_out.is_file() else None
    trace = json.loads(trace_out.read_text(encoding="utf-8")) if trace_out.is_file() else None
    world_ok = (not timed_out) and proc.returncode == 0 and bool(driver and driver.get("passed"))

    slugs = [m["slug"] for m in mods]
    print(
        f"[t10-exec] {tag:18s} ({side:6s}, n={len(mods)}) ok={str(world_ok):5s} exit={proc.returncode} "
        f"timeout={timed_out} elapsed={elapsed_ms}ms trace_exec={(trace or {}).get('executed_count', 0)}/{(trace or {}).get('registered_count', 0)}",
        flush=True,
    )

    # Auto-bisect if a multi-mod group failed to boot or enter world, so one incompatible mod
    # never prevents collecting execution traces for the remaining mods in the group.
    if (not world_ok) and len(mods) > 1:
        mid = len(mods) // 2
        print(f"[t10-exec-bisect] {tag} failed; splitting {len(mods)} -> {mid} + {len(mods)-mid}", flush=True)
        left = run_world_subset_for_trace(
            mods=mods[:mid], side=side, tag=f"{tag}L", deps_catalog=deps_catalog,
            mod_paths=mod_paths, dep_paths=dep_paths, driver_jar=driver_jar,
            ticks=ticks, timeout_s=timeout_s, max_threads=max_threads,
        )
        right = run_world_subset_for_trace(
            mods=mods[mid:], side=side, tag=f"{tag}R", deps_catalog=deps_catalog,
            mod_paths=mod_paths, dep_paths=dep_paths, driver_jar=driver_jar,
            ticks=ticks, timeout_s=timeout_s, max_threads=max_threads,
        )
        return left + right

    return [{
        "tag": tag,
        "side": side,
        "mods": slugs,
        "world_ok": world_ok,
        "exit_code": proc.returncode,
        "timed_out": timed_out,
        "elapsed_ms": elapsed_ms,
        "ticks_counted": (driver or {}).get("server_ticks_counted", 0),
        "trace": trace or {"registered_count": 0, "executed_count": 0, "not_executed_count": 0, "counts": {}},
        "log_file": str(log_file),
    }]


def merge_exec_shards(on_json_path: Path, merge_dir: Path, expected_shards: int, out_path: Path) -> dict:
    on_report = json.loads(on_json_path.read_text(encoding="utf-8"))
    resolved_items, expected_slugs = extract_resolved_rule_targets(on_report)

    errors: list[str] = []
    runs: list[dict] = []
    found = 0
    seen_slugs: set[str] = set()
    world_ok_slugs: set[str] = set()
    world_failed_slugs: set[str] = set()

    # Aggregate max execution count per trace_id AND per (mixin_class, handler_name, target_class)
    counts_by_trace_id: dict[str, int] = {}
    counts_by_3: dict[tuple[str, str, str], int] = {}

    for idx in range(1, expected_shards + 1):
        sf = merge_dir / f"exec-shard-{idx}-of-{expected_shards}.json"
        if not sf.is_file():
            errors.append(f"Missing exec shard file: {sf.name}")
            continue
        payload = json.loads(sf.read_text(encoding="utf-8"))
        found += 1
        for r in payload.get("runs", []):
            runs.append(r)
            for s in r.get("mods", []):
                seen_slugs.add(s)
                if r.get("world_ok"):
                    world_ok_slugs.add(s)
                else:
                    world_failed_slugs.add(s)
            for tid, cnt in ((r.get("trace") or {}).get("counts") or {}).items():
                c = int(cnt)
                counts_by_trace_id[tid] = max(counts_by_trace_id.get(tid, 0), c)
                parts = tid.split("|")
                if len(parts) >= 3 and "#" in parts[1]:
                    mc, hn = parts[1].split("#", 1)
                    tc = parts[2]
                    counts_by_3[(mc, hn, tc)] = max(counts_by_3.get((mc, hn, tc), 0), c)

    missing_slugs = sorted(expected_slugs - seen_slugs)
    if missing_slugs:
        errors.append(f"Missing resolved-rule mods across exec shards: {missing_slugs}")

    executed_count = 0
    not_executed_count = 0
    by_rule_exec: Counter[str] = Counter()
    by_rule_not_exec: Counter[str] = Counter()
    detailed: list[dict] = []

    for item in resolved_items:
        tid = item["trace_id"]
        c = counts_by_trace_id.get(tid, 0) if tid else 0
        if c == 0:
            c = counts_by_3.get((item["mixin_class"], item["handler_name"], item["target_class"]), 0)
        ex = c > 0
        if ex:
            executed_count += 1
            by_rule_exec[item["rule_id"] or "unknown"] += 1
        else:
            not_executed_count += 1
            by_rule_not_exec[item["rule_id"] or "unknown"] += 1
        detailed.append({
            **item,
            "exec_count": c,
            "executed": ex,
            "mod_world_ok": item["mod_slug"] in world_ok_slugs,
        })

    # Also compute unique (mixin_class, handler_name, target_class) execution counts
    unique_map: dict[tuple[str, str, str], bool] = {}
    for d in detailed:
        k3 = (d["mixin_class"], d["handler_name"], d["target_class"])
        unique_map[k3] = unique_map.get(k3, False) or d["executed"]

    out = {
        "schema_version": 1,
        "split": on_report.get("split", ""),
        "frozen_commit": on_report.get("frozen_commit", ""),
        "merge": {
            "expected_shards": expected_shards,
            "found_shards": found,
            "passed": len(errors) == 0,
            "errors": errors,
        },
        "summary": {
            "resolved_by_rule_total": len(resolved_items),
            "executed_count": executed_count,
            "not_executed_count": not_executed_count,
            "executed_pct": round(100.0 * executed_count / len(resolved_items), 2) if resolved_items else 0.0,
            "unique_resolved_total": len(unique_map),
            "unique_executed_count": sum(1 for v in unique_map.values() if v),
            "unique_not_executed_count": sum(1 for v in unique_map.values() if not v),
            "mods_with_resolved_rules": len(expected_slugs),
            "mods_world_ok": len(world_ok_slugs),
            "mods_world_failed": sorted(world_failed_slugs - world_ok_slugs),
            "by_rule_executed": dict(sorted(by_rule_exec.items())),
            "by_rule_not_executed": dict(sorted(by_rule_not_exec.items())),
        },
        "items": detailed,
        "runs": runs,
    }
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(out, indent=2, ensure_ascii=False), encoding="utf-8")

    s = out["summary"]
    print("\n================ TASK 10 RUNTIME EXECUTION SUMMARY ================")
    print(f"  Shards: {found}/{expected_shards} | Errors: {len(errors)}")
    print(f"  Rule-adapted injections executed: {s['executed_count']}/{s['resolved_by_rule_total']} ({s['executed_pct']}%) | not_executed: {s['not_executed_count']}")
    print(f"  Unique injections executed      : {s['unique_executed_count']}/{s['unique_resolved_total']} | not_executed: {s['unique_not_executed_count']}")
    print(f"  Mods world OK: {s['mods_world_ok']}/{s['mods_with_resolved_rules']} | world_failed: {s['mods_world_failed']}")
    print(f"  By rule executed    : {s['by_rule_executed']}")
    print(f"  By rule not executed: {s['by_rule_not_executed']}")
    print(f"  Written -> {out_path}")
    return out


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--on-json", required=True, help="Merged task10_<split>_on.json path")
    parser.add_argument("--shard", default="", help="1-based shard, e.g. 1/4")
    parser.add_argument("--merge-dir", default="")
    parser.add_argument("--expected-shards", type=int, default=0)
    parser.add_argument("--group-size", type=int, default=5)
    parser.add_argument("--ticks", type=int, default=200)
    parser.add_argument("--timeout", type=int, default=240)
    parser.add_argument("--out", default="")
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    parser.add_argument("--allow-local-full", action="store_true")
    args = parser.parse_args()

    on_json_path = Path(args.on_json)
    if args.merge_dir:
        if args.expected_shards < 1:
            raise SystemExit("--merge-dir requires --expected-shards >= 1")
        out_path = Path(args.out) if args.out else (OUT_BASE / "task10_runtime_exec_merged.json")
        res = merge_exec_shards(on_json_path, Path(args.merge_dir), args.expected_shards, out_path)
        sys.exit(0 if res["merge"]["passed"] else 1)

    shard = parse_shard(args.shard)
    if shard is None:
        require_explicit_local_full(
            args.allow_local_full,
            "tools/verify_task10_runtime_exec.py",
            hint="Use --shard 1/4 or run on GitHub Actions.",
        )

    on_report = json.loads(on_json_path.read_text(encoding="utf-8"))
    _, target_slugs = extract_resolved_rule_targets(on_report)

    lock = json.loads(LOCK_PATH.read_text(encoding="utf-8"))
    deps_catalog: dict[str, dict] = lock["deps"]
    target_mods = [m for m in lock["mods"] if m["slug"] in target_slugs and not m["is_render_mod"]]
    all_groups = build_initial_groups(target_mods, deps_catalog, group_size=args.group_size)
    selected = select_shard_items(all_groups, shard[0], shard[1]) if shard else all_groups

    needed_mods = [m for g in selected for m in g["mods"]]
    mod_paths, dep_paths = ensure_jars_for_mods(needed_mods, deps_catalog)
    driver_jar = build_driver_jar()

    print(
        f"=== TASK 10 RUNTIME EXEC ({on_report.get('split', '').upper()}) "
        f"groups={len(selected)}/{len(all_groups)} mods={len(needed_mods)} ticks={args.ticks} ===",
        flush=True,
    )

    runs: list[dict] = []
    for g in selected:
        runs.extend(
            run_world_subset_for_trace(
                mods=g["mods"],
                side=g["side"],
                tag=f"exec_{g['name']}",
                deps_catalog=deps_catalog,
                mod_paths=mod_paths,
                dep_paths=dep_paths,
                driver_jar=driver_jar,
                ticks=args.ticks,
                timeout_s=args.timeout,
                max_threads=args.max_threads,
            )
        )

    s_idx = shard[0] if shard else 1
    s_tot = shard[1] if shard else 1
    out_path = Path(args.out) if args.out else (OUT_BASE / f"exec-shard-{s_idx}-of-{s_tot}.json")
    out_path.parent.mkdir(parents=True, exist_ok=True)
    payload = {
        "schema_version": 1,
        "split": on_report.get("split", ""),
        "shard_index": s_idx,
        "shard_total": s_tot,
        "runs": runs,
    }
    out_path.write_text(json.dumps(payload, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"[t10-exec-shard] Written {len(runs)} run records -> {out_path}", flush=True)


if __name__ == "__main__":
    main()
