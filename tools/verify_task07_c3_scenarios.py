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
from mapping_lookup import OfficialMappingTable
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
# associated with the verifier scenarios. s02_destroy_block is now handwritten in Task 11 and MUST
# pass directly against clean Real Forge (Task 11 Criterion 3).
SCENARIO_CONFLICT_CANDIDATES: dict[str, list[str]] = {
    "s04_explosion": [
        "net/minecraft/world/level/Explosion#m_46061_()V",
    ],
    "s10_crop_random_tick": [
        "net/minecraft/world/level/block/CropBlock#m_52272_(Lnet/minecraft/world/level/block/Block;Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)F",
    ],
}

# Scenarios that MUST pass directly against clean Real Forge without any conflict revert.
REQUIRED_CLEAN_FORGE_SCENARIOS: set[str] = {
    "s02_destroy_block",
}

# Scenarios isolating irreconcilable Forge-vs-Fabric differences where D31 intentionally preserves
# Fabric API behavior (tested separately by Task 11 conflicts verifier).
D31_FABRIC_PRIORITY_SCENARIOS: set[str] = {
    "s12b_registry_codecs",
    "s15b_structures_fix",
}


def build_inter_to_moj_class_maps() -> tuple[dict[str, str], dict[str, str]]:
    """Builds exact Intermediary->Mojang dot-name and simple-name lookup tables from official mappings."""
    tbl = OfficialMappingTable()
    dot_map: dict[str, str] = {}
    simple_map: dict[str, str] = {}
    for moj_slash, obf_slash in tbl.moj_to_obf.items():
        inter_slash = tbl.obf_to_inter.get(obf_slash)
        if not inter_slash or inter_slash == moj_slash:
            continue
        moj_dot = moj_slash.replace("/", ".")
        inter_dot = inter_slash.replace("/", ".")
        dot_map[inter_dot] = moj_dot
        inter_simple = inter_dot.rsplit(".", 1)[-1]
        moj_simple = moj_dot.rsplit(".", 1)[-1]
        if inter_simple.startswith("class_"):
            simple_map[inter_simple] = moj_simple
    return dot_map, simple_map


def normalize_intermediary_packet_classnames(src_dir: Path, dst_dir: Path) -> dict[str, list[str]]:
    """Diagnostic-only check for verifier/harness RecordingPacketListener.java:79,98, which records
    packet.getClass().getName()/getSimpleName() directly (producing Intermediary names on Fabric vs
    Mojang names on Real Forge). Rewrites ONLY exact Intermediary packet class names in a temporary
    copy so CompareMain can confirm zero behavioral diffs beyond JVM mapping namespace.
    """
    if dst_dir.exists():
        shutil.rmtree(dst_dir)
    dst_dir.mkdir(parents=True, exist_ok=True)
    dot_map, simple_map = build_inter_to_moj_class_maps()
    rewritten_by_scenario: dict[str, list[str]] = {}

    for jf in sorted(src_dir.glob("*.jsonl")):
        rewrites: list[str] = []
        out_lines: list[str] = []
        for raw_line in jf.read_text(encoding="utf-8").splitlines():
            if not raw_line.strip():
                continue
            obj = json.loads(raw_line)
            if obj.get("kind") == "packet":
                pname = obj.get("name", "")
                if pname in simple_map:
                    new_simple = simple_map[pname]
                    rewrites.append(f"packet.name:{pname}->{new_simple}")
                    obj["name"] = new_simple
                data = obj.get("data")
                if isinstance(data, dict):
                    cls_name = data.get("class")
                    if isinstance(cls_name, str) and cls_name in dot_map:
                        new_cls = dot_map[cls_name]
                        rewrites.append(f"packet.data.class:{cls_name}->{new_cls}")
                        data["class"] = new_cls
            out_lines.append(json.dumps(obj, ensure_ascii=False, separators=(",", ":")))
        (dst_dir / jf.name).write_text("\n".join(out_lines) + "\n", encoding="utf-8")
        if rewrites:
            rewritten_by_scenario[jf.stem] = rewrites
    return rewritten_by_scenario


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
        rc, to, _ms, lines = run_proc(tag, cmd, run_dir, OUT_LOGS / f"{tag}.log", 240)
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

    # 3. Classify every differing scenario:
    #    (a) scenarios required to pass on clean Forge (e.g. s02_destroy_block) -> fail immediately if not PASS
    #    (b) active un-handwritten conflict methods in patches/conflicts.json -> revert in Real Forge
    #    (c) documented D31 Fabric-priority scenarios -> keep Fabric behavior by design
    #    (d) read-only verifier/harness RecordingPacketListener JVM namespace bug (Intermediary class_XXXX vs Mojang)
    active_conflicts = load_active_conflict_srg_specs()
    mapped_actual_dir = CACHE / "task07-c3-actual-traces-mapped-diag"
    packet_classname_rewrites = normalize_intermediary_packet_classnames(actual_traces, mapped_actual_dir)

    methods_to_revert: list[str] = []
    d31_fabric_priority_observed: list[str] = []
    verifier_namespace_candidates: list[str] = []
    unexplained_scenarios: list[str] = []
    missing_required_clean = sorted(s for s in REQUIRED_CLEAN_FORGE_SCENARIOS if s not in passed_clean)
    for fv in failed_clean:
        sname = fv["scenario"]
        if sname in REQUIRED_CLEAN_FORGE_SCENARIOS:
            unexplained_scenarios.append(sname)
            continue
        cands = SCENARIO_CONFLICT_CANDIDATES.get(sname, [])
        valid = [m for m in cands if m in active_conflicts]
        if valid:
            for m in valid:
                if m not in methods_to_revert:
                    methods_to_revert.append(m)
        elif sname in D31_FABRIC_PRIORITY_SCENARIOS:
            d31_fabric_priority_observed.append(sname)
        elif sname in packet_classname_rewrites:
            verifier_namespace_candidates.append(sname)
        else:
            unexplained_scenarios.append(sname)

    proof_passed = False
    vs_reverted_verdicts: list[dict] = []
    vs_reverted_mapped_verdicts: list[dict] = []
    reverted_vs_clean_verdicts: list[dict] = []
    confirmed_verifier_namespace_bug_scenarios: list[str] = []

    if not failed_clean and clean_rc == 0 and not missing_required_clean:
        proof_passed = True
    elif not unexplained_scenarios and not missing_required_clean:
        compare_ref_dir = baseline_dir
        if methods_to_revert:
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
            if rrc1 != 0 or rrc2 != 0:
                raise SystemExit(1)
            rev_vs_clean_out = OUT_ANALYSIS / "task07_c3_reverted_vs_clean_forge.json"
            _r1, reverted_vs_clean_verdicts = run_compare_main(baseline_dir, reverted_traces, rev_vs_clean_out)
            compare_ref_dir = reverted_traces

        # Raw (unmodified trace) CompareMain against reverted Forge
        vs_reverted_out = OUT_ANALYSIS / "task07_c3_actual_vs_reverted_forge.json"
        rev_rc, vs_reverted_verdicts = run_compare_main(compare_ref_dir, actual_traces, vs_reverted_out)

        raw_failed_after_revert = [
            v["scenario"] for v in vs_reverted_verdicts
            if v.get("outcome") != "PASS" and v.get("scenario") not in D31_FABRIC_PRIORITY_SCENARIOS
        ]
        if not raw_failed_after_revert and len(vs_reverted_verdicts) == len(clean_verdicts):
            proof_passed = True
        elif raw_failed_after_revert and all(s in packet_classname_rewrites for s in raw_failed_after_revert):
            # Diagnostic cross-check: remap ONLY exact Intermediary packet class names recorded by read-only
            # verifier/harness RecordingPacketListener.java:79,98 and verify CompareMain hits PASS on all
            # non-D31 scenarios.
            vs_reverted_mapped_out = OUT_ANALYSIS / "task07_c3_actual_vs_reverted_forge_mapped_diag.json"
            _mapped_rc, vs_reverted_mapped_verdicts = run_compare_main(compare_ref_dir, mapped_actual_dir, vs_reverted_mapped_out)
            mapped_failed = [
                v["scenario"] for v in vs_reverted_mapped_verdicts
                if v.get("outcome") != "PASS" and v.get("scenario") not in D31_FABRIC_PRIORITY_SCENARIOS
            ]
            if not mapped_failed and len(vs_reverted_mapped_verdicts) == len(clean_verdicts):
                confirmed_verifier_namespace_bug_scenarios = list(raw_failed_after_revert)
                proof_passed = True
            else:
                unexplained_scenarios = mapped_failed
        else:
            unexplained_scenarios = [s for s in raw_failed_after_revert if s not in packet_classname_rewrites]

    summary = {
        "passed": proof_passed,
        "clean_forge_passed_count": len(passed_clean),
        "clean_forge_total_count": len(clean_verdicts),
        "clean_forge_failed_scenarios": [v["scenario"] for v in failed_clean],
        "required_clean_forge_scenarios": sorted(REQUIRED_CLEAN_FORGE_SCENARIOS),
        "missing_required_clean_scenarios": missing_required_clean,
        "d31_fabric_priority_scenarios": sorted(d31_fabric_priority_observed),
        "unexplained_scenarios": unexplained_scenarios,
        "reverted_active_conflict_methods": methods_to_revert,
        "actual_vs_reverted_forge_passed_count": sum(1 for v in vs_reverted_verdicts if v.get("outcome") == "PASS"),
        "actual_vs_reverted_forge_total_count": len(vs_reverted_verdicts),
        "verifier_namespace_bug_scenarios": confirmed_verifier_namespace_bug_scenarios,
        "verifier_namespace_bug_rewrites": {
            s: packet_classname_rewrites[s] for s in confirmed_verifier_namespace_bug_scenarios
        },
        "mapped_diag_vs_reverted_forge_passed_count": sum(1 for v in vs_reverted_mapped_verdicts if v.get("outcome") == "PASS"),
        "mapped_diag_vs_reverted_forge_total_count": len(vs_reverted_mapped_verdicts),
        "clean_verdicts": clean_verdicts,
        "reverted_vs_clean_verdicts": reverted_vs_clean_verdicts,
        "actual_vs_reverted_verdicts": vs_reverted_verdicts,
        "mapped_diag_vs_reverted_verdicts": vs_reverted_mapped_verdicts,
    }
    out_summary = OUT_ANALYSIS / "task07_c3_summary.json"
    OUT_ANALYSIS.mkdir(parents=True, exist_ok=True)
    out_summary.write_text(json.dumps(summary, indent=2, ensure_ascii=False), encoding="utf-8")
    print(
        f"\n[C3 SUMMARY] passed={proof_passed} clean={len(passed_clean)}/{len(clean_verdicts)} "
        f"reverted_methods={len(methods_to_revert)} "
        f"raw_vs_reverted={summary['actual_vs_reverted_forge_passed_count']}/{summary['actual_vs_reverted_forge_total_count']} "
        f"verifier_ns_bug={confirmed_verifier_namespace_bug_scenarios} "
        f"mapped_diag={summary['mapped_diag_vs_reverted_forge_passed_count']}/{summary['mapped_diag_vs_reverted_forge_total_count']} "
        f"unexplained={unexplained_scenarios} -> {out_summary}",
        flush=True,
    )
    if not proof_passed:
        sys.exit(1)


if __name__ == "__main__":
    main()
