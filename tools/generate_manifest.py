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


def find_jar(roots: list[Path], pattern: str) -> str:
    for root in roots:
        if not root.exists():
            continue
        hits = sorted(root.rglob(pattern))
        if hits:
            return str(hits[-1])
    raise FileNotFoundError(f"Missing jar matching {pattern} under {[str(r) for r in roots]}")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    args = parser.parse_args()

    javac = javac17_exe()
    java = java17_exe()

    search_roots = [
        CACHE / "forge-client" / "libraries",
        CACHE / "forge-server" / "libraries",
        CACHE / "mc-client-libs",
    ]
    cp_jars = [
        find_jar(search_roots, "asm-9.*.jar"),
        find_jar(search_roots, "asm-tree-9.*.jar"),
        find_jar(search_roots, "asm-commons-9.*.jar"),
        find_jar(search_roots, "asm-analysis-9.*.jar"),
        find_jar(search_roots, "asm-util-9.*.jar"),
        find_jar(search_roots, "gson-*.jar"),
        find_jar(search_roots, "securejarhandler-*.jar"),
        find_jar(search_roots, "modlauncher-*.jar"),
        find_jar(search_roots, "forgespi-*.jar"),
        find_jar(search_roots, "coremods-*.jar"),
        find_jar(search_roots, "fmlloader-*.jar"),
        find_jar(search_roots, "fmlcore-*.jar"),
        find_jar(search_roots, "eventbus-*.jar"),
        find_jar(search_roots, "mergetool-*-api.jar"),
        find_jar(search_roots, "typetools-*.jar"),
        find_jar(search_roots, "nashorn-core-*.jar"),
        find_jar(search_roots, "commons-lang3-*.jar"),
        find_jar(search_roots, "slf4j-api-*.jar"),
        find_jar(search_roots, "log4j-api-*.jar"),
        find_jar(search_roots, "log4j-core-*.jar"),
        find_jar(search_roots, "logging-*.jar"),
        find_jar(search_roots, "unsafe-*.jar"),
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
