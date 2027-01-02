"""Shared Mixin audit harness + Task 02 Criterion 3 verifier (Fabric API only: baseline vs engine).

Compiles MixinAuditLauncher/Runner/ErrorHandler into .cache/tools-build/mixin-audit/
and runs real Fabric 0.20.1 KnotClient & KnotServer audits with identical settings for:
  - Baseline (no Artynis jars in mods/)
  - Engine   (artynis-rotcennoc-kernel + artynis-rotcennoc-patches in mods/)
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
    find_jdk17,
    java17_exe,
    javac17_exe,
    jvm_thread_limit_args,
    run_subprocess,
)

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
META_PATH = CACHE / "client_launch_meta.json"
FABRIC_API_JAR = CACHE / "downloads" / "fabric-api-0.92.13+1.20.1.jar"
KERNEL_JAR = ROOT / "kernel" / "build" / "libs" / "artynis-rotcennoc-kernel-0.1.0.jar"
PATCHES_JAR = ROOT / "patches" / "build" / "libs" / "artynis-rotcennoc-patches-0.1.0.jar"
AUDIT_BUILD_LAUNCHER = CACHE / "tools-build" / "mixin-audit-launcher"
AUDIT_BUILD_AGENT = CACHE / "tools-build" / "mixin-audit-agent"
JAVA_DIR = ROOT / "tools" / "java"


def _is_excluded_server_mc_lib(path_str: str) -> bool:
    """Exclude MC client-list jars that collide with Fabric Loader or server.jar's bundler libs.

    Fabric's BundlerClassPathCapture unpacks server.jar's META-INF/libraries.list (including
    oshi-core) into KnotClassLoader. Keeping a second copy of oshi-core on AppClassLoader causes
    oshi.util.FileUtil to emit duplicate oshi.properties / oshi.architecture.properties WARN logs
    whenever CrashReport/SystemReport initializes OSHI.
    """
    norm = path_str.replace("\\", "/")
    return "/org/ow2/asm/" in norm or "/com/github/oshi/" in norm


def get_fabric_classpath(side: str) -> tuple[list[str], dict]:
    meta = json.loads(META_PATH.read_text(encoding="utf-8"))
    fabric_cli = CACHE / "fabric-client"
    fabric_srv = CACHE / "fabric-server"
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
            cand = fabric_srv / "libraries" / rel
        if not cand.exists():
            raise FileNotFoundError(f"Missing Fabric library: {rel}")
        s = str(cand)
        if s not in seen:
            seen.add(s)
            cp_entries.append(s)

    if side == "client":
        for p in meta["mc_libs"]:
            if Path(p).exists() and p not in seen:
                if f"{os.sep}org{os.sep}ow2{os.sep}asm{os.sep}" in p:
                    continue
                seen.add(p)
                cp_entries.append(p)
        cp_entries.append(meta["client_jar"])
    else:
        for p in meta["mc_libs"]:
            if Path(p).exists() and p not in seen:
                if _is_excluded_server_mc_lib(p):
                    continue
                seen.add(p)
                cp_entries.append(p)
        srv_jar = fabric_srv / "server.jar"
        cp_entries.append(str(srv_jar))
    return cp_entries, meta


def compile_audit_harness(low_priority: bool | None = None) -> None:
    if low_priority is None:
        low_priority = default_low_priority()
    javac = javac17_exe()
    cp_entries, _ = get_fabric_classpath("client")
    cp = os.pathsep.join(cp_entries)

    AUDIT_BUILD_LAUNCHER.mkdir(parents=True, exist_ok=True)
    AUDIT_BUILD_AGENT.mkdir(parents=True, exist_ok=True)

    run_subprocess(
        [javac, "-encoding", "UTF-8", "-cp", cp, "-d", str(AUDIT_BUILD_LAUNCHER),
         str(JAVA_DIR / "MixinAuditLauncher.java")],
        check=True,
        low_priority=low_priority,
    )
    run_subprocess(
        [javac, "-encoding", "UTF-8", "-cp", cp, "-d", str(AUDIT_BUILD_AGENT),
         str(JAVA_DIR / "MixinAuditErrorHandler.java"),
         str(JAVA_DIR / "MixinAuditRunner.java")],
        check=True,
        low_priority=low_priority,
    )


def failure_signature(f: dict) -> tuple[str, str, str, str]:
    return (f.get("mod_id", ""), f.get("mixin_class", ""), f.get("target_class", ""), f.get("exception", ""))


def load_error_signature(le: dict) -> tuple[str, str, str]:
    return (le.get("target_class", ""), le.get("kind", ""), le.get("root_kind", ""))


def run_single_audit(
    tag: str,
    side: str,
    mod_jars: list[Path],
    with_engine: bool,
    timeout_s: int = 240,
    max_threads: int | None = None,
    low_priority: bool | None = None,
) -> dict:
    if max_threads is None:
        max_threads = default_max_threads()
    if low_priority is None:
        low_priority = default_low_priority()

    run_dir = CACHE / "audit-runs" / f"{tag}_{side}_{'engine' if with_engine else 'baseline'}"
    mods_dir = run_dir / "mods"
    mods_dir.mkdir(parents=True, exist_ok=True)
    for f in mods_dir.glob("*.jar"):
        f.unlink()

    for jar in mod_jars:
        shutil.copy2(jar, mods_dir / jar.name)
    if with_engine:
        shutil.copy2(KERNEL_JAR, mods_dir / KERNEL_JAR.name)
        shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)

    out_json = CACHE / "analysis" / "audits" / f"{tag}_{side}_{'engine' if with_engine else 'baseline'}.json"
    log_file = CACHE / "logs" / "audits" / f"{tag}_{side}_{'engine' if with_engine else 'baseline'}.log"
    out_json.parent.mkdir(parents=True, exist_ok=True)
    log_file.parent.mkdir(parents=True, exist_ok=True)
    if out_json.exists():
        out_json.unlink()

    cp_entries, meta = get_fabric_classpath(side)
    full_cp = [str(AUDIT_BUILD_LAUNCHER)] + cp_entries
    java = java17_exe()

    cmd = [
        java,
        "-Xmx3G",
        *jvm_thread_limit_args(max_threads),
        "-Djava.awt.headless=true",
        f"-Djava.library.path={meta['natives_dir']}",
        f"-Dartynis.audit.side={side}",
        f"-Dartynis.audit.out={out_json}",
        f"-Dartynis.audit.agentDir={AUDIT_BUILD_AGENT}",
    ]
    if side == "client":
        cmd.append("-DFabricMcEmu= net.minecraft.client.main.Main ")
    if with_engine:
        cmd.extend([
            f"-Dartynis.cache.dir={CACHE}",
            f"-Dartynis.remapped.dir={run_dir / 'remapped'}",
            f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
            f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
            "-Dartynis.audit.collectAll=true",
        ])

    cmd.extend(["-cp", os.pathsep.join(full_cp), "MixinAuditLauncher"])
    if side == "client":
        cmd.extend([
            "--username", "ArtynisAudit",
            "--version", "fabric-loader-0.20.1-1.20.1",
            "--gameDir", str(run_dir),
            "--assetsDir", meta["assets_dir"],
            "--assetIndex", meta["asset_index"],
            "--uuid", "00000000000030009000000000000001",
            "--accessToken", "0",
            "--userType", "legacy",
            "--versionType", "release",
        ])
    else:
        cmd.append("--nogui")

    with log_file.open("w", encoding="utf-8", errors="replace") as lf:
        proc = run_subprocess(
            cmd,
            cwd=run_dir,
            stdout=lf,
            stderr=subprocess.STDOUT,
            timeout=timeout_s,
            low_priority=low_priority,
        )

    result = json.loads(out_json.read_text(encoding="utf-8")) if out_json.exists() else None
    return {
        "tag": tag,
        "side": side,
        "with_engine": with_engine,
        "exit_code": proc.returncode,
        "result": result,
        "log_file": str(log_file),
        "out_json": str(out_json),
    }


def diff_baseline_vs_engine(base: dict, eng: dict) -> dict:
    br = base.get("result")
    er = eng.get("result")
    if br is None or er is None:
        return {
            "status": "crashed",
            "baseline_exit": base["exit_code"],
            "engine_exit": eng["exit_code"],
            "baseline_has_result": br is not None,
            "engine_has_result": er is not None,
            "new_mixin_failures": [],
            "new_load_errors": [],
        }

    base_fail_sigs = {failure_signature(f) for f in br.get("mixin_failures", [])}
    new_mixin_failures = [f for f in er.get("mixin_failures", []) if failure_signature(f) not in base_fail_sigs]

    base_le_sigs = {
        load_error_signature(le)
        for le in br.get("load_errors", [])
        if le.get("kind") != "ClassNotFoundException"
    }
    new_load_errors = [
        le for le in er.get("load_errors", [])
        if le.get("kind") != "ClassNotFoundException" and load_error_signature(le) not in base_le_sigs
    ]

    return {
        "status": "ok",
        "baseline_targets": br["total_target_classes"],
        "engine_targets": er["total_target_classes"],
        "baseline_mixin_failures": br["mixin_failure_count"],
        "engine_mixin_failures": er["mixin_failure_count"],
        "new_mixin_failure_count": len(new_mixin_failures),
        "new_mixin_failures": new_mixin_failures,
        "baseline_load_errors": br["non_cnfe_load_error_count"],
        "engine_load_errors": er["non_cnfe_load_error_count"],
        "new_load_error_count": len(new_load_errors),
        "new_load_errors": new_load_errors,
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    args = parser.parse_args()

    find_jdk17()
    compile_audit_harness(low_priority=args.low_priority)
    summary = {}
    all_pass = True

    for side in ("client", "server"):
        base = run_single_audit(
            "fabric_api_only", side, [FABRIC_API_JAR], with_engine=False,
            max_threads=args.max_threads, low_priority=args.low_priority,
        )
        eng = run_single_audit(
            "fabric_api_only", side, [FABRIC_API_JAR], with_engine=True,
            max_threads=args.max_threads, low_priority=args.low_priority,
        )
        diff = diff_baseline_vs_engine(base, eng)
        summary[side] = {"baseline": base, "engine": eng, "diff": diff}

        print(f"=== FABRIC API ONLY AUDIT ({side.upper()}) ===")
        if diff["status"] != "ok":
            print(f"  [FAIL] Crashed! base_exit={base['exit_code']} eng_exit={eng['exit_code']}")
            print(f"  Log: {eng['log_file']}")
            all_pass = False
        else:
            print(f"  Targets audited:         baseline={diff['baseline_targets']}, engine={diff['engine_targets']}")
            print(f"  Mixin failures:          baseline={diff['baseline_mixin_failures']}, engine={diff['engine_mixin_failures']}, NEW={diff['new_mixin_failure_count']}")
            print(f"  Non-CNFE load errors:    baseline={diff['baseline_load_errors']}, engine={diff['engine_load_errors']}, NEW={diff['new_load_error_count']}")
            for nf in diff["new_mixin_failures"]:
                print(f"    [NEW MIXIN FAIL] {nf['mod_id']} | {nf['mixin_class']} -> {nf['target_class']} | {nf['exception']}: {nf['message']}")
            for nl in diff["new_load_errors"]:
                print(f"    [NEW LOAD ERR]   {nl['target_class']} ({nl['mods']}) | {nl['kind']} / {nl['root_kind']}: {nl['root_message']}")
            if diff["new_mixin_failure_count"] > 0 or diff["new_load_error_count"] > 0:
                all_pass = False

    out_path = CACHE / "analysis" / "fabric_api_audit_summary.json"
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(summary, indent=2, ensure_ascii=False), encoding="utf-8")

    if not all_pass:
        sys.exit(1)
    print("[PASS] Criterion 3 verified: 0 new Mixin failures on Fabric API (client + server).")


if __name__ == "__main__":
    main()
