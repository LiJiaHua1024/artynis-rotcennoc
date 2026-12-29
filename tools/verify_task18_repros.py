"""Task 18 Repro & Revert Verifier.

Covers:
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
    make_reverted_kernel_jar,
    write_server_files,
)

OUT_ANALYSIS = CACHE / "analysis" / "task18"
OUT_LOGS = CACHE / "logs" / "task18-repros"

MODLOAD_DIR = ROOT / "testmods" / "modloading-test"
REACTIVE_MOD_JAR = MODLOAD_DIR / "build" / "libs" / "forge-reactive-repro-0.1.0.jar"
RESOURCE_MOD_JAR = MODLOAD_DIR / "build" / "libs" / "forge-resource-slash-repro-0.1.0.jar"


def ensure_forge_repros_built(low_priority: bool) -> tuple[Path, Path]:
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
    for jar in (REACTIVE_MOD_JAR, RESOURCE_MOD_JAR):
        if not jar.is_file():
            raise FileNotFoundError(f"Expected Forge repro jar missing: {jar}")
    return REACTIVE_MOD_JAR, RESOURCE_MOD_JAR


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


def check_item3_reactive(
    *,
    reactive_jar: Path,
    expect_fail: bool,
    verify_reverts: bool,
    max_threads: int,
) -> dict:
    OUT_ANALYSIS.mkdir(parents=True, exist_ok=True)
    report_out = OUT_ANALYSIS / ("t18_item3_prefix_adapt.json" if expect_fail else "t18_item3_fixed_adapt.json")
    if report_out.exists():
        report_out.unlink()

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
        # Pre-fix proof: REACTIVE triggers on Forge mod mixin and escalates to whole-class vanilla revert
        main_ok = (not to) and rc != 0 and len(reactive_fbs) >= 1 and whole_class_reverted and saw_reactive_log
    else:
        # Post-fix proof: REACTIVE is skipped cleanly, 0 fallbacks, no whole-class revert, error exposed directly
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
        if rev_report.exists():
            rev_report.unlink()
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
        rev_whole = any("#<class>" in fb.get("method_key", "") for fb in rev_fbs)
        rev_text = "\n".join(lines_r)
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
    if probe_out.exists():
        probe_out.unlink()

    rc, to, ms, lines, log_file = run_server(
        tag="item4_resource_prefix" if expect_fail else "item4_resource_fixed",
        mod_jars=[resource_jar],
        with_engine=True,
        extra_jvm_args=[f"-Dartynis.t18.resourceOut={probe_out}"],
        max_threads=max_threads,
    )
    rec = _read_json(probe_out)

    if expect_fail:
        # Pre-fix proof: server runs the mod, leading-slash ClassLoader.getResource* returns null/empty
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
        if rev_out.exists():
            rev_out.unlink()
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
    parser.add_argument("--items", default="reactive,resource", help="Comma-separated items (reactive,resource)")
    parser.add_argument("--expect-fail", action="store_true", help="Pre-fix repro mode: expect both bugs to reproduce")
    parser.add_argument("--verify-reverts", action="store_true", help="Verify reverting each fix reproduces failure")
    parser.add_argument("--skip-build", action="store_true")
    parser.add_argument("--out", default="")
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    args = parser.parse_args()

    wanted = [x.strip() for x in args.items.split(",") if x.strip()]
    if args.skip_build:
        reactive_jar, resource_jar = REACTIVE_MOD_JAR, RESOURCE_MOD_JAR
    else:
        reactive_jar, resource_jar = ensure_forge_repros_built(args.low_priority)

    results: dict[str, dict] = {}
    all_ok = True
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

    print("\n================ TASK 18 REPROS SUMMARY ================")
    for k, v in results.items():
        print(f"  {k:24s}: passed={v['passed']} (expect_fail={v['expect_fail']})")
    print(f"  Written -> {out_path}")
    sys.exit(0 if all_ok else 1)


if __name__ == "__main__":
    main()
