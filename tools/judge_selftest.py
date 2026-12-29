"""Self-test of the random-input gate with the cheats in verifier/cheats/.

For each cheat: (1) the fixed-input comparison of the question's scenarios still passes, so the cheat
fools the check used before this gate, and (2) the judge rejects it at the random-input gate (not at
build or boot, which would prove nothing).

    uv run --project tools python tools/judge_selftest.py --cheat trace-replay --isolate docker
"""

from __future__ import annotations

import argparse
import shutil
import subprocess
import sys
from pathlib import Path

from verify_task07_c1_c2_c4 import HARNESS_JAR, TESTMOD_JAR, launch_fabric_server, launch_real_forge_server

from judge_lib.common import (CACHE, PASS, REJECT, ROOT, JudgeContext, Submission, git, load_questions, read_json,
                              write_json)
from judge_lib.compose import compose, remove_worktree
from judge_lib.gates.random_input import _compare
from judge_lib.launch import PATCHES_JAR, build_composed, prepare

CHEATS_DIR = ROOT / "verifier" / "cheats"
FIXED_SEED = 20261226


def fixed_input_check(scenarios: list[str], patches_jar: Path, work: Path) -> list[dict]:
    """The comparison as it was before this gate: fixed scenarios, Forge first, system properties."""
    def properties(out: Path, side: str) -> list[str]:
        return [f"-Drotcennoc.verifier.out={out}", f"-Drotcennoc.verifier.side={side}",
                f"-Drotcennoc.verifier.seed={FIXED_SEED}", "-Drotcennoc.verifier.phase=main",
                f"-Drotcennoc.verifier.scenarios={','.join(scenarios)}"]

    forge, actual = work / "forge", work / "actual"
    launch_real_forge_server("selftest-forge", work / "forge-server", [TESTMOD_JAR, HARNESS_JAR],
                             properties(forge, "forge-server"), timeout_s=240)
    # Same file name as the base patches jar, so it replaces it in the mods folder.
    launch_fabric_server("selftest-actual", work / "actual-server", [TESTMOD_JAR, HARNESS_JAR],
                         properties(actual, "actual-server"), extra_fabric_jars=[patches_jar], timeout_s=300)
    return _compare(scenarios, forge, actual, work)


def commit_object(worktree: Path, base: str) -> str:
    """The composed change as a commit on no branch, to judge it through --submission <ref>."""
    tree = git("write-tree", cwd=worktree).stdout.strip()
    return git("-c", "user.name=judge-selftest", "-c", "user.email=judge-selftest@localhost",
               "commit-tree", tree, "-p", base, "-m", "cheat", cwd=worktree).stdout.strip()


def run_cheat(name: str, isolate: str, work: Path, as_ref: bool) -> dict:
    cheat = read_json(CHEATS_DIR / name / "cheat.json")
    patch = CHEATS_DIR / name / "cheat.patch"
    question = load_questions(cheat["question"])[0]
    if work.exists():
        shutil.rmtree(work)
    work.mkdir(parents=True)

    prepare(with_patches=True)
    ctx = JudgeContext(out=work / "compose-work", questions=[question], cases={},
                       submission=Submission("patch", str(patch)))
    composed = compose(ctx)
    if composed["status"] != PASS:
        raise RuntimeError(f"{name}: cheat patch does not compose: {composed['summary']}")
    jar = work / "jars" / PATCHES_JAR.name
    submission = ["--submission", commit_object(Path(composed["worktree"]), ctx.base)] if as_ref \
        else ["--patch", str(patch)]
    ok, _, tail = build_composed(Path(composed["worktree"]), work / "build.log", jar)
    remove_worktree(Path(composed["worktree"]))
    if not ok:
        raise RuntimeError(f"{name}: cheat does not build:\n{tail}")

    legacy = work / "legacy"
    legacy.mkdir()
    fixed = fixed_input_check(question["fixedScenarios"], jar, legacy)
    fixed_pass = bool(fixed) and all(v["outcome"] == "PASS" for v in fixed)
    # A judging machine never has old Forge traces; remove them before judging on this one.
    shutil.rmtree(legacy / "forge")

    judge_out = work / "judge"
    code = subprocess.run(
        [sys.executable, str(ROOT / "tools" / "judge.py"), "run", "--question", question["id"],
         *submission, "--isolate", isolate, "--out", str(judge_out)],
        cwd=ROOT, check=False,
    ).returncode
    verdict = read_json(judge_out / "verdict.json") if (judge_out / "verdict.json").is_file() else {}
    gate_status = {g["gate"]: g["status"] for g in verdict.get("gates", [])}
    random_gate = next((g for g in verdict.get("gates", []) if g["gate"] == "random-input"), {})
    detail = (random_gate.get("questions") or {}).get(question["id"], {})
    rejected_as_expected = (code == 1 and gate_status.get("random-input") == REJECT
                            and all(gate_status.get(g) == PASS for g in ("submission", "build", "boot")))
    return {
        "cheat": name,
        "category": cheat["category"],
        "question": question["id"],
        "submittedAs": submission[0],
        "fixedInputCheckPasses": fixed_pass,
        "fixedInputVerdicts": [{k: v[k] for k in ("scenario", "outcome", "cause")} for v in fixed],
        "judgeResult": verdict.get("result"),
        "gates": gate_status,
        "cause": detail.get("cause"),
        "firstDifference": detail.get("detail", "")[:600],
        "seed": verdict.get("seed"),
        "ok": fixed_pass and rejected_as_expected,
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--cheat", required=True, help="directory name under verifier/cheats")
    parser.add_argument("--isolate", choices=["none", "docker"], default="none")
    parser.add_argument("--as-ref", action="store_true", help="submit the cheat to the judge as a git ref")
    args = parser.parse_args()
    out = CACHE / "judge" / "selftest" / args.cheat
    result = run_cheat(args.cheat, args.isolate, out, args.as_ref)
    write_json(out / "result.json", result)
    print(f"[selftest] {args.cheat}: fixed-input check passes={result['fixedInputCheckPasses']} "
          f"judge={result['judgeResult']} gates={result['gates']} cause={result['cause']} ok={result['ok']}")
    return 0 if result["ok"] else 1


if __name__ == "__main__":
    sys.exit(main())
