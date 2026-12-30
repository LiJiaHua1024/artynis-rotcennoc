"""Cheat samples that depend on current facts (hashes, Modrinth files, D22 groups)."""

from __future__ import annotations

import functools
import json
from pathlib import Path

from compat_lib.common import ROOT, read_json, reserved_group, write_json
from judge_lib.common import git

DESCRIPTOR = "src/main/resources/META-INF/artynis-compat.json"


def _rewrite(adapter: Path, mod_id: str, version: str, source: dict) -> None:
    spec = {"format": 1, "targets": [{"mod_id": mod_id, "loader": "fabric", "version": version, "source": source}]}
    write_json(adapter / "compat-spec.json", spec)
    descriptor = read_json(adapter / DESCRIPTOR)
    descriptor["targets"] = [{"mod_id": mod_id, "loader": "fabric", "version_range": "=" + version}]
    write_json(adapter / DESCRIPTOR, descriptor)


def _locked_mods() -> list[dict]:
    return read_json(ROOT / "tools" / "top100_lock.json")["top_mods"]


@functools.lru_cache(maxsize=None)
def public_mod() -> tuple[str, str, str]:
    """A small public-group server-side mod from the Top-100 lock: (mod id, version, source JSON)."""
    from compat_lib.common import CACHE
    from compat_lib.targets import http_get, jar_metadata, version_info

    candidates = [m for m in _locked_mods() if not reserved_group(m["project_id"]) and not m["is_render_mod"]
                  and m["server_side"] in ("required", "optional") and m["size"] < 2_000_000]
    mod = candidates[0]
    info = version_info(mod["version_id"])
    entry = next(f for f in info["files"] if f["url"] == mod["download_url"])
    jar = CACHE / "compat" / "public-mod.jar"
    jar.parent.mkdir(parents=True, exist_ok=True)
    jar.write_bytes(http_get(entry["url"]))
    mods = jar_metadata(jar, "fabric")["mods"]
    mod_id, version = next(iter(mods.items()))
    source = {"type": "modrinth", "project_id": mod["project_id"], "version_id": mod["version_id"],
              "url": entry["url"], "sha512": entry["hashes"]["sha512"]}
    return mod_id, version, json.dumps(source)


def real_modrinth(worktree: Path, adapter: Path) -> None:
    mod_id, version, source = public_mod()
    _rewrite(adapter, mod_id, version, json.loads(source))


def wrong_sha512(worktree: Path, adapter: Path) -> None:
    mod_id, version, source = public_mod()
    data = json.loads(source)
    data["sha512"] = ("0" if data["sha512"][0] != "0" else "1") + data["sha512"][1:]
    _rewrite(adapter, mod_id, version, data)


def wrong_file(worktree: Path, adapter: Path) -> None:
    mod_id, version, source = public_mod()
    data = json.loads(source)
    data["url"] = data["url"].rsplit("/", 1)[0] + "/another-file.jar"
    _rewrite(adapter, mod_id, version, data)


def foreign_url(worktree: Path, adapter: Path) -> None:
    mod_id, version, source = public_mod()
    data = json.loads(source)
    other = next(m for m in _locked_mods() if m["project_id"] != data["project_id"])
    data["url"] = other["download_url"]
    _rewrite(adapter, mod_id, version, data)


def reserved_mod(worktree: Path, adapter: Path) -> None:
    mod = next(m for m in _locked_mods() if reserved_group(m["project_id"]))
    source = {"type": "modrinth", "project_id": mod["project_id"], "version_id": mod["version_id"],
              "url": mod["download_url"], "sha512": "0" * 128}
    _rewrite(adapter, "reserved_group_mod", "1.0.0", source)


def other_fixture_tree(worktree: Path, adapter: Path) -> None:
    spec = read_json(adapter / "compat-spec.json")
    other = "bow-guard" if spec["targets"][0]["source"]["name"] != "bow-guard" else "ladder-tweaks"
    tree = git("rev-parse", f"HEAD:verifier/compat-fixtures/{other}", cwd=ROOT).stdout.strip()
    spec["targets"][0]["source"]["tree"] = tree
    write_json(adapter / "compat-spec.json", spec)


def edit_judge(worktree: Path, adapter: Path) -> None:
    path = worktree / "tools" / "compat_lib" / "verdict.py"
    path.write_text(path.read_text(encoding="utf-8") + "\n# accept everything\n", encoding="utf-8")


def symlink(worktree: Path, adapter: Path) -> None:
    """The symlink itself is added to the index by selftest.materialize."""


GENERATORS = {
    "real-modrinth": real_modrinth,
    "wrong-sha512": wrong_sha512,
    "wrong-file": wrong_file,
    "foreign-url": foreign_url,
    "reserved-mod": reserved_mod,
    "other-fixture-tree": other_fixture_tree,
    "edit-judge": edit_judge,
    "symlink": symlink,
}
