"""Task 20 verifier: remaining 8 client render conflict methods.

Follows the Task 13/11 strict two-commit workflow per batch:
  --phase tests:
    1. Clean Real Forge client baseline succeeds for the selected scenario(s).
    2. Every Forge single-hunk revert in the group is caught by client-patch-reverts.
    3. testmods/fabric-render-test passes on Pure Fabric.
    4. Stripping each targeted Fabric probe injection makes it fail.
  --phase impl:
    1. Fabric+Artynis matches the Real Forge scenario trace through CompareMain.
    2. testmods/fabric-render-test on Fabric+Artynis exactly matches Pure Fabric with 0 extra ERRORs.
"""

from __future__ import annotations

import argparse
import json
import os
import shutil
import subprocess
import sys
from pathlib import Path

from dump_real_forge_classes import find_jar
from env_utils import (
    default_low_priority,
    default_max_threads,
    gradlew_cmd,
    java17_exe,
    javac17_exe,
    jdk17_env,
    jvm_thread_limit_args,
    run_subprocess,
)
from verify_bytecode import build_fabric_client_classpath
from verify_task07_c1_c2_c4 import HARNESS_JAR, TESTMOD_JAR, launch_fabric_client, run_proc, write_client_options
from verify_task07_c5_top100_worldrun import filter_extra_errors
from verify_task09_repros import FABRIC_API_JAR, KERNEL_JAR, PATCHES_JAR, build_fabric_repro
from verify_world_run import diff_records, extract_warn_error_records

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT_ANALYSIS = CACHE / "analysis"
OUT_LOGS = CACHE / "logs" / "task20-render"

CLIENT_RULES_JSON = ROOT / "verifier" / "client-rules.json"
CLIENT_MUTATIONS_JSON = ROOT / "verifier" / "client-mutations.json"
VERIFIER_JAR = ROOT / "verifier" / "build" / "libs" / "artynis-rotcennoc-verifier-0.1.0.jar"
FABRIC_RENDER_DIR = ROOT / "testmods" / "fabric-render-test"
FABRIC_RENDER_JAR = FABRIC_RENDER_DIR / "build" / "libs" / "fabric-render-test-0.1.0.jar"
STRIPPER_BUILD = CACHE / "tools-build" / "fabric-mixin-stripper"
SEED = "20261226"

os.environ.setdefault("ALSOFT_DRIVERS", "null")

GROUPS: dict[str, dict] = {
    "c20_use_item": {
        "name": "Minecraft#startUseItem (m_91277_) Forge hooks and Fabric UseEntityCallback locals parity",
        "scenarios": ["c17_start_use_item"],
        "mutation_ids": [
            "CP74_c17_onClickInput",
            "CP75_c17_entity_shouldSwingHand",
            "CP76_c17_block_shouldSwingHand",
            "CP77_c17_onEmptyClick",
        ],
        "fabric_strips": [
            {
                "id": "c20_use_item_entity_locals",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/render/mixin/StartUseItemProbeMixin|artynis$probeUseEntity",
                ],
            },
        ],
    },
    "c20_game_render": {
        "name": "GameRenderer#render (m_109093_) GUI far plane / drawScreen hooks and Fabric ScreenEvents locals parity",
        "scenarios": ["c18_game_renderer_render"],
        "mutation_ids": [
            "CP78_c18_gui_far_plane_ortho",
            "CP79_c18_gui_far_plane_translate",
            "CP80_c18_draw_screen_hook",
        ],
        "fabric_strips": [
            {
                "id": "c20_game_render_before",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/render/mixin/GameRendererProbeMixin|artynis$probeBeforeRenderScreen",
                ],
            },
            {
                "id": "c20_game_render_after",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/render/mixin/GameRendererProbeMixin|artynis$probeAfterRenderScreen",
                ],
            },
        ],
    },
    "c20_shader": {
        "name": "ShaderInstance.<init>, getOrCreate (m_173340_), ShaderInstance$1#applyImport (m_142138_)",
        "scenarios": ["c19_shader_instance"],
        "mutation_ids": [
            "CP81_c19_shader_string_ctor",
            "CP82_c19_shader_get_or_create",
            "CP83_c19_shader_apply_import",
        ],
        "fabric_strips": [
            {
                "id": "c20_shader_ctor_arg",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/render/mixin/ShaderInstanceProbeMixin|artynis$probeCtorArg",
                ],
            },
            {
                "id": "c20_shader_stage_var",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/render/mixin/ShaderInstanceProbeMixin|artynis$probeStageVar",
                ],
            },
            {
                "id": "c20_shader_import_var",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/render/mixin/ShaderImportProbeMixin|artynis$probeImportVar",
                ],
            },
        ],
    },
    "c20_level_render": {
        "name": "LevelRenderer#renderLevel (m_109599_) Forge stages/hooks and Fabric WorldRenderEvents parity",
        "scenarios": ["c20_level_render"],
        "mutation_ids": [
            "CP84_c20_fog_sky_before_sky",
            "CP85_c20_stage_after_sky",
            "CP86_c20_set_blur_mipmap",
            "CP87_c20_restore_blur_mipmap",
            "CP88_c20_render_local_player_detached_camera",
            "CP89_c20_entity_custom_outline",
            "CP90_c20_stage_after_entities",
            "CP91_c20_chunk_be_frustum_cull",
            "CP92_c20_chunk_be_custom_outline",
            "CP93_c20_global_be_frustum_cull",
            "CP94_c20_global_be_custom_outline",
            "CP95_c20_stage_after_block_entities",
            "CP96_c20_destroy_progress_model_data",
            "CP97_c20_draw_highlight_block",
            "CP98_c20_draw_highlight_entity",
            "CP99_c20_particles_frustum_fancy",
            "CP100_c20_particles_frustum_fabulous",
            "CP101_c20_stage_after_particles_fancy",
            "CP102_c20_stage_after_particles_fabulous",
            "CP103_c20_stage_after_weather_fancy",
            "CP104_c20_stage_after_weather_fabulous",
        ],
        "fabric_strips": [
            {
                "id": "c20_level_blockentities_anchor",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/render/mixin/LevelRendererProbeMixin|artynis$probeBlockEntitiesAnchor",
                ],
            },
            {
                "id": "c20_level_particle_anchor",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/render/mixin/LevelRendererProbeMixin|artynis$probeParticleRenderAnchor",
                ],
            },
            {
                "id": "c20_level_chunkdebug_anchor",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/render/mixin/LevelRendererProbeMixin|artynis$probeChunkDebugAnchor",
                ],
            },
        ],
    },
    "c20_liquid": {
        "name": "LiquidBlockRenderer#tesselate (m_234369_) Forge FluidType hooks and Fabric FluidRenderHandler parity",
        "scenarios": ["c21_liquid_renderer"],
        "mutation_ids": [
            "CP105_c21_liquid_get_fluid_sprites",
            "CP106_c21_liquid_get_tint_color",
            "CP107_c21_liquid_tint_alpha",
            "CP108_c21_liquid_should_display_overlay",
        ],
        "fabric_strips": [
            {
                "id": "c20_liquid_sprites_anchor",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/render/mixin/LiquidBlockRendererProbeMixin|artynis$probeSpritesAnchor",
                ],
            },
            {
                "id": "c20_liquid_tint_anchor",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/render/mixin/LiquidBlockRendererProbeMixin|artynis$probeTintAnchor",
                ],
            },
        ],
    },
    "c20_rebuild": {
        "name": "ChunkRenderDispatcher$RenderChunk$RebuildTask#compile (m_234467_) Forge ModelData/RenderTypes and Indigo parity",
        "scenarios": ["c22_rebuild_task"],
        "mutation_ids": [
            "CP109_c22_rebuild_model_data",
            "CP110_c22_rebuild_get_render_types",
            "CP111_c22_rebuild_render_batched_9arg",
        ],
        "fabric_strips": [
            {
                "id": "c20_rebuild_between_closed_locals",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/render/mixin/RebuildTaskProbeMixin|artynis$probeBetweenClosedLocals",
                ],
            },
            {
                "id": "c20_rebuild_clear_cache",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/render/mixin/RebuildTaskProbeMixin|artynis$probeClearCache",
                ],
            },
        ],
    },
}


def build_all_artifacts(low_priority: bool) -> str:
    env = jdk17_env()
    rw = gradlew_cmd(ROOT)
    tw = gradlew_cmd(ROOT / "testmods")

    run_subprocess(
        [*rw, "--no-daemon", ":kernel:build", ":patches:build", ":verifier:jar"],
        cwd=ROOT,
        env=env,
        check=True,
        low_priority=low_priority,
    )
    run_subprocess(
        [*tw, "--no-daemon", "assemble"],
        cwd=ROOT / "testmods",
        env=env,
        check=True,
        low_priority=low_priority,
    )
    run_subprocess(
        [*tw, "-p", str(ROOT / "verifier" / "harness"), "--no-daemon", "assemble"],
        cwd=ROOT / "verifier" / "harness",
        env=env,
        check=True,
        low_priority=low_priority,
    )
    build_fabric_repro(FABRIC_RENDER_DIR, FABRIC_RENDER_JAR, low_priority)

    STRIPPER_BUILD.mkdir(parents=True, exist_ok=True)
    forge_libs = CACHE / "forge-client" / "libraries"
    asm_jar = find_jar(forge_libs, "asm-9.*.jar")
    asm_tree_jar = find_jar(forge_libs, "asm-tree-9.*.jar")
    stripper_cp = os.pathsep.join([str(asm_jar), str(asm_tree_jar)])
    run_subprocess(
        [
            javac17_exe(), "-encoding", "UTF-8", "-cp", stripper_cp,
            "-d", str(STRIPPER_BUILD),
            str(ROOT / "tools" / "java" / "FabricMixinStripper.java"),
        ],
        check=True,
    )
    return stripper_cp + os.pathsep + str(STRIPPER_BUILD)


def strip_render_mod(stripper_cp: str, strip_id: str, specs: list[str]) -> Path:
    dst = CACHE / "t20-stripped-render-test" / f"fabric-render-test-stripped-{strip_id}.jar"
    if dst.exists():
        dst.unlink()
    run_subprocess(
        [java17_exe(), "-cp", stripper_cp, "FabricMixinStripper", str(FABRIC_RENDER_JAR), str(dst), *specs],
        check=True,
    )
    return dst


def run_fabric_render_client(
    *,
    tag: str,
    run_dir: Path,
    groups_csv: str,
    with_engine: bool,
    render_mod_override: Path | None,
    max_threads: int,
    timeout_s: int = 240,
) -> dict:
    out_file = OUT_ANALYSIS / f"t20_render_fabric_{tag}.json"
    if out_file.exists():
        out_file.unlink()
    if run_dir.exists():
        shutil.rmtree(run_dir)
    run_dir.mkdir(parents=True, exist_ok=True)

    mods_dir = run_dir / "mods"
    mods_dir.mkdir(exist_ok=True)
    shutil.copy2(FABRIC_API_JAR, mods_dir / FABRIC_API_JAR.name)
    if with_engine:
        shutil.copy2(KERNEL_JAR, mods_dir / KERNEL_JAR.name)
        shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)
        shutil.copy2(TESTMOD_JAR, mods_dir / TESTMOD_JAR.name)
    mod_jar = render_mod_override or FABRIC_RENDER_JAR
    shutil.copy2(mod_jar, mods_dir / FABRIC_RENDER_JAR.name)
    write_client_options(run_dir, 0.5)

    display = os.environ.get("DISPLAY", "")
    cp_entries, main_class, meta = build_fabric_client_classpath()
    cmd = [
        java17_exe(),
        "-Xmx3G",
        *jvm_thread_limit_args(max_threads),
        f"-Djava.awt.headless={'true' if not display else 'false'}",
        f"-Djava.library.path={meta['natives_dir']}",
        "-DFabricMcEmu= net.minecraft.client.main.Main ",
        f"-Dartynis.render.out={out_file}",
        f"-Dartynis.render.groups={groups_csv}",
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
        "--username", "ArtynisT20",
        "--version", "fabric-loader-0.20.1-1.20.1",
        "--gameDir", str(run_dir),
        "--assetsDir", meta["assets_dir"],
        "--assetIndex", meta["asset_index"],
        "--uuid", "00000000000030009000000000002020",
        "--accessToken", "0",
        "--userType", "legacy",
        "--versionType", "release",
        "--width", "640",
        "--height", "360",
    ])

    OUT_LOGS.mkdir(parents=True, exist_ok=True)
    log_file = OUT_LOGS / f"fabric_client_{tag}.log"
    rc, timed_out, elapsed_ms, lines = run_proc(
        f"t20-{tag}", cmd, run_dir, log_file, timeout_s, stop_on_done=False
    )
    record = json.loads(out_file.read_text(encoding="utf-8")) if out_file.exists() else None
    _, errors = extract_warn_error_records(lines, run_dir)
    print(
        f"[t20-render] fabric-client/{tag:28s} exit={rc} timeout={timed_out} "
        f"elapsed={elapsed_ms}ms errors={len(errors)} has_rec={record is not None}",
        flush=True,
    )
    return {
        "tag": tag,
        "exit_code": rc,
        "timed_out": timed_out,
        "elapsed_ms": elapsed_ms,
        "record": record,
        "error_count": len(errors),
        "errors": errors,
        "log": str(log_file),
    }


def run_compare_subset(scenarios: list[str], forge_dir: Path, actual_dir: Path, report_out: Path) -> tuple[int, list[dict]]:
    scen_file = CACHE / "t20-render-scenarios-subset.txt"
    scen_file.write_text("\n".join(scenarios) + "\n", encoding="utf-8")
    subset_forge_dir = CACHE / "t20-render-forge-baseline-subset"
    if subset_forge_dir.exists():
        shutil.rmtree(subset_forge_dir)
    subset_forge_dir.mkdir(parents=True, exist_ok=True)
    subset_actual_dir = CACHE / "t20-render-actual-subset"
    if subset_actual_dir.exists():
        shutil.rmtree(subset_actual_dir)
    subset_actual_dir.mkdir(parents=True, exist_ok=True)
    for s in scenarios:
        src = forge_dir / f"{s}.jsonl"
        if src.is_file():
            shutil.copy2(src, subset_forge_dir / f"{s}.jsonl")
        src_act = actual_dir / f"{s}.jsonl"
        if src_act.is_file():
            shutil.copy2(src_act, subset_actual_dir / f"{s}.jsonl")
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
            str(scen_file), str(subset_forge_dir), str(subset_actual_dir), str(CLIENT_RULES_JSON), str(report_out),
        ],
        cwd=ROOT,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
    )
    print(proc.stdout.decode("utf-8", errors="replace"), flush=True)
    verdicts = json.loads(report_out.read_text(encoding="utf-8")) if report_out.exists() else []
    return proc.returncode, verdicts


def verify_trace_completed(trace_file: Path) -> tuple[bool, str]:
    if not trace_file.is_file():
        return False, f"missing trace {trace_file}"
    lines = [ln for ln in trace_file.read_text(encoding="utf-8").splitlines() if ln.strip()]
    if len(lines) < 2:
        return False, f"incomplete trace ({len(lines)} lines): {trace_file}"
    footer = json.loads(lines[-1])
    if footer.get("end") is not True:
        return False, f"trace missing end footer: {trace_file}"
    status = footer.get("status")
    if status != "COMPLETED":
        return False, f"trace status={status} error={footer.get('error')}: {trace_file}"
    entries = footer.get("entries", 0)
    return True, f"ok ({entries} entries)"


def run_client_forge_baseline(baseline_dir: Path, low_priority: bool) -> None:
    env = jdk17_env()
    rw = gradlew_cmd(ROOT)
    run_subprocess([*rw, "--no-daemon", ":verifier:verifierRun", "-PverifierArgs=client-setup"], cwd=ROOT, env=env, check=True, low_priority=low_priority)
    if baseline_dir.exists():
        shutil.rmtree(baseline_dir)
    run_subprocess(
        [
            *rw, "--no-daemon", ":verifier:verifierRun",
            f"-PverifierArgs=client-baseline --out {baseline_dir}",
        ],
        cwd=ROOT,
        env=env,
        check=True,
        low_priority=low_priority,
    )


def run_forge_reverts_subset(
    mutation_ids: list[str],
    baseline_dir: Path,
    report_out: Path,
    low_priority: bool,
) -> tuple[bool, dict]:
    all_specs = json.loads(CLIENT_MUTATIONS_JSON.read_text(encoding="utf-8"))
    by_id = {s["id"]: s for s in all_specs}
    missing = [mid for mid in mutation_ids if mid not in by_id]
    if missing:
        raise ValueError(f"Mutation IDs missing from verifier/client-mutations.json: {missing}")
    subset = [by_id[mid] for mid in mutation_ids]
    subset_file = CACHE / "t20-render-mutations-subset.json"
    subset_file.parent.mkdir(parents=True, exist_ok=True)
    subset_file.write_text(json.dumps(subset, indent=2), encoding="utf-8")

    env = jdk17_env()
    rw = gradlew_cmd(ROOT)
    proc = run_subprocess(
        [
            *rw, "--no-daemon", ":verifier:verifierRun",
            f"-PverifierArgs=client-fast-catalog client-patch-reverts --catalog {subset_file} --mode restart --baseline-dir {baseline_dir} --out {report_out}",
        ],
        cwd=ROOT,
        env=env,
        check=False,
        low_priority=low_priority,
    )
    rep = json.loads(report_out.read_text(encoding="utf-8")) if report_out.exists() else {}
    return proc.returncode == 0 and rep.get("passed") is True, rep


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--group", required=True, help="Group key, comma-separated list, or all")
    parser.add_argument("--phase", required=True, choices=["tests", "impl"])
    parser.add_argument("--out", default="")
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    args = parser.parse_args()

    selected_keys = list(GROUPS.keys()) if args.group == "all" else [g.strip() for g in args.group.split(",") if g.strip()]
    for k in selected_keys:
        if k not in GROUPS:
            raise SystemExit(f"Unknown group: {k}")

    stripper_cp = build_all_artifacts(args.low_priority)

    scenarios: list[str] = []
    mutation_ids: list[str] = []
    fabric_strips: list[dict] = []
    for k in selected_keys:
        for s in GROUPS[k]["scenarios"]:
            if s not in scenarios:
                scenarios.append(s)
        for m in GROUPS[k]["mutation_ids"]:
            if m not in mutation_ids:
                mutation_ids.append(m)
        fabric_strips.extend(GROUPS[k]["fabric_strips"])

    groups_csv = ",".join(selected_keys)
    slug = "_".join(selected_keys)

    baseline_dir = CACHE / f"t20-render-client-forge-baseline-{slug}"
    run_client_forge_baseline(baseline_dir, args.low_priority)
    src_assets = ROOT / "verifier" / ".cache" / "mc-assets"
    dst_assets = CACHE / "mc-assets"
    if src_assets.is_dir():
        shutil.copytree(src_assets, dst_assets, dirs_exist_ok=True)

    baseline_checks = {}
    baseline_ok = True
    for s in scenarios:
        ok_s, msg_s = verify_trace_completed(baseline_dir / f"{s}.jsonl")
        baseline_checks[s] = {"ok": ok_s, "detail": msg_s}
        if not ok_s:
            baseline_ok = False

    pure_fab = run_fabric_render_client(
        tag=f"pure_{slug}",
        run_dir=CACHE / f"t20-render-fabric-pure-{slug}",
        groups_csv=groups_csv,
        with_engine=False,
        render_mod_override=None,
        max_threads=args.max_threads,
    )
    pure_rec = pure_fab["record"] or {}
    pure_fab_ok = (
        not pure_fab["timed_out"]
        and pure_fab["exit_code"] == 0
        and all(isinstance(pure_rec.get(k), dict) and pure_rec[k].get("ok") is True for k in selected_keys)
    )

    result: dict = {
        "group": args.group,
        "phase": args.phase,
        "scenarios": scenarios,
        "baseline_ok": baseline_ok,
        "baseline_checks": baseline_checks,
        "pure_fabric_ok": pure_fab_ok,
        "pure_fabric_error_count": pure_fab["error_count"],
        "pure_fabric_record": pure_rec,
    }

    if args.phase == "tests":
        reverts_ok = True
        reverts_report: dict = {}
        if mutation_ids:
            reverts_ok, reverts_report = run_forge_reverts_subset(
                mutation_ids,
                baseline_dir,
                OUT_ANALYSIS / f"t20_render_reverts_{slug}.json",
                args.low_priority,
            )
        result["forge_reverts_ok"] = reverts_ok
        result["forge_reverts_total"] = len(mutation_ids)
        result["forge_reverts_caught"] = reverts_report.get("caughtCount", 0)
        result["forge_reverts_expected_catchable"] = reverts_report.get("expectedCatchableCount", 0)
        result["forge_reverts_details"] = reverts_report.get("results", [])

        strip_results = []
        strips_all_caught = True
        for st in fabric_strips:
            sid = st["id"]
            stripped_jar = strip_render_mod(stripper_cp, sid, st["specs"])
            sres = run_fabric_render_client(
                tag=f"strip_{sid}",
                run_dir=CACHE / f"t20-render-strip-{sid}",
                groups_csv=groups_csv,
                with_engine=False,
                render_mod_override=stripped_jar,
                max_threads=args.max_threads,
            )
            srec = sres["record"]
            log_text = Path(sres["log"]).read_text(encoding="utf-8", errors="replace") if Path(sres["log"]).is_file() else ""
            invalid_reason = ""
            for bad_marker in (
                "SHA-256 digest error",
                "java.lang.SecurityException",
                "Error parsing or using Mixin config",
                "InvalidMixinException",
            ):
                if bad_marker in log_text:
                    invalid_reason = f"invalid strip boot failure ({bad_marker})"
                    break

            if invalid_reason:
                failed_as_expected = False
                failure_kind = invalid_reason
            elif srec is not None and srec != pure_rec:
                failed_as_expected = True
                failure_kind = "record_mismatch"
            elif sres["exit_code"] != 0 and not sres["timed_out"]:
                failed_as_expected = True
                failure_kind = "runtime_failure"
            elif srec is None and not sres["timed_out"]:
                failed_as_expected = True
                failure_kind = "no_record_aborted"
            elif sres["timed_out"]:
                failed_as_expected = False
                failure_kind = "timeout"
            else:
                failed_as_expected = False
                failure_kind = "strip_not_caught"

            if not failed_as_expected:
                strips_all_caught = False
            strip_results.append({
                "id": sid,
                "specs": st["specs"],
                "exit_code": sres["exit_code"],
                "timed_out": sres["timed_out"],
                "failed_as_expected": failed_as_expected,
                "failure_kind": failure_kind,
                "record": srec,
                "log": sres["log"],
            })
        result["fabric_strips_ok"] = strips_all_caught
        result["fabric_strips"] = strip_results
        passed = baseline_ok and pure_fab_ok and reverts_ok and strips_all_caught
    else:
        actual_traces = CACHE / f"t20-render-actual-traces-{slug}"
        if actual_traces.exists():
            shutil.rmtree(actual_traces)
        actual_traces.mkdir(parents=True, exist_ok=True)
        rc_eng, to_eng, _ms_eng, lines_eng, _log_eng = launch_fabric_client(
            f"t20_render_forge_{slug}",
            CACHE / f"t20-render-forge-run-{slug}",
            [TESTMOD_JAR, HARNESS_JAR],
            extra_jvm_args=[
                f"-Drotcennoc.verifier.client.out={actual_traces}",
                "-Drotcennoc.verifier.client.side=actual-client",
                f"-Drotcennoc.verifier.client.seed={SEED}",
                "-Drotcennoc.verifier.client.phase=main",
            ],
            max_threads=args.max_threads,
            timeout_s=300,
            clean_dir=True,
            sound_master=0.5,
        )
        cmp_out = OUT_ANALYSIS / f"t20_render_compare_{slug}.json"
        cmp_rc, cmp_verdicts = run_compare_subset(scenarios, baseline_dir, actual_traces, cmp_out)
        forge_parity_ok = (
            not to_eng
            and rc_eng == 0
            and len(cmp_verdicts) == len(scenarios)
            and all(v.get("outcome") == "PASS" for v in cmp_verdicts)
        )
        if not forge_parity_ok:
            print(f"[FAIL] Forge scenario parity failed (rc={rc_eng}, to={to_eng}, cmp_rc={cmp_rc})", flush=True)
            for ln in lines_eng[-40:]:
                print("  [FORGE_ENG] " + ln, flush=True)

        eng_fab = run_fabric_render_client(
            tag=f"engine_{slug}",
            run_dir=CACHE / f"t20-render-fabric-engine-{slug}",
            groups_csv=groups_csv,
            with_engine=True,
            render_mod_override=None,
            max_threads=args.max_threads,
        )
        eng_rec = eng_fab["record"]
        extra_errs, _ = filter_extra_errors(diff_records(pure_fab["errors"], eng_fab["errors"]))
        fabric_parity_ok = (
            not eng_fab["timed_out"]
            and eng_fab["exit_code"] == 0
            and eng_rec == pure_rec
            and len(extra_errs) == 0
        )

        result["forge_parity_ok"] = forge_parity_ok
        result["forge_compare_verdicts"] = cmp_verdicts
        result["fabric_parity_ok"] = fabric_parity_ok
        result["engine_fabric_record"] = eng_rec
        result["fabric_extra_errors"] = extra_errs
        passed = baseline_ok and pure_fab_ok and forge_parity_ok and fabric_parity_ok

    result["passed"] = passed
    out_path = Path(args.out) if args.out else (OUT_ANALYSIS / f"task20_render_{slug}_{args.phase}.json")
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(result, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"[t20-render] DONE group={args.group} phase={args.phase} passed={passed} -> {out_path}", flush=True)
    sys.exit(0 if passed else 1)


if __name__ == "__main__":
    main()
