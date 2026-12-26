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


if __name__ == "__main__":
    unittest.main()
