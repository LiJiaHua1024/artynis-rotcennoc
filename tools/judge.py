"""Judge a submitted implementation (D29). One entry point for every gate.

    uv run --project tools python tools/judge.py run --question t11-destroy-block --submission <git-ref>
    uv run --project tools python tools/judge.py run --question all --patch <file.patch> [--seed N]

Without --submission/--patch the checked-out base itself is judged.
Exit code: 0 PASS, 1 REJECT, 2 INVALID (nothing can be concluded).

Phases, which .github/workflows/judge.yml runs on separate machines:
    plan    pick the seed and generate the cases (the case file never contains the seed)
    actual  compose and build the submission, run it on Fabric + Artynis
    judge   run the same cases on real Forge, compare, write verdict.json and summary.md
The submission runs before real Forge does, so no answer exists while its code executes.
Gates live in tools/judge_lib/gates/; adding one does not change this file.
"""

from __future__ import annotations

import argparse
import shutil
import sys
import time
import traceback
from pathlib import Path

from judge_lib import gates as gate_registry
from judge_lib.common import (
    CACHE,
    EXIT_CODES,
    INVALID,
    PASS,
    REJECT,
    JudgeContext,
    Submission,
    build_cases,
    gate_result,
    load_questions,
    new_seed,
    overall,
    read_json,
    write_json,
)
from judge_lib.compose import compose, remove_worktree
from judge_lib.gates.fabric_parity import unique_fabric_groups
from judge_lib.gates.fixed_scenario import comparable_fixed_scenarios
from judge_lib.launch import (
    PATCHES_JAR,
    build_composed,
    prepare,
    run_actual,
    run_fabric_actual,
    run_fabric_pure,
    run_fixed_actual,
    run_fixed_forge,
    run_forge,
)


def _all_pass(results: list[dict]) -> bool:
    return all(r["status"] == PASS for r in results)


def _jvm_args(gates: list, attribute: str, ctx: JudgeContext) -> list[str]:
    return [arg for gate in gates if hasattr(gate, attribute) for arg in getattr(gate, attribute)(ctx)]


def plan(questions_spec: str, seed: int | None, out: Path, requested_spec: str | None = None,
         *, explicit_request: bool | None = None) -> Path:
    questions = load_questions(questions_spec)
    requested = load_questions(requested_spec) if requested_spec else questions
    seed = new_seed() if seed is None else seed
    if explicit_request is None:
        explicit_request = (requested_spec if requested_spec is not None else questions_spec).strip() != "all"
    write_json(out / "cases.json", build_cases(questions, seed, requested_questions=requested,
                                               explicit_request=explicit_request))
    write_json(out / "seed.json", {
        "seed": seed,
        "questions": [q["id"] for q in questions],
        "requestedQuestions": [q["id"] for q in requested],
        "explicitRequest": explicit_request,
    })
    print(f"[judge] planned {len(questions)} question(s) -> {out}")
    return out


def _context(plan_dir: Path, out: Path, submission: Submission) -> JudgeContext:
    cases = read_json(plan_dir / "cases.json")
    questions = load_questions(",".join(s["name"] for s in cases["scenarios"]))
    req_ids = cases.get("requestedQuestions") or [q["id"] for q in questions]
    requested = load_questions(",".join(req_ids))
    return JudgeContext(out=out, questions=questions, cases=cases, submission=submission,
                        requested_questions=requested,
                        explicit_request=bool(cases.get("explicitRequest", True)),
                        actual_dir=out / "actual", forge_dir=out / "forge",
                        fixed_actual_dir=out / "fixed-actual", fixed_forge_dir=out / "fixed-forge",
                        fabric_actual_dir=out / "fabric-actual", fabric_pure_dir=out / "fabric-pure")


def actual(plan_dir: Path, out: Path, submission: Submission, isolate: str) -> None:
    started = time.monotonic()
    if out.exists():
        shutil.rmtree(out)
    out.mkdir(parents=True)
    ctx = _context(plan_dir, out, submission)
    gates = gate_registry.discover()
    timings = {"prepareS": round(prepare(with_patches=True), 1)}

    ctx.compose = compose(ctx)
    results = [g.evaluate(ctx) for g in gates if g.STAGE == "source"]
    patches_jar = PATCHES_JAR
    if _all_pass(results):
        worktree = ctx.compose["worktree"]
        if worktree:
            log = out / "build.log"
            ok, seconds, tail = build_composed(Path(worktree), log, out / "patches.jar")
            timings["buildSubmissionS"] = round(seconds, 1)
            ctx.build = {"status": PASS if ok else REJECT, "evidence": [str(log)],
                         "baseJar": str(PATCHES_JAR), "patchesJar": str(out / "patches.jar"),
                         "summary": "the submission compiles" if ok else "the submission does not build:\n" + tail}
            patches_jar = out / "patches.jar"
        else:
            ctx.build = {"status": PASS, "summary": "base build", "evidence": [],
                         "baseJar": str(PATCHES_JAR), "patchesJar": str(PATCHES_JAR)}
        results += [g.evaluate(ctx) for g in gates if g.STAGE == "build"]
    if ctx.compose.get("worktree"):
        remove_worktree(Path(ctx.compose["worktree"]))

    run = None
    fixed_run = None
    fabric_run = None
    if _all_pass(results):
        run = run_actual(out / "server-actual", patches_jar, ctx.cases, ctx.actual_dir,
                         _jvm_args(gates, "actual_jvm_args", ctx), isolate)
        fixed_scenarios = comparable_fixed_scenarios(ctx.questions)
        if run.get("reachedHarness") and fixed_scenarios:
            fixed_run = run_fixed_actual(out / "server-fixed-actual", patches_jar, fixed_scenarios,
                                         ctx.fixed_actual_dir, isolate)
        fabric_groups = unique_fabric_groups(ctx.questions)
        if run.get("reachedHarness") and fabric_groups:
            fabric_run = run_fabric_actual(out / "server-fabric-actual", patches_jar, fabric_groups,
                                           ctx.fabric_actual_dir,
                                           _jvm_args(gates, "fabric_actual_jvm_args", ctx), isolate)
    timings["totalS"] = round(time.monotonic() - started, 1)
    write_json(out / "status.json", {"base": ctx.base, "submission": submission.describe(), "gates": results,
                                     "run": run, "fixedRun": fixed_run, "fabricRun": fabric_run,
                                     "isolation": isolate, "timings": timings})
    print(f"[judge] submission side done in {timings['totalS']}s -> {out}")


def judge(plan_dir: Path, actual_work: Path, out: Path) -> str:
    started = time.monotonic()
    out.mkdir(parents=True, exist_ok=True)
    status = read_json(actual_work / "status.json")
    ctx = _context(plan_dir, out, Submission())
    ctx.base, ctx.run, ctx.actual_dir = status["base"], status["run"], actual_work / "actual"
    ctx.fixed_run = status.get("fixedRun")
    ctx.fixed_actual_dir = actual_work / "fixed-actual"
    ctx.fabric_run = status.get("fabricRun")
    ctx.fabric_actual_dir = actual_work / "fabric-actual"
    gates = gate_registry.discover()
    # Only earlier-stage results are taken from the submission's machine, and only for their own names.
    earlier = [g.NAME for g in gates if g.STAGE != "judge"]
    results = [r for r in status["gates"] if r["gate"] in earlier]
    forge = None
    fixed_forge = None
    fabric_pure = None
    if _all_pass(results) and len(results) == len(earlier):
        judging = [g for g in gates if g.STAGE == "judge"]
        results += [g.evaluate(ctx) for g in judging if not getattr(g, "NEEDS_FORGE", True)]
        if _all_pass(results):
            prepare(with_patches=False)
            isolate = status.get("isolation", "none")
            ctx.isolation = isolate
            forge = run_forge(out / "server-forge", ctx.cases, ctx.forge_dir,
                              _jvm_args(gates, "forge_jvm_args", ctx), isolate=isolate)
            fixed_scenarios = comparable_fixed_scenarios(ctx.questions)
            if forge["reachedHarness"] and fixed_scenarios:
                fixed_forge = run_fixed_forge(out / "server-fixed-forge", fixed_scenarios,
                                              ctx.fixed_forge_dir, isolate=isolate)
            fabric_groups = unique_fabric_groups(ctx.questions)
            if forge["reachedHarness"] and fabric_groups:
                fabric_pure = run_fabric_pure(out / "server-fabric-pure", fabric_groups,
                                              ctx.fabric_pure_dir, isolate=isolate)
            if forge["reachedHarness"]:
                results += [g.evaluate(ctx) for g in judging if getattr(g, "NEEDS_FORGE", True)]
            else:
                reason = forge["harnessError"] or "real Forge never reached the harness"
                results.append(gate_result("forge", INVALID, reason, evidence=[forge["log"]]))

    expected = [g.NAME for g in gates]
    result = overall(results, expected)
    seed_file = plan_dir / "seed.json"
    seed = read_json(seed_file)["seed"] if seed_file.is_file() else None
    timings = {"actual": {**status["timings"], **((status["run"] or {}).get("timings") or {})},
               "fixedActual": (status.get("fixedRun") or {}).get("timings"),
               "fabricActual": (status.get("fabricRun") or {}).get("timings"),
               "forge": (forge or {}).get("timings"),
               "fixedForge": (fixed_forge or {}).get("timings"),
               "fabricPure": (fabric_pure or {}).get("timings"),
               "judgeS": round(time.monotonic() - started, 1)}
    verdict = {"result": result, "questions": [q["id"] for q in ctx.questions], "submission": status["submission"],
               "base": ctx.base, "seed": seed, "isolation": status["isolation"], "gates": results, "timings": timings}
    write_json(out / "verdict.json", verdict)
    summary = render_summary(verdict)
    (out / "summary.md").write_text(summary, encoding="utf-8", newline="\n")
    print(summary)
    return result


def render_summary(verdict: dict) -> str:
    lines = [f"## Verdict: {verdict['result']}", "",
             f"Submission: {verdict['submission']} on base {verdict['base'][:7]}. "
             f"Questions: {', '.join(verdict['questions'])}. Seed: {verdict['seed']}. "
             f"Isolation: {verdict['isolation']}.", "",
             "| gate | status | summary |", "|---|---|---|"]
    for gate in verdict["gates"]:
        summary = gate["summary"].splitlines()[0] if gate["summary"] else ""
        lines.append(f"| {gate['gate']} | {gate['status']} | {summary} |")
    for gate in verdict["gates"]:
        for qid, question in (gate.get("questions") or {}).items():
            if question["status"] == PASS:
                continue
            lines += ["", f"### {gate['gate']} rejected {qid}: {question['cause']}", "", "```",
                      question["detail"][:1500], "```", "Evidence: " + ", ".join(question.get("evidence", []))]
        if gate["status"] != PASS and not gate.get("questions"):
            lines += ["", f"### {gate['gate']}: {gate['status']}", "", "```", gate["summary"][:3000], "```",
                      "Evidence: " + ", ".join(gate.get("evidence", []))]
    lines += ["", "Machine time (ms unless noted):", "", "```", str(verdict["timings"]), "```", ""]
    return "\n".join(lines)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    for name in ("plan", "actual", "judge", "run"):
        sub = commands.add_parser(name)
        sub.add_argument("--out", default=str(CACHE / "judge" / name))
        if name in ("plan", "run"):
            sub.add_argument("--question", required=True, help="question id, comma separated ids, or all")
            sub.add_argument("--seed", type=int, help="reproduce an earlier run (default: fresh random seed)")
        if name in ("actual", "judge"):
            sub.add_argument("--plan", required=True)
        if name == "judge":
            sub.add_argument("--actual", required=True, help="output directory of the actual phase")
        if name in ("actual", "run"):
            group = sub.add_mutually_exclusive_group()
            group.add_argument("--submission", default="", help="git ref holding the change")
            group.add_argument("--patch", default="", help="patch file holding the change")
            sub.add_argument("--isolate", choices=["none", "docker"], default="none",
                             help="run the submission's game in a container (CI: docker)")
    args = parser.parse_args(argv)
    out = Path(args.out).resolve()
    submission = Submission()
    if getattr(args, "submission", ""):
        submission = Submission("ref", args.submission)
    elif getattr(args, "patch", ""):
        submission = Submission("patch", str(Path(args.patch).resolve()))

    try:
        if args.command == "plan":
            plan(args.question, args.seed, out)
            return 0
        if args.command == "actual":
            actual(Path(args.plan).resolve(), out, submission, args.isolate)
            return 0
        if args.command == "judge":
            return EXIT_CODES[judge(Path(args.plan).resolve(), Path(args.actual).resolve(), out)]
        plan_dir = plan(args.question, args.seed, out / "plan")
        actual(plan_dir, out / "work", submission, args.isolate)
        # If a sharedFile was modified and no files are outside scope, expand the judged question set
        # while keeping requestedQuestions fixed so scope checks still enforce the original question.
        work_status = read_json(out / "work" / "status.json")
        scope_gate = next((g for g in work_status.get("gates", []) if g.get("gate") == "scope"), None)
        missing_rejudge = (scope_gate or {}).get("missingRejudge") or []
        if missing_rejudge and not ((scope_gate or {}).get("scope") or {}).get("outside"):
            seed_doc = read_json(plan_dir / "seed.json")
            expanded = sorted(set(seed_doc["questions"]) | set(missing_rejudge))
            print(f"[judge] sharedFiles changed; expanding judged questions to {', '.join(expanded)}")
            plan_dir = plan(",".join(expanded), seed_doc["seed"], out / "plan",
                            requested_spec=",".join(seed_doc["requestedQuestions"]),
                            explicit_request=bool(seed_doc.get("explicitRequest", True)))
            actual(plan_dir, out / "work", submission, args.isolate)
        return EXIT_CODES[judge(plan_dir, out / "work", out)]
    except Exception:  # the judge itself failed: report it, never turn it into a verdict on the submission
        traceback.print_exc()
        return EXIT_CODES[INVALID]


if __name__ == "__main__":
    sys.exit(main())
