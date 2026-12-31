"""Task 18 Verifier (Criteria 1 & 2).

Covers:
- Criterion 1 (Item 1): D30 per-mod compatibility interface.
  1) Pure Fabric baseline with `testmods/fabric-compat-test` (all 4 scenarios pass).
  2) Artynis + `compat/artynis-compat-test` loaded as an exploded DIRECTORY (`-Dartynis.compat.dirs`):
     matches pure Fabric field-for-field, preserves Forge FarmlandTrampleEvent, 0 unexpected
     PRE_MIXIN/REACTIVE fallbacks, all 4 data rules + code SPI + conditional Mixin executed.
  3) Artynis + `compat/artynis-compat-test` loaded as a standalone JAR placed directly in `mods/`:
     identical results through the exact same loading path.
  4) Artynis WITHOUT compat adapter: check fails.
  5) Artynis WITH version-mismatched compat adapter (`>=9.0.0`): does not activate
     (`SKIPPED_VERSION_MISMATCH`), logs explicit WARN reason, and check fails.
  6) Artynis WITH `-Dartynis.compat.enabled=false`: skips cleanly (`SKIPPED_DISABLED`) and check fails.
- Criterion 2 (Item 3): REACTIVE fallback must NOT trigger or revert classes for Forge mod Mixin failures.
  Supports --expect-fail (pre-fix proof), normal post-fix verification, and --verify-reverts via KernelMethodReverter.
- Criterion 2 (Item 4): Forge mod calling ClassLoader.getResource* with leading '/' must find bundled resources.
  Supports --expect-fail (pre-fix proof), normal post-fix verification, and --verify-reverts via KernelMethodReverter.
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

OUT_ANALYSIS = CACHE / "analysis" / "task18"
OUT_LOGS = CACHE / "logs" / "task18-repros"

MODLOAD_DIR = ROOT / "testmods" / "modloading-test"
REACTIVE_MOD_JAR = MODLOAD_DIR / "build" / "libs" / "forge-reactive-repro-0.1.0.jar"
RESOURCE_MOD_JAR = MODLOAD_DIR / "build" / "libs" / "forge-resource-slash-repro-0.1.0.jar"
FORGE_PROBE_JAR = MODLOAD_DIR / "build" / "libs" / "forge-adapt-probe-0.1.0.jar"

FABRIC_COMPAT_TEST_DIR = ROOT / "testmods" / "fabric-compat-test"
FABRIC_COMPAT_TEST_JAR = FABRIC_COMPAT_TEST_DIR / "build" / "libs" / "fabric-compat-test-0.1.0.jar"

COMPAT_ADAPTER_DIR = ROOT / "compat" / "artynis-compat-test"
COMPAT_ADAPTER_EXPLODED = COMPAT_ADAPTER_DIR / "build" / "compat-dir"
COMPAT_ADAPTER_JAR = COMPAT_ADAPTER_DIR / "build" / "libs" / "artynis-compat-test-0.1.0.jar"


def ensure_forge_repros_built(low_priority: bool) -> tuple[Path, Path, Path]:
    env = jdk17_env()
    tw = gradlew_cmd(ROOT / "testmods")
    root_jar = ROOT / "testmods" / "build" / "libs" / "rotcennoc-testmod-0.1.0-unobfuscated.jar"
    if not root_jar.is_file():
        run_subprocess([*tw, "--no-daemon", "jar"], cwd=ROOT / "testmods", env=env, check=True, low_priority=low_priority)
    run_subprocess(
        [*tw, "-p", str(MODLOAD_DIR), "--no-daemon", "assemble"],
        cwd=MODLOAD_DIR,
        env=env,
        check=True,
        low_priority=low_priority,
    )
    for jar in (REACTIVE_MOD_JAR, RESOURCE_MOD_JAR, FORGE_PROBE_JAR):
        if not jar.is_file():
            raise FileNotFoundError(f"Expected Forge repro jar missing: {jar}")
    return REACTIVE_MOD_JAR, RESOURCE_MOD_JAR, FORGE_PROBE_JAR


def ensure_compat_artifacts_built(low_priority: bool) -> tuple[Path, Path, Path]:
    fabric_jar = build_fabric_repro(FABRIC_COMPAT_TEST_DIR, FABRIC_COMPAT_TEST_JAR, low_priority)
    env = jdk17_env()
    gw = gradlew_cmd(ROOT)
    run_subprocess(
        [*gw, "-p", str(COMPAT_ADAPTER_DIR), "--no-daemon", "assemble"],
        cwd=ROOT,
        env=env,
        check=True,
        low_priority=low_priority,
    )
    if not (COMPAT_ADAPTER_EXPLODED / "META-INF" / "artynis-compat.json").is_file():
        raise FileNotFoundError(f"Expected exploded compat dir missing: {COMPAT_ADAPTER_EXPLODED}")
    if not COMPAT_ADAPTER_JAR.is_file():
        raise FileNotFoundError(f"Expected standalone compat jar missing: {COMPAT_ADAPTER_JAR}")
    return fabric_jar, COMPAT_ADAPTER_EXPLODED, COMPAT_ADAPTER_JAR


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
    run_dir = CACHE / "t18-repro-runs" / tag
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
    print(f"[t18-repro] {tag:36s} exit={proc.returncode} timeout={timed_out} elapsed={elapsed_ms}ms", flush=True)
    return proc.returncode, timed_out, elapsed_ms, lines, log_file


def _read_json(p: Path) -> dict | None:
    return json.loads(p.read_text(encoding="utf-8")) if p.is_file() else None


def _unlink_if_exists(*paths: Path) -> None:
    for p in paths:
        if p.exists():
            p.unlink()


def _verify_active_compat_run(
    *,
    tag: str,
    baseline_rec: dict,
    mod_jars: list[Path],
    extra_jvm_args: list[str],
    expect_directory: bool,
    max_threads: int,
) -> dict:
    test_out = OUT_ANALYSIS / f"t18_{tag}_test.json"
    compat_out = OUT_ANALYSIS / f"t18_{tag}_compat.json"
    adapt_out = OUT_ANALYSIS / f"t18_{tag}_adapt.json"
    forge_out = OUT_ANALYSIS / f"t18_{tag}_forge.json"
    _unlink_if_exists(test_out, compat_out, adapt_out, forge_out)

    rc, to, ms, lines, log_file = run_server(
        tag=tag,
        mod_jars=mod_jars,
        with_engine=True,
        extra_jvm_args=[
            f"-Dartynis.compat.testOut={test_out}",
            f"-Dartynis.compat.reportOut={compat_out}",
            f"-Dartynis.adapt.reportOut={adapt_out}",
            f"-Dartynis.adapt.forgeEventsOut={forge_out}",
            *extra_jvm_args,
        ],
        max_threads=max_threads,
    )
    rec = _read_json(test_out)
    compat_rep = _read_json(compat_out) or {}
    adapt_rep = _read_json(adapt_out) or {}
    forge_rep = _read_json(forge_out) or {}
    text = "\n".join(lines)

    matches_baseline = (rec == baseline_rec) and bool(rec and rec.get("passed") is True)
    farmland_events = int(forge_rep.get("farmland_trample_events", 0))
    unexpected_fbs = [
        fb for fb in adapt_rep.get("fallbacks", [])
        if fb.get("layer") in ("PRE_MIXIN", "REACTIVE")
    ]
    compat_fbs = [
        fb for fb in adapt_rep.get("fallbacks", [])
        if str(fb.get("layer", "")).startswith("COMPAT:")
    ]
    packs = compat_rep.get("packs", [])
    active_pack = next((p for p in packs if p.get("id") == "artynis_compat_test"), None)
    actions = compat_rep.get("actions", [])
    applied_types = {a.get("rule_type") for a in actions if a.get("status") == "APPLIED"}
    required_types = {"retarget_injection", "skip_injection", "keep_vanilla", "rename", "code_transformer"}
    saw_prelaunch = "[ArtynisCompatTest] onPreLaunch adapter=artynis_compat_test" in text
    saw_cond_mixin = "[ArtynisCompatTest] conditional_mixin_executed=true" in text

    passed = (
        (not to)
        and rc == 0
        and matches_baseline
        and farmland_events >= 1
        and len(unexpected_fbs) == 0
        and len(compat_fbs) == 1
        and active_pack is not None
        and active_pack.get("status") == "ACTIVE"
        and active_pack.get("directory") is expect_directory
        and required_types.issubset(applied_types)
        and saw_prelaunch
        and saw_cond_mixin
    )
    if not passed:
        print(
            f"[FAIL] {tag}: rc={rc} matches_baseline={matches_baseline} farmland_events={farmland_events} "
            f"unexpected_fbs={len(unexpected_fbs)} compat_fbs={len(compat_fbs)} active_pack={active_pack} "
            f"applied_types={sorted(applied_types)} prelaunch={saw_prelaunch} cond_mixin={saw_cond_mixin}",
            flush=True,
        )
        print(f"  baseline={baseline_rec}", flush=True)
        print(f"  actual  ={rec}", flush=True)
        for ln in lines[-40:]:
            print(f"  [{tag}] {ln}", flush=True)

    return {
        "passed": passed,
        "exit": rc,
        "elapsed_ms": ms,
        "matches_baseline": matches_baseline,
        "farmland_trample_events": farmland_events,
        "unexpected_fallback_count": len(unexpected_fbs),
        "compat_keep_vanilla_fallbacks": len(compat_fbs),
        "active_pack": active_pack,
        "applied_rule_types": sorted(applied_types),
        "saw_prelaunch": saw_prelaunch,
        "saw_conditional_mixin": saw_cond_mixin,
        "record": rec,
        "log": str(log_file),
    }


def check_item1_compat(
    *,
    fabric_test_jar: Path,
    compat_dir: Path,
    compat_jar: Path,
    forge_probe_jar: Path,
    max_threads: int,
) -> dict:
    OUT_ANALYSIS.mkdir(parents=True, exist_ok=True)

    # 1. Pure Fabric baseline (no Artynis)
    base_out = OUT_ANALYSIS / "t18_compat_baseline_test.json"
    _unlink_if_exists(base_out)
    rc_b, to_b, ms_b, lines_b, log_b = run_server(
        tag="compat_pure_fabric_baseline",
        mod_jars=[fabric_test_jar],
        with_engine=False,
        extra_jvm_args=[f"-Dartynis.compat.testOut={base_out}"],
        max_threads=max_threads,
    )
    base_rec = _read_json(base_out)
    base_ok = (not to_b) and rc_b == 0 and bool(base_rec and base_rec.get("passed") is True)
    if not base_ok:
        print(f"[FAIL] Pure Fabric baseline failed: rc={rc_b} rec={base_rec}", flush=True)
        for ln in lines_b[-40:]:
            print("  [BASE] " + ln, flush=True)
        return {"item": "item1_compat_interface", "passed": False, "baseline": {"passed": False, "record": base_rec}}

    # 2. Artynis + compat loaded as exploded directory (-Dartynis.compat.dirs)
    dir_res = _verify_active_compat_run(
        tag="compat_with_dir",
        baseline_rec=base_rec,
        mod_jars=[fabric_test_jar, forge_probe_jar],
        extra_jvm_args=[f"-Dartynis.compat.dirs={compat_dir}"],
        expect_directory=True,
        max_threads=max_threads,
    )

    # 3. Artynis + standalone compat jar dropped directly into mods/ (same loading path)
    jar_res = _verify_active_compat_run(
        tag="compat_with_jar",
        baseline_rec=base_rec,
        mod_jars=[fabric_test_jar, forge_probe_jar, compat_jar],
        extra_jvm_args=[],
        expect_directory=False,
        max_threads=max_threads,
    )

    # 4. Artynis WITHOUT compat adapter -> MUST FAIL
    no_out = OUT_ANALYSIS / "t18_compat_without_test.json"
    _unlink_if_exists(no_out)
    rc_n, to_n, ms_n, lines_n, log_n = run_server(
        tag="compat_without_adapter",
        mod_jars=[fabric_test_jar, forge_probe_jar],
        with_engine=True,
        extra_jvm_args=[f"-Dartynis.compat.testOut={no_out}"],
        max_threads=max_threads,
    )
    no_rec = _read_json(no_out)
    no_passed_check = (not to_n) and (rc_n != 0 or not bool(no_rec and no_rec.get("passed") is True))
    if not no_passed_check:
        print(f"[FAIL] Without compat adapter unexpectedly succeeded: rc={rc_n} rec={no_rec}", flush=True)

    # 5. Artynis WITH version-mismatched compat adapter (>=9.0.0) -> MUST NOT ACTIVATE, LOG WARN, AND FAIL
    mismatch_dir = CACHE / "t18-compat-mismatch"
    if mismatch_dir.exists():
        shutil.rmtree(mismatch_dir)
    shutil.copytree(compat_dir, mismatch_dir)
    desc_path = mismatch_dir / "META-INF" / "artynis-compat.json"
    desc_obj = json.loads(desc_path.read_text(encoding="utf-8"))
    desc_obj["targets"][0]["version_range"] = ">=9.0.0"
    desc_path.write_text(json.dumps(desc_obj, indent=2), encoding="utf-8")

    mm_out = OUT_ANALYSIS / "t18_compat_mismatch_test.json"
    mm_rep_out = OUT_ANALYSIS / "t18_compat_mismatch_report.json"
    _unlink_if_exists(mm_out, mm_rep_out)
    rc_m, to_m, ms_m, lines_m, log_m = run_server(
        tag="compat_version_mismatch",
        mod_jars=[fabric_test_jar, forge_probe_jar],
        with_engine=True,
        extra_jvm_args=[
            f"-Dartynis.compat.dirs={mismatch_dir}",
            f"-Dartynis.compat.testOut={mm_out}",
            f"-Dartynis.compat.reportOut={mm_rep_out}",
        ],
        max_threads=max_threads,
    )
    shutil.rmtree(mismatch_dir, ignore_errors=True)
    mm_rec = _read_json(mm_out)
    mm_rep = _read_json(mm_rep_out) or {}
    mm_text = "\n".join(lines_m)
    mm_pack = next((p for p in mm_rep.get("packs", []) if p.get("id") == "artynis_compat_test"), None)
    saw_mismatch_log = (
        "[ArtynisCompat] SKIP adapter=artynis_compat_test reason=VERSION_MISMATCH" in mm_text
        and "required=>=9.0.0" in mm_text
    )
    no_adapter_exec = "[ArtynisCompatTest]" not in mm_text
    mm_failed_as_expected = rc_m != 0 or not bool(mm_rec and mm_rec.get("passed") is True)
    mm_ok = (
        (not to_m)
        and mm_failed_as_expected
        and saw_mismatch_log
        and no_adapter_exec
        and mm_pack is not None
        and mm_pack.get("status") == "SKIPPED_VERSION_MISMATCH"
    )
    if not mm_ok:
        print(
            f"[FAIL] Version mismatch check failed: rc={rc_m} rec={mm_rec} saw_log={saw_mismatch_log} "
            f"no_exec={no_adapter_exec} pack={mm_pack}",
            flush=True,
        )

    # 6. Artynis WITH -Dartynis.compat.enabled=false -> MUST SKIP AND FAIL
    dis_out = OUT_ANALYSIS / "t18_compat_disabled_test.json"
    dis_rep_out = OUT_ANALYSIS / "t18_compat_disabled_report.json"
    _unlink_if_exists(dis_out, dis_rep_out)
    rc_d, to_d, ms_d, lines_d, log_d = run_server(
        tag="compat_disabled_toggle",
        mod_jars=[fabric_test_jar, forge_probe_jar, compat_jar],
        with_engine=True,
        extra_jvm_args=[
            "-Dartynis.compat.enabled=false",
            f"-Dartynis.compat.testOut={dis_out}",
            f"-Dartynis.compat.reportOut={dis_rep_out}",
        ],
        max_threads=max_threads,
    )
    dis_rec = _read_json(dis_out)
    dis_rep = _read_json(dis_rep_out) or {}
    dis_pack = next((p for p in dis_rep.get("packs", []) if p.get("id") == "artynis_compat_test"), None)
    dis_ok = (
        (not to_d)
        and (rc_d != 0 or not bool(dis_rec and dis_rec.get("passed") is True))
        and dis_rep.get("enabled") is False
        and dis_pack is not None
        and dis_pack.get("status") == "SKIPPED_DISABLED"
    )
    if not dis_ok:
        print(f"[FAIL] Disabled toggle check failed: rc={rc_d} rec={dis_rec} pack={dis_pack}", flush=True)

    all_ok = base_ok and dir_res["passed"] and jar_res["passed"] and no_passed_check and mm_ok and dis_ok
    return {
        "item": "item1_compat_interface",
        "passed": all_ok,
        "baseline": {"passed": base_ok, "exit": rc_b, "elapsed_ms": ms_b, "record": base_rec, "log": str(log_b)},
        "with_dir": dir_res,
        "with_jar": jar_res,
        "without_adapter": {"passed": no_passed_check, "exit": rc_n, "elapsed_ms": ms_n, "record": no_rec, "log": str(log_n)},
        "version_mismatch": {
            "passed": mm_ok,
            "exit": rc_m,
            "elapsed_ms": ms_m,
            "saw_mismatch_log": saw_mismatch_log,
            "no_adapter_exec": no_adapter_exec,
            "pack": mm_pack,
            "record": mm_rec,
            "log": str(log_m),
        },
        "disabled_toggle": {
            "passed": dis_ok,
            "exit": rc_d,
            "elapsed_ms": ms_d,
            "pack": dis_pack,
            "record": dis_rec,
            "log": str(log_d),
        },
    }


def check_item3_reactive(
    *,
    reactive_jar: Path,
    expect_fail: bool,
    verify_reverts: bool,
    max_threads: int,
) -> dict:
    OUT_ANALYSIS.mkdir(parents=True, exist_ok=True)
    report_out = OUT_ANALYSIS / ("t18_item3_prefix_adapt.json" if expect_fail else "t18_item3_fixed_adapt.json")
    _unlink_if_exists(report_out)

    rc, to, ms, lines, log_file = run_server(
        tag="item3_reactive_prefix" if expect_fail else "item3_reactive_fixed",
        mod_jars=[reactive_jar],
        with_engine=True,
        extra_jvm_args=[
            "-Dartynis.adapt.enabled=true",
            "-Dartynis.adapt.fallback.enabled=true",
            f"-Dartynis.adapt.reportOut={report_out}",
        ],
        max_threads=max_threads,
    )
    adapt_rec = _read_json(report_out) or {}
    fallbacks = adapt_rec.get("fallbacks", [])
    reactive_fbs = [fb for fb in fallbacks if fb.get("layer") == "REACTIVE"]
    whole_class_reverted = any("#<class>" in fb.get("method_key", "") for fb in reactive_fbs)
    text = "\n".join(lines)
    saw_reactive_log = "[ArtynisAdapt] FALLBACK layer=REACTIVE" in text
    saw_skip_log = "[ArtynisAdapt] Skipping REACTIVE fallback for Forge mod mixin" in text
    saw_mixin_failure = "MIXIN_FAILURE" in text and "artynis_forge_reactive_repro" in text

    if expect_fail:
        main_ok = (not to) and rc != 0 and len(reactive_fbs) >= 1 and whole_class_reverted and saw_reactive_log
    else:
        main_ok = (
            (not to)
            and rc != 0
            and len(reactive_fbs) == 0
            and (not whole_class_reverted)
            and (not saw_reactive_log)
            and saw_skip_log
            and saw_mixin_failure
        )

    if not main_ok:
        print(
            f"[FAIL] Item 3 check failed (expect_fail={expect_fail}, reactive_fbs={len(reactive_fbs)}, "
            f"whole_class={whole_class_reverted}, saw_reactive={saw_reactive_log}, saw_skip={saw_skip_log}, "
            f"saw_mixin_failure={saw_mixin_failure})",
            flush=True,
        )
        for ln in lines[-50:]:
            print("  [ITEM3] " + ln, flush=True)

    revert_res: dict | None = None
    revert_ok = True
    if verify_reverts and not expect_fail:
        rev_jar = make_reverted_kernel_jar(
            "t18_item3_reactive",
            ["io/github/lijiahua1024/rotcennoc/kernel/adapt/VanillaFallbackManager#isForgeMixinFailure"],
        )
        rev_report = OUT_ANALYSIS / "t18_item3_reverted_adapt.json"
        _unlink_if_exists(rev_report)
        rc_r, to_r, ms_r, lines_r, log_r = run_server(
            tag="item3_reactive_reverted",
            mod_jars=[reactive_jar],
            with_engine=True,
            kernel_jar_override=rev_jar,
            extra_jvm_args=[
                "-Dartynis.adapt.enabled=true",
                "-Dartynis.adapt.fallback.enabled=true",
                f"-Dartynis.adapt.reportOut={rev_report}",
            ],
            max_threads=max_threads,
        )
        rev_rec = _read_json(rev_report) or {}
        rev_fbs = [fb for fb in rev_rec.get("fallbacks", []) if fb.get("layer") == "REACTIVE"]
        rev_text = "\n".join(lines_r)
        # The kernel refuses the last step when the class carries Forge additions and says so, which
        # still shows that the escalation ran all the way to the whole class.
        rev_whole = any("#<class>" in fb.get("method_key", "") for fb in rev_fbs) or (
            "cannot be restored to vanilla, Forge code uses" in rev_text
        )
        no_linkage = ("NoClassDefFoundError" not in rev_text) and ("ClassNotFoundException" not in rev_text)
        revert_ok = (not to_r) and no_linkage and len(rev_fbs) >= 1 and rev_whole and ("[ArtynisAdapt] FALLBACK layer=REACTIVE" in rev_text)
        revert_res = {
            "passed": revert_ok,
            "exit": rc_r,
            "elapsed_ms": ms_r,
            "reactive_fallback_count": len(rev_fbs),
            "whole_class_reverted": rev_whole,
            "log": str(log_r),
        }
        if not revert_ok:
            print(f"[FAIL] Item 3 revert check did NOT regress as expected: {revert_res}", flush=True)

    return {
        "item": "item3_reactive_skip_forge_mixins",
        "expect_fail": expect_fail,
        "passed": main_ok and revert_ok,
        "main": {
            "passed": main_ok,
            "exit": rc,
            "elapsed_ms": ms,
            "reactive_fallback_count": len(reactive_fbs),
            "whole_class_reverted": whole_class_reverted,
            "saw_reactive_log": saw_reactive_log,
            "saw_skip_log": saw_skip_log,
            "saw_mixin_failure": saw_mixin_failure,
            "fallbacks": fallbacks,
            "log": str(log_file),
        },
        "revert": revert_res,
    }


def check_item4_resource_slash(
    *,
    resource_jar: Path,
    expect_fail: bool,
    verify_reverts: bool,
    max_threads: int,
) -> dict:
    OUT_ANALYSIS.mkdir(parents=True, exist_ok=True)
    probe_out = OUT_ANALYSIS / ("t18_item4_prefix_res.json" if expect_fail else "t18_item4_fixed_res.json")
    _unlink_if_exists(probe_out)

    rc, to, ms, lines, log_file = run_server(
        tag="item4_resource_prefix" if expect_fail else "item4_resource_fixed",
        mod_jars=[resource_jar],
        with_engine=True,
        extra_jvm_args=[f"-Dartynis.t18.resourceOut={probe_out}"],
        max_threads=max_threads,
    )
    rec = _read_json(probe_out)

    if expect_fail:
        main_ok = (
            (not to)
            and rc == 0
            and bool(rec)
            and rec.get("passed") is False
            and rec.get("get_resource_leading") is False
            and rec.get("get_resource_as_stream_leading") is False
            and rec.get("get_resources_leading") is False
            and rec.get("resources_stream_leading") is False
            and rec.get("no_slash_control") is True
        )
    else:
        main_ok = (not to) and rc == 0 and bool(rec and rec.get("passed") is True)

    if not main_ok:
        print(f"[FAIL] Item 4 check failed (expect_fail={expect_fail}, exit={rc}, rec={rec})", flush=True)
        for ln in lines[-50:]:
            print("  [ITEM4] " + ln, flush=True)

    revert_res: dict | None = None
    revert_ok = True
    if verify_reverts and not expect_fail:
        rev_jar = make_reverted_kernel_jar(
            "t18_item4_resource_slash",
            ["io/github/lijiahua1024/rotcennoc/kernel/remap/ForgeModRemapper#rewriteClassLoaderResourceCalls"],
        )
        rev_out = OUT_ANALYSIS / "t18_item4_reverted_res.json"
        _unlink_if_exists(rev_out)
        rc_r, to_r, ms_r, lines_r, log_r = run_server(
            tag="item4_resource_reverted",
            mod_jars=[resource_jar],
            with_engine=True,
            kernel_jar_override=rev_jar,
            extra_jvm_args=[f"-Dartynis.t18.resourceOut={rev_out}"],
            max_threads=max_threads,
        )
        rev_rec = _read_json(rev_out)
        rev_text = "\n".join(lines_r)
        no_linkage = ("NoClassDefFoundError" not in rev_text) and ("ClassNotFoundException" not in rev_text)
        revert_ok = (
            (not to_r)
            and no_linkage
            and rc_r == 0
            and bool(rev_rec)
            and rev_rec.get("passed") is False
            and rev_rec.get("get_resource_as_stream_leading") is False
            and rev_rec.get("no_slash_control") is True
        )
        revert_res = {
            "passed": revert_ok,
            "exit": rc_r,
            "elapsed_ms": ms_r,
            "record": rev_rec,
            "log": str(log_r),
        }
        if not revert_ok:
            print(f"[FAIL] Item 4 revert check did NOT regress as expected: {revert_res}", flush=True)

    return {
        "item": "item4_classloader_leading_slash",
        "expect_fail": expect_fail,
        "passed": main_ok and revert_ok,
        "main": {
            "passed": main_ok,
            "exit": rc,
            "elapsed_ms": ms,
            "record": rec,
            "log": str(log_file),
        },
        "revert": revert_res,
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--items",
        default="compat,reactive,resource",
        help="Comma-separated items (compat,reactive,resource)",
    )
    parser.add_argument("--expect-fail", action="store_true", help="Pre-fix repro mode for Items 3 & 4")
    parser.add_argument("--verify-reverts", action="store_true", help="Verify reverting Items 3 & 4 fixes reproduces failure")
    parser.add_argument("--skip-build", action="store_true")
    parser.add_argument("--out", default="")
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    args = parser.parse_args()

    wanted = [x.strip() for x in args.items.split(",") if x.strip()]
    if args.skip_build:
        reactive_jar, resource_jar, forge_probe_jar = REACTIVE_MOD_JAR, RESOURCE_MOD_JAR, FORGE_PROBE_JAR
        fabric_compat_jar, compat_dir, compat_jar = FABRIC_COMPAT_TEST_JAR, COMPAT_ADAPTER_EXPLODED, COMPAT_ADAPTER_JAR
    else:
        reactive_jar, resource_jar, forge_probe_jar = ensure_forge_repros_built(args.low_priority)
        if "compat" in wanted:
            fabric_compat_jar, compat_dir, compat_jar = ensure_compat_artifacts_built(args.low_priority)
        else:
            fabric_compat_jar, compat_dir, compat_jar = FABRIC_COMPAT_TEST_JAR, COMPAT_ADAPTER_EXPLODED, COMPAT_ADAPTER_JAR

    results: dict[str, dict] = {}
    all_ok = True
    if "compat" in wanted:
        r = check_item1_compat(
            fabric_test_jar=fabric_compat_jar,
            compat_dir=compat_dir,
            compat_jar=compat_jar,
            forge_probe_jar=forge_probe_jar,
            max_threads=args.max_threads,
        )
        results["item1_compat"] = r
        all_ok = all_ok and r["passed"]

    if "reactive" in wanted:
        r = check_item3_reactive(
            reactive_jar=reactive_jar,
            expect_fail=args.expect_fail,
            verify_reverts=args.verify_reverts,
            max_threads=args.max_threads,
        )
        results["item3_reactive"] = r
        all_ok = all_ok and r["passed"]

    if "resource" in wanted:
        r = check_item4_resource_slash(
            resource_jar=resource_jar,
            expect_fail=args.expect_fail,
            verify_reverts=args.verify_reverts,
            max_threads=args.max_threads,
        )
        results["item4_resource_slash"] = r
        all_ok = all_ok and r["passed"]

    summary = {"passed": all_ok, "expect_fail": args.expect_fail, "results": results}
    out_path = Path(args.out) if args.out else (OUT_ANALYSIS / "task18_repros.json")
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(summary, indent=2, ensure_ascii=False), encoding="utf-8")

    print("\n================ TASK 18 VERIFICATION SUMMARY ================")
    for k, v in results.items():
        print(f"  {k:24s}: passed={v['passed']}")
    print(f"  Written -> {out_path}")
    sys.exit(0 if all_ok else 1)


if __name__ == "__main__":
    main()
