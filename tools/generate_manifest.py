"""Compile and run ManifestGenerator.java to produce patches/manifest.json and patches/conflicts.json."""

from __future__ import annotations

import argparse
import os
from pathlib import Path

from env_utils import (
    default_low_priority,
    default_max_threads,
    java17_exe,
    javac17_exe,
    jvm_thread_limit_args,
    run_subprocess,
)

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
JAVA_SRC = ROOT / "tools" / "java" / "ManifestGenerator.java"
BUILD_DIR = CACHE / "tools-build" / "manifest-gen"


def find_jar(root: Path, pattern: str) -> str:
    hits = sorted(root.rglob(pattern))
    if not hits:
        raise FileNotFoundError(f"Missing jar matching {pattern} under {root}")
    return str(hits[-1])


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    args = parser.parse_args()

    javac = javac17_exe()
    java = java17_exe()

    forge_libs = CACHE / "forge-server" / "libraries"
    cp_jars = [
        find_jar(forge_libs, "asm-9.*.jar"),
        find_jar(forge_libs, "asm-tree-9.*.jar"),
        find_jar(forge_libs, "asm-commons-9.*.jar"),
        find_jar(forge_libs, "asm-analysis-9.*.jar"),
        find_jar(forge_libs, "asm-util-9.*.jar"),
        find_jar(forge_libs, "gson-*.jar"),
    ]
    cp = os.pathsep.join(cp_jars)

    BUILD_DIR.mkdir(parents=True, exist_ok=True)
    run_subprocess(
        [javac, "-encoding", "UTF-8", "-cp", cp, "-d", str(BUILD_DIR), str(JAVA_SRC)],
        check=True,
        low_priority=args.low_priority,
    )
    cmd = [
        java,
        "-Xmx2G",
        *jvm_thread_limit_args(args.max_threads),
        "-Dfile.encoding=UTF-8",
        f"-Dartynis.root={ROOT}",
        "-cp",
        f"{BUILD_DIR}{os.pathsep}{cp}",
        "ManifestGenerator",
    ]
    run_subprocess(cmd, check=True, low_priority=args.low_priority)


if __name__ == "__main__":
    main()
