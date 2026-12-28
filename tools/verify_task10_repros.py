"""Task 10 Criteria 2 & 3 verifier:
- Criterion 2: Pure-Fabric test mod (`testmods/fabric-adapt-rules`) triggering each adaptation rule
  R1..R6 on six distinct non-conflict server methods. Verifies:
    1) Behavior matches pure Fabric baseline.
    2) The Forge EVENT_BUS event inside the EXACT SAME method still fires (via pure-Forge
       `forge-adapt-probe` mod).
    3) All 6 rules appear in `adapt_report.json` with 0 fallbacks and 6/6 runtime trace hits.
    4) Reverting EACH single rule individually via `KernelMethodReverter` causes the check to fail.
- Criterion 3: Pure-Fabric test mod (`testmods/fabric-adapt-fallback`) whose Mixin on
  `FarmBlock#fallOn` cannot be adapted by R1..R6. Verifies:
    1) Server boots cleanly and runs identical farmland trample behavior to pure Fabric.
    2) Startup log contains `[ArtynisAdapt] FALLBACK` with exact method (Mojang/SRG + Intermediary),
       mod ID, Mixin class, reason, and missing Forge feature (`ForgeHooks#onFarmlandTrample`).
    3) `FarmlandTrampleEvent` did not fire (0 events) because ONLY `FarmBlock#fallOn` reverted.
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
from pathlib import Path

from env_utils import (
    default_low_priority,
    default_max_threads,
    gradlew_cmd,
    java17_exe,
    jdk17_env,
    jvm_thread_limit_args,
    run_subprocess,
)
from verify_fabric_api import (
    CACHE,
    FABRIC_API_JAR,
    KERNEL_JAR,
    PATCHES_JAR,
    ROOT,
    get_fabric_classpath,
)
from verify_task09_repros import (
    build_fabric_repro,
    make_reverted_kernel_jar,
    write_server_files,
)

OUT_ANALYSIS = CACHE / "analysis" / "task10"
OUT_LOGS = CACHE / "logs" / "task10-repros"

RULES_MOD_DIR = ROOT / "testmods" / "fabric-adapt-rules"
RULES_MOD_JAR = RULES_MOD_DIR / "build" / "libs" / "fabric-adapt-rules-0.1.0.jar"

FALLBACK_MOD_DIR = ROOT / "testmods" / "fabric-adapt-fallback"
FALLBACK_MOD_JAR = FALLBACK_MOD_DIR / "build" / "libs" / "fabric-adapt-fallback-0.1.0.jar"

FORGE_PROBE_DIR = ROOT / "testmods" / "modloading-test"
FORGE_PROBE_JAR = FORGE_PROBE_DIR / "build" / "libs" / "forge-adapt-probe-0.1.0.jar"

RULE_SPECS = [
    {
        "key": "r1",
        "rule_id": "R1_INVOKE_SAME_SITE_RETARGET",
        "revert_target": "io/github/lijiahua1024/rotcennoc/kernel/adapt/Rule1InvokeSameSiteRetarget#apply",
        "forge_event_key": "bonemeal_events",
        "method_key_substr": "class_1752#method_7884",
        "check_no_fallback_crash": False,
    },
    {
        "key": "r2",
        "rule_id": "R2_ORDINAL_AND_COUNT_ALIGN",
        "revert_target": "io/github/lijiahua1024/rotcennoc/kernel/adapt/Rule2OrdinalAndCountAlign#apply",
        "forge_event_key": "living_heal_events",
        "method_key_substr": "class_1309#method_6025",
        "check_no_fallback_crash": False,
    },
    {
        "key": "r3",
        "rule_id": "R3_DELEGATE_AND_OVERLOAD",
        "revert_target": "io/github/lijiahua1024/rotcennoc/kernel/adapt/Rule3DelegateAndOverload#apply",
        "forge_event_key": "bucket_empty_sound_events",
        "method_key_substr": "class_1755#method_7731",
        "check_no_fallback_crash": True,
    },
    {
        "key": "r4",
        "rule_id": "R4_LOCAL_CAPTURE_AND_LVT",
        "revert_target": "io/github/lijiahua1024/rotcennoc/kernel/adapt/Rule4LocalCaptureAndLvt#apply",
        "forge_event_key": "living_knockback_events",
        "method_key_substr": "class_1309#method_6005",
        "check_no_fallback_crash": False,
    },
    {
        "key": "r5",
        "rule_id": "R5_SLICE_BOUNDARY_RETARGET",
        "revert_target": "io/github/lijiahua1024/rotcennoc/kernel/adapt/Rule5SliceBoundaryRetarget#apply",
        "forge_event_key": "tool_modification_events",
        "method_key_substr": "class_1743#method_7884",
        "check_no_fallback_crash": False,
    },
    {
        "key": "r6",
        "rule_id": "R6_CONSTANT_TO_FIELD_OR_CALL",
        "revert_target": "io/github/lijiahua1024/rotcennoc/kernel/adapt/Rule6ConstantToExpr#apply",
        "forge_event_key": "item_expire_events",
        "method_key_substr": "class_1542#method_5773",
        "check_no_fallback_crash": False,
    },
]


def ensure_forge_probe_built(low_priority: bool) -> Path:
    env = jdk17_env()
    tw = gradlew_cmd(ROOT / "testmods")
    # testmods root jar is compileOnly dep of modloading-test
    root_jar = ROOT / "testmods" / "build" / "libs" / "rotcennoc-testmod-0.1.0-unobfuscated.jar"
    if not root_jar.is_file():
        run_subprocess([*tw, "--no-daemon", "jar"], cwd=ROOT / "testmods", env=env, check=True, low_priority=low_priority)
    run_subprocess(
        [*tw, "-p", str(FORGE_PROBE_DIR), "--no-daemon", "assemble"],
        cwd=FORGE_PROBE_DIR,
        env=env,
        check=True,
        low_priority=low_priority,
    )
    if not FORGE_PROBE_JAR.is_file():
        raise FileNotFoundError(f"Expected Forge adapt probe jar missing: {FORGE_PROBE_JAR}")
    return FORGE_PROBE_JAR


def run_server(
    *,
    tag: str,
    mod_jars: list[Path],
    with_engine: bool,
    kernel_jar_override: Path | None = None,
    extra_jvm_args: list[str],
    max_threads: int,
    timeout_s: int = 180,
) -> tuple[int, bool, int, list[str], Path]:
    run_dir = CACHE / "t10-repro-runs" / tag
    if run_dir.exists():
        shutil.rmtree(run_dir)
    run_dir.mkdir(parents=True, exist_ok=True)
    mods_dir = run_dir / "mods"
    mods_dir.mkdir(exist_ok=True)
    shutil.copy2(FABRIC_API_JAR, mods_dir / FABRIC_API_JAR.name)
    if with_engine:
        shutil.copy2(kernel_jar_override or KERNEL_JAR, mods_dir / KERNEL_JAR.name)
        shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)
    for mj in mod_jars:
        shutil.copy2(mj, mods_dir / mj.name)
    write_server_files(run_dir)

    cp_entries, _ = get_fabric_classpath("server")
    cmd = [
        java17_exe(),
        "-Xmx2G",
        *jvm_thread_limit_args(max_threads),
    ]
    if with_engine:
        cmd.extend([
            f"-Dartynis.cache.dir={CACHE}",
            f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
            f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
            f"-Dartynis.remapped.dir={run_dir / 'remapped'}",
        ])
    cmd.extend(extra_jvm_args)
    cmd.extend([
        "-cp", os.pathsep.join(cp_entries),
        "net.fabricmc.loader.impl.launch.knot.KnotServer",
        "nogui",
    ])

    OUT_LOGS.mkdir(parents=True, exist_ok=True)
    log_file = OUT_LOGS / f"{tag}.log"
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
    print(f"[t10-repro] {tag:34s} exit={proc.returncode} timeout={timed_out} elapsed={elapsed_ms}ms", flush=True)
    return proc.returncode, timed_out, elapsed_ms, lines, log_file


def _read_json(p: Path) -> dict | None:
    return json.loads(p.read_text(encoding="utf-8")) if p.is_file() else None


def _behavior_matches_baseline(base: dict | None, eng: dict | None, key: str) -> bool:
    if not base or not eng:
        return False
    b = base.get(key) or {}
    e = eng.get(key) or {}
    if not b.get("ok") or not e.get("ok"):
        return False
    if key == "r1":
        return e.get("hits") == b.get("hits") == 1 and e.get("result") == b.get("result") and int(e.get("wheat_age", -1)) > 0
    if key == "r2":
        return (
            e.get("hits") == b.get("hits") == 1
            and abs(float(e.get("health_after", -1)) - float(b.get("health_after", -2))) < 0.01
            and abs(float(e.get("last_amount", -1)) - float(b.get("last_amount", -2))) < 0.01
        )
    if key == "r3":
        return e.get("hits") == b.get("hits") == 1 and bool(e.get("placed_water")) is True and bool(e.get("saw_water_pos")) is True
    if key == "r4":
        return (
            e.get("hits") == b.get("hits") == 1
            and abs(float(e.get("captured_vec31_len", -1)) - float(b.get("captured_vec31_len", -2))) < 0.01
            and float(e.get("motion_len", -1)) > 0.1
        )
    if key == "r5":
        return e.get("hits") == b.get("hits") == 1 and e.get("result") == b.get("result") and bool(e.get("stripped")) is True
    if key == "r6":
        return int(e.get("hits", 0)) >= 1 and bool(e.get("removed")) is True and e.get("age") == b.get("age") == 5
    return False


def verify_criterion2_rules(
    *,
    rules_jar: Path,
    probe_jar: Path,
    verify_reverts: bool,
    max_threads: int,
) -> dict:
    OUT_ANALYSIS.mkdir(parents=True, exist_ok=True)

    # 1. Pure Fabric baseline
    base_out = OUT_ANALYSIS / "t10_c2_baseline.json"
    if base_out.exists():
        base_out.unlink()
    rc_b, to_b, ms_b, lines_b, log_b = run_server(
        tag="c2_rules_vanilla_fabric",
        mod_jars=[rules_jar],
        with_engine=False,
        extra_jvm_args=[f"-Dartynis.adapt.rulesOut={base_out}"],
        max_threads=max_threads,
    )
    base_rec = _read_json(base_out)
    base_ok = (not to_b) and rc_b == 0 and bool(base_rec and base_rec.get("passed"))

    # 2. Fabric + Artynis (adapt=on, fallback=on) + Forge event probe
    eng_out = OUT_ANALYSIS / "t10_c2_engine_rules.json"
    forge_out = OUT_ANALYSIS / "t10_c2_engine_forge_events.json"
    adapt_out = OUT_ANALYSIS / "t10_c2_engine_adapt_report.json"
    trace_out = OUT_ANALYSIS / "t10_c2_engine_trace.json"
    for p in (eng_out, forge_out, adapt_out, trace_out):
        if p.exists():
            p.unlink()

    rc_e, to_e, ms_e, lines_e, log_e = run_server(
        tag="c2_rules_fabric_artynis",
        mod_jars=[rules_jar, probe_jar],
        with_engine=True,
        extra_jvm_args=[
            "-Dartynis.adapt.enabled=true",
            "-Dartynis.adapt.fallback.enabled=true",
            f"-Dartynis.adapt.rulesOut={eng_out}",
            f"-Dartynis.adapt.forgeEventsOut={forge_out}",
            f"-Dartynis.adapt.reportOut={adapt_out}",
            f"-Dartynis.adapt.traceOut={trace_out}",
        ],
        max_threads=max_threads,
    )
    eng_rec = _read_json(eng_out)
    forge_rec = _read_json(forge_out)
    adapt_rec = _read_json(adapt_out)
    trace_rec = _read_json(trace_out)

    adapted_rule_ids = {a.get("rule_id", "") for a in (adapt_rec or {}).get("adapted", [])}
    fallbacks = (adapt_rec or {}).get("fallbacks", [])
    per_rule_engine: dict[str, dict] = {}
    all_rules_ok = (not to_e) and rc_e == 0 and bool(eng_rec and eng_rec.get("passed")) and len(fallbacks) == 0

    for spec in RULE_SPECS:
        key = spec["key"]
        rid = spec["rule_id"]
        ev_key = spec["forge_event_key"]
        beh_ok = _behavior_matches_baseline(base_rec, eng_rec, key)
        ev_cnt = int((forge_rec or {}).get(ev_key, 0))
        rule_fired = any(rid in a.get("rule_id", "") for a in (adapt_rec or {}).get("adapted", []))
        trace_executed = any(
            rid in tid and int(cnt) > 0
            for tid, cnt in ((trace_rec or {}).get("counts") or {}).items()
        )
        ok = beh_ok and ev_cnt >= 1 and rule_fired and trace_executed and len(fallbacks) == 0
        if not ok:
            all_rules_ok = False
        per_rule_engine[key] = {
            "rule_id": rid,
            "passed": ok,
            "behavior_matches_fabric": beh_ok,
            "forge_event_key": ev_key,
            "forge_event_count": ev_cnt,
            "rule_reported": rule_fired,
            "trace_executed": trace_executed,
        }

    if not base_ok:
        print("[FAIL] C2 vanilla Fabric baseline failed; tail:", flush=True)
        for ln in lines_b[-40:]:
            print("  [BASE] " + ln, flush=True)
    if not all_rules_ok:
        print(f"[FAIL] C2 engine run failed (adapted={sorted(adapted_rule_ids)}, fallbacks={len(fallbacks)}); tail:", flush=True)
        for ln in lines_e[-60:]:
            print("  [ENG]  " + ln, flush=True)

    # 3. Single-rule revert checks via KernelMethodReverter
    reverts: dict[str, dict] = {}
    all_reverts_ok = True
    if verify_reverts:
        for spec in RULE_SPECS:
            key = spec["key"]
            rid = spec["rule_id"]
            ev_key = spec["forge_event_key"]
            rev_jar = make_reverted_kernel_jar(f"t10_{key}", [spec["revert_target"]])

            rev_rules_out = OUT_ANALYSIS / f"t10_c2_rev_{key}_rules.json"
            rev_forge_out = OUT_ANALYSIS / f"t10_c2_rev_{key}_forge.json"
            rev_adapt_out = OUT_ANALYSIS / f"t10_c2_rev_{key}_adapt.json"
            for p in (rev_rules_out, rev_forge_out, rev_adapt_out):
                if p.exists():
                    p.unlink()

            rc_r, to_r, ms_r, lines_r, log_r = run_server(
                tag=f"c2_revert_{key}",
                mod_jars=[rules_jar, probe_jar],
                with_engine=True,
                kernel_jar_override=rev_jar,
                extra_jvm_args=[
                    "-Dartynis.adapt.enabled=true",
                    "-Dartynis.adapt.fallback.enabled=true",
                    f"-Dartynis.adapt.rulesOut={rev_rules_out}",
                    f"-Dartynis.adapt.forgeEventsOut={rev_forge_out}",
                    f"-Dartynis.adapt.reportOut={rev_adapt_out}",
                ],
                max_threads=max_threads,
            )
            rev_rules = _read_json(rev_rules_out)
            rev_forge = _read_json(rev_forge_out)
            rev_adapt = _read_json(rev_adapt_out)
            rev_text = "\n".join(lines_r)

            no_linkage_err = ("NoClassDefFoundError" not in rev_text) and ("ClassNotFoundException" not in rev_text)
            beh_ok = _behavior_matches_baseline(base_rec, rev_rules, key)
            ev_cnt = int((rev_forge or {}).get(ev_key, 0))
            rule_still_reported = any(rid in a.get("rule_id", "") for a in (rev_adapt or {}).get("adapted", []))
            fallback_on_method = any(
                spec["method_key_substr"] in fb.get("method_key", "")
                for fb in (rev_adapt or {}).get("fallbacks", [])
            )

            # Full check fails when the single rule is reverted:
            # either server fails / behavior diverges / Forge event drops to 0 / method fell back to vanilla!
            check_failed_as_expected = (
                (not to_r)
                and no_linkage_err
                and (not rule_still_reported)
                and (rc_r != 0 or (not beh_ok) or ev_cnt == 0 or fallback_on_method)
            )

            # For R3 (whose delegate invokes ServerLevel.addFreshEntity even after vanilla fallback),
            # also confirm that with fallback disabled, reverting R3 causes a hard Mixin failure.
            no_fb_crash_ok = True
            no_fb_exit = None
            if spec["check_no_fallback_crash"]:
                rc_nf, to_nf, _, lines_nf, _ = run_server(
                    tag=f"c2_revert_{key}_nofb",
                    mod_jars=[rules_jar, probe_jar],
                    with_engine=True,
                    kernel_jar_override=rev_jar,
                    extra_jvm_args=[
                        "-Dartynis.adapt.enabled=true",
                        "-Dartynis.adapt.fallback.enabled=false",
                        f"-Dartynis.adapt.rulesOut={OUT_ANALYSIS / f't10_c2_rev_{key}_nofb_rules.json'}",
                    ],
                    max_threads=max_threads,
                )
                nf_text = "\n".join(lines_nf)
                no_fb_exit = rc_nf
                no_fb_crash_ok = (not to_nf) and rc_nf != 0 and ("InjectionError" in nf_text or "MIXIN_FAILURE" in nf_text)
                check_failed_as_expected = check_failed_as_expected and no_fb_crash_ok

            if not check_failed_as_expected:
                all_reverts_ok = False
                print(
                    f"[FAIL] C2 revert {key} ({rid}) did NOT fail as expected: exit={rc_r}, beh_ok={beh_ok}, "
                    f"ev_cnt={ev_cnt}, rule_reported={rule_still_reported}, fallback_on_method={fallback_on_method}, "
                    f"no_fb_crash_ok={no_fb_crash_ok}",
                    flush=True,
                )
                for ln in lines_r[-40:]:
                    print(f"  [REV:{key}] " + ln, flush=True)

            reverts[key] = {
                "rule_id": rid,
                "revert_target": spec["revert_target"],
                "passed": check_failed_as_expected,
                "exit": rc_r,
                "elapsed_ms": ms_r,
                "behavior_ok": beh_ok,
                "forge_event_count": ev_cnt,
                "rule_reported": rule_still_reported,
                "fallback_on_method": fallback_on_method,
                "no_fallback_crash_exit": no_fb_exit,
                "no_fallback_crash_ok": no_fb_crash_ok,
                "log": str(log_r),
            }

    return {
        "criterion": "C2_rules_R1_to_R6",
        "passed": base_ok and all_rules_ok and all_reverts_ok,
        "baseline": {"passed": base_ok, "exit": rc_b, "elapsed_ms": ms_b, "record": base_rec, "log": str(log_b)},
        "engine": {
            "passed": all_rules_ok,
            "exit": rc_e,
            "elapsed_ms": ms_e,
            "fallback_count": len(fallbacks),
            "adapted_count": len((adapt_rec or {}).get("adapted", [])),
            "trace_executed_count": (trace_rec or {}).get("executed_count", 0),
            "per_rule": per_rule_engine,
            "rules_record": eng_rec,
            "forge_events": forge_rec,
            "adapt_report": adapt_rec,
            "log": str(log_e),
        },
        "reverts": reverts,
    }


def verify_criterion3_fallback(
    *,
    fallback_jar: Path,
    probe_jar: Path,
    max_threads: int,
) -> dict:
    OUT_ANALYSIS.mkdir(parents=True, exist_ok=True)

    # 1. Pure Fabric baseline
    base_out = OUT_ANALYSIS / "t10_c3_baseline.json"
    if base_out.exists():
        base_out.unlink()
    rc_b, to_b, ms_b, lines_b, log_b = run_server(
        tag="c3_fallback_vanilla_fabric",
        mod_jars=[fallback_jar],
        with_engine=False,
        extra_jvm_args=[f"-Dartynis.adapt.fallbackOut={base_out}"],
        max_threads=max_threads,
    )
    base_rec = _read_json(base_out)
    base_ok = (not to_b) and rc_b == 0 and bool(base_rec and base_rec.get("passed"))

    # 2. Fabric + Artynis + unadaptable mod + Forge event probe
    eng_out = OUT_ANALYSIS / "t10_c3_engine_fallback.json"
    forge_out = OUT_ANALYSIS / "t10_c3_engine_forge_events.json"
    adapt_out = OUT_ANALYSIS / "t10_c3_engine_adapt_report.json"
    for p in (eng_out, forge_out, adapt_out):
        if p.exists():
            p.unlink()

    rc_e, to_e, ms_e, lines_e, log_e = run_server(
        tag="c3_fallback_fabric_artynis",
        mod_jars=[fallback_jar, probe_jar],
        with_engine=True,
        extra_jvm_args=[
            "-Dartynis.adapt.enabled=true",
            "-Dartynis.adapt.fallback.enabled=true",
            f"-Dartynis.adapt.fallbackOut={eng_out}",
            f"-Dartynis.adapt.forgeEventsOut={forge_out}",
            f"-Dartynis.adapt.reportOut={adapt_out}",
        ],
        max_threads=max_threads,
    )
    eng_rec = _read_json(eng_out)
    forge_rec = _read_json(forge_out)
    adapt_rec = _read_json(adapt_out)

    fb_lines = [ln.strip() for ln in lines_e if "[ArtynisAdapt] FALLBACK" in ln]
    matched_line = next((ln for ln in fb_lines if "artynis_fabric_adapt_fallback" in ln), "")
    log_checks = {
        "has_fallback_tag": bool(matched_line),
        "has_method_mojang": "FarmBlock#m_142072_" in matched_line,
        "has_method_inter": "net/minecraft/class_2344#method_9554" in matched_line,
        "has_mod_id": "mod=artynis_fabric_adapt_fallback" in matched_line,
        "has_mixin_class": "FallbackFarmBlockMixin" in matched_line,
        "has_reason": "reason=" in matched_line and "TARGET_DISAPPEARED" in matched_line,
        "has_missing_forge_feature": "ForgeHooks#onFarmlandTrample" in matched_line,
    }
    trample_events = int((forge_rec or {}).get("farmland_trample_events", -1))
    report_ok = (
        bool(adapt_rec)
        and len(adapt_rec.get("adapted", [])) == 0
        and len(adapt_rec.get("fallbacks", [])) == 1
        and adapt_rec["fallbacks"][0].get("layer") == "PRE_MIXIN"
        and "ForgeHooks#onFarmlandTrample" in adapt_rec["fallbacks"][0].get("missing_forge_features", [])
    )
    eng_ok = (
        (not to_e)
        and rc_e == 0
        and bool(eng_rec and eng_rec.get("passed"))
        and trample_events == 0
        and report_ok
        and all(log_checks.values())
    )

    if not base_ok:
        print("[FAIL] C3 vanilla baseline failed; tail:", flush=True)
        for ln in lines_b[-40:]:
            print("  [BASE] " + ln, flush=True)
    if not eng_ok:
        print(f"[FAIL] C3 fallback engine check failed: log_checks={log_checks}, trample_events={trample_events}, report_ok={report_ok}", flush=True)
        for ln in lines_e[-50:]:
            print("  [ENG]  " + ln, flush=True)

    return {
        "criterion": "C3_unadaptable_vanilla_fallback",
        "passed": base_ok and eng_ok,
        "baseline": {"passed": base_ok, "exit": rc_b, "elapsed_ms": ms_b, "record": base_rec, "log": str(log_b)},
        "engine": {
            "passed": eng_ok,
            "exit": rc_e,
            "elapsed_ms": ms_e,
            "record": eng_rec,
            "farmland_trample_events": trample_events,
            "log_checks": log_checks,
            "fallback_log_line": matched_line,
            "adapt_report": adapt_rec,
            "log": str(log_e),
        },
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--verify-reverts", action="store_true", help="Run all 6 single-rule revert checks")
    parser.add_argument("--skip-build", action="store_true")
    parser.add_argument("--out", default="")
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    args = parser.parse_args()

    if args.skip_build:
        rules_jar = RULES_MOD_JAR
        fallback_jar = FALLBACK_MOD_JAR
        probe_jar = FORGE_PROBE_JAR
    else:
        rules_jar = build_fabric_repro(RULES_MOD_DIR, RULES_MOD_JAR, args.low_priority)
        fallback_jar = build_fabric_repro(FALLBACK_MOD_DIR, FALLBACK_MOD_JAR, args.low_priority)
        probe_jar = ensure_forge_probe_built(args.low_priority)

    c2 = verify_criterion2_rules(
        rules_jar=rules_jar,
        probe_jar=probe_jar,
        verify_reverts=args.verify_reverts,
        max_threads=args.max_threads,
    )
    c3 = verify_criterion3_fallback(
        fallback_jar=fallback_jar,
        probe_jar=probe_jar,
        max_threads=args.max_threads,
    )

    summary = {
        "passed": c2["passed"] and c3["passed"],
        "criterion_2_rules": c2,
        "criterion_3_fallback": c3,
    }
    out_path = Path(args.out) if args.out else (OUT_ANALYSIS / "task10_repros.json")
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(summary, indent=2, ensure_ascii=False), encoding="utf-8")

    print("\n================ TASK 10 CRITERIA 2 & 3 SUMMARY ================")
    print(f"  C2 Rules R1-R6 : passed={c2['passed']} (baseline={c2['baseline']['passed']}, engine={c2['engine']['passed']}, "
          f"adapted={c2['engine']['adapted_count']}, fallbacks={c2['engine']['fallback_count']}, trace_exec={c2['engine']['trace_executed_count']})")
    for k, r in c2["engine"]["per_rule"].items():
        rev_s = f" revert_ok={c2['reverts'][k]['passed']}" if k in c2["reverts"] else ""
        print(f"    - {k} ({r['rule_id']}): ok={r['passed']} beh={r['behavior_matches_fabric']} "
              f"{r['forge_event_key']}={r['forge_event_count']} trace={r['trace_executed']}{rev_s}")
    print(f"  C3 Fallback    : passed={c3['passed']} (baseline={c3['baseline']['passed']}, engine={c3['engine']['passed']}, "
          f"trample_events={c3['engine']['farmland_trample_events']}, log_checks={all(c3['engine']['log_checks'].values())})")
    print(f"  Written -> {out_path}")
    sys.exit(0 if summary["passed"] else 1)


if __name__ == "__main__":
    main()
