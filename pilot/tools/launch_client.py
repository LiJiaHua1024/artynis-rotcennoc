"""Launch real Forge 47.4.32 client or real Fabric 0.20.1 client (production Intermediary)
for automated S5 and Part 3 testing."""

from __future__ import annotations

import argparse
import json
import os
import shutil
import subprocess
import sys
from pathlib import Path

JAVA17 = r"C:\Program Files\Java\jdk-17\bin\java.exe"
CACHE = Path(r"e:\artynis-rotcennoc\pilot\.cache")
META = json.loads((CACHE / "client_launch_meta.json").read_text(encoding="utf-8"))


def build_forge_client_cmd(game_dir: Path, jvm_props: list[str]) -> list[str]:
    forge_cli = CACHE / "forge-client"
    forge_libs = forge_cli / "libraries"
    fver_json = forge_cli / "versions" / "1.20.1-forge-47.4.32" / "1.20.1-forge-47.4.32.json"
    fmeta = json.loads(fver_json.read_text(encoding="utf-8"))

    # Deduplicate classpath entries by maven group:artifact (prefer Forge version over MC version)
    cp_entries: list[str] = []
    seen: set[str] = set()
    for p in META["forge_extra_libs"]:
        if Path(p).exists() and p not in seen:
            seen.add(p)
            cp_entries.append(p)
    for p in META["mc_libs"]:
        if Path(p).exists() and p not in seen:
            # Skip older ASM if Forge ships ASM 9.9.1
            if "\\org\\ow2\\asm\\" in p and "9.9.1" not in p:
                continue
            seen.add(p)
            cp_entries.append(p)

    # Also ensure client-1.20.1-...-extra.jar etc. are not missed, and check fmeta jvm args
    natives_dir = META["natives_dir"]
    subs = {
        "${library_directory}": str(forge_libs),
        "${classpath_separator}": ";",
        "${version_name}": "1.20.1-forge-47.4.32",
        "${natives_directory}": natives_dir,
        "${launcher_name}": "pilot",
        "${launcher_version}": "0.1",
        "${classpath}": ";".join(cp_entries),
        "${auth_player_name}": "PilotClient",
        "${game_directory}": str(game_dir),
        "${assets_root}": META["assets_dir"],
        "${assets_index_name}": META["asset_index"],
        "${auth_uuid}": "00000000000030009000000000000001",
        "${auth_access_token}": "0",
        "${user_type}": "legacy",
        "${version_type}": "release",
    }

    def expand(s: str) -> str:
        for k, v in subs.items():
            s = s.replace(k, v)
        return s

    cmd = [JAVA17, "-Xmx2G", f"-Djava.library.path={natives_dir}"]
    cmd.extend(jvm_props)

    # Forge JVM args (includes -p module path, --add-modules, --add-opens, -DignoreList, -DmergeModules)
    for arg in fmeta.get("arguments", {}).get("jvm", []):
        if isinstance(arg, str):
            cmd.append(expand(arg))

    cmd.extend(["-cp", ";".join(cp_entries)])
    cmd.append(fmeta["mainClass"])

    # Standard MC game args + Forge game args
    cmd.extend([
        "--username", "PilotClient",
        "--version", "1.20.1-forge-47.4.32",
        "--gameDir", str(game_dir),
        "--assetsDir", META["assets_dir"],
        "--assetIndex", META["asset_index"],
        "--uuid", "00000000000030009000000000000001",
        "--accessToken", "0",
        "--userType", "legacy",
        "--versionType", "release",
        "--width", "854",
        "--height", "480",
    ])
    for arg in fmeta.get("arguments", {}).get("game", []):
        if isinstance(arg, str):
            cmd.append(expand(arg))
    return cmd


def build_fabric_client_cmd(game_dir: Path, jvm_props: list[str]) -> list[str]:
    fabric_cli = CACHE / "fabric-client"
    fver_json = fabric_cli / "versions" / "fabric-loader-0.20.1-1.20.1" / "fabric-loader-0.20.1-1.20.1.json"
    fmeta = json.loads(fver_json.read_text(encoding="utf-8"))

    # Collect Fabric libraries from fabric-server/libraries or fabric-client/libraries
    cp_entries: list[str] = []
    seen: set[str] = set()
    for lib in fmeta["libraries"]:
        parts = lib["name"].split(":")
        g, a, v = parts[0].replace(".", os.sep), parts[1], parts[2]
        rel = Path(g) / a / v / f"{a}-{v}.jar"
        cand = fabric_cli / "libraries" / rel
        if not cand.exists():
            cand = CACHE / "fabric-server" / "libraries" / rel
        if not cand.exists():
            raise FileNotFoundError(f"Missing Fabric library: {rel}")
        s = str(cand)
        if s not in seen:
            seen.add(s)
            cp_entries.append(s)

    for p in META["mc_libs"]:
        if Path(p).exists() and p not in seen:
            if "\\org\\ow2\\asm\\" in p:
                continue  # Fabric ships ASM 9.10.1
            seen.add(p)
            cp_entries.append(p)

    cp_entries.append(META["client_jar"])

    natives_dir = META["natives_dir"]
    cmd = [
        JAVA17,
        "-Xmx3G",
        f"-Djava.library.path={natives_dir}",
        "-DFabricMcEmu= net.minecraft.client.main.Main ",
    ]
    cmd.extend(jvm_props)
    cmd.extend(["-cp", ";".join(cp_entries), fmeta["mainClass"]])
    cmd.extend([
        "--username", "PilotClient",
        "--version", "fabric-loader-0.20.1-1.20.1",
        "--gameDir", str(game_dir),
        "--assetsDir", META["assets_dir"],
        "--assetIndex", META["asset_index"],
        "--uuid", "00000000000030009000000000000001",
        "--accessToken", "0",
        "--userType", "legacy",
        "--versionType", "release",
        "--width", "854",
        "--height", "480",
    ])
    return cmd


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("loader", choices=["forge", "fabric"])
    parser.add_argument("--game-dir", required=True)
    parser.add_argument("--prop", action="append", default=[], help="Extra -D key=val properties")
    parser.add_argument("--timeout", type=int, default=180)
    parser.add_argument("--log-file", default="")
    args = parser.parse_args()

    game_dir = Path(args.game_dir)
    game_dir.mkdir(parents=True, exist_ok=True)
    opts = game_dir / "options.txt"
    if not opts.exists():
        opts.write_text(
            "onboardAccessibility:false\n"
            "soundCategory_master:0.0\n"
            "tutorialStep:none\n"
            "pauseOnLostFocus:false\n",
            encoding="utf-8",
        )
    jvm_props = [f"-D{p}" for p in args.prop]

    cmd = build_forge_client_cmd(game_dir, jvm_props) if args.loader == "forge" else build_fabric_client_cmd(game_dir, jvm_props)
    print(f"Launching {args.loader} client in {game_dir} (timeout={args.timeout}s)...", flush=True)
    if args.log_file:
        log_path = Path(args.log_file)
        log_path.parent.mkdir(parents=True, exist_ok=True)
        with log_path.open("w", encoding="utf-8", errors="replace") as lf:
            proc = subprocess.run(cmd, cwd=str(game_dir), stdout=lf, stderr=subprocess.STDOUT, timeout=args.timeout)
    else:
        proc = subprocess.run(cmd, cwd=str(game_dir), timeout=args.timeout)
    print(f"Client exited with code {proc.returncode}", flush=True)
    sys.exit(proc.returncode)


if __name__ == "__main__":
    main()
