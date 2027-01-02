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
            self.assertIn("reviewer-owned", entries[0]["exemptionErrors"][0])
            self.assertEqual(entries[0]["approvedUnobservable"], set())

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

    def test_reviewer_exemptions_file_is_the_only_exemption_source(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            td = Path(tmp)
            ex_path = td / "question-exemptions.json"
            ex_path.write_text(json.dumps({
                "format": 1,
                "questions": {
                    "Q0590": {
                        "unobservableChanges": [{"changeId": "x", "reason": "reviewer approved"}],
                        "uncovered": [{"method": "net/minecraft/server/level/ServerPlayer#m_9158_", "index": 0}],
                        "manualReverts": [],
                    }
                },
            }), encoding="utf-8")
            loaded = jqt.load_reviewer_exemptions(path=ex_path)
            self.assertEqual(
                loaded["Q0590"]["unobservableChanges"][0]["changeId"], "x"
            )
            self.assertEqual(loaded["Q0590"]["uncovered"][0]["index"], 0)
            # A malformed reviewer entry fails loudly instead of being silently dropped.
            ex_path.write_text(json.dumps({
                "format": 1,
                "questions": {"Q0590": {"manualReverts": [{"approvedBy": "reviewer"}]}},
            }), encoding="utf-8")
            with self.assertRaises(ValueError):
                jqt.load_reviewer_exemptions(path=ex_path)

            # allowedOwners must be exact internal class names (no wildcards or package prefixes).
            ex_path.write_text(json.dumps({
                "format": 1,
                "questions": {"Q0012": {"allowedOwners": [{"owner": "net/minecraft/CrashReport", "reason": "target"}]}},
            }), encoding="utf-8")
            loaded_ao = jqt.load_reviewer_exemptions(path=ex_path)
            self.assertEqual(loaded_ao["Q0012"]["allowedOwners"][0]["owner"], "net/minecraft/CrashReport")

            for bad_owner in ("net/minecraft/CrashReport*", "net/minecraft/"):
                ex_path.write_text(json.dumps({
                    "format": 1,
                    "questions": {"Q0012": {"allowedOwners": [{"owner": bad_owner, "reason": "too broad"}]}},
                }), encoding="utf-8")
                with self.assertRaises(ValueError):
                    jqt.load_reviewer_exemptions(path=ex_path)

            # Real verifier/question-exemptions.json defines exact CrashReport exemptions for Q0011..Q0015.
            real_ex = jqt.load_reviewer_exemptions()
            for qid in ("Q0011", "Q0012", "Q0013", "Q0014", "Q0015"):
                owners = [e["owner"] for e in real_ex[qid]["allowedOwners"]]
                self.assertTrue(owners, f"{qid} missing allowedOwners")
            self.assertEqual([e["owner"] for e in real_ex["Q0012"]["allowedOwners"]], ["net/minecraft/CrashReport"])

    def test_descriptor_allowed_owners_rejected_and_exemptions_edit_under_base_rejected(self) -> None:
        import subprocess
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
                "allowedOwners": [{"owner": "net/minecraft/CrashReport", "reason": "self"}],
            }), encoding="utf-8")
            entries = jqt.load_and_validate_question_tests("Q0590", qdir, _sample_split_index(), scenario_src_dir=sdir)
            self.assertTrue(any("allowedOwners" in e for e in entries[0]["exemptionErrors"]))

            # Modifying verifier/question-exemptions.json on a writer branch must fail scope check.
            repo = td / "repo"
            repo.mkdir()

            def git(*args: str) -> str:
                proc = subprocess.run(["git", "-C", str(repo), *args], capture_output=True, text=True,
                                      encoding="utf-8", errors="replace", check=True)
                return proc.stdout.strip()

            git("init", "-q")
            git("config", "user.email", "t@example.invalid")
            git("config", "user.name", "t")
            (repo / "verifier").mkdir()
            (repo / "verifier" / "question-exemptions.json").write_text('{"format": 1, "questions": {}}\n', encoding="utf-8")
            git("add", "verifier/question-exemptions.json")
            git("commit", "-q", "-m", "base")
            base = git("rev-parse", "HEAD")

            (repo / "verifier" / "question-exemptions.json").write_text(
                '{"format": 1, "questions": {"Q0531": {"allowedOwners": [{"owner": "net/minecraft/CrashReport"}]}}}\n',
                encoding="utf-8",
            )
            errs = jqt.check_scope_against_base(base, ["Q0531"], repo=repo)
            self.assertTrue(any("verifier/question-exemptions.json" in e for e in errs), errs)

    def test_scope_against_base_allows_only_two_new_question_files(self) -> None:
        import subprocess
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp)

            def git(*args: str) -> str:
                proc = subprocess.run(["git", "-C", str(repo), *args], capture_output=True, text=True,
                                      encoding="utf-8", errors="replace", check=True)
                return proc.stdout.strip()

            git("init", "-q")
            git("config", "user.email", "t@example.invalid")
            git("config", "user.name", "t")
            (repo / "README.md").write_text("base\n", encoding="utf-8")
            (repo / "verifier" / "question-tests").mkdir(parents=True)
            (repo / "verifier" / "question-tests" / "Q0590.json").write_text("{}\n", encoding="utf-8")
            git("add", "README.md", "verifier/question-tests/Q0590.json")
            git("commit", "-q", "-m", "base")
            base = git("rev-parse", "HEAD")

            qdir = repo / "verifier" / "question-tests"
            sdir = repo / jqt.SCENARIO_SRC_REL
            sdir.mkdir(parents=True)
            (qdir / "Q0531.json").write_text("{}\n", encoding="utf-8")
            (sdir / "Q0531Scenario.java").write_text("class Q0531Scenario {}\n", encoding="utf-8")
            self.assertEqual(jqt.check_scope_against_base(base, ["Q0531"], repo=repo), [])

            # Modifying a file outside the judged question's two new files is rejected.
            (repo / "README.md").write_text("changed\n", encoding="utf-8")
            errs = jqt.check_scope_against_base(base, ["Q0531"], repo=repo)
            self.assertTrue(any("README.md" in e for e in errs), errs)
            (repo / "README.md").write_text("base\n", encoding="utf-8")

            # Untracked extra file is rejected.
            (sdir / "Q0531Helper.java").write_text("class Q0531Helper {}\n", encoding="utf-8")
            errs = jqt.check_scope_against_base(base, ["Q0531"], repo=repo)
            self.assertTrue(any("Q0531Helper.java" in e for e in errs), errs)
            (sdir / "Q0531Helper.java").unlink()

            # Modifying an already-tracked question file (status M, not A) is rejected.
            (qdir / "Q0590.json").write_text("{\"format\": 2}\n", encoding="utf-8")
            errs = jqt.check_scope_against_base(base, ["Q0531"], repo=repo)
            self.assertTrue(any("Q0590.json" in e for e in errs), errs)

    def test_verdict_requires_passing_control_revert_and_reports_scope_errors(self) -> None:
        cid = "patches/net/minecraft/server/level/ServerPlayer.java.patch#18.1"
        ctl = "control:Q0590:m_9158_"
        ready_plan = [{"changeId": cid, "status": "READY", "compiles": True,
                       "targetMethod": "ServerPlayer#m_9158_", "removedForgeLines": [], "restoredVanillaLines": []}]
        caught_fast = {cid: {"id": cid, "outcome": "FAIL", "cause": "VALUE", "executionMode": "FAST_REDEFINE", "firstDiff": "diff"}}
        cov_pass = {"status": "PASS", "branchesTotal": 2, "branchesHit": 2, "uncoveredBranches": [],
                    "unhitMethods": [], "missingTargetMethods": []}
        det_pass = {"outcome": "PASS", "cause": "NONE", "detail": ""}
        par_pass = {"outcome": "PASS", "cause": "NONE", "detail": ""}

        control_pass = {cid: caught_fast[cid],
                        ctl: {"id": ctl, "outcome": "PASS", "cause": "NONE", "executionMode": "FAST_REDEFINE", "firstDiff": ""}}
        rep_ok = jqt.evaluate_question_verdict(
            _make_qentry(), registered_in_jar=True,
            anticheat={"status": "PASS", "violations": []}, plan_items=ready_plan,
            fast_results_by_id=control_pass, forge1_trace_status=(True, 4, ""),
            determinism_verdict=det_pass, coverage_result=cov_pass,
            parity_verdict=par_pass, parity_log_extra_errors=[],
            control_ids=[ctl], control_errors=[])
        self.assertEqual(rep_ok["verdict"], jqt.VERDICT_PASS)
        self.assertEqual(rep_ok["reverts"]["controls"][0]["status"], "PASS")

        # The behavior-preserving rewrite changed the trace -> the scenario is detecting the rewrite.
        control_bad = {cid: caught_fast[cid],
                       ctl: {"id": ctl, "outcome": "FAIL", "cause": "VALUE", "executionMode": "RESTART",
                             "firstDiff": "USER_DIR differs"}}
        rep_ctl = jqt.evaluate_question_verdict(
            _make_qentry(), registered_in_jar=True,
            anticheat={"status": "PASS", "violations": []}, plan_items=ready_plan,
            fast_results_by_id=control_bad, forge1_trace_status=(True, 4, ""),
            determinism_verdict=det_pass, coverage_result=cov_pass,
            parity_verdict=par_pass, parity_log_extra_errors=[],
            control_ids=[ctl], control_errors=[])
        self.assertEqual(rep_ctl["verdict"], jqt.VERDICT_REJECT_CHEAT)
        self.assertTrue(any("control revert" in r for r in rep_ctl["cheatReasons"]))

        # A control the engine could not execute (e.g. --mode fast NEEDS_RESTART -> ERROR) is an
        # infrastructure problem -> INVALID, not an accusation of cheating.
        control_engine_error = {cid: caught_fast[cid],
                                ctl: {"id": ctl, "outcome": "ERROR", "cause": "NEEDS_RESTART",
                                      "executionMode": "NEEDS_RESTART", "fallbackReason": "no class bytecode changed",
                                      "firstDiff": "no class bytecode changed"}}
        rep_ctl_error = jqt.evaluate_question_verdict(
            _make_qentry(), registered_in_jar=True,
            anticheat={"status": "PASS", "violations": []}, plan_items=ready_plan,
            fast_results_by_id=control_engine_error, forge1_trace_status=(True, 4, ""),
            determinism_verdict=det_pass, coverage_result=cov_pass,
            parity_verdict=par_pass, parity_log_extra_errors=[],
            control_ids=[ctl], control_errors=[])
        self.assertEqual(rep_ctl_error["verdict"], jqt.VERDICT_INVALID)
        self.assertEqual(rep_ctl_error["cheatReasons"], [])
        self.assertTrue(any("was not executed" in r for r in rep_ctl_error["infraReasons"]))

        # Control not executed -> INVALID (infrastructure), never PASS.
        rep_missing = jqt.evaluate_question_verdict(
            _make_qentry(), registered_in_jar=True,
            anticheat={"status": "PASS", "violations": []}, plan_items=ready_plan,
            fast_results_by_id=caught_fast, forge1_trace_status=(True, 4, ""),
            determinism_verdict=det_pass, coverage_result=cov_pass,
            parity_verdict=par_pass, parity_log_extra_errors=[],
            control_ids=[ctl], control_errors=[])
        self.assertEqual(rep_missing["verdict"], jqt.VERDICT_INVALID)
        self.assertEqual(rep_missing["reverts"]["controls"][0]["status"], "NOT_RUN")

        # Control passed but ran in a different execution mode than the revert -> INVALID, never PASS.
        control_restart = {cid: caught_fast[cid],
                            ctl: {"id": ctl, "outcome": "PASS", "cause": "NONE", "executionMode": "RESTART", "firstDiff": ""}}
        rep_mixed = jqt.evaluate_question_verdict(
            _make_qentry(), registered_in_jar=True,
            anticheat={"status": "PASS", "violations": []}, plan_items=ready_plan,
            fast_results_by_id=control_restart, forge1_trace_status=(True, 4, ""),
            determinism_verdict=det_pass, coverage_result=cov_pass,
            parity_verdict=par_pass, parity_log_extra_errors=[],
            control_ids=[ctl], control_errors=[])
        self.assertEqual(rep_mixed["verdict"], jqt.VERDICT_INVALID)
        self.assertTrue(any("different execution modes" in r for r in rep_mixed["infraReasons"]))

        # Scope violation from --base -> REJECT_CHEAT.
        qe_scope = _make_qentry()
        qe_scope["scopeErrors"] = ["scope: README.md (only new files are allowed)"]
        rep_scope = jqt.evaluate_question_verdict(
            qe_scope, registered_in_jar=True,
            anticheat={"status": "PASS", "violations": []}, plan_items=ready_plan,
            fast_results_by_id=control_pass, forge1_trace_status=(True, 4, ""),
            determinism_verdict=det_pass, coverage_result=cov_pass,
            parity_verdict=par_pass, parity_log_extra_errors=[],
            control_ids=[ctl], control_errors=[])
        self.assertEqual(rep_scope["verdict"], jqt.VERDICT_REJECT_CHEAT)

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

    def test_superseded_by_forge_sig_targets_and_coverage_matching(self) -> None:
        superseded_sig = (
            "changeDimension(Lnet/minecraft/server/level/ServerLevel;"
            "Lnet/minecraftforge/common/util/ITeleporter;)Lnet/minecraft/world/entity/Entity;"
        )
        qe = {
            "id": "Q0853",
            "file": "verifier/question-tests/Q0853.json",
            "sourceFile": "Q0853Scenario.java",
            "scenario": "Q0853",
            "scenarioClass": f"{jqt.SCENARIO_PKG}.Q0853Scenario",
            "split": {
                "id": "Q0853",
                "client_only": False,
                "methods": [
                    {
                        "moj_class": "net/minecraft/world/entity/item/ItemEntity",
                        "srg_method": "m_5489_",
                        "desc_moj": "(Lnet/minecraft/server/level/ServerLevel;)Lnet/minecraft/world/entity/Entity;",
                        "superseded_by_forge_sig": superseded_sig,
                    }
                ],
                "changes": [
                    {"id": "patches/net/minecraft/world/entity/item/ItemEntity.java.patch#13.1", "kind": "patch_edit"}
                ],
            },
            "approvedUnobservable": set(),
            "approvedUncovered": [],
            "approvedManualReverts": [],
            "schemaErrors": [],
            "exemptionErrors": [],
        }
        expected_target = f"net/minecraft/world/entity/item/ItemEntity#{superseded_sig}"
        self.assertEqual(jqt.build_forge_branch_targets([qe]), [expected_target])
        self.assertEqual(
            jqt.build_forge_superseded_targets([qe]),
            [f"{expected_target}->m_5489_(Lnet/minecraft/server/level/ServerLevel;)Lnet/minecraft/world/entity/Entity;"],
        )
        cov_doc = {
            "side": "forge",
            "methods": [
                {"key": expected_target, "targets": [expected_target], "hit": True, "branches": []}
            ],
        }
        res = jqt.evaluate_forge_branch_coverage([qe], cov_doc)["Q0853"]
        self.assertEqual(res["status"], "PASS")
        self.assertEqual(res["hitMethods"], 1)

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

    def test_scenario_rules_allowlist_and_n1_n2_fixed_samples_present(self) -> None:
        import verify_task35_criteria as v35

        rules = json.loads(jqt.SCENARIO_RULES_JSON.read_text(encoding="utf-8"))
        allowed = rules.get("allowedOwnerPrefixes") or []
        for req in (
            "java/lang/",
            "java/util/",
            "net/minecraft/",
            "net/minecraftforge/",
            "com/mojang/",
            "com/google/gson/",
            "com/google/common/collect/",
            "io/netty/buffer/",
            "it/unimi/dsi/fastutil/",
            "org/joml/",
            "io/github/lijiahua1024/rotcennoc/testmod/",
            "io/github/lijiahua1024/rotcennoc/verifier/harness/",
        ):
            self.assertIn(req, allowed)
        forbidden = rules.get("forbiddenOwners") or []
        for req in (
            "net/minecraft/SystemReport*",
            "net/minecraftforge/fml/util/*",
            "net/minecraftforge/coremod/*",
            "net/minecraftforge/forgespi/*",
            "net/minecraftforge/resource/PathPackResources*",
            "net/minecraftforge/resource/ResourcePackLoader*",
        ):
            self.assertIn(req, forbidden)
        self.assertNotIn("net/minecraftforge/resource/*", forbidden)
        self.assertIn("n1_oshi_class_bytes", v35.CHEAT_SCENARIOS)
        self.assertIn("n2_netty_stack_string", v35.CHEAT_SCENARIOS)
        self.assertIn("advisor_1_gson_pack_class_read", v35.CHEAT_SCENARIOS)
        self.assertIn("advisor_2_gson_field_reflect", v35.CHEAT_SCENARIOS)
        self.assertIn("advisor_3_subclass_and_logging_stack", v35.CHEAT_SCENARIOS)
        self.assertIn("advisor_4_static_object_holder", v35.CHEAT_SCENARIOS)
        self.assertEqual(len(v35.CHEAT_SCENARIOS), 21)

    def test_server_fabric_classpath_excludes_bundler_oshi_duplicate(self) -> None:
        import verify_fabric_api as vfa

        self.assertTrue(vfa._is_excluded_server_mc_lib("/cache/mc-client-libs/com/github/oshi/oshi-core/6.2.2/oshi-core-6.2.2.jar"))
        self.assertTrue(vfa._is_excluded_server_mc_lib(r"E:\cache\mc-client-libs\com\github\oshi\oshi-core\6.2.2\oshi-core-6.2.2.jar"))
        self.assertTrue(vfa._is_excluded_server_mc_lib("/cache/mc-client-libs/org/ow2/asm/asm/9.3/asm-9.3.jar"))
        self.assertFalse(vfa._is_excluded_server_mc_lib("/cache/mc-client-libs/com/google/guava/guava/31.1-jre/guava-31.1-jre.jar"))

        with tempfile.TemporaryDirectory() as tmp:
            cache = Path(tmp)
            fver = cache / "fabric-client" / "versions" / "fabric-loader-0.20.1-1.20.1" / "fabric-loader-0.20.1-1.20.1.json"
            fver.parent.mkdir(parents=True)
            loader_jar = cache / "fabric-client" / "libraries" / "net" / "fabricmc" / "fabric-loader" / "0.20.1" / "fabric-loader-0.20.1.jar"
            loader_jar.parent.mkdir(parents=True)
            loader_jar.write_bytes(b"")
            fver.write_text(json.dumps({"libraries": [{"name": "net.fabricmc:fabric-loader:0.20.1"}]}), encoding="utf-8")

            oshi_jar = cache / "mc-client-libs" / "com" / "github" / "oshi" / "oshi-core" / "6.2.2" / "oshi-core-6.2.2.jar"
            oshi_jar.parent.mkdir(parents=True)
            oshi_jar.write_bytes(b"")
            guava_jar = cache / "mc-client-libs" / "com" / "google" / "guava" / "guava" / "31.1-jre" / "guava-31.1-jre.jar"
            guava_jar.parent.mkdir(parents=True)
            guava_jar.write_bytes(b"")
            client_jar = cache / "client.jar"
            client_jar.write_bytes(b"")
            srv_jar = cache / "fabric-server" / "server.jar"
            srv_jar.parent.mkdir(parents=True)
            srv_jar.write_bytes(b"")

            meta_path = cache / "client_launch_meta.json"
            meta_path.write_text(
                json.dumps({"mc_libs": [str(oshi_jar), str(guava_jar)], "client_jar": str(client_jar)}),
                encoding="utf-8",
            )
            orig_cache, orig_meta = vfa.CACHE, vfa.META_PATH
            try:
                vfa.CACHE = cache
                vfa.META_PATH = meta_path
                srv_cp, _ = vfa.get_fabric_classpath("server")
                cli_cp, _ = vfa.get_fabric_classpath("client")
            finally:
                vfa.CACHE, vfa.META_PATH = orig_cache, orig_meta

            self.assertNotIn(str(oshi_jar), srv_cp)
            self.assertIn(str(guava_jar), srv_cp)
            self.assertIn(str(srv_jar), srv_cp)
            self.assertIn(str(oshi_jar), cli_cp)
            self.assertIn(str(client_jar), cli_cp)

    def test_scenario_log_attribution_prevents_batch_pollution(self) -> None:
        from judge_lib.gates.error_diff import compare_scenario_log_pair

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            forge_dir = root / "forge-run"
            actual_dir = root / "actual-run"
            forge_dir.mkdir()
            actual_dir.mkdir()

            forge_log = root / "forge.log"
            actual_log = root / "actual.log"
            forge_log.write_text(
                "\n".join([
                    "[02Jan2027 07:31:10.000] [Server thread/INFO] [rotcennoc_verifier/]: [verifier-scenario-begin] Q0535",
                    "[02Jan2027 07:31:10.100] [Server thread/INFO] [rotcennoc_verifier/]: [verifier-scenario-end] Q0535",
                    "[02Jan2027 07:31:10.200] [Server thread/INFO] [rotcennoc_verifier/]: [verifier-scenario-begin] Q0548",
                    "[02Jan2027 07:31:10.300] [Server thread/INFO] [rotcennoc_verifier/]: [verifier-scenario-end] Q0548",
                    "[02Jan2027 07:31:10.400] [Server thread/INFO] [rotcennoc_verifier/]: [verifier-scenario-begin] Q1341",
                    "[02Jan2027 07:31:10.450] [Server thread/ERROR] [net.minecraft.world.level.chunk.storage.ChunkSerializer/]: A capability provider threw",
                    "java.lang.IllegalStateException: intentional",
                    "[02Jan2027 07:31:10.500] [Server thread/INFO] [rotcennoc_verifier/]: [verifier-scenario-end] Q1341",
                ]) + "\n",
                encoding="utf-8",
            )
            actual_log.write_text(
                "\n".join([
                    "[07:31:10] [Server thread/INFO]: [verifier-scenario-begin] Q0535",
                    "[07:31:10] [Server thread/ERROR]: Scenario Q0535 crashed",
                    "java.util.concurrent.CompletionException: java.lang.NullPointerException",
                    "\tat java.util.concurrent.CompletableFuture.encodeThrowable(CompletableFuture.java:315)",
                    "[07:31:10] [Server thread/INFO]: [verifier-scenario-end] Q0535",
                    "[07:31:10] [Server thread/INFO]: [verifier-scenario-begin] Q0548",
                    "[07:31:10] [Server thread/INFO]: [verifier-scenario-end] Q0548",
                    "[07:31:10] [Server thread/INFO]: [verifier-scenario-begin] Q1341",
                    "[07:31:10] [Server thread/ERROR]: A capability provider threw",
                    "java.lang.IllegalStateException: intentional",
                    "[07:31:10] [Server thread/INFO]: [verifier-scenario-end] Q1341",
                ]) + "\n",
                encoding="utf-8",
            )

            diff = compare_scenario_log_pair(forge_log, actual_log, forge_dir, actual_dir, ["Q0535", "Q0548", "Q1341"])
            pair = diff["pairs"]["parity"]
            self.assertTrue(pair["attributedByScenario"])
            self.assertEqual(pair["sharedExtraErrors"], [])
            self.assertEqual(len(pair["perQuestion"]["Q0535"]["extraErrors"]), 1)
            self.assertIn("Scenario Q0535 crashed", pair["perQuestion"]["Q0535"]["extraErrors"][0]["normalized"])
            self.assertEqual(pair["perQuestion"]["Q0548"]["extraErrors"], [])
            self.assertEqual(pair["perQuestion"]["Q1341"]["extraErrors"], [])

            # Shared boot/shutdown ERROR outside all scenarios still lands in sharedExtraErrors.
            actual_boot_err = root / "actual_boot.log"
            actual_boot_err.write_text(
                "[07:31:09] [main/ERROR]: Kernel boot failure\n" + actual_log.read_text(encoding="utf-8"),
                encoding="utf-8",
            )
            diff_boot = compare_scenario_log_pair(forge_log, actual_boot_err, forge_dir, actual_dir, ["Q0535", "Q0548", "Q1341"])
            self.assertEqual(len(diff_boot["pairs"]["parity"]["sharedExtraErrors"]), 1)
            self.assertIn("Kernel boot failure", diff_boot["pairs"]["parity"]["sharedExtraErrors"][0]["normalized"])

            # Unmarked legacy logs fall back safely to sharedExtraErrors instead of dropping errors.
            forge_plain = root / "forge_plain.log"
            actual_plain = root / "actual_plain.log"
            forge_plain.write_text("[02Jan2027 07:31:10.000] [Server thread/INFO] [mc/]: Done\n", encoding="utf-8")
            actual_plain.write_text("[07:31:10] [Server thread/ERROR]: Unmarked crash\n", encoding="utf-8")
            diff_plain = compare_scenario_log_pair(forge_plain, actual_plain, forge_dir, actual_dir, ["Q0548"])
            self.assertFalse(diff_plain["pairs"]["parity"]["attributedByScenario"])
            self.assertEqual(len(diff_plain["pairs"]["parity"]["sharedExtraErrors"]), 1)


if __name__ == "__main__":
    unittest.main()
