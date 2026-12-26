"""Run Task 02 Criterion 2 verification in real production Fabric 0.20.1 (Intermediary).

Launches Fabric 0.20.1 client with artynis-rotcennoc-kernel + artynis-rotcennoc-patches + fabric-api,
executes PatchEngine in PreLaunch before Mixin applies any mixins, and verifies:
  1. Every "replace" method matches the remapped Forge method instruction-for-instruction (except Forge lambda renames).
  2. Every transformed class and Forge-added MC class passes ASM CheckClassAdapter + SimpleVerifier + field-ref checks.

Supports Linux Xvfb + Mesa software rendering (disables java.awt.headless when DISPLAY is active or --display-mode=xvfb).
"""

from __future__ import annotations

import argparse
import json
import os
import shutil
import subprocess
import sys
from pathlib import Path

from env_utils import (
    default_low_priority,
    default_max_threads,
    java17_exe,
    jvm_thread_limit_args,
    run_subprocess,
)

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
META_PATH = CACHE / "client_launch_meta.json"
FABRIC_API_JAR = CACHE / "downloads" / "fabric-api-0.92.13+1.20.1.jar"
KERNEL_JAR = ROOT / "kernel" / "build" / "libs" / "artynis-rotcennoc-kernel-0.1.0.jar"
PATCHES_JAR = ROOT / "patches" / "build" / "libs" / "artynis-rotcennoc-patches-0.1.0.jar"
RUN_DIR = CACHE / "verify-bytecode-run"
OUT_JSON = CACHE / "analysis" / "bytecode_verify.json"
LOG_FILE = CACHE / "logs" / "bytecode_verify.log"


def build_fabric_client_classpath() -> tuple[list[str], str, dict]:
    meta = json.loads(META_PATH.read_text(encoding="utf-8"))
    fabric_cli = CACHE / "fabric-client"
    fver_json = fabric_cli / "versions" / "fabric-loader-0.20.1-1.20.1" / "fabric-loader-0.20.1-1.20.1.json"
    fmeta = json.loads(fver_json.read_text(encoding="utf-8"))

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

    for p in meta["mc_libs"]:
        if Path(p).exists() and p not in seen:
            if f"{os.sep}org{os.sep}ow2{os.sep}asm{os.sep}" in p:
                continue
            seen.add(p)
            cp_entries.append(p)

    cp_entries.append(meta["client_jar"])
    return cp_entries, fmeta["mainClass"], meta


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--display-mode",
        choices=("auto", "xvfb", "headless"),
        default="auto",
        help="auto: non-headless when DISPLAY is set; xvfb: force non-headless under DISPLAY; headless: set java.awt.headless=true",
    )
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    args = parser.parse_args()

    if not KERNEL_JAR.exists() or not PATCHES_JAR.exists():
        raise FileNotFoundError(
            f"Missing built jars: {KERNEL_JAR} / {PATCHES_JAR}; run gradlew :kernel:build :patches:build first"
        )

    mods_dir = RUN_DIR / "mods"
    mods_dir.mkdir(parents=True, exist_ok=True)
    for f in mods_dir.glob("*.jar"):
        f.unlink()
    shutil.copy2(FABRIC_API_JAR, mods_dir / FABRIC_API_JAR.name)
    shutil.copy2(KERNEL_JAR, mods_dir / KERNEL_JAR.name)
    shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)

    OUT_JSON.parent.mkdir(parents=True, exist_ok=True)
    LOG_FILE.parent.mkdir(parents=True, exist_ok=True)
    if OUT_JSON.exists():
        OUT_JSON.unlink()

    display = os.environ.get("DISPLAY", "")
    if args.display_mode == "xvfb":
        if not display:
            raise RuntimeError("--display-mode=xvfb requires DISPLAY to be set (run under xvfb-run)")
        use_headless = False
    elif args.display_mode == "headless":
        use_headless = True
    else:
        use_headless = not bool(display)

    cp_entries, main_class, meta = build_fabric_client_classpath()
    cmd = [
        java17_exe(),
        "-Xmx3G",
        *jvm_thread_limit_args(args.max_threads),
        f"-Djava.awt.headless={'true' if use_headless else 'false'}",
        f"-Djava.library.path={meta['natives_dir']}",
        "-DFabricMcEmu= net.minecraft.client.main.Main ",
        f"-Dartynis.cache.dir={CACHE}",
        f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
        f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
        f"-Dartynis.verify.bytecode.out={OUT_JSON}",
        "-Dartynis.verify.bytecode.exit=true",
        "-cp", os.pathsep.join(cp_entries),
        main_class,
        "--username", "ArtynisVerify",
        "--version", "fabric-loader-0.20.1-1.20.1",
        "--gameDir", str(RUN_DIR),
        "--assetsDir", meta["assets_dir"],
        "--assetIndex", meta["asset_index"],
        "--uuid", "00000000000030009000000000000001",
        "--accessToken", "0",
        "--userType", "legacy",
        "--versionType", "release",
    ]

    with LOG_FILE.open("w", encoding="utf-8", errors="replace") as lf:
        proc = run_subprocess(
            cmd,
            cwd=RUN_DIR,
            stdout=lf,
            stderr=subprocess.STDOUT,
            timeout=180,
            low_priority=args.low_priority,
        )

    if not OUT_JSON.exists():
        print(f"[FAIL] Bytecode verify exited {proc.returncode} without writing {OUT_JSON}")
        print(LOG_FILE.read_text(encoding="utf-8", errors="replace")[-3000:])
        sys.exit(1)

    res = json.loads(OUT_JSON.read_text(encoding="utf-8"))
    print("=== BYTECODE VERIFICATION (CRITERION 2) ===")
    print(f"  Display mode:            {'headless' if use_headless else f'display({display})'} (LIBGL_ALWAYS_SOFTWARE={os.environ.get('LIBGL_ALWAYS_SOFTWARE', '')})")
    print(f"  Exit code:               {proc.returncode}")
    print(f"  Classes checked:         {res['classes_checked']} (added MC classes: {res['added_classes_checked']})")
    print(f"  Replace methods matched: {res['replace_methods_matched']} / {res['replace_methods_checked']}")
    print(f"  Instruction mismatches:  {res['instruction_mismatch_count']}")
    print(f"  ASM verify errors:       {res['asm_verify_error_count']}")
    print(f"  Field ref errors:        {res['field_ref_error_count']}")
    print(f"  Elapsed:                 {res['elapsed_ms']} ms")

    for label, key in [
        ("Instruction mismatches", "instruction_mismatches"),
        ("ASM verify errors", "asm_verify_errors"),
        ("Field ref errors", "field_ref_errors"),
    ]:
        items = res.get(key, [])
        if items:
            print(f"\n  [{label} (showing up to 25)]")
            for item in items[:25]:
                print(f"    - {item}")

    if not res["passed"] or proc.returncode != 0:
        sys.exit(1)
    print("  [PASS] Criterion 2 verified with 0 mismatches and 0 ASM errors.")


if __name__ == "__main__":
    main()
