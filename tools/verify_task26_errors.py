"""Task 26 (direction: errors) real-Forge vs Artynis in-game error-propagation verifier.

Verifies on live Minecraft 1.20.1 client (Xvfb + Mesa software renderer):
  1. Real Forge 47.4.32 ground truth: ModelDataManager#getAt(BlockPos/ChunkPos), ItemBlockRenderTypes#getRenderLayers,
     ModelBlockRenderer#tesselateBlock / tesselateWithAO, and ItemRenderer#render all propagate exceptions uncaught
     instead of returning fake defaults or falling back to 3-arg vanilla quads.
  2. Artynis Fabric 1.20.1 + Forge mod (ForgeT26ErrorsReproMod + FabricT26ErrorsReproClientMod):
     ArtynisFrapiBridge / FrapiClientModelHelper / FrapiEmitterImpl propagate the exact unwrapped exceptions
     across all 7 Task 24 sites (getCachedModelData, refreshModelDataOnMainThread, getSingleForgeRenderLayerOrNull,
     emitBlockQuads, emitItemQuads item render types, emitItemQuads render passes, emitQuadList hasAmbientOcclusion),
     while disarmed happy-path FRAPI emission continues to work cleanly.
"""

from __future__ import annotations

import argparse
import json
import shutil
import sys
from pathlib import Path

from env_utils import (
    default_low_priority,
    default_max_threads,
    gradlew_cmd,
    jdk17_env,
    run_subprocess,
)
from verify_fabric_api import CACHE, ROOT
from verify_task07_c1_c2_c4 import launch_real_forge_client
from verify_task09_repros import build_fabric_repro
from verify_task24_repros import _read_json, _unlink_if_exists, _world_ok, check_nofrapi, launch_game

OUT_ANALYSIS = CACHE / "analysis" / "task26-errors"
OUT_LOGS = CACHE / "logs" / "task26-errors"

MODLOAD_DIR = ROOT / "testmods" / "modloading-test"
WORLD_DRIVER_JAR = MODLOAD_DIR / "build" / "libs" / "forge-world-enter-driver-0.1.0.jar"
FORGE_B3_JAR = MODLOAD_DIR / "build" / "libs" / "forge-b3-model-repro-0.1.0.jar"
FORGE_T26_ERRORS_JAR = MODLOAD_DIR / "build" / "libs" / "forge-t26-errors-repro-0.1.0.jar"

FABRIC_T26_ERRORS_DIR = ROOT / "testmods" / "fabric-t26-errors-repro"
FABRIC_T26_ERRORS_JAR = FABRIC_T26_ERRORS_DIR / "build" / "libs" / "fabric-t26-errors-repro-0.1.0.jar"

EXPECTED_PROBES = [
    "e1_get_cached_model_data",
    "e1_refresh_model_data",
    "e1_single_render_layer",
    "e2_emit_block_quads",
    "e2_emit_item_render_types",
    "e2_emit_item_passes",
    "e2_emit_quad_ao",
]


def ensure_t26_errors_testmods_built(low_priority: bool) -> None:
    env = jdk17_env()
    tw = gradlew_cmd(ROOT / "testmods")
    root_dev_jar = ROOT / "testmods" / "build" / "libs" / "rotcennoc-testmod-0.1.0-unobfuscated.jar"
    if not root_dev_jar.is_file():
        run_subprocess([*tw, "--no-daemon", "jar"], cwd=ROOT / "testmods", env=env, check=True, low_priority=low_priority)
    run_subprocess(
        [*tw, "-p", str(MODLOAD_DIR), "--no-daemon", "assemble"],
        cwd=MODLOAD_DIR,
        env=env,
        check=True,
        low_priority=low_priority,
    )
    for jar in (WORLD_DRIVER_JAR, FORGE_B3_JAR, FORGE_T26_ERRORS_JAR):
        if not jar.is_file():
            raise FileNotFoundError(f"Missing built Forge testmod jar: {jar}")
    build_fabric_repro(FABRIC_T26_ERRORS_DIR, FABRIC_T26_ERRORS_JAR, low_priority)


def run_real_forge_ground_truth(max_threads: int) -> dict:
    OUT_ANALYSIS.mkdir(parents=True, exist_ok=True)
    OUT_LOGS.mkdir(parents=True, exist_ok=True)
    forge_out = OUT_ANALYSIS / "t26_errors_real_forge.json"
    drv_out = OUT_ANALYSIS / "t26_errors_real_forge_driver.json"
    _unlink_if_exists(forge_out, drv_out)

    run_dir = CACHE / "t26-errors-runs" / "real_forge"
    rc, to, ms, lines, log_f = launch_real_forge_client(
        "t26_errors_real_forge",
        run_dir,
        [FORGE_T26_ERRORS_JAR, WORLD_DRIVER_JAR],
        [
            f"-Dartynis.t26errors.realForgeOut={forge_out}",
            f"-Dartynis.forgeworld.out={drv_out}",
            "-Dartynis.forgeworld.ticks=40",
        ],
        max_threads=max_threads,
    )
    shutil.rmtree(run_dir, ignore_errors=True)
    dst_log = OUT_LOGS / "t26_errors_real_forge.log"
    if log_f.is_file():
        shutil.copy2(log_f, dst_log)

    rec = _read_json(forge_out)
    drv = _read_json(drv_out)
    probes = (rec or {}).get("probes") or {}
    ok = (
        (not to)
        and rc == 0
        and _world_ok(drv, "client")
        and bool(rec and rec.get("passed") is True)
        and all(bool(probes.get(k, {}).get("threw") is True) for k in EXPECTED_PROBES)
    )
    if not ok:
        print(f"[FAIL] T26 Real Forge ground-truth run failed: rc={rc} to={to} rec={rec}", flush=True)
        for ln in lines[-40:]:
            print("  [T26-FORGE] " + ln, flush=True)
    return {
        "passed": ok,
        "exit": rc,
        "elapsed_ms": ms,
        "record": rec,
        "driver": drv,
        "log": str(dst_log),
    }


def run_artynis_error_probes(max_threads: int) -> dict:
    OUT_ANALYSIS.mkdir(parents=True, exist_ok=True)
    OUT_LOGS.mkdir(parents=True, exist_ok=True)
    ar_out = OUT_ANALYSIS / "t26_errors_artynis.json"
    drv_out = OUT_ANALYSIS / "t26_errors_artynis_driver.json"
    _unlink_if_exists(ar_out, drv_out)

    rc, to, ms, lines, _crashes, log_f = launch_game(
        tag="t26_errors_artynis",
        side="client",
        mod_jars=[FORGE_T26_ERRORS_JAR, FABRIC_T26_ERRORS_JAR, WORLD_DRIVER_JAR],
        with_engine=True,
        fresh_remapped=True,
        extra_jvm_args=[
            f"-Dartynis.t26errors.out={ar_out}",
            f"-Dartynis.forgeworld.out={drv_out}",
            "-Dartynis.forgeworld.ticks=45",
        ],
        max_threads=max_threads,
    )
    dst_log = OUT_LOGS / "t26_errors_artynis.log"
    if log_f.is_file():
        shutil.copy2(log_f, dst_log)

    rec = _read_json(ar_out)
    drv = _read_json(drv_out)
    probes = (rec or {}).get("probes") or {}
    world_ok = _world_ok(drv, "client")
    ok = (
        (not to)
        and rc == 0
        and world_ok
        and bool(rec and rec.get("passed") is True)
        and all(bool(probes.get(k, {}).get("passed") is True) for k in EXPECTED_PROBES)
    )
    if not ok:
        print(f"[FAIL] T26 Artynis error-exposure probe failed: rc={rc} world_ok={world_ok} rec={rec}", flush=True)
        for ln in lines[-50:]:
            print("  [T26-ARTYNIS] " + ln, flush=True)
    return {
        "passed": ok,
        "exit": rc,
        "elapsed_ms": ms,
        "world_entered": world_ok,
        "record": rec,
        "driver": drv,
        "log": str(dst_log),
    }


def compare_parity_with_forge(forge_res: dict, artynis_res: dict) -> dict:
    f_probes = ((forge_res.get("record") or {}).get("probes")) or {}
    a_probes = ((artynis_res.get("record") or {}).get("probes")) or {}
    per_probe: dict[str, dict] = {}
    all_match = True
    for k in EXPECTED_PROBES:
        fp = f_probes.get(k) or {}
        ap = a_probes.get(k) or {}
        matched = (
            fp.get("threw") is True
            and ap.get("threw") is True
            and ap.get("unwrapped") is True
            and ap.get("passed") is True
            and fp.get("exception_class") == ap.get("exception_class")
        )
        if not matched:
            all_match = False
        per_probe[k] = {
            "matched_real_forge": matched,
            "real_forge": fp,
            "artynis": ap,
        }
    return {
        "passed": all_match,
        "probes": per_probe,
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", default="")
    parser.add_argument("--include-nofrapi", action="store_true")
    parser.add_argument("--skip-build", action="store_true")
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    args = parser.parse_args()

    if not args.skip_build:
        ensure_t26_errors_testmods_built(args.low_priority)

    forge_res = run_real_forge_ground_truth(args.max_threads)
    artynis_res = run_artynis_error_probes(args.max_threads)
    parity = compare_parity_with_forge(forge_res, artynis_res)

    nofrapi_res = None
    nofrapi_ok = True
    if args.include_nofrapi:
        nofrapi_res = check_nofrapi(max_threads=args.max_threads)
        nofrapi_ok = bool(nofrapi_res.get("passed") is True)

    overall = bool(forge_res["passed"] and artynis_res["passed"] and parity["passed"] and nofrapi_ok)
    summary = {
        "passed": overall,
        "real_forge_ground_truth": forge_res,
        "artynis_probes": artynis_res,
        "parity": parity,
        "nofrapi_regression": nofrapi_res,
    }

    out_path = Path(args.out) if args.out else (OUT_ANALYSIS / "task26_errors.json")
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(summary, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

    print("\n================ TASK 26 ERRORS SUMMARY ================")
    print(f"  real_forge_ground_truth : passed={forge_res['passed']}")
    print(f"  artynis_probes          : passed={artynis_res['passed']}")
    print(f"  parity_with_real_forge  : passed={parity['passed']}")
    for k, v in parity["probes"].items():
        print(f"    - {k:28s}: matched={v['matched_real_forge']} (artynis_threw={v['artynis'].get('threw')})")
    if nofrapi_res is not None:
        print(f"  nofrapi_regression      : passed={nofrapi_ok}")
    print(f"  Written -> {out_path}", flush=True)
    sys.exit(0 if overall else 1)


if __name__ == "__main__":
    main()
