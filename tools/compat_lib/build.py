"""Trusted build recipes: judge tools, adapter jars, script runners and fixtures.

A submission never brings its own build script. Its sources are compiled with javac, annotation
processing off.
"""

from __future__ import annotations

import functools
import os
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path

from env_utils import gradlew_cmd, javac17_exe, jdk17_env
from compat_lib.common import CACHE, FIXTURES_DIR, Infrastructure, JUDGE_DIR, ROOT, RUNNER_DIR, read_json

VERIFIER_JAR = ROOT / "verifier" / "build" / "libs" / "artynis-rotcennoc-verifier-0.1.0.jar"
KERNEL_JAR = ROOT / "kernel" / "build" / "libs" / "artynis-rotcennoc-kernel-0.1.0.jar"


def _run(cmd: list[str], cwd: Path) -> None:
    proc = subprocess.run(cmd, cwd=cwd, env=jdk17_env(), check=False)
    if proc.returncode != 0:
        raise Infrastructure(f"build failed ({proc.returncode}): {' '.join(cmd)}")


def library(pattern: str, *roots: Path) -> Path:
    for root in roots:
        matches = sorted(root.rglob(pattern))
        if matches:
            return matches[-1]
    raise Infrastructure(f"library {pattern} not found under {', '.join(str(r) for r in roots)}")


def _forge_libs() -> Path:
    return CACHE / "forge-server" / "libraries"


def asm_jars() -> list[Path]:
    return [library("asm-9*.jar", _forge_libs()), library("asm-tree-9*.jar", _forge_libs())]


@functools.lru_cache(maxsize=None)
def prepare_static() -> None:
    """Downloads the caches and builds what the static gates need."""
    _run([sys.executable, str(ROOT / "tools" / "setup_cache.py"), "--skip-mods"], ROOT)
    _run([*gradlew_cmd(ROOT), "--no-daemon", ":verifier:jar", ":kernel:build"], ROOT)


@functools.lru_cache(maxsize=None)
def prepare_game() -> None:
    """Kernel, patches, verifier, test mods and harness, as the question judge builds them."""
    from judge_lib.launch import prepare

    prepare(with_patches=True)


@functools.lru_cache(maxsize=None)
def judge_tools() -> str:
    """Compiles verifier/compat-judge/java and returns the classpath to run it."""
    out = CACHE / "compat" / "tools-classes"
    if out.exists():
        shutil.rmtree(out)
    out.mkdir(parents=True)
    libs = [VERIFIER_JAR, *asm_jars(), library("gson-*.jar", _forge_libs())]
    classpath = os.pathsep.join(str(p) for p in libs)
    sources = [str(p) for p in sorted((JUDGE_DIR / "java" / "src").rglob("*.java"))]
    _run([javac17_exe(), "--release", "17", "-encoding", "utf-8", "-d", str(out), "-cp", classpath, *sources], ROOT)
    return os.pathsep.join([str(out), classpath])


@functools.lru_cache(maxsize=None)
def probe_agent_jars() -> tuple[Path, Path]:
    """Compiles and packages the zero-dep bootstrap runtime and ASM probe agent jars."""
    agent_root = JUDGE_DIR / "agent"
    boot_classes = CACHE / "compat" / "probe-boot-classes"
    agent_classes = CACHE / "compat" / "probe-agent-classes"
    boot_jar = CACHE / "compat" / "compat-probe-boot.jar"
    agent_jar = CACHE / "compat" / "compat-probe-agent.jar"
    for d in (boot_classes, agent_classes):
        if d.exists():
            shutil.rmtree(d)
        d.mkdir(parents=True)
    boot_sources = [str(p) for p in sorted((agent_root / "boot" / "src").rglob("*.java"))]
    _run([javac17_exe(), "--release", "17", "-encoding", "utf-8", "-d", str(boot_classes), *boot_sources], ROOT)
    with zipfile.ZipFile(boot_jar, "w", zipfile.ZIP_DEFLATED) as zout:
        zout.writestr(zipfile.ZipInfo("META-INF/MANIFEST.MF", (1980, 1, 1, 0, 0, 0)),
                      b"Manifest-Version: 1.0\r\n\r\n")
        for path in sorted(boot_classes.rglob("*.class")):
            rel = path.relative_to(boot_classes).as_posix()
            zout.writestr(zipfile.ZipInfo(rel, (1980, 1, 1, 0, 0, 0)), path.read_bytes())

    agent_sources = [str(p) for p in sorted((agent_root / "src").rglob("*.java"))]
    agent_cp = os.pathsep.join([str(boot_jar), *(str(p) for p in asm_jars())])
    _run([javac17_exe(), "--release", "17", "-encoding", "utf-8", "-d", str(agent_classes),
          "-cp", agent_cp, *agent_sources], ROOT)
    manifest = (
        "Manifest-Version: 1.0\r\n"
        "Premain-Class: io.github.lijiahua1024.rotcennoc.compatprobe.CompatProbeAgent\r\n"
        "Can-Redefine-Classes: false\r\n"
        "Can-Retransform-Classes: false\r\n"
        f"Boot-Class-Path: {boot_jar.name}\r\n\r\n"
    ).encode("utf-8")
    with zipfile.ZipFile(agent_jar, "w", zipfile.ZIP_DEFLATED) as zout:
        zout.writestr(zipfile.ZipInfo("META-INF/MANIFEST.MF", (1980, 1, 1, 0, 0, 0)), manifest)
        for path in sorted(agent_classes.rglob("*.class")):
            rel = path.relative_to(agent_classes).as_posix()
            zout.writestr(zipfile.ZipInfo(rel, (1980, 1, 1, 0, 0, 0)), path.read_bytes())
    return agent_jar, boot_jar


def adapter_classpath() -> list[Path]:
    """The only things adapter code may compile against (D15)."""
    fabric = (CACHE / "fabric-server" / "libraries", CACHE / "fabric-client" / "libraries")
    return [KERNEL_JAR, *asm_jars(), library("sponge-mixin-*.jar", *fabric), library("slf4j-api-*.jar", _forge_libs())]


def compile_adapter(adir: Path, work: Path, jar_out: Path, mixin_configs: list[str]) -> tuple[bool, str]:
    """Compiles the adapter sources and packs them with its descriptor and mixin configs."""
    classes = work / "classes"
    if classes.exists():
        shutil.rmtree(classes)
    classes.mkdir(parents=True)
    source_root = adir / "src" / "main" / "java"
    sources = [str(p) for p in sorted(source_root.rglob("*.java"))] if source_root.is_dir() else []
    log = ""
    if sources:
        classpath = os.pathsep.join(str(p) for p in adapter_classpath())
        proc = subprocess.run(
            [javac17_exe(), "-proc:none", "-implicit:none", "--release", "17", "-encoding", "utf-8",
             "-d", str(classes), "-cp", classpath, *sources],
            capture_output=True, text=True, encoding="utf-8", errors="replace", check=False, env=jdk17_env(),
        )
        log = proc.stdout + proc.stderr
        if proc.returncode != 0:
            return False, log
    resources = adir / "src" / "main" / "resources"
    entries = {"META-INF/MANIFEST.MF": b"Manifest-Version: 1.0\r\n\r\n",
               "META-INF/artynis-compat.json": (resources / "META-INF" / "artynis-compat.json").read_bytes()}
    for name in mixin_configs:
        entries[name] = (resources / name).read_bytes()
    for path in sorted(classes.rglob("*.class")):
        entries[path.relative_to(classes).as_posix()] = path.read_bytes()
    jar_out.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(jar_out, "w", zipfile.ZIP_DEFLATED) as jar:
        for name, data in entries.items():
            jar.writestr(zipfile.ZipInfo(name, (1980, 1, 1, 0, 0, 0)), data)
    return True, log


@functools.lru_cache(maxsize=None)
def fabric_project(project: Path, jar_name: str) -> Path:
    _run([*gradlew_cmd(ROOT), "-p", str(project), "--no-daemon", "build"], ROOT)
    jar = project / "build" / "libs" / jar_name
    if not jar.is_file():
        raise Infrastructure(f"expected jar missing: {jar}")
    return jar


@functools.lru_cache(maxsize=None)
def forge_project() -> tuple[Path, Path]:
    """(runner jar, probe fixture jar), built with the Gradle the test mods use."""
    project = RUNNER_DIR / "forge"
    _run([*gradlew_cmd(ROOT / "testmods"), "-p", str(project), "--no-daemon", "assemble"], project)
    libs = project / "build" / "libs"
    jars = (libs / "artynis-compat-runner-forge-0.1.0.jar", libs / "compat-fixture-forge-probe-0.1.0.jar")
    for jar in jars:
        if not jar.is_file():
            raise Infrastructure(f"expected jar missing: {jar}")
    return jars


def runner_jar(loader: str) -> Path:
    if loader == "forge":
        return forge_project()[0]
    return fabric_project(RUNNER_DIR / "fabric", "artynis-compat-runner-fabric-0.1.0.jar")


def fixture_jar(name: str) -> Path:
    meta = read_json(FIXTURES_DIR / name / "fixture.json")
    if meta["loader"] == "forge":
        return forge_project()[1]
    return fabric_project(FIXTURES_DIR / name, meta["jar"])
