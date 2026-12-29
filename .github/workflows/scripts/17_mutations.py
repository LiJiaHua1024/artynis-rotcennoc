"""Condition 3: revert each Forge mutation on real Forge; random inputs must detect a difference (10 seeds)."""
import json
import os
import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path.cwd()
sys.path.insert(0, str(ROOT / "tools"))
from dump_real_forge_classes import FORGE_FULL
from env_utils import default_max_threads, is_windows, java17_exe, jvm_thread_limit_args
from judge_lib.common import CACHE, build_cases, load_questions, write_json
from judge_lib.gates.random_input import _compare
from judge_lib.launch import CASE_FILE, TRACE_SUBDIR, prepare
from verify_task07_c1_c2_c4 import HARNESS_JAR, TESTMOD_JAR, run_proc

MUTATIONS = [
    ("P44_s11_loottable_ctor_mutable_pools", "t11-loot-ctor"),
    ("P46a_s11_loottable_freeze_flag", "t11-loot-freeze"),
    ("P46b_s11_loottable_freeze_pools", "t11-loot-freeze"),
    ("P47_s11_loottable_getPool", "t11-loot-get-pool"),
    ("P48a_s11_loottable_removePool_checkFrozen", "t11-loot-remove-pool"),
    ("P48b_s11_loottable_removePool_remove", "t11-loot-remove-pool"),
    ("P50b_s12_tagfile_remove_accessor", "t11-tagfile-remove"),
    ("P52_s13_furnace_getBurnDuration", "t11-furnace-burn-duration"),
    ("P53_s13_furnace_isFuel", "t11-furnace-is-fuel"),
    ("P55a_s13_brewing_attempt_event", "t11-brewing-brew"),
    ("P55b_s13_brewing_recipe_registry", "t11-brewing-brew"),
    ("P55c_s13_brewing_post_event", "t11-brewing-brew"),
    ("P55d_s13_brewing_crafting_remainder", "t11-brewing-brew"),
    ("P56_s13_hopper_extract_hook", "t11-hopper-suck"),
    ("P57a_s14_serverplayer_onPlayerSleepInBed", "t11-serverplayer-sleep"),
    ("P57b_s14_serverplayer_fireSleepingTimeCheck", "t11-serverplayer-sleep"),
    ("P58a_s14_player_onPlayerPreTick", "t11-player-tick"),
    ("P58b_s14_player_fireSleepingTimeCheck", "t11-player-tick"),
    ("P58c_s14_player_onPlayerPostTick", "t11-player-tick"),
    ("P59a_s14_living_bedOrientation_null", "t11-living-bed-orientation"),
    ("P59b_s14_living_bedOrientation_isBed", "t11-living-bed-orientation"),
    ("P60a_s14_living_startSleeping_isBed", "t11-living-start-sleeping"),
    ("P60b_s14_living_startSleeping_setBedOccupied", "t11-living-start-sleeping"),
    ("P61_s14_entity_changeDimension_delegate", "t11-entity-dimension"),
    ("P62_s15_bucket_playEmptySound", "t11-bucket-sound"),
    ("P64_s15_itemstack_isCorrectToolForDrops", "t11-itemstack-tool"),
    ("P65_s15_recipe_getRemainingItems", "t11-recipe-remainder"),
    ("P66_s15_levelchunk_getBlockEntity_removed", "t11-levelchunk-be"),
    ("P67a_s15_structuresfix_getStructureConversion", "t11-structures-fix"),
    ("P67b_s15_structuresfix_checkStructureNamespace", "t11-structures-fix"),
]

JAVA_SOURCE = """import io.github.lijiahua1024.rotcennoc.verifier.mutator.ForgeMutator;
import io.github.lijiahua1024.rotcennoc.verifier.setup.ForgeEnvSetup;
import java.nio.file.Path;

public class MutateMain {
    public static void main(String[] args) throws Exception {
        Path repo = Path.of(args[0]).toAbsolutePath().normalize();
        String id = args[1];
        Path outDir = Path.of(args[2]);
        ForgeEnvSetup env = new ForgeEnvSetup(repo);
        env.ensureForgeServerInstalled();
        ForgeMutator mutator = new ForgeMutator(env);
        ForgeMutator.MutationSpec spec = ForgeMutator.loadCatalog(repo.resolve("verifier/mutations.json"))
                .stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow();
        ForgeMutator.MutatedBuild built = mutator.build(spec, outDir);
        System.out.println(built.mutatedServerJar().toAbsolutePath());
    }
}
"""


def overlay(src, dst, mutated):
    if dst.exists():
        shutil.rmtree(dst)
    shutil.copytree(src, dst, copy_function=os.link)
    target = dst / "net" / "minecraftforge" / "forge" / FORGE_FULL / ("forge-%s-server.jar" % FORGE_FULL)
    target.unlink()
    shutil.copyfile(mutated, target)


def fresh_server_dir(run_dir, cases_doc, mutated):
    if run_dir.exists():
        shutil.rmtree(run_dir)
    (run_dir / "mods").mkdir(parents=True)
    for jar in (TESTMOD_JAR, HARNESS_JAR):
        shutil.copyfile(jar, run_dir / "mods" / jar.name)
    (run_dir / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    properties = {"online-mode": "false", "server-port": "0", "level-name": "world", "max-tick-time": "-1",
                  "enable-status": "false", "sync-chunk-writes": "true", **cases_doc["server"]}
    (run_dir / "server.properties").write_text("".join("%s=%s\n" % (k, v) for k, v in properties.items()),
                                                encoding="utf-8")
    config = {"format": 1, "outDir": TRACE_SUBDIR, "scenarios": cases_doc["scenarios"]}
    (run_dir / CASE_FILE).write_text(json.dumps(config), encoding="utf-8")
    overlay(CACHE / "forge-server" / "libraries", run_dir / "libraries", mutated)


def run_mutated(mutated, cases_doc, qid, work):
    run_dir = work / "run"
    trace_dir = work / "traces"
    trace_dir.mkdir(parents=True, exist_ok=True)
    fresh_server_dir(run_dir, cases_doc, mutated)
    args_file = "win_args.txt" if is_windows() else "unix_args.txt"
    cmd = [java17_exe(), "-Xmx2G", *jvm_thread_limit_args(default_max_threads()),
           "@libraries/net/minecraftforge/forge/%s/%s" % (FORGE_FULL, args_file), "nogui"]
    code, timed_out, wall_ms, _ = run_proc("judge-mut", cmd, run_dir, trace_dir / "server.log", 240)
    source = run_dir / TRACE_SUBDIR / (qid + ".jsonl")
    if source.is_file():
        shutil.copyfile(source, trace_dir / (qid + ".jsonl"))
    return {"exitCode": code, "timedOut": timed_out, "hasTrace": (trace_dir / (qid + ".jsonl")).is_file()}


def main():
    seed = int(os.environ["SEED"])
    prepare(with_patches=False)
    subprocess.run(["./gradlew", "--no-daemon", ":verifier:installDist"], check=True)
    lib_dir = ROOT / "verifier/build/install/verifier/lib"
    if not lib_dir.is_dir():
        lib_dir = ROOT / "verifier/build/install/artynis-rotcennoc-verifier/lib"
    source_file = Path("/tmp/MutateMain.java")
    source_file.write_text(JAVA_SOURCE, encoding="utf-8")
    Path("/tmp/mutate").mkdir(parents=True, exist_ok=True)
    subprocess.run(["javac", "-cp", str(lib_dir / "*"), "-d", "/tmp/mutate", str(source_file)], check=True)
    clean_dir = Path(".cache/clean/clean-traces")
    only = os.environ.get("MUT_ONLY", "")
    mutations = [m for m in MUTATIONS if not only or m[0] == only]
    results = []
    for mid, qid in mutations:
        work = (Path(".cache/judge/mut") / mid).resolve()
        if work.exists():
            shutil.rmtree(work)
        work.mkdir(parents=True)
        cases_doc = build_cases(load_questions(qid), seed)
        write_json(work / "cases.json", cases_doc)
        proc = subprocess.run(["java", "-cp", "/tmp/mutate:" + str(lib_dir / "*"), "MutateMain", str(ROOT), mid,
                               str(work / "build")], capture_output=True, text=True)
        if proc.returncode != 0:
            results.append({"mutation": mid, "question": qid, "ok": False,
                            "reason": "mutate failed: " + (proc.stdout + proc.stderr)[-800:]})
            print(json.dumps(results[-1]))
            continue
        mutated = Path(proc.stdout.strip().splitlines()[-1])
        run_info = run_mutated(mutated, cases_doc, qid, work)
        clean_q = work / "clean-q"
        clean_q.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(clean_dir / (qid + ".jsonl"), clean_q / (qid + ".jsonl"))
        cmp_dir = work / "cmp"
        cmp_dir.mkdir(parents=True, exist_ok=True)
        verdicts = _compare([qid], clean_q, work / "traces", cmp_dir) if run_info["hasTrace"] else []
        verdict = verdicts[0] if verdicts else {}
        entry = {"mutation": mid, "question": qid, "ok": verdict.get("outcome") == "FAIL", "run": run_info,
                 "compare": {k: verdict.get(k) for k in ("scenario", "outcome", "cause")},
                 "detail": (verdict.get("detail") or "")[:400]}
        results.append(entry)
        print(json.dumps(entry))
    write_json(Path(".cache/judge/mutation-result-%d.json" % seed),
               {"seed": seed, "results": results, "allOk": all(r["ok"] for r in results)})
    if not all(r["ok"] for r in results):
        sys.exit(1)


if __name__ == "__main__":
    main()
