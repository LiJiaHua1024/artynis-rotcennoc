"""Task 05 Criterion 3 verifier:
Runs headless dedicated server AND Xvfb+Mesa client through:
  - Phase 1: enter newly created world, run 1,200 ticks, save cleanly, exit 0
  - Phase 2: restart on the same world directory, re-enter saved world (verifying gameTime >= 1,200),
             run 100 ticks, save cleanly, exit 0

Executes BOTH Vanilla Fabric 0.20.1 + Fabric API 0.92.13 (baseline) AND Fabric + Forge 47.4.32
(Artynis kernel + patches) using the exact same WorldRunDriverMod, then normalizes and diffs
all WARN and ERROR/FATAL log entries between baseline and Fabric+Forge.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import threading
import time
import zipfile
from collections import Counter
from pathlib import Path

from env_utils import (
    default_low_priority,
    default_max_threads,
    java17_exe,
    javac17_exe,
    jvm_thread_limit_args,
    run_subprocess,
)
from mapping_lookup import OfficialMappingTable
from verify_bytecode import build_fabric_client_classpath
from verify_fabric_api import get_fabric_classpath

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT_ANALYSIS = CACHE / "analysis"
OUT_PROBE = CACHE / "probe"
OUT_LOGS = CACHE / "logs" / "worldrun"
BUILD_DIR = CACHE / "tools-build" / "worldrun-driver"

FABRIC_API_JAR = CACHE / "downloads" / "fabric-api-0.92.13+1.20.1.jar"
KERNEL_JAR = ROOT / "kernel" / "build" / "libs" / "artynis-rotcennoc-kernel-0.1.0.jar"
PATCHES_JAR = ROOT / "patches" / "build" / "libs" / "artynis-rotcennoc-patches-0.1.0.jar"

WORLD_NAME = "artynis_test_world"

LOG_HEADER_RE = re.compile(r"^\[(\d{2}:\d{2}:\d{2})\] \[([^/\]]+)/(INFO|WARN|ERROR|FATAL)\]: (.*)$")
EXCEPTION_LINE_RE = re.compile(r"^(?:Caused by: )?[a-zA-Z0-9_$.]+(?:Exception|Error|Throwable)(?:: .*)?$")

# Normalized patterns for variable runtime tokens (applied identically to baseline & Fabric+Forge)
UUID_RE = re.compile(r"\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\b")
HEX32_RE = re.compile(r"\b[0-9a-fA-F]{32}\b")
WORKER_RE = re.compile(r"\b(Worker-Main|IO-Worker|ForkJoinPool\.commonPool-worker|modloading-worker|Netty Epoll Server IO #|Netty Server IO #|Netty Local Client IO #|Netty Local Server IO #)-?\d+")
OVERLOAD_RE = re.compile(r"Running \d+ms or \d+ ticks behind")
DURATION_RE = re.compile(r"\b\d+(?:\.\d+)?\s*(?:ms|s)\b")
MEM_HEX_RE = re.compile(r"@[0-9a-fA-F]{4,12}\b")
PORT_RE = re.compile(r":\d{4,5}\b")

# Phase 1 only: expected Forge NightConfig first-run config creation WARNs (identical to real Forge 47.4.32).
# Zero extra WARNs are permitted in Phase 2 (restart on existing world/config directory).
EXPECTED_PHASE1_WARN_PATTERNS: list[tuple[str, re.Pattern[str]]] = [
    (
        "forge_first_run_config_file",
        re.compile(
            r"^\[(?:main|Server thread|modloading-worker-N|Render thread)/WARN\]: "
            r"Configuration file (?:<RUN_DIR>|\.)/(?:config/(?:fml|forge-client)\.toml|"
            r"(?:saves/)?artynis_test_world/serverconfig/forge-server\.toml) is not correct\. Correcting$"
        ),
    ),
    (
        "forge_first_run_config_key",
        re.compile(
            r"^\[(?:Server thread|modloading-worker-N|Render thread)/WARN\]: "
            r"Incorrect key (?:client|server)(?:\.[A-Za-z0-9_]+)? was corrected from null to its default, .+\.$"
        ),
    ),
]


def classify_extra_warn(phase: int, normalized: str) -> str | None:
    if phase != 1:
        return None
    for cat, pat in EXPECTED_PHASE1_WARN_PATTERNS:
        if pat.match(normalized):
            return cat
    return None


def build_driver_jar() -> Path:
    BUILD_DIR.mkdir(parents=True, exist_ok=True)
    classes_dir = BUILD_DIR / "classes"
    if classes_dir.exists():
        shutil.rmtree(classes_dir)
    classes_dir.mkdir(parents=True, exist_ok=True)

    cp_entries, _meta = get_fabric_classpath("client")
    javac = javac17_exe()
    run_subprocess(
        [
            javac, "-encoding", "UTF-8",
            "-cp", os.pathsep.join(cp_entries),
            "-d", str(classes_dir),
            str(ROOT / "tools" / "java" / "WorldRunDriverMod.java"),
        ],
        check=True,
    )

    tbl = OfficialMappingTable()
    props = {
        "cls.Minecraft": tbl.class_name("net.minecraft.client.Minecraft", "inter"),
        "cls.TitleScreen": tbl.class_name("net.minecraft.client.gui.screens.TitleScreen", "inter"),
        "cls.Screen": tbl.class_name("net.minecraft.client.gui.screens.Screen", "inter"),
        "cls.GenericDirtMessageScreen": tbl.class_name("net.minecraft.client.gui.screens.GenericDirtMessageScreen", "inter"),
        "cls.WorldOpenFlows": tbl.class_name("net.minecraft.client.gui.screens.worldselection.WorldOpenFlows", "inter"),
        "cls.LevelSettings": tbl.class_name("net.minecraft.world.level.LevelSettings", "inter"),
        "cls.WorldOptions": tbl.class_name("net.minecraft.world.level.levelgen.WorldOptions", "inter"),
        "cls.WorldPresets": tbl.class_name("net.minecraft.world.level.levelgen.presets.WorldPresets", "inter"),
        "cls.WorldDataConfiguration": tbl.class_name("net.minecraft.world.level.WorldDataConfiguration", "inter"),
        "cls.GameType": tbl.class_name("net.minecraft.world.level.GameType", "inter"),
        "cls.Difficulty": tbl.class_name("net.minecraft.world.Difficulty", "inter"),
        "cls.GameRules": tbl.class_name("net.minecraft.world.level.GameRules", "inter"),
        "cls.ClientLevel": tbl.class_name("net.minecraft.client.multiplayer.ClientLevel", "inter"),
        "cls.Component": tbl.class_name("net.minecraft.network.chat.Component", "inter"),
        "cls.RegistryAccess": tbl.class_name("net.minecraft.core.RegistryAccess", "inter"),
        "cls.MinecraftServer": tbl.class_name("net.minecraft.server.MinecraftServer", "inter"),
        "cls.Level": tbl.class_name("net.minecraft.world.level.Level", "inter"),
        "m.MinecraftServer.isDedicatedServer": tbl.method_name("net.minecraft.server.MinecraftServer", "isDedicatedServer", "inter", param_count=0),
        "m.MinecraftServer.saveEverything": tbl.method_name("net.minecraft.server.MinecraftServer", "saveEverything", "inter", param_count=3),
        "m.MinecraftServer.halt": tbl.method_name("net.minecraft.server.MinecraftServer", "halt", "inter", param_count=1),
        "m.MinecraftServer.overworld": tbl.method_name("net.minecraft.server.MinecraftServer", "overworld", "inter", param_count=0),
        "m.MinecraftServer.getServerDirectory": tbl.method_name("net.minecraft.server.MinecraftServer", "getServerDirectory", "inter", param_count=0),
        "m.Level.getGameTime": tbl.method_name("net.minecraft.world.level.Level", "getGameTime", "inter", param_count=0),
        "m.Minecraft.getOverlay": tbl.method_name("net.minecraft.client.Minecraft", "getOverlay", "inter", param_count=0),
        "m.Minecraft.createWorldOpenFlows": tbl.method_name("net.minecraft.client.Minecraft", "createWorldOpenFlows", "inter", param_count=0),
        "m.Minecraft.clearLevelScreen": tbl.method_name(
            "net.minecraft.client.Minecraft", "clearLevel", "inter",
            moj_desc="(Lnet/minecraft/client/gui/screens/Screen;)V",
        ),
        "m.Minecraft.setScreen": tbl.method_name("net.minecraft.client.Minecraft", "setScreen", "inter", param_count=1),
        "m.Minecraft.stop": tbl.method_name("net.minecraft.client.Minecraft", "stop", "inter", param_count=0),
        "m.Minecraft.isPaused": tbl.method_name("net.minecraft.client.Minecraft", "isPaused", "inter", param_count=0),
        "f.Minecraft.screen": tbl.field_name("net.minecraft.client.Minecraft", "screen", "inter"),
        "f.Minecraft.level": tbl.field_name("net.minecraft.client.Minecraft", "level", "inter"),
        "f.Minecraft.player": tbl.field_name("net.minecraft.client.Minecraft", "player", "inter"),
        "f.Minecraft.gameDirectory": tbl.field_name("net.minecraft.client.Minecraft", "gameDirectory", "inter"),
        "m.WorldOpenFlows.createFreshLevel": tbl.method_name("net.minecraft.client.gui.screens.worldselection.WorldOpenFlows", "createFreshLevel", "inter", param_count=4),
        "m.WorldOpenFlows.loadLevel": tbl.method_name("net.minecraft.client.gui.screens.worldselection.WorldOpenFlows", "loadLevel", "inter", param_count=2),
        "m.WorldPresets.createNormalWorldDimensions": tbl.method_name("net.minecraft.world.level.levelgen.presets.WorldPresets", "createNormalWorldDimensions", "inter", param_count=1),
        "f.WorldDataConfiguration.DEFAULT": tbl.field_name("net.minecraft.world.level.WorldDataConfiguration", "DEFAULT", "inter"),
        "f.GameType.SURVIVAL": tbl.field_name("net.minecraft.world.level.GameType", "SURVIVAL", "inter"),
        "f.Difficulty.PEACEFUL": tbl.field_name("net.minecraft.world.Difficulty", "PEACEFUL", "inter"),
        "m.ClientLevel.disconnect": tbl.method_name("net.minecraft.world.level.Level", "disconnect", "inter", param_count=0),
        "m.Component.literal": tbl.method_name("net.minecraft.network.chat.Component", "literal", "inter", param_count=1),
    }
    props_text = "\n".join(f"{k}={v}" for k, v in sorted(props.items())) + "\n"

    fmj = {
        "schemaVersion": 1,
        "id": "artynis_worldrun_driver",
        "version": "0.1.0",
        "name": "Artynis World Run Driver",
        "environment": "*",
        "entrypoints": {
            "main": ["io.github.lijiahua1024.rotcennoc.worldrun.WorldRunDriverMod"],
            "client": ["io.github.lijiahua1024.rotcennoc.worldrun.WorldRunDriverMod"],
        },
        "depends": {
            "fabricloader": ">=0.14.0",
            "fabric-api": "*",
        },
    }

    driver_jar = BUILD_DIR / "artynis-worldrun-driver.jar"
    with zipfile.ZipFile(driver_jar, "w") as zf:
        zf.writestr("fabric.mod.json", json.dumps(fmj, indent=2))
        zf.writestr("worldrun_mappings.properties", props_text)
        for cls in sorted(classes_dir.rglob("*.class")):
            zf.write(cls, cls.relative_to(classes_dir).as_posix())
    return driver_jar


def stage_mods(run_dir: Path, driver_jar: Path, with_forge: bool) -> None:
    mods_dir = run_dir / "mods"
    mods_dir.mkdir(parents=True, exist_ok=True)
    for f in mods_dir.glob("*.jar"):
        f.unlink()
    shutil.copy2(FABRIC_API_JAR, mods_dir / FABRIC_API_JAR.name)
    shutil.copy2(driver_jar, mods_dir / driver_jar.name)
    if with_forge:
        shutil.copy2(KERNEL_JAR, mods_dir / KERNEL_JAR.name)
        shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)


def normalize_message(text: str, run_dir: Path) -> str:
    s = text.replace("\\", "/")
    rd = str(run_dir.resolve()).replace("\\", "/")
    root_s = str(ROOT.resolve()).replace("\\", "/")
    s = s.replace(rd, "<RUN_DIR>")
    s = s.replace(root_s, "<ROOT>")
    s = OVERLOAD_RE.sub("Running <N>ms or <N> ticks behind", s)
    s = UUID_RE.sub("<UUID>", s)
    s = HEX32_RE.sub("<HEX32>", s)
    s = WORKER_RE.sub(r"\1-N", s)
    s = DURATION_RE.sub("<DUR>", s)
    s = MEM_HEX_RE.sub("@<HEX>", s)
    s = PORT_RE.sub(":<PORT>", s)
    return s.strip()


def extract_warn_error_records(lines: list[str], run_dir: Path) -> tuple[list[dict], list[dict]]:
    warns: list[dict] = []
    errors: list[dict] = []
    i = 0
    n = len(lines)
    while i < n:
        line = lines[i]
        m = LOG_HEADER_RE.match(line)
        if m:
            thread, level, msg = m.group(2), m.group(3), m.group(4)
            if level in ("WARN", "ERROR", "FATAL"):
                exc_summary = ""
                j = i + 1
                while j < n and not LOG_HEADER_RE.match(lines[j]):
                    cand = lines[j].strip()
                    if not exc_summary and EXCEPTION_LINE_RE.match(cand):
                        exc_summary = cand
                    j += 1
                norm_thread = WORKER_RE.sub(r"\1-N", thread)
                norm_msg = normalize_message(msg, run_dir)
                if exc_summary:
                    norm_msg = f"{norm_msg} | {normalize_message(exc_summary, run_dir)}"
                rec = {
                    "level": level,
                    "thread": norm_thread,
                    "normalized": f"[{norm_thread}/{level}]: {norm_msg}",
                    "raw": line + (f" | {exc_summary}" if exc_summary else ""),
                }
                if level == "WARN":
                    warns.append(rec)
                else:
                    errors.append(rec)
                i = j
                continue
        else:
            # Also catch raw log4j / stderr WARN or ERROR lines without [HH:MM:SS] prefix
            if " ERROR " in line or " FATAL " in line:
                norm = normalize_message(line, run_dir)
                errors.append({"level": "ERROR", "thread": "raw", "normalized": norm, "raw": line})
            elif " WARN " in line:
                norm = normalize_message(line, run_dir)
                warns.append({"level": "WARN", "thread": "raw", "normalized": norm, "raw": line})
        i += 1
    return warns, errors


def run_phase(
    *,
    variant: str,  # "vanilla_fabric" | "fabric_forge"
    side: str,  # "server" | "client"
    phase: int,  # 1 (create, 1200 ticks) | 2 (reenter, 100 ticks)
    ticks: int,
    min_initial_game_time: int,
    run_dir: Path,
    driver_jar: Path,
    max_threads: int,
    timeout_s: int,
) -> dict:
    with_forge = variant == "fabric_forge"
    mode = "create" if phase == 1 else "reenter"
    if phase == 1:
        if run_dir.exists():
            shutil.rmtree(run_dir)
        run_dir.mkdir(parents=True, exist_ok=True)
    stage_mods(run_dir, driver_jar, with_forge=with_forge)

    driver_out = OUT_ANALYSIS / f"worldrun_driver_{variant}_{side}_p{phase}.json"
    if driver_out.exists():
        driver_out.unlink()

    if side == "server":
        (run_dir / "eula.txt").write_text("eula=true\n", encoding="utf-8")
        if phase == 1:
            (run_dir / "server.properties").write_text(
                "\n".join([
                    "online-mode=false",
                    "server-port=0",
                    f"level-name={WORLD_NAME}",
                    "level-seed=123456789",
                    "difficulty=peaceful",
                    "gamemode=survival",
                    "spawn-protection=0",
                    "max-tick-time=120000",
                    "enable-status=false",
                    "view-distance=4",
                    "simulation-distance=4",
                    "motd=ArtynisWorldRun",
                ]) + "\n",
                encoding="utf-8",
            )
        cp_entries, _meta = get_fabric_classpath("server")
        cmd = [
            java17_exe(),
            "-Xmx2G",
            *jvm_thread_limit_args(max_threads),
            f"-Dartynis.worldrun.mode={mode}",
            f"-Dartynis.worldrun.ticks={ticks}",
            f"-Dartynis.worldrun.worldName={WORLD_NAME}",
            f"-Dartynis.worldrun.minInitialGameTime={min_initial_game_time}",
            f"-Dartynis.worldrun.out={driver_out}",
        ]
        if with_forge:
            cmd.extend([
                f"-Dartynis.cache.dir={CACHE}",
                f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
                f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
            ])
        cmd.extend([
            "-cp", os.pathsep.join(cp_entries),
            "net.fabricmc.loader.impl.launch.knot.KnotServer",
            "nogui",
        ])
    else:
        if phase == 1:
            (run_dir / "options.txt").write_text(
                "\n".join([
                    "narrator:0",
                    "tutorialStep:none",
                    "soundCategory_master:0.0",
                    "renderDistance:2",
                    "simulationDistance:5",
                    "maxFps:10",
                    "graphicsMode:0",
                    "particles:2",
                    "renderClouds:\"false\"",
                    "pauseOnLostFocus:false",
                    "onboardAccessibility:false",
                    "skipMultiplayerWarning:true",
                ]) + "\n",
                encoding="utf-8",
            )
        display = os.environ.get("DISPLAY", "")
        use_headless = not bool(display)
        cp_entries, main_class, meta = build_fabric_client_classpath()
        cmd = [
            java17_exe(),
            "-Xmx3G",
            *jvm_thread_limit_args(max_threads),
            f"-Djava.awt.headless={'true' if use_headless else 'false'}",
            f"-Djava.library.path={meta['natives_dir']}",
            "-DFabricMcEmu= net.minecraft.client.main.Main ",
            f"-Dartynis.worldrun.mode={mode}",
            f"-Dartynis.worldrun.ticks={ticks}",
            f"-Dartynis.worldrun.worldName={WORLD_NAME}",
            f"-Dartynis.worldrun.minInitialGameTime={min_initial_game_time}",
            f"-Dartynis.worldrun.out={driver_out}",
        ]
        if with_forge:
            cmd.extend([
                f"-Dartynis.cache.dir={CACHE}",
                f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
                f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
            ])
        cmd.extend([
            "-cp", os.pathsep.join(cp_entries),
            main_class,
            "--username", "ArtynisWorldRun",
            "--version", "fabric-loader-0.20.1-1.20.1",
            "--gameDir", str(run_dir),
            "--assetsDir", meta["assets_dir"],
            "--assetIndex", meta["asset_index"],
            "--uuid", "00000000000030009000000000000001",
            "--accessToken", "0",
            "--userType", "legacy",
            "--versionType", "release",
            "--width", "640",
            "--height", "360",
        ])

    OUT_LOGS.mkdir(parents=True, exist_ok=True)
    log_file = OUT_LOGS / f"{variant}_{side}_p{phase}.log"
    lines: list[str] = []
    t0 = time.monotonic()

    proc = subprocess.Popen(
        cmd,
        cwd=run_dir,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        encoding="utf-8",
        errors="replace",
        bufsize=1,
    )

    def reader() -> None:
        assert proc.stdout is not None
        with log_file.open("w", encoding="utf-8", errors="replace") as lf:
            for raw in proc.stdout:
                lf.write(raw)
                lf.flush()
                lines.append(raw.rstrip("\r\n"))

    th = threading.Thread(target=reader, daemon=True)
    th.start()
    timed_out = False
    try:
        proc.wait(timeout=timeout_s)
    except subprocess.TimeoutExpired:
        timed_out = True
        proc.kill()
        proc.wait(timeout=15)
    th.join(timeout=10)
    elapsed_ms = int((time.monotonic() - t0) * 1000)

    driver = json.loads(driver_out.read_text(encoding="utf-8")) if driver_out.exists() else None
    warns, errors = extract_warn_error_records(lines, run_dir)
    passed = (
        not timed_out
        and proc.returncode == 0
        and driver is not None
        and bool(driver.get("passed"))
    )

    print(
        f"[worldrun] {variant:14s} {side:6s} p{phase} ({mode:7s}, {ticks:4d}t) "
        f"passed={passed} exit={proc.returncode} timeout={timed_out} elapsed={elapsed_ms}ms "
        f"warns={len(warns)} errors={len(errors)} "
        f"gameTime={driver.get('initial_game_time') if driver else None}->{driver.get('final_game_time') if driver else None}",
        flush=True,
    )
    if not passed:
        print(f"  driver={driver}", flush=True)
        print(f"  --- LOG TAIL ({log_file.name}, last 80 lines) ---", flush=True)
        for ln in lines[-80:]:
            print("    " + ln, flush=True)

    return {
        "variant": variant,
        "side": side,
        "phase": phase,
        "mode": mode,
        "target_ticks": ticks,
        "passed": passed,
        "exit_code": proc.returncode,
        "timed_out": timed_out,
        "elapsed_ms": elapsed_ms,
        "driver": driver,
        "warn_count": len(warns),
        "error_count": len(errors),
        "warns": warns,
        "errors": errors,
        "log_file": str(log_file),
    }


def diff_records(base_recs: list[dict], ff_recs: list[dict]) -> list[dict]:
    base_norm_set = {r["normalized"] for r in base_recs}
    ff_counts: Counter[str] = Counter(r["normalized"] for r in ff_recs)
    ff_sample: dict[str, str] = {}
    for r in ff_recs:
        ff_sample.setdefault(r["normalized"], r["raw"])
    extras = []
    for norm in sorted(ff_counts):
        if norm not in base_norm_set:
            extras.append({
                "normalized": norm,
                "count": ff_counts[norm],
                "sample_raw": ff_sample[norm],
            })
    return extras


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--side", choices=("server", "client", "both"), default="both")
    parser.add_argument("--phase1-ticks", type=int, default=1200)
    parser.add_argument("--phase2-ticks", type=int, default=100)
    parser.add_argument("--timeout", type=int, default=360)
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--strict-warns", action="store_true", default=False,
                        help="Fail if any extra WARN appears beyond Vanilla Fabric baseline.")
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    args = parser.parse_args()

    if not KERNEL_JAR.exists() or not PATCHES_JAR.exists():
        raise FileNotFoundError(f"Missing built jars: {KERNEL_JAR} / {PATCHES_JAR}")

    driver_jar = build_driver_jar()
    sides = ("server", "client") if args.side == "both" else (args.side,)
    results: dict[str, dict] = {}
    all_runs_passed = True
    total_extra_errors = 0
    total_extra_warns = 0
    total_unclassified_warns = 0

    for side in sides:
        side_res: dict[str, dict] = {}
        for variant in ("vanilla_fabric", "fabric_forge"):
            run_dir = CACHE / f"worldrun-{variant}-{side}"
            p1 = run_phase(
                variant=variant,
                side=side,
                phase=1,
                ticks=args.phase1_ticks,
                min_initial_game_time=0,
                run_dir=run_dir,
                driver_jar=driver_jar,
                max_threads=args.max_threads,
                timeout_s=args.timeout,
            )
            p2 = None
            if p1["passed"]:
                p2 = run_phase(
                    variant=variant,
                    side=side,
                    phase=2,
                    ticks=args.phase2_ticks,
                    min_initial_game_time=args.phase1_ticks,
                    run_dir=run_dir,
                    driver_jar=driver_jar,
                    max_threads=args.max_threads,
                    timeout_s=args.timeout,
                )
            else:
                all_runs_passed = False
            if p2 is None or not p2["passed"]:
                all_runs_passed = False
            side_res[variant] = {"phase1": p1, "phase2": p2}

        diffs = {}
        for phase_num, p_key in ((1, "phase1"), (2, "phase2")):
            b = side_res["vanilla_fabric"][p_key]
            f = side_res["fabric_forge"][p_key]
            if b is not None and f is not None:
                ew = diff_records(b["warns"], f["warns"])
                ee = diff_records(b["errors"], f["errors"])
                unclassified_w = []
                for item in ew:
                    cat = classify_extra_warn(phase_num, item["normalized"])
                    item["classification"] = cat
                    if cat is None:
                        unclassified_w.append(item)
                total_extra_warns += sum(x["count"] for x in ew)
                total_unclassified_warns += sum(x["count"] for x in unclassified_w)
                total_extra_errors += sum(x["count"] for x in ee)
                diffs[p_key] = {
                    "baseline_warns": b["warn_count"],
                    "fabric_forge_warns": f["warn_count"],
                    "extra_warn_unique": len(ew),
                    "extra_warn_total": sum(x["count"] for x in ew),
                    "unclassified_warn_unique": len(unclassified_w),
                    "unclassified_warn_total": sum(x["count"] for x in unclassified_w),
                    "extra_warns": ew,
                    "baseline_errors": b["error_count"],
                    "fabric_forge_errors": f["error_count"],
                    "extra_error_unique": len(ee),
                    "extra_error_total": sum(x["count"] for x in ee),
                    "extra_errors": ee,
                }
            else:
                diffs[p_key] = None
        results[side] = {"runs": side_res, "diffs": diffs}

    passed = (
        all_runs_passed
        and total_extra_errors == 0
        and total_unclassified_warns == 0
        and (not args.strict_warns or total_extra_warns == 0)
    )
    report = {
        "passed": passed,
        "all_runs_passed": all_runs_passed,
        "phase1_ticks": args.phase1_ticks,
        "phase2_ticks": args.phase2_ticks,
        "total_extra_warn_lines": total_extra_warns,
        "total_unclassified_warn_lines": total_unclassified_warns,
        "total_extra_error_lines": total_extra_errors,
        "sides": results,
    }
    OUT_ANALYSIS.mkdir(parents=True, exist_ok=True)
    OUT_PROBE.mkdir(parents=True, exist_ok=True)
    out_json = OUT_ANALYSIS / (f"worldrun_report_{args.side}.json" if args.side != "both" else "worldrun_report.json")
    out_txt = OUT_PROBE / (f"worldrun_report_{args.side}.txt" if args.side != "both" else "worldrun_report.txt")
    out_json.write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")

    lines = [
        "=== CRITERION 3 WORLD RUN + RESTART + WARN/ERROR DIFF REPORT ===",
        f"passed={passed} all_runs_passed={all_runs_passed} "
        f"extra_warn_lines={total_extra_warns} unclassified_warn_lines={total_unclassified_warns} "
        f"extra_error_lines={total_extra_errors}",
    ]
    for side, sdata in results.items():
        lines.append(f"\n[{side.upper()}]")
        for variant in ("vanilla_fabric", "fabric_forge"):
            for p_key in ("phase1", "phase2"):
                r = sdata["runs"][variant][p_key]
                if r is None:
                    lines.append(f"  {variant:14s} {p_key}: SKIPPED")
                else:
                    d = r["driver"] or {}
                    lines.append(
                        f"  {variant:14s} {p_key}: passed={r['passed']} exit={r['exit_code']} "
                        f"ticks={d.get('server_ticks_counted')}/{r['target_ticks']} "
                        f"gameTime={d.get('initial_game_time')}->{d.get('final_game_time')} "
                        f"clientTicks={d.get('client_ticks_in_world')} levelDat={d.get('level_dat_bytes')}B "
                        f"warns={r['warn_count']} errors={r['error_count']} elapsed={r['elapsed_ms']}ms"
                    )
        for p_key in ("phase1", "phase2"):
            df = sdata["diffs"][p_key]
            if df is None:
                continue
            lines.append(
                f"  DIFF {p_key}: warns base={df['baseline_warns']} ff={df['fabric_forge_warns']} "
                f"EXTRA={df['extra_warn_total']} ({df['extra_warn_unique']} unique, "
                f"unclassified={df['unclassified_warn_total']}) | "
                f"errors base={df['baseline_errors']} ff={df['fabric_forge_errors']} "
                f"EXTRA={df['extra_error_total']} ({df['extra_error_unique']} unique)"
            )
            for item in df["extra_errors"]:
                lines.append(f"    [EXTRA ERROR x{item['count']}] {item['normalized']}")
            for item in df["extra_warns"]:
                cat = item.get("classification") or "UNCLASSIFIED"
                lines.append(f"    [EXTRA WARN/{cat} x{item['count']}] {item['normalized']}")

    text_out = "\n".join(lines) + "\n"
    out_txt.write_text(text_out, encoding="utf-8")
    print("\n" + text_out)

    if not passed:
        sys.exit(1)
    print(f"[PASS] Criterion 3 verified ({args.side}).")


if __name__ == "__main__":
    main()
