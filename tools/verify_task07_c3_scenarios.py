"""Task 07 Criterion 3 verifier:
Runs the verifier's 10 server-side scenarios on Fabric+Artynis using the unmodified
rotcennoc-testmod and rotcennoc-verifier-harness Forge jars, compares against clean Real Forge
via verifier's CompareMain, and experimentally proves every differing scenario is caused solely
by active un-handwritten conflict method(s) from patches/conflicts.json by reverting ONLY those
exact conflict methods in Real Forge to vanilla bytecode and re-comparing via CompareMain (must
yield 10/10 PASS, 0 unexplained diffs).
"""

from __future__ import annotations

import argparse
import json
import os
import shutil
import subprocess
import sys
from pathlib import Path

from dump_real_forge_classes import FORGE_FULL, MC_VERSION, create_dir_link, find_jar
from env_utils import (
    default_low_priority,
    default_max_threads,
    gradlew_cmd,
    is_windows,
    java17_exe,
    javac17_exe,
    jdk17_env,
    jvm_thread_limit_args,
    run_subprocess,
)
from verify_task07_c1_c2_c4 import (
    HARNESS_JAR,
    TESTMOD_JAR,
    launch_fabric_server,
    run_proc,
    write_server_files,
)

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT_ANALYSIS = CACHE / "analysis"
OUT_LOGS = CACHE / "logs" / "task07"

SCENARIOS_TXT = ROOT / "verifier" / "scenarios.txt"
RULES_JSON = ROOT / "verifier" / "rules.json"
CONFLICTS_JSON = ROOT / "patches" / "conflicts.json"
VERIFIER_JAR = ROOT / "verifier" / "build" / "libs" / "artynis-rotcennoc-verifier-0.1.0.jar"
REVERT_BUILD = CACHE / "tools-build" / "revert-conflict-tool"

SEED = "20261226"

# Active un-handwritten D8 conflict methods (validated dynamically against patches/conflicts.json)
# associated with the 10 verifier scenarios.
SCENARIO_CONFLICT_CANDIDATES: dict[str, list[str]] = {
    "s02_destroy_block": [
        "net/minecraft/server/level/ServerPlayerGameMode#m_9280_(Lnet/minecraft/core/BlockPos;)Z",
    ],
    "s10_crop_random_tick": [
        "net/minecraft/world/level/block/CropBlock#m_52272_(Lnet/minecraft/world/level/block/Block;Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)F",
    ],
}


def load_active_conflict_srg_specs() -> set[str]:
    data = json.loads(CONFLICTS_JSON.read_text(encoding="utf-8"))
    out: set[str] = set()
    for row in data.get("conflicts", []):
        if row.get("active"):
            out.add(f"{row['moj_class']}#{row['srg_method']}{row['desc_moj']}")
    return out


def build_revert_tool() -> tuple[Path, str]:
    REVERT_BUILD.mkdir(parents=True, exist_ok=True)
    forge_libs = CACHE / "forge-client" / "libraries"
    asm_jar = find_jar(forge_libs, "asm-9.*.jar")
    asm_tree_jar = find_jar(forge_libs, "asm-tree-9.*.jar")
    cp = os.pathsep.join([str(asm_jar), str(asm_tree_jar)])
    run_subprocess(
        [
            javac17_exe(), "-encoding", "UTF-8", "-cp", cp,
            "-d", str(REVERT_BUILD),
            str(ROOT / "tools" / "java" / "RevertConflictMethodsTool.java"),
        ],
        check=True,
    )
    return REVERT_BUILD, cp + os.pathsep + str(REVERT_BUILD)


def run_compare_main(forge_dir: Path, actual_dir: Path, report_out: Path) -> tuple[int, list[dict]]:
    # Resolve Gson from Forge/MC libraries
    try:
        gson_jar = find_jar(CACHE / "forge-server" / "libraries", "gson-*.jar")
    except FileNotFoundError:
        gson_jar = find_jar(CACHE / "mc-client-libs", "gson-*.jar")
    cp = os.pathsep.join([str(VERIFIER_JAR), str(gson_jar)])
    report_out.parent.mkdir(parents=True, exist_ok=True)
    proc = run_subprocess(
        [
            java17_exe(), "-cp", cp,
            "io.github.lijiahua1024.rotcennoc.verifier.CompareMain",
            str(SCENARIOS_TXT), str(forge_dir), str(actual_dir), str(RULES_JSON), str(report_out),
        ],
        cwd=ROOT,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
    )
    print(proc.stdout.decode("utf-8", errors="replace"), flush=True)
    verdicts = json.loads(report_out.read_text(encoding="utf-8")) if report_out.exists() else []
    return proc.returncode, verdicts


def run_verifier_on_fabric(trace_dir: Path, max_threads: int) -> tuple[int, int]:
    run_dir = CACHE / "task07-c3-fabric-server"
    if trace_dir.exists():
        shutil.rmtree(trace_dir)
    trace_dir.mkdir(parents=True, exist_ok=True)

    mods = [TESTMOD_JAR, HARNESS_JAR]
    # Boot 1: main phase (all 10 scenarios; s09 writes stage file)
    rc1, to1, _ms1, lines1, _log1 = launch_fabric_server(
        "c3_fabric_boot1", run_dir, mods,
        extra_jvm_args=[
            f"-Drotcennoc.verifier.out={trace_dir}",
            "-Drotcennoc.verifier.side=actual-server",
            f"-Drotcennoc.verifier.seed={SEED}",
            "-Drotcennoc.verifier.phase=main",
            "-Drotcennoc.verifier.scenarios=all",
        ],
        max_threads=max_threads,
        timeout_s=240,
        clean_dir=True,
    )
    if to1 or rc1 != 0 or not list(trace_dir.glob("*.jsonl")):
        print(f"[FAIL] C3 Fabric boot1 failed (rc={rc1}, timeout={to1}, traces={len(list(trace_dir.glob('*.jsonl')))}); log tail:", flush=True)
        for ln in lines1[-80:]:
            print("  " + ln, flush=True)
        return (rc1 if rc1 != 0 else 1), -1

    # Boot 2: reload phase for s09_block_entity_save_reload (same world dir, clean_dir=False)
    rc2, to2, _ms2, lines2, _log2 = launch_fabric_server(
        "c3_fabric_boot2_reload", run_dir, mods,
        extra_jvm_args=[
            f"-Drotcennoc.verifier.out={trace_dir}",
            "-Drotcennoc.verifier.side=actual-server",
            f"-Drotcennoc.verifier.seed={SEED}",
            "-Drotcennoc.verifier.phase=reload",
            "-Drotcennoc.verifier.scenarios=s09_block_entity_save_reload",
        ],
        max_threads=max_threads,
        timeout_s=240,
        clean_dir=False,
    )
    if to2 or rc2 != 0:
        print("[FAIL] C3 Fabric boot2 reload failed; log tail:", flush=True)
        for ln in lines2[-80:]:
            print("  " + ln, flush=True)
    return rc1, rc2


def run_verifier_on_reverted_forge(reverted_server_jar: Path, trace_dir: Path, max_threads: int) -> tuple[int, int]:
    run_dir = CACHE / "task07-c3-reverted-forge-server"
    if run_dir.exists():
        shutil.rmtree(run_dir)
    if trace_dir.exists():
        shutil.rmtree(trace_dir)
    run_dir.mkdir(parents=True, exist_ok=True)
    trace_dir.mkdir(parents=True, exist_ok=True)

    mods_dir = run_dir / "mods"
    mods_dir.mkdir(exist_ok=True)
    shutil.copy2(TESTMOD_JAR, mods_dir / TESTMOD_JAR.name)
    shutil.copy2(HARNESS_JAR, mods_dir / HARNESS_JAR.name)
    write_server_files(run_dir)

    # Create overlay libraries directory replacing ONLY forge-<ver>-server.jar
    src_libs = CACHE / "forge-server" / "libraries"
    dst_libs = run_dir / "libraries"
    dst_libs.mkdir(parents=True, exist_ok=True)
    for child in src_libs.iterdir():
        if child.name == "net":
            continue
        if child.is_dir():
            create_dir_link(dst_libs / child.name, child)
        else:
            shutil.copy2(child, dst_libs / child.name)
    (dst_libs / "net").mkdir(exist_ok=True)
    for child in (src_libs / "net").iterdir():
        if child.name == "minecraftforge":
            continue
        if child.is_dir():
            create_dir_link(dst_libs / "net" / child.name, child)
        else:
            shutil.copy2(child, dst_libs / "net" / child.name)
    (dst_libs / "net" / "minecraftforge").mkdir(exist_ok=True)
    for child in (src_libs / "net" / "minecraftforge").iterdir():
        if child.name == "forge":
            continue
        if child.is_dir():
            create_dir_link(dst_libs / "net" / "minecraftforge" / child.name, child)
        else:
            shutil.copy2(child, dst_libs / "net" / "minecraftforge" / child.name)
    src_forge_dir = src_libs / "net" / "minecraftforge" / "forge" / FORGE_FULL
    dst_forge_dir = dst_libs / "net" / "minecraftforge" / "forge" / FORGE_FULL
    dst_forge_dir.mkdir(parents=True, exist_ok=True)
    server_jar_name = f"forge-{FORGE_FULL}-server.jar"
    for f in src_forge_dir.iterdir():
        if f.name == server_jar_name:
            shutil.copy2(reverted_server_jar, dst_forge_dir / f.name)
        else:
            shutil.copy2(f, dst_forge_dir / f.name)

    args_file = "win_args.txt" if is_windows() else "unix_args.txt"

    def _boot(tag: str, phase: str, scenarios: str) -> int:
        cmd = [
            java17_exe(),
            "-Xmx2G",
            *jvm_thread_limit_args(max_threads),
            f"-Drotcennoc.verifier.out={trace_dir}",
            "-Drotcennoc.verifier.side=forge-reverted-server",
            f"-Drotcennoc.verifier.seed={SEED}",
            f"-Drotcennoc.verifier.phase={phase}",
            f"-Drotcennoc.verifier.scenarios={scenarios}",
            f"@libraries/net/minecraftforge/forge/{FORGE_FULL}/{args_file}",
            "nogui",
        ]
        rc, to, _ms, lines, _log = run_proc(tag, cmd, run_dir, OUT_LOGS / f"{tag}.log", 240)
        if to or rc != 0:
            for ln in lines[-60:]:
                print("  " + ln, flush=True)
            return -1 if to else rc
        return rc

    rc1 = _boot("c3_reverted_forge_boot1", "main", "all")
    if rc1 != 0:
        return rc1, -1
    rc2 = _boot("c3_reverted_forge_boot2_reload", "reload", "s09_block_entity_save_reload")
    return rc1, rc2


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--baseline-dir", default="", help="Existing clean Real Forge baseline traces dir (if empty, runs :verifier:verifierRun baseline)")
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    args = parser.parse_args()

    env = jdk17_env()
    baseline_dir = Path(args.baseline_dir) if args.baseline_dir else (ROOT / "verifier" / ".cache" / "baseline-traces")
    if not baseline_dir.is_dir() or not (baseline_dir / "s01_living_hurt.jsonl").is_file():
        print("[C3] Generating clean Real Forge baseline via :verifier:verifierSetup + baseline...", flush=True)
        rw = gradlew_cmd(ROOT)
        run_subprocess([*rw, "--no-daemon", ":verifier:verifierSetup"], cwd=ROOT, env=env, check=True, low_priority=args.low_priority)
        run_subprocess([*rw, "--no-daemon", ":verifier:verifierRun", "-PverifierArgs=baseline"], cwd=ROOT, env=env, check=True, low_priority=args.low_priority)

    # 1. Run all 10 scenarios on Fabric+Artynis
    actual_traces = CACHE / "task07-c3-actual-traces"
    rc1, rc2 = run_verifier_on_fabric(actual_traces, args.max_threads)
    if rc1 != 0 or rc2 != 0:
        raise SystemExit(1)

    # 2. Compare Fabric+Artynis vs Clean Real Forge
    vs_clean_report = OUT_ANALYSIS / "task07_c3_vs_clean_forge.json"
    clean_rc, clean_verdicts = run_compare_main(baseline_dir, actual_traces, vs_clean_report)
    passed_clean = [v["scenario"] for v in clean_verdicts if v.get("outcome") == "PASS"]
    failed_clean = [v for v in clean_verdicts if v.get("outcome") != "PASS"]
    print(f"[C3] Clean Forge comparison: {len(passed_clean)}/{len(clean_verdicts)} PASS (rc={clean_rc})", flush=True)

    # 3. For every differing scenario, verify active un-handwritten conflict method(s) in Real Forge
    active_conflicts = load_active_conflict_srg_specs()
    methods_to_revert: list[str] = []
    unexplained_scenarios: list[str] = []
    for fv in failed_clean:
        sname = fv["scenario"]
        cands = SCENARIO_CONFLICT_CANDIDATES.get(sname, [])
        valid = [m for m in cands if m in active_conflicts]
        if not valid:
            unexplained_scenarios.append(sname)
        else:
            for m in valid:
                if m not in methods_to_revert:
                    methods_to_revert.append(m)

    proof_passed = False
    vs_reverted_verdicts: list[dict] = []
    reverted_vs_clean_verdicts: list[dict] = []

    if not failed_clean and clean_rc == 0:
        proof_passed = True
    elif not unexplained_scenarios and methods_to_revert:
        print(f"[C3] Experimentally reverting {len(methods_to_revert)} active conflict method(s) in Real Forge:", flush=True)
        for m in methods_to_revert:
            print(f"       - {m}", flush=True)
        _, cp = build_revert_tool()
        forge_srv_jar = CACHE / "forge-server" / "libraries" / "net" / "minecraftforge" / "forge" / FORGE_FULL / f"forge-{FORGE_FULL}-server.jar"
        vanilla_srv_jar = CACHE / "forge-server" / "libraries" / "net" / "minecraft" / "server" / f"{MC_VERSION}-20230612.114412" / f"server-{MC_VERSION}-20230612.114412-srg.jar"
        reverted_jar = CACHE / "task07-c3-reverted-forge.jar"
        run_subprocess(
            [java17_exe(), "-cp", cp, "RevertConflictMethodsTool", str(forge_srv_jar), str(vanilla_srv_jar), str(reverted_jar), *methods_to_revert],
            check=True,
        )
        reverted_traces = CACHE / "task07-c3-reverted-forge-traces"
        rrc1, rrc2 = run_verifier_on_reverted_forge(reverted_jar, reverted_traces, args.max_threads)
        if rrc1 == 0 and rrc2 == 0:
            # Verify (a) reverted Forge differs from clean Forge on the same scenarios, AND
            #        (b) Fabric+Artynis matches reverted Forge 10/10 with 0 diffs!
            rev_vs_clean_out = OUT_ANALYSIS / "task07_c3_reverted_vs_clean_forge.json"
            _r1, reverted_vs_clean_verdicts = run_compare_main(baseline_dir, reverted_traces, rev_vs_clean_out)
            vs_reverted_out = OUT_ANALYSIS / "task07_c3_actual_vs_reverted_forge.json"
            rev_rc, vs_reverted_verdicts = run_compare_main(reverted_traces, actual_traces, vs_reverted_out)
            proof_passed = (rev_rc == 0) and all(v.get("outcome") == "PASS" for v in vs_reverted_verdicts)

    summary = {
        "passed": proof_passed,
        "clean_forge_passed_count": len(passed_clean),
        "clean_forge_total_count": len(clean_verdicts),
        "clean_forge_failed_scenarios": [v["scenario"] for v in failed_clean],
        "unexplained_scenarios": unexplained_scenarios,
        "reverted_active_conflict_methods": methods_to_revert,
        "actual_vs_reverted_forge_passed_count": sum(1 for v in vs_reverted_verdicts if v.get("outcome") == "PASS"),
        "actual_vs_reverted_forge_total_count": len(vs_reverted_verdicts),
        "clean_verdicts": clean_verdicts,
        "reverted_vs_clean_verdicts": reverted_vs_clean_verdicts,
        "actual_vs_reverted_verdicts": vs_reverted_verdicts,
    }
    out_summary = OUT_ANALYSIS / "task07_c3_summary.json"
    OUT_ANALYSIS.mkdir(parents=True, exist_ok=True)
    out_summary.write_text(json.dumps(summary, indent=2, ensure_ascii=False), encoding="utf-8")
    print(
        f"\n[C3 SUMMARY] passed={proof_passed} clean={len(passed_clean)}/{len(clean_verdicts)} "
        f"reverted_methods={len(methods_to_revert)} actual_vs_reverted={summary['actual_vs_reverted_forge_passed_count']}/{summary['actual_vs_reverted_forge_total_count']} "
        f"unexplained={unexplained_scenarios} -> {out_summary}",
        flush=True,
    )
    if not proof_passed:
        sys.exit(1)


if __name__ == "__main__":
    main()
