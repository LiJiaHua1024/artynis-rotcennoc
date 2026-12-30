"""Task 07 Criteria 1, 2, and 4 verifier.

  - Criterion 1: Unmodified testmods (rotcennoc-testmod) + verifier harness (rotcennoc-verifier-harness)
                 load and enter the world on Fabric+Artynis (both dedicated server and client),
                 with clientSideOnly skipped on server, dual Fabric+Forge jar skipped, and mod remap
                 cache hit verified on second run.
  - Criterion 2: New test mod (rotcennoc-modloading-test) containing 3 Mixins (vanilla unpatched method,
                 Forge-patched method, another mod's class), an Access Transformer, a JS coremod,
                 an embedded Jar-in-Jar, SRG-name reflection, and full lifecycle probes produces
                 identical records on Real Forge 47.4.32 and Fabric+Artynis (server + client).
  - Criterion 4: Error parity with Real Forge 47.4.32 on missing dependency, version mismatch,
                 @Mod constructor exception, and non-existent Mixin target (plus Requirement 3 check
                 distinguishing CONFLICT_METHOD vs OTHER Mixin failure categories).
"""

from __future__ import annotations

import argparse
import json
import os
import shutil
import subprocess
import sys
import threading
import time
from pathlib import Path

from dump_real_forge_classes import FORGE_FULL, FORGE_VERSION, MC_VERSION, create_dir_link
from env_utils import (
    default_low_priority,
    default_max_threads,
    gradlew_cmd,
    is_windows,
    java17_exe,
    jdk17_env,
    jvm_thread_limit_args,
    run_subprocess,
)
from verify_bytecode import build_fabric_client_classpath
from verify_fabric_api import get_fabric_classpath
from verify_world_run import build_driver_jar

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT_ANALYSIS = CACHE / "analysis"
OUT_LOGS = CACHE / "logs" / "task07"

FABRIC_API_JAR = CACHE / "downloads" / "fabric-api-0.92.13+1.20.1.jar"
KERNEL_JAR = ROOT / "kernel" / "build" / "libs" / "artynis-rotcennoc-kernel-0.1.0.jar"
PATCHES_JAR = ROOT / "patches" / "build" / "libs" / "artynis-rotcennoc-patches-0.1.0.jar"

TESTMOD_JAR = ROOT / "testmods" / "build" / "libs" / "rotcennoc-testmod-0.1.0.jar"
HARNESS_JAR = ROOT / "verifier" / "harness" / "build" / "libs" / "rotcennoc-verifier-harness-0.1.0.jar"
MODLOAD_LIBS = ROOT / "testmods" / "modloading-test" / "build" / "libs"
MODLOAD_TEST_JAR = MODLOAD_LIBS / "rotcennoc-modloading-test-0.1.0.jar"
ERR_MISSING_DEP_JAR = MODLOAD_LIBS / "err-missing-dep-0.1.0.jar"
ERR_VERSION_MISMATCH_JAR = MODLOAD_LIBS / "err-version-mismatch-0.1.0.jar"
ERR_CTOR_THROW_JAR = MODLOAD_LIBS / "err-ctor-throw-0.1.0.jar"
ERR_MISSING_MIXIN_JAR = MODLOAD_LIBS / "err-missing-mixin-0.1.0.jar"
ERR_CONFLICT_MIXIN_JAR = MODLOAD_LIBS / "err-conflict-mixin-0.1.0.jar"
CLIENT_ONLY_JAR = MODLOAD_LIBS / "test-client-only-0.1.0.jar"
DUAL_LOADER_JAR = MODLOAD_LIBS / "test-dual-loader-0.1.0.jar"


def ensure_testmods_built(low_priority: bool) -> None:
    env = jdk17_env()
    tw = gradlew_cmd(ROOT / "testmods")
    rw = gradlew_cmd(ROOT)
    # 1. Build :verifier:jar so verifier/harness can compile against Trace*.class
    run_subprocess([*rw, "--no-daemon", ":verifier:jar"], cwd=ROOT, env=env, check=True, low_priority=low_priority)
    # 2. Build testmods (rotcennoc-testmod)
    run_subprocess([*tw, "--no-daemon", "build"], cwd=ROOT / "testmods", env=env, check=True, low_priority=low_priority)
    # 3. Build verifier/harness (rotcennoc-verifier-harness)
    run_subprocess(
        [*tw, "-p", str(ROOT / "verifier" / "harness"), "--no-daemon", "build"],
        cwd=ROOT / "verifier" / "harness", env=env, check=True, low_priority=low_priority,
    )
    # 4. Build testmods/modloading-test (Criterion 2 + Criterion 4 jars)
    run_subprocess(
        [*tw, "-p", str(ROOT / "testmods" / "modloading-test"), "--no-daemon", "assemble"],
        cwd=ROOT / "testmods" / "modloading-test", env=env, check=True, low_priority=low_priority,
    )
    for jar in (
        TESTMOD_JAR, HARNESS_JAR, MODLOAD_TEST_JAR,
        ERR_MISSING_DEP_JAR, ERR_VERSION_MISMATCH_JAR, ERR_CTOR_THROW_JAR,
        ERR_MISSING_MIXIN_JAR, ERR_CONFLICT_MIXIN_JAR, CLIENT_ONLY_JAR, DUAL_LOADER_JAR,
    ):
        if not jar.is_file():
            raise FileNotFoundError(f"Expected built test mod jar missing: {jar}")


def write_server_files(run_dir: Path, world_name: str = "world") -> None:
    (run_dir / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    (run_dir / "server.properties").write_text(
        "\n".join([
            "online-mode=false",
            "server-port=0",
            f"level-name={world_name}",
            "level-type=minecraft\\:flat",
            "level-seed=20261226",
            "difficulty=peaceful",
            "spawn-protection=0",
            "max-tick-time=-1",
            "enable-status=false",
            "view-distance=4",
            "simulation-distance=4",
            "sync-chunk-writes=true",
        ]) + "\n",
        encoding="utf-8",
    )


def write_client_options(run_dir: Path, sound_master: float = 0.0) -> None:
    (run_dir / "options.txt").write_text(
        "\n".join([
            "narrator:0",
            "tutorialStep:none",
            f"soundCategory_master:{sound_master}",
            "renderDistance:2",
            "simulationDistance:5",
            "maxFps:15",
            "graphicsMode:0",
            "particles:2",
            "renderClouds:\"false\"",
            "mipmapLevels:0",
            "pauseOnLostFocus:false",
            "onboardAccessibility:false",
            "skipMultiplayerWarning:true",
        ]) + "\n",
        encoding="utf-8",
    )


def run_proc(
    tag: str,
    cmd: list[str],
    cwd: Path,
    log_file: Path,
    timeout_s: int,
    stop_on_done: bool = False,
) -> tuple[int, bool, int, list[str]]:
    log_file.parent.mkdir(parents=True, exist_ok=True)
    lines: list[str] = []
    stop_sent = threading.Event()
    t0 = time.monotonic()

    proc = subprocess.Popen(
        cmd,
        cwd=cwd,
        stdin=subprocess.PIPE if stop_on_done else subprocess.DEVNULL,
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
                line = raw.rstrip("\r\n")
                lines.append(line)
                if stop_on_done and not stop_sent.is_set() and "Done (" in line and 'For help, type "help"' in line:
                    stop_sent.set()
                    if proc.stdin is not None:
                        try:
                            proc.stdin.write("stop\n")
                            proc.stdin.flush()
                            proc.stdin.close()
                        except OSError:
                            pass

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
    print(f"[task07] {tag:34s} exit={proc.returncode} timeout={timed_out} elapsed={elapsed_ms}ms", flush=True)
    return proc.returncode, timed_out, elapsed_ms, lines


def launch_fabric_server(
    tag: str,
    run_dir: Path,
    forge_mod_jars: list[Path],
    extra_jvm_args: list[str],
    extra_fabric_jars: list[Path] | None = None,
    remapped_dir: Path | None = None,
    max_threads: int = 0,
    timeout_s: int = 180,
    stop_on_done: bool = False,
    clean_dir: bool = True,
) -> tuple[int, bool, int, list[str], Path]:
    if clean_dir and run_dir.exists():
        shutil.rmtree(run_dir)
    run_dir.mkdir(parents=True, exist_ok=True)
    mods_dir = run_dir / "mods"
    mods_dir.mkdir(exist_ok=True)
    for f in mods_dir.glob("*.jar"):
        f.unlink()
    shutil.copy2(FABRIC_API_JAR, mods_dir / FABRIC_API_JAR.name)
    shutil.copy2(KERNEL_JAR, mods_dir / KERNEL_JAR.name)
    shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)
    for fj in (extra_fabric_jars or []):
        shutil.copy2(fj, mods_dir / fj.name)
    for mj in forge_mod_jars:
        shutil.copy2(mj, mods_dir / mj.name)
    write_server_files(run_dir)

    cp_entries, _ = get_fabric_classpath("server")
    cmd = [
        java17_exe(),
        "-Xmx2G",
        *jvm_thread_limit_args(max_threads),
        f"-Dartynis.cache.dir={CACHE}",
        f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
        f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
        *([] if remapped_dir is None else [f"-Dartynis.remapped.dir={remapped_dir}"]),
        *extra_jvm_args,
        "-cp", os.pathsep.join(cp_entries),
        "net.fabricmc.loader.impl.launch.knot.KnotServer",
        "nogui",
    ]
    log_file = OUT_LOGS / f"{tag}.log"
    rc, to, ms, lines = run_proc(tag, cmd, run_dir, log_file, timeout_s, stop_on_done=stop_on_done)
    return rc, to, ms, lines, log_file


def launch_fabric_client(
    tag: str,
    run_dir: Path,
    forge_mod_jars: list[Path],
    extra_jvm_args: list[str],
    extra_fabric_jars: list[Path] | None = None,
    remapped_dir: Path | None = None,
    max_threads: int = 0,
    timeout_s: int = 240,
    clean_dir: bool = True,
    sound_master: float = 0.0,
) -> tuple[int, bool, int, list[str], Path]:
    if clean_dir and run_dir.exists():
        shutil.rmtree(run_dir)
    run_dir.mkdir(parents=True, exist_ok=True)
    mods_dir = run_dir / "mods"
    mods_dir.mkdir(exist_ok=True)
    for f in mods_dir.glob("*.jar"):
        f.unlink()
    shutil.copy2(FABRIC_API_JAR, mods_dir / FABRIC_API_JAR.name)
    shutil.copy2(KERNEL_JAR, mods_dir / KERNEL_JAR.name)
    shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)
    for fj in (extra_fabric_jars or []):
        shutil.copy2(fj, mods_dir / fj.name)
    for mj in forge_mod_jars:
        shutil.copy2(mj, mods_dir / mj.name)
    write_client_options(run_dir, sound_master)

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
        f"-Dartynis.cache.dir={CACHE}",
        f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
        f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
        *([] if remapped_dir is None else [f"-Dartynis.remapped.dir={remapped_dir}"]),
        *extra_jvm_args,
        "-cp", os.pathsep.join(cp_entries),
        main_class,
        "--username", "ArtynisT07",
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
    ]
    log_file = OUT_LOGS / f"{tag}.log"
    rc, to, ms, lines = run_proc(tag, cmd, run_dir, log_file, timeout_s, stop_on_done=False)
    return rc, to, ms, lines, log_file


def launch_real_forge_server(
    tag: str,
    run_dir: Path,
    forge_mod_jars: list[Path],
    extra_jvm_args: list[str],
    max_threads: int = 0,
    timeout_s: int = 180,
    stop_on_done: bool = False,
) -> tuple[int, bool, int, list[str], Path]:
    if run_dir.exists():
        shutil.rmtree(run_dir)
    run_dir.mkdir(parents=True, exist_ok=True)
    mods_dir = run_dir / "mods"
    mods_dir.mkdir(exist_ok=True)
    for mj in forge_mod_jars:
        shutil.copy2(mj, mods_dir / mj.name)
    write_server_files(run_dir)
    create_dir_link(run_dir / "libraries", CACHE / "forge-server" / "libraries")

    args_file = "win_args.txt" if is_windows() else "unix_args.txt"
    cmd = [
        java17_exe(),
        "-Xmx2G",
        *jvm_thread_limit_args(max_threads),
        *extra_jvm_args,
        f"@libraries/net/minecraftforge/forge/{FORGE_FULL}/{args_file}",
        "nogui",
    ]
    log_file = OUT_LOGS / f"{tag}.log"
    rc, to, ms, lines = run_proc(tag, cmd, run_dir, log_file, timeout_s, stop_on_done=stop_on_done)
    return rc, to, ms, lines, log_file


def launch_real_forge_client(
    tag: str,
    run_dir: Path,
    forge_mod_jars: list[Path],
    extra_jvm_args: list[str],
    max_threads: int = 0,
    timeout_s: int = 240,
) -> tuple[int, bool, int, list[str], Path]:
    if run_dir.exists():
        shutil.rmtree(run_dir)
    run_dir.mkdir(parents=True, exist_ok=True)
    mods_dir = run_dir / "mods"
    mods_dir.mkdir(exist_ok=True)
    for mj in forge_mod_jars:
        shutil.copy2(mj, mods_dir / mj.name)
    cfg_dir = run_dir / "config"
    cfg_dir.mkdir(exist_ok=True)
    (cfg_dir / "fml.toml").write_text("earlyWindowControl = false\n", encoding="utf-8")
    write_client_options(run_dir)

    meta = json.loads((CACHE / "client_launch_meta.json").read_text(encoding="utf-8"))
    fver_json = (
        CACHE / "forge-client" / "versions" / f"{MC_VERSION}-forge-{FORGE_VERSION}"
        / f"{MC_VERSION}-forge-{FORGE_VERSION}.json"
    )
    fmeta = json.loads(fver_json.read_text(encoding="utf-8"))
    libs_dir = CACHE / "forge-client" / "libraries"

    cp_entries: list[str] = []
    seen: set[str] = set()
    for lib in fmeta.get("libraries", []):
        art = lib.get("downloads", {}).get("artifact")
        if art and art.get("path"):
            p = str((libs_dir / art["path"]).resolve())
            if Path(p).exists() and p not in seen:
                seen.add(p)
                cp_entries.append(p)
    for p in meta["mc_libs"]:
        rp = str(Path(p).resolve())
        if Path(rp).exists() and rp not in seen:
            seen.add(rp)
            cp_entries.append(rp)

    subs = {
        "${library_directory}": str(libs_dir.resolve()),
        "${classpath_separator}": os.pathsep,
        "${version_name}": f"{MC_VERSION}-forge-{FORGE_VERSION}",
        "${natives_directory}": meta["natives_dir"],
        "${classpath}": os.pathsep.join(cp_entries),
    }
    jvm_args: list[str] = []
    for item in fmeta.get("arguments", {}).get("jvm", []):
        if isinstance(item, str):
            val = item
            for k, v in subs.items():
                val = val.replace(k, v)
            jvm_args.append(val)
    game_args = [item for item in fmeta.get("arguments", {}).get("game", []) if isinstance(item, str)]

    display = os.environ.get("DISPLAY", "")
    use_headless = not bool(display)
    cmd = [
        java17_exe(),
        "-Xmx3G",
        *jvm_thread_limit_args(max_threads),
        f"-Djava.awt.headless={'true' if use_headless else 'false'}",
        f"-Djava.library.path={meta['natives_dir']}",
        *extra_jvm_args,
        *jvm_args,
        "-cp", os.pathsep.join(cp_entries),
        fmeta["mainClass"],
        *game_args,
        "--username", "ArtynisT07",
        "--version", f"{MC_VERSION}-forge-{FORGE_VERSION}",
        "--gameDir", str(run_dir),
        "--assetsDir", meta["assets_dir"],
        "--assetIndex", meta["asset_index"],
        "--uuid", "00000000000030009000000000000001",
        "--accessToken", "0",
        "--userType", "legacy",
        "--versionType", "release",
        "--width", "640",
        "--height", "360",
    ]
    log_file = OUT_LOGS / f"{tag}.log"
    rc, to, ms, lines = run_proc(tag, cmd, run_dir, log_file, timeout_s, stop_on_done=False)
    return rc, to, ms, lines, log_file


def run_criterion_1(max_threads: int) -> dict:
    print("\n================ CRITERION 1: Unmodified testmod + verifier harness (Server + Client) ================", flush=True)
    driver_jar = build_driver_jar()
    shared_remap_cache = CACHE / "task07-c1-remapped"
    if shared_remap_cache.exists():
        shutil.rmtree(shared_remap_cache)

    c1_mods = [TESTMOD_JAR, HARNESS_JAR, CLIENT_ONLY_JAR, DUAL_LOADER_JAR]
    srv_driver_out = OUT_ANALYSIS / "t07_c1_server_driver.json"
    if srv_driver_out.exists():
        srv_driver_out.unlink()

    # 1a. Dedicated server: enter world, run 40 ticks, save & exit (also verifies clientSideOnly & dual-loader skip)
    rc_s1, to_s1, ms_s1, lines_s1, log_s1 = launch_fabric_server(
        "c1_server_cold",
        CACHE / "task07-c1-server",
        c1_mods,
        extra_jvm_args=[
            "-Dartynis.worldrun.mode=create",
            "-Dartynis.worldrun.ticks=40",
            "-Dartynis.worldrun.worldName=world",
            "-Dartynis.worldrun.minInitialGameTime=0",
            f"-Dartynis.worldrun.out={srv_driver_out}",
        ],
        extra_fabric_jars=[driver_jar],
        remapped_dir=shared_remap_cache,
        max_threads=max_threads,
        timeout_s=240,
    )
    srv_driver = json.loads(srv_driver_out.read_text(encoding="utf-8")) if srv_driver_out.exists() else None
    text_s1 = "\n".join(lines_s1)
    s1_loaded_mods_ok = (
        "rotcennoc_testmod" in text_s1
        and "rotcennoc_verifier" in text_s1
        and "Skipping client-side-only Forge mod test-client-only-0.1.0.jar" in text_s1
        and "Skipping dual Fabric+Forge jar test-dual-loader-0.1.0.jar" in text_s1
    )
    s1_ok = (not to_s1) and rc_s1 == 0 and bool(srv_driver and srv_driver.get("passed")) and s1_loaded_mods_ok

    # 1b. Dedicated server warm restart: verifies content-hash mod remap cache hit (no re-remapping)
    rc_s2, to_s2, ms_s2, lines_s2, log_s2 = launch_fabric_server(
        "c1_server_warm_cache",
        CACHE / "task07-c1-server-warm",
        c1_mods,
        extra_jvm_args=[],
        remapped_dir=shared_remap_cache,
        max_threads=max_threads,
        timeout_s=180,
        stop_on_done=True,
    )
    text_s2 = "\n".join(lines_s2)
    cache_hit_ok = (not to_s2) and rc_s2 == 0 and ("Remapped mod jar rotcennoc-testmod" not in text_s2)

    # 1c. Client: load testmod + harness + clientOnlyMod + dualLoaderMod and enter world
    cli_driver_out = OUT_ANALYSIS / "t07_c1_client_driver.json"
    if cli_driver_out.exists():
        cli_driver_out.unlink()
    rc_c, to_c, ms_c, lines_c, log_c = launch_fabric_client(
        "c1_client",
        CACHE / "task07-c1-client",
        c1_mods,
        extra_jvm_args=[
            "-Dartynis.worldrun.mode=create",
            "-Dartynis.worldrun.ticks=40",
            "-Dartynis.worldrun.worldName=c1_client_world",
            "-Dartynis.worldrun.minInitialGameTime=0",
            f"-Dartynis.worldrun.out={cli_driver_out}",
        ],
        extra_fabric_jars=[driver_jar],
        remapped_dir=shared_remap_cache,
        max_threads=max_threads,
        timeout_s=300,
    )
    cli_driver = json.loads(cli_driver_out.read_text(encoding="utf-8")) if cli_driver_out.exists() else None
    text_c = "\n".join(lines_c)
    c_loaded_mods_ok = (
        "rotcennoc_testmod" in text_c
        and "rotcennoc_verifier" in text_c
        and "artynis_client_only_test" in text_c
        and "Skipping dual Fabric+Forge jar test-dual-loader-0.1.0.jar" in text_c
    )
    c_ok = (not to_c) and rc_c == 0 and bool(cli_driver and cli_driver.get("passed")) and c_loaded_mods_ok

    passed = s1_ok and cache_hit_ok and c_ok
    if not passed:
        for name, ok, lines in [("server_cold", s1_ok, lines_s1), ("server_warm", cache_hit_ok, lines_s2), ("client", c_ok, lines_c)]:
            if not ok:
                print(f"  [FAIL] C1 {name} tail:", flush=True)
                for ln in lines[-60:]:
                    print("    " + ln, flush=True)

    return {
        "passed": passed,
        "server_cold": {"passed": s1_ok, "exit": rc_s1, "elapsed_ms": ms_s1, "mods_ok": s1_loaded_mods_ok, "driver": srv_driver, "log": str(log_s1)},
        "server_warm_cache_hit": {"passed": cache_hit_ok, "exit": rc_s2, "elapsed_ms": ms_s2, "log": str(log_s2)},
        "client": {"passed": c_ok, "exit": rc_c, "elapsed_ms": ms_c, "mods_ok": c_loaded_mods_ok, "driver": cli_driver, "log": str(log_c)},
    }


def validate_c2_probe_values(side: str, data: dict) -> list[str]:
    errs: list[str] = []
    common = data.get("common") or {}
    if not (common.get("modList") or {}).get("rotcennoc_modloading_test"):
        errs.append("modList.rotcennoc_modloading_test != true")
    if not (common.get("lifecycle") or {}).get("configLoadedEventFired"):
        errs.append("lifecycle.configLoadedEventFired != true")
    if (common.get("lifecycle") or {}).get("configMultiplier") != 42:
        errs.append("lifecycle.configMultiplier != 42")
    if not (common.get("registries") or {}).get("blockRegistered"):
        errs.append("registries.blockRegistered != true")
    if not (common.get("capability") or {}).get("capabilityRegistered"):
        errs.append("capability.capabilityRegistered != true")
    if not (common.get("network") or {}).get("channelRegistered"):
        errs.append("network.channelRegistered != true")
    if (common.get("embeddedJar") or {}).get("embeddedCalcResult") != 230:
        errs.append("embeddedJar.embeddedCalcResult != 230")
    if (common.get("embeddedJar") or {}).get("embeddedResourceMarker") != "embedded-jar-v1.2.3-ok":
        errs.append("embeddedJar.embeddedResourceMarker mismatch")
    at = common.get("accessTransformer") or {}
    if not (at.get("f20962Public") and at.get("f20962NonFinal") and at.get("directPublicGetSucceeded") and at.get("publicLookupHandleMatches")):
        errs.append(f"accessTransformer check failed: {at}")
    cm = common.get("coreMod") or {}
    if cm.get("markerValue") != "coremod_applied_v1":
        errs.append(f"coreMod check failed: {cm}")
    cr = common.get("classNameReflection") or {}
    if not (cr.get("cowLiteralMatches") and cr.get("livingDynamicMatches")):
        errs.append(f"classNameReflection check failed: {cr}")

    if side == "server":
        sr = data.get("srgReflection") or {}
        if not sr.get("allMatch"):
            errs.append(f"srgReflection failed: {sr}")
        evs = data.get("mixinEvents") or []
        for req_prefix in (
            "mixin1_vanilla_cow_getAmbientSound::",
            "mixin2_forge_patched_actuallyHurt::",
            "mixin3_other_mod_setVanillaVal::987",
        ):
            if not any(ev.startswith(req_prefix) for ev in evs):
                errs.append(f"Missing expected mixin event prefix {req_prefix!r} in {evs}")
        dp = data.get("datapack") or {}
        if not (dp.get("lootTableLoaded") and dp.get("testModLootTableLoaded")):
            errs.append(f"datapack check failed: {dp}")
    else:
        rp = data.get("resourcePack") or {}
        if not (rp.get("probeResourceFound") and rp.get("probeResourceText") == "client-resource-pack-ok-v1" and rp.get("langResourceFound")):
            errs.append(f"resourcePack check failed: {rp}")
    return errs


def run_criterion_2(max_threads: int) -> dict:
    print("\n================ CRITERION 2: New Test Mod Parity (Real Forge vs Fabric+Artynis, Server + Client) ================", flush=True)
    mods = [TESTMOD_JAR, MODLOAD_TEST_JAR]
    out: dict = {"passed": True, "sides": {}}

    for side in ("server", "client"):
        forge_json_path = OUT_ANALYSIS / f"t07_c2_real_forge_{side}.json"
        actual_json_path = OUT_ANALYSIS / f"t07_c2_actual_{side}.json"
        for p in (forge_json_path, actual_json_path):
            if p.exists():
                p.unlink()

        prop = "artynis.modloading.out" if side == "server" else "artynis.modloading.clientOut"
        if side == "server":
            rc_f, to_f, ms_f, lines_f, log_f = launch_real_forge_server(
                "c2_real_forge_server", CACHE / "task07-c2-real-forge-server",
                mods, [f"-D{prop}={forge_json_path}"], max_threads=max_threads, timeout_s=240,
            )
            rc_a, to_a, ms_a, lines_a, log_a = launch_fabric_server(
                "c2_actual_server", CACHE / "task07-c2-actual-server",
                mods, [f"-D{prop}={actual_json_path}"], max_threads=max_threads, timeout_s=240,
            )
        else:
            rc_f, to_f, ms_f, lines_f, log_f = launch_real_forge_client(
                "c2_real_forge_client", CACHE / "task07-c2-real-forge-client",
                mods, [f"-D{prop}={forge_json_path}"], max_threads=max_threads, timeout_s=300,
            )
            rc_a, to_a, ms_a, lines_a, log_a = launch_fabric_client(
                "c2_actual_client", CACHE / "task07-c2-actual-client",
                mods, [f"-D{prop}={actual_json_path}"], max_threads=max_threads, timeout_s=300,
            )

        f_data = json.loads(forge_json_path.read_text(encoding="utf-8")) if forge_json_path.exists() else None
        a_data = json.loads(actual_json_path.read_text(encoding="utf-8")) if actual_json_path.exists() else None
        val_errs_f = validate_c2_probe_values(side, f_data) if f_data is not None else ["missing forge output JSON"]
        val_errs_a = validate_c2_probe_values(side, a_data) if a_data is not None else ["missing actual output JSON"]
        equal = (f_data is not None) and (a_data is not None) and (f_data == a_data)
        side_pass = (not to_f) and (not to_a) and rc_f == 0 and rc_a == 0 and equal and not val_errs_f and not val_errs_a

        if not side_pass:
            out["passed"] = False
            print(f"  [FAIL] C2 {side}: equal={equal} val_f={val_errs_f} val_a={val_errs_a}", flush=True)
            if f_data != a_data:
                print(f"    FORGE:  {json.dumps(f_data, ensure_ascii=False)}", flush=True)
                print(f"    ACTUAL: {json.dumps(a_data, ensure_ascii=False)}", flush=True)
            if f_data is None:
                for ln in lines_f[-60:]:
                    print("    [FORGE]  " + ln, flush=True)
            if a_data is None:
                for ln in lines_a[-60:]:
                    print("    [ACTUAL] " + ln, flush=True)

        out["sides"][side] = {
            "passed": side_pass,
            "exact_equal": equal,
            "forge_exit": rc_f,
            "actual_exit": rc_a,
            "forge_validation_errors": val_errs_f,
            "actual_validation_errors": val_errs_a,
            "forge_record": f_data,
            "actual_record": a_data,
            "forge_log": str(log_f),
            "actual_log": str(log_a),
        }
    return out


def run_criterion_4(max_threads: int) -> dict:
    print("\n================ CRITERION 4: Error Parity with Real Forge + Req 3 Mixin Diagnostics ================", flush=True)
    cases = [
        {
            "id": "missing_dep",
            "jars": [ERR_MISSING_DEP_JAR],
            "expected_both": ["artynis_nonexistent_dep", "artynis_err_missing_dep", "[1.0.0,)"],
            "expected_actual_extra": [],
        },
        {
            "id": "version_mismatch",
            "jars": [TESTMOD_JAR, ERR_VERSION_MISMATCH_JAR],
            "expected_both": ["rotcennoc_testmod", "artynis_err_ver_mismatch", "[9.0.0,)", "0.1.0"],
            "expected_actual_extra": [],
        },
        {
            "id": "ctor_throw",
            "jars": [ERR_CTOR_THROW_JAR],
            "expected_both": ["artynis_err_ctor", "artynis_expected_ctor_boom", "IllegalStateException"],
            "expected_actual_extra": [],
        },
        {
            "id": "missing_mixin_target",
            "jars": [ERR_MISSING_MIXIN_JAR],
            "expected_both": ["MissingTargetMixin", "artynisNonExistentTargetMethod"],
            "expected_actual_extra": [
                "MIXIN_FAILURE category=OTHER",
                "mod=artynis_err_missing_mixin",
            ],
        },
    ]

    results: dict[str, dict] = {}
    all_passed = True

    for c in cases:
        cid = c["id"]
        rc_f, to_f, ms_f, lines_f, log_f = launch_real_forge_server(
            f"c4_forge_{cid}", CACHE / f"task07-c4-forge-{cid}", c["jars"], [],
            max_threads=max_threads, timeout_s=120, stop_on_done=True,
        )
        rc_a, to_a, ms_a, lines_a, log_a = launch_fabric_server(
            f"c4_actual_{cid}", CACHE / f"task07-c4-actual-{cid}", c["jars"], [],
            max_threads=max_threads, timeout_s=120, stop_on_done=True,
        )
        txt_f = "\n".join(lines_f)
        txt_a = "\n".join(lines_a)
        started_f = ('Done (' in txt_f and 'For help, type "help"' in txt_f)
        started_a = ('Done (' in txt_a and 'For help, type "help"' in txt_a)
        miss_f = [tok for tok in c["expected_both"] if tok not in txt_f]
        miss_a = [tok for tok in (c["expected_both"] + c["expected_actual_extra"]) if tok not in txt_a]
        exit_parity = (rc_f == rc_a) or (rc_f != 0 and rc_a != 0)
        ok = (not to_f) and (not to_a) and (not started_f) and (not started_a) and exit_parity and not miss_f and not miss_a
        if not ok:
            all_passed = False
            print(
                f"  [FAIL] C4 {cid}: forge_exit={rc_f} actual_exit={rc_a} "
                f"started_f={started_f} started_a={started_a} miss_f={miss_f} miss_a={miss_a}",
                flush=True,
            )
            for ln in lines_f[-40:]:
                print("    [FORGE]  " + ln, flush=True)
            for ln in lines_a[-40:]:
                print("    [ACTUAL] " + ln, flush=True)
        results[cid] = {
            "passed": ok,
            "forge_exit": rc_f,
            "actual_exit": rc_a,
            "forge_server_started": started_f,
            "actual_server_started": started_a,
            "missing_in_forge": miss_f,
            "missing_in_actual": miss_a,
            "forge_log": str(log_f),
            "actual_log": str(log_a),
        }

    # Bonus Requirement 3 check: conflict-method target must be classified as CONFLICT_METHOD on our side
    rc_cm, to_cm, ms_cm, lines_cm, log_cm = launch_fabric_server(
        "c4_actual_conflict_mixin", CACHE / "task07-c4-actual-conflict-mixin",
        [ERR_CONFLICT_MIXIN_JAR], [], max_threads=max_threads, timeout_s=120, stop_on_done=True,
    )
    txt_cm = "\n".join(lines_cm)
    started_cm = ('Done (' in txt_cm and 'For help, type "help"' in txt_cm)
    req_cm = [
        "MIXIN_FAILURE category=CONFLICT_METHOD",
        "mod=artynis_err_conflict_mixin",
        "ConflictMethodTargetMixin",
        "conflict=net/minecraft/class_3225#method_14266(Lnet/minecraft/class_2338;)Z",
    ]
    miss_cm = [tok for tok in req_cm if tok not in txt_cm]
    cm_ok = (not to_cm) and (not started_cm) and not miss_cm
    if not cm_ok:
        all_passed = False
        print(f"  [FAIL] Req3 conflict_mixin: exit={rc_cm} started={started_cm} miss={miss_cm}", flush=True)
        for ln in lines_cm[-50:]:
            print("    [ACTUAL] " + ln, flush=True)
    results["req3_conflict_method_classification"] = {
        "passed": cm_ok,
        "actual_exit": rc_cm,
        "actual_server_started": started_cm,
        "missing_in_actual": miss_cm,
        "actual_log": str(log_cm),
    }

    return {"passed": all_passed, "cases": results}


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--criteria", default="1,2,4", help="Subset of 1,2,4")
    parser.add_argument("--skip-build", action="store_true")
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    args = parser.parse_args()

    selected = {int(x.strip()) for x in args.criteria.split(",") if x.strip()}
    if not args.skip_build:
        ensure_testmods_built(args.low_priority)

    report: dict = {"passed": True, "criteria": sorted(selected), "results": {}}
    if 1 in selected:
        r1 = run_criterion_1(args.max_threads)
        report["results"]["criterion_1"] = r1
        if not r1["passed"]:
            report["passed"] = False
    if 2 in selected:
        r2 = run_criterion_2(args.max_threads)
        report["results"]["criterion_2"] = r2
        if not r2["passed"]:
            report["passed"] = False
    if 4 in selected:
        r4 = run_criterion_4(args.max_threads)
        report["results"]["criterion_4"] = r4
        if not r4["passed"]:
            report["passed"] = False

    OUT_ANALYSIS.mkdir(parents=True, exist_ok=True)
    out_path = OUT_ANALYSIS / "task07_c1_c2_c4.json"
    out_path.write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"\n[task07_c1_c2_c4] passed={report['passed']} -> {out_path}", flush=True)
    if not report["passed"]:
        sys.exit(1)


if __name__ == "__main__":
    main()
