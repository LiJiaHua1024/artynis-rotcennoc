"""Condition 2: revert one question's implementation and require the random inputs to differ (10 seeds)."""
import difflib
import json
import os
import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path.cwd()
sys.path.insert(0, str(ROOT / "tools"))
from judge_lib.common import build_cases, load_questions, read_json, write_json
from judge_lib.gates.random_input import _compare

P = "patches/src/main/java/io/github/lijiahua1024/rotcennoc/patches/"
REVERTS = {
    "t11-loot-ctor": [(P + "mixin/LootTableMixin.java", "    public void addPool(LootPool pool) {")],
    "t11-loot-freeze": [(P + "mixin/LootTableMixin.java", "    public void freeze() {")],
    "t11-loot-get-pool": [(P + "mixin/LootTableMixin.java", "    public LootPool getPool(String name) {")],
    "t11-loot-remove-pool": [(P + "mixin/LootTableMixin.java", "    public LootPool removePool(String name) {")],
    "t11-tagfile-remove": [
        (P + "mixin/TagFileConflictMixin.java",
         "            List<TagEntry> entries, boolean replace, List<TagEntry> remove, CallbackInfo ci) {"),
        (P + "mixin/TagFileConflictMixin.java",
         "    public void artynis$setRemovals(List<TagEntry> forgeRemove, List<TagEntry> fabricRemove) {")],
    "t11-furnace-is-fuel": [(P + "mixin/AbstractFurnaceConflictMixin.java",
                             "    private static void artynis$isFuel(ItemStack stack, CallbackInfoReturnable<Boolean> cir) {")],
    "t11-furnace-burn-duration": [(P + "mixin/AbstractFurnaceConflictMixin.java",
                                   "    private void artynis$getBurnDuration(ItemStack fuel, CallbackInfoReturnable<Integer> cir) {")],
    "t11-brewing-brew": [
        (P + "mixin/BrewingStandConflictMixin.java", "        ARTYNIS_BREW_STEP.set(0);"),
        (P + "mixin/BrewingStandConflictMixin.java", "        int step = ARTYNIS_BREW_STEP.get();"),
        (P + "mixin/BrewingStandConflictMixin.java", "        ItemStack ingredient = items.get(3);"),
        (P + "mixin/BrewingStandConflictMixin.java", "        ItemStack forgeRem = ARTYNIS_BREW_FORGE_REM.get();")],
    "t11-hopper-suck": [(P + "mixin/HopperConflictMixin.java",
                         "    private static void artynis$extractHook(Level level, Hopper hopper, CallbackInfoReturnable<Boolean> cir) {")],
    "t11-serverplayer-sleep": [(P + "mixin/ServerPlayerConflictMixin.java",
                                "        Player.BedSleepingProblem ret = ForgeRuntimeBridge.onPlayerSleepInBed(")],
    "t11-structures-fix": [(P + "mixin/StructuresFixConflictMixin.java",
                            "        String s = pair.getFirst().asString(\"UNKNOWN\").toLowerCase(Locale.ROOT);")],
    "t11-entity-dimension": [(P + "mixin/EntityConflictMixin.java",
                              "    private void artynis$changeDimension(ServerLevel destination, CallbackInfoReturnable<Entity> cir) {")],
    "t11-living-bed-orientation": [(P + "mixin/LivingEntityConflictMixin.java",
                                    "    private void artynis$getForgeBedOrientation(CallbackInfoReturnable<Direction> cir) {")],
    "t11-living-start-sleeping": [(P + "mixin/LivingEntityConflictMixin.java",
                                   "    private void artynis$setForgeBedOccupied(BlockPos pos, CallbackInfo ci) {")],
    "t11-player-tick": [
        (P + "mixin/PlayerConflictMixin.java", "    private void artynis$onPlayerPreTick(CallbackInfo ci) {"),
        (P + "mixin/PlayerConflictMixin.java", "    private void artynis$pushSleepingTimeCheck(CallbackInfo ci) {"),
        (P + "mixin/PlayerConflictMixin.java", "        ForgeRuntimeBridge.onPlayerPostTick((Player) (Object) this);")],
    "t11-bucket-sound": [
        (P + "mixin/BucketItemConflictMixin.java", "        if (this.content == null) {"),
        (P + "mixin/BucketItemConflictMixin.java", "        if (KernelConfig.isEnabled() && this.content != null) {")],
    "t11-itemstack-tool": [(P + "mixin/ItemStackConflictMixin.java",
                            "        boolean fabricOrVanilla = cir.getReturnValueZ();")],
    "t11-recipe-remainder": [(P + "mixin/RecipeConflictMixin.java",
                              "        NonNullList<ItemStack> result = cir.getReturnValue();")],
    "t11-levelchunk-be": [(P + "mixin/LevelChunkConflictMixin.java", "        int depth = state[0] - 1;")],
}


def git_show(path):
    return subprocess.run(["git", "show", "HEAD:" + path], capture_output=True, text=True, check=True).stdout


def build_patch(qid):
    files = {}
    originals = {}
    for path, old in REVERTS[qid]:
        if path not in files:
            files[path] = originals[path] = git_show(path)
        text = files[path]
        if text.count(old) != 1:
            raise SystemExit("anchor count %d for %r in %s" % (text.count(old), old, path))
        stripped = old.strip()
        if stripped.startswith(("private ", "public ")) or stripped.startswith("List<TagEntry> entries"):
            new = old + "\n        if (true) { return; }"
        elif "ARTYNIS_BREW_STEP.get()" in old:
            new = "        if (true) { return PotionBrewing.mix(ingredient, input); }\n" + old
        elif "KernelConfig.isEnabled() && this.content != null" in old:
            new = ("        if (true) {\n            level.playSound(player, pos, sound, source, volume, pitch);\n"
                   "            return;\n        }\n" + old)
        else:
            new = "        if (true) { return; }\n" + old
        files[path] = text.replace(old, new, 1)
    parts = []
    for path, content in files.items():
        diff = difflib.unified_diff(originals[path].splitlines(keepends=True), content.splitlines(keepends=True),
                                    fromfile="a/" + path, tofile="b/" + path)
        parts.append("diff --git a/%s b/%s\n" % (path, path) + "".join(diff))
    return "".join(parts)


def main():
    qid = os.environ["QUESTION"]
    patch_file = Path(".cache/judge/revert.patch")
    patch_file.parent.mkdir(parents=True, exist_ok=True)
    patch_file.write_text(build_patch(qid), encoding="utf-8")
    results = []
    for seed in range(1, 11):
        plan_dir = Path(".cache/judge/revert-plan-%d" % seed)
        write_json(plan_dir / "cases.json", build_cases(load_questions(qid), seed))
        work = Path(".cache/judge/revert-work-%d" % seed)
        proc = subprocess.run([sys.executable, "tools/judge.py", "actual", "--plan", str(plan_dir),
                               "--out", str(work), "--patch", str(patch_file), "--isolate", "docker"], cwd=ROOT)
        status = read_json(work / "status.json") if (work / "status.json").is_file() else {}
        run = status.get("run") or {}
        gates = {g["gate"]: g["status"] for g in status.get("gates", [])}
        entry = {"seed": seed, "actualExit": proc.returncode, "gates": gates,
                 "reachedHarness": bool(run.get("reachedHarness"))}
        if not run.get("reachedHarness"):
            entry["ok"] = False
            entry["reason"] = "boot or build failed: " + json.dumps(status)[:500]
        else:
            clean_file = Path(".cache/clean-all/clean-forge-%d/%s.jsonl" % (seed, qid))
            clean_q = work / "clean-q"
            clean_q.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(clean_file, clean_q / (qid + ".jsonl"))
            verdicts = _compare([qid], clean_q, work / "actual", work / "cmp")
            verdict = verdicts[0] if verdicts else {}
            entry["compare"] = {k: verdict.get(k) for k in ("scenario", "outcome", "cause")}
            entry["detail"] = (verdict.get("detail") or "")[:400]
            entry["ok"] = verdict.get("outcome") == "FAIL"
        results.append(entry)
        print(json.dumps(entry))
    write_json(Path(".cache/judge/revert-result.json"),
               {"question": qid, "results": results, "allOk": all(e["ok"] for e in results)})
    if not all(e["ok"] for e in results):
        sys.exit(1)


if __name__ == "__main__":
    main()
