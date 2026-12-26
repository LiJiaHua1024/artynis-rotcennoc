"""Compile and run ManifestGenerator.java to produce patches/manifest.json and patches/conflicts.json."""

from __future__ import annotations

import os
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
JAVA_SRC = ROOT / "tools" / "java" / "ManifestGenerator.java"
BUILD_DIR = CACHE / "tools-build" / "manifest-gen"


def find_jdk17() -> Path:
    env_home = os.environ.get("JAVA_HOME")
    if env_home and (Path(env_home) / "bin" / "javac.exe").exists():
        return Path(env_home)
    default = Path(r"C:\Program Files\Java\jdk-17")
    if (default / "bin" / "javac.exe").exists():
        return default
    raise FileNotFoundError("JDK 17 not found; set JAVA_HOME to JDK 17")


def find_jar(root: Path, pattern: str) -> str:
    hits = sorted(root.rglob(pattern))
    if not hits:
        raise FileNotFoundError(f"Missing jar matching {pattern} under {root}")
    return str(hits[-1])


def main() -> None:
    jdk = find_jdk17()
    javac = str(jdk / "bin" / "javac.exe")
    java = str(jdk / "bin" / "java.exe")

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
    subprocess.run(
        [javac, "-encoding", "UTF-8", "-cp", cp, "-d", str(BUILD_DIR), str(JAVA_SRC)],
        check=True,
    )
    subprocess.run(
        [
            java, "-Xmx2G", "-Dfile.encoding=UTF-8",
            f"-Dartynis.root={ROOT}",
            "-cp", f"{BUILD_DIR}{os.pathsep}{cp}",
            "ManifestGenerator",
        ],
        check=True,
    )


if __name__ == "__main__":
    main()
