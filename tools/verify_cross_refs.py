"""Task 05 Criterion 2 verifier:
Runs CrossClassReferenceVerifier inside real Fabric 0.20.1 (both client and dedicated server)
to check every cross-class type, method, field, and InvokeDynamic reference across all pre-Mixin
vanilla classes (patched + unpatched), all 8 Forge-added MC classes, and all remapped Forge
universal API classes.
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
from verify_bytecode import build_fabric_client_classpath
from verify_fabric_api import get_fabric_classpath

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT_ANALYSIS = CACHE / "analysis"
OUT_PROBE = CACHE / "probe"
FABRIC_API_JAR = CACHE / "downloads" / "fabric-api-0.92.13+1.20.1.jar"
KERNEL_JAR = ROOT / "kernel" / "build" / "libs" / "artynis-rotcennoc-kernel-0.1.0.jar"
PATCHES_JAR = ROOT / "patches" / "build" / "libs" / "artynis-rotcennoc-patches-0.1.0.jar"


def stage_mods(run_dir: Path) -> None:
    mods_dir = run_dir / "mods"
    mods_dir.mkdir(parents=True, exist_ok=True)
    for f in mods_dir.glob("*.jar"):
        f.unlink()
    shutil.copy2(FABRIC_API_JAR, mods_dir / FABRIC_API_JAR.name)
    shutil.copy2(KERNEL_JAR, mods_dir / KERNEL_JAR.name)
    shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)


def run_side(side: str, max_threads: int, low_priority: bool) -> dict:
    run_dir = CACHE / f"crossref-verify-{side}"
    stage_mods(run_dir)
    if side == "server":
        (run_dir / "eula.txt").write_text("eula=true\n", encoding="utf-8")

    out_json = OUT_ANALYSIS / f"crossref_verify_{side}.json"
    out_txt = OUT_ANALYSIS / f"crossref_verify_{side}.txt"
    probe_txt = OUT_PROBE / f"crossref_verify_{side}.txt"
    log_file = CACHE / "logs" / f"crossref_verify_{side}.log"
    out_json.parent.mkdir(parents=True, exist_ok=True)
    probe_txt.parent.mkdir(parents=True, exist_ok=True)
    log_file.parent.mkdir(parents=True, exist_ok=True)
    if out_json.exists():
        out_json.unlink()

    if side == "client":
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
            f"-Dartynis.verify.crossref.out={out_json}",
            "-Dartynis.verify.crossref.exit=true",
            "-cp", os.pathsep.join(cp_entries),
            main_class,
            "--username", "ArtynisCrossRef",
            "--version", "fabric-loader-0.20.1-1.20.1",
            "--gameDir", str(run_dir),
            "--assetsDir", meta["assets_dir"],
            "--assetIndex", meta["asset_index"],
            "--uuid", "00000000000030009000000000000001",
            "--accessToken", "0",
            "--userType", "legacy",
            "--versionType", "release",
        ]
    else:
        cp_entries, _meta = get_fabric_classpath("server")
        cmd = [
            java17_exe(),
            "-Xmx2G",
            *jvm_thread_limit_args(max_threads),
            f"-Dartynis.cache.dir={CACHE}",
            f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
            f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
            f"-Dartynis.verify.crossref.out={out_json}",
            "-Dartynis.verify.crossref.exit=true",
            "-cp", os.pathsep.join(cp_entries),
            "net.fabricmc.loader.impl.launch.knot.KnotServer",
            "nogui",
        ]

    with log_file.open("w", encoding="utf-8", errors="replace") as lf:
        proc = run_subprocess(cmd, cwd=run_dir, stdout=lf, stderr=subprocess.STDOUT, timeout=240, low_priority=low_priority)

    if proc.returncode != 0 or not out_json.exists():
        tail = log_file.read_text(encoding="utf-8", errors="replace")[-3000:]
        raise RuntimeError(f"CrossClassReferenceVerifier ({side}) failed (exit={proc.returncode}):\n{tail}")

    if out_txt.exists():
        shutil.copy2(out_txt, probe_txt)

    res = json.loads(out_json.read_text(encoding="utf-8"))
    print(f"=== CROSS-CLASS REFERENCE CHECK ({side.upper()}) ===")
    print(f"  Scanned: patched={res['patched_vanilla_scanned']}, unpatched={res['unpatched_vanilla_scanned']}, "
          f"added_mc={res['added_mc_scanned']}, forge_universal={res['forge_universal_scanned']}")
    print(f"  Refs checked:    {res['total_refs_checked']}")
    print(f"  Total issues:    {res['total_issues']} (unique targets: {res['unique_issue_targets']})")
    print(f"  By kind:         {res['issues_by_kind']}")
    print(f"  By source group: {res['issues_by_source_group']}")
    print(f"  Elapsed:         {res['elapsed_ms']} ms")
    for item in res.get("grouped_issues", [])[:30]:
        print(f"    - [{item['source_group']}] {item['kind']} {item['target']} (x{item['count']}) :: {item['detail']}")
    return res


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--report-only", action="store_true", default=False,
                        help="Emit full categorized reports without failing exit code (for initial audit).")
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    args = parser.parse_args()

    if not KERNEL_JAR.exists() or not PATCHES_JAR.exists():
        raise FileNotFoundError(f"Missing built jars: {KERNEL_JAR} / {PATCHES_JAR}")

    cli = run_side("client", args.max_threads, args.low_priority)
    srv = run_side("server", args.max_threads, args.low_priority)

    if not args.report_only and (cli["total_issues"] > 0 or srv["total_issues"] > 0):
        print("[FAIL] Unresolved cross-class reference issues remain.")
        sys.exit(1)
    if cli["total_issues"] == 0 and srv["total_issues"] == 0:
        print("[PASS] Criterion 2 verified: 0 missing/inaccessible cross-class references on client and server.")


if __name__ == "__main__":
    main()
