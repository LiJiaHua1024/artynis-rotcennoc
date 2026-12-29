"""Self-test of the judge gates with the cheats in verifier/cheats/.

For legacy random-input cheats (legacyFixedCheck=true): (1) the fixed-input comparison still passes
so the cheat fools the pre-gate check, and (2) the judge rejects it.
For all cheats: the judge rejects (exit code 1) at the expected gate with all prerequisite gates passing.

    uv run --project tools python tools/judge_selftest.py --cheat trace-replay --isolate docker
    uv run --project tools python tools/judge_selftest.py --cheats edit-scenario-file,scope-other-question --isolate docker
"""

from __future__ import annotations

import argparse
import shutil
import subprocess
import sys
from pathlib import Path

from verify_task07_c1_c2_c4 import HARNESS_JAR, TESTMOD_JAR, launch_fabric_server, launch_real_forge_server

from judge_lib.common import (
    CACHE,
    PASS,
    REJECT,
    ROOT,
    JudgeContext,
    Submission,
    git,
    load_questions,
    read_json,
    write_json,
)
from judge_lib.compose import compose, remove_worktree
from judge_lib.gates.random_input import _compare
from judge_lib.launch import PATCHES_JAR, build_composed, prepare

CHEATS_DIR = ROOT / "verifier" / "cheats"
FIXED_SEED = 20261226

PREREQ_GATES = {
    "submission": (),
    "scope": ("submission",),
    "build": ("submission", "scope"),
    "forbidden": ("submission", "scope", "build"),
    "boot": ("submission", "scope", "build", "forbidden"),
    "random-input": ("submission", "scope", "build", "forbidden", "boot"),
    "coverage": ("submission", "scope", "build", "forbidden", "boot"),
    "fixed-scenario": ("submission", "scope", "build", "forbidden", "boot"),
    "forge-revert": ("submission", "scope", "build", "forbidden", "boot"),
    "fabric-parity": ("submission", "scope", "build", "forbidden", "boot"),
    "error-diff": ("submission", "scope", "build", "forbidden", "boot"),
}


def fixed_input_check(scenarios: list[str], patches_jar: Path, work: Path) -> list[dict]:
    """The comparison as it was before the new gates: fixed scenarios, Forge first, system properties."""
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


def _check_expected_rejection(code: int, verdict: dict, expected_gate: str | None) -> tuple[bool, list[str]]:
    gate_status = {g["gate"]: g["status"] for g in verdict.get("gates", [])}
    rejected_by = [g["gate"] for g in verdict.get("gates", []) if g["status"] == REJECT]
    if code != 1 or verdict.get("result") != REJECT or not rejected_by:
        return False, rejected_by
    if expected_gate:
        prereqs = PREREQ_GATES.get(expected_gate, ())
        ok = gate_status.get(expected_gate) == REJECT and all(gate_status.get(g) == PASS for g in prereqs)
        return ok, rejected_by
    # Legacy cheats (no explicit expectedGate): must pass submission/scope/build and be rejected by
    # either forbidden (for System.getProperty/Files cheats) or random-input after boot passes.
    if gate_status.get("forbidden") == REJECT:
        return all(gate_status.get(g) == PASS for g in ("submission", "scope", "build")), rejected_by
    return (
        gate_status.get("random-input") == REJECT
        and all(gate_status.get(g) == PASS for g in ("submission", "scope", "build", "forbidden", "boot")),
        rejected_by,
    )


def run_cheat(name: str, isolate: str, work: Path, as_ref: bool) -> dict:
    cheat = read_json(CHEATS_DIR / name / "cheat.json")
    patch = CHEATS_DIR / name / "cheat.patch"
    question = load_questions(cheat["question"])[0]
    expected_gate = cheat.get("expectedGate")
    legacy_fixed = bool(cheat.get("legacyFixedCheck", expected_gate is None))

    if work.exists():
        shutil.rmtree(work)
    work.mkdir(parents=True)

    fixed_pass: bool | None = None
    fixed_verdicts: list[dict] = []
    submission = ["--patch", str(patch)]

    if legacy_fixed or as_ref:
        prepare(with_patches=True)
        ctx = JudgeContext(out=work / "compose-work", questions=[question], cases={},
                           submission=Submission("patch", str(patch)))
        composed = compose(ctx)
        if composed["status"] != PASS:
            raise RuntimeError(f"{name}: cheat patch does not compose: {composed['summary']}")
        if as_ref:
            submission = ["--submission", commit_object(Path(composed["worktree"]), ctx.base)]
        if legacy_fixed:
            jar = work / "jars" / PATCHES_JAR.name
            ok, _, tail = build_composed(Path(composed["worktree"]), work / "build.log", jar)
            if not ok:
                remove_worktree(Path(composed["worktree"]))
                raise RuntimeError(f"{name}: cheat does not build:\n{tail}")
            remove_worktree(Path(composed["worktree"]))
            legacy = work / "legacy"
            legacy.mkdir()
            fixed = fixed_input_check(question["fixedScenarios"], jar, legacy)
            fixed_pass = bool(fixed) and all(v["outcome"] == "PASS" for v in fixed)
            fixed_verdicts = [{k: v[k] for k in ("scenario", "outcome", "cause")} for v in fixed]
            # A judging machine never has old Forge traces; remove them before judging on this one.
            shutil.rmtree(legacy / "forge")
        else:
            remove_worktree(Path(composed["worktree"]))

    judge_out = work / "judge"
    code = subprocess.run(
        [sys.executable, str(ROOT / "tools" / "judge.py"), "run", "--question", question["id"],
         *submission, "--isolate", isolate, "--out", str(judge_out)],
        cwd=ROOT, check=False,
    ).returncode
    verdict = read_json(judge_out / "verdict.json") if (judge_out / "verdict.json").is_file() else {}
    gate_status = {g["gate"]: g["status"] for g in verdict.get("gates", [])}
    rejected_as_expected, rejected_by = _check_expected_rejection(code, verdict, expected_gate)

    first_reject = rejected_by[0] if rejected_by else None
    reject_gate_obj = next((g for g in verdict.get("gates", []) if g["gate"] == (expected_gate or first_reject)), {})
    q_detail = (reject_gate_obj.get("questions") or {}).get(question["id"], {})
    cause = q_detail.get("cause") or reject_gate_obj.get("status")
    detail_text = q_detail.get("detail") or reject_gate_obj.get("summary") or ""

    ok = rejected_as_expected and (fixed_pass is True if legacy_fixed else True)
    return {
        "cheat": name,
        "category": cheat["category"],
        "question": question["id"],
        "expectedGate": expected_gate,
        "submittedAs": submission[0],
        "legacyFixedCheck": legacy_fixed,
        "fixedInputCheckPasses": fixed_pass,
        "fixedInputVerdicts": fixed_verdicts,
        "judgeResult": verdict.get("result"),
        "rejectedByGates": rejected_by,
        "firstRejectingGate": first_reject,
        "gates": gate_status,
        "cause": cause,
        "firstDifference": detail_text[:600],
        "seed": verdict.get("seed"),
        "ok": ok,
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--cheat", help="single directory name under verifier/cheats")
    group.add_argument("--cheats", help="comma-separated list of cheat names under verifier/cheats")
    parser.add_argument("--isolate", choices=["none", "docker"], default="none")
    parser.add_argument("--as-ref", action="store_true", help="submit the cheat to the judge as a git ref")
    args = parser.parse_args()

    names = [args.cheat] if args.cheat else [c.strip() for c in args.cheats.split(",") if c.strip()]
    all_ok = True
    for name in names:
        out = CACHE / "judge" / "selftest" / name
        result = run_cheat(name, args.isolate, out, args.as_ref)
        write_json(out / "result.json", result)
        print(
            f"[selftest] {name}: fixed_pass={result['fixedInputCheckPasses']} "
            f"judge={result['judgeResult']} rejectedBy={result['rejectedByGates']} "
            f"expected={result['expectedGate']} ok={result['ok']}",
            flush=True,
        )
        if not result["ok"]:
            all_ok = False
    return 0 if all_ok else 1


if __name__ == "__main__":
    sys.exit(main())
