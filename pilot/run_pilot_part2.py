"""One-command reproducible runner for tasks/01-pilot.md Part 2:
Runs True Forge 47.4.32 (S1-S5) and Fabric 0.20.1 + Fabric API 0.92.13 under
both Replace (game_transformer + pre_apply) and Insert modes on S1-S5.

Usage:
    uv run --project pilot/tools python pilot/run_pilot_part2.py
"""

from __future__ import annotations

import json
import re
import shutil
import subprocess
import sys
from pathlib import Path

JAVA17 = r"C:\Program Files\Java\jdk-17\bin\java.exe"
ROOT = Path(r"e:\artynis-rotcennoc")
CACHE = ROOT / "pilot" / ".cache"
FABRIC_PILOT_JAR = ROOT / "pilot" / "fabric-pilot" / "build" / "libs" / "pilot-fabric-0.1.0.jar"
FORGE_ORACLE_JAR = ROOT / "pilot" / "forge-oracle" / "build" / "libs" / "pilot-forge-oracle.jar"
FABRIC_API_JAR = CACHE / "downloads" / "fabric-api-0.92.13+1.20.1.jar"
LAUNCH_CLIENT = ROOT / "pilot" / "tools" / "launch_client.py"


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
        "spawn-npcs=false\n",
        encoding="ascii",
    )


def prepare_fabric_server_run_dir() -> Path:
    d = CACHE / "fabric-server-pilot"
    d.mkdir(parents=True, exist_ok=True)
    src = CACHE / "fabric-server"
    for item in ["fabric-server-launch.jar", "server.jar"]:
        if not (d / item).exists():
            shutil.copy2(src / item, d / item)
    if not (d / "libraries").exists():
        subprocess.run(["cmd", "/c", "mklink", "/J", str(d / "libraries"), str(src / "libraries")], check=True, stdout=subprocess.DEVNULL)
    mods = d / "mods"
    mods.mkdir(exist_ok=True)
    for f in mods.glob("*.jar"):
        f.unlink()
    shutil.copy2(FABRIC_API_JAR, mods / FABRIC_API_JAR.name)
    shutil.copy2(FABRIC_PILOT_JAR, mods / FABRIC_PILOT_JAR.name)
    write_server_cfg(d)
    return d


def prepare_fabric_client_run_dir(name: str = "fabric-client-pilot") -> Path:
    d = CACHE / name
    d.mkdir(parents=True, exist_ok=True)
    mods = d / "mods"
    mods.mkdir(exist_ok=True)
    for f in mods.glob("*.jar"):
        f.unlink()
    shutil.copy2(FABRIC_API_JAR, mods / FABRIC_API_JAR.name)
    shutil.copy2(FABRIC_PILOT_JAR, mods / FABRIC_PILOT_JAR.name)
    return d


def extract_key_error(log_text: str) -> str:
    lines = log_text.splitlines()
    for i, line in enumerate(lines):
        if any(k in line for k in [
            "InvalidInjectionException",
            "InvalidMixinException",
            "MixinTransformerError",
            "MixinApplyError",
            "VerifyError",
            "IncompatibleClassChangeError",
            "NoSuchMethodError",
            "Failed to install",
        ]):
            snippet = "\n".join(lines[i : min(len(lines), i + 12)])
            return snippet
    return "\n".join(lines[-20:])


def run_fabric_server(mode: str, samples: str, hook: str, tag: str) -> dict:
    run_dir = prepare_fabric_server_run_dir()
    out_json = CACHE / f"part2_{tag}.json"
    log_path = CACHE / f"part2_{tag}.log"
    if out_json.exists():
        out_json.unlink()

    cmd = [
        JAVA17, "-Xmx2G",
        f"-Dpilot.mode={mode}",
        f"-Dpilot.replace.hook={hook}",
        f"-Dpilot.samples={samples}",
        "-Dpilot.run.side=server",
        f"-Dpilot.out={out_json}",
        "-jar", "fabric-server-launch.jar", "nogui",
    ]
    print(f"[RUN] fabric server {tag}: mode={mode} hook={hook} samples={samples}", flush=True)
    with log_path.open("w", encoding="utf-8", errors="replace") as lf:
        proc = subprocess.run(cmd, cwd=str(run_dir), stdout=lf, stderr=subprocess.STDOUT, timeout=120)
    log_text = log_path.read_text(encoding="utf-8", errors="replace")
    result = json.loads(out_json.read_text(encoding="utf-8")) if out_json.exists() else None
    return {
        "exit_code": proc.returncode,
        "result": result,
        "log_file": str(log_path),
        "key_error": "" if (result and not result.get("error")) else extract_key_error(log_text),
    }


def run_fabric_client(mode: str, samples: str, hook: str, tag: str) -> dict:
    run_dir = prepare_fabric_client_run_dir()
    out_json = CACHE / f"part2_{tag}.json"
    log_path = CACHE / f"part2_{tag}.log"
    if out_json.exists():
        out_json.unlink()

    cmd = [
        sys.executable, str(LAUNCH_CLIENT), "fabric",
        "--game-dir", str(run_dir),
        "--prop", f"pilot.mode={mode}",
        "--prop", f"pilot.replace.hook={hook}",
        "--prop", f"pilot.samples={samples}",
        "--prop", "pilot.run.side=client",
        "--prop", f"pilot.out={out_json}",
        "--timeout", "120",
        "--log-file", str(log_path),
    ]
    print(f"[RUN] fabric client {tag}: mode={mode} hook={hook} samples={samples}", flush=True)
    proc = subprocess.run(cmd, cwd=str(ROOT), timeout=135)
    log_text = log_path.read_text(encoding="utf-8", errors="replace") if log_path.exists() else ""
    result = json.loads(out_json.read_text(encoding="utf-8")) if out_json.exists() else None
    return {
        "exit_code": proc.returncode,
        "result": result,
        "log_file": str(log_path),
        "key_error": "" if (result and not result.get("error")) else extract_key_error(log_text),
    }


def run_true_forge() -> dict:
    # Server S1-S4
    srv = CACHE / "forge-server"
    (srv / "mods").mkdir(exist_ok=True)
    shutil.copy2(FORGE_ORACLE_JAR, srv / "mods" / FORGE_ORACLE_JAR.name)
    write_server_cfg(srv)
    srv_out = CACHE / "part2_forge_server.json"
    srv_log = CACHE / "part2_forge_server.log"
    if srv_out.exists():
        srv_out.unlink()
    print("[RUN] true Forge 47.4.32 server (S1-S4)", flush=True)
    with srv_log.open("w", encoding="utf-8", errors="replace") as lf:
        p1 = subprocess.run(
            [JAVA17, "-Xmx2G", "-Dpilot.oracle.mode=server", f"-Dpilot.oracle.out={srv_out}",
             "@libraries/net/minecraftforge/forge/1.20.1-47.4.32/win_args.txt", "--nogui"],
            cwd=str(srv), stdout=lf, stderr=subprocess.STDOUT, timeout=120,
        )

    # Client S5
    cli = CACHE / "forge-client-run"
    (cli / "mods").mkdir(parents=True, exist_ok=True)
    shutil.copy2(FORGE_ORACLE_JAR, cli / "mods" / FORGE_ORACLE_JAR.name)
    cli_out = CACHE / "part2_forge_client.json"
    cli_log = CACHE / "part2_forge_client.log"
    if cli_out.exists():
        cli_out.unlink()
    print("[RUN] true Forge 47.4.32 client (S5)", flush=True)
    p2 = subprocess.run(
        [sys.executable, str(LAUNCH_CLIENT), "forge",
         "--game-dir", str(cli),
         "--prop", "pilot.oracle.mode=client",
         "--prop", f"pilot.oracle.out={cli_out}",
         "--timeout", "120",
         "--log-file", str(cli_log)],
        cwd=str(ROOT), timeout=135,
    )
    return {
        "server_exit": p1.returncode,
        "server": json.loads(srv_out.read_text(encoding="utf-8")) if srv_out.exists() else None,
        "client_exit": p2.returncode,
        "client": json.loads(cli_out.read_text(encoding="utf-8")) if cli_out.exists() else None,
    }


def main() -> None:
    if not FABRIC_PILOT_JAR.exists():
        raise FileNotFoundError(f"Missing {FABRIC_PILOT_JAR}; build pilot/fabric-pilot first.")
    if not FORGE_ORACLE_JAR.exists():
        raise FileNotFoundError(f"Missing {FORGE_ORACLE_JAR}; build pilot/forge-oracle first.")

    summary: dict = {}
    summary["true_forge"] = run_true_forge()

    # Replace mode (Candidate Hook #2: GameTransformer before Mixin)
    summary["replace_gt_s134"] = run_fabric_server("replace", "S1,S3,S4", "game_transformer", "replace_gt_s134")
    summary["replace_gt_s2"] = run_fabric_server("replace", "S2", "game_transformer", "replace_gt_s2")
    summary["replace_gt_s5"] = run_fabric_client("replace", "S5", "game_transformer", "replace_gt_s5")

    # Replace mode (Candidate Hook #1: IMixinConfigPlugin.preApply comparison)
    summary["replace_pa_s134"] = run_fabric_server("replace", "S1,S3,S4", "pre_apply", "replace_pa_s134")
    summary["replace_pa_s2"] = run_fabric_server("replace", "S2", "pre_apply", "replace_pa_s2")
    summary["replace_pa_s5"] = run_fabric_client("replace", "S5", "pre_apply", "replace_pa_s5")

    # Insert mode (Pure Mixin)
    summary["insert_s124"] = run_fabric_server("insert", "S1,S2,S4", "game_transformer", "insert_s124")
    summary["insert_s3"] = run_fabric_server("insert", "S3", "game_transformer", "insert_s3")
    summary["insert_s5"] = run_fabric_client("insert", "S5", "game_transformer", "insert_s5")

    out_path = CACHE / "part2_results.json"
    out_path.write_text(json.dumps(summary, indent=2, ensure_ascii=False), encoding="utf-8")

    def passed(entry: dict | None, key: str) -> bool:
        if not entry:
            return False
        res = entry.get("result") if "result" in entry else entry
        if not isinstance(res, dict):
            return False
        return bool(res.get(key, {}).get("pass", False))

    print("\n================ PART 2 MATRIX ================")
    print(f"{'Sample':<8} | {'True Forge':<10} | {'Replace(GT)':<12} | {'Replace(PA)':<12} | {'Insert':<10}")
    print("-" * 64)
    rows = [
        ("S1", passed(summary["true_forge"]["server"], "S1"), passed(summary["replace_gt_s134"], "S1"), passed(summary["replace_pa_s134"], "S1"), passed(summary["insert_s124"], "S1")),
        ("S2", passed(summary["true_forge"]["server"], "S2"), passed(summary["replace_gt_s2"], "S2"), passed(summary["replace_pa_s2"], "S2"), passed(summary["insert_s124"], "S2")),
        ("S3", passed(summary["true_forge"]["server"], "S3"), passed(summary["replace_gt_s134"], "S3"), passed(summary["replace_pa_s134"], "S3"), passed(summary["insert_s3"], "S3")),
        ("S4", passed(summary["true_forge"]["server"], "S4"), passed(summary["replace_gt_s134"], "S4"), passed(summary["replace_pa_s134"], "S4"), passed(summary["insert_s124"], "S4")),
        ("S5", passed(summary["true_forge"]["client"], "S5"), passed(summary["replace_gt_s5"], "S5"), passed(summary["replace_pa_s5"], "S5"), passed(summary["insert_s5"], "S5")),
    ]
    for name, tf, rgt, rpa, ins in rows:
        print(f"{name:<8} | {('PASS' if tf else 'FAIL'):<10} | {('PASS' if rgt else 'FAIL'):<12} | {('PASS' if rpa else 'FAIL'):<12} | {('PASS' if ins else 'FAIL'):<10}")
    print("===============================================")
    print(f"Full results saved to {out_path}")


if __name__ == "__main__":
    main()
