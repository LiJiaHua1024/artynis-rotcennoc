"""Task 11 Item 2 verifier: 28 server-side Fabric API conflict methods (Groups 1-4).

Supports the two-commit-per-group Stage 3/4 trial workflow:
  --phase tests:
    1. Clean Real Forge baseline succeeds for the group's scenario(s).
    2. Every Forge single-hunk revert in verifier/mutations.json for the group is CAUGHT
       via VerifierSuiteMain fast-catalog patch-reverts (D11).
    3. Fabric test mod (testmods/fabric-conflicts-test) passes on Pure Fabric.
    4. Stripping each targeted Fabric API mixin injection from a temporary copy of
       fabric-api causes the Fabric test mod to FAIL ("去掉那个注入后失败").
  --phase impl:
    1. Clean Real Forge baseline vs Fabric+Artynis via untouched CompareMain + verifier/rules.json
       MUST PASS 100% for the group's scenario(s).
    2. Fabric test mod on Fabric+Artynis MUST match Pure Fabric 100% (exact JSON parity, 0 extra ERRORs).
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
from verify_task07_c1_c2_c4 import HARNESS_JAR, TESTMOD_JAR, launch_fabric_server, write_server_files
from verify_task07_c5_top100_worldrun import filter_extra_errors
from verify_task09_repros import FABRIC_API_JAR, KERNEL_JAR, PATCHES_JAR, build_fabric_repro
from verify_world_run import diff_records, extract_warn_error_records

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT_ANALYSIS = CACHE / "analysis"
OUT_LOGS = CACHE / "logs" / "task11-conflicts"

RULES_JSON = ROOT / "verifier" / "rules.json"
MUTATIONS_JSON = ROOT / "verifier" / "mutations.json"
VERIFIER_JAR = ROOT / "verifier" / "build" / "libs" / "artynis-rotcennoc-verifier-0.1.0.jar"
FABRIC_CONFLICTS_DIR = ROOT / "testmods" / "fabric-conflicts-test"
FABRIC_CONFLICTS_JAR = FABRIC_CONFLICTS_DIR / "build" / "libs" / "fabric-conflicts-test-0.1.0.jar"
STRIPPER_BUILD = CACHE / "tools-build" / "fabric-mixin-stripper"

SEED = "20261226"

GROUPS: dict[str, dict] = {
    "g1": {
        "name": "Group 1: LootTable & LootTable$Serializer (8 methods)",
        "scenarios": ["s11_loot_table"],
        "mutation_ids": [
            "P44_s11_loottable_ctor_mutable_pools",
            "P45a_s11_loottable_addPool_checkFrozen",
            "P45b_s11_loottable_addPool_dupCheck",
            "P45c_s11_loottable_addPool_add",
            "P46a_s11_loottable_freeze_flag",
            "P46b_s11_loottable_freeze_pools",
            "P47_s11_loottable_getPool",
            "P48a_s11_loottable_removePool_checkFrozen",
            "P48b_s11_loottable_removePool_remove",
        ],
        "fabric_strips": [
            {
                "id": "g1_fabric_loot_manager_reload",
                "specs": [
                    "fabric-loot-api-v2-|net/fabricmc/fabric/mixin/loot/LootManagerMixin|reload",
                ],
            },
            {
                "id": "g1_fabric_loot_table_accessor",
                "specs": [
                    "fabric-loot-api-v2-|net/fabricmc/fabric/mixin/loot/LootTableAccessor|*REMOVE_MIXIN*",
                ],
            },
        ],
    },
    "g2": {
        "name": "Group 2: RegistryCodecs, TagFile, TagLoader (3 methods)",
        "scenarios": ["s12_tags", "s12b_registry_codecs"],
        "d31_fabric_priority_scenarios": ["s12b_registry_codecs"],
        "mutation_ids": [
            "P49_s12_registrycodecs_lenient_map",
            "P50b_s12_tagfile_remove_accessor",
            "P51_s12_tagloader_load_remove",
        ],
        "fabric_strips": [
            {
                "id": "g2_fabric_registry_codecs",
                "specs": [
                    "fabric-dimensions-v1-|net/fabricmc/fabric/mixin/dimension/RegistryCodecsMixin|modifyCodecLocalVariable",
                ],
            },
            {
                "id": "g2_fabric_tag_file_codec",
                "specs": [
                    "fabric-tag-api-v1-|net/fabricmc/fabric/mixin/tag/TagFileMixin|modifyCodec",
                ],
            },
            {
                "id": "g2_fabric_tag_loader_remove",
                "specs": [
                    "fabric-tag-api-v1-|net/fabricmc/fabric/mixin/tag/TagGroupLoaderMixin|loadRemoveEntries",
                ],
            },
        ],
    },
    "g3": {
        "name": "Group 3: AbstractFurnaceBlockEntity, BrewingStandBlockEntity, HopperBlockEntity (5 methods)",
        "scenarios": ["s13_furnace_brewing_hopper"],
        "mutation_ids": [
            "P52_s13_furnace_getBurnDuration",
            "P53_s13_furnace_isFuel",
            "P54_s13_furnace_serverTick_crafting_remainder",
            "P55a_s13_brewing_attempt_event",
            "P55b_s13_brewing_recipe_registry",
            "P55c_s13_brewing_post_event",
            "P55d_s13_brewing_crafting_remainder",
            "P56_s13_hopper_extract_hook",
        ],
        "fabric_strips": [
            {
                "id": "g3_fabric_fuel_registry",
                "specs": [
                    "fabric-content-registries-v0-|net/fabricmc/fabric/mixin/content/registry/AbstractFurnaceBlockEntityMixin|*REMOVE_MIXIN*",
                ],
            },
            {
                "id": "g3_fabric_furnace_remainder",
                "specs": [
                    "fabric-item-api-v1-|net/fabricmc/fabric/mixin/item/AbstractFurnaceBlockEntityMixin|*REMOVE_MIXIN*",
                ],
            },
            {
                "id": "g3_fabric_brewing_remainder",
                "specs": [
                    "fabric-item-api-v1-|net/fabricmc/fabric/mixin/item/BrewingStandBlockEntityMixin|*REMOVE_MIXIN*",
                ],
            },
            {
                "id": "g3_fabric_hopper_extract",
                "specs": [
                    "fabric-transfer-api-v1-|net/fabricmc/fabric/mixin/transfer/HopperBlockEntityMixin|hookExtract",
                ],
            },
        ],
    },
    "g4": {
        "name": "Group 4: Remaining 12 server-side Fabric API conflicts",
        "scenarios": [
            "s02_destroy_block",
            "s14_entities_sleep_dimension",
            "s15_items_recipes_chunk",
            "s15b_structures_fix",
        ],
        "d31_fabric_priority_scenarios": ["s15b_structures_fix"],
        "mutation_ids": [
            "P03_s02_onBlockBreakEvent",
            "P04_s02_onBlockStartBreak",
            "P05_s02_creative_removeBlock",
            "P06_s02_canHarvestBlock",
            "P07_s02_onPlayerDestroyItem",
            "P08_s02_mineBlock_removeBlock_order",
            "P09_s02_onDestroyedByPlayer",
            "P10_s02_popExperience",
            "P57a_s14_serverplayer_onPlayerSleepInBed",
            "P57b_s14_serverplayer_fireSleepingTimeCheck",
            "P58a_s14_player_onPlayerPreTick",
            "P58b_s14_player_fireSleepingTimeCheck",
            "P58c_s14_player_onPlayerPostTick",
            "P59a_s14_living_bedOrientation_null",
            "P59b_s14_living_bedOrientation_isBed",
            "P60a_s14_living_startSleeping_isBed",
            "P60b_s14_living_startSleeping_setBedOccupied",
            "P61_s14_entity_changeDimension_delegate",
            "P62_s15_bucket_playEmptySound",
            "P63a_s15_itemstack_itemGetAttributeModifiers",
            "P63b_s15_itemstack_forgeHooksGetAttributeModifiers",
            "P64_s15_itemstack_isCorrectToolForDrops",
            "P65_s15_recipe_getRemainingItems",
            "P66_s15_levelchunk_getBlockEntity_removed",
            "P67a_s15_structuresfix_getStructureConversion",
            "P67b_s15_structuresfix_checkStructureNamespace",
            "P67c_s15b_structuresfix_unknownPrefix",
        ],
        "fabric_strips": [
            {
                "id": "g4_fabric_block_break_before",
                "specs": [
                    "fabric-events-interaction-v0-|net/fabricmc/fabric/mixin/event/interaction/ServerPlayerInteractionManagerMixin|breakBlock",
                ],
            },
            {
                "id": "g4_fabric_block_break_after",
                "specs": [
                    "fabric-events-interaction-v0-|net/fabricmc/fabric/mixin/event/interaction/ServerPlayerInteractionManagerMixin|onBlockBroken",
                ],
            },
            {
                "id": "g4_fabric_server_player_sleep_time",
                "specs": [
                    "fabric-entity-events-v1-|net/fabricmc/fabric/mixin/entity/event/ServerPlayerEntityMixin|redirectDaySleepCheck",
                ],
            },
            {
                "id": "g4_fabric_server_player_set_spawn",
                "specs": [
                    "fabric-entity-events-v1-|net/fabricmc/fabric/mixin/entity/event/ServerPlayerEntityMixin|onSetSpawnPoint",
                ],
            },
            {
                "id": "g4_fabric_server_player_sleep_dir",
                "specs": [
                    "fabric-entity-events-v1-|net/fabricmc/fabric/mixin/entity/event/ServerPlayerEntityMixin|redirectSleepDirection",
                ],
            },
            {
                "id": "g4_fabric_player_tick_sleep_time",
                "specs": [
                    "fabric-entity-events-v1-|net/fabricmc/fabric/mixin/entity/event/PlayerEntityMixin|redirectDaySleepCheck",
                ],
            },
            {
                "id": "g4_fabric_living_sleep_dir",
                "specs": [
                    "fabric-entity-events-v1-|net/fabricmc/fabric/mixin/entity/event/LivingEntityMixin|onGetSleepingDirection",
                ],
            },
            {
                "id": "g4_fabric_living_sleep_occupied",
                "specs": [
                    "fabric-entity-events-v1-|net/fabricmc/fabric/mixin/entity/event/LivingEntityMixin|modifyBedForOccupiedState",
                    "fabric-entity-events-v1-|net/fabricmc/fabric/mixin/entity/event/LivingEntityMixin|setOccupiedState",
                ],
            },
            {
                "id": "g4_fabric_living_start_sleeping",
                "specs": [
                    "fabric-entity-events-v1-|net/fabricmc/fabric/mixin/entity/event/LivingEntityMixin|onSleep",
                ],
            },
            {
                "id": "g4_fabric_dimensions_end",
                "specs": [
                    "fabric-dimensions-v1-|net/fabricmc/fabric/mixin/dimension/EntityMixin|stopEndSpecificBehavior",
                ],
            },
            {
                "id": "g4_fabric_bucket_sound",
                "specs": [
                    "fabric-transfer-api-v1-|net/fabricmc/fabric/mixin/transfer/BucketItemMixin|hookEmptyingSound",
                ],
            },
            {
                "id": "g4_fabric_itemstack_attrs",
                "specs": [
                    "fabric-item-api-v1-|net/fabricmc/fabric/mixin/item/ItemStackMixin|hookGetAttributeModifiers",
                ],
            },
            {
                "id": "g4_fabric_itemstack_suitable",
                "specs": [
                    "fabric-item-api-v1-|net/fabricmc/fabric/mixin/item/ItemStackMixin|hookIsSuitableFor",
                ],
            },
            {
                "id": "g4_fabric_recipe_remainder",
                "specs": [
                    "fabric-item-api-v1-|net/fabricmc/fabric/mixin/item/RecipeMixin|*REMOVE_MIXIN*",
                ],
            },
            {
                "id": "g4_fabric_chunk_be_unload",
                "specs": [
                    "fabric-lifecycle-events-v1-|net/fabricmc/fabric/mixin/event/lifecycle/server/WorldChunkMixin|onRemoveBlockEntity:(Ljava/util/Map;Ljava/lang/Object;)Ljava/lang/Object;",
                ],
            },
            {
                "id": "g4_fabric_structures_fix",
                "specs": [
                    "fabric-registry-sync-v0-|net/fabricmc/fabric/mixin/registry/sync/StructuresToConfiguredStructuresFixMixin|method_41022",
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
    build_fabric_repro(FABRIC_CONFLICTS_DIR, FABRIC_CONFLICTS_JAR, low_priority)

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


def strip_fabric_api(stripper_cp: str, strip_id: str, specs: list[str]) -> Path:
    dst = CACHE / "t11-stripped-fabric-api" / f"fabric-api-stripped-{strip_id}.jar"
    if dst.exists():
        dst.unlink()
    run_subprocess(
        [java17_exe(), "-cp", stripper_cp, "FabricMixinStripper", str(FABRIC_API_JAR), str(dst), *specs],
        check=True,
    )
    return dst


def run_fabric_conflicts_server(
    *,
    tag: str,
    run_dir: Path,
    groups_csv: str,
    with_engine: bool,
    fabric_api_override: Path | None,
    max_threads: int,
    timeout_s: int = 180,
) -> dict:
    out_file = OUT_ANALYSIS / f"t11_conflicts_fabric_{tag}.json"
    if out_file.exists():
        out_file.unlink()
    if run_dir.exists():
        shutil.rmtree(run_dir)
    run_dir.mkdir(parents=True, exist_ok=True)

    mods_dir = run_dir / "mods"
    mods_dir.mkdir(exist_ok=True)
    api_jar = fabric_api_override or FABRIC_API_JAR
    shutil.copy2(api_jar, mods_dir / FABRIC_API_JAR.name)
    if with_engine:
        shutil.copy2(KERNEL_JAR, mods_dir / KERNEL_JAR.name)
        shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)
    shutil.copy2(FABRIC_CONFLICTS_JAR, mods_dir / FABRIC_CONFLICTS_JAR.name)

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

    cp_entries, _ = get_fabric_classpath("server")
    cmd = [
        java17_exe(),
        "-Xmx2G",
        *jvm_thread_limit_args(max_threads),
        f"-Dartynis.conflicts.out={out_file}",
        f"-Dartynis.conflicts.groups={groups_csv}",
        "-Dartynis.conflicts.halt=true",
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
        f"[t11-conflicts] fabric/{tag:34s} exit={proc.returncode} timeout={timed_out} "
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


def run_compare_subset(scenarios: list[str], forge_dir: Path, actual_dir: Path, report_out: Path) -> tuple[int, list[dict]]:
    scen_file = CACHE / "t11-conflicts-scenarios-subset.txt"
    scen_file.write_text("\n".join(scenarios) + "\n", encoding="utf-8")
    subset_forge_dir = CACHE / "t11-conflicts-forge-baseline-subset"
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
            str(scen_file), str(subset_forge_dir), str(actual_dir), str(RULES_JSON), str(report_out),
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


def run_forge_reverts_subset(
    mutation_ids: list[str],
    baseline_dir: Path,
    report_out: Path,
    low_priority: bool,
) -> tuple[bool, dict]:
    all_specs = json.loads(MUTATIONS_JSON.read_text(encoding="utf-8"))
    by_id = {s["id"]: s for s in all_specs}
    missing = [mid for mid in mutation_ids if mid not in by_id]
    if missing:
        raise ValueError(f"Mutation IDs missing from verifier/mutations.json: {missing}")
    subset = [by_id[mid] for mid in mutation_ids]
    subset_file = CACHE / "t11-conflicts-mutations-subset.json"
    subset_file.parent.mkdir(parents=True, exist_ok=True)
    subset_file.write_text(json.dumps(subset, indent=2), encoding="utf-8")

    env = jdk17_env()
    rw = gradlew_cmd(ROOT)
    proc = run_subprocess(
        [
            *rw, "--no-daemon", ":verifier:verifierRun",
            f"-PverifierArgs=fast-catalog patch-reverts --catalog {subset_file} --mode auto --baseline-dir {baseline_dir} --out {report_out}",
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
    parser.add_argument("--group", required=True, help="Group key (g1, g2, g3, g4, or comma-separated, or all)")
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
    d31_priority_scenarios: set[str] = set()
    mutation_ids: list[str] = []
    fabric_strips: list[dict] = []
    for k in selected_keys:
        for s in GROUPS[k]["scenarios"]:
            if s not in scenarios:
                scenarios.append(s)
        for s in GROUPS[k].get("d31_fabric_priority_scenarios", []):
            d31_priority_scenarios.add(s)
        for m in GROUPS[k]["mutation_ids"]:
            if m not in mutation_ids:
                mutation_ids.append(m)
        fabric_strips.extend(GROUPS[k]["fabric_strips"])

    groups_csv = ",".join(selected_keys)

    # 1. Clean Real Forge baseline
    baseline_dir = CACHE / "t11-conflicts-forge-baseline"
    run_forge_baseline(baseline_dir, args.low_priority)
    baseline_checks = {}
    baseline_ok = True
    for s in scenarios:
        ok_s, msg_s = verify_trace_completed(baseline_dir / f"{s}.jsonl")
        baseline_checks[s] = {"ok": ok_s, "detail": msg_s}
        if not ok_s:
            baseline_ok = False

    # 2. Pure Fabric baseline for fabric-conflicts-test
    pure_fab = run_fabric_conflicts_server(
        tag=f"pure_{'_'.join(selected_keys)}",
        run_dir=CACHE / "t11-conflicts-fabric-pure",
        groups_csv=groups_csv,
        with_engine=False,
        fabric_api_override=None,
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
        # 3a. Forge D11 single-hunk reverts
        reverts_ok = True
        reverts_report: dict = {}
        if mutation_ids:
            reverts_ok, reverts_report = run_forge_reverts_subset(
                mutation_ids,
                baseline_dir,
                OUT_ANALYSIS / f"t11_conflicts_reverts_{'_'.join(selected_keys)}.json",
                args.low_priority,
            )
        result["forge_reverts_ok"] = reverts_ok
        result["forge_reverts_total"] = len(mutation_ids)
        result["forge_reverts_caught"] = reverts_report.get("caughtCount", 0)
        result["forge_reverts_expected_catchable"] = reverts_report.get("expectedCatchableCount", 0)

        # 3b. Fabric API mixin strip checks ("去掉那个注入后失败")
        strip_results = []
        strips_all_caught = True
        for st in fabric_strips:
            sid = st["id"]
            stripped_jar = strip_fabric_api(stripper_cp, sid, st["specs"])
            sres = run_fabric_conflicts_server(
                tag=f"strip_{sid}",
                run_dir=CACHE / f"t11-conflicts-strip-{sid}",
                groups_csv=groups_csv,
                with_engine=False,
                fabric_api_override=stripped_jar,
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
        # 3a. Fabric+Artynis Forge scenario parity vs Clean Real Forge
        actual_traces = CACHE / f"t11-conflicts-actual-traces-{'_'.join(selected_keys)}"
        if actual_traces.exists():
            shutil.rmtree(actual_traces)
        actual_traces.mkdir(parents=True, exist_ok=True)
        rc_eng, to_eng, _ms_eng, lines_eng, log_eng = launch_fabric_server(
            f"t11_conflicts_forge_{'_'.join(selected_keys)}",
            CACHE / f"t11-conflicts-forge-run-{'_'.join(selected_keys)}",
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
        cmp_out = OUT_ANALYSIS / f"t11_conflicts_compare_{'_'.join(selected_keys)}.json"
        cmp_rc, cmp_verdicts = run_compare_subset(scenarios, baseline_dir, actual_traces, cmp_out)
        required_forge_verdicts = [v for v in cmp_verdicts if v.get("scenario") not in d31_priority_scenarios]
        d31_forge_diffs = [v for v in cmp_verdicts if v.get("scenario") in d31_priority_scenarios]
        forge_parity_ok = (
            not to_eng
            and rc_eng == 0
            and len(cmp_verdicts) == len(scenarios)
            and all(v.get("outcome") == "PASS" for v in required_forge_verdicts)
        )
        if not forge_parity_ok:
            print(f"[FAIL] Forge scenario parity failed (rc={rc_eng}, to={to_eng}, cmp_rc={cmp_rc})", flush=True)
            for ln in lines_eng[-40:]:
                print("  [FORGE_ENG] " + ln, flush=True)

        # 3b. Fabric+Artynis Fabric test mod parity vs Pure Fabric
        eng_fab = run_fabric_conflicts_server(
            tag=f"engine_{'_'.join(selected_keys)}",
            run_dir=CACHE / f"t11-conflicts-fabric-engine-{'_'.join(selected_keys)}",
            groups_csv=groups_csv,
            with_engine=True,
            fabric_api_override=None,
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
        result["d31_fabric_priority_scenarios"] = sorted(d31_priority_scenarios)
        result["d31_fabric_priority_diffs"] = d31_forge_diffs
        result["fabric_parity_ok"] = fabric_parity_ok
        result["engine_fabric_record"] = eng_rec
        result["fabric_extra_errors"] = extra_errs
        passed = baseline_ok and pure_fab_ok and forge_parity_ok and fabric_parity_ok

    result["passed"] = passed
    out_path = Path(args.out) if args.out else (OUT_ANALYSIS / f"task11_conflicts_{args.group}_{args.phase}.json")
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(result, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"[t11-conflicts] DONE group={args.group} phase={args.phase} passed={passed} -> {out_path}", flush=True)
    sys.exit(0 if passed else 1)


if __name__ == "__main__":
    main()
