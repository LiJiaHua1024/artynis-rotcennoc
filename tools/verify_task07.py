"""One-command end-to-end verifier for Task 07 Criteria 1 through 5 (Criterion 7).

Cross-platform (Linux & Windows). Requires JAVA_HOME / JDK 17 (D2).
Locally refuses to start the full suite without explicit --allow-local-full (D18).

Usage:
    uv run --project tools python tools/verify_task07.py
    uv run --project tools python tools/verify_task07.py --criteria 1,2,3,4,5
"""

from __future__ import annotations

import argparse
import json
import shutil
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
OUT_ANALYSIS = CACHE / "analysis"
OUT_PROBE = CACHE / "probe"


def parse_criteria(spec: str) -> list[int]:
    items: list[int] = []
    for raw in spec.split(","):
        tok = raw.strip()
        if not tok:
            continue
        val = int(tok)
        if val < 1 or val > 5:
            raise ValueError(f"Invalid criterion number: {val} (must be 1..5)")
        if val not in items:
            items.append(val)
    if not items:
        raise ValueError("No criteria selected")
    return sorted(items)


def maybe_wrap_xvfb(cmd: list[str], base_env: dict[str, str]) -> tuple[list[str], dict[str, str]]:
    env = dict(base_env)
    if sys.platform.startswith("linux") and not env.get("DISPLAY"):
        xvfb = shutil.which("xvfb-run")
        if xvfb:
            env.setdefault("LIBGL_ALWAYS_SOFTWARE", "1")
            env.setdefault("GALLIUM_DRIVER", "llvmpipe")
            env.setdefault("MESA_GL_VERSION_OVERRIDE", "3.3")
            return [xvfb, "-a", "-s", "-screen 0 1280x720x24", *cmd], env
    return cmd, env


def run_step(
    title: str,
    cmd: list[str],
    env: dict[str, str],
    low_priority: bool,
    step_timings: list[dict],
) -> float:
    print(f"\n==================== {title} ====================", flush=True)
    t0 = time.monotonic()
    run_subprocess(cmd, cwd=ROOT, env=env, check=True, low_priority=low_priority)
    elapsed = round(time.monotonic() - t0, 1)
    step_timings.append({"step": title, "elapsed_s": elapsed, "status": "passed"})
    print(f"[OK] {title} finished in {elapsed:.1f}s", flush=True)
    return elapsed


def load_json_if_exists(path: Path) -> dict | None:
    if not path.is_file():
        return None
    return json.loads(path.read_text(encoding="utf-8"))


def build_summary(criteria: list[int], step_timings: list[dict], total_elapsed_s: float) -> tuple[dict, str]:
    summary: dict = {
        "passed": True,
        "criteria_requested": criteria,
        "total_elapsed_s": round(total_elapsed_s, 1),
        "steps": step_timings,
        "results": {},
    }
    lines = [
        "================ TASK 07 CRITERIA 1-5 SUMMARY ================",
        f"criteria={criteria} total_elapsed_s={total_elapsed_s:.1f}s",
    ]

    c124 = load_json_if_exists(OUT_ANALYSIS / "task07_c1_c2_c4.json") or {}
    c124_res = c124.get("results") or {}

    if 1 in criteria:
        r1 = c124_res.get("criterion_1") or {}
        ok = bool(r1.get("passed"))
        summary["passed"] = summary["passed"] and ok
        summary["results"]["criterion_1"] = {
            "passed": ok,
            "server_cold": (r1.get("server_cold") or {}).get("passed"),
            "server_warm_cache_hit": (r1.get("server_warm_cache_hit") or {}).get("passed"),
            "client": (r1.get("client") or {}).get("passed"),
        }
        lines.append(
            f"  [{'PASS' if ok else 'FAIL'}] Criterion 1: Unmodified testmod + harness "
            f"(server={summary['results']['criterion_1']['server_cold']}, "
            f"warm_cache={summary['results']['criterion_1']['server_warm_cache_hit']}, "
            f"client={summary['results']['criterion_1']['client']})"
        )

    if 2 in criteria:
        r2 = c124_res.get("criterion_2") or {}
        ok = bool(r2.get("passed"))
        summary["passed"] = summary["passed"] and ok
        sides = r2.get("sides") or {}
        summary["results"]["criterion_2"] = {
            "passed": ok,
            "server_equal": (sides.get("server") or {}).get("exact_equal"),
            "client_equal": (sides.get("client") or {}).get("exact_equal"),
        }
        lines.append(
            f"  [{'PASS' if ok else 'FAIL'}] Criterion 2: New test mod parity "
            f"(server_equal={summary['results']['criterion_2']['server_equal']}, "
            f"client_equal={summary['results']['criterion_2']['client_equal']})"
        )

    if 3 in criteria:
        r3 = load_json_if_exists(OUT_ANALYSIS / "task07_c3_summary.json") or {}
        ok = bool(r3.get("passed"))
        summary["passed"] = summary["passed"] and ok
        summary["results"]["criterion_3"] = {
            "passed": ok,
            "clean_forge_passed": r3.get("clean_forge_passed_count"),
            "clean_forge_total": r3.get("clean_forge_total_count"),
            "reverted_methods": r3.get("reverted_active_conflict_methods"),
            "actual_vs_reverted_passed": r3.get("actual_vs_reverted_forge_passed_count"),
            "actual_vs_reverted_total": r3.get("actual_vs_reverted_forge_total_count"),
            "unexplained_scenarios": r3.get("unexplained_scenarios"),
        }
        lines.append(
            f"  [{'PASS' if ok else 'FAIL'}] Criterion 3: 10 Verifier scenarios "
            f"(vs_clean={r3.get('clean_forge_passed_count')}/{r3.get('clean_forge_total_count')}, "
            f"vs_reverted_forge={r3.get('actual_vs_reverted_forge_passed_count')}/{r3.get('actual_vs_reverted_forge_total_count')}, "
            f"reverted_conflicts={len(r3.get('reverted_active_conflict_methods') or [])})"
        )

    if 4 in criteria:
        r4 = c124_res.get("criterion_4") or {}
        ok = bool(r4.get("passed"))
        summary["passed"] = summary["passed"] and ok
        cases = r4.get("cases") or {}
        summary["results"]["criterion_4"] = {
            "passed": ok,
            "cases_passed": sum(1 for v in cases.values() if isinstance(v, dict) and v.get("passed")),
            "cases_total": len(cases),
        }
        lines.append(
            f"  [{'PASS' if ok else 'FAIL'}] Criterion 4: Error parity + Mixin diagnostics "
            f"({summary['results']['criterion_4']['cases_passed']}/{summary['results']['criterion_4']['cases_total']} cases)"
        )

    if 5 in criteria:
        r5 = load_json_if_exists(OUT_ANALYSIS / "task07_c5_top100_worldrun.json") or {}
        ok = bool(r5.get("passed"))
        s5 = r5.get("summary") or {}
        summary["passed"] = summary["passed"] and ok
        summary["results"]["criterion_5"] = {
            "passed": ok,
            "groups_total": s5.get("groups_total"),
            "both_passed": s5.get("both_passed"),
            "baseline_already_failed": s5.get("baseline_already_failed"),
            "new_failures_non_render": s5.get("new_failures_non_render"),
            "new_failures_non_render_unexpected": s5.get("new_failures_non_render_unexpected"),
            "new_failures_render_d3": s5.get("new_failures_render_d3"),
            "failure_class_counts": s5.get("failure_class_counts"),
        }
        lines.append(
            f"  [{'PASS' if ok else 'FAIL'}] Criterion 5: Top-100 Fabric + Forge testmods 1200t world run "
            f"(groups={s5.get('groups_total')}, both_passed={s5.get('both_passed')}, "
            f"baseline_failed={s5.get('baseline_already_failed')}, "
            f"new_non_render={s5.get('new_failures_non_render')} [unexpected={s5.get('new_failures_non_render_unexpected')}], "
            f"new_render_d3={s5.get('new_failures_render_d3')}, classes={s5.get('failure_class_counts')})"
        )

    return summary, "\n".join(lines) + "\n"


def main() -> None:
    parser = argparse.ArgumentParser(description="One-command verification of Task 07 Criteria 1 through 5.")
    parser.add_argument("--criteria", default="1,2,3,4,5", help="Comma-separated criteria subset from 1..5")
    parser.add_argument("--skip-setup", action="store_true", help="Skip tools/setup_cache.py")
    parser.add_argument("--skip-build", action="store_true", help="Skip Gradle :kernel:build :patches:build :verifier:jar")
    parser.add_argument("--c5-shard", default="", help="Optional shard for Criterion 5, e.g. 1/5")
    parser.add_argument("--c5-groups", default="", help="Optional comma-separated group filter for Criterion 5")
    parser.add_argument("--c5-ticks", type=int, default=1200, help="Ticks per group for Criterion 5 (default: 1200)")
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    parser.add_argument("--allow-local-full", action="store_true", help="Required locally to run multi-criterion or C5 full suite")
    args = parser.parse_args()

    criteria = parse_criteria(args.criteria)
    if len(criteria) > 1 or (5 in criteria and not args.c5_shard and not args.c5_groups):
        require_explicit_local_full(
            args.allow_local_full,
            "tools/verify_task07.py (Task 07 full verification Criteria 1-5)",
            hint="Use --criteria 1 or run via GitHub Actions (.github/workflows/07-mod-loading.yml).",
        )

    t_total = time.monotonic()
    env = jdk17_env()
    py = sys.executable
    lp_flag = "--low-priority" if args.low_priority else "--no-low-priority"
    step_timings: list[dict] = []

    if not args.skip_setup:
        setup_cmd = [py, "tools/setup_cache.py"]
        if 5 not in criteria:
            setup_cmd.append("--skip-mods")
        run_step("0a. Populate / Verify Cache", setup_cmd, env, args.low_priority, step_timings)

    if not args.skip_build:
        run_step(
            "0b. Build :kernel, :patches, :verifier",
            [*gradlew_cmd(ROOT), "--no-daemon", ":kernel:build", ":patches:build", ":verifier:jar"],
            env,
            args.low_priority,
            step_timings,
        )

    c124_selected = [c for c in (1, 2, 4) if c in criteria]
    if c124_selected:
        c124_cmd, c124_env = maybe_wrap_xvfb(
            [
                py, "tools/verify_task07_c1_c2_c4.py",
                "--criteria", ",".join(str(c) for c in c124_selected),
                f"--max-threads={args.max_threads}",
                lp_flag,
            ],
            env,
        )
        run_step(
            f"1-4. Criteria {c124_selected} (Unmodified TestMods, Parity Mod, Error Parity)",
            c124_cmd,
            c124_env,
            args.low_priority,
            step_timings,
        )

    if 3 in criteria:
        run_step(
            "3. Verifier 10 Scenarios + Active Conflict Method Revert Proof",
            [
                py, "tools/verify_task07_c3_scenarios.py",
                f"--max-threads={args.max_threads}",
                lp_flag,
            ],
            env,
            args.low_priority,
            step_timings,
        )

    if 5 in criteria:
        c5_base = [
            py, "tools/verify_task07_c5_top100_worldrun.py",
            f"--ticks={args.c5_ticks}",
            f"--max-threads={args.max_threads}",
            lp_flag,
        ]
        if args.c5_shard:
            c5_base.extend(["--shard", args.c5_shard])
        if args.c5_groups:
            c5_base.extend(["--groups", args.c5_groups])
        if args.allow_local_full:
            c5_base.append("--allow-local-full")
        c5_cmd, c5_env = maybe_wrap_xvfb(c5_base, env)
        run_step(
            f"5. Top-100 Fabric Mods + Forge Test Mods World Run ({args.c5_ticks} ticks)",
            c5_cmd,
            c5_env,
            args.low_priority,
            step_timings,
        )

    total_elapsed = time.monotonic() - t_total
    summary, text = build_summary(criteria, step_timings, total_elapsed)
    OUT_ANALYSIS.mkdir(parents=True, exist_ok=True)
    OUT_PROBE.mkdir(parents=True, exist_ok=True)
    (OUT_ANALYSIS / "task07_summary.json").write_text(
        json.dumps(summary, indent=2, ensure_ascii=False), encoding="utf-8"
    )
    (OUT_PROBE / "task07_summary.txt").write_text(text, encoding="utf-8")
    print("\n" + text, flush=True)
    if not summary["passed"]:
        sys.exit(1)


if __name__ == "__main__":
    main()
