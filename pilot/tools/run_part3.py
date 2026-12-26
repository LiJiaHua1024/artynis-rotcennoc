"""Part 3 runner: Launch real Fabric 0.20.1 client with Fabric API 0.92.13+1.20.1
and the top 10 overlapping non-render mods (+ required library deps), enter a singleplayer world,
run S1-S5, and compare baseline vs Replace vs Insert (plus Hybrid preview)."""

from __future__ import annotations

import json
import re
import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path(r"e:\artynis-rotcennoc")
CACHE = ROOT / "pilot" / ".cache"
FABRIC_PILOT_JAR = ROOT / "pilot" / "fabric-pilot" / "build" / "libs" / "pilot-fabric-0.1.0.jar"
FABRIC_API_JAR = CACHE / "downloads" / "fabric-api-0.92.13+1.20.1.jar"
LAUNCH_CLIENT = ROOT / "pilot" / "tools" / "launch_client.py"

# Top 10 overlapping non-render mods from Part 1 overlap_summary.json
TOP10_SLUGS = [
    "puzzles-lib",
    "collective",
    "architectury-api",
    "fancymenu",
    "lithium",
    "balm",
    "modernfix",
    "debugify",
    "c2me-fabric",
    "owo-lib",
]
# Required library dependencies declared in fabric.mod.json of the top 10 above
REQUIRED_LIB_DEPS = [
    "forge-config-api-port",  # required by puzzles-lib
    "konkrete",               # required by fancymenu
    "melody",                 # required by fancymenu
]


def prepare_modpack_dir(tag: str, include_pilot_jar: bool) -> Path:
    manifest = json.loads((CACHE / "modrinth_top100.json").read_text(encoding="utf-8"))
    by_slug = {m["slug"]: m for m in manifest["top_mods"]}

    run_dir = CACHE / "part3-runs" / tag
    if run_dir.exists():
        # Keep saves clean each run
        saves = run_dir / "saves"
        if saves.exists():
            shutil.rmtree(saves, ignore_errors=True)
    mods = run_dir / "mods"
    mods.mkdir(parents=True, exist_ok=True)
    for f in mods.glob("*.jar"):
        f.unlink()

    shutil.copy2(FABRIC_API_JAR, mods / FABRIC_API_JAR.name)
    for slug in TOP10_SLUGS + REQUIRED_LIB_DEPS:
        src = Path(by_slug[slug]["local_path"])
        shutil.copy2(src, mods / src.name)
    if include_pilot_jar:
        shutil.copy2(FABRIC_PILOT_JAR, mods / FABRIC_PILOT_JAR.name)
    return run_dir


def analyze_log(log_text: str) -> dict:
    mixin_errors = []
    error_lines = []
    warn_count = 0
    for line in log_text.splitlines():
        if "/WARN]" in line:
            warn_count += 1
        if "/ERROR]" in line or "FATAL" in line:
            error_lines.append(line)
        if any(k in line for k in [
            "InvalidInjectionException",
            "InvalidMixinException",
            "MixinTransformerError",
            "MixinApplyError",
            "Critical injection failure",
            "Mixin apply for mod",
        ]):
            mixin_errors.append(line)
    return {
        "mixin_error_count": len(mixin_errors),
        "mixin_errors": mixin_errors[:15],
        "error_line_count": len(error_lines),
        "error_samples": error_lines[:20],
        "warn_line_count": warn_count,
    }


def run_case(tag: str, mode: str, samples: str, include_pilot: bool = True, hook: str = "game_transformer", timeout_s: int = 120) -> dict:
    run_dir = prepare_modpack_dir(tag, include_pilot_jar=include_pilot)
    out_json = CACHE / f"part3_{tag}.json"
    log_path = CACHE / f"part3_{tag}.log"
    if out_json.exists():
        out_json.unlink()

    props = [
        f"pilot.mode={mode}",
        f"pilot.replace.hook={hook}",
        f"pilot.samples={samples}",
        "pilot.run.side=client",
        "pilot.run.all.in.client=true",
        f"pilot.out={out_json}",
    ]
    cmd = [
        sys.executable, str(LAUNCH_CLIENT), "fabric",
        "--game-dir", str(run_dir),
        "--timeout", str(timeout_s),
        "--log-file", str(log_path),
    ]
    for p in props:
        cmd.extend(["--prop", p])

    print(f"[PART3] Running {tag}: mode={mode} samples={samples} include_pilot={include_pilot}", flush=True)
    try:
        proc = subprocess.run(cmd, cwd=str(ROOT), timeout=timeout_s + 20)
        rc = proc.returncode
        timed_out = False
    except subprocess.TimeoutExpired:
        rc = -1
        timed_out = True

    log_text = log_path.read_text(encoding="utf-8", errors="replace") if log_path.exists() else ""
    result = json.loads(out_json.read_text(encoding="utf-8")) if out_json.exists() else None
    log_stats = analyze_log(log_text)
    entered_world = result is not None
    print(
        f"  -> exit={rc} entered_world={entered_world} mixin_errs={log_stats['mixin_error_count']} "
        f"errors={log_stats['error_line_count']} warns={log_stats['warn_line_count']}",
        flush=True,
    )
    if result:
        passes = {k: result[k].get("pass") for k in ["S1", "S2", "S3", "S4", "S5"] if k in result}
        print(f"  -> samples={passes}", flush=True)
    return {
        "tag": tag,
        "mode": mode,
        "samples": samples,
        "exit_code": rc,
        "timed_out": timed_out,
        "entered_world": entered_world,
        "result": result,
        "log_stats": log_stats,
        "log_file": str(log_path),
    }


def main() -> None:
    if not FABRIC_PILOT_JAR.exists():
        raise FileNotFoundError(f"Missing {FABRIC_PILOT_JAR}")

    results = {}
    # 1. Baseline (without our patch logic active: mode=baseline)
    results["baseline"] = run_case("baseline", "baseline", "S1,S2,S3,S4,S5", timeout_s=120)
    # 2. Replace with all 5 samples (expect S2 crash on world load due to Fabric API mixin)
    results["replace_all5"] = run_case("replace_all5", "replace", "S1,S2,S3,S4,S5", timeout_s=45)
    # 3. Replace with the 4 replace-passing samples (S1,S3,S4,S5)
    results["replace_s1345"] = run_case("replace_s1345", "replace", "S1,S3,S4,S5", timeout_s=120)
    # 4. Insert with all 5 samples (S1,S2,S4,S5 pass; S3 fails superclass check)
    results["insert_all5"] = run_case("insert_all5", "insert", "S1,S2,S3,S4,S5", timeout_s=120)

    out_path = CACHE / "part3_results.json"
    out_path.write_text(json.dumps(results, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"Saved Part 3 results to {out_path}")


if __name__ == "__main__":
    main()
