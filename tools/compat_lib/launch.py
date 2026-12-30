"""Game processes of the compat judge: the mod's own loader, and Fabric + Artynis.

Every process runs one script through the runner mod. Submission code only ever runs in "ours" processes,
isolated the same way the question judge isolates submissions.
"""

from __future__ import annotations

import json
import os
import shutil
from pathlib import Path

from dump_real_forge_classes import FORGE_FULL, create_dir_link
from env_utils import default_max_threads, is_windows, java17_exe, jvm_thread_limit_args
from judge_lib.launch import (SAVE_RELOAD_SCENARIO, TRACE_SUBDIR, _fixed_props, _fresh_fixed_server_dir,
                              _plain_file, _run_fixed_proc)
from verify_fabric_api import get_fabric_classpath
from verify_task07_c1_c2_c4 import FABRIC_API_JAR, HARNESS_JAR, KERNEL_JAR, PATCHES_JAR, TESTMOD_JAR

from compat_lib.common import CACHE, ROOT, write_json

RUN_FILE = "artynis-compat-run.json"
TRACE_FILE = "artynis-compat-trace.json"
ARTIFACTS = {"trace.json": TRACE_FILE, "compat-report.json": "compat-report.json",
             "adapt-report.json": "adapt-report.json", "compat-probe.json": "compat-probe.json",
             "premixin.zip": "premixin.zip"}


def _server_dir(run_dir: Path, mods: list[Path], run_doc: dict) -> None:
    if run_dir.exists():
        shutil.rmtree(run_dir)
    (run_dir / "mods").mkdir(parents=True)
    for index, jar in enumerate(mods):
        shutil.copyfile(jar, run_dir / "mods" / f"{index:02d}-{jar.name}")
    (run_dir / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    properties = {"online-mode": "false", "server-port": "0", "level-name": "world",
                  "level-type": "minecraft\\:flat", "level-seed": str(run_doc["levelSeed"]), "difficulty": "easy",
                  "gamemode": "survival", "spawn-protection": "0", "max-tick-time": "-1", "enable-status": "false",
                  "sync-chunk-writes": "false", "view-distance": "6", "simulation-distance": "6"}
    (run_dir / "server.properties").write_text("".join(f"{k}={v}\n" for k, v in properties.items()),
                                               encoding="utf-8")
    (run_dir / RUN_FILE).write_text(json.dumps(run_doc), encoding="utf-8")


def _ours_args(run_dir: Path, dump: bool) -> list[str]:
    args = [
        f"-Dartynis.cache.dir={CACHE}",
        f"-Dartynis.remapped.dir={run_dir / 'remapped'}",
        f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
        f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
        f"-Dartynis.compat.reportOut={run_dir / 'compat-report.json'}",
        f"-Dartynis.adapt.reportOut={run_dir / 'adapt-report.json'}",
    ]
    if dump:
        args += [f"-Dartynis.dump.premixin.out={run_dir / 'premixin.zip'}", "-Dartynis.dump.premixin.exit=true"]
    return args


def run_game(*, side: str, loader: str, run_dir: Path, out: Path, mods: list[Path], run_doc: dict, isolate: str,
             dump: bool = False, extra_jvm_args: list[str] | None = None) -> dict:
    """side "pure" is the mods' own loader, "ours" is Fabric + Artynis. Artifacts are copied into out."""
    base = ["-Xmx2G", *jvm_thread_limit_args(default_max_threads()), *(extra_jvm_args or [])]
    if side == "ours":
        mods = [FABRIC_API_JAR, KERNEL_JAR, PATCHES_JAR, *mods]
    elif loader == "fabric":
        mods = [FABRIC_API_JAR, *mods]
    _server_dir(run_dir, mods, run_doc)
    if side == "pure" and loader == "forge":
        create_dir_link(run_dir / "libraries", CACHE / "forge-server" / "libraries")
        args_file = "win_args.txt" if is_windows() else "unix_args.txt"
        cmd = [java17_exe(), *base, f"@libraries/net/minecraftforge/forge/{FORGE_FULL}/{args_file}", "nogui"]
    else:
        classpath, _ = get_fabric_classpath("server")
        extra = _ours_args(run_dir, dump) if side == "ours" else []
        cmd = [java17_exe(), *base, *extra, "-cp", os.pathsep.join(classpath),
               "net.fabricmc.loader.impl.launch.knot.KnotServer", "nogui"]
    out.mkdir(parents=True, exist_ok=True)
    code, timed_out, wall_ms = _run_fixed_proc(f"compat-{out.name}"[:60], cmd, run_dir, out / "server.log", 300,
                                               isolate)
    for name, produced in ARTIFACTS.items():
        if _plain_file(run_dir / produced):
            shutil.copyfile(run_dir / produced, out / name)
    if dump:
        jars = sorted(run_dir.glob(".fabric/remappedJars/*/server-intermediary.jar"))
        if jars and _plain_file(jars[0]):
            shutil.copyfile(jars[0], out / "vanilla.jar")
    result = {"side": side, "loader": loader, "exit": code, "timedOut": timed_out, "ms": wall_ms,
              "runDir": str(run_dir)}
    write_json(out / "result.json", result)
    return result


def run_fixed_ours(run_dir: Path, extra_mods: list[Path], scenarios: list[str], out: Path, isolate: str) -> dict:
    """The verifier's server scenarios on Fabric + Artynis with extra mods installed."""
    mods = [FABRIC_API_JAR, KERNEL_JAR, PATCHES_JAR, TESTMOD_JAR, HARNESS_JAR]
    _fresh_fixed_server_dir(run_dir, [(jar, jar.name) for jar in mods]
                            + [(jar, f"x{index:02d}-{jar.name}") for index, jar in enumerate(extra_mods)])
    out.mkdir(parents=True, exist_ok=True)
    produced = run_dir / TRACE_SUBDIR
    classpath, _ = get_fabric_classpath("server")

    def command(phase: str, wanted: list[str]) -> list[str]:
        return [java17_exe(), "-Xmx2G", *jvm_thread_limit_args(default_max_threads()), *_ours_args(run_dir, False),
                *_fixed_props(produced, "actual-server", phase, wanted), "-cp", os.pathsep.join(classpath),
                "net.fabricmc.loader.impl.launch.knot.KnotServer", "nogui"]

    code, timed_out, wall_ms = _run_fixed_proc("compat-fixed", command("main", scenarios), run_dir,
                                               out / "server.log", 300, isolate)
    if (code == 0 and not timed_out and SAVE_RELOAD_SCENARIO in scenarios
            and _plain_file(produced / f"{SAVE_RELOAD_SCENARIO}.phase1.stage")
            and not _plain_file(produced / f"{SAVE_RELOAD_SCENARIO}.jsonl")):
        code2, timed_out2, ms2 = _run_fixed_proc("compat-fixed-reload", command("reload", [SAVE_RELOAD_SCENARIO]),
                                                 run_dir, out / "server-reload.log", 300, isolate)
        code, timed_out, wall_ms = code2 or code, timed_out or timed_out2, wall_ms + ms2
    for name in scenarios:
        source = produced / f"{name}.jsonl"
        if _plain_file(source):
            shutil.copyfile(source, out / source.name)
    result = {"exit": code, "timedOut": timed_out, "ms": wall_ms}
    write_json(out / "result.json", result)
    return result
