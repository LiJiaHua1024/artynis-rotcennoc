"""Task 07 Criterion 5 verifier:
Groups the Top-100 Modrinth 1.20.1 Fabric mods (reusing run_top100_audit.build_groups:
6 non-render client groups NR1..NR6, 2 D3 render client groups R1/R2, and 1 server group SRV),
and runs each group into a world for 1,200 ticks:
  - Baseline: Vanilla Fabric 0.20.1 + Fabric API + group Fabric mods + WorldRunDriverMod
  - Engine:   Fabric 0.20.1 + Fabric API + Artynis kernel/patches + group Fabric mods
              + unmodified Forge test mods (rotcennoc-testmod + rotcennoc-modloading-test)
              + WorldRunDriverMod

Counts ONLY new failures relative to baseline (group-level world-run failures and new
Mixin/error log failures) and classifies every failure by root cause.

Supports sharded execution on GitHub Actions:
  --shard <i>/<n> [--out <shard.json>]
  --merge-dir <dir> --expected-shards <n> [--out <merged.json>]
"""

from __future__ import annotations

import argparse
import json
import os
import re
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
from run_top100_audit import (
    MODRINTH_MANIFEST,
    TOP100_LOCK,
    build_groups,
    ensure_external_deps,
)
from verify_bytecode import build_fabric_client_classpath
from verify_fabric_api import get_fabric_classpath
from verify_task07_c1_c2_c4 import (
    FABRIC_API_JAR,
    KERNEL_JAR,
    MODLOAD_TEST_JAR,
    PATCHES_JAR,
    TESTMOD_JAR,
    ensure_testmods_built,
)
from verify_world_run import (
    build_driver_jar,
    diff_records,
    extract_warn_error_records,
)

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT_ANALYSIS = CACHE / "analysis"
OUT_LOGS = CACHE / "logs" / "task07-c5"
OUT_JSON = OUT_ANALYSIS / "task07_c5_top100_worldrun.json"
SHARDS_DEFAULT_DIR = OUT_ANALYSIS / "task07-c5-shards"

WORLD_NAME = "t07_c5_world"

# Mods proven broken on Vanilla Fabric 0.20.1 + JDK 17 baseline (Task 07):
# removing them from their C5 world-run groups lets NR1 and NR2 boot and actually test the
# remaining mods (including Cobblemon in NR1) instead of masking engine failures behind baseline crashes.
BASELINE_BROKEN_WORLDRUN_SLUGS: dict[str, str] = {
    "optigui": "NR1 baseline crash on Vanilla Fabric (Kotlin reflection failure)",
    "veinminer": "NR2 baseline crash on JDK 17 (compiled for Java 21 / classfile major version 65)",
}

# Exact normalized ERROR log lines strictly caused by the headless/offline CI test environment
# (never mod or compatibility errors). Matched by exact equality against normalized log lines.
IGNORED_TEST_ENV_ERRORS: dict[str, str] = {
    "[Render thread/ERROR]: Failed to verify username!": (
        "Offline test launch uses dummy --accessToken 0 without Mojang session authentication"
    ),
    "[Authlib/ERROR]: Couldn't connect to auth servers": (
        "Headless CI test environment runs offline without Mojang authentication servers"
    ),
    "[Render thread/ERROR]: Couldn't connect to realms": (
        "Headless CI test environment runs offline with dummy credentials; Minecraft Realms is unreachable"
    ),
}


def filter_extra_errors(extra_errors: list[dict]) -> tuple[list[dict], list[dict]]:
    """Splits new ERROR diffs into (unignored, ignored) using exact normalized text match."""
    unignored: list[dict] = []
    ignored: list[dict] = []
    for item in extra_errors:
        norm = str(item.get("normalized", ""))
        reason = IGNORED_TEST_ENV_ERRORS.get(norm)
        if reason is not None:
            ignored.append({**item, "ignore_reason": reason})
        else:
            unignored.append(item)
    return unignored, ignored

MIXIN_FAILURE_RE = re.compile(r"MIXIN_FAILURE\s+category=([A-Z_]+)\s+(.*)")
EXCEPTION_DETAIL_RE = re.compile(
    r"(?:Caused by:\s*)?([a-zA-Z0-9_$.]+(?:Exception|Error|Throwable))(?::\s*(.*))?$"
)


# Only R1_sodium_stack remains D3 render-exempt. R2_embeddium passes since Task 34 (T34A-5)
# and now fails C5 on any group failure or unignored new ERROR (reports/34-review.md, Task 35).
RENDER_EXEMPT_GROUPS: set[str] = {"R1_sodium_stack"}


def is_render_exempt_group(group: dict) -> bool:
    """Returns True only for D3 render-exempt groups (R1_sodium_stack); R2_embeddium is enforced."""
    name = str(group.get("name", ""))
    if name:
        return name in RENDER_EXEMPT_GROUPS
    return bool(group.get("is_render_group"))


def classify_failure(
    category: str,
    timed_out: bool,
    lines: list[str],
    driver: dict | None,
    *,
    render_exempt: bool | None = None,
) -> tuple[str, str]:
    text = "\n".join(lines)
    is_exempt = (category == "render") if render_exempt is None else render_exempt
    if is_exempt:
        # Still report exact detail, tagged as D3 render-mod scope
        detail = _extract_primary_error_detail(lines, driver, timed_out)
        return "RENDER_MOD_D3", detail
    m = MIXIN_FAILURE_RE.search(text)
    if m:
        cat = m.group(1)
        if cat == "CONFLICT_METHOD":
            return "MIXIN_CONFLICT_METHOD", m.group(0)[:240]
        return "MIXIN_FAILURE_OTHER", m.group(0)[:240]
    if "MixinApplyError" in text or "InvalidInjectionException" in text or "MixinTransformerError" in text:
        return "MIXIN_FAILURE_OTHER", _extract_primary_error_detail(lines, driver, timed_out)
    if "FORGE_API_SHADOWED" in text or "net.minecraftforge.fml.config.ModConfig.<init>" in text:
        for ln in lines:
            if "FORGE_API_SHADOWED" in ln:
                return "FORGE_API_PACKAGE_SHADOWING", ln.strip()[:240]
        return "FORGE_API_PACKAGE_SHADOWING", "NoSuchMethodError on net.minecraftforge.fml.config.ModConfig.<init> (Fabric mod shadows Forge API package)"
    if "LoadingFailedException" in text or "ModLoadingException" in text or "Mod loading error has occurred" in text:
        return "FORGE_MOD_LOAD_ERROR", _extract_primary_error_detail(lines, driver, timed_out)
    for link_tok in (
        "NoClassDefFoundError",
        "ClassNotFoundException",
        "NoSuchMethodError",
        "NoSuchFieldError",
        "IncompatibleClassChangeError",
        "VerifyError",
        "AbstractMethodError",
        "IllegalAccessError",
    ):
        if link_tok in text:
            return "CLASS_OR_LINKAGE_ERROR", _extract_primary_error_detail(lines, driver, timed_out)
    if timed_out:
        last_screen = (driver or {}).get("last_screen_class")
        ticks = (driver or {}).get("server_ticks_counted")
        return "TIMEOUT", f"timed out (ticks={ticks}, lastScreen={last_screen})"
    if driver and driver.get("client_entered_world"):
        return "WORLD_TICK_CRASH", _extract_primary_error_detail(lines, driver, timed_out)
    return "RUNTIME_ERROR", _extract_primary_error_detail(lines, driver, timed_out)


def _extract_primary_error_detail(lines: list[str], driver: dict | None, timed_out: bool) -> str:
    if driver and driver.get("failure_reason"):
        return str(driver["failure_reason"])[:240]
    for ln in lines:
        if "MIXIN_FAILURE" in ln:
            return ln.strip()[:240]
    for ln in reversed(lines):
        m = EXCEPTION_DETAIL_RE.search(ln.strip())
        if m:
            return ln.strip()[:240]
    for ln in reversed(lines):
        if "/ERROR]:" in ln or "/FATAL]:" in ln:
            return ln.strip()[:240]
    if timed_out:
        return "process timed out before completing target ticks"
    return "non-zero exit or missing worldrun report"


def run_single_group_variant(
    *,
    group: dict,
    variant: str,  # "baseline" | "engine"
    driver_jar: Path,
    forge_test_jars: list[Path],
    remapped_dir: Path,
    ticks: int,
    max_threads: int,
    timeout_s: int,
) -> dict:
    name = group["name"]
    side = group["side"]
    with_engine = variant == "engine"

    run_dir = CACHE / f"task07-c5-{name}-{variant}"
    if run_dir.exists():
        shutil.rmtree(run_dir)
    run_dir.mkdir(parents=True, exist_ok=True)

    mods_dir = run_dir / "mods"
    mods_dir.mkdir(exist_ok=True)
    # Stage Fabric group jars (includes fabric-api) + WorldRunDriverMod
    for jar in group["jars"]:
        shutil.copy2(jar, mods_dir / jar.name)
    shutil.copy2(driver_jar, mods_dir / driver_jar.name)
    if with_engine:
        shutil.copy2(KERNEL_JAR, mods_dir / KERNEL_JAR.name)
        shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)
        for fj in forge_test_jars:
            shutil.copy2(fj, mods_dir / fj.name)

    driver_out = OUT_ANALYSIS / f"t07_c5_driver_{name}_{variant}.json"
    if driver_out.exists():
        driver_out.unlink()

    if side == "server":
        (run_dir / "eula.txt").write_text("eula=true\n", encoding="utf-8")
        (run_dir / "server.properties").write_text(
            "\n".join([
                "online-mode=false",
                "server-port=0",
                f"level-name={WORLD_NAME}",
                "level-seed=123456789",
                "difficulty=peaceful",
                "gamemode=survival",
                "spawn-protection=0",
                "max-tick-time=120000",
                "enable-status=false",
                "view-distance=4",
                "simulation-distance=4",
                "motd=ArtynisT07C5",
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
            f"-Dartynis.worldrun.worldName={WORLD_NAME}",
            "-Dartynis.worldrun.minInitialGameTime=0",
            f"-Dartynis.worldrun.out={driver_out}",
        ]
        if with_engine:
            cmd.extend([
                f"-Dartynis.cache.dir={CACHE}",
                f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
                f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
                f"-Dartynis.remapped.dir={remapped_dir}",
            ])
        cmd.extend([
            "-cp", os.pathsep.join(cp_entries),
            "net.fabricmc.loader.impl.launch.knot.KnotServer",
            "nogui",
        ])
    else:
        (run_dir / "options.txt").write_text(
            "\n".join([
                "narrator:0",
                "tutorialStep:none",
                "soundCategory_master:0.0",
                "renderDistance:2",
                "simulationDistance:5",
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
            f"-Dartynis.worldrun.worldName={WORLD_NAME}",
            "-Dartynis.worldrun.minInitialGameTime=0",
            "-Dartynis.worldrun.dismissNonTitleAfterTicks=120",
            f"-Dartynis.worldrun.out={driver_out}",
        ]
        if with_engine:
            cmd.extend([
                f"-Dartynis.cache.dir={CACHE}",
                f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
                f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
                f"-Dartynis.remapped.dir={remapped_dir}",
            ])
        cmd.extend([
            "-cp", os.pathsep.join(cp_entries),
            main_class,
            "--username", "ArtynisT07C5",
            "--version", "fabric-loader-0.20.1-1.20.1",
            "--gameDir", str(run_dir),
            "--assetsDir", meta["assets_dir"],
            "--assetIndex", meta["asset_index"],
            "--uuid", "00000000000030009000000000000001",
            "--accessToken", "0",
            "--userType", "legacy",
            "--versionType", "release",
            "--width", "640",
            "--height", "360",
        ])

    OUT_LOGS.mkdir(parents=True, exist_ok=True)
    log_file = OUT_LOGS / f"{name}_{variant}.log"
    lines: list[str] = []
    t0 = time.monotonic()

    proc = subprocess.Popen(
        cmd,
        cwd=run_dir,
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

    driver = json.loads(driver_out.read_text(encoding="utf-8")) if driver_out.exists() else None
    warns, errors = extract_warn_error_records(lines, run_dir)
    mixin_failures = [ln.strip() for ln in lines if "MIXIN_FAILURE" in ln]
    text = "\n".join(lines)
    forge_testmods_loaded = (
        ("rotcennoc_testmod" in text and "rotcennoc_modloading_test" in text) if with_engine else True
    )
    passed = (
        not timed_out
        and proc.returncode == 0
        and driver is not None
        and bool(driver.get("passed"))
        and forge_testmods_loaded
    )

    failure_class = ""
    failure_detail = ""
    if not passed:
        if with_engine and not forge_testmods_loaded and not timed_out and driver is not None and driver.get("passed"):
            failure_class = "FORGE_TESTMOD_NOT_LOADED"
            failure_detail = "World ran 1200 ticks but Forge testmods were not confirmed loaded in log"
        else:
            failure_class, failure_detail = classify_failure(
                group["category"], timed_out, lines, driver, render_exempt=is_render_exempt_group(group)
            )

    print(
        f"[c5] {name:18s} {variant:8s} passed={str(passed):5s} exit={proc.returncode} "
        f"timeout={timed_out} elapsed={elapsed_ms}ms ticks={(driver or {}).get('server_ticks_counted')}/{ticks} "
        f"errors={len(errors)} cls={failure_class or '-'}",
        flush=True,
    )
    if not passed:
        print(f"     detail: {failure_detail}", flush=True)
        for ln in lines[-35:]:
            print("     | " + ln, flush=True)

    return {
        "variant": variant,
        "passed": passed,
        "exit_code": proc.returncode,
        "timed_out": timed_out,
        "elapsed_ms": elapsed_ms,
        "forge_testmods_loaded": forge_testmods_loaded,
        "driver": driver,
        "warn_count": len(warns),
        "error_count": len(errors),
        "errors": errors,
        "mixin_failures": mixin_failures,
        "failure_class": failure_class,
        "failure_detail": failure_detail,
        "log_file": str(log_file),
    }


def run_group(group: dict, driver_jar: Path, forge_test_jars: list[Path], remapped_dir: Path, ticks: int, max_threads: int, timeout_s: int) -> dict:
    base = run_single_group_variant(
        group=group, variant="baseline", driver_jar=driver_jar, forge_test_jars=forge_test_jars,
        remapped_dir=remapped_dir, ticks=ticks, max_threads=max_threads, timeout_s=timeout_s,
    )
    eng = run_single_group_variant(
        group=group, variant="engine", driver_jar=driver_jar, forge_test_jars=forge_test_jars,
        remapped_dir=remapped_dir, ticks=ticks, max_threads=max_threads, timeout_s=timeout_s,
    )

    extra_errors = diff_records(base["errors"], eng["errors"])
    unignored_extra_errors, ignored_extra_errors = filter_extra_errors(extra_errors)
    unignored_total = sum(x["count"] for x in unignored_extra_errors)
    ignored_total = sum(x["count"] for x in ignored_extra_errors)

    is_new_group_failure = base["passed"] and not eng["passed"]
    is_new_error_failure = base["passed"] and eng["passed"] and len(unignored_extra_errors) > 0

    if base["passed"] and eng["passed"]:
        status = "NEW_ERROR_DIFF" if is_new_error_failure else "BOTH_PASSED"
    elif is_new_group_failure:
        status = "NEW_FAILURE"
    elif not base["passed"] and not eng["passed"]:
        status = "BASELINE_ALREADY_FAILED"
    else:
        status = "ENGINE_PASSED_BASELINE_FAILED"

    new_failure_class = ""
    new_failure_detail = ""
    if is_new_group_failure:
        new_failure_class = eng["failure_class"]
        new_failure_detail = eng["failure_detail"]
    elif is_new_error_failure:
        new_failure_class = "NEW_ERROR_LOG"
        first_err = unignored_extra_errors[0]["normalized"][:180]
        new_failure_detail = (
            f"{len(unignored_extra_errors)} unique ({unignored_total} total) new ERROR log(s), e.g.: {first_err}"
        )

    if is_new_error_failure:
        print(
            f"[c5] {group['name']:18s} ERROR DIFF FAIL: {len(unignored_extra_errors)} unique "
            f"({unignored_total} total) unignored new ERROR(s), {ignored_total} env-ignored",
            flush=True,
        )
        for item in unignored_extra_errors[:10]:
            print(f"     [+ERR x{item['count']}] {item['normalized'][:220]}", flush=True)

    render_exempt = is_render_exempt_group(group)
    return {
        "name": group["name"],
        "side": group["side"],
        "category": group["category"],
        "is_render_group": render_exempt,
        "is_render_exempt": render_exempt,
        "primary_slugs": group["primary_slugs"],
        "added_dep_slugs": group["added_dep_slugs"],
        "external_deps": group["external_deps"],
        "excluded_baseline_broken": group.get("excluded_baseline_broken", []),
        "status": status,
        "is_new_group_failure": is_new_group_failure,
        "is_new_error_failure": is_new_error_failure,
        "new_failure_class": new_failure_class,
        "new_failure_detail": new_failure_detail,
        "baseline_error_count": base["error_count"],
        "engine_error_count": eng["error_count"],
        "extra_error_unique": len(extra_errors),
        "extra_error_total": sum(x["count"] for x in extra_errors),
        "extra_errors": extra_errors,
        "ignored_extra_error_unique": len(ignored_extra_errors),
        "ignored_extra_error_total": ignored_total,
        "ignored_extra_errors": ignored_extra_errors,
        "unignored_extra_error_unique": len(unignored_extra_errors),
        "unignored_extra_error_total": unignored_total,
        "unignored_extra_errors": unignored_extra_errors,
        "baseline": {k: v for k, v in base.items() if k != "errors"},
        "engine": {k: v for k, v in eng.items() if k != "errors"},
    }


def summarize_results(group_results: list[dict], ticks: int) -> dict:
    new_non_render = [g for g in group_results if g["is_new_group_failure"] and not is_render_exempt_group(g)]
    new_render = [g for g in group_results if g["is_new_group_failure"] and is_render_exempt_group(g)]
    new_error_non_render = [
        g for g in group_results
        if (not is_render_exempt_group(g)) and (not g["is_new_group_failure"]) and g.get("unignored_extra_error_total", 0) > 0
    ]
    baseline_failed = [g for g in group_results if g["status"] == "BASELINE_ALREADY_FAILED"]

    class_counts: Counter[str] = Counter()
    for g in new_non_render + new_render + new_error_non_render:
        class_counts[g["new_failure_class"] or "OTHER"] += 1

    unignored_nr_unique = sum(g.get("unignored_extra_error_unique", 0) for g in group_results if not is_render_exempt_group(g))
    unignored_nr_total = sum(g.get("unignored_extra_error_total", 0) for g in group_results if not is_render_exempt_group(g))
    ignored_nr_total = sum(g.get("ignored_extra_error_total", 0) for g in group_results if not is_render_exempt_group(g))

    # Criterion 5 (+ Task 11 tightening): fail on ANY new non-render world-run failure OR ANY unignored new ERROR log.
    passed = len(new_non_render) == 0 and len(new_error_non_render) == 0

    return {
        "passed": passed,
        "ticks": ticks,
        "ignored_test_env_errors_policy": IGNORED_TEST_ENV_ERRORS,
        "summary": {
            "groups_total": len(group_results),
            "both_passed": sum(1 for g in group_results if g["status"] == "BOTH_PASSED"),
            "baseline_already_failed": len(baseline_failed),
            "new_failures_total": len(new_non_render) + len(new_render) + len(new_error_non_render),
            "new_failures_non_render": len(new_non_render),
            "new_error_groups_non_render": len(new_error_non_render),
            "unignored_extra_errors_non_render_unique": unignored_nr_unique,
            "unignored_extra_errors_non_render_total": unignored_nr_total,
            "ignored_extra_errors_non_render_total": ignored_nr_total,
            "new_failures_render_d3": len(new_render),
            "failure_class_counts": dict(sorted(class_counts.items())),
        },
        "new_non_render_failures": [
            {
                "group": g["name"],
                "side": g["side"],
                "failure_class": g["new_failure_class"],
                "detail": g["new_failure_detail"],
                "primary_slugs": g["primary_slugs"],
            }
            for g in new_non_render
        ],
        "new_non_render_error_failures": [
            {
                "group": g["name"],
                "side": g["side"],
                "unignored_extra_error_unique": g.get("unignored_extra_error_unique", 0),
                "unignored_extra_error_total": g.get("unignored_extra_error_total", 0),
                "ignored_extra_error_total": g.get("ignored_extra_error_total", 0),
                "sample_errors": [x["normalized"] for x in g.get("unignored_extra_errors", [])[:10]],
                "primary_slugs": g["primary_slugs"],
            }
            for g in new_error_non_render
        ],
        "new_render_d3_failures": [
            {
                "group": g["name"],
                "side": g["side"],
                "failure_class": g["new_failure_class"],
                "detail": g["new_failure_detail"],
                "primary_slugs": g["primary_slugs"],
            }
            for g in new_render
        ],
        "groups": group_results,
    }


def merge_shards(merge_dir: Path, expected_shards: int, out_path: Path) -> dict:
    errors: list[str] = []
    merged_groups: list[dict] = []
    seen: set[str] = set()
    declared_all: list[str] | None = None
    ticks = 1200
    found = 0

    for idx in range(1, expected_shards + 1):
        sf = merge_dir / f"shard-{idx}-of-{expected_shards}.json"
        if not sf.exists():
            errors.append(f"Missing shard file: {sf.name}")
            continue
        payload = json.loads(sf.read_text(encoding="utf-8"))
        if payload.get("shard_index") != idx or payload.get("shard_total") != expected_shards:
            errors.append(f"Shard metadata mismatch in {sf.name}")
            continue
        found += 1
        ticks = int(payload.get("ticks", ticks))
        all_names = payload.get("all_group_names")
        if isinstance(all_names, list):
            if declared_all is None:
                declared_all = list(all_names)
            elif list(all_names) != declared_all:
                errors.append(f"Shard {idx} disagrees on all_group_names")
        for g in payload.get("groups", []):
            gn = g["name"]
            if gn in seen:
                errors.append(f"Duplicate group: {gn}")
                continue
            seen.add(gn)
            merged_groups.append(g)

    if declared_all is None:
        errors.append("No valid shard reported all_group_names")
    else:
        missing = sorted(set(declared_all) - seen)
        if missing:
            errors.append(f"Missing groups across shards: {missing}")
        order_idx = {n: i for i, n in enumerate(declared_all)}
        merged_groups.sort(key=lambda g: order_idx.get(g["name"], 9999))

    out = summarize_results(merged_groups, ticks)
    if out["summary"]["new_failures_non_render"] != 0:
        errors.append(f"{out['summary']['new_failures_non_render']} new non-render group failure(s)")
    if out["summary"]["new_error_groups_non_render"] != 0:
        errors.append(
            f"{out['summary']['new_error_groups_non_render']} non-render group(s) with "
            f"{out['summary']['unignored_extra_errors_non_render_total']} unignored new ERROR log(s)"
        )
    out["merge"] = {
        "expected_shards": expected_shards,
        "found_shards": found,
        "passed": len(errors) == 0,
        "errors": errors,
    }
    out["passed"] = out["passed"] and len(errors) == 0
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(out, indent=2, ensure_ascii=False), encoding="utf-8")

    print("\n================ TASK 07 C5 TOP-100 WORLD RUN MERGE ================")
    print(f"  Shards: {found}/{expected_shards} | Groups: {out['summary']['groups_total']}")
    print(f"  Both passed: {out['summary']['both_passed']} | Baseline failed: {out['summary']['baseline_already_failed']}")
    print(f"  NEW non-render failures: {out['summary']['new_failures_non_render']}")
    print(
        f"  NEW non-render ERROR-diff groups: {out['summary']['new_error_groups_non_render']} "
        f"(unignored={out['summary']['unignored_extra_errors_non_render_total']}, "
        f"env-ignored={out['summary']['ignored_extra_errors_non_render_total']})"
    )
    print(f"  NEW render (D3) failures: {out['summary']['new_failures_render_d3']}")
    print(f"  Failure classes: {out['summary']['failure_class_counts']}")
    for ef in out.get("new_non_render_error_failures", []):
        print(
            f"  [ERR-DIFF] {ef['group']}: {ef['unignored_extra_error_unique']} unique "
            f"({ef['unignored_extra_error_total']} total) unignored new ERRORs"
        )
        for sample in ef.get("sample_errors", [])[:5]:
            print(f"    - {sample[:220]}")
    for err in errors:
        print(f"  [FAIL] {err}")
    return out


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--shard", default="", help="1-based shard, e.g. 1/5")
    parser.add_argument("--merge-dir", default="", help="Merge shard-*.json files")
    parser.add_argument("--expected-shards", type=int, default=0)
    parser.add_argument("--groups", default="", help="Comma-separated subset of group names")
    parser.add_argument("--ticks", type=int, default=1200)
    parser.add_argument("--timeout", type=int, default=360)
    parser.add_argument("--skip-build", action="store_true")
    parser.add_argument("--out", default="")
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    parser.add_argument("--allow-local-full", action="store_true")
    args = parser.parse_args()

    if args.merge_dir:
        if args.expected_shards < 1:
            raise SystemExit("--merge-dir requires --expected-shards >= 1")
        out_path = Path(args.out) if args.out else OUT_JSON
        merged = merge_shards(Path(args.merge_dir), args.expected_shards, out_path)
        sys.exit(0 if merged["passed"] else 1)

    shard = parse_shard(args.shard)
    explicit_groups = [g.strip() for g in args.groups.split(",") if g.strip()] if args.groups else []
    if shard is None and not explicit_groups:
        require_explicit_local_full(
            args.allow_local_full,
            "tools/verify_task07_c5_top100_worldrun.py (all 9 Top-100 world-run groups)",
            hint="Use --shard 1/5 or --groups NR1, or run via GitHub Actions.",
        )

    if not args.skip_build:
        ensure_testmods_built(args.low_priority)

    driver_jar = build_driver_jar()
    forge_test_jars = [TESTMOD_JAR, MODLOAD_TEST_JAR]
    remapped_dir = CACHE / "task07-c5-remapped"

    top_manifest = json.loads(MODRINTH_MANIFEST.read_text(encoding="utf-8"))
    top_mods = top_manifest["top_mods"]
    ext_deps = ensure_external_deps()
    all_groups = build_groups(top_mods, ext_deps)

    # Remove mods proven broken on Vanilla Fabric baseline (preserving exact group partition).
    broken_jar_names: dict[str, str] = {}
    for m in top_mods:
        slug = m["slug"]
        if slug in BASELINE_BROKEN_WORLDRUN_SLUGS:
            raw_path = str(m["local_path"]).replace("\\", "/")
            broken_jar_names[slug] = raw_path.rsplit("/", 1)[-1]
    for g in all_groups:
        excluded: list[dict[str, str]] = []
        drop_jars: set[str] = set()
        for slug in list(g["primary_slugs"]):
            if slug in BASELINE_BROKEN_WORLDRUN_SLUGS:
                g["primary_slugs"].remove(slug)
                if slug in broken_jar_names:
                    drop_jars.add(broken_jar_names[slug])
                excluded.append({"slug": slug, "reason": BASELINE_BROKEN_WORLDRUN_SLUGS[slug]})
        if drop_jars:
            g["jars"] = [j for j in g["jars"] if j.name not in drop_jars]
        g["excluded_baseline_broken"] = excluded

    all_group_names = [g["name"] for g in all_groups]

    if explicit_groups:
        selected = [g for g in all_groups if g["name"] in explicit_groups]
        missing = sorted(set(explicit_groups) - {g["name"] for g in selected})
        if missing:
            raise ValueError(f"Unknown --groups: {missing} (valid: {all_group_names})")
    elif shard is not None:
        selected = select_shard_items(all_groups, shard[0], shard[1])
    else:
        selected = all_groups

    print(f"=== TASK 07 CRITERION 5: Top-100 Fabric Mods + Forge Test Mods World Run ({args.ticks} ticks) ===", flush=True)
    for g in selected:
        print(f"  - {g['name']:18s} [{g['side']:6s}] category={g['category']} mods={len(g['primary_slugs'])} +deps={len(g['added_dep_slugs'])}", flush=True)

    results = [
        run_group(g, driver_jar, forge_test_jars, remapped_dir, args.ticks, args.max_threads, args.timeout)
        for g in selected
    ]
    out = summarize_results(results, args.ticks)

    if shard is not None:
        payload = {
            "schema_version": 1,
            "shard_index": shard[0],
            "shard_total": shard[1],
            "all_group_names": all_group_names,
            "expected_group_names": [g["name"] for g in selected],
            **out,
        }
        out_path = Path(args.out) if args.out else (SHARDS_DEFAULT_DIR / f"shard-{shard[0]}-of-{shard[1]}.json")
        out_path.parent.mkdir(parents=True, exist_ok=True)
        out_path.write_text(json.dumps(payload, indent=2, ensure_ascii=False), encoding="utf-8")
        print(f"[c5] Shard {shard[0]}/{shard[1]} written -> {out_path} (passed={out['passed']})", flush=True)
        sys.exit(0 if out["passed"] else 1)

    out_path = Path(args.out) if args.out else OUT_JSON
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(out, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"\n[c5] Summary written -> {out_path} (passed={out['passed']})", flush=True)
    sys.exit(0 if out["passed"] else 1)


if __name__ == "__main__":
    main()
