"""Builds and the two game processes of a judging run.

The game processes get no verifier system properties. The harness switches to judge mode when it
finds the case file in the server directory, which it deletes after reading.
"""

from __future__ import annotations

import json
import os
import shutil
import subprocess
import sys
import time
from pathlib import Path

from dump_real_forge_classes import FORGE_FULL, create_dir_link
from env_utils import (default_max_threads, find_jdk17, gradlew_cmd, is_windows, java17_exe, jdk17_env,
                       jvm_thread_limit_args)
from verify_fabric_api import get_fabric_classpath
from verify_task07_c1_c2_c4 import (
    FABRIC_API_JAR,
    HARNESS_JAR,
    KERNEL_JAR,
    PATCHES_JAR,
    TESTMOD_JAR,
    run_proc,
)

from judge_lib.common import CACHE, ROOT

CASE_FILE = "artynis-cases.json"
TRACE_SUBDIR = "artynis-traces"
FIXED_SEED = 20261226
SAVE_RELOAD_SCENARIO = "s09_block_entity_save_reload"
VERIFIER_JAR = ROOT / "verifier" / "build" / "libs" / "artynis-rotcennoc-verifier-0.1.0.jar"
AGENT_JAR = ROOT / "verifier" / "build" / "libs" / "artynis-rotcennoc-verifier-agent.jar"
FABRIC_CONFLICTS_DIR = ROOT / "testmods" / "fabric-conflicts-test"
FABRIC_CONFLICTS_JAR = FABRIC_CONFLICTS_DIR / "build" / "libs" / "fabric-conflicts-test-0.1.0.jar"


def _gradle(cwd: Path, *args: str) -> None:
    subprocess.run([*args], cwd=cwd, env=jdk17_env(), check=True)


def prepare(with_patches: bool) -> float:
    """Downloads caches and builds the trusted artifacts. Returns the seconds spent."""
    started = time.monotonic()
    subprocess.run([sys.executable, str(ROOT / "tools" / "setup_cache.py"), "--skip-mods"], cwd=ROOT, check=True)
    tasks = [":verifier:jar"] + ([":kernel:build", ":patches:build"] if with_patches else [])
    _gradle(ROOT, *gradlew_cmd(ROOT), "--no-daemon", *tasks)
    wrapper = gradlew_cmd(ROOT / "testmods")
    _gradle(ROOT / "testmods", *wrapper, "--no-daemon", "assemble")
    _gradle(ROOT / "verifier" / "harness", *wrapper, "-p", str(ROOT / "verifier" / "harness"), "--no-daemon",
            "assemble")
    if FABRIC_CONFLICTS_DIR.is_dir():
        _gradle(ROOT, *gradlew_cmd(ROOT), "-p", str(FABRIC_CONFLICTS_DIR), "--no-daemon", "build")
    return time.monotonic() - started


def build_composed(worktree: Path, log_file: Path, jar_out: Path) -> tuple[bool, float, str]:
    """Compiles the patches module of the composed worktree. Returns (ok, seconds, log tail)."""
    started = time.monotonic()
    proc = subprocess.run(
        [*gradlew_cmd(worktree), "-p", str(worktree), "--no-daemon", ":patches:build"],
        cwd=worktree, env=jdk17_env(), capture_output=True, text=True, encoding="utf-8", errors="replace",
    )
    log_file.parent.mkdir(parents=True, exist_ok=True)
    output = proc.stdout + proc.stderr
    log_file.write_text(output, encoding="utf-8")
    tail = "\n".join(output.splitlines()[-40:])
    built = worktree / "patches" / "build" / "libs" / PATCHES_JAR.name
    ok = proc.returncode == 0 and built.is_file()
    if ok:
        jar_out.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(built, jar_out)
    return ok, time.monotonic() - started, tail


def _fresh_server_dir(run_dir: Path, mods: list[tuple[Path, str]], cases_doc: dict) -> None:
    if run_dir.exists():
        shutil.rmtree(run_dir)
    (run_dir / "mods").mkdir(parents=True)
    for jar, name in mods:
        shutil.copyfile(jar, run_dir / "mods" / name)
    (run_dir / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    properties = {"online-mode": "false", "server-port": "0", "level-name": "world", "max-tick-time": "-1",
                  "enable-status": "false", "sync-chunk-writes": "true", **cases_doc["server"]}
    (run_dir / "server.properties").write_text(
        "".join(f"{key}={value}\n" for key, value in properties.items()), encoding="utf-8")
    config = {"format": 1, "outDir": TRACE_SUBDIR, "scenarios": cases_doc["scenarios"]}
    (run_dir / CASE_FILE).write_text(json.dumps(config), encoding="utf-8")


def _plain_file(path: Path) -> bool:
    """A file the game wrote itself. Links are refused: the submission could point them at host files."""
    return path.is_file() and not path.is_symlink() and not path.parent.is_symlink()


def _isolated(cmd: list[str], run_dir: Path, name: str,
              mask_dirs: list[str] | None = None) -> list[str]:
    """Wraps the submission's game in a container: no network, none of the runner's environment, and only
    the server directory is writable. Without this, submitted code could reach the runner's token, caches
    and later job steps, and so the machine that produces the Forge answers."""
    java_home = str(find_jdk17())
    extra_ro_volumes: list[str] = []
    seen_mounts: set[str] = {str(ROOT), str(run_dir), java_home}
    for arg in cmd:
        if arg.startswith("-javaagent:") and "=" in arg:
            spec_part = arg.split("=", 1)[1]
            if spec_part.startswith("branchSpec="):
                spec_part = spec_part[len("branchSpec="):]
            spec_path = Path(spec_part)
            if spec_path.is_file():
                s = str(spec_path.resolve())
                if s not in seen_mounts:
                    seen_mounts.add(s)
                    extra_ro_volumes += ["--volume", f"{s}:{s}:ro"]
    # mask_dirs are replaced by a fresh empty tmpfs per container: judge metadata stays invisible and
    # nothing written there can survive the container (the tmpfs is writable so nested bind mounts such
    # as run_dir can have their mountpoints created inside it).
    masked_volumes: list[str] = []
    for dest in mask_dirs or []:
        masked_volumes += ["--tmpfs", dest]
    return [
        "docker", "run", "--rm", "--init", "--network", "none", "--hostname", "localhost", "--name", name,
        "--user", f"{os.getuid()}:{os.getgid()}", "--env", f"HOME={run_dir}",
        "--volume", f"{java_home}:{java_home}:ro", "--volume", f"{ROOT}:{ROOT}:ro",
        *extra_ro_volumes,
        *masked_volumes,
        "--volume", f"{run_dir}:{run_dir}", "--workdir", str(run_dir), "ubuntu:24.04", *cmd,
    ]


REVERT_CACHE_WRITABLE = {
    "daemon", "daemon-client", "fast-runs", "fast-runs-client",
    "fast-restart-fallback", "fast-restart-fallback-client", "clean-classes",
}


def prepare_revert_cache_shadow(shadow_dir: Path) -> list[tuple[str, str]]:
    """Creates a writable shadow of ROOT/verifier/.cache for the revert suite container.

    Read-only cache entries (forge-server, downloads, ...) are bind-mounted from the host;
    writable run directories stay fresh inside the shadow. Returns (host, container) mounts.
    """
    if shadow_dir.exists():
        shutil.rmtree(shadow_dir)
    shadow_dir.mkdir(parents=True)
    cache = ROOT / "verifier" / ".cache"
    container_cache = str(cache)
    mounts: list[tuple[str, str]] = []
    if cache.is_dir():
        for entry in sorted(cache.iterdir()):
            if entry.name in REVERT_CACHE_WRITABLE or entry.is_symlink():
                continue
            mounts.append((str(entry), f"{container_cache}/{entry.name}"))
    return mounts


def isolated_revert_suite(cmd: list[str], container: str, shadow_dir: Path,
                          ro_mounts: list[tuple[str, str]],
                          mask_dirs: list[str] | None = None) -> list[str]:
    """Wraps the whole fast-catalog verifier in a container.

    That process spawns the resident daemon and the restart-mode Forge servers, i.e. every
    process that executes submission scenario code during revert execution (Task 35 rework #4).
    No network, none of the runner's environment, ROOT read-only, and only the cache shadow
    is writable; the Forge installation, gradle source caches and the JDK come in read-only.
    """
    java_home = str(find_jdk17())
    gradle_home = os.environ.get("GRADLE_USER_HOME") or str(Path.home() / ".gradle")
    cache = str(ROOT / "verifier" / ".cache")
    mounts = [
        "--volume", f"{java_home}:{java_home}:ro",
        "--volume", f"{gradle_home}:{gradle_home}:ro",
        "--volume", f"{ROOT}:{ROOT}:ro",
        "--volume", f"{shadow_dir}:{cache}",
    ]
    for host, cont in ro_mounts:
        mounts += ["--volume", f"{host}:{cont}:ro"]
    for dest in mask_dirs or []:
        mounts += ["--tmpfs", dest]
    return [
        "docker", "run", "--rm", "--init", "--network", "none", "--hostname", "localhost",
        "--name", container, "--user", f"{os.getuid()}:{os.getgid()}",
        "--env", f"HOME={cache}", "--env", f"JAVA_HOME={java_home}",
        "--env", f"GRADLE_USER_HOME={gradle_home}", "--env", "CI=true",
        *mounts, "--workdir", cache, "ubuntu:24.04", *cmd,
    ]


def _run(side: str, cmd: list[str], run_dir: Path, trace_dir: Path, names: list[str], timeout_s: int) -> dict:
    trace_dir.mkdir(parents=True, exist_ok=True)
    launched = time.time() * 1000.0
    code, timed_out, wall_ms, _ = run_proc(f"judge-{side}", cmd, run_dir, trace_dir / "server.log", timeout_s)
    exited = time.time() * 1000.0

    produced = run_dir / TRACE_SUBDIR
    for name in names:
        source = produced / f"{name}.jsonl"
        if _plain_file(source):
            shutil.copyfile(source, trace_dir / source.name)
    cov_source = produced / f"coverage-{side}.json"
    if _plain_file(cov_source):
        shutil.copyfile(cov_source, trace_dir / cov_source.name)

    timings = {"totalMs": wall_ms}
    harness_timings = produced / "timings.json"
    if _plain_file(harness_timings):
        recorded = json.loads(harness_timings.read_text(encoding="utf-8"))
        timings.update(
            startupMs=round(recorded["startEpochMs"] - launched),
            executionMs=round(recorded["endEpochMs"] - recorded["startEpochMs"]),
            shutdownMs=round(exited - recorded["endEpochMs"]),
            scenariosMs=recorded["scenariosMs"],
        )
    error_file = produced / "harness-error.txt"
    harness_error = error_file.read_text(encoding="utf-8")[:500] if _plain_file(error_file) else None
    return {"exitCode": code, "timedOut": timed_out, "reachedHarness": _plain_file(harness_timings),
            "harnessError": harness_error, "timings": timings, "log": str(trace_dir / "server.log")}


def run_actual(run_dir: Path, patches_jar: Path, cases_doc: dict, trace_dir: Path,
               extra_jvm_args: list[str], isolate: str) -> dict:
    """Fabric + Artynis with the submission's patches jar. Runs before real Forge exists."""
    mods = [(FABRIC_API_JAR, FABRIC_API_JAR.name), (KERNEL_JAR, KERNEL_JAR.name), (patches_jar, PATCHES_JAR.name),
            (TESTMOD_JAR, TESTMOD_JAR.name), (HARNESS_JAR, HARNESS_JAR.name)]
    _fresh_server_dir(run_dir, mods, cases_doc)
    classpath, _ = get_fabric_classpath("server")
    cmd = [
        java17_exe(), "-Xmx2G", *jvm_thread_limit_args(default_max_threads()),
        f"-Dartynis.cache.dir={CACHE}",
        # Everything the kernel generates goes into the server directory, so the cache can stay read-only.
        f"-Dartynis.remapped.dir={run_dir / 'remapped'}",
        f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
        f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
        *extra_jvm_args,
        "-cp", os.pathsep.join(classpath),
        "net.fabricmc.loader.impl.launch.knot.KnotServer", "nogui",
    ]
    names = [s["name"] for s in cases_doc["scenarios"]]
    if isolate == "docker":
        container = f"artynis-judge-{os.getpid()}"
        try:
            return _run("actual", _isolated(cmd, run_dir, container), run_dir, trace_dir, names, timeout_s=300)
        finally:
            # A timeout kills only the docker client; the container has to be removed explicitly.
            subprocess.run(["docker", "rm", "--force", container], capture_output=True, check=False)
    return _run("actual", cmd, run_dir, trace_dir, names, timeout_s=300)


def run_forge(run_dir: Path, cases_doc: dict, trace_dir: Path, extra_jvm_args: list[str],
              isolate: str = "none") -> dict:
    """Real Forge 47.4.32 executing the same cases. No submission code is involved."""
    mods = [(TESTMOD_JAR, TESTMOD_JAR.name), (HARNESS_JAR, HARNESS_JAR.name)]
    _fresh_server_dir(run_dir, mods, cases_doc)
    create_dir_link(run_dir / "libraries", CACHE / "forge-server" / "libraries")
    args_file = "win_args.txt" if is_windows() else "unix_args.txt"
    cmd = [
        java17_exe(), "-Xmx2G", *jvm_thread_limit_args(default_max_threads()), *extra_jvm_args,
        f"@libraries/net/minecraftforge/forge/{FORGE_FULL}/{args_file}", "nogui",
    ]
    names = [s["name"] for s in cases_doc["scenarios"]]
    if isolate == "docker":
        container = f"artynis-judge-forge-{os.getpid()}"
        try:
            return _run("forge", _isolated(cmd, run_dir, container), run_dir, trace_dir, names, timeout_s=240)
        finally:
            subprocess.run(["docker", "rm", "--force", container], capture_output=True, check=False)
    return _run("forge", cmd, run_dir, trace_dir, names, timeout_s=240)


def _fresh_fixed_server_dir(run_dir: Path, mods: list[tuple[Path, str]]) -> None:
    if run_dir.exists():
        shutil.rmtree(run_dir)
    (run_dir / "mods").mkdir(parents=True)
    for jar, name in mods:
        shutil.copyfile(jar, run_dir / "mods" / name)
    (run_dir / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    properties = {
        "online-mode": "false",
        "server-port": "0",
        "level-name": "world",
        "level-type": "minecraft\\:flat",
        "level-seed": str(FIXED_SEED),
        "difficulty": "peaceful",
        "spawn-protection": "0",
        "max-tick-time": "-1",
        "enable-status": "false",
        "sync-chunk-writes": "true",
    }
    (run_dir / "server.properties").write_text(
        "".join(f"{key}={value}\n" for key, value in properties.items()), encoding="utf-8")


def _fixed_props(out_dir: Path, side: str, phase: str, scenarios: list[str]) -> list[str]:
    return [
        f"-Drotcennoc.verifier.out={out_dir}",
        f"-Drotcennoc.verifier.side={side}",
        f"-Drotcennoc.verifier.seed={FIXED_SEED}",
        f"-Drotcennoc.verifier.phase={phase}",
        f"-Drotcennoc.verifier.scenarios={','.join(scenarios)}",
    ]


def _run_fixed_proc(tag: str, cmd: list[str], run_dir: Path, log_path: Path, timeout_s: int, isolate: str,
                    mask_dirs: list[str] | None = None) -> tuple[int, bool, int]:
    if isolate == "docker":
        container = f"artynis-judge-{tag}-{os.getpid()}"
        try:
            code, timed_out, wall_ms, _ = run_proc(
                tag, _isolated(cmd, run_dir, container, mask_dirs), run_dir, log_path, timeout_s)
            return code, timed_out, wall_ms
        finally:
            subprocess.run(["docker", "rm", "--force", container], capture_output=True, check=False)
    code, timed_out, wall_ms, _ = run_proc(tag, cmd, run_dir, log_path, timeout_s)
    return code, timed_out, wall_ms


def run_fixed_actual(run_dir: Path, patches_jar: Path, scenarios: list[str], trace_dir: Path, isolate: str,
                    mask_dirs: list[str] | None = None) -> dict:
    """Runs the question's fixed verifier scenarios on Fabric + Artynis (inside docker in CI)."""
    mods = [(FABRIC_API_JAR, FABRIC_API_JAR.name), (KERNEL_JAR, KERNEL_JAR.name), (patches_jar, PATCHES_JAR.name),
            (TESTMOD_JAR, TESTMOD_JAR.name), (HARNESS_JAR, HARNESS_JAR.name)]
    _fresh_fixed_server_dir(run_dir, mods)
    trace_dir.mkdir(parents=True, exist_ok=True)
    produced = run_dir / TRACE_SUBDIR
    classpath, _ = get_fabric_classpath("server")

    def build_cmd(phase: str, scens: list[str]) -> list[str]:
        return [
            java17_exe(), "-Xmx2G", *jvm_thread_limit_args(default_max_threads()),
            f"-Dartynis.cache.dir={CACHE}",
            f"-Dartynis.remapped.dir={run_dir / 'remapped'}",
            f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
            f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
            *_fixed_props(produced, "actual-server", phase, scens),
            "-cp", os.pathsep.join(classpath),
            "net.fabricmc.loader.impl.launch.knot.KnotServer", "nogui",
        ]

    code, timed_out, wall_ms = _run_fixed_proc("fixed-actual", build_cmd("main", scenarios),
                                               run_dir, trace_dir / "server.log", 240, isolate, mask_dirs)
    if (code == 0 and not timed_out and SAVE_RELOAD_SCENARIO in scenarios
            and _plain_file(produced / f"{SAVE_RELOAD_SCENARIO}.phase1.stage")
            and not _plain_file(produced / f"{SAVE_RELOAD_SCENARIO}.jsonl")):
        rc2, to2, ms2 = _run_fixed_proc("fixed-actual-reload", build_cmd("reload", [SAVE_RELOAD_SCENARIO]),
                                        run_dir, trace_dir / "server-reload.log", 240, isolate, mask_dirs)
        code = rc2 if rc2 != 0 else code
        timed_out = timed_out or to2
        wall_ms += ms2

    for name in scenarios:
        source = produced / f"{name}.jsonl"
        if _plain_file(source):
            shutil.copyfile(source, trace_dir / source.name)

    return {"exitCode": code, "timedOut": timed_out, "scenarios": scenarios,
            "timings": {"totalMs": wall_ms}, "log": str(trace_dir / "server.log")}


def _fresh_fabric_parity_dir(run_dir: Path, mods: list[tuple[Path, str]]) -> None:
    if run_dir.exists():
        shutil.rmtree(run_dir)
    (run_dir / "mods").mkdir(parents=True)
    for jar, name in mods:
        shutil.copyfile(jar, run_dir / "mods" / name)
    (run_dir / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    (run_dir / "server.properties").write_text(
        "\n".join([
            "online-mode=false",
            "server-port=0",
            "level-name=world",
            "level-type=minecraft\\:normal",
            "level-seed=20261228",
            "difficulty=peaceful",
            "spawn-protection=0",
            "max-tick-time=-1",
            "enable-status=false",
            "view-distance=4",
            "simulation-distance=4",
        ]) + "\n",
        encoding="utf-8",
    )


def run_fabric_actual(run_dir: Path, patches_jar: Path, groups: list[str], out_dir: Path,
                      extra_jvm_args: list[str], isolate: str) -> dict:
    """Runs FabricConflictsTestMod on Fabric + Artynis (inside docker in CI)."""
    mods = [(FABRIC_API_JAR, FABRIC_API_JAR.name), (KERNEL_JAR, KERNEL_JAR.name),
            (patches_jar, PATCHES_JAR.name), (FABRIC_CONFLICTS_JAR, FABRIC_CONFLICTS_JAR.name)]
    _fresh_fabric_parity_dir(run_dir, mods)
    out_dir.mkdir(parents=True, exist_ok=True)
    produced_file = run_dir / TRACE_SUBDIR / "fabric-parity.json"
    produced_file.parent.mkdir(parents=True, exist_ok=True)
    classpath, _ = get_fabric_classpath("server")
    cmd = [
        java17_exe(), "-Xmx2G", *jvm_thread_limit_args(default_max_threads()),
        f"-Dartynis.conflicts.out={produced_file}",
        f"-Dartynis.conflicts.groups={','.join(groups)}",
        "-Dartynis.conflicts.halt=true",
        f"-Dartynis.cache.dir={CACHE}",
        f"-Dartynis.remapped.dir={run_dir / 'remapped'}",
        f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
        f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
        *extra_jvm_args,
        "-cp", os.pathsep.join(classpath),
        "net.fabricmc.loader.impl.launch.knot.KnotServer", "nogui",
    ]
    code, timed_out, wall_ms = _run_fixed_proc("fabric-actual", cmd, run_dir, out_dir / "server.log", 240, isolate)
    if _plain_file(produced_file):
        shutil.copyfile(produced_file, out_dir / "fabric-parity.json")
    cov_source = run_dir / TRACE_SUBDIR / "coverage-fabric-actual.json"
    if _plain_file(cov_source):
        shutil.copyfile(cov_source, out_dir / "coverage-fabric-actual.json")
    return {"exitCode": code, "timedOut": timed_out, "groups": groups,
            "timings": {"totalMs": wall_ms}, "log": str(out_dir / "server.log")}


def run_fabric_pure(run_dir: Path, groups: list[str], out_dir: Path, isolate: str = "none") -> dict:
    """Runs FabricConflictsTestMod on Pure Fabric (ground truth for D31)."""
    mods = [(FABRIC_API_JAR, FABRIC_API_JAR.name), (FABRIC_CONFLICTS_JAR, FABRIC_CONFLICTS_JAR.name)]
    _fresh_fabric_parity_dir(run_dir, mods)
    out_dir.mkdir(parents=True, exist_ok=True)
    produced_file = run_dir / TRACE_SUBDIR / "fabric-parity.json"
    produced_file.parent.mkdir(parents=True, exist_ok=True)
    classpath, _ = get_fabric_classpath("server")
    cmd = [
        java17_exe(), "-Xmx2G", *jvm_thread_limit_args(default_max_threads()),
        f"-Dartynis.conflicts.out={produced_file}",
        f"-Dartynis.conflicts.groups={','.join(groups)}",
        "-Dartynis.conflicts.halt=true",
        "-cp", os.pathsep.join(classpath),
        "net.fabricmc.loader.impl.launch.knot.KnotServer", "nogui",
    ]
    code, timed_out, wall_ms = _run_fixed_proc("fabric-pure", cmd, run_dir, out_dir / "server.log", 240, isolate)
    if _plain_file(produced_file):
        shutil.copyfile(produced_file, out_dir / "fabric-parity.json")
    return {"exitCode": code, "timedOut": timed_out, "groups": groups,
            "timings": {"totalMs": wall_ms}, "log": str(out_dir / "server.log")}


def run_fixed_forge(run_dir: Path, scenarios: list[str], trace_dir: Path, isolate: str = "none") -> dict:
    """Runs the question's fixed verifier scenarios on real Forge 47.4.32."""
    mods = [(TESTMOD_JAR, TESTMOD_JAR.name), (HARNESS_JAR, HARNESS_JAR.name)]
    _fresh_fixed_server_dir(run_dir, mods)
    create_dir_link(run_dir / "libraries", CACHE / "forge-server" / "libraries")
    trace_dir.mkdir(parents=True, exist_ok=True)
    produced = run_dir / TRACE_SUBDIR
    args_file = "win_args.txt" if is_windows() else "unix_args.txt"

    def build_cmd(phase: str, scens: list[str]) -> list[str]:
        return [
            java17_exe(), "-Xmx2G", *jvm_thread_limit_args(default_max_threads()),
            *_fixed_props(produced, "forge-server", phase, scens),
            f"@libraries/net/minecraftforge/forge/{FORGE_FULL}/{args_file}", "nogui",
        ]

    code, timed_out, wall_ms = _run_fixed_proc("fixed-forge", build_cmd("main", scenarios),
                                               run_dir, trace_dir / "server.log", 240, isolate)
    if (code == 0 and not timed_out and SAVE_RELOAD_SCENARIO in scenarios
            and _plain_file(produced / f"{SAVE_RELOAD_SCENARIO}.phase1.stage")
            and not _plain_file(produced / f"{SAVE_RELOAD_SCENARIO}.jsonl")):
        rc2, to2, ms2 = _run_fixed_proc("fixed-forge-reload", build_cmd("reload", [SAVE_RELOAD_SCENARIO]),
                                        run_dir, trace_dir / "server-reload.log", 240, isolate)
        code = rc2 if rc2 != 0 else code
        timed_out = timed_out or to2
        wall_ms += ms2

    for name in scenarios:
        source = produced / f"{name}.jsonl"
        if _plain_file(source):
            shutil.copyfile(source, trace_dir / source.name)

    return {"exitCode": code, "timedOut": timed_out, "scenarios": scenarios,
            "timings": {"totalMs": wall_ms}, "log": str(trace_dir / "server.log")}
