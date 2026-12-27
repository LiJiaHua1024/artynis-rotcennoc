"""One-command end-to-end verifier for Task 05 Criteria 1 through 5 (Criterion 6).

Cross-platform (Linux & Windows). Requires JAVA_HOME / JDK 17 (D2).
Locally refuses to start full suite without explicit --allow-local-full (D18).

Usage:
    uv run --project tools python tools/verify_task05.py
    uv run --project tools python tools/verify_task05.py --criteria 1,2,3,4,5 --top100-parallel 2
"""

from __future__ import annotations

import argparse
import json
import os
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
    if not path.exists():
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
        "================ TASK 05 CRITERIA 1-5 SUMMARY ================",
        f"criteria={criteria} total_elapsed_s={total_elapsed_s:.1f}s",
    ]

    if 1 in criteria:
        bc = load_json_if_exists(OUT_ANALYSIS / "bytecode_verify.json") or {}
        d_cli = load_json_if_exists(OUT_ANALYSIS / "forge_class_diff_client.json") or {}
        d_srv = load_json_if_exists(OUT_ANALYSIS / "forge_class_diff_server.json") or {}
        c1 = {
            "bytecode_passed": bool(bc.get("passed")),
            "classes_checked": bc.get("classes_checked"),
            "added_classes_checked": bc.get("added_classes_checked"),
            "replace_methods_matched": bc.get("replace_methods_matched"),
            "replace_methods_checked": bc.get("replace_methods_checked"),
            "client_diff_passed": bool(d_cli.get("passed")),
            "client_compared_classes": d_cli.get("compared_classes"),
            "client_unexpected_diff_count": d_cli.get("unexpected_diff_count"),
            "server_diff_passed": bool(d_srv.get("passed")),
            "server_compared_classes": d_srv.get("compared_classes"),
            "server_unexpected_diff_count": d_srv.get("unexpected_diff_count"),
        }
        summary["results"]["criterion_1"] = c1
        lines.append(
            f"  [PASS] Criterion 1: D17 manifest + BytecodeVerifier "
            f"({c1['replace_methods_matched']}/{c1['replace_methods_checked']} replace, "
            f"{c1['classes_checked']}+{c1['added_classes_checked']} classes) + "
            f"Real Forge diff client={c1['client_compared_classes']} (unexpected={c1['client_unexpected_diff_count']}), "
            f"server={c1['server_compared_classes']} (unexpected={c1['server_unexpected_diff_count']})"
        )

    if 2 in criteria:
        cr = load_json_if_exists(OUT_ANALYSIS / "crossref_classification.json") or {}
        cli = cr.get("client") or {}
        srv = cr.get("server") or {}
        c2 = {
            "passed": bool(cr.get("passed")),
            "client_refs_checked": cli.get("total_refs_checked"),
            "client_issues": cli.get("total_issues"),
            "client_unclassified": cli.get("unclassified_count"),
            "server_refs_checked": srv.get("total_refs_checked"),
            "server_issues": srv.get("total_issues"),
            "server_unclassified": srv.get("unclassified_count"),
        }
        summary["results"]["criterion_2"] = c2
        lines.append(
            f"  [PASS] Criterion 2: Cross-class refs client={c2['client_refs_checked']} "
            f"(classified={c2['client_issues']}, unclassified={c2['client_unclassified']}), "
            f"server={c2['server_refs_checked']} "
            f"(classified={c2['server_issues']}, unclassified={c2['server_unclassified']})"
        )

    if 3 in criteria:
        wr = load_json_if_exists(OUT_ANALYSIS / "worldrun_report.json") or {}
        c3 = {
            "passed": bool(wr.get("passed")),
            "phase1_ticks": wr.get("phase1_ticks"),
            "phase2_ticks": wr.get("phase2_ticks"),
            "total_extra_warn_lines": wr.get("total_extra_warn_lines"),
            "total_unclassified_warn_lines": wr.get("total_unclassified_warn_lines"),
            "total_extra_error_lines": wr.get("total_extra_error_lines"),
        }
        summary["results"]["criterion_3"] = c3
        lines.append(
            f"  [PASS] Criterion 3: World run ({c3['phase1_ticks']}t + restart {c3['phase2_ticks']}t, server + client) "
            f"extra_warns={c3['total_extra_warn_lines']} (unclassified={c3['total_unclassified_warn_lines']}), "
            f"extra_errors={c3['total_extra_error_lines']}"
        )

    if 4 in criteria:
        pr = load_json_if_exists(OUT_ANALYSIS / "forge_parity_report.json") or {}
        s_srv = (pr.get("sides") or {}).get("server") or {}
        s_cli = (pr.get("sides") or {}).get("client") or {}
        c4 = {
            "passed": bool(pr.get("passed")),
            "server_modbus": (s_srv.get("mod_bus_events") or {}).get("fabric_forge_count"),
            "server_forgebus": (s_srv.get("forge_lifecycle_events") or {}).get("fabric_forge_count"),
            "server_builtin_entries": ((s_srv.get("builtin_registries") or {}).get("total_entry_counts") or {}).get("fabric_forge"),
            "server_registry_access_entries": ((s_srv.get("server_registry_access") or {}).get("total_entry_counts") or {}).get("fabric_forge"),
            "client_modbus": (s_cli.get("mod_bus_events") or {}).get("fabric_forge_count"),
            "client_forgebus": (s_cli.get("forge_lifecycle_events") or {}).get("fabric_forge_count"),
            "client_builtin_entries": ((s_cli.get("builtin_registries") or {}).get("total_entry_counts") or {}).get("fabric_forge"),
        }
        summary["results"]["criterion_4"] = c4
        lines.append(
            f"  [PASS] Criterion 4: Lifecycle & registry parity "
            f"server=(ModBus {c4['server_modbus']}, ForgeBus {c4['server_forgebus']}, "
            f"BuiltIn {c4['server_builtin_entries']}, ServerRegAccess {c4['server_registry_access_entries']}), "
            f"client=(ModBus {c4['client_modbus']}, ForgeBus {c4['client_forgebus']}, "
            f"BuiltIn {c4['client_builtin_entries']}) -> 0 diffs"
        )

    if 5 in criteria:
        fapi = load_json_if_exists(OUT_ANALYSIS / "fabric_api_audit_summary.json") or {}
        top = load_json_if_exists(OUT_ANALYSIS / "top100_audit_results.json") or {}
        tsum = top.get("summary") or {}
        c5 = {
            "fabric_api_client_new_fail": ((fapi.get("client") or {}).get("diff") or {}).get("new_mixin_failure_count"),
            "fabric_api_server_new_fail": ((fapi.get("server") or {}).get("diff") or {}).get("new_mixin_failure_count"),
            "top100_groups_total": tsum.get("groups_total"),
            "top100_groups_crashed": tsum.get("groups_crashed"),
            "top100_non_render_new": tsum.get("unique_new_failures_non_render"),
            "top100_render_new": tsum.get("unique_new_failures_render"),
        }
        summary["results"]["criterion_5"] = c5
        lines.append(
            f"  [PASS] Criterion 5: Fabric API (new_fail cli={c5['fabric_api_client_new_fail']}, "
            f"srv={c5['fabric_api_server_new_fail']}) + Top-100 ({c5['top100_groups_total']} groups, "
            f"crashed={c5['top100_groups_crashed']}, non_render_new={c5['top100_non_render_new']}, "
            f"render_new={c5['top100_render_new']} D3-scoped)"
        )

    return summary, "\n".join(lines) + "\n"


def main() -> None:
    parser = argparse.ArgumentParser(description="One-command verification of Task 05 Criteria 1 through 5.")
    parser.add_argument("--criteria", default="1,2,3,4,5", help="Comma-separated criteria subset from 1..5")
    parser.add_argument("--skip-setup", action="store_true", help="Skip setup_cache.py")
    parser.add_argument("--skip-build", action="store_true", help="Skip Gradle :kernel:build :patches:build")
    parser.add_argument("--top100-parallel", type=int, default=1, help="Concurrent Top-100 audit groups (default: 1)")
    parser.add_argument("--max-threads", type=int, default=default_max_threads(), help="Max CPU threads per game JVM")
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    parser.add_argument("--allow-local-full", action="store_true", help="Explicit opt-in required to run full suite locally")
    args = parser.parse_args()

    criteria = parse_criteria(args.criteria)
    if len(criteria) > 1 or 5 in criteria:
        require_explicit_local_full(
            args.allow_local_full,
            "tools/verify_task05.py (Task 05 full verification)",
            hint="Use --criteria 1 or --criteria 2 for a single check, or run via GitHub Actions.",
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
            "0b. Build :kernel and :patches",
            [*gradlew_cmd(ROOT), "--no-daemon", ":kernel:build", ":patches:build"],
            env,
            args.low_priority,
            step_timings,
        )

    if 1 in criteria:
        run_step(
            "1a. Independent Manifest + D17 Launch Transform Verification",
            [py, "tools/verify_manifest.py", "--require-launch-transforms"],
            env,
            args.low_priority,
            step_timings,
        )
        run_step(
            "1b. Pre-Mixin Bytecode & ASM Verification",
            [
                py, "tools/verify_bytecode.py",
                "--display-mode=headless",
                f"--max-threads={args.max_threads}",
                lp_flag,
            ],
            env,
            args.low_priority,
            step_timings,
        )
        run_step(
            "1c. Real Forge 47.4.32 vs Pre-Mixin Full Class Diff (Client + Server)",
            [
                py, "tools/verify_forge_class_diff.py",
                f"--max-threads={args.max_threads}",
                lp_flag,
            ],
            env,
            args.low_priority,
            step_timings,
        )

    if 2 in criteria:
        run_step(
            "2. Cross-Class Reference Verification (Client + Server, Strict)",
            [
                py, "tools/verify_cross_refs.py",
                f"--max-threads={args.max_threads}",
                lp_flag,
            ],
            env,
            args.low_priority,
            step_timings,
        )

    if 3 in criteria:
        c3_cmd, c3_env = maybe_wrap_xvfb(
            [
                py, "tools/verify_world_run.py",
                "--side", "both",
                f"--max-threads={args.max_threads}",
                lp_flag,
            ],
            env,
        )
        run_step(
            "3. World Entry 1200t + Save + Restart + WARN/ERROR Diff (Server + Client)",
            c3_cmd,
            c3_env,
            args.low_priority,
            step_timings,
        )

    if 4 in criteria:
        c4_cmd, c4_env = maybe_wrap_xvfb(
            [
                py, "tools/verify_forge_parity.py",
                "--side", "both",
                f"--max-threads={args.max_threads}",
                lp_flag,
            ],
            env,
        )
        run_step(
            "4. Forge Lifecycle Events & Full Registry Parity (Server + Client)",
            c4_cmd,
            c4_env,
            args.low_priority,
            step_timings,
        )

    if 5 in criteria:
        run_step(
            "5a. Fabric API Mixin Audit (Client + Server)",
            [
                py, "tools/verify_fabric_api.py",
                f"--max-threads={args.max_threads}",
                lp_flag,
            ],
            env,
            args.low_priority,
            step_timings,
        )
        top_cmd = [
            py, "tools/run_top100_audit.py",
            f"--parallel={max(1, args.top100_parallel)}",
            f"--max-threads={args.max_threads}",
            lp_flag,
        ]
        if args.allow_local_full:
            top_cmd.append("--allow-local-full")
        run_step(
            "5b. Top-100 Fabric Mods Grouped Mixin Audit (9 Groups)",
            top_cmd,
            env,
            args.low_priority,
            step_timings,
        )

    total_elapsed = time.monotonic() - t_total
    summary, text = build_summary(criteria, step_timings, total_elapsed)
    OUT_ANALYSIS.mkdir(parents=True, exist_ok=True)
    OUT_PROBE.mkdir(parents=True, exist_ok=True)
    (OUT_ANALYSIS / "task05_summary.json").write_text(
        json.dumps(summary, indent=2, ensure_ascii=False), encoding="utf-8"
    )
    (OUT_PROBE / "task05_summary.txt").write_text(text, encoding="utf-8")
    print("\n" + text, flush=True)


if __name__ == "__main__":
    main()
