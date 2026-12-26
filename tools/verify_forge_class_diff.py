"""Task 05 Criterion 1 end-to-end verifier:
Exports all loaded/transformed vanilla classes from real Forge 47.4.32 (client + server)
AND all pre-Mixin vanilla classes from Fabric + ArtynisPatchInstaller (client + server),
then compares every class via PreMixinForgeComparator to verify that remaining diffs belong
strictly to patches/conflicts.json.
"""

from __future__ import annotations

import argparse
import os
import shutil
import subprocess
import sys
from pathlib import Path

from env_utils import (
    default_low_priority,
    default_max_threads,
    java17_exe,
    javac17_exe,
    jvm_thread_limit_args,
    run_subprocess,
)
from verify_bytecode import build_fabric_client_classpath
from verify_fabric_api import get_fabric_classpath

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT_ANALYSIS = CACHE / "analysis"
OUT_PROBE = CACHE / "probe"
BUILD_DIR = CACHE / "tools-build" / "premixin-comparator"
FABRIC_API_JAR = CACHE / "downloads" / "fabric-api-0.92.13+1.20.1.jar"
KERNEL_JAR = ROOT / "kernel" / "build" / "libs" / "artynis-rotcennoc-kernel-0.1.0.jar"
PATCHES_JAR = ROOT / "patches" / "build" / "libs" / "artynis-rotcennoc-patches-0.1.0.jar"

MC_VERSION = "1.20.1"
FORGE_VERSION = "47.4.32"
FORGE_FULL = f"{MC_VERSION}-{FORGE_VERSION}"
MCP_VERSION = "1.20.1-20230612.114412"


def find_jar(roots: list[Path], pattern: str) -> str:
    for root in roots:
        if not root.exists():
            continue
        hits = sorted(root.rglob(pattern))
        if hits:
            return str(hits[-1])
    raise FileNotFoundError(f"Missing jar matching {pattern} under {[str(r) for r in roots]}")


def stage_mods(run_dir: Path) -> None:
    mods_dir = run_dir / "mods"
    mods_dir.mkdir(parents=True, exist_ok=True)
    for f in mods_dir.glob("*.jar"):
        f.unlink()
    shutil.copy2(FABRIC_API_JAR, mods_dir / FABRIC_API_JAR.name)
    shutil.copy2(KERNEL_JAR, mods_dir / KERNEL_JAR.name)
    shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)


def dump_our_premixin_client(max_threads: int, low_priority: bool) -> Path:
    run_dir = CACHE / "premixin-dump-client"
    stage_mods(run_dir)
    out_zip = OUT_ANALYSIS / "our-premixin-client-classes.zip"
    log_file = CACHE / "logs" / "premixin_dump_client.log"
    log_file.parent.mkdir(parents=True, exist_ok=True)
    if out_zip.exists():
        out_zip.unlink()

    cp_entries, main_class, meta = build_fabric_client_classpath()
    cmd = [
        java17_exe(),
        "-Xmx3G",
        *jvm_thread_limit_args(max_threads),
        "-Djava.awt.headless=true",
        f"-Djava.library.path={meta['natives_dir']}",
        "-DFabricMcEmu= net.minecraft.client.main.Main ",
        f"-Dartynis.cache.dir={CACHE}",
        f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
        f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
        f"-Dartynis.dump.premixin.out={out_zip}",
        "-Dartynis.dump.premixin.exit=true",
        "-cp", os.pathsep.join(cp_entries),
        main_class,
        "--username", "ArtynisDump",
        "--version", "fabric-loader-0.20.1-1.20.1",
        "--gameDir", str(run_dir),
        "--assetsDir", meta["assets_dir"],
        "--assetIndex", meta["asset_index"],
        "--uuid", "00000000000030009000000000000001",
        "--accessToken", "0",
        "--userType", "legacy",
        "--versionType", "release",
    ]
    with log_file.open("w", encoding="utf-8", errors="replace") as lf:
        proc = run_subprocess(cmd, cwd=run_dir, stdout=lf, stderr=subprocess.STDOUT, timeout=180, low_priority=low_priority)
    if proc.returncode != 0 or not out_zip.exists():
        tail = log_file.read_text(encoding="utf-8", errors="replace")[-3000:]
        raise RuntimeError(f"Fabric client pre-Mixin dump failed (exit={proc.returncode}):\n{tail}")
    print(f"[premixin-dump] client dumped -> {out_zip} ({out_zip.stat().st_size} bytes)")
    return out_zip


def dump_our_premixin_server(max_threads: int, low_priority: bool) -> Path:
    run_dir = CACHE / "premixin-dump-server"
    stage_mods(run_dir)
    (run_dir / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    out_zip = OUT_ANALYSIS / "our-premixin-server-classes.zip"
    log_file = CACHE / "logs" / "premixin_dump_server.log"
    log_file.parent.mkdir(parents=True, exist_ok=True)
    if out_zip.exists():
        out_zip.unlink()

    cp_entries, _meta = get_fabric_classpath("server")
    cmd = [
        java17_exe(),
        "-Xmx2G",
        *jvm_thread_limit_args(max_threads),
        f"-Dartynis.cache.dir={CACHE}",
        f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
        f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
        f"-Dartynis.dump.premixin.out={out_zip}",
        "-Dartynis.dump.premixin.exit=true",
        "-cp", os.pathsep.join(cp_entries),
        "net.fabricmc.loader.impl.launch.knot.KnotServer",
        "nogui",
    ]
    with log_file.open("w", encoding="utf-8", errors="replace") as lf:
        proc = run_subprocess(cmd, cwd=run_dir, stdout=lf, stderr=subprocess.STDOUT, timeout=180, low_priority=low_priority)
    if proc.returncode != 0 or not out_zip.exists():
        tail = log_file.read_text(encoding="utf-8", errors="replace")[-3000:]
        raise RuntimeError(f"Fabric server pre-Mixin dump failed (exit={proc.returncode}):\n{tail}")
    print(f"[premixin-dump] server dumped -> {out_zip} ({out_zip.stat().st_size} bytes)")
    return out_zip


def compile_comparator() -> str:
    search_roots = [CACHE / "forge-client" / "libraries", CACHE / "forge-server" / "libraries", CACHE / "mc-client-libs"]
    cp_jars = [
        find_jar(search_roots, "asm-9.*.jar"),
        find_jar(search_roots, "asm-tree-9.*.jar"),
        find_jar(search_roots, "asm-commons-9.*.jar"),
        find_jar(search_roots, "gson-*.jar"),
    ]
    cp = os.pathsep.join(cp_jars)
    BUILD_DIR.mkdir(parents=True, exist_ok=True)
    run_subprocess(
        [javac17_exe(), "-encoding", "UTF-8", "-cp", cp, "-d", str(BUILD_DIR),
         str(ROOT / "tools" / "java" / "PreMixinForgeComparator.java")],
        check=True,
    )
    return f"{BUILD_DIR}{os.pathsep}{cp}"


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--skip-real-forge-dump", action="store_true", default=False)
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    args = parser.parse_args()

    if not KERNEL_JAR.exists() or not PATCHES_JAR.exists():
        raise FileNotFoundError(f"Missing built jars: {KERNEL_JAR} / {PATCHES_JAR}")

    real_cli_zip = OUT_ANALYSIS / "real-forge-client-classes.zip"
    real_srv_zip = OUT_ANALYSIS / "real-forge-server-classes.zip"
    if not args.skip_real_forge_dump or not real_cli_zip.exists() or not real_srv_zip.exists():
        import dump_real_forge_classes
        dump_real_forge_classes.main()

    our_cli_zip = dump_our_premixin_client(args.max_threads, args.low_priority)
    our_srv_zip = dump_our_premixin_server(args.max_threads, args.low_priority)

    cp = compile_comparator()
    java = java17_exe()

    cli_libs = CACHE / "forge-client" / "libraries"
    srv_libs = CACHE / "forge-server" / "libraries"
    cli_forge_jar = cli_libs / "net" / "minecraftforge" / "forge" / FORGE_FULL / f"forge-{FORGE_FULL}-client.jar"
    cli_srg_jar = cli_libs / "net" / "minecraft" / "client" / MCP_VERSION / f"client-{MCP_VERSION}-srg.jar"
    srv_forge_jar = srv_libs / "net" / "minecraftforge" / "forge" / FORGE_FULL / f"forge-{FORGE_FULL}-server.jar"
    srv_srg_jar = srv_libs / "net" / "minecraft" / "server" / MCP_VERSION / f"server-{MCP_VERSION}-srg.jar"

    failures = []
    for side, rf_zip, our_zip, sf_jar, vs_jar in [
        ("client", real_cli_zip, our_cli_zip, cli_forge_jar, cli_srg_jar),
        ("server", real_srv_zip, our_srv_zip, srv_forge_jar, srv_srg_jar),
    ]:
        proc = run_subprocess(
            [
                java, "-Xmx2G", *jvm_thread_limit_args(args.max_threads),
                f"-Dartynis.root={ROOT}",
                "-cp", cp, "PreMixinForgeComparator",
                side, str(rf_zip), str(our_zip), str(sf_jar), str(vs_jar),
                str(OUT_ANALYSIS / f"forge_class_diff_{side}.json"),
                str(OUT_PROBE / f"forge_class_diff_{side}.txt"),
            ],
            check=False,
            low_priority=args.low_priority,
        )
        if proc.returncode != 0:
            failures.append(side)

    if failures:
        print(f"[FAIL] PreMixinForgeComparator failed on: {failures}")
        sys.exit(1)
    print("[PASS] Criterion 1 verified on BOTH client and server with 0 unexpected diffs.")


if __name__ == "__main__":
    main()
