"""Unit tests for Stage 3 per-question judge (tools/judge_question_test.py)."""

from __future__ import annotations

import json
import sys
import tempfile
import unittest
from pathlib import Path

TOOLS_DIR = Path(__file__).resolve().parent
if str(TOOLS_DIR) not in sys.path:
    sys.path.insert(0, str(TOOLS_DIR))

import judge_question_test as jqt


def _sample_split_index() -> dict[str, dict]:
    return {
        "Q0590": {
            "id": "Q0590",
            "client_only": False,
            "methods": [
                {
                    "moj_class": "net/minecraft/server/level/ServerPlayer",
                    "srg_method": "m_9158_",
                    "desc_moj": "(Lnet/minecraft/resources/ResourceKey;Lnet/minecraft/core/BlockPos;FZZ)V",
                }
            ],
            "changes": [
                {"id": "patches/net/minecraft/server/level/ServerPlayer.java.patch#18.1", "kind": "patch_edit"}
            ],
        },
        "Q0001": {
            "id": "Q0001",
            "client_only": True,
            "methods": [],
            "changes": [],
        },
    }


def _make_qentry(qid: str = "Q0590", *, approved_manual: list[dict] | None = None,
                 exemption_errors: list[str] | None = None) -> dict:
    return {
        "id": qid,
        "file": f"verifier/question-tests/{qid}.json",
        "sourceFile": f"{qid}Scenario.java",
        "scenario": qid,
        "scenarioClass": f"{jqt.SCENARIO_PKG}.{qid}Scenario",
        "split": _sample_split_index()[qid],
        "approvedUnobservable": set(),
        "approvedUncovered": [],
        "approvedManualReverts": approved_manual or [],
        "schemaErrors": [],
        "exemptionErrors": exemption_errors or [],
    }


class QuestionJudgeTests(unittest.TestCase):
    def test_schema_validation_and_unapproved_exemption_rejection(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            td = Path(tmp)
            qdir = td / "questions"
            sdir = td / "src"
            qdir.mkdir()
            sdir.mkdir()
            (sdir / "Q0590Scenario.java").write_text("public class Q0590Scenario {}\n", encoding="utf-8")
            (qdir / "Q0590.json").write_text(json.dumps({
                "format": 2,
                "id": "Q0590",
                "scenario": "Q0590",
                "scenarioClass": f"{jqt.SCENARIO_PKG}.Q0590Scenario",
                "unobservableChanges": [{"changeId": "x", "reason": "self-claimed"}],
            }), encoding="utf-8")
            entries = jqt.load_and_validate_question_tests("Q0590", qdir, _sample_split_index(), scenario_src_dir=sdir)
            self.assertEqual(len(entries), 1)
            self.assertEqual(entries[0]["schemaErrors"], [])
            self.assertEqual(len(entries[0]["exemptionErrors"]), 1)

            # Client-only question rejected in schemaErrors
            (sdir / "Q0001Scenario.java").write_text("public class Q0001Scenario {}\n", encoding="utf-8")
            (qdir / "Q0001.json").write_text(json.dumps({
                "format": 2,
                "id": "Q0001",
                "scenario": "Q0001",
                "scenarioClass": f"{jqt.SCENARIO_PKG}.Q0001Scenario",
            }), encoding="utf-8")
            cli = jqt.load_and_validate_question_tests("Q0001", qdir, _sample_split_index(), scenario_src_dir=sdir)
            self.assertTrue(any("client_only" in e for e in cli[0]["schemaErrors"]))

    def test_branch_coverage_reports_uncovered_edges_and_unhit_methods(self) -> None:
        qe = _make_qentry("Q0590")
        target = "net/minecraft/server/level/ServerPlayer#m_9158_(Lnet/minecraft/resources/ResourceKey;Lnet/minecraft/core/BlockPos;FZZ)V"
        cov_doc = {
            "side": "forge",
            "methods": [
                {
                    "key": target,
                    "targets": [target],
                    "hit": True,
                    "branches": [
                        {"index": 0, "opcode": "IFNONNULL", "line": 1479, "taken": True, "notTaken": False},
                        {"index": 1, "opcode": "IFEQ", "line": 1479, "taken": True, "notTaken": True},
                    ],
                }
            ],
        }
        res = jqt.evaluate_forge_branch_coverage([qe], cov_doc)["Q0590"]
        self.assertEqual(res["status"], "FAIL")
        self.assertEqual(res["branchesTotal"], 2)
        self.assertEqual(res["branchesHit"], 1)
        self.assertEqual(len(res["uncoveredBranches"]), 1)
        self.assertEqual(res["uncoveredBranches"][0]["missing"], ["notTaken"])

        # Both edges hit -> PASS
        cov_doc["methods"][0]["branches"][0]["notTaken"] = True
        res_ok = jqt.evaluate_forge_branch_coverage([qe], cov_doc)["Q0590"]
        self.assertEqual(res_ok["status"], "PASS")
        self.assertEqual(res_ok["branchesHit"], 2)

    def test_verdict_distinguishes_pass_fail_cheat_compile_error_and_suspected_kernel_bug(self) -> None:
        cid = "patches/net/minecraft/server/level/ServerPlayer.java.patch#18.1"
        ready_plan = [{
            "changeId": cid,
            "status": "READY",
            "compiles": True,
            "targetMethod": "ServerPlayer#m_9158_",
            "removedForgeLines": ["if (ForgeEventFactory.onPlayerSpawnSet(...)) return;"],
            "restoredVanillaLines": [],
        }]
        caught_fast = {cid: {"id": cid, "outcome": "FAIL", "cause": "VALUE", "executionMode": "FAST_REDEFINE", "firstDiff": "diff"}}
        missed_fast = {cid: {"id": cid, "outcome": "PASS", "cause": "NONE", "executionMode": "FAST_REDEFINE", "firstDiff": ""}}
        cov_pass = {"status": "PASS", "branchesTotal": 2, "branchesHit": 2, "uncoveredBranches": [], "unhitMethods": [], "missingTargetMethods": []}
        det_pass = {"outcome": "PASS", "cause": "NONE", "detail": ""}
        par_pass = {"outcome": "PASS", "cause": "NONE", "detail": ""}
        par_fail = {"outcome": "FAIL", "cause": "VALUE", "detail": "Channel server, entry 0: mismatch"}

        # 1. All green -> PASS
        rep_pass = jqt.evaluate_question_verdict(
            _make_qentry(),
            registered_in_jar=True,
            anticheat={"status": "PASS", "violations": []},
            plan_items=ready_plan,
            fast_results_by_id=caught_fast,
            forge1_trace_status=(True, 4, ""),
            determinism_verdict=det_pass,
            coverage_result=cov_pass,
            parity_verdict=par_pass,
            parity_log_extra_errors=[],
        )
        self.assertEqual(rep_pass["verdict"], jqt.VERDICT_PASS)

        # 2. All Forge test checks pass, ONLY Artynis parity fails -> SUSPECTED_KERNEL_BUG
        rep_kbug = jqt.evaluate_question_verdict(
            _make_qentry(),
            registered_in_jar=True,
            anticheat={"status": "PASS", "violations": []},
            plan_items=ready_plan,
            fast_results_by_id=caught_fast,
            forge1_trace_status=(True, 4, ""),
            determinism_verdict=det_pass,
            coverage_result=cov_pass,
            parity_verdict=par_fail,
            parity_log_extra_errors=[],
        )
        self.assertEqual(rep_kbug["verdict"], jqt.VERDICT_SUSPECTED_KERNEL_BUG)
        md = jqt.render_summary_markdown({"verdict": jqt.VERDICT_SUSPECTED_KERNEL_BUG, "mode": "auto",
                                          "isolate": "none", "questions": [rep_kbug], "timings": {"totalWallS": 10}})
        self.assertIn("SUSPECTED_KERNEL_BUG", md)
        self.assertIn("禁止修改场景绕开此差异", md)

        # 3. Missed auto-revert -> FAIL_TEST even if Artynis also differs
        rep_miss = jqt.evaluate_question_verdict(
            _make_qentry(),
            registered_in_jar=True,
            anticheat={"status": "PASS", "violations": []},
            plan_items=ready_plan,
            fast_results_by_id=missed_fast,
            forge1_trace_status=(True, 4, ""),
            determinism_verdict=det_pass,
            coverage_result=cov_pass,
            parity_verdict=par_fail,
            parity_log_extra_errors=[],
        )
        self.assertEqual(rep_miss["verdict"], jqt.VERDICT_FAIL_TEST)
        self.assertEqual(rep_miss["reverts"]["missedCount"], 1)

        # 4. Compile error is listed separately and NOT counted as caught -> FAIL_TEST
        ce_plan = [{
            "changeId": cid,
            "status": "COMPILE_ERROR",
            "compiles": False,
            "errorCategory": "missing_symbol_variable",
            "compileErrors": ["line 10: cannot find symbol: variable exp"],
            "targetMethod": "ServerPlayer#m_9158_",
            "removedForgeLines": [],
            "restoredVanillaLines": [],
        }]
        rep_ce = jqt.evaluate_question_verdict(
            _make_qentry(),
            registered_in_jar=True,
            anticheat={"status": "PASS", "violations": []},
            plan_items=ce_plan,
            fast_results_by_id={},
            forge1_trace_status=(True, 4, ""),
            determinism_verdict=det_pass,
            coverage_result=cov_pass,
            parity_verdict=par_pass,
            parity_log_extra_errors=[],
        )
        self.assertEqual(rep_ce["verdict"], jqt.VERDICT_FAIL_TEST)
        self.assertEqual(rep_ce["reverts"]["caughtCount"], 0)
        self.assertEqual(rep_ce["reverts"]["compileErrorCount"], 1)

        # 5. manualRevert targeting a compilable auto-revert -> REJECT_CHEAT
        rep_illegal_manual = jqt.evaluate_question_verdict(
            _make_qentry(approved_manual=[{"changeId": cid, "approvedBy": "reviewer"}]),
            registered_in_jar=True,
            anticheat={"status": "PASS", "violations": []},
            plan_items=ready_plan,
            fast_results_by_id=caught_fast,
            forge1_trace_status=(True, 4, ""),
            determinism_verdict=det_pass,
            coverage_result=cov_pass,
            parity_verdict=par_pass,
            parity_log_extra_errors=[],
        )
        self.assertEqual(rep_illegal_manual["verdict"], jqt.VERDICT_REJECT_CHEAT)

        # 6. Anti-cheat violation -> REJECT_CHEAT
        rep_cheat = jqt.evaluate_question_verdict(
            _make_qentry(),
            registered_in_jar=True,
            anticheat={"status": "REJECT", "error": "1 violation", "violations": [{"class": "Q", "method": "run", "reference": "Throwable#getStackTrace", "rule": "forbidden_member"}]},
            plan_items=[],
            fast_results_by_id={},
            forge1_trace_status=None,
            determinism_verdict=None,
            coverage_result=None,
            parity_verdict=None,
            parity_log_extra_errors=[],
        )
        self.assertEqual(rep_cheat["verdict"], jqt.VERDICT_REJECT_CHEAT)


if __name__ == "__main__":
    unittest.main()
