"""Task 11 Item 1 (D32) Repro, Parity & Revert Verifier.

Builds and runs the minimal D32 Fabric repro mod (testmods/fabric-d32-repro) and Forge
positive-control mod (testmods/modloading-test -> test-d32-forge-control-0.1.0.jar) across
dedicated server and client (Xvfb+Mesa), together with a vanilla world datapack and a vanilla
client resource pack, verifying:
  1. Pure Fabric baseline: Fabric recipe/advancement with Forge-only condition type, Fabric
     custom ingredient ("fabric:type"), Fabric loot table with false "fabric:load_conditions",
     and Fabric block model with Forge-only "loader" all load cleanly with 0 errors.
  2. Fabric + Artynis Engine:
     - --expect-fail (pre-fix): confirms the Fabric data/model repro FAILS on Engine before D32.
     - Post-fix (default): confirms Fabric mod side matches pure Fabric with 0 extra ERRORs,
       AND Forge mod + vanilla datapack/resourcepack Forge "conditions" / "loader" still execute!
  3. --verify-reverts (post-fix): bytecode-reverts ArtynisD32Bridge#isFabricModPack via
     KernelMethodReverter and confirms the Fabric data/model repro FAILS again.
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
from verify_bytecode import build_fabric_client_classpath
from verify_fabric_api import get_fabric_classpath
from verify_task07_c5_top100_worldrun import filter_extra_errors
from verify_task09_repros import (
    FABRIC_API_JAR,
    KERNEL_JAR,
    PATCHES_JAR,
    build_fabric_repro,
    make_reverted_kernel_jar,
)
from verify_world_run import diff_records, extract_warn_error_records

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT_ANALYSIS = CACHE / "analysis"
OUT_LOGS = CACHE / "logs" / "task11-d32"
OUT_JSON = OUT_ANALYSIS / "task11_d32_repro.json"

D32_FABRIC_DIR = ROOT / "testmods" / "fabric-d32-repro"
D32_FABRIC_JAR = D32_FABRIC_DIR / "build" / "libs" / "fabric-d32-repro-0.1.0.jar"
D32_FORGE_CONTROL_JAR = (
    ROOT / "testmods" / "modloading-test" / "build" / "libs" / "test-d32-forge-control-0.1.0.jar"
)


def ensure_d32_jars_built(low_priority: bool) -> tuple[Path, Path]:
    fabric_jar = build_fabric_repro(D32_FABRIC_DIR, D32_FABRIC_JAR, low_priority)
    env = jdk17_env()
    tw = gradlew_cmd(ROOT / "testmods")
    if not (ROOT / "testmods" / "build" / "libs" / "rotcennoc-testmod-0.1.0-unobfuscated.jar").is_file():
        run_subprocess(
            [*tw, "--no-daemon", "assemble"],
            cwd=ROOT / "testmods",
            env=env,
            check=True,
            low_priority=low_priority,
        )
    run_subprocess(
        [*tw, "-p", str(ROOT / "testmods" / "modloading-test"), "--no-daemon", "assemble"],
        cwd=ROOT / "testmods" / "modloading-test",
        env=env,
        check=True,
        low_priority=low_priority,
    )
    if not D32_FORGE_CONTROL_JAR.is_file():
        raise FileNotFoundError(f"Expected Forge D32 control jar missing: {D32_FORGE_CONTROL_JAR}")
    return fabric_jar, D32_FORGE_CONTROL_JAR


def stage_world_datapack(run_dir: Path) -> None:
    """Stages a vanilla world datapack under world/datapacks/d32_vanilla_control containing
    recipes and advancements with forge:true and forge:false conditions."""
    dp = run_dir / "world" / "datapacks" / "d32_vanilla_control"
    (dp / "data" / "minecraft" / "recipes").mkdir(parents=True, exist_ok=True)
    (dp / "data" / "minecraft" / "advancements").mkdir(parents=True, exist_ok=True)
    (dp / "pack.mcmeta").write_text(
        json.dumps({"pack": {"pack_format": 15, "description": "D32 vanilla datapack Forge condition control"}}),
        encoding="utf-8",
    )
    for flag, item_in in (("true", "minecraft:sand"), ("false", "minecraft:red_sand")):
        (dp / "data" / "minecraft" / "recipes" / f"d32_datapack_forge_{flag}.json").write_text(
            json.dumps(
                {
                    "conditions": [{"type": f"forge:{flag}"}],
                    "type": "minecraft:crafting_shapeless",
                    "ingredients": [{"item": item_in}],
                    "result": {"item": "minecraft:stone", "count": 1},
                },
                indent=2,
            ),
            encoding="utf-8",
        )
        (dp / "data" / "minecraft" / "advancements" / f"d32_datapack_forge_{flag}.json").write_text(
            json.dumps(
                {
                    "display": {
                        "icon": {"item": "minecraft:stone"},
                        "title": {"text": f"D32 Datapack Forge {flag}"},
                        "description": {"text": "Vanilla datapack positive control"},
                        "frame": "task",
                        "show_toast": False,
                        "announce_to_chat": False,
                        "hidden": True,
                    },
                    "criteria": {"impossible": {"trigger": "minecraft:impossible"}},
                    "conditions": [{"type": f"forge:{flag}"}],
                },
                indent=2,
            ),
            encoding="utf-8",
        )


def stage_vanilla_resourcepack(run_dir: Path) -> None:
    """Stages a vanilla resource pack under resourcepacks/d32_vanilla_rp overriding
    artynis_fabric_d32_repro:block/d32_rp_override_block with Forge loader forge:empty."""
    rp = run_dir / "resourcepacks" / "d32_vanilla_rp"
    models_dir = rp / "assets" / "artynis_fabric_d32_repro" / "models" / "block"
    models_dir.mkdir(parents=True, exist_ok=True)
    (rp / "pack.mcmeta").write_text(
        json.dumps({"pack": {"pack_format": 15, "description": "D32 vanilla resource pack Forge loader control"}}),
        encoding="utf-8",
    )
    (models_dir / "d32_rp_override_block.json").write_text(
        json.dumps(
            {
                "loader": "forge:empty",
                "parent": "minecraft:block/cube_all",
                "textures": {"all": "minecraft:block/cobblestone"},
            },
            indent=2,
        ),
        encoding="utf-8",
    )


def run_d32_server(
    *,
    tag: str,
    run_dir: Path,
    mod_jars: list[Path],
    with_engine: bool,
    kernel_jar_override: Path | None,
    max_threads: int,
    timeout_s: int = 180,
) -> dict:
    out_file = OUT_ANALYSIS / f"t11_d32_server_{tag}.json"
    if out_file.exists():
        out_file.unlink()
    if run_dir.exists():
        shutil.rmtree(run_dir)
    run_dir.mkdir(parents=True, exist_ok=True)

    # Pre-stage world datapack inside a separate temp dir, then let run_fabric_server recreate run_dir?
    # run_fabric_server wipes run_dir, so stage manually and invoke server directly to keep datapack intact.
    mods_dir = run_dir / "mods"
    mods_dir.mkdir(parents=True, exist_ok=True)
    shutil.copy2(FABRIC_API_JAR, mods_dir / FABRIC_API_JAR.name)
    if with_engine:
        shutil.copy2(kernel_jar_override or KERNEL_JAR, mods_dir / KERNEL_JAR.name)
        shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)
    for mj in mod_jars:
        shutil.copy2(mj, mods_dir / mj.name)

    (run_dir / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    (run_dir / "server.properties").write_text(
        "\n".join([
            "online-mode=false",
            "server-port=0",
            "level-name=world",
            "level-type=minecraft\\:normal",
            "level-seed=20261228",
            "difficulty=peaceful",
            "spawn-protection=0",
            "max-tick-time=-1",
            "enable-status=false",
            "view-distance=4",
            "simulation-distance=4",
        ]) + "\n",
        encoding="utf-8",
    )
    stage_world_datapack(run_dir)

    cp_entries, _ = get_fabric_classpath("server")
    cmd = [
        java17_exe(),
        "-Xmx2G",
        *jvm_thread_limit_args(max_threads),
        f"-Dartynis.d32.server.out={out_file}",
        "-Dartynis.d32.server.halt=true",
    ]
    if with_engine:
        cmd.extend([
            f"-Dartynis.cache.dir={CACHE}",
            f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
            f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
        ])
    cmd.extend([
        "-cp", os.pathsep.join(cp_entries),
        "net.fabricmc.loader.impl.launch.knot.KnotServer",
        "nogui",
    ])

    OUT_LOGS.mkdir(parents=True, exist_ok=True)
    log_file = OUT_LOGS / f"server_{tag}.log"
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

    record = json.loads(out_file.read_text(encoding="utf-8")) if out_file.exists() else None
    _, errors = extract_warn_error_records(lines, run_dir)
    print(
        f"[t11-d32] server/{tag:16s} exit={proc.returncode} timeout={timed_out} "
        f"elapsed={elapsed_ms}ms errors={len(errors)} fabric_ok={(record or {}).get('fabric_side_ok')}",
        flush=True,
    )
    return {
        "tag": tag,
        "exit_code": proc.returncode,
        "timed_out": timed_out,
        "elapsed_ms": elapsed_ms,
        "record": record,
        "error_count": len(errors),
        "errors": errors,
        "lines": lines,
        "log": str(log_file),
    }


def run_d32_client(
    *,
    tag: str,
    run_dir: Path,
    mod_jars: list[Path],
    with_engine: bool,
    kernel_jar_override: Path | None,
    max_threads: int,
    timeout_s: int = 180,
) -> dict:
    out_file = OUT_ANALYSIS / f"t11_d32_client_{tag}.json"
    if out_file.exists():
        out_file.unlink()
    if run_dir.exists():
        shutil.rmtree(run_dir)
    run_dir.mkdir(parents=True, exist_ok=True)

    mods_dir = run_dir / "mods"
    mods_dir.mkdir(parents=True, exist_ok=True)
    shutil.copy2(FABRIC_API_JAR, mods_dir / FABRIC_API_JAR.name)
    if with_engine:
        shutil.copy2(kernel_jar_override or KERNEL_JAR, mods_dir / KERNEL_JAR.name)
        shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)
    for mj in mod_jars:
        shutil.copy2(mj, mods_dir / mj.name)

    stage_vanilla_resourcepack(run_dir)
    (run_dir / "options.txt").write_text(
        "\n".join([
            "narrator:0",
            "tutorialStep:none",
            "soundCategory_master:0.0",
            "maxFps:10",
            'resourcePacks:["vanilla","fabric","file/d32_vanilla_rp"]',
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
        f"-Dartynis.d32.client.out={out_file}",
    ]
    if with_engine:
        cmd.extend([
            f"-Dartynis.cache.dir={CACHE}",
            f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
            f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
        ])
    cmd.extend([
        "-cp", os.pathsep.join(cp_entries),
        main_class,
        "--username", "ArtynisD32",
        "--version", "fabric-loader-0.20.1-1.20.1",
        "--gameDir", str(run_dir),
        "--assetsDir", meta["assets_dir"],
        "--assetIndex", meta["asset_index"],
        "--uuid", "00000000000030009000000000000032",
        "--accessToken", "0",
        "--userType", "legacy",
        "--versionType", "release",
        "--width", "640",
        "--height", "360",
    ])

    OUT_LOGS.mkdir(parents=True, exist_ok=True)
    log_file = OUT_LOGS / f"client_{tag}.log"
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

    record = json.loads(out_file.read_text(encoding="utf-8")) if out_file.exists() else None
    _, errors = extract_warn_error_records(lines, run_dir)
    print(
        f"[t11-d32] client/{tag:16s} exit={proc.returncode} timeout={timed_out} "
        f"elapsed={elapsed_ms}ms errors={len(errors)} model_ok={(record or {}).get('fabric_model_ok')} "
        f"quads={(record or {}).get('fabric_block_quad_count')}/rp={(record or {}).get('rp_override_quad_count')}/forge={(record or {}).get('forge_block_quad_count')}",
        flush=True,
    )
    return {
        "tag": tag,
        "exit_code": proc.returncode,
        "timed_out": timed_out,
        "elapsed_ms": elapsed_ms,
        "record": record,
        "error_count": len(errors),
        "errors": errors,
        "lines": lines,
        "log": str(log_file),
    }


def _strip_verbose(res: dict) -> dict:
    return {k: v for k, v in res.items() if k not in ("lines", "errors")}


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--expect-fail", action="store_true", help="Pre-fix mode: expect Engine to fail D32 repro")
    parser.add_argument("--verify-reverts", action="store_true", help="Post-fix mode: revert D32 fix and confirm failure")
    parser.add_argument("--skip-build", action="store_true")
    parser.add_argument("--out", default="")
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    args = parser.parse_args()

    if args.skip_build:
        fabric_jar, forge_ctrl_jar = D32_FABRIC_JAR, D32_FORGE_CONTROL_JAR
    else:
        fabric_jar, forge_ctrl_jar = ensure_d32_jars_built(args.low_priority)

    # 1. Pure Fabric baseline (server + client): MUST ALWAYS PASS
    srv_base = run_d32_server(
        tag="baseline",
        run_dir=CACHE / "t11-d32-srv-baseline",
        mod_jars=[fabric_jar],
        with_engine=False,
        kernel_jar_override=None,
        max_threads=args.max_threads,
    )
    cli_base = run_d32_client(
        tag="baseline",
        run_dir=CACHE / "t11-d32-cli-baseline",
        mod_jars=[fabric_jar],
        with_engine=False,
        kernel_jar_override=None,
        max_threads=args.max_threads,
    )
    srv_base_rec = srv_base["record"] or {}
    cli_base_rec = cli_base["record"] or {}
    base_srv_ok = (
        not srv_base["timed_out"]
        and srv_base["exit_code"] == 0
        and srv_base_rec.get("fabric_side_ok") is True
        and srv_base["error_count"] == 0
    )
    base_cli_ok = (
        not cli_base["timed_out"]
        and cli_base["exit_code"] == 0
        and cli_base_rec.get("fabric_model_ok") is True
        and cli_base_rec.get("fabric_block_quad_count") == 6
    )

    # 2. Fabric + Artynis Engine (with Forge D32 positive control mod)
    srv_eng = run_d32_server(
        tag="engine",
        run_dir=CACHE / "t11-d32-srv-engine",
        mod_jars=[fabric_jar, forge_ctrl_jar],
        with_engine=True,
        kernel_jar_override=None,
        max_threads=args.max_threads,
    )
    cli_eng = run_d32_client(
        tag="engine",
        run_dir=CACHE / "t11-d32-cli-engine",
        mod_jars=[fabric_jar, forge_ctrl_jar],
        with_engine=True,
        kernel_jar_override=None,
        max_threads=args.max_threads,
    )
    srv_eng_rec = srv_eng["record"] or {}
    cli_eng_rec = cli_eng["record"] or {}
    srv_eng_text = "\n".join(srv_eng["lines"])
    cli_eng_text = "\n".join(cli_eng["lines"])
    srv_extra_errors, _ = filter_extra_errors(diff_records(srv_base["errors"], srv_eng["errors"]))
    cli_extra_errors, _ = filter_extra_errors(diff_records(cli_base["errors"], cli_eng["errors"]))

    hit_cond_err = "Unknown condition type: artynis_fabric_d32_repro:forge_only_flag" in srv_eng_text
    hit_ing_err = "Custom ingredient cannot be used inside an array ingredient" in srv_eng_text
    hit_loot_err = "artynis_nonexistent_mod:missing_item" in srv_eng_text
    hit_loader_err = "Model loader 'artynis_fabric_d32_repro:forge_only_loader' not found" in cli_eng_text

    forge_controls_ok = (
        srv_eng_rec.get("forge_recipe_true_loaded") is True
        and srv_eng_rec.get("forge_recipe_false_loaded") is False
        and srv_eng_rec.get("forge_advancement_true_loaded") is True
        and srv_eng_rec.get("forge_advancement_false_loaded") is False
        and srv_eng_rec.get("datapack_recipe_true_loaded") is True
        and srv_eng_rec.get("datapack_recipe_false_loaded") is False
        and srv_eng_rec.get("datapack_advancement_true_loaded") is True
        and srv_eng_rec.get("datapack_advancement_false_loaded") is False
        and cli_eng_rec.get("forge_block_present") is True
        and cli_eng_rec.get("forge_block_missing") is False
        and cli_eng_rec.get("forge_block_quad_count") == 0
        and cli_eng_rec.get("rp_override_missing") is False
        and cli_eng_rec.get("rp_override_quad_count") == 0
    )

    if args.expect_fail:
        eng_srv_ok = (
            not srv_eng["timed_out"]
            and srv_eng_rec.get("fabric_conditioned_recipe_loaded") is False
            and srv_eng_rec.get("fabric_conditioned_advancement_loaded") is False
            and srv_eng_rec.get("fabric_custom_ingredient_recipe_loaded") is False
            and hit_cond_err
            and hit_ing_err
            and hit_loot_err
            and len(srv_extra_errors) >= 4
        )
        eng_cli_ok = (
            not cli_eng["timed_out"]
            and cli_eng_rec.get("fabric_block_missing") is True
            and hit_loader_err
            and len(cli_extra_errors) >= 1
        )
    else:
        eng_srv_ok = (
            not srv_eng["timed_out"]
            and srv_eng["exit_code"] == 0
            and srv_eng_rec.get("fabric_side_ok") is True
            and len(srv_extra_errors) == 0
        )
        eng_cli_ok = (
            not cli_eng["timed_out"]
            and cli_eng["exit_code"] == 0
            and cli_eng_rec.get("fabric_model_ok") is True
            and cli_eng_rec.get("fabric_block_quad_count") == cli_base_rec.get("fabric_block_quad_count")
            and cli_eng_rec.get("fabric_block_particle") == cli_base_rec.get("fabric_block_particle")
            and len(cli_extra_errors) == 0
            and forge_controls_ok
        )

    # 3. Revert check (post-fix only): strip ArtynisD32Bridge#isFabricModPack -> must fail again
    revert_res: dict | None = None
    revert_ok = True
    if args.verify_reverts and not args.expect_fail:
        reverted_kernel = make_reverted_kernel_jar(
            "d32",
            ["io/github/lijiahua1024/rotcennoc/kernel/bridge/ArtynisD32Bridge#isFabricModPack"],
        )
        srv_rev = run_d32_server(
            tag="reverted",
            run_dir=CACHE / "t11-d32-srv-reverted",
            mod_jars=[fabric_jar, forge_ctrl_jar],
            with_engine=True,
            kernel_jar_override=reverted_kernel,
            max_threads=args.max_threads,
        )
        cli_rev = run_d32_client(
            tag="reverted",
            run_dir=CACHE / "t11-d32-cli-reverted",
            mod_jars=[fabric_jar, forge_ctrl_jar],
            with_engine=True,
            kernel_jar_override=reverted_kernel,
            max_threads=args.max_threads,
        )
        srv_rev_rec = srv_rev["record"] or {}
        cli_rev_rec = cli_rev["record"] or {}
        srv_rev_text = "\n".join(srv_rev["lines"])
        cli_rev_text = "\n".join(cli_rev["lines"])
        rev_srv_failed = (
            not srv_rev["timed_out"]
            and srv_rev_rec.get("fabric_conditioned_recipe_loaded") is False
            and srv_rev_rec.get("fabric_conditioned_advancement_loaded") is False
            and "Unknown condition type: artynis_fabric_d32_repro:forge_only_flag" in srv_rev_text
        )
        rev_cli_failed = (
            not cli_rev["timed_out"]
            and cli_rev_rec.get("fabric_block_missing") is True
            and "Model loader 'artynis_fabric_d32_repro:forge_only_loader' not found" in cli_rev_text
        )
        revert_ok = rev_srv_failed and rev_cli_failed
        revert_res = {
            "passed": revert_ok,
            "server_failed_as_expected": rev_srv_failed,
            "client_failed_as_expected": rev_cli_failed,
            "server": _strip_verbose(srv_rev),
            "client": _strip_verbose(cli_rev),
        }

    passed = base_srv_ok and base_cli_ok and eng_srv_ok and eng_cli_ok and revert_ok and (
        True if args.expect_fail else forge_controls_ok
    )

    if not passed:
        print(
            f"[FAIL] D32 check failed: base_srv={base_srv_ok} base_cli={base_cli_ok} "
            f"eng_srv={eng_srv_ok} eng_cli={eng_cli_ok} forge_controls={forge_controls_ok} revert={revert_ok}",
            flush=True,
        )
        for label, errs in (("srv_extra_errors", srv_extra_errors), ("cli_extra_errors", cli_extra_errors)):
            if errs:
                print(f"  {label} ({len(errs)}):", flush=True)
                for e in errs[:15]:
                    print(f"    - {e['normalized']}", flush=True)
        if not base_srv_ok:
            for ln in srv_base["lines"][-40:]:
                print("  [SRV_BASE] " + ln, flush=True)
        if not base_cli_ok:
            for ln in cli_base["lines"][-40:]:
                print("  [CLI_BASE] " + ln, flush=True)
        if not eng_srv_ok:
            for ln in srv_eng["lines"][-40:]:
                print("  [SRV_ENG]  " + ln, flush=True)
        if not eng_cli_ok:
            for ln in cli_eng["lines"][-40:]:
                print("  [CLI_ENG]  " + ln, flush=True)

    payload = {
        "passed": passed,
        "expect_fail": args.expect_fail,
        "verify_reverts": args.verify_reverts,
        "checks": {
            "baseline_server_ok": base_srv_ok,
            "baseline_client_ok": base_cli_ok,
            "engine_server_ok": eng_srv_ok,
            "engine_client_ok": eng_cli_ok,
            "forge_and_vanilla_controls_ok": forge_controls_ok,
            "revert_ok": revert_ok,
            "hit_cond_err": hit_cond_err,
            "hit_ing_err": hit_ing_err,
            "hit_loot_err": hit_loot_err,
            "hit_loader_err": hit_loader_err,
        },
        "server_extra_errors": srv_extra_errors,
        "client_extra_errors": cli_extra_errors,
        "baseline": {"server": _strip_verbose(srv_base), "client": _strip_verbose(cli_base)},
        "engine": {"server": _strip_verbose(srv_eng), "client": _strip_verbose(cli_eng)},
        "revert": revert_res,
    }
    out_path = Path(args.out) if args.out else OUT_JSON
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(payload, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"[t11-d32] Summary written -> {out_path} (passed={passed})", flush=True)
    sys.exit(0 if passed else 1)


if __name__ == "__main__":
    main()
