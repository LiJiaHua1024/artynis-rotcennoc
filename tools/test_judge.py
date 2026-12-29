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
from judge_lib.gates import random_input


class CaseGeneratorTest(unittest.TestCase):
    def setUp(self):
        self.questions = common.load_questions("all")

    def test_questions_point_at_real_files_and_scenarios(self):
        scenarios = (common.ROOT / "verifier" / "scenarios.txt").read_text(encoding="utf-8").split()
        self.assertEqual(28, len(self.questions))
        for question in self.questions:
            for path in question["files"] + question["sharedFiles"]:
                self.assertTrue((common.ROOT / path).is_file(), path)
            for scenario in question["fixedScenarios"]:
                self.assertIn(scenario, scenarios)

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
            for case in cases.tag_load(random.Random(seed), 24, cases.rand_arena(random.Random(seed))):
                defined = {tag for pack in case["packs"] for tag in pack["files"]}
                for pack in case["packs"]:
                    for tag, body in pack["files"].items():
                        index = int(tag.rsplit("_", 1)[1])
                        for value in body["values"]:
                            if isinstance(value, str) and value.startswith("#"):
                                target = value.split(":", 1)[1]
                                self.assertIn(target, defined)
                                self.assertLess(int(target.rsplit("_", 1)[1]), index)
                            elif isinstance(value, str):
                                self.assertNotIn(":" + case["missingPrefix"], value)

    def test_unknown_question_is_refused(self):
        with self.assertRaises(ValueError):
            common.load_questions("t11-nothing")


class VerdictTest(unittest.TestCase):
    def test_gate_order_is_source_build_judge(self):
        self.assertEqual(["submission", "build", "boot", "random-input"], [g.NAME for g in gates.discover()])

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


if __name__ == "__main__":
    unittest.main()
