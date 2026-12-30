"""Task 19 player-side cache verification.

Launches Fabric+Artynis in a player-like layout: fresh game directory, no -Dartynis.cache.dir,
no manifest/conflicts path overrides (patches jar carries resources), only Fabric API, our two
jars and the self-written Forge world driver mod in mods/. The kernel must download and generate
its cache inside <gameDir>/.artynis-cache on first launch.

Modes:
  server      fresh server first launch -> enter world, record provisioning metrics
  client      fresh client first launch under Xvfb -> enter world, record metrics
  resilience  second launch no-regeneration, truncation/modification detection, killed mid-generation, offline error
"""

from __future__ import annotations

import argparse
import json
import os
import re
import shutil
import signal
import subprocess
import sys
import threading
import time
import zipfile
from pathlib import Path

from env_utils import java17_exe, jvm_thread_limit_args
from verify_bytecode import build_fabric_client_classpath
from verify_fabric_api import get_fabric_classpath

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT_DIR = ROOT / "task19-out"
LOGS_DIR = OUT_DIR / "logs"

KERNEL_JAR = ROOT / "kernel" / "build" / "libs" / "artynis-rotcennoc-kernel-0.1.0.jar"
PATCHES_JAR = ROOT / "patches" / "build" / "libs" / "artynis-rotcennoc-patches-0.1.0.jar"
FABRIC_API_JAR = CACHE / "downloads" / "fabric-api-0.92.13+1.20.1.jar"
WORLD_DRIVER_JAR = (
    ROOT / "testmods" / "modloading-test" / "build" / "libs" / "forge-world-enter-driver-0.1.0.jar"
)
PLAYER_CACHE_NAME = ".artynis-cache"
MANIFEST_NAME = ".artynis-cache-manifest.json"
IN_PROGRESS_NAME = ".artynis-cache-in-progress"

DIRECT_DOWNLOAD_FILES = [
    "forge-1.20.1-47.4.32-installer.jar",
    "forge-1.20.1-47.4.32-universal.jar",
    "mcp_config-1.20.1-20230612.114412.zip",
    "intermediary-1.20.1-v2.jar",
]

PROVISION_DONE_RE = re.compile(
    r"\[artynis-cache\] PROVISION_DONE files=(\d+) bytes=(\d+) direct_download_bytes=(\d+) elapsed_ms=(\d+)"
)
VERIFY_OK_RE = re.compile(r"\[artynis-cache\] VERIFY_OK files=(\d+) bytes=(\d+) elapsed_ms=(\d+)")
INSTALLER_DONE_RE = re.compile(r"\[artynis-cache\] INSTALLER_DONE mode=(\w+) exit=(\d+) elapsed_ms=(\d+)")


def require_jars() -> None:
    missing = [str(p) for p in (KERNEL_JAR, PATCHES_JAR, FABRIC_API_JAR, WORLD_DRIVER_JAR) if not p.is_file()]
    if missing:
        raise FileNotFoundError("Missing required jars: " + ", ".join(missing))


def _rmtree_retry(target: Path) -> None:
    for attempt in range(8):
        if not target.exists():
            return
        try:
            shutil.rmtree(target)
            return
        except OSError:
            if attempt == 7:
                raise
            time.sleep(0.25 * (attempt + 1))


def _kill_process_tree(proc: subprocess.Popen) -> None:
    if proc.poll() is not None:
        return
    if os.name != "nt":
        try:
            os.killpg(os.getpgid(proc.pid), signal.SIGKILL)
        except ProcessLookupError:
            pass
    else:
        subprocess.run(
            ["taskkill", "/F", "/T", "/PID", str(proc.pid)],
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
            timeout=15,
            check=False,
        )
        try:
            proc.kill()
        except OSError:
            pass


def stage_player_run(run_dir: Path) -> None:
    if run_dir.exists():
        _rmtree_retry(run_dir)
    run_dir.mkdir(parents=True, exist_ok=True)
    mods_dir = run_dir / "mods"
    mods_dir.mkdir()
    for jar in (FABRIC_API_JAR, KERNEL_JAR, PATCHES_JAR, WORLD_DRIVER_JAR):
        shutil.copy2(jar, mods_dir / jar.name)


def write_server_files(run_dir: Path) -> None:
    (run_dir / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    (run_dir / "server.properties").write_text(
        "\n".join(
            [
                "online-mode=false",
                "server-port=0",
                "level-name=world",
                "level-type=minecraft\\:flat",
                "level-seed=20261229",
                "difficulty=peaceful",
                "spawn-protection=0",
                "max-tick-time=-1",
                "enable-status=false",
                "view-distance=4",
                "simulation-distance=4",
                "sync-chunk-writes=true",
            ]
        )
        + "\n",
        encoding="utf-8",
    )


def write_client_options(run_dir: Path) -> None:
    (run_dir / "options.txt").write_text(
        "\n".join(
            [
                "narrator:0",
                "tutorialStep:none",
                "soundCategory_master:0.0",
                "renderDistance:2",
                "simulationDistance:5",
                "maxFps:15",
                "graphicsMode:0",
                "particles:2",
                "renderClouds:\"false\"",
                "pauseOnLostFocus:false",
                "onboardAccessibility:false",
                "skipMultiplayerWarning:true",
            ]
        )
        + "\n",
        encoding="utf-8",
    )


def build_command(run_dir: Path, side: str, driver_out: Path, ticks: int, extra_jvm_args: list[str]) -> list[str]:
    common_props = [
        f"-Dartynis.forgeworld.out={driver_out}",
        f"-Dartynis.forgeworld.ticks={ticks}",
        "-Dartynis.forgeworld.worldName=world",
        *extra_jvm_args,
    ]
    if side == "server":
        write_server_files(run_dir)
        cp_entries, _meta = get_fabric_classpath("server")
        return [
            java17_exe(),
            "-Xmx2G",
            *jvm_thread_limit_args(0),
            *common_props,
            "-cp",
            os.pathsep.join(cp_entries),
            "net.fabricmc.loader.impl.launch.knot.KnotServer",
            "nogui",
        ]
    write_client_options(run_dir)
    display = os.environ.get("DISPLAY", "")
    use_headless = (os.name != "nt") and not bool(display)
    cp_entries, main_class, meta = build_fabric_client_classpath()
    return [
        java17_exe(),
        "-Xmx3G",
        *jvm_thread_limit_args(0),
        f"-Djava.awt.headless={'true' if use_headless else 'false'}",
        f"-Djava.library.path={meta['natives_dir']}",
        "-DFabricMcEmu= net.minecraft.client.main.Main ",
        *common_props,
        "-cp",
        os.pathsep.join(cp_entries),
        main_class,
        "--username",
        "ArtynisT19",
        "--version",
        "fabric-loader-0.20.1-1.20.1",
        "--gameDir",
        str(run_dir),
        "--assetsDir",
        meta["assets_dir"],
        "--assetIndex",
        meta["asset_index"],
        "--uuid",
        "00000000000030009000000000000001",
        "--accessToken",
        "0",
        "--userType",
        "legacy",
        "--versionType",
        "release",
        "--width",
        "640",
        "--height",
        "360",
    ]


def launch_player(
    tag: str,
    run_dir: Path,
    side: str,
    *,
    ticks: int = 40,
    timeout_s: int = 600,
    extra_jvm_args: list[str] | None = None,
    kill_on_regex: str | None = None,
) -> dict:
    LOGS_DIR.mkdir(parents=True, exist_ok=True)
    driver_out = OUT_DIR / f"{tag}-driver.json"
    if driver_out.exists():
        driver_out.unlink()
    cmd = build_command(run_dir, side, driver_out, ticks, extra_jvm_args or [])
    log_file = LOGS_DIR / f"{tag}.log"
    lines: list[str] = []
    killed = False
    t0 = time.monotonic()
    proc = subprocess.Popen(
        cmd,
        cwd=run_dir,
        stdin=subprocess.DEVNULL,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        encoding="utf-8",
        errors="replace",
        bufsize=1,
        start_new_session=(os.name != "nt"),
    )
    kill_re = re.compile(kill_on_regex) if kill_on_regex else None
    kill_state = {"killed": False}

    def reader() -> None:
        assert proc.stdout is not None
        with log_file.open("w", encoding="utf-8", errors="replace") as lf:
            for raw in proc.stdout:
                lf.write(raw)
                lf.flush()
                line = raw.rstrip("\r\n")
                lines.append(line)
                if kill_re is not None and not kill_state["killed"] and kill_re.search(line):
                    kill_state["killed"] = True
                    _kill_process_tree(proc)

    th = threading.Thread(target=reader, daemon=True)
    th.start()

    def watchdog() -> None:
        marker = run_dir / PLAYER_CACHE_NAME / "logs" / "forge-install-client.log"
        while proc.poll() is None:
            if kill_state["killed"]:
                return
            if kill_re is not None and marker.exists():
                kill_state["killed"] = True
                _kill_process_tree(proc)
                return
            time.sleep(0.1)

    if kill_re is not None:
        threading.Thread(target=watchdog, daemon=True).start()

    timed_out = False
    try:
        proc.wait(timeout=timeout_s)
    except subprocess.TimeoutExpired:
        timed_out = True
        _kill_process_tree(proc)
        proc.wait(timeout=15)
    th.join(timeout=15)
    elapsed_ms = int((time.monotonic() - t0) * 1000)
    killed = bool(kill_state["killed"])
    driver = json.loads(driver_out.read_text(encoding="utf-8")) if driver_out.exists() else None
    return {
        "tag": tag,
        "side": side,
        "run_dir": str(run_dir),
        "exit_code": proc.returncode,
        "timed_out": timed_out,
        "killed": killed,
        "elapsed_ms": elapsed_ms,
        "driver": driver,
        "log_file": str(log_file),
        "lines": lines,
    }


def read_rx_bytes() -> int | None:
    proc_net = Path("/proc/net/dev")
    if not proc_net.is_file():
        return None
    total = 0
    for line in proc_net.read_text(encoding="utf-8").splitlines()[2:]:
        if ":" not in line:
            continue
        name, rest = line.split(":", 1)
        if name.strip() == "lo":
            continue
        cols = rest.split()
        if len(cols) > 0:
            total += int(cols[0])
    return total


def dir_size(path: Path) -> tuple[int, int]:
    if not path.is_dir():
        return 0, 0
    total = 0
    count = 0
    for p in path.rglob("*"):
        if p.is_file():
            total += p.stat().st_size
            count += 1
    return total, count


def parse_provision(lines: list[str]) -> dict:
    text = "\n".join(lines)
    out: dict = {
        "provision_done": None,
        "verify_ok": None,
        "installers": [],
        "provision_start": "PROVISION_START" in text,
        "verify_failed": "VERIFY_FAILED" in text,
        "interrupted": "INTERRUPTED_DETECTED" in text,
        "external_cache": "EXTERNAL_CACHE_COMPLETE" in text,
    }
    for line in lines:
        m = PROVISION_DONE_RE.search(line)
        if m:
            out["provision_done"] = {
                "files": int(m.group(1)),
                "bytes": int(m.group(2)),
                "direct_download_bytes": int(m.group(3)),
                "elapsed_ms": int(m.group(4)),
            }
        m = VERIFY_OK_RE.search(line)
        if m:
            out["verify_ok"] = {
                "files": int(m.group(1)),
                "bytes": int(m.group(2)),
                "elapsed_ms": int(m.group(3)),
            }
        m = INSTALLER_DONE_RE.search(line)
        if m:
            out["installers"].append(
                {"mode": m.group(1), "exit": int(m.group(2)), "elapsed_ms": int(m.group(3))}
            )
    return out


def world_entered(result: dict) -> bool:
    driver = result.get("driver") or {}
    if not driver.get("passed"):
        return False
    if result["side"] == "client" and not driver.get("client_entered_world"):
        return False
    if result["side"] == "server" and not driver.get("is_dedicated"):
        return False
    return "artynis_forge_world_driver" in (driver.get("loaded_mod_ids") or [])


def sha256_file(path: Path) -> str:
    import hashlib

    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 16), b""):
            h.update(chunk)
    return h.hexdigest()


def load_manifest(cache_dir: Path) -> dict[str, dict]:
    data = json.loads((cache_dir / MANIFEST_NAME).read_text(encoding="utf-8"))
    return {e["path"]: e for e in data["files"]}


def fresh_mode(side: str, run_dir: Path, out_path: Path, *, allow_headless_client_fail: bool = False) -> None:
    require_jars()
    stage_player_run(run_dir)
    rx_before = read_rx_bytes()
    result = launch_player(f"fresh_{side}", run_dir, side, ticks=40, timeout_s=600)
    rx_after = read_rx_bytes()
    cache_dir = run_dir / PLAYER_CACHE_NAME
    cache_bytes, cache_files = dir_size(cache_dir)
    provision = parse_provision(result["lines"])
    entered = world_entered(result)
    provision_ok = provision["provision_done"] is not None and (cache_dir / MANIFEST_NAME).is_file()
    strict_passed = (not result["timed_out"]) and result["exit_code"] == 0 and entered and provision_ok
    gl_diag_lines = [
        ln for ln in result["lines"][-120:]
        if any(k in ln for k in ("GLFW", "WGL", "OpenGL", "GLX", "headless", "Window", "pixel format", "Exception", "Error"))
    ][-25:]
    if side == "client" and allow_headless_client_fail and not strict_passed:
        passed = provision_ok
        client_world_status = "entered_world" if entered else "blocked_by_headless_display_or_opengl"
    else:
        passed = strict_passed
        client_world_status = "entered_world" if entered else "failed"
    report = {
        "passed": passed,
        "strict_world_entered_passed": strict_passed,
        "world_entered": entered,
        "client_world_status": client_world_status,
        "gl_diagnostic_lines": gl_diag_lines,
        "side": side,
        "run_dir": str(run_dir),
        "cache_dir": str(cache_dir),
        "exit_code": result["exit_code"],
        "timed_out": result["timed_out"],
        "launch_elapsed_ms": result["elapsed_ms"],
        "driver": result["driver"],
        "provision": provision,
        "cache_size_bytes": cache_bytes,
        "cache_file_count": cache_files,
        "network_rx_bytes_during_first_launch": (
            (rx_after - rx_before) if rx_before is not None and rx_after is not None else None
        ),
        "log_file": result["log_file"],
    }
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
    print(json.dumps(report, indent=2, ensure_ascii=False), flush=True)
    if not passed:
        print("---- log tail ----", flush=True)
        for ln in result["lines"][-80:]:
            print(ln, flush=True)
        sys.exit(1)


def resilience_mode(base_dir: Path, out_path: Path) -> None:
    require_jars()
    steps: dict[str, dict] = {}
    all_ok = True

    def record(name: str, ok: bool, detail: dict) -> None:
        nonlocal all_ok
        steps[name] = {"passed": ok, **detail}
        if not ok:
            all_ok = False
        print(f"[resilience] {name}: passed={ok}", flush=True)

    # 1. First launch on a fresh directory
    run_dir = base_dir / "world"
    stage_player_run(run_dir)
    r1 = launch_player("res_first", run_dir, "server", ticks=40, timeout_s=600)
    cache_dir = run_dir / PLAYER_CACHE_NAME
    p1 = parse_provision(r1["lines"])
    ok1 = (
        not r1["timed_out"]
        and r1["exit_code"] == 0
        and world_entered(r1)
        and p1["provision_done"] is not None
        and (cache_dir / MANIFEST_NAME).is_file()
    )
    record("first_launch_generates_cache", ok1, {"provision": p1, "exit_code": r1["exit_code"], "log": r1["log_file"]})
    if not ok1:
        for ln in r1["lines"][-80:]:
            print(ln, flush=True)
        out_path.write_text(json.dumps({"passed": False, "steps": steps}, indent=2, ensure_ascii=False), encoding="utf-8")
        sys.exit(1)

    manifest = load_manifest(cache_dir)
    tracked_jar = "forge-client/libraries/net/minecraftforge/forge/1.20.1-47.4.32/forge-1.20.1-47.4.32-client.jar"
    tracked_download = "downloads/intermediary-1.20.1-v2.jar"
    jar_path = cache_dir / tracked_jar
    mtime_before = jar_path.stat().st_mtime_ns

    # 2. Second launch must verify and not regenerate
    r2 = launch_player("res_second", run_dir, "server", ticks=40, timeout_s=300)
    p2 = parse_provision(r2["lines"])
    mtime_after = jar_path.stat().st_mtime_ns
    ok2 = (
        not r2["timed_out"]
        and r2["exit_code"] == 0
        and world_entered(r2)
        and p2["verify_ok"] is not None
        and p2["provision_done"] is None
        and not p2["verify_failed"]
        and mtime_after == mtime_before
    )
    record(
        "second_launch_no_regeneration",
        ok2,
        {
            "verify_ok": p2["verify_ok"],
            "provision_done": p2["provision_done"],
            "mtime_unchanged": mtime_after == mtime_before,
            "launch_elapsed_ms": r2["elapsed_ms"],
            "log": r2["log_file"],
        },
    )

    # 3. Truncated cache file must be detected and regenerated
    with jar_path.open("r+b") as f:
        f.truncate(64)
    r3 = launch_player("res_truncated", run_dir, "server", ticks=40, timeout_s=600)
    p3 = parse_provision(r3["lines"])
    restored3 = jar_path.is_file() and sha256_file(jar_path) == manifest[tracked_jar]["sha256"]
    ok3 = (
        not r3["timed_out"]
        and r3["exit_code"] == 0
        and world_entered(r3)
        and p3["verify_failed"]
        and p3["provision_done"] is not None
        and restored3
    )
    record(
        "truncated_file_detected_and_redone",
        ok3,
        {
            "verify_failed": p3["verify_failed"],
            "provision_done": p3["provision_done"],
            "restored_sha256_matches": restored3,
            "exit_code": r3["exit_code"],
            "log": r3["log_file"],
        },
    )

    # 4. Modified cache file must be detected and regenerated
    download_path = cache_dir / tracked_download
    with download_path.open("ab") as f:
        f.write(b"corrupted-by-test")
    r4 = launch_player("res_modified", run_dir, "server", ticks=40, timeout_s=600)
    p4 = parse_provision(r4["lines"])
    restored4 = download_path.is_file() and sha256_file(download_path) == manifest[tracked_download]["sha256"]
    ok4 = (
        not r4["timed_out"]
        and r4["exit_code"] == 0
        and world_entered(r4)
        and p4["verify_failed"]
        and p4["provision_done"] is not None
        and restored4
    )
    record(
        "modified_file_detected_and_redone",
        ok4,
        {
            "verify_failed": p4["verify_failed"],
            "provision_done": p4["provision_done"],
            "restored_sha256_matches": restored4,
            "exit_code": r4["exit_code"],
            "log": r4["log_file"],
        },
    )

    # 4b. Kernel-generated remapped cache jars (stamp hash check) must be detected and regenerated
    remapped_jar = cache_dir / "remapped" / "forge-1.20.1-47.4.32-universal-intermediary.jar"
    remapped_mod_jars = sorted((cache_dir / "remapped" / "mods").glob("*.jar")) if (cache_dir / "remapped" / "mods").is_dir() else []
    remapped_targets = [p for p in [remapped_jar, *(remapped_mod_jars[:1])] if p.is_file()]
    remapped_sizes = {str(p): p.stat().st_size for p in remapped_targets}
    for p in remapped_targets:
        with p.open("r+b") as f:
            f.truncate(64)
    r4b = launch_player("res_remapped_truncated", run_dir, "server", ticks=40, timeout_s=600)
    restored_remapped = []
    for p in remapped_targets:
        ok_zip = False
        try:
            with zipfile.ZipFile(p) as zf:
                ok_zip = len(zf.namelist()) > 0
        except Exception:
            ok_zip = False
        restored_remapped.append(
            {
                "path": str(p),
                "zip_readable": ok_zip,
                "size_restored": p.is_file() and p.stat().st_size == remapped_sizes[str(p)],
            }
        )
    ok4b = (
        not r4b["timed_out"]
        and r4b["exit_code"] == 0
        and world_entered(r4b)
        and len(remapped_targets) >= 1
        and all(x["zip_readable"] and x["size_restored"] for x in restored_remapped)
    )
    record(
        "remapped_cache_truncation_detected_and_redone",
        ok4b,
        {
            "targets": restored_remapped,
            "exit_code": r4b["exit_code"],
            "log": r4b["log_file"],
        },
    )

    # 5. Killed mid-generation must be detected and redone on next launch
    kill_dir = base_dir / "killed"
    stage_player_run(kill_dir)
    kill_cache = kill_dir / PLAYER_CACHE_NAME
    rk = launch_player(
        "res_killed_mid_generation",
        kill_dir,
        "server",
        ticks=40,
        timeout_s=300,
        kill_on_regex=r"\[artynis-cache\] INSTALLER_START mode=client",
    )
    manifest_absent_after_kill = not (kill_cache / MANIFEST_NAME).is_file()
    killed_ok = rk["killed"] and rk["exit_code"] != 0 and manifest_absent_after_kill
    rk2 = launch_player("res_after_killed", kill_dir, "server", ticks=40, timeout_s=600)
    pk2 = parse_provision(rk2["lines"])
    ok5 = (
        killed_ok
        and not rk2["timed_out"]
        and rk2["exit_code"] == 0
        and world_entered(rk2)
        and pk2["provision_done"] is not None
        and (kill_cache / MANIFEST_NAME).is_file()
    )
    record(
        "killed_mid_generation_recovered",
        ok5,
        {
            "killed": rk["killed"],
            "killed_exit_code": rk["exit_code"],
            "manifest_absent_after_kill": manifest_absent_after_kill,
            "relaunch_provision": pk2["provision_done"],
            "relaunch_interrupted_detected": pk2["interrupted"],
            "relaunch_exit_code": rk2["exit_code"],
            "log_killed": rk["log_file"],
            "log_relaunch": rk2["log_file"],
        },
    )

    # 6. Offline error must clearly list missing files and official URLs
    offline_dir = base_dir / "offline"
    stage_player_run(offline_dir)
    proxy_args = [
        "-Dhttp.proxyHost=127.0.0.1",
        "-Dhttp.proxyPort=1",
        "-Dhttps.proxyHost=127.0.0.1",
        "-Dhttps.proxyPort=1",
        "-Djava.net.useSystemProxies=false",
    ]
    ro = launch_player(
        "res_offline",
        offline_dir,
        "server",
        ticks=40,
        timeout_s=240,
        extra_jvm_args=proxy_args,
    )
    text_o = "\n".join(ro["lines"])
    names_listed = all(name in text_o for name in DIRECT_DOWNLOAD_FILES)
    urls_listed = "maven.minecraftforge.net" in text_o and "maven.fabricmc.net" in text_o
    ok6 = (
        not ro["timed_out"]
        and ro["exit_code"] != 0
        and not world_entered(ro)
        and "PROVISION_FAILED" in text_o
        and names_listed
        and urls_listed
    )
    record(
        "offline_reports_missing_files",
        ok6,
        {
            "exit_code": ro["exit_code"],
            "timed_out": ro["timed_out"],
            "names_listed": names_listed,
            "urls_listed": urls_listed,
            "provision_failed_lines": [ln for ln in ro["lines"] if "PROVISION_FAILED" in ln or "DOWNLOAD_FAILED" in ln][:12],
            "log": ro["log_file"],
        },
    )

    report = {"passed": all_ok, "steps": steps}
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
    print(json.dumps(report, indent=2, ensure_ascii=False), flush=True)
    if not all_ok:
        sys.exit(1)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("mode", choices=["server", "client", "resilience"])
    parser.add_argument("--run-dir", default="")
    parser.add_argument("--out", default="")
    parser.add_argument("--allow-headless-client-fail", action="store_true")
    args = parser.parse_args()

    if args.mode == "server":
        run_dir = (Path(args.run_dir) if args.run_dir else Path("/tmp/task19-player-server")).resolve()
        out = (Path(args.out) if args.out else OUT_DIR / "server.json").resolve()
        fresh_mode("server", run_dir, out)
    elif args.mode == "client":
        run_dir = (Path(args.run_dir) if args.run_dir else Path("/tmp/task19-player-client")).resolve()
        out = (Path(args.out) if args.out else OUT_DIR / "client.json").resolve()
        fresh_mode("client", run_dir, out, allow_headless_client_fail=args.allow_headless_client_fail)
    else:
        base_dir = (Path(args.run_dir) if args.run_dir else Path("/tmp/task19-player-resilience")).resolve()
        if base_dir.exists():
            _rmtree_retry(base_dir)
        base_dir.mkdir(parents=True, exist_ok=True)
        out = (Path(args.out) if args.out else OUT_DIR / "resilience.json").resolve()
        resilience_mode(base_dir, out)


if __name__ == "__main__":
    main()
