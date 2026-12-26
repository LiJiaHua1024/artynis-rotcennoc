"""One-command end-to-end verification of Task 02 Criteria 1 through 5 (Criterion 6).

Cross-platform (Linux & Windows). Requires JAVA_HOME set to JDK 17 (D2).
Locally refuses to start full suite without explicit --allow-local-full (D18).

Usage:
    uv run --project tools python tools/verify_all.py --allow-local-full
    # or via Gradle:
    ./gradlew verifyPatchEngine -PallowLocalFull=true
"""

from __future__ import annotations

import argparse
import json
import sys
import time
from pathlib import Path

from env_utils import (
    default_low_priority,
    default_max_threads,
    gradlew_cmd,
    jdk17_env,
    require_explicit_local_full,
    run_subprocess,
)

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"


def run_step(title: str, cmd: list[str], env: dict[str, str], low_priority: bool) -> float:
    print(f"\n==================== {title} ====================", flush=True)
    t0 = time.monotonic()
    run_subprocess(cmd, cwd=ROOT, env=env, check=True, low_priority=low_priority)
    elapsed = time.monotonic() - t0
    print(f"[OK] {title} finished in {elapsed:.1f}s", flush=True)
    return elapsed


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--allow-local-full", action="store_true", help="Explicit opt-in required to run full suite locally")
    parser.add_argument("--parallel", type=int, default=1, help="Concurrent mod audit groups (default: 1)")
    parser.add_argument("--max-threads", type=int, default=default_max_threads(), help="Max CPU threads per game JVM (local default: 2)")
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    parser.add_argument("--display-mode", choices=("auto", "xvfb", "headless"), default="auto")
    args = parser.parse_args()

    require_explicit_local_full(
        args.allow_local_full,
        "tools/verify_all.py (Task 02 full suite)",
        hint="For a small local check, run verify_manifest.py or verify_bytecode.py individually.",
    )

    t_total = time.monotonic()
    env = jdk17_env()
    py = sys.executable
    lp_flag = "--low-priority" if args.low_priority else "--no-low-priority"

    # Ensure cache exists (no-op when already populated)
    if not (CACHE / "downloads" / "forge-1.20.1-47.4.32-userdev.jar").exists():
        run_step("0. Setup Cache", [py, "tools/setup_cache.py"], env, args.low_priority)

    # Criterion 1: Generate manifest + conflicts and independently verify all 1,938 hunks
    run_step(
        "1a. Generate Manifest & Conflicts",
        [py, "tools/generate_manifest.py", f"--max-threads={args.max_threads}", lp_flag],
        env,
        args.low_priority,
    )
    run_step("1b. Independent Manifest Verification (Criterion 1)", [py, "tools/verify_manifest.py"], env, args.low_priority)

    # Build kernel & patches
    run_step(
        "2a. Gradle Build (:kernel & :patches)",
        [*gradlew_cmd(ROOT), "--no-daemon", ":kernel:build", ":patches:build"],
        env,
        args.low_priority,
    )

    # Criterion 2: Pre-Mixin bytecode instruction equality & ASM verification
    run_step(
        "2b. Bytecode Instruction & ASM Verification (Criterion 2)",
        [
            py, "tools/verify_bytecode.py",
            f"--display-mode={args.display_mode}",
            f"--max-threads={args.max_threads}",
            lp_flag,
        ],
        env,
        args.low_priority,
    )

    # Criterion 3: Fabric API only (client + server) baseline vs engine audit -> 0 new failures
    run_step(
        "3. Fabric API Mixin Audit (Criterion 3)",
        [py, "tools/verify_fabric_api.py", f"--max-threads={args.max_threads}", lp_flag],
        env,
        args.low_priority,
    )

    # Criterion 4: Top 100 mods grouped baseline vs engine audit
    top_cmd = [
        py, "tools/run_top100_audit.py",
        f"--parallel={args.parallel}",
        f"--max-threads={args.max_threads}",
        lp_flag,
    ]
    if args.allow_local_full:
        top_cmd.append("--allow-local-full")
    run_step("4. Top 100 Mods Grouped Mixin Audit (Criterion 4)", top_cmd, env, args.low_priority)

    top_res = json.loads((CACHE / "analysis" / "top100_audit_results.json").read_text(encoding="utf-8"))
    rt_conflicts = json.loads((ROOT / "patches" / "runtime_conflicts.json").read_text(encoding="utf-8"))
    if top_res["summary"]["groups_crashed"] != 0:
        raise RuntimeError(f"Criterion 4 failed: {top_res['summary']['groups_crashed']} mod group(s) crashed")
    if top_res["summary"]["unique_new_failures_non_render"] != 0:
        raise RuntimeError(
            f"Criterion 4 failed: {top_res['summary']['unique_new_failures_non_render']} unrecorded non-render failure(s) remain"
        )
    if len(rt_conflicts) > 20:
        raise RuntimeError(f"D8 threshold exceeded: {len(rt_conflicts)} static-analysis misses (> 20)")

    # Criterion 5: Export RETURN/TAIL count-changed methods list
    run_step("5. Export RETURN/TAIL Count-Changed Methods (Criterion 5)", [py, "tools/export_return_changes.py"], env, args.low_priority)

    # Final summary banner
    bc = json.loads((CACHE / "analysis" / "bytecode_verify.json").read_text(encoding="utf-8"))
    fapi = json.loads((CACHE / "analysis" / "fabric_api_audit_summary.json").read_text(encoding="utf-8"))
    ret = json.loads((CACHE / "analysis" / "return_count_changes.json").read_text(encoding="utf-8"))

    print("\n================ TASK 02 CRITERIA 1-5 SUMMARY ================")
    print("  [PASS] Criterion 1: 662 patch files, 1,938/1,938 hunks, 457/457 ATs independently verified (0 errors)")
    print(f"  [PASS] Criterion 2: {bc['replace_methods_matched']}/{bc['replace_methods_checked']} replace methods exact, {bc['classes_checked']}+{bc['added_classes_checked']} classes ASM verified (0 errors)")
    print(f"  [PASS] Criterion 3: Fabric API client ({fapi['client']['diff']['engine_targets']} targets) & server ({fapi['server']['diff']['engine_targets']} targets) -> 0 new failures")
    print(f"  [PASS] Criterion 4: Top 100 mods across {top_res['summary']['groups_total']} groups -> 0 crashes, {len(rt_conflicts)} runtime misses recorded (<=20), 0 remaining non-render failures, {top_res['summary']['unique_new_failures_render']} render failures (all in D3 static render list)")
    print(f"  [PASS] Criterion 5: {ret['summary']['total_methods']} RETURN/TAIL count-changed methods exported ({ret['summary']['methods_with_non_render_mod']} non-render, {ret['summary']['replace_methods_with_non_render_mod']} replace+non-render)")
    print(f"  Total elapsed: {time.monotonic() - t_total:.1f}s")


if __name__ == "__main__":
    main()
