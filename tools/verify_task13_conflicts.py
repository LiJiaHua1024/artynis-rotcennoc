"""Task 13 verifier: handwritten client-conflict and reach-distance methods.

The first reach group (rserver) follows the Stage 3/4 two-commit workflow:
  --phase tests:
    1. Clean Real Forge baseline succeeds for s16_reach_server.
    2. Every rserver Forge single-hunk revert is caught by fast-catalog patch-reverts.
    3. testmods/fabric-reach-test passes on Pure Fabric.
    4. Stripping each targeted injection from that test mod makes it fail.
  --phase impl:
    1. Fabric+Artynis matches the Real Forge scenario trace through CompareMain.
    2. fabric-reach-test on Fabric+Artynis exactly matches Pure Fabric with no extra ERRORs.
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
from verify_fabric_api import get_fabric_classpath
from verify_bytecode import build_fabric_client_classpath
from verify_task07_c1_c2_c4 import HARNESS_JAR, TESTMOD_JAR, launch_fabric_client, launch_fabric_server, run_proc, write_client_options
from verify_task07_c5_top100_worldrun import filter_extra_errors
from verify_task09_repros import FABRIC_API_JAR, KERNEL_JAR, PATCHES_JAR, build_fabric_repro
from verify_world_run import diff_records, extract_warn_error_records

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT_ANALYSIS = CACHE / "analysis"
OUT_LOGS = CACHE / "logs" / "task13-conflicts"

RULES_JSON = ROOT / "verifier" / "rules.json"
CLIENT_RULES_JSON = ROOT / "verifier" / "client-rules.json"
MUTATIONS_JSON = ROOT / "verifier" / "mutations.json"
CLIENT_MUTATIONS_JSON = ROOT / "verifier" / "client-mutations.json"
CLIENT_SCENARIOS_TXT = ROOT / "verifier" / "client-scenarios.txt"
VERIFIER_JAR = ROOT / "verifier" / "build" / "libs" / "artynis-rotcennoc-verifier-0.1.0.jar"
FABRIC_REACH_DIR = ROOT / "testmods" / "fabric-reach-test"
FABRIC_REACH_JAR = FABRIC_REACH_DIR / "build" / "libs" / "fabric-reach-test-0.1.0.jar"
STRIPPER_BUILD = CACHE / "tools-build" / "fabric-mixin-stripper"
SEED = "20261226"

# Match ForgeClientRunner's deterministic audio environment: without a null OpenAL
# driver headless CI fails to open an audio device and SoundEngine.play short-circuits
# at its loaded guard before the csound probe can exercise the streaming anchor.
os.environ.setdefault("ALSOFT_DRIVERS", "null")

GROUPS: dict[str, dict] = {
    "rserver": {
        "name": "Reach server group: Container, Item, use/interact/break validation",
        "runner": "server",
        "mutation_catalog": MUTATIONS_JSON,
        "scenarios": ["s16_reach_server"],
        "mutation_ids": [
            "PR01_s16_container_reach",
            "PR02_s16_item_raycast_reach",
            "PR03_s16_useitem_reach",
            "PR04_s16_interact_reach",
            "PR05_s16_interact_specific_hook",
            "PR06_s16_break_reach",
            "PR07_s16_break_leftclick_cancel",
            "PR08_s16_break_useblock_attack",
        ],
        "fabric_strips": [
            {
                "id": "rserver_container_locals",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/reach/mixin/ContainerReachMixin|artynis$checkWithinActualReach",
                ],
            },
            {
                "id": "rserver_item_raycast_constants",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/reach/mixin/ItemReachMixin|artynis$getActualReachDistance",
                ],
            },
            {
                "id": "rserver_useitem_field",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/reach/mixin/ServerGamePacketListenerReachMixin|artynis$useItemReachDistance",
                ],
            },
            {
                "id": "rserver_interact_field",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/reach/mixin/ServerGamePacketListenerReachMixin|artynis$interactReachDistance",
                ],
            },
            {
                "id": "rserver_break_field",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/reach/mixin/ServerPlayerGameModeReachMixin|artynis$breakReachDistance",
                ],
            },
        ],
    },
    "rclient": {
        "name": "Reach client group: GameRenderer.pick and MultiPlayerGameMode.getPickRange",
        "runner": "client",
        "mutation_catalog": CLIENT_MUTATIONS_JSON,
        "scenarios": ["c16_reach_client"],
        "mutation_ids": [
            "CP67_c16_pick_range_attribute",
            "CP68_c16_pick_ray_max_reach",
            "CP69_c16_pick_creative_branch",
            "CP70_c16_pick_entity_search_max",
            "CP71_c16_pick_block_reach_miss",
            "CP72_c16_pick_entity_reach_validation",
        ],
        "fabric_strips": [
            {
                "id": "rclient_pick_range_constants",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/reach/mixin/client/MultiPlayerGameModeReachMixin|artynis$getActualReachDistance",
                ],
            },
            {
                "id": "rclient_pick_ray_constants",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/reach/mixin/client/GameRendererReachMixin|artynis$getActualAttackRange",
                ],
            },
        ],
    },
    "ccolors": {
        "name": "Client colors group: BlockColors and ItemColors color handler events and vanilla field structure",
        "runner": "client",
        "mutation_catalog": CLIENT_MUTATIONS_JSON,
        "scenarios": ["c08_block_colors"],
        "mutation_ids": [
            "CP33_c08_onBlockColorsInit",
            "CP34_c08_delegate_to_idmapper",
            "CP73_c08_onItemColorsInit",
        ],
        "fabric_strips": [
            {
                "id": "ccolors_block_create_shadow",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/reach/mixin/client/BlockColorsProbeMixin|artynis$probeRegister",
                ],
            },
            {
                "id": "ccolors_item_create_shadow",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/reach/mixin/client/ItemColorsProbeMixin|artynis$probeRegister",
                ],
            },
        ],
    },
    "cparticles": {
        "name": "Client particle group: ParticleEngine providers field structure and render behaviors",
        "runner": "client",
        "mutation_catalog": CLIENT_MUTATIONS_JSON,
        "scenarios": ["c10_particle_engine"],
        "mutation_ids": [
            "CP39_c10_render_custom_types_loop",
            "CP40_c10_render_skip_no_render",
            "CP41_c10_render_frustum_culling",
            "CP42_c10_destroy_block_extensions",
            "CP43_c10_destroy_updateSprite",
            "CP44_c10_crack_updateSprite",
        ],
        "fabric_strips": [
            {
                "id": "cparticles_providers_shadow",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/reach/mixin/client/ParticleEngineProbeMixin|artynis$probeRegister",
                ],
            },
        ],
    },
    "csound": {
        "name": "Client sound group: SoundEngine.play streaming redirect anchor plus Forge sound hooks",
        "runner": "client",
        "mutation_catalog": CLIENT_MUTATIONS_JSON,
        "scenarios": ["c13_sound_engine"],
        "mutation_ids": [
            "CP55_c13_playSound_hook",
            "CP56_c13_playSoundSource_event",
            "CP57_c13_getStream_hook",
            "CP58_c13_playStreamingSource_event",
        ],
        "fabric_strips": [
            {
                "id": "csound_stream_redirect",
                "specs": [
                    "*ROOT*|io/github/lijiahua1024/rotcennoc/testmods/reach/mixin/client/SoundEngineProbeMixin|artynis$probeRedirectStream",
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
    build_fabric_repro(FABRIC_REACH_DIR, FABRIC_REACH_JAR, low_priority)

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


def strip_reach_mod(stripper_cp: str, strip_id: str, specs: list[str]) -> Path:
    dst = CACHE / "t13-stripped-reach-test" / f"fabric-reach-test-stripped-{strip_id}.jar"
    if dst.exists():
        dst.unlink()
    run_subprocess(
        [java17_exe(), "-cp", stripper_cp, "FabricMixinStripper", str(FABRIC_REACH_JAR), str(dst), *specs],
        check=True,
    )
    return dst


def run_fabric_reach_server(
    *,
    tag: str,
    run_dir: Path,
    groups_csv: str,
    with_engine: bool,
    reach_mod_override: Path | None,
    max_threads: int,
    timeout_s: int = 180,
) -> dict:
    out_file = OUT_ANALYSIS / f"t13_reach_fabric_{tag}.json"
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
    reach_jar = reach_mod_override or FABRIC_REACH_JAR
    shutil.copy2(reach_jar, mods_dir / FABRIC_REACH_JAR.name)

    (run_dir / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    (run_dir / "server.properties").write_text(
        "\n".join([
            "online-mode=false",
            "server-port=0",
            "level-name=world",
            "level-type=minecraft\\:flat",
            "level-seed=20261229",
            "difficulty=peaceful",
            "spawn-protection=0",
            "max-tick-time=-1",
            "enable-status=false",
            "view-distance=4",
            "simulation-distance=4",
        ]) + "\n",
        encoding="utf-8",
    )

    cp_entries, _ = get_fabric_classpath("server")
    cmd = [
        java17_exe(),
        "-Xmx2G",
        *jvm_thread_limit_args(max_threads),
        f"-Dartynis.reach.out={out_file}",
        f"-Dartynis.reach.groups={groups_csv}",
        "-Dartynis.reach.halt=true",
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
    log_file = OUT_LOGS / f"fabric_{tag}.log"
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
        f"[t13-conflicts] fabric/{tag:34s} exit={proc.returncode} timeout={timed_out} "
        f"elapsed={elapsed_ms}ms errors={len(errors)} has_rec={record is not None}",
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
        "log": str(log_file),
    }

def run_fabric_reach_client(
    *,
    tag: str,
    run_dir: Path,
    groups_csv: str,
    with_engine: bool,
    reach_mod_override: Path | None,
    max_threads: int,
    timeout_s: int = 240,
) -> dict:
    out_file = OUT_ANALYSIS / f"t13_reach_fabric_client_{tag}.json"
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
    reach_jar = reach_mod_override or FABRIC_REACH_JAR
    shutil.copy2(reach_jar, mods_dir / FABRIC_REACH_JAR.name)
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
        f"-Dartynis.reach.out={out_file}",
        f"-Dartynis.reach.groups={groups_csv}",
        "-Dartynis.reach.halt=true",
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
        "--username", "ArtynisT13",
        "--version", "fabric-loader-0.20.1-1.20.1",
        "--gameDir", str(run_dir),
        "--assetsDir", meta["assets_dir"],
        "--assetIndex", meta["asset_index"],
        "--uuid", "00000000000030009000000000001316",
        "--accessToken", "0",
        "--userType", "legacy",
        "--versionType", "release",
        "--width", "640",
        "--height", "360",
    ])

    log_file = OUT_LOGS / f"fabric_client_{tag}.log"
    rc, timed_out, elapsed_ms, lines = run_proc(
        f"t13-{tag}", cmd, run_dir, log_file, timeout_s, stop_on_done=False
    )
    record = json.loads(out_file.read_text(encoding="utf-8")) if out_file.exists() else None
    _, errors = extract_warn_error_records(lines, run_dir)
    print(
        f"[t13-conflicts] fabric-client/{tag:28s} exit={rc} timeout={timed_out} "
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


def run_fabric_reach_probe(
    runner_kind: str,
    *,
    tag: str,
    run_dir: Path,
    groups_csv: str,
    with_engine: bool,
    reach_mod_override: Path | None,
    max_threads: int,
) -> dict:
    fn = run_fabric_reach_client if runner_kind == "client" else run_fabric_reach_server
    return fn(
        tag=tag,
        run_dir=run_dir,
        groups_csv=groups_csv,
        with_engine=with_engine,
        reach_mod_override=reach_mod_override,
        max_threads=max_threads,
    )


def run_compare_subset(scenarios: list[str], forge_dir: Path, actual_dir: Path, report_out: Path, rules_json: Path = RULES_JSON) -> tuple[int, list[dict]]:
    scen_file = CACHE / "t13-conflicts-scenarios-subset.txt"
    scen_file.write_text("\n".join(scenarios) + "\n", encoding="utf-8")
    subset_forge_dir = CACHE / "t13-conflicts-forge-baseline-subset"
    if subset_forge_dir.exists():
        shutil.rmtree(subset_forge_dir)
    subset_forge_dir.mkdir(parents=True, exist_ok=True)
    for s in scenarios:
        src = forge_dir / f"{s}.jsonl"
        if src.is_file():
            shutil.copy2(src, subset_forge_dir / f"{s}.jsonl")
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
            str(scen_file), str(subset_forge_dir), str(actual_dir), str(rules_json), str(report_out),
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


def run_forge_baseline(baseline_dir: Path, low_priority: bool) -> None:
    env = jdk17_env()
    rw = gradlew_cmd(ROOT)
    run_subprocess([*rw, "--no-daemon", ":verifier:verifierSetup"], cwd=ROOT, env=env, check=True, low_priority=low_priority)
    if baseline_dir.exists():
        shutil.rmtree(baseline_dir)
    run_subprocess(
        [*rw, "--no-daemon", ":verifier:verifierRun", f"-PverifierArgs=baseline --out {baseline_dir}"],
        cwd=ROOT,
        env=env,
        check=True,
        low_priority=low_priority,
    )


def run_client_forge_baseline(baseline_dir: Path, low_priority: bool) -> None:
    env = jdk17_env()
    rw = gradlew_cmd(ROOT)
    run_subprocess([*rw, "--no-daemon", ":verifier:verifierRun", "-PverifierArgs=client-setup"], cwd=ROOT, env=env, check=True, low_priority=low_priority)
    if baseline_dir.exists():
        shutil.rmtree(baseline_dir)
    run_subprocess(
        [*rw, "--no-daemon", ":verifier:verifierRun", f"-PverifierArgs=client-baseline --out {baseline_dir}"],
        cwd=ROOT,
        env=env,
        check=True,
        low_priority=low_priority,
    )


def run_forge_reverts_subset(
    mutation_ids: list[str],
    mutation_catalog: Path,
    baseline_dir: Path,
    report_out: Path,
    low_priority: bool,
    client_side: bool = False,
) -> tuple[bool, dict]:
    all_specs = json.loads(mutation_catalog.read_text(encoding="utf-8"))
    by_id = {s["id"]: s for s in all_specs}
    missing = [mid for mid in mutation_ids if mid not in by_id]
    if missing:
        raise ValueError(f"Mutation IDs missing from verifier/mutations.json: {missing}")
    subset = [by_id[mid] for mid in mutation_ids]
    subset_file = CACHE / "t13-conflicts-mutations-subset.json"
    subset_file.parent.mkdir(parents=True, exist_ok=True)
    subset_file.write_text(json.dumps(subset, indent=2), encoding="utf-8")

    env = jdk17_env()
    rw = gradlew_cmd(ROOT)
    proc = run_subprocess(
        [
            *rw, "--no-daemon", ":verifier:verifierRun",
            f"-PverifierArgs={'client-fast-catalog client-patch-reverts' if client_side else 'fast-catalog patch-reverts'} --catalog {subset_file} --mode {'restart' if client_side else 'auto'} --baseline-dir {baseline_dir} --out {report_out}",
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
    parser.add_argument("--group", required=True, help="Group key (rserver, comma-separated, or all)")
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
    runner_kinds = {GROUPS[k].get("runner", "server") for k in selected_keys}
    if len(runner_kinds) != 1:
        raise SystemExit("Selected Task 13 groups mix client and server runners; run them one group at a time")
    runner_kind = next(iter(runner_kinds))
    client_side = runner_kind == "client"
    mutation_catalogs = {GROUPS[k]["mutation_catalog"] for k in selected_keys}
    if len(mutation_catalogs) != 1:
        raise SystemExit("Selected Task 13 groups use different mutation catalogs")

    baseline_dir = CACHE / ("t13-conflicts-client-forge-baseline" if client_side else "t13-conflicts-forge-baseline")
    if client_side:
        run_client_forge_baseline(baseline_dir, args.low_priority)
        # ForgeEnvSetup downloads the essential MC assets (sounds.json + core SFX) into
        # verifier/.cache/mc-assets; reuse them so engine client sound playback completes.
        src_assets = ROOT / "verifier" / ".cache" / "mc-assets"
        dst_assets = CACHE / "mc-assets"
        if src_assets.is_dir():
            shutil.copytree(src_assets, dst_assets, dirs_exist_ok=True)
    else:
        run_forge_baseline(baseline_dir, args.low_priority)
    baseline_checks = {}
    baseline_ok = True
    for s in scenarios:
        ok_s, msg_s = verify_trace_completed(baseline_dir / f"{s}.jsonl")
        baseline_checks[s] = {"ok": ok_s, "detail": msg_s}
        if not ok_s:
            baseline_ok = False

    pure_fab = run_fabric_reach_probe(
        runner_kind,
        tag=f"pure_{'_'.join(selected_keys)}",
        run_dir=CACHE / f"t13-conflicts-fabric-pure-{runner_kind}",
        groups_csv=groups_csv,
        with_engine=False,
        reach_mod_override=None,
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
                next(iter(mutation_catalogs)),
                baseline_dir,
                OUT_ANALYSIS / f"t13_conflicts_reverts_{'_'.join(selected_keys)}.json",
                args.low_priority,
                client_side=client_side,
            )
        result["forge_reverts_ok"] = reverts_ok
        result["forge_reverts_total"] = len(mutation_ids)
        result["forge_reverts_caught"] = reverts_report.get("caughtCount", 0)
        result["forge_reverts_expected_catchable"] = reverts_report.get("expectedCatchableCount", 0)

        strip_results = []
        strips_all_caught = True
        for st in fabric_strips:
            sid = st["id"]
            stripped_jar = strip_reach_mod(stripper_cp, sid, st["specs"])
            sres = run_fabric_reach_probe(
                runner_kind,
                tag=f"strip_{sid}",
                run_dir=CACHE / f"t13-conflicts-strip-{sid}",
                groups_csv=groups_csv,
                with_engine=False,
                reach_mod_override=stripped_jar,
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
        actual_traces = CACHE / f"t13-conflicts-actual-traces-{'_'.join(selected_keys)}"
        if actual_traces.exists():
            shutil.rmtree(actual_traces)
        actual_traces.mkdir(parents=True, exist_ok=True)
        if client_side:
            rc_eng, to_eng, _ms_eng, lines_eng, log_eng = launch_fabric_client(
                f"t13_conflicts_client_forge_{'_'.join(selected_keys)}",
                CACHE / f"t13-conflicts-client-forge-run-{'_'.join(selected_keys)}",
                [TESTMOD_JAR, HARNESS_JAR],
                extra_jvm_args=[
                    f"-Drotcennoc.verifier.client.out={actual_traces}",
                    "-Drotcennoc.verifier.client.side=actual-client",
                    f"-Drotcennoc.verifier.client.seed={SEED}",
                    "-Drotcennoc.verifier.client.phase=main",
                    f"-Drotcennoc.verifier.client.scenarios={','.join(scenarios)}",
                ],
                max_threads=args.max_threads,
                timeout_s=300,
                clean_dir=True,
                sound_master=0.5,
            )
        else:
            rc_eng, to_eng, _ms_eng, lines_eng, log_eng = launch_fabric_server(
                f"t13_conflicts_forge_{'_'.join(selected_keys)}",
                CACHE / f"t13-conflicts-forge-run-{'_'.join(selected_keys)}",
                [TESTMOD_JAR, HARNESS_JAR],
                extra_jvm_args=[
                    f"-Drotcennoc.verifier.out={actual_traces}",
                    "-Drotcennoc.verifier.side=actual-server",
                    f"-Drotcennoc.verifier.seed={SEED}",
                    "-Drotcennoc.verifier.phase=main",
                    f"-Drotcennoc.verifier.scenarios={','.join(scenarios)}",
                ],
                max_threads=args.max_threads,
                timeout_s=240,
                clean_dir=True,
            )
        cmp_out = OUT_ANALYSIS / f"t13_conflicts_compare_{'_'.join(selected_keys)}.json"
        cmp_rc, cmp_verdicts = run_compare_subset(scenarios, baseline_dir, actual_traces, cmp_out, CLIENT_RULES_JSON if client_side else RULES_JSON)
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

        eng_fab = run_fabric_reach_probe(
            runner_kind,
            tag=f"engine_{'_'.join(selected_keys)}",
            run_dir=CACHE / f"t13-conflicts-fabric-engine-{runner_kind}-{'_'.join(selected_keys)}",
            groups_csv=groups_csv,
            with_engine=True,
            reach_mod_override=None,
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
    out_path = Path(args.out) if args.out else (OUT_ANALYSIS / f"task13_conflicts_{args.group}_{args.phase}.json")
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(result, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"[t13-conflicts] DONE group={args.group} phase={args.phase} passed={passed} -> {out_path}", flush=True)
    sys.exit(0 if passed else 1)


if __name__ == "__main__":
    main()
