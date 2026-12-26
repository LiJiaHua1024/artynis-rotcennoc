"""Verify Forge 47.4.32 patch statistics against ff5a886 baseline."""

from __future__ import annotations

import json
import sys
import zipfile
from pathlib import Path


def analyze_patch_text(text: str) -> tuple[int, int, int]:
    """Return (hunks, add_only_hunks, change_blocks_with_deletes)."""
    hunks = 0
    add_only = 0
    in_hunk = False
    has_add = False
    has_del = False

    def flush() -> None:
        nonlocal hunks, add_only
        if in_hunk:
            hunks += 1
            if has_add and not has_del:
                add_only += 1

    for line in text.splitlines():
        if line.startswith("@@ "):
            flush()
            in_hunk = True
            has_add = False
            has_del = False
        elif in_hunk:
            if line.startswith("+") and not line.startswith("+++"):
                has_add = True
            elif line.startswith("-") and not line.startswith("---"):
                has_del = True
    flush()
    return hunks, add_only, hunks - add_only


def main() -> None:
    repo_patches = Path(r"e:\artynis-rotcennoc\pilot\.cache\MinecraftForge\patches\minecraft")
    userdev_jar = Path(r"e:\artynis-rotcennoc\pilot\.cache\downloads\forge-1.20.1-47.4.32-userdev.jar")

    repo_files = sorted(repo_patches.rglob("*.java.patch"))
    r_hunks = r_add = r_del = 0
    for p in repo_files:
        h, a, d = analyze_patch_text(p.read_text(encoding="utf-8", errors="replace"))
        r_hunks += h
        r_add += a
        r_del += d

    u_files = 0
    u_hunks = u_add = u_del = 0
    with zipfile.ZipFile(userdev_jar, "r") as zf:
        for name in sorted(zf.namelist()):
            if name.startswith("patches/") and name.endswith(".java.patch"):
                u_files += 1
                text = zf.read(name).decode("utf-8", errors="replace")
                h, a, d = analyze_patch_text(text)
                u_hunks += h
                u_add += a
                u_del += d

    summary = {
        "repo_1_20_1_ff5a886": {
            "patch_files": len(repo_files),
            "hunks": r_hunks,
            "add_only_hunks": r_add,
            "modify_or_delete_hunks": r_del,
        },
        "userdev_47_4_32": {
            "patch_files": u_files,
            "hunks": u_hunks,
            "add_only_hunks": u_add,
            "modify_or_delete_hunks": u_del,
        },
    }
    print(json.dumps(summary, indent=2))


if __name__ == "__main__":
    main()
