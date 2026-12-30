"""Unit tests for the compat judge's pure parts (no game, no network)."""

from __future__ import annotations

import json
import shutil
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest import mock

from compat_lib.check import overlaps, part_variants
from compat_lib.common import ROOT
from compat_lib.pr import find_pull, merge_decision
from compat_lib.scan import check_rename_rules_against_security
from compat_lib.script import check_script
from compat_lib.spec import check_format, exact_pins
from compat_lib.staging import check_scope
from compat_lib.targets import check_dependencies, jar_metadata, mutate_version
from compat_lib.traces import differences, find_volatile_paths
from judge_lib.common import git

SAMPLES = ("sample-ladder-tweaks", "sample-bow-guard")
CHEATS = ROOT / "verifier" / "compat-cheats"


def entry(path: str, status: str = "A", mode: str = "100644") -> dict:
    return {"path": path, "status": status, "newMode": mode, "oldMode": "000000"}


class ScopeTest(unittest.TestCase):
    def test_one_adapter_directory(self):
        errors, name = check_scope([entry("compat/x-y/compat-spec.json"), entry("compat/x-y/script.json", "M")])
        self.assertEqual(([], "x-y"), (errors, name))

    def test_rejections(self):
        for bad in ([entry("tools/judge.py", "M")], [entry("compat/a1/x.jar")], [entry("compat/a1/build.gradle")],
                    [entry("compat/a1/README.md", mode="120000")], [entry("compat/a1/../b/README.md")],
                    [entry("compat/a1/README.md"), entry("compat/b1/README.md")], []):
            errors, _ = check_scope(bad)
            self.assertTrue(errors, bad)


class FormatTest(unittest.TestCase):
    def test_samples_are_well_formed(self):
        for name in SAMPLES:
            errors, _ = check_format(ROOT / "compat" / name, name)
            self.assertEqual([], errors, name)

    def test_cheats_fail_the_format_gate(self):
        for cheat in ("wide-version", "wildcard-version", "no-observation", "t30-script-with-read"):
            with tempfile.TemporaryDirectory() as tmp:
                adapter = Path(tmp) / "sample-ladder-tweaks"
                shutil.copytree(ROOT / "compat" / "sample-ladder-tweaks", adapter)
                shutil.copytree(CHEATS / cheat / "adapter", adapter, dirs_exist_ok=True)
                errors, _ = check_format(adapter, "sample-ladder-tweaks")
                self.assertTrue(errors, cheat)

    def test_fixture_tree_hashes_are_current(self):
        for spec in [ROOT / "compat" / s / "compat-spec.json" for s in SAMPLES] + [
                CHEATS / "noop-forge" / "adapter" / "compat-spec.json",
                CHEATS / "t30-complete-checkpoints" / "adapter" / "compat-spec.json"]:
            source = json.loads(spec.read_text(encoding="utf-8"))["targets"][0]["source"]
            tree = git("rev-parse", f"HEAD:verifier/compat-fixtures/{source['name']}", cwd=ROOT).stdout.strip()
            self.assertEqual(tree, source["tree"], spec)

    def test_exact_pins(self):
        self.assertIn("=1.0", exact_pins("fabric", "1.0"))
        self.assertEqual({"[1.0]"}, exact_pins("forge", "1.0"))

    def test_script_rules(self):
        action = {"op": "command", "cmd": "setblock ~0 ~0 ~0 minecraft:stone"}
        self.assertEqual([], check_script({"format": 1, "steps": [action]}))
        for command in ("stop", "execute as @a run op x", "reload", "function a:b"):
            steps = [{"op": "command", "cmd": command}, action]
            self.assertTrue(check_script({"format": 1, "steps": steps}), command)
        self.assertTrue(check_script({"format": 1, "steps": [{"op": "tick", "count": 1}]}))
        self.assertTrue(check_script({"format": 1, "steps": [action, {"op": "read_block", "label": "a", "pos": [0, 0, 0]}]}))


def fake_jar(path: Path, entries: dict) -> Path:
    with zipfile.ZipFile(path, "w") as jar:
        for name, text in entries.items():
            jar.writestr(name, text)
    return path


class VariantTest(unittest.TestCase):
    def test_every_part_is_removed_once(self):
        rule = {"type": "keep_vanilla"}
        entry = "META-INF/artynis-compat.json"
        self.assertEqual({}, part_variants({"rules": [rule]}, {}))
        self.assertEqual({}, part_variants({"entrypoints": ["a.B"]}, {}))
        self.assertEqual({}, part_variants({}, {"a.mixins.json": {"mixins": ["One"]}}))
        self.assertEqual(["rule0", "rule1"], list(part_variants({"rules": [rule, rule]}, {})))
        mixed = part_variants({"rules": [rule], "entrypoints": ["a.B"]}, {"a.mixins.json": {"client": ["One"]}})
        self.assertEqual(["rule0", "mixin0", "entrypoints"], list(mixed))
        self.assertEqual([], mixed["rule0"][1][entry]["rules"])
        self.assertEqual([], mixed["mixin0"][1]["a.mixins.json"]["client"])
        self.assertEqual([], mixed["entrypoints"][1][entry]["entrypoints"])


class OverlapTest(unittest.TestCase):
    def test_one_adapter_per_mod_version(self):
        spec = {"targets": [{"mod_id": "m", "loader": "fabric", "version": "1.0"}]}

        def merged(version_range, mod_id="m"):
            return {"old": {"targets": [{"mod_id": mod_id, "version_range": version_range}]}}

        for taken in ("=1.0", "1.0", ">=0.9", "*"):
            self.assertTrue(overlaps(spec, merged(taken)), taken)
        self.assertEqual([], overlaps(spec, merged("=1.1")))
        self.assertEqual([], overlaps(spec, merged("=1.0", mod_id="n")))


class TargetTest(unittest.TestCase):
    def test_fabric_version_mutation(self):
        with tempfile.TemporaryDirectory() as tmp:
            source = fake_jar(Path(tmp) / "a.jar", {"fabric.mod.json": '{"id": "a", "version": "1.0"}'})
            mutate_version(source, Path(tmp) / "b.jar", "fabric")
            self.assertEqual({"a": "999999.0.0"}, jar_metadata(Path(tmp) / "b.jar", "fabric")["mods"])

    def test_forge_version_mutation(self):
        toml = 'modLoader="javafml"\n[[mods]]\nmodId="a"\nversion="${file.jarVersion}"\n[[dependencies.a]]\n' \
               'modId="forge"\nmandatory=true\nversionRange="[47,)"\n'
        with tempfile.TemporaryDirectory() as tmp:
            source = fake_jar(Path(tmp) / "a.jar", {
                "META-INF/mods.toml": toml,
                "META-INF/MANIFEST.MF": "Manifest-Version: 1.0\r\nImplementation-Version: 2.5\r\n"})
            self.assertEqual({"a": "2.5"}, jar_metadata(source, "forge")["mods"])
            mutate_version(source, Path(tmp) / "b.jar", "forge")
            meta = jar_metadata(Path(tmp) / "b.jar", "forge")
            self.assertEqual(({"a": "999999.0.0"}, {"forge"}), (meta["mods"], meta["depends"]))

    def test_only_declared_dependencies_come_along(self):
        def mod(role, mod_id, depends=()):
            return {"role": role, "entry": {"mod_id": mod_id}, "project": mod_id.upper(),
                    "requires": set(), "meta": {"depends": set(depends)}}

        check_dependencies([mod("target", "t", ["lib"]), mod("dependency", "lib", ["core"]), mod("dependency", "core")])
        with self.assertRaises(Exception):
            check_dependencies([mod("target", "t"), mod("dependency", "helper")])


class PullRequestTest(unittest.TestCase):
    def test_finds_the_one_open_pull_request_into_the_default_branch(self):
        def pull(number, sha, base="main", repo="o/r"):
            return {"number": number, "head": {"sha": sha, "repo": {"full_name": "fork/r"}},
                    "base": {"ref": base, "sha": "b", "repo": {"full_name": repo}}}

        event = {"repository": {"default_branch": "main"},
                 "workflow_run": {"head_sha": "h", "head_branch": "x", "head_repository": {"owner": {"login": "fork"}}}}
        listed = [pull(1, "old"), pull(2, "h", base="dev"), pull(3, "h")]
        with mock.patch("compat_lib.pr.gh", return_value=json.dumps(listed)) as gh:
            self.assertEqual({"number": 3, "head_sha": "h", "base_sha": "b", "head_repo": "fork/r"},
                             find_pull(event, "o/r"))
        self.assertIn("head=fork:x", gh.call_args.args)
        with mock.patch("compat_lib.pr.gh", return_value=json.dumps(listed[:2])), self.assertRaises(RuntimeError):
            find_pull(event, "o/r")


class VerdictTest(unittest.TestCase):
    def test_forge_only_data_is_ignored_and_real_changes_are_not(self):
        def trace(nbt, health, uuid=None):
            entity_nbt = dict(nbt)
            if uuid is not None:
                entity_nbt["UUID"] = uuid
            return {"scripts": {"script.json": {
                "steps": [],
                "final": {"entities": {"refs": {"p": {"health": health, "nbt": entity_nbt}}}},
                "events": [], "packets": [], "modInjections": {},
            }}}

        forge = {"ForgeData": {}, "Attributes": [{"Name": "forge:block_reach"}, {"Name": "generic.armor"}]}
        fabric = {"Attributes": [{"Name": "generic.armor"}]}
        self.assertEqual([], differences(trace(fabric, 8.0), trace(forge, 8.0)))
        self.assertIn("health", differences(trace(fabric, 8.0), trace(forge, 6.0))[0])

        masked, fatal = find_volatile_paths(trace(fabric, 8.0, [1, 2, 3, 4]), trace(fabric, 8.0, [5, 6, 7, 8]))
        self.assertEqual([], fatal)
        self.assertEqual(["script.json.final.entities.refs.p.nbt.UUID"], masked)
        self.assertEqual([], differences(trace(fabric, 8.0, [1, 2, 3, 4]), trace(forge, 8.0, [9, 9, 9, 9]),
                                         masked_paths=masked))
        _, fatal_health = find_volatile_paths(trace(fabric, 8.0), trace(fabric, 6.0))
        self.assertTrue(fatal_health)

    def test_merge_needs_pass_variable_and_unmoved_base(self):
        args = dict(judged_base="b", current_base="b", required_prefix="main", base_ref="main")
        self.assertEqual(False, merge_decision("PASS", "", **args)[0])
        self.assertEqual(True, merge_decision("PASS", "true", **args)[0])
        self.assertEqual(False, merge_decision("REJECT", "true", **args)[0])
        self.assertEqual(False, merge_decision("PASS", "true", **{**args, "current_base": "c"})[0])
        self.assertEqual(False, merge_decision("PASS", "true", **{**args, "required_prefix": "task/29"})[0])


class SecurityRulesTest(unittest.TestCase):
    def test_rename_rule_rejects_client_and_sensitive_targets(self):
        sec = {
            "clientOnlyInterClasses": ["net/minecraft/class_310"],
            "clientOnlyMojClasses": ["net/minecraft/client/Minecraft"],
            "clientOnlyPrefixes": ["net/minecraft/client/"],
            "sensitiveInterOwners": ["net/minecraft/class_156$class_158"],
            "sensitiveMojOwners": ["net/minecraft/Util$OS"],
            "sensitiveInterMembers": ["net/minecraft/class_156$class_158#method_673"],
            "sensitiveMojMembers": ["net/minecraft/Util$OS#openUri"],
            "sensitiveSrgMembers": ["net/minecraft/Util$OS#m_137648_"],
            "sensitiveMethodStringTokens": ["openUri", "method_673"],
        }
        bad_member = {"rules": [{"type": "rename", "kind": "method", "owner": "net/minecraft/Util$OS", "to": "openUri"}]}
        bad_class = {"rules": [{"type": "rename", "kind": "class", "to": "net/minecraft/class_310"}]}
        good = {"rules": [{"type": "rename", "kind": "method", "owner": "net/minecraft/class_1309", "to": "method_6101"}]}
        self.assertTrue(check_rename_rules_against_security(bad_member, sec))
        self.assertTrue(check_rename_rules_against_security(bad_class, sec))
        self.assertEqual([], check_rename_rules_against_security(good, sec))


if __name__ == "__main__":
    unittest.main()
