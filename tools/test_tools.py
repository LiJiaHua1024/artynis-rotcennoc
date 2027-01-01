"""Unit tests for tools/ cross-platform helpers, local guards, and Top-100 audit shard merging."""

from __future__ import annotations

import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

TOOLS_DIR = Path(__file__).resolve().parent
if str(TOOLS_DIR) not in sys.path:
    sys.path.insert(0, str(TOOLS_DIR))

import env_utils
import run_top100_audit
import verify_task07_c5_top100_worldrun as c5_worldrun


def _make_group_result(name: str, crashed: bool = False, new_non_render_fail: bool = False) -> dict:
    diff = (
        {
            "status": "crashed",
            "baseline_exit": 0,
            "engine_exit": 1,
            "baseline_has_result": True,
            "engine_has_result": False,
            "new_mixin_failures": [],
            "new_load_errors": [],
        }
        if crashed
        else {
            "status": "ok",
            "baseline_targets": 100,
            "engine_targets": 100,
            "baseline_mixin_failures": 0,
            "engine_mixin_failures": 1 if new_non_render_fail else 0,
            "new_mixin_failure_count": 1 if new_non_render_fail else 0,
            "new_mixin_failures": (
                [
                    {
                        "phase": "apply",
                        "mod_id": "fake_mod",
                        "config": "fake.mixins.json",
                        "mixin_class": "com.example.FakeMixin",
                        "target_class": "net.minecraft.class_1",
                        "exception": "InvalidInjectionException",
                        "message": "Fake failure",
                    }
                ]
                if new_non_render_fail
                else []
            ),
            "baseline_load_errors": 0,
            "engine_load_errors": 0,
            "new_load_error_count": 0,
            "new_load_errors": [],
        }
    )
    return {
        "name": name,
        "side": "client",
        "category": "non_render",
        "primary_slugs": [],
        "added_dep_slugs": [],
        "external_deps": [],
        "baseline": {"exit_code": 0},
        "engine": {"exit_code": 1 if crashed else 0},
        "diff": diff,
    }


class ToolsUnitTests(unittest.TestCase):
    def test_parse_and_select_shards(self) -> None:
        self.assertEqual(env_utils.parse_shard("2/4"), (2, 4))
        with self.assertRaises(ValueError):
            env_utils.parse_shard("0/3")
        with self.assertRaises(ValueError):
            env_utils.parse_shard("4/3")
        items = ["G1", "G2", "G3", "G4", "G5"]
        combined = []
        for idx in range(1, 4):
            combined.extend(env_utils.select_shard_items(items, idx, 3))
        self.assertEqual(sorted(combined), sorted(items))

    def test_java_home_missing_raises(self) -> None:
        old = os.environ.pop("JAVA_HOME", None)
        try:
            with self.assertRaises(RuntimeError):
                env_utils.find_jdk17()
        finally:
            if old is not None:
                os.environ["JAVA_HOME"] = old

    def test_local_full_guard_blocks_without_flag(self) -> None:
        env = os.environ.copy()
        env.pop("CI", None)
        env.pop("GITHUB_ACTIONS", None)
        proc = subprocess.run(
            [sys.executable, str(TOOLS_DIR / "verify_all.py")],
            env=env,
            capture_output=True,
            text=True,
        )
        self.assertEqual(proc.returncode, 2)
        self.assertIn("--allow-local-full", proc.stderr)

    def test_mod_audit_merge_passes_and_rejects_missing_or_empty_shard(self) -> None:
        all_names = ["NR1", "NR2", "NR3", "NR4", "NR5", "NR6"]
        with tempfile.TemporaryDirectory() as tmp:
            td = Path(tmp)
            for idx in (1, 2, 3):
                selected = env_utils.select_shard_items(all_names, idx, 3)
                payload = {
                    "schema_version": 1,
                    "shard_index": idx,
                    "shard_total": 3,
                    "all_group_names": all_names,
                    "expected_group_names": selected,
                    "groups": [_make_group_result(n) for n in selected],
                }
                (td / f"shard-{idx}-of-3.json").write_text(json.dumps(payload), encoding="utf-8")

            ok_out = run_top100_audit.merge_shards(td, 3, td / "merged_ok.json", expected_group_names=all_names)
            self.assertTrue(ok_out["merge"]["passed"])
            self.assertEqual(ok_out["merge"]["found_shards"], 3)
            self.assertEqual(ok_out["summary"]["groups_total"], 6)

            # Empty shard 2 must fail
            (td / "shard-2-of-3.json").write_text("", encoding="utf-8")
            empty_out = run_top100_audit.merge_shards(td, 3, td / "merged_empty.json", expected_group_names=all_names)
            self.assertFalse(empty_out["merge"]["passed"])

            # Missing shard 2 must fail
            (td / "shard-2-of-3.json").unlink()
            miss_out = run_top100_audit.merge_shards(td, 3, td / "merged_miss.json", expected_group_names=all_names)
            self.assertFalse(miss_out["merge"]["passed"])
            self.assertEqual(miss_out["merge"]["found_shards"], 2)

    def test_c5_error_diff_hardening_and_exact_env_ignore(self) -> None:
        env_ignored_msg = next(iter(c5_worldrun.IGNORED_TEST_ENV_ERRORS))

        def make_c5_group(name: str, extra_errors: list[dict], *, is_render: bool = False) -> dict:
            unignored, ignored = c5_worldrun.filter_extra_errors(extra_errors)
            is_err_fail = len(unignored) > 0
            return {
                "name": name,
                "side": "client",
                "category": "render" if is_render else "non_render",
                "is_render_group": is_render,
                "primary_slugs": [],
                "added_dep_slugs": [],
                "external_deps": [],
                "excluded_baseline_broken": [],
                "status": "NEW_ERROR_DIFF" if is_err_fail else "BOTH_PASSED",
                "is_new_group_failure": False,
                "is_new_error_failure": is_err_fail,
                "new_failure_class": "NEW_ERROR_LOG" if is_err_fail else "",
                "new_failure_detail": "new errors" if is_err_fail else "",
                "baseline_error_count": 0,
                "engine_error_count": sum(x["count"] for x in extra_errors),
                "extra_error_unique": len(extra_errors),
                "extra_error_total": sum(x["count"] for x in extra_errors),
                "extra_errors": extra_errors,
                "ignored_extra_error_unique": len(ignored),
                "ignored_extra_error_total": sum(x["count"] for x in ignored),
                "ignored_extra_errors": ignored,
                "unignored_extra_error_unique": len(unignored),
                "unignored_extra_error_total": sum(x["count"] for x in unignored),
                "unignored_extra_errors": unignored,
                "baseline": {"passed": True},
                "engine": {"passed": True},
            }

        # 1. Exact test-env error only -> ignored with explicit reason, passes
        g_env_only = make_c5_group(
            "NR2",
            [{"normalized": env_ignored_msg, "count": 1, "sample_raw": env_ignored_msg}],
        )
        res_env = c5_worldrun.summarize_results([g_env_only], 1200)
        self.assertTrue(res_env["passed"])
        self.assertEqual(res_env["summary"]["ignored_extra_errors_non_render_total"], 1)
        self.assertEqual(res_env["summary"]["unignored_extra_errors_non_render_total"], 0)
        self.assertTrue(g_env_only["ignored_extra_errors"][0]["ignore_reason"])

        # 2. Substring/modified variant of ignored text must NOT be ignored -> fails
        g_near_miss = make_c5_group(
            "NR2",
            [{"normalized": env_ignored_msg + " extra", "count": 1, "sample_raw": env_ignored_msg + " extra"}],
        )
        res_near = c5_worldrun.summarize_results([g_near_miss], 1200)
        self.assertFalse(res_near["passed"])
        self.assertEqual(res_near["summary"]["new_error_groups_non_render"], 1)

        # 3. Real mod error on non-render group -> fails even if both worlds ran 1200 ticks
        g_mod_err = make_c5_group(
            "NR1",
            [{
                "normalized": "[Render thread/ERROR]: Parsing error loading recipe foo:bar | JsonSyntaxException: Unknown condition type: foo:flag",
                "count": 2,
                "sample_raw": "[12:00:00] [Render thread/ERROR]: Parsing error loading recipe foo:bar",
            }],
        )
        res_fail = c5_worldrun.summarize_results([g_env_only, g_mod_err], 1200)
        self.assertFalse(res_fail["passed"])
        self.assertEqual(res_fail["summary"]["new_error_groups_non_render"], 1)
        self.assertEqual(res_fail["summary"]["unignored_extra_errors_non_render_total"], 2)
        self.assertEqual(res_fail["new_non_render_error_failures"][0]["group"], "NR1")

        # 4. Only R1_sodium_stack remains D3 render-exempt; R2_embeddium failures/errors must fail C5
        g_render_err = make_c5_group(
            "R1_sodium_stack",
            [{"normalized": "[Render thread/ERROR]: Shader compile error", "count": 1, "sample_raw": "err"}],
            is_render=True,
        )
        res_render = c5_worldrun.summarize_results([g_env_only, g_render_err], 1200)
        self.assertTrue(res_render["passed"])

        g_embeddium_err = make_c5_group(
            "R2_embeddium",
            [{"normalized": "[Render thread/ERROR]: Embeddium crash", "count": 1, "sample_raw": "err"}],
            is_render=True,
        )
        res_emb_err = c5_worldrun.summarize_results([g_env_only, g_embeddium_err], 1200)
        self.assertFalse(res_emb_err["passed"])
        self.assertEqual(res_emb_err["summary"]["new_error_groups_non_render"], 1)
        self.assertEqual(res_emb_err["new_non_render_error_failures"][0]["group"], "R2_embeddium")

        g_embeddium_fail = make_c5_group("R2_embeddium", [], is_render=True)
        g_embeddium_fail["status"] = "NEW_FAILURE"
        g_embeddium_fail["is_new_group_failure"] = True
        g_embeddium_fail["new_failure_class"] = "WORLD_TICK_CRASH"
        g_embeddium_fail["new_failure_detail"] = "crash"
        res_emb_fail = c5_worldrun.summarize_results([g_env_only, g_embeddium_fail], 1200)
        self.assertFalse(res_emb_fail["passed"])
        self.assertEqual(res_emb_fail["summary"]["new_failures_non_render"], 1)
        self.assertEqual(res_emb_fail["summary"]["new_failures_render_d3"], 0)

        cls_emb, _ = c5_worldrun.classify_failure(
            "render", False, ["MixinApplyError: failed"], None,
            render_exempt=c5_worldrun.is_render_exempt_group({"name": "R2_embeddium", "category": "render"}),
        )
        self.assertEqual(cls_emb, "MIXIN_FAILURE_OTHER")

        # 5. Shard merge must fail when any non-render group has unignored extra errors
        with tempfile.TemporaryDirectory() as tmp:
            td = Path(tmp)
            shard1 = {
                "schema_version": 1,
                "shard_index": 1,
                "shard_total": 1,
                "ticks": 1200,
                "all_group_names": ["NR1", "NR2"],
                "expected_group_names": ["NR1", "NR2"],
                "groups": [g_mod_err, g_env_only],
            }
            (td / "shard-1-of-1.json").write_text(json.dumps(shard1), encoding="utf-8")
            merged = c5_worldrun.merge_shards(td, 1, td / "merged.json")
            self.assertFalse(merged["passed"])
            self.assertFalse(merged["merge"]["passed"])
            self.assertTrue(any("unignored new ERROR" in e for e in merged["merge"]["errors"]))


if __name__ == "__main__":
    unittest.main()
