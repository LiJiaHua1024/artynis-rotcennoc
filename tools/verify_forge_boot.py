"""Step 3 verifier: first full Forge 47.4.32 bootstrap on Fabric 0.20.1 (dedicated server + Xvfb client).

Boots real Fabric 0.20.1 + Fabric API + artynis-rotcennoc-kernel + artynis-rotcennoc-patches:
  - Server: initializes FML + ForgeMod, loads registries & lifecycle, creates a world, reaches "Done (",
    sends "stop", and asserts clean exit code 0.
  - Client: launches under Xvfb + Mesa software rendering with -Dartynis.test.bootExit=true, completes
    ClientModLoader.begin() + resource reload + ClientModLoader.completeModLoading() (hasErrors=false) +
    deferred BuiltInRegistries.freeze(), and exits cleanly via Minecraft.stop() with exit code 0.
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
from pathlib import Path

from env_utils import (
    default_low_priority,
    default_max_threads,
    java17_exe,
    jvm_thread_limit_args,
)
from verify_bytecode import build_fabric_client_classpath
from verify_fabric_api import get_fabric_classpath

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT_ANALYSIS = CACHE / "analysis"
OUT_LOGS = CACHE / "logs"
FABRIC_API_JAR = CACHE / "downloads" / "fabric-api-0.92.13+1.20.1.jar"
KERNEL_JAR = ROOT / "kernel" / "build" / "libs" / "artynis-rotcennoc-kernel-0.1.0.jar"
PATCHES_JAR = ROOT / "patches" / "build" / "libs" / "artynis-rotcennoc-patches-0.1.0.jar"

WARN_RE = re.compile(r"/(WARN)\]:|\[WARN\]| WARN ")
ERR_RE = re.compile(r"/(ERROR|FATAL)\]:|\[(ERROR|FATAL)\]| (ERROR|FATAL) ")


def stage_mods(run_dir: Path) -> None:
    mods_dir = run_dir / "mods"
    mods_dir.mkdir(parents=True, exist_ok=True)
    for f in mods_dir.glob("*.jar"):
        f.unlink()
    shutil.copy2(FABRIC_API_JAR, mods_dir / FABRIC_API_JAR.name)
    shutil.copy2(KERNEL_JAR, mods_dir / KERNEL_JAR.name)
    shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)


def summarize_log(lines: list[str], required_patterns: list[tuple[str, str]]) -> dict:
    milestones = {}
    for key, pat in required_patterns:
        rx = re.compile(pat)
        matched_line = next((ln for ln in lines if rx.search(ln)), None)
        milestones[key] = {"found": matched_line is not None, "line": matched_line}
    warns = [ln for ln in lines if WARN_RE.search(ln)]
    errors = [ln for ln in lines if ERR_RE.search(ln)]
    return {
        "total_lines": len(lines),
        "milestones": milestones,
        "all_milestones_found": all(m["found"] for m in milestones.values()),
        "warn_count": len(warns),
        "error_count": len(errors),
        "warns": warns[:100],
        "errors": errors[:100],
    }


def run_server_boot(max_threads: int, timeout_s: int) -> dict:
    run_dir = CACHE / "forge-boot-server"
    if run_dir.exists():
        shutil.rmtree(run_dir)
    run_dir.mkdir(parents=True, exist_ok=True)
    stage_mods(run_dir)

    (run_dir / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    (run_dir / "server.properties").write_text(
        "\n".join([
            "online-mode=false",
            "server-port=0",
            "level-name=world",
            "spawn-protection=0",
            "max-tick-time=120000",
            "enable-status=false",
            "motd=ArtynisForgeBootTest",
        ]) + "\n",
        encoding="utf-8",
    )

    cp_entries, _meta = get_fabric_classpath("server")
    cmd = [
        java17_exe(),
        "-Xmx2G",
        *jvm_thread_limit_args(max_threads),
        f"-Dartynis.cache.dir={CACHE}",
        f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
        f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
        "-cp", os.pathsep.join(cp_entries),
        "net.fabricmc.loader.impl.launch.knot.KnotServer",
        "nogui",
    ]

    log_file = OUT_LOGS / "forge_boot_server.log"
    log_file.parent.mkdir(parents=True, exist_ok=True)
    lines: list[str] = []
    stop_sent = threading.Event()
    t0 = time.monotonic()

    proc = subprocess.Popen(
        cmd,
        cwd=run_dir,
        stdin=subprocess.PIPE,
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
            for raw_line in proc.stdout:
                lf.write(raw_line)
                lf.flush()
                line = raw_line.rstrip("\r\n")
                lines.append(line)
                if not stop_sent.is_set() and "Done (" in line and "For help, type \"help\"" in line:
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

    required = [
        ("fml_bootstrap", r"Initialized Artynis FML bootstrap"),
        ("registries_unlocked", r"Unlocked \d+ Forge NamespacedWrapper registries"),
        ("registries_relocked", r"Re-locked \d+ Forge NamespacedWrapper registries"),
        ("forge_mod_loaded", r"Forge mod loading, version 47\.4\.32"),
        ("server_mod_loader_done", r"Completed Forge ServerModLoader\.load\(\)"),
        ("world_ready", r"Done \("),
    ]
    summary = summarize_log(lines, required)
    passed = (not timed_out) and proc.returncode == 0 and summary["all_milestones_found"]
    report = {
        "side": "server",
        "passed": passed,
        "exit_code": proc.returncode,
        "timed_out": timed_out,
        "stop_sent": stop_sent.is_set(),
        "elapsed_ms": elapsed_ms,
        **summary,
    }
    OUT_ANALYSIS.mkdir(parents=True, exist_ok=True)
    (OUT_ANALYSIS / "forge_boot_server.json").write_text(
        json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8"
    )
    print(f"=== FORGE BOOT (SERVER) passed={passed} exit={proc.returncode} elapsed={elapsed_ms}ms "
          f"warns={summary['warn_count']} errors={summary['error_count']} ===")
    for k, m in summary["milestones"].items():
        print(f"  [{'OK' if m['found'] else 'MISS'}] {k}")
    if not passed:
        print("--- SERVER LOG TAIL (last 120 lines) ---")
        for ln in lines[-120:]:
            print("  " + ln)
    return report


def run_client_boot(max_threads: int, timeout_s: int) -> dict:
    run_dir = CACHE / "forge-boot-client"
    if run_dir.exists():
        shutil.rmtree(run_dir)
    run_dir.mkdir(parents=True, exist_ok=True)
    stage_mods(run_dir)

    (run_dir / "options.txt").write_text(
        "\n".join([
            "narrator:0",
            "tutorialStep:none",
            "soundCategory_master:0.0",
            "renderDistance:4",
            "pauseOnLostFocus:false",
            "onboardAccessibility:false",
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
        f"-Dartynis.cache.dir={CACHE}",
        f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
        f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
        "-Dartynis.test.bootExit=true",
        "-cp", os.pathsep.join(cp_entries),
        main_class,
        "--username", "ArtynisBoot",
        "--version", "fabric-loader-0.20.1-1.20.1",
        "--gameDir", str(run_dir),
        "--assetsDir", meta["assets_dir"],
        "--assetIndex", meta["asset_index"],
        "--uuid", "00000000000030009000000000000001",
        "--accessToken", "0",
        "--userType", "legacy",
        "--versionType", "release",
        "--width", "854",
        "--height", "480",
    ]

    log_file = OUT_LOGS / "forge_boot_client.log"
    log_file.parent.mkdir(parents=True, exist_ok=True)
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
            for raw_line in proc.stdout:
                lf.write(raw_line)
                lf.flush()
                lines.append(raw_line.rstrip("\r\n"))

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

    required = [
        ("fml_bootstrap", r"Initialized Artynis FML bootstrap"),
        ("registries_unlocked", r"Unlocked \d+ Forge NamespacedWrapper registries"),
        ("registries_relocked", r"Re-locked \d+ Forge NamespacedWrapper registries"),
        ("client_mod_loader_begin", r"Completed Forge ClientModLoader\.begin\(\)"),
        ("forge_mod_loaded", r"Forge mod loading, version 47\.4\.32"),
        ("client_mod_loader_complete", r"Completed Forge ClientModLoader\.completeModLoading\(\) \(hasErrors=false\)"),
        ("deferred_freeze_done", r"Finalized deferred BuiltInRegistries\.freeze\(\)"),
    ]
    summary = summarize_log(lines, required)
    passed = (not timed_out) and proc.returncode == 0 and summary["all_milestones_found"]
    report = {
        "side": "client",
        "display": display,
        "passed": passed,
        "exit_code": proc.returncode,
        "timed_out": timed_out,
        "elapsed_ms": elapsed_ms,
        **summary,
    }
    OUT_ANALYSIS.mkdir(parents=True, exist_ok=True)
    (OUT_ANALYSIS / "forge_boot_client.json").write_text(
        json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8"
    )
    print(f"=== FORGE BOOT (CLIENT) passed={passed} exit={proc.returncode} elapsed={elapsed_ms}ms "
          f"warns={summary['warn_count']} errors={summary['error_count']} ===")
    for k, m in summary["milestones"].items():
        print(f"  [{'OK' if m['found'] else 'MISS'}] {k}")
    if not passed:
        print("--- CLIENT LOG TAIL (last 120 lines) ---")
        for ln in lines[-120:]:
            print("  " + ln)
    return report


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--side", choices=("server", "client", "both"), default="both")
    parser.add_argument("--timeout", type=int, default=240)
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    args = parser.parse_args()

    if not KERNEL_JAR.exists() or not PATCHES_JAR.exists():
        raise FileNotFoundError(f"Missing built jars: {KERNEL_JAR} / {PATCHES_JAR}")

    ok = True
    if args.side in ("server", "both"):
        srv = run_server_boot(args.max_threads, args.timeout)
        ok = ok and srv["passed"]
    if args.side in ("client", "both"):
        cli = run_client_boot(args.max_threads, args.timeout)
        ok = ok and cli["passed"]

    if not ok:
        sys.exit(1)
    print(f"[PASS] Step 3 Forge bootstrap verified ({args.side}).")


if __name__ == "__main__":
    main()
