"""Dump all ModLauncher-transformed vanilla & Forge classes from real Forge 47.4.32
(both dedicated server and client) using a non-invasive Java agent, and analyze every
launch-time bytecode change performed by real Forge.

Outputs:
  .cache/analysis/real-forge-server-classes.zip
  .cache/analysis/real-forge-client-classes.zip
  .cache/probe/real_forge_server_dump_summary.txt
  .cache/probe/real_forge_client_dump_summary.txt
  .cache/probe/real_forge_server_launch_diff.txt
  .cache/probe/real_forge_client_launch_diff.txt
  .cache/probe/real_forge_universal_launch_diff.txt
  .cache/probe/fml_modlauncher_refs.txt
"""

from __future__ import annotations

import json
import os
import shutil
import subprocess
import zipfile
from pathlib import Path

from env_utils import (
    default_low_priority,
    default_max_threads,
    find_jdk17,
    is_windows,
    java17_exe,
    javac17_exe,
    jvm_thread_limit_args,
    run_subprocess,
)

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT_ANALYSIS = CACHE / "analysis"
OUT_PROBE = CACHE / "probe"
BUILD_DIR = CACHE / "tools-build" / "forge-class-dumper"

MC_VERSION = "1.20.1"
FORGE_VERSION = "47.4.32"
FORGE_FULL = f"{MC_VERSION}-{FORGE_VERSION}"
MCP_VERSION = "1.20.1-20230612.114412"


def find_jar(root: Path, pattern: str) -> Path:
    hits = sorted(root.rglob(pattern))
    if not hits:
        raise FileNotFoundError(f"Missing jar matching {pattern} under {root}")
    return hits[-1]


def build_agent_and_analyzer() -> tuple[Path, Path, str]:
    BUILD_DIR.mkdir(parents=True, exist_ok=True)
    agent_classes = BUILD_DIR / "agent-classes"
    analyzer_classes = BUILD_DIR / "analyzer-classes"
    agent_classes.mkdir(parents=True, exist_ok=True)
    analyzer_classes.mkdir(parents=True, exist_ok=True)

    javac = javac17_exe()
    run_subprocess(
        [javac, "-encoding", "UTF-8", "-d", str(agent_classes), str(ROOT / "tools" / "java" / "ForgeClassDumpAgent.java")],
        check=True,
    )

    agent_jar = BUILD_DIR / "forge-class-dumper-agent.jar"
    manifest = "Manifest-Version: 1.0\nPremain-Class: ForgeClassDumpAgent\nCan-Redefine-Classes: false\nCan-Retransform-Classes: false\n"
    with zipfile.ZipFile(agent_jar, "w") as zf:
        zf.writestr("META-INF/MANIFEST.MF", manifest)
        for cls in sorted(agent_classes.rglob("*.class")):
            zf.write(cls, cls.relative_to(agent_classes).as_posix())

    forge_libs = CACHE / "forge-client" / "libraries"
    asm_cp = os.pathsep.join([
        str(find_jar(forge_libs, "asm-9.*.jar")),
        str(find_jar(forge_libs, "asm-tree-9.*.jar")),
        str(find_jar(forge_libs, "asm-commons-9.*.jar")),
    ])
    run_subprocess(
        [javac, "-encoding", "UTF-8", "-cp", asm_cp, "-d", str(analyzer_classes), str(ROOT / "tools" / "java" / "ForgeLaunchDiffAnalyzer.java")],
        check=True,
    )
    return agent_jar, analyzer_classes, asm_cp


def create_dir_link(link: Path, target: Path) -> None:
    if link.exists() or link.is_symlink():
        if link.is_symlink():
            link.unlink()
        elif link.is_dir():
            shutil.rmtree(link)
        else:
            link.unlink()
    if is_windows():
        subprocess.run(["cmd", "/c", "mklink", "/J", str(link), str(target.resolve())], check=True, capture_output=True)
    else:
        link.symlink_to(target.resolve())


def dump_real_forge_server(agent_jar: Path) -> Path:
    work_dir = CACHE / "forge-dump-server"
    work_dir.mkdir(parents=True, exist_ok=True)
    (work_dir / "mods").mkdir(exist_ok=True)
    (work_dir / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    create_dir_link(work_dir / "libraries", CACHE / "forge-server" / "libraries")

    out_zip = OUT_ANALYSIS / "real-forge-server-classes.zip"
    summary_txt = OUT_PROBE / "real_forge_server_dump_summary.txt"
    log_file = CACHE / "logs" / "forge_dump_server.log"
    log_file.parent.mkdir(parents=True, exist_ok=True)
    if out_zip.exists():
        out_zip.unlink()

    srg_jar = CACHE / "forge-server" / "libraries" / "net" / "minecraft" / "server" / MCP_VERSION / f"server-{MCP_VERSION}-srg.jar"
    forge_jar = CACHE / "forge-server" / "libraries" / "net" / "minecraftforge" / "forge" / FORGE_FULL / f"forge-{FORGE_FULL}-server.jar"
    univ_jar = CACHE / "forge-server" / "libraries" / "net" / "minecraftforge" / "forge" / FORGE_FULL / f"forge-{FORGE_FULL}-universal.jar"
    args_file = "win_args.txt" if is_windows() else "unix_args.txt"

    cmd = [
        java17_exe(),
        "-Xmx2G",
        *jvm_thread_limit_args(default_max_threads()),
        f"-javaagent:{agent_jar}",
        f"-Dartynis.dump.out={out_zip}",
        f"-Dartynis.dump.summary={summary_txt}",
        "-Dartynis.dump.trigger=net/minecraft/server/Main",
        f"-Dartynis.dump.jars={os.pathsep.join([str(srg_jar), str(forge_jar), str(univ_jar)])}",
        "-Dartynis.dump.prefixes=net/minecraft/,com/mojang/,net/minecraftforge/",
        f"@libraries/net/minecraftforge/forge/{FORGE_FULL}/{args_file}",
        "--initSettings",
    ]
    with log_file.open("w", encoding="utf-8", errors="replace") as lf:
        proc = run_subprocess(cmd, cwd=work_dir, stdout=lf, stderr=subprocess.STDOUT, timeout=180, low_priority=default_low_priority())

    if not out_zip.exists():
        tail = log_file.read_text(encoding="utf-8", errors="replace")[-3000:]
        raise RuntimeError(f"Real Forge server dump failed (exit={proc.returncode}):\n{tail}")
    print(f"[dump] Real Forge server dump exit={proc.returncode}, size={out_zip.stat().st_size} bytes")
    print(summary_txt.read_text(encoding="utf-8")[:600])
    return out_zip


def dump_real_forge_client(agent_jar: Path) -> Path:
    work_dir = CACHE / "forge-dump-client"
    work_dir.mkdir(parents=True, exist_ok=True)
    (work_dir / "mods").mkdir(exist_ok=True)
    cfg_dir = work_dir / "config"
    cfg_dir.mkdir(exist_ok=True)
    # Disable early GLFW splash window so ModLauncher proceeds straight to net.minecraft.client.main.Main
    (cfg_dir / "fml.toml").write_text("earlyWindowControl = false\n", encoding="utf-8")

    out_zip = OUT_ANALYSIS / "real-forge-client-classes.zip"
    summary_txt = OUT_PROBE / "real_forge_client_dump_summary.txt"
    log_file = CACHE / "logs" / "forge_dump_client.log"
    if out_zip.exists():
        out_zip.unlink()

    meta = json.loads((CACHE / "client_launch_meta.json").read_text(encoding="utf-8"))
    fver_json = (
        CACHE / "forge-client" / "versions" / f"{MC_VERSION}-forge-{FORGE_VERSION}"
        / f"{MC_VERSION}-forge-{FORGE_VERSION}.json"
    )
    fmeta = json.loads(fver_json.read_text(encoding="utf-8"))
    libs_dir = CACHE / "forge-client" / "libraries"

    # Build Forge client classpath (Forge libraries + vanilla client libs)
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

    game_args: list[str] = []
    for item in fmeta.get("arguments", {}).get("game", []):
        if isinstance(item, str):
            game_args.append(item)
    # Intentionally omit --version and --accessToken so client Main exits immediately after ModuleClassLoader loads it

    srg_jar = libs_dir / "net" / "minecraft" / "client" / MCP_VERSION / f"client-{MCP_VERSION}-srg.jar"
    forge_jar = libs_dir / "net" / "minecraftforge" / "forge" / FORGE_FULL / f"forge-{FORGE_FULL}-client.jar"
    univ_jar = libs_dir / "net" / "minecraftforge" / "forge" / FORGE_FULL / f"forge-{FORGE_FULL}-universal.jar"

    cmd = [
        java17_exe(),
        "-Xmx2G",
        *jvm_thread_limit_args(default_max_threads()),
        "-Djava.awt.headless=true",
        f"-Djava.library.path={meta['natives_dir']}",
        f"-javaagent:{agent_jar}",
        f"-Dartynis.dump.out={out_zip}",
        f"-Dartynis.dump.summary={summary_txt}",
        "-Dartynis.dump.trigger=net/minecraft/client/main/Main",
        f"-Dartynis.dump.jars={os.pathsep.join([str(srg_jar), str(forge_jar), str(univ_jar)])}",
        "-Dartynis.dump.prefixes=net/minecraft/,com/mojang/,net/minecraftforge/",
        *jvm_args,
        "-cp", os.pathsep.join(cp_entries),
        fmeta["mainClass"],
        *game_args,
        "--gameDir", str(work_dir),
    ]
    with log_file.open("w", encoding="utf-8", errors="replace") as lf:
        proc = run_subprocess(cmd, cwd=work_dir, stdout=lf, stderr=subprocess.STDOUT, timeout=180, low_priority=default_low_priority())

    if not out_zip.exists():
        tail = log_file.read_text(encoding="utf-8", errors="replace")[-3000:]
        raise RuntimeError(f"Real Forge client dump failed (exit={proc.returncode}):\n{tail}")
    print(f"[dump] Real Forge client dump exit={proc.returncode}, size={out_zip.stat().st_size} bytes")
    print(summary_txt.read_text(encoding="utf-8")[:600])
    return out_zip


def main() -> None:
    OUT_ANALYSIS.mkdir(parents=True, exist_ok=True)
    OUT_PROBE.mkdir(parents=True, exist_ok=True)
    agent_jar, analyzer_classes, asm_cp = build_agent_and_analyzer()

    cp = f"{analyzer_classes}{os.pathsep}{asm_cp}"
    java = java17_exe()
    srv_libs = CACHE / "forge-server" / "libraries"
    cli_libs = CACHE / "forge-client" / "libraries"
    srv_forge_jar = srv_libs / "net" / "minecraftforge" / "forge" / FORGE_FULL / f"forge-{FORGE_FULL}-server.jar"
    srv_srg_jar = srv_libs / "net" / "minecraft" / "server" / MCP_VERSION / f"server-{MCP_VERSION}-srg.jar"
    cli_forge_jar = cli_libs / "net" / "minecraftforge" / "forge" / FORGE_FULL / f"forge-{FORGE_FULL}-client.jar"
    cli_srg_jar = cli_libs / "net" / "minecraft" / "client" / MCP_VERSION / f"client-{MCP_VERSION}-srg.jar"
    univ_jar = CACHE / "downloads" / f"forge-{FORGE_FULL}-universal.jar"

    # Always scan FML / EventBus / Forge universal refs first
    scan_jars = [
        cli_libs / "net" / "minecraftforge" / "fmlcore" / FORGE_FULL / f"fmlcore-{FORGE_FULL}.jar",
        cli_libs / "net" / "minecraftforge" / "fmlloader" / FORGE_FULL / f"fmlloader-{FORGE_FULL}.jar",
        cli_libs / "net" / "minecraftforge" / "javafmllanguage" / FORGE_FULL / f"javafmllanguage-{FORGE_FULL}.jar",
        cli_libs / "net" / "minecraftforge" / "lowcodelanguage" / FORGE_FULL / f"lowcodelanguage-{FORGE_FULL}.jar",
        cli_libs / "net" / "minecraftforge" / "mclanguage" / FORGE_FULL / f"mclanguage-{FORGE_FULL}.jar",
        cli_libs / "net" / "minecraftforge" / "eventbus" / "6.2.33" / "eventbus-6.2.33.jar",
        univ_jar,
    ]
    run_subprocess(
        [java, "-cp", cp, "ForgeLaunchDiffAnalyzer", "scan-refs",
         str(OUT_PROBE / "fml_modlauncher_refs.txt"), *[str(j) for j in scan_jars]],
        check=True,
    )

    errors: list[str] = []

    try:
        server_zip = dump_real_forge_server(agent_jar)
        run_subprocess(
            [java, "-cp", cp, "ForgeLaunchDiffAnalyzer", "diff",
             str(server_zip), str(OUT_PROBE / "real_forge_server_launch_diff.txt"), "net/minecraft/",
             str(srv_forge_jar), str(srv_srg_jar)],
            check=True,
        )
        run_subprocess(
            [java, "-cp", cp, "ForgeLaunchDiffAnalyzer", "diff",
             str(server_zip), str(OUT_PROBE / "real_forge_server_mojang_launch_diff.txt"), "com/mojang/",
             str(srv_forge_jar), str(srv_srg_jar)],
            check=True,
        )
    except Exception as exc:
        errors.append(f"server dump failed: {exc}")
        print(f"[ERROR] {exc}", flush=True)

    try:
        client_zip = dump_real_forge_client(agent_jar)
        run_subprocess(
            [java, "-cp", cp, "ForgeLaunchDiffAnalyzer", "diff",
             str(client_zip), str(OUT_PROBE / "real_forge_client_launch_diff.txt"), "net/minecraft/",
             str(cli_forge_jar), str(cli_srg_jar)],
            check=True,
        )
        run_subprocess(
            [java, "-cp", cp, "ForgeLaunchDiffAnalyzer", "diff",
             str(client_zip), str(OUT_PROBE / "real_forge_client_mojang_launch_diff.txt"), "com/mojang/",
             str(cli_forge_jar), str(cli_srg_jar)],
            check=True,
        )
        run_subprocess(
            [java, "-cp", cp, "ForgeLaunchDiffAnalyzer", "diff",
             str(client_zip), str(OUT_PROBE / "real_forge_universal_launch_diff.txt"), "net/minecraftforge/",
             str(univ_jar)],
            check=True,
        )
    except Exception as exc:
        errors.append(f"client dump failed: {exc}")
        print(f"[ERROR] {exc}", flush=True)

    if errors:
        raise RuntimeError("; ".join(errors))


if __name__ == "__main__":
    main()
