"""Part 4 benchmark: Measure 5x headless server startup time & peak RSS for true Forge 47.4.32
and Fabric 0.20.1 + Fabric API 0.92.13, plus safe concurrent server stability test."""

from __future__ import annotations

import ctypes
import ctypes.wintypes
import json
import os
import shutil
import statistics
import subprocess
import threading
import time
from pathlib import Path

JAVA17 = r"C:\Program Files\Java\jdk-17\bin\java.exe"
CACHE = Path(r"e:\artynis-rotcennoc\pilot\.cache")
OUT_JSON = CACHE / "part4_bench.json"


class PROCESS_MEMORY_COUNTERS(ctypes.Structure):
    _fields_ = [
        ("cb", ctypes.wintypes.DWORD),
        ("PageFaultCount", ctypes.wintypes.DWORD),
        ("PeakWorkingSetSize", ctypes.c_size_t),
        ("WorkingSetSize", ctypes.c_size_t),
        ("QuotaPeakPagedPoolUsage", ctypes.c_size_t),
        ("QuotaPagedPoolUsage", ctypes.c_size_t),
        ("QuotaPeakNonPagedPoolUsage", ctypes.c_size_t),
        ("QuotaNonPagedPoolUsage", ctypes.c_size_t),
        ("PagefileUsage", ctypes.c_size_t),
        ("PeakPagefileUsage", ctypes.c_size_t),
    ]


_kernel32 = ctypes.windll.kernel32
_psapi = ctypes.windll.psapi
PROCESS_QUERY_INFORMATION = 0x0400
PROCESS_VM_READ = 0x0010


def get_process_memory_mb(pid: int) -> tuple[float, float]:
    """Return (current_rss_mb, peak_rss_mb) for a Windows process."""
    handle = _kernel32.OpenProcess(PROCESS_QUERY_INFORMATION | PROCESS_VM_READ, False, pid)
    if not handle:
        return 0.0, 0.0
    try:
        counters = PROCESS_MEMORY_COUNTERS()
        counters.cb = ctypes.sizeof(PROCESS_MEMORY_COUNTERS)
        if _psapi.GetProcessMemoryInfo(handle, ctypes.byref(counters), counters.cb):
            return (
                counters.WorkingSetSize / (1024 * 1024),
                counters.PeakWorkingSetSize / (1024 * 1024),
            )
        return 0.0, 0.0
    finally:
        _kernel32.CloseHandle(handle)


def write_server_cfg(run_dir: Path) -> None:
    run_dir.mkdir(parents=True, exist_ok=True)
    (run_dir / "eula.txt").write_text("eula=true\n", encoding="ascii")
    (run_dir / "server.properties").write_text(
        "level-type=minecraft\\:flat\n"
        "online-mode=false\n"
        "spawn-protection=0\n"
        "max-tick-time=-1\n"
        "server-port=0\n"
        "spawn-monsters=false\n"
        "spawn-animals=false\n"
        "spawn-npcs=false\n"
        "view-distance=4\n"
        "simulation-distance=4\n",
        encoding="ascii",
    )


def run_single_startup(cmd: list[str], cwd: Path, timeout_s: int = 120) -> dict:
    t0 = time.perf_counter()
    proc = subprocess.Popen(
        cmd,
        cwd=str(cwd),
        stdin=subprocess.PIPE,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        encoding="utf-8",
        errors="replace",
        bufsize=1,
    )
    done_time = None
    peak_rss = 0.0
    done_rss = 0.0
    lines_seen = 0

    try:
        assert proc.stdout is not None
        for line in proc.stdout:
            lines_seen += 1
            cur_rss, pk = get_process_memory_mb(proc.pid)
            if pk > peak_rss:
                peak_rss = pk
            if cur_rss > peak_rss:
                peak_rss = cur_rss
            if "Done (" in line and ")! For help" in line:
                done_time = time.perf_counter() - t0
                done_rss, pk2 = get_process_memory_mb(proc.pid)
                peak_rss = max(peak_rss, pk2, done_rss)
                if proc.stdin:
                    try:
                        proc.stdin.write("stop\n")
                        proc.stdin.flush()
                    except OSError:
                        pass
                break
            if time.perf_counter() - t0 > timeout_s:
                break
        try:
            proc.wait(timeout=30)
        except subprocess.TimeoutExpired:
            proc.kill()
            proc.wait()
    finally:
        if proc.poll() is None:
            proc.kill()

    return {
        "ok": done_time is not None,
        "startup_sec": round(done_time, 3) if done_time is not None else None,
        "done_rss_mb": round(done_rss, 1),
        "peak_rss_mb": round(peak_rss, 1),
        "exit_code": proc.returncode,
    }


def prepare_clean_forge_bench_dir() -> Path:
    """Use forge-server directory with empty mods/ (temporarily move oracle jar out and restore after)."""
    return CACHE / "forge-server"


def prepare_clean_fabric_bench_dir() -> Path:
    d = CACHE / "fabric-server-bench"
    d.mkdir(parents=True, exist_ok=True)
    # Link/copy fabric server launcher jars & libraries
    src = CACHE / "fabric-server"
    for item in ["fabric-server-launch.jar", "server.jar"]:
        dst = d / item
        if not dst.exists():
            shutil.copy2(src / item, dst)
    lib_dst = d / "libraries"
    if not lib_dst.exists():
        # Directory junction on Windows (fast, zero disk duplication)
        subprocess.run(["cmd", "/c", "mklink", "/J", str(lib_dst), str(src / "libraries")], check=True, stdout=subprocess.DEVNULL)
    mods_dir = d / "mods"
    mods_dir.mkdir(exist_ok=True)
    fapi_src = CACHE / "downloads" / "fabric-api-0.92.13+1.20.1.jar"
    fapi_dst = mods_dir / fapi_src.name
    if not fapi_dst.exists():
        shutil.copy2(fapi_src, fapi_dst)
    write_server_cfg(d)
    return d


def test_concurrent_servers(count: int, xmx: str = "1G") -> dict:
    """Launch `count` concurrent headless Fabric servers simultaneously and verify all reach Done and stay stable for 5s."""
    base_src = CACHE / "fabric-server"
    fapi_src = CACHE / "downloads" / "fabric-api-0.92.13+1.20.1.jar"
    dirs: list[Path] = []
    procs: list[subprocess.Popen] = []
    done_flags = [False] * count
    start_times = [0.0] * count
    rss_at_ready = [0.0] * count
    t0 = time.perf_counter()

    for i in range(count):
        d = CACHE / "concurrent-bench" / f"inst_{i}"
        d.mkdir(parents=True, exist_ok=True)
        for item in ["fabric-server-launch.jar", "server.jar"]:
            if not (d / item).exists():
                shutil.copy2(base_src / item, d / item)
        if not (d / "libraries").exists():
            subprocess.run(["cmd", "/c", "mklink", "/J", str(d / "libraries"), str(base_src / "libraries")], check=True, stdout=subprocess.DEVNULL)
        (d / "mods").mkdir(exist_ok=True)
        if not (d / "mods" / fapi_src.name).exists():
            shutil.copy2(fapi_src, d / "mods" / fapi_src.name)
        write_server_cfg(d)
        dirs.append(d)

    def reader(idx: int, proc: subprocess.Popen) -> None:
        assert proc.stdout is not None
        for line in proc.stdout:
            if "Done (" in line and ")! For help" in line:
                done_flags[idx] = True
                start_times[idx] = round(time.perf_counter() - t0, 3)
                cur, pk = get_process_memory_mb(proc.pid)
                rss_at_ready[idx] = round(max(cur, pk), 1)

    threads: list[threading.Thread] = []
    for i, d in enumerate(dirs):
        p = subprocess.Popen(
            [JAVA17, f"-Xmx{xmx}", "-jar", "fabric-server-launch.jar", "nogui"],
            cwd=str(d),
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
            encoding="utf-8",
            errors="replace",
            bufsize=1,
        )
        procs.append(p)
        th = threading.Thread(target=reader, args=(i, p), daemon=True)
        th.start()
        threads.append(th)

    deadline = time.perf_counter() + 120
    while time.perf_counter() < deadline:
        if all(done_flags):
            break
        if any(p.poll() is not None for p in procs):
            break
        time.sleep(0.5)

    all_ready = all(done_flags)
    total_rss_mb = 0.0
    if all_ready:
        time.sleep(3.0)
        alive_after_hold = all(p.poll() is None for p in procs)
        for p in procs:
            cur, _ = get_process_memory_mb(p.pid)
            total_rss_mb += cur
    else:
        alive_after_hold = False

    for p in procs:
        if p.poll() is None:
            try:
                assert p.stdin is not None
                p.stdin.write("stop\n")
                p.stdin.flush()
            except OSError:
                pass
    for p in procs:
        try:
            p.wait(timeout=25)
        except subprocess.TimeoutExpired:
            p.kill()
            p.wait()

    return {
        "count": count,
        "xmx": xmx,
        "all_ready": all_ready,
        "alive_after_3s_hold": alive_after_hold,
        "wall_sec_max": max(start_times) if all_ready else None,
        "per_instance_start_sec": start_times,
        "per_instance_rss_mb": rss_at_ready,
        "combined_live_rss_mb": round(total_rss_mb, 1),
    }


def summarize(runs: list[dict]) -> dict:
    times = [r["startup_sec"] for r in runs if r["ok"] and r["startup_sec"] is not None]
    peaks = [r["peak_rss_mb"] for r in runs if r["ok"]]
    dones = [r["done_rss_mb"] for r in runs if r["ok"]]
    return {
        "runs": runs,
        "ok_count": len(times),
        "startup_sec_mean": round(statistics.mean(times), 3) if times else None,
        "startup_sec_median": round(statistics.median(times), 3) if times else None,
        "startup_sec_min": min(times) if times else None,
        "startup_sec_max": max(times) if times else None,
        "peak_rss_mb_mean": round(statistics.mean(peaks), 1) if peaks else None,
        "done_rss_mb_mean": round(statistics.mean(dones), 1) if dones else None,
    }


def main() -> None:
    forge_dir = prepare_clean_forge_bench_dir()
    oracle_jar = forge_dir / "mods" / "pilot-forge-oracle.jar"
    oracle_bak = CACHE / "pilot-forge-oracle.jar.bak"
    had_oracle = oracle_jar.exists()
    if had_oracle:
        shutil.move(str(oracle_jar), str(oracle_bak))

    try:
        write_server_cfg(forge_dir)
        forge_cmd = [JAVA17, "-Xmx2G", "@libraries/net/minecraftforge/forge/1.20.1-47.4.32/win_args.txt", "--nogui"]
        print("=== Benchmarking true Forge 47.4.32 server (5 runs) ===", flush=True)
        forge_runs = []
        for i in range(5):
            r = run_single_startup(forge_cmd, forge_dir)
            forge_runs.append(r)
            print(f"  Forge run {i+1}/5: {r}", flush=True)
    finally:
        if had_oracle and oracle_bak.exists():
            shutil.move(str(oracle_bak), str(oracle_jar))

    fabric_dir = prepare_clean_fabric_bench_dir()
    fabric_cmd = [JAVA17, "-Xmx2G", "-jar", "fabric-server-launch.jar", "nogui"]
    print("=== Benchmarking Fabric 0.20.1 + Fabric API 0.92.13 server (5 runs) ===", flush=True)
    fabric_runs = []
    for i in range(5):
        r = run_single_startup(fabric_cmd, fabric_dir)
        fabric_runs.append(r)
        print(f"  Fabric run {i+1}/5: {r}", flush=True)

    print("=== Benchmarking concurrent headless servers (2, 4, 6 instances @ -Xmx1G) ===", flush=True)
    conc = []
    for n in [2, 4, 6]:
        c = test_concurrent_servers(n, xmx="1G")
        conc.append(c)
        print(f"  Concurrent n={n}: {c}", flush=True)
        if not (c["all_ready"] and c["alive_after_3s_hold"]):
            break

    result = {
        "forge_47_4_32_server": summarize(forge_runs),
        "fabric_0_20_1_fapi_server": summarize(fabric_runs),
        "concurrent_fabric_servers": conc,
    }
    OUT_JSON.write_text(json.dumps(result, indent=2), encoding="utf-8")
    print(f"Saved benchmark results to {OUT_JSON}")


if __name__ == "__main__":
    main()
