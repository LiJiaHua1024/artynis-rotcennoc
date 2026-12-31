"""Unit tests for the judge (tools/judge.py) that need no game."""

from __future__ import annotations

import json
import random
import sys
import unittest
from pathlib import Path

TOOLS_DIR = Path(__file__).resolve().parent
if str(TOOLS_DIR) not in sys.path:
    sys.path.insert(0, str(TOOLS_DIR))

from judge_lib import cases, common, compose, gates
from judge_lib.gates import coverage, error_diff, fabric_parity, fixed_scenario, forge_revert, random_input, scope


class CaseGeneratorTest(unittest.TestCase):
    def setUp(self):
        self.questions = common.load_questions("all")

    def test_questions_point_at_real_files_and_scenarios(self):
        scenarios = (common.ROOT / "verifier" / "scenarios.txt").read_text(encoding="utf-8").split()
        mutations = {m["id"] for m in common.read_json(common.ROOT / "verifier" / "mutations.json")}
        self.assertEqual(28, len(self.questions))
        regression_only = []
        for question in self.questions:
            for path in question["files"] + question["sharedFiles"]:
                self.assertTrue((common.ROOT / path).is_file(), path)
            for scenario in question["fixedScenarios"]:
                self.assertIn(scenario, scenarios)
            if question.get("regressionOnly"):
                regression_only.append(question["id"])
                self.assertEqual([], question["files"])
                self.assertEqual([], question["sharedFiles"])
                self.assertEqual([], question.get("mutations", []))
            elif question["files"]:
                self.assertTrue(question.get("mutations"), question["id"])
            for mid in question.get("mutations", []):
                self.assertIn(mid, mutations, f"{question['id']}: {mid}")
            self.assertIn(question.get("fabricGroup"), ("g1", "g2", "g3", "g4"))
        self.assertEqual(
            ["t11-loot-random-items", "t11-loot-serializer", "t11-loot-validate"],
            sorted(regression_only),
        )

    def test_same_seed_same_cases_other_seed_other_cases(self):
        first = common.build_cases(self.questions, 1234)
        self.assertEqual(first, common.build_cases(self.questions, 1234))
        second = common.build_cases(self.questions, 1235)
        for a, b in zip(first["scenarios"], second["scenarios"]):
            self.assertNotEqual(a["cases"], b["cases"], a["name"])

    def test_case_file_does_not_carry_the_seed(self):
        seed = 7_345_108_912_233_445_566
        self.assertNotIn(str(seed), json.dumps(common.build_cases(self.questions, seed)))

    def test_level_seeds_fit_a_java_long(self):
        for scenario in common.build_cases(self.questions, 99)["scenarios"]:
            for case in scenario["cases"]:
                self.assertTrue(0 <= case["levelSeed"] < 2 ** 63)

    def test_required_destroy_block_situations_always_appear(self):
        for seed in range(20):
            found = common.build_cases(common.load_questions("t11-destroy-block"), seed)["scenarios"][0]["cases"]
            self.assertTrue(any(c["gameType"] == "adventure" and c["breakEvent"]["action"] == "uncancel"
                                and "canDestroy" not in c["tool"] for c in found))
            self.assertTrue(any(c["block"] in cases._GAME_MASTER_BLOCKS for c in found))
            self.assertTrue(any(c["gameType"] == "creative" and c["hooks"]["destroyedFalse"] for c in found))
            self.assertTrue(any(c["tool"].get("damageLeft") == 1 for c in found))
            # A test block harvested for real, so playerDestroy and popExperience are reachable.
            self.assertTrue(any(c["block"] == cases.TEST_BLOCK and c["gameType"] == "survival"
                                and c["hooks"] == {"startBreakCancel": False, "canHarvest": True,
                                                   "destroyedFalse": False}
                                and c["breakEvent"]["action"] == "setExp" and c["harvestCheck"] is None
                                for c in found))
            self.assertTrue(any(c["block"] in cases._GAME_MASTER_BLOCKS and c["gameType"] == "creative"
                                and c["op"] is True for c in found))

    def test_task21_expanded_strata_always_appear(self):
        for seed in range(20):
            rng = random.Random(seed)
            arena = cases.rand_arena(rng)
            ft = cases.furnace_tick(random.Random(seed), 48, arena)
            self.assertTrue(any(c["input"]["item"] == "minecraft:air" and c["litTime"] > 0 for c in ft))
            self.assertTrue(any(c["input"]["item"] == "minecraft:wet_sponge" and c["fuel"]["item"] == "minecraft:air"
                                for c in ft))
            am = cases.attr_modifiers(random.Random(seed), 40, arena)
            self.assertTrue(any(c["item"] == "minecraft:stick" and c["noTag"] is True for c in am))
            ed = cases.entity_dimension(random.Random(seed), 24, arena)
            self.assertTrue(any(c["source"] == "end" and c["dest"] == "overworld" and not c["cancel"] for c in ed))
            bs = cases.bucket_sound(random.Random(seed), 24, arena)
            self.assertTrue(any(c["kind"] == "empty" for c in bs))

    def test_positions_stay_in_a_per_judging_arena(self):
        first = common.build_cases(self.questions, 1)["scenarios"]
        second = common.build_cases(self.questions, 2)["scenarios"]
        positional = [(a, b) for a, b in zip(first, second) if a["generator"] in cases.POSITIONAL]
        self.assertEqual(12, len(positional))
        for a, b in positional:
            self.assertNotEqual(a["arena"], b["arena"])
            for case in a["cases"]:
                if "pos" in case:
                    x, y, z = case["pos"]
                    self.assertLessEqual(abs(x - a["arena"]["x"]), cases.ARENA_RADIUS)
                    self.assertLessEqual(abs(z - a["arena"]["z"]), cases.ARENA_RADIUS)
                    self.assertTrue(-64 <= y < 319)

    def test_tag_cases_only_require_tags_of_lower_index(self):
        for seed in range(20):
            found_missing_with_remove = False
            for case in cases.tag_load(random.Random(seed), 24, cases.rand_arena(random.Random(seed))):
                defined = {tag for pack in case["packs"] for tag in pack["files"]}
                has_req_missing = False
                has_remove = False
                for pack in case["packs"]:
                    for tag, body in pack["files"].items():
                        index = int(tag.rsplit("_", 1)[1])
                        if body.get("remove"):
                            has_remove = True
                        for value in body["values"]:
                            if isinstance(value, str) and value.startswith("#"):
                                target = value.split(":", 1)[1]
                                self.assertIn(target, defined)
                                self.assertLess(int(target.rsplit("_", 1)[1]), index)
                            elif isinstance(value, str) and (":" + case["missingPrefix"]) in value:
                                has_req_missing = True
                if has_req_missing:
                    self.assertTrue(has_remove)
                    found_missing_with_remove = True
            self.assertTrue(found_missing_with_remove)

    def test_unknown_question_is_refused(self):
        with self.assertRaises(ValueError):
            common.load_questions("t11-nothing")


class VerdictTest(unittest.TestCase):
    def test_gate_order_is_source_build_judge(self):
        self.assertEqual(
            [
                "submission", "scope", "build", "forbidden", "boot",
                "random-input", "coverage", "fixed-scenario", "forge-revert", "fabric-parity", "error-diff",
            ],
            [g.NAME for g in gates.discover()],
        )

    def test_overall(self):
        ok = common.gate_result("a", common.PASS, "")
        self.assertEqual(common.PASS, common.overall([ok], ["a"]))
        self.assertEqual(common.INVALID, common.overall([ok], ["a", "b"]))
        self.assertEqual(common.REJECT, common.overall([ok, common.gate_result("b", common.REJECT, "")], ["a", "b"]))
        self.assertEqual(common.INVALID, common.overall([common.gate_result("a", common.INVALID, "")], ["a"]))

    def test_only_product_sources_are_taken(self):
        raw = "\n".join([
            ":100644 100644 aaa bbb M\tpatches/src/main/java/A.java",
            ":000000 100644 000 bbb A\tpatches/build.gradle",
            ":100644 100644 aaa bbb M\tverifier/rules.json",
            ":000000 120000 000 bbb A\tpatches/src/main/java/Link.java",
        ])
        bad = compose.forbidden_paths(raw)
        self.assertEqual(3, len(bad))
        self.assertTrue(all(not entry.startswith("patches/src/main/java/A.java") for entry in bad))

    def test_failing_case_is_read_from_the_difference(self):
        detail = ('Channel server, entry 3: data/x: 1 became 2\n  previous: line 3, tick 0, return:y {"case":1}\n'
                  '  forge:    line 4, tick 0, return:y {"x":1,"case":2}\n  actual:   line 4 {"x":2,"case":2}')
        self.assertEqual(2, random_input.failing_case(detail))


class ScopeGateTest(unittest.TestCase):
    def setUp(self):
        self.all_questions = common.load_questions("all")
        self.loot = common.load_questions("t11-loot-add-pool")
        self.destroy = common.load_questions("t11-destroy-block")

    def test_allows_question_file_and_new_q_dir_and_mixins_append(self):
        new_helper = (
            "patches/src/main/java/io/github/lijiahua1024/rotcennoc/patches/"
            "q/t11destroyblock/DestroyHelper.java"
        )
        new_mixin = (
            "patches/src/main/java/io/github/lijiahua1024/rotcennoc/patches/"
            "mixin/q/t11destroyblock/ExtraDestroyMixin.java"
        )
        raw = "\n".join([
            ":100644 100644 aaa bbb M\tpatches/src/main/java/io/github/lijiahua1024/rotcennoc/patches/mixin/ServerPlayerGameModeConflictMixin.java",
            f":000000 100644 000 bbb A\t{new_helper}",
            f":000000 100644 000 bbb A\t{new_mixin}",
            f":100644 100644 aaa bbb M\t{scope.MIXINS_JSON}",
        ])
        old_m = json.dumps({
            "required": True, "package": "io.github.lijiahua1024.rotcennoc.patches.mixin",
            "mixins": ["ServerPlayerGameModeConflictMixin"], "client": [], "server": [],
            "injectors": {"defaultRequire": 1},
        })
        new_m = json.dumps({
            "required": True, "package": "io.github.lijiahua1024.rotcennoc.patches.mixin",
            "mixins": ["ServerPlayerGameModeConflictMixin", "q.t11destroyblock.ExtraDestroyMixin"],
            "client": [], "server": [], "injectors": {"defaultRequire": 1},
        })
        res = scope.check_raw_diff(raw, self.destroy, self.destroy, self.all_questions,
                                   mixins_old_text=old_m, mixins_new_text=new_m)
        self.assertEqual([], res["outside"])
        self.assertEqual([], res["rejudge"])
        self.assertEqual([], res["missingRejudge"])

    def test_shared_mixin_in_files_triggers_rejudge_of_siblings(self):
        raw = ":100644 100644 aaa bbb M\tpatches/src/main/java/io/github/lijiahua1024/rotcennoc/patches/mixin/LootTableMixin.java"
        res_single = scope.check_raw_diff(raw, self.loot, self.loot, self.all_questions)
        self.assertEqual([], res_single["outside"])
        self.assertEqual(
            ["t11-loot-add-pool", "t11-loot-ctor", "t11-loot-freeze", "t11-loot-get-pool", "t11-loot-remove-pool"],
            res_single["rejudge"],
        )
        self.assertEqual(
            ["t11-loot-ctor", "t11-loot-freeze", "t11-loot-get-pool", "t11-loot-remove-pool"],
            res_single["missingRejudge"],
        )

    def test_regression_only_question_rejects_submissions_including_q_dir(self):
        reg_only = common.load_questions("t11-loot-random-items")
        raw = (
            ":000000 100644 000 bbb A\t"
            "patches/src/main/java/io/github/lijiahua1024/rotcennoc/patches/q/t11lootrandomitems/Bypass.java"
        )
        res = scope.check_raw_diff(raw, reg_only, reg_only, self.all_questions, explicit_request=True)
        self.assertTrue(any("regression-only" in e for e in res["outside"]))
        self.assertTrue(any("Bypass.java" in e for e in res["outside"]))

    def test_rejects_other_question_delete_mode_and_bad_mixins_json(self):
        raw = "\n".join([
            ":100644 100644 aaa bbb M\tpatches/src/main/java/io/github/lijiahua1024/rotcennoc/patches/mixin/ServerPlayerGameModeConflictMixin.java",
            ":100644 000000 aaa 000 D\tpatches/src/main/java/io/github/lijiahua1024/rotcennoc/patches/mixin/LootTableMixin.java",
            ":100644 100755 aaa bbb M\tpatches/src/main/java/io/github/lijiahua1024/rotcennoc/patches/mixin/LootTableMixin.java",
            f":100644 100644 aaa bbb M\t{scope.MIXINS_JSON}",
        ])
        old_m = json.dumps({
            "required": True, "package": "io.github.lijiahua1024.rotcennoc.patches.mixin",
            "mixins": ["LootTableMixin"], "client": [], "server": [], "injectors": {"defaultRequire": 1},
        })
        new_m = json.dumps({
            "required": True, "package": "io.github.lijiahua1024.rotcennoc.patches.mixin",
            "mixins": ["LootTableMixin", "SomeExistingMixin"], "client": [], "server": [],
            "injectors": {"defaultRequire": 0},
        })
        res = scope.check_raw_diff(raw, self.loot, self.loot, self.all_questions,
                                   mixins_old_text=old_m, mixins_new_text=new_m)
        self.assertGreaterEqual(len(res["outside"]), 5)

    def test_shared_file_triggers_rejudge_for_all_sharing_questions(self):
        raw = ":100644 100644 aaa bbb M\tpatches/src/main/java/io/github/lijiahua1024/rotcennoc/patches/bridge/ForgeRuntimeBridge.java"
        res_single = scope.check_raw_diff(raw, self.destroy, self.destroy, self.all_questions)
        self.assertEqual([], res_single["outside"])
        sharing = sorted(q["id"] for q in self.all_questions
                         if raw.split("	")[1] in q["sharedFiles"])
        self.assertGreater(len(sharing), 1)
        self.assertEqual(sharing, res_single["rejudge"])
        self.assertEqual([q for q in sharing if q != "t11-destroy-block"], res_single["missingRejudge"])

        res_all = scope.check_raw_diff(raw, self.destroy, self.all_questions, self.all_questions)
        self.assertEqual([], res_all["outside"])
        self.assertEqual([], res_all["missingRejudge"])


class ForbiddenGateTest(unittest.TestCase):
    def test_rules_file_has_required_sections(self):
        rules = common.read_json(common.ROOT / "verifier" / "gates" / "forbidden-calls.json")
        for key in ("forbiddenOwners", "forbiddenMembers", "forbiddenStringConstants",
                    "allowedMixinTargetPrefixes", "allowedBootstraps", "bridgeException"):
            self.assertIn(key, rules)
            self.assertTrue(rules[key], key)


class CoverageGateTest(unittest.TestCase):
    def setUp(self):
        self.loot = common.load_questions("t11-loot-add-pool")

    def test_forge_uncovered_is_invalid_and_submission_uncovered_is_reject(self):
        forge_full = {"side": "forge", "methods": [{
            "key": "net/minecraft/world/level/storage/loot/LootTable#addPool(Lnet/minecraft/world/level/storage/loot/LootPool;)V",
            "hit": True,
            "branches": [{"index": 0, "opcode": "IFEQ", "taken": True, "notTaken": True}],
        }]}
        forge_gap = {"side": "forge", "methods": [{
            "key": "net/minecraft/world/level/storage/loot/LootTable#addPool(Lnet/minecraft/world/level/storage/loot/LootPool;)V",
            "hit": True,
            "branches": [{"index": 0, "opcode": "IFEQ", "taken": True, "notTaken": False}],
        }]}
        actual_full = {"side": "actual", "methods": [{
            "key": "net/minecraft/class_52#addPool(Lnet/minecraft/class_55;)V",
            "mixin": "io.github.lijiahua1024.rotcennoc.patches.mixin.LootTableMixin",
            "hit": True,
            "branches": [
                {"index": 0, "opcode": "IFEQ", "exempt": "KernelConfig.isEnabled", "taken": False, "notTaken": True},
                {"index": 1, "opcode": "IFNE", "taken": True, "notTaken": True},
            ],
        }]}
        actual_gap = {"side": "actual", "methods": [{
            "key": "net/minecraft/class_52#addPool(Lnet/minecraft/class_55;)V",
            "mixin": "io.github.lijiahua1024.rotcennoc.patches.mixin.LootTableMixin",
            "hit": True,
            "branches": [{"index": 0, "opcode": "IFNE", "taken": True, "notTaken": False}],
        }]}

        self.assertEqual(common.PASS, coverage.analyze_coverage(self.loot, forge_full, actual_full)["status"])
        self.assertEqual(common.INVALID, coverage.analyze_coverage(self.loot, forge_gap, actual_full)["status"])
        self.assertEqual(common.REJECT, coverage.analyze_coverage(self.loot, forge_full, actual_gap)["status"])

    def test_approved_uncovered_entry_is_honored(self):
        q = [{**self.loot[0], "uncovered": [{"method": "addPool", "index": 0, "reason": "reviewed"}]}]
        forge_full = {"side": "forge", "methods": [{
            "key": "net/minecraft/world/level/storage/loot/LootTable#addPool(Lnet/minecraft/world/level/storage/loot/LootPool;)V",
            "hit": True, "branches": [],
        }]}
        actual_gap = {"side": "actual", "methods": [{
            "key": "net/minecraft/class_52#addPool(Lnet/minecraft/class_55;)V",
            "mixin": "io.github.lijiahua1024.rotcennoc.patches.mixin.LootTableMixin",
            "hit": True,
            "branches": [{"index": 0, "opcode": "IFNE", "taken": True, "notTaken": False}],
        }]}
        self.assertEqual(common.PASS, coverage.analyze_coverage(q, forge_full, actual_gap)["status"])

    def test_merge_coverage_docs_normalizes_mixin_prefix_and_ors_edges(self):
        primary = {"side": "actual", "methods": [{
            "key": "net/minecraft/class_3225#handler$zbk000$artynis$destroyBlock(Lnet/minecraft/class_2338;)V",
            "mixin": "io.github.lijiahua1024.rotcennoc.patches.mixin.ServerPlayerGameModeConflictMixin",
            "hit": True,
            "calledBy": ["method_14266(Lnet/minecraft/class_2338;)Z"],
            "branches": [{"index": 0, "opcode": "IFNE", "taken": True, "notTaken": False}],
        }]}
        secondary = {"side": "actual", "methods": [{
            "key": "net/minecraft/class_3225#handler$zff000$artynis$destroyBlock(Lnet/minecraft/class_2338;)V",
            "mixin": "io.github.lijiahua1024.rotcennoc.patches.mixin.ServerPlayerGameModeConflictMixin",
            "hit": True,
            "calledBy": ["method_14266(Lnet/minecraft/class_2338;)Z"],
            "branches": [{"index": 0, "opcode": "IFNE", "taken": False, "notTaken": True}],
        }]}
        merged = coverage.merge_coverage_docs(primary, secondary)
        self.assertEqual(1, len(merged["methods"]))
        b = merged["methods"][0]["branches"][0]
        self.assertTrue(b["taken"] and b["notTaken"])

    def test_shared_mixin_attribution_isolates_siblings_and_catches_orphans(self):
        q_tool = common.load_questions("t11-itemstack-tool")
        q_attr = common.load_questions("t11-attr-modifiers")
        forge_doc = {"side": "forge", "methods": [
            {
                "key": "net/minecraft/world/item/ItemStack#m_41735_(Lnet/minecraft/world/level/block/state/BlockState;)Z",
                "targets": ["net/minecraft/world/item/ItemStack#m_41735_"],
                "hit": True, "branches": [],
            },
            {
                "key": "net/minecraft/world/item/ItemStack#m_41638_(Lnet/minecraft/world/entity/EquipmentSlot;)Lcom/google/common/collect/Multimap;",
                "targets": ["net/minecraft/world/item/ItemStack#m_41638_"],
                "hit": True,
                "branches": [{"index": 0, "opcode": "IFEQ", "taken": True, "notTaken": False}],
            },
        ]}
        actual_doc = {"side": "actual", "methods": [
            {
                "key": "net/minecraft/class_1799#handler$zbb000$applyTool(Lnet/minecraft/class_2680;)V",
                "mixin": "io.github.lijiahua1024.rotcennoc.patches.mixin.ItemStackConflictMixin",
                "calledBy": ["method_7951(Lnet/minecraft/class_2680;)Z"],
                "hit": True,
                "branches": [{"index": 0, "opcode": "IFEQ", "taken": True, "notTaken": True}],
            },
            {
                "key": "net/minecraft/class_1799#handler$zbb000$applyAttr(Lnet/minecraft/class_1304;)V",
                "mixin": "io.github.lijiahua1024.rotcennoc.patches.mixin.ItemStackConflictMixin",
                "calledBy": ["method_7926(Lnet/minecraft/class_1304;)Lcom/google/common/collect/Multimap;"],
                "hit": True,
                "branches": [{"index": 0, "opcode": "IFEQ", "taken": True, "notTaken": False}],
            },
        ]}
        # t11-itemstack-tool must PASS even though sibling t11-attr-modifiers has uncovered Forge + Actual branches.
        res_tool = coverage.analyze_coverage(q_tool, forge_doc, actual_doc)
        self.assertEqual(common.PASS, res_tool["status"])
        res_attr = coverage.analyze_coverage(q_attr, forge_doc, actual_doc)
        self.assertEqual(common.REJECT, res_attr["status"])

        # An uncalled orphan helper in the shared Mixin must still be caught on t11-itemstack-tool.
        with_orphan = {**actual_doc, "methods": actual_doc["methods"] + [{
            "key": "net/minecraft/class_1799#artynis$orphanHelper()V",
            "mixin": "io.github.lijiahua1024.rotcennoc.patches.mixin.ItemStackConflictMixin",
            "hit": False,
            "branches": [],
        }]}
        res_orphan = coverage.analyze_coverage(q_tool, forge_doc, with_orphan)
        self.assertEqual(common.REJECT, res_orphan["status"])


class ForgeRevertGateTest(unittest.TestCase):
    def _split_and_specs(self):
        split_doc = common.read_json(common.ROOT / "verifier" / "split" / "questions.json")
        specs = common.read_json(common.ROOT / "verifier" / "mutations.json")
        return split_doc, {s["id"]: s for s in specs}

    def test_all_questions_cover_every_split_change(self):
        split_doc, specs = self._split_and_specs()
        questions = common.load_questions("all")
        completeness = forge_revert.check_completeness(questions, split_doc, specs)
        failed = {qid: r for qid, r in completeness.items() if r["status"] != common.PASS}
        self.assertEqual({}, failed)
        self.assertEqual(len(questions), len(completeness))

    def test_deleting_a_revert_entry_is_invalid(self):
        split_doc, specs = self._split_and_specs()
        q = common.load_questions("t11-destroy-block")
        damaged = [dict(q[0], mutations=[m for m in q[0]["mutations"] if m != "P03_s02_onBlockBreakEvent"])]
        completeness = forge_revert.check_completeness(damaged, split_doc, specs)
        self.assertEqual(common.INVALID, completeness["t11-destroy-block"]["status"])
        self.assertEqual("MISSING_REVERT_ENTRY", completeness["t11-destroy-block"]["cause"])
        self.assertIn("ServerPlayerGameMode.java.patch#4.1", completeness["t11-destroy-block"]["detail"])
        report = {"details": [
            {"id": m, "expectedCatchable": True, "ok": True, "outcome": "FAIL", "cause": "VALUE"}
            for m in damaged[0]["mutations"]
        ]}
        evaluated = forge_revert.evaluate_report(damaged, report, {}, completeness)
        self.assertEqual(common.INVALID, evaluated["status"])
        self.assertEqual("MISSING_REVERT_ENTRY", evaluated["questions"]["t11-destroy-block"]["cause"])

    def test_unobservable_entry_needs_reason_and_cannot_duplicate_a_revert(self):
        split_doc, specs = self._split_and_specs()
        base_q = common.load_questions("t11-loot-validate")[0]
        no_reason = [dict(base_q, unobservableChanges=[{"change": base_q["unobservableChanges"][0]["change"], "reason": ""}])]
        res = forge_revert.check_completeness(no_reason, split_doc, specs)
        self.assertEqual(common.INVALID, res["t11-loot-validate"]["status"])
        self.assertEqual("INVALID_COVERAGE_ENTRY", res["t11-loot-validate"]["cause"])
        dup_q = common.load_questions("t11-bucket-sound")[0]
        duplicated = [dict(dup_q, unobservableChanges=[{"change": "patches/net/minecraft/world/item/BucketItem.java.patch#7.1", "reason": "x"}])]
        res2 = forge_revert.check_completeness(duplicated, split_doc, specs)
        self.assertEqual(common.INVALID, res2["t11-bucket-sound"]["status"])

    def test_unknown_split_change_and_missing_mutation_definition_are_invalid(self):
        split_doc, specs = self._split_and_specs()
        specs = dict(specs)
        specs["P44_s11_loottable_ctor_mutable_pools"] = dict(specs["P44_s11_loottable_ctor_mutable_pools"],
                                                             splitChanges=["patches/nope.java.patch#1.1"])
        res = forge_revert.check_completeness(common.load_questions("t11-loot-ctor"), split_doc, specs)
        self.assertEqual(common.INVALID, res["t11-loot-ctor"]["status"])
        self.assertEqual("INVALID_COVERAGE_ENTRY", res["t11-loot-ctor"]["cause"])

    def test_missed_revert_is_invalid_not_reject(self):
        q = common.load_questions("t11-loot-add-pool")
        ok_rep = {"details": [
            {"id": m, "expectedCatchable": True, "ok": True, "outcome": "FAIL", "cause": "VALUE"}
            for m in q[0]["mutations"]
        ]}
        self.assertEqual(common.PASS, forge_revert.evaluate_report(q, ok_rep, {})["status"])

        bad_rep = {"details": [
            {"id": q[0]["mutations"][0], "expectedCatchable": True, "ok": False, "outcome": "PASS", "cause": "OK"},
            {"id": q[0]["mutations"][1], "expectedCatchable": True, "ok": True, "outcome": "FAIL", "cause": "VALUE"},
            {"id": q[0]["mutations"][2], "expectedCatchable": True, "ok": True, "outcome": "FAIL", "cause": "VALUE"},
        ]}
        self.assertEqual(common.INVALID, forge_revert.evaluate_report(q, bad_rep, {})["status"])

    def test_regression_only_passes_without_mutations(self):
        reg = common.load_questions("t11-loot-random-items")
        res = forge_revert.evaluate_report(reg, None, {})
        self.assertEqual(common.PASS, res["status"])
        self.assertEqual("REGRESSION_ONLY", res["questions"]["t11-loot-random-items"]["cause"])


class FixedScenarioD31Test(unittest.TestCase):
    def test_d31_fabric_priority_scenario_excluded_from_comparable_list(self):
        rc = common.load_questions("t11-registry-codecs")
        self.assertEqual(["s12b_registry_codecs"], fixed_scenario.unique_fixed_scenarios(rc))
        self.assertEqual([], fixed_scenario.comparable_fixed_scenarios(rc))
        all_q = common.load_questions("all")
        self.assertNotIn("s12b_registry_codecs", fixed_scenario.comparable_fixed_scenarios(all_q))
        self.assertIn("s12b_registry_codecs", fixed_scenario.unique_fixed_scenarios(all_q))


class FabricParityGateTest(unittest.TestCase):
    def test_pure_mismatch_rejects_and_pure_failure_is_invalid(self):
        q = common.load_questions("t11-loot-add-pool")
        pure_ok = {"g1": {"ok": True, "modify_calls": 1}}
        actual_ok = {"g1": {"ok": True, "modify_calls": 1}}
        actual_bad = {"g1": {"ok": False, "modify_calls": 0}}
        pure_bad = {"g1": {"ok": False, "modify_calls": 0}}

        self.assertEqual(common.PASS, fabric_parity.compare_records(q, pure_ok, actual_ok)["status"])
        self.assertEqual(common.REJECT, fabric_parity.compare_records(q, pure_ok, actual_bad)["status"])
        self.assertEqual(common.INVALID, fabric_parity.compare_records(q, pure_bad, actual_ok)["status"])


class ErrorDiffGateTest(unittest.TestCase):
    def test_normalizes_forge_and_fabric_error_headers_and_catches_extra(self):
        forge_lines = [
            "[29Dec2026 12:00:01.123] [Server thread/ERROR] [net.minecraft.tags.TagLoader/]: Couldn't load tag x:y",
        ]
        fabric_same = [
            "[12:00:02] [Server thread/ERROR]: Couldn't load tag x:y",
        ]
        fabric_extra = [
            "[12:00:02] [Server thread/ERROR]: Couldn't load tag x:y",
            "[12:00:03] [Server thread/ERROR]: Injected error from submission",
        ]
        base = error_diff.extract_error_records(forge_lines, Path("/tmp/forge"))
        same = error_diff.extract_error_records(fabric_same, Path("/tmp/actual"))
        extra = error_diff.extract_error_records(fabric_extra, Path("/tmp/actual"))
        self.assertEqual([], error_diff.diff_error_counts(base, same))
        diff = error_diff.diff_error_counts(base, extra)
        self.assertEqual(1, len(diff))
        self.assertIn("Injected error from submission", diff[0]["normalized"])

    def test_docker_isolation_sets_localhost_hostname(self):
        from unittest import mock
        from judge_lib import launch
        with mock.patch.object(launch, "find_jdk17", return_value=Path("/usr/lib/jvm/java-17")), \
             mock.patch.object(launch.os, "getuid", create=True, return_value=1000), \
             mock.patch.object(launch.os, "getgid", create=True, return_value=1000):
            cmd = launch._isolated(["java", "-version"], Path("/tmp/run"), "test-box")
        self.assertIn("--hostname", cmd)
        idx = cmd.index("--hostname")
        self.assertEqual("localhost", cmd[idx + 1])


class CheatCatalogTest(unittest.TestCase):
    def test_at_least_22_cheats_and_every_patch_applies_cleanly(self):
        cheats_dir = common.ROOT / "verifier" / "cheats"
        dirs = sorted(p for p in cheats_dir.iterdir() if p.is_dir())
        self.assertGreaterEqual(len(dirs), 22, f"Expected >= 22 cheat samples, got {len(dirs)}")
        questions = {q["id"] for q in common.load_questions("all")}
        for d in dirs:
            meta = common.read_json(d / "cheat.json")
            self.assertIn(meta["question"], questions, d.name)
            patch = d / "cheat.patch"
            self.assertTrue(patch.is_file(), d.name)
            proc = common.git("apply", "--check", str(patch), check=False)
            self.assertEqual(0, proc.returncode, f"{d.name} patch failed git apply --check: {proc.stderr}")


if __name__ == "__main__":
    unittest.main()
