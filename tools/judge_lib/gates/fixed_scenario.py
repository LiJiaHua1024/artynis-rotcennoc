"""Fixed-scenario gate: compares the submission against real Forge on each question's frozen
fixedScenarios using untouched CompareMain and verifier/rules.json (D10, D29.1).
"""

from __future__ import annotations

import json
import shutil
from pathlib import Path

from judge_lib.common import INVALID, PASS, REJECT, JudgeContext, gate_result
from judge_lib.gates.random_input import _compare

NAME = "fixed-scenario"
ORDER = 30
STAGE = "judge"


def _forge_fixed_problem(trace_file: Path) -> str | None:
    if not trace_file.is_file():
        return "no Forge fixed trace"
    lines = [line for line in trace_file.read_text(encoding="utf-8").splitlines() if line.strip()]
    if len(lines) < 2:
        return "Forge fixed trace is incomplete"
    footer = json.loads(lines[-1])
    if footer.get("status") != "COMPLETED":
        return f"Forge fixed trace status={footer.get('status')}"
    return None


def d31_fabric_priority_fixed_scenarios(question: dict) -> set[str]:
    d31 = question.get("d31") or {}
    return set(d31.get("fabricPriorityFixedScenarios") or [])


def unique_fixed_scenarios(questions: list[dict]) -> list[str]:
    seen: set[str] = set()
    out: list[str] = []
    for q in questions:
        for s in q.get("fixedScenarios") or []:
            if s not in seen:
                seen.add(s)
                out.append(s)
    return out


def comparable_fixed_scenarios(questions: list[dict]) -> list[str]:
    """Fixed scenarios compared directly against real Forge (excluding D31 Fabric-priority ones)."""
    seen: set[str] = set()
    out: list[str] = []
    for q in questions:
        d31_skip = d31_fabric_priority_fixed_scenarios(q)
        for s in q.get("fixedScenarios") or []:
            if s not in d31_skip and s not in seen:
                seen.add(s)
                out.append(s)
    return out


def evaluate(ctx: JudgeContext) -> dict:
    all_scenarios = unique_fixed_scenarios(ctx.questions)
    if not all_scenarios:
        return gate_result(NAME, INVALID, "no fixedScenarios declared on questions", questions={})

    scenarios = comparable_fixed_scenarios(ctx.questions)
    work = ctx.out / "fixed-compare"
    if work.exists():
        shutil.rmtree(work)
    forge_dir, actual_dir = work / "forge", work / "actual"
    forge_dir.mkdir(parents=True)
    actual_dir.mkdir(parents=True)

    forge_problems: dict[str, str] = {}
    comparable: list[str] = []
    for name in scenarios:
        forge_src = (ctx.fixed_forge_dir / f"{name}.jsonl") if ctx.fixed_forge_dir else Path("")
        problem = _forge_fixed_problem(forge_src)
        if problem:
            forge_problems[name] = problem
            continue
        comparable.append(name)
        shutil.copyfile(forge_src, forge_dir / f"{name}.jsonl")
        actual_src = (ctx.fixed_actual_dir / f"{name}.jsonl") if ctx.fixed_actual_dir else Path("")
        if actual_src.is_file():
            shutil.copyfile(actual_src, actual_dir / f"{name}.jsonl")

    verdicts = {v["scenario"]: v for v in (_compare(comparable, forge_dir, actual_dir, work) if comparable else [])}

    results: dict[str, dict] = {}
    for q in ctx.questions:
        qid = q["id"]
        q_scens = list(q.get("fixedScenarios") or [])
        if not q_scens:
            results[qid] = {"status": INVALID, "cause": "NO_SCENARIO", "detail": "question declares no fixedScenarios"}
            continue
        d31_skip = d31_fabric_priority_fixed_scenarios(q)
        active_scens = [s for s in q_scens if s not in d31_skip]
        skipped_scens = [s for s in q_scens if s in d31_skip]
        if not active_scens:
            if not q.get("fabricGroup"):
                results[qid] = {
                    "status": INVALID,
                    "cause": "NO_FABRIC_GROUP",
                    "scenarios": q_scens,
                    "detail": "all fixedScenarios are declared D31 Fabric-priority but question has no fabricGroup",
                }
            else:
                results[qid] = {
                    "status": PASS,
                    "cause": "D31_FABRIC_PRIORITY",
                    "scenarios": q_scens,
                    "d31Skipped": skipped_scens,
                    "detail": "",
                }
            continue

        q_status = PASS
        q_cause = "OK"
        details: list[str] = []
        evidence: list[str] = []
        for scen in active_scens:
            if scen in forge_problems:
                if q_status != REJECT:
                    q_status = INVALID
                    q_cause = "FORGE"
                details.append(f"{scen}: {forge_problems[scen]}")
                continue
            v = verdicts.get(scen)
            if v is None:
                if q_status != REJECT:
                    q_status = INVALID
                    q_cause = "COMPARE"
                details.append(f"{scen}: comparison produced no verdict")
                continue
            outcome = v.get("outcome")
            if outcome == "FAIL":
                q_status = REJECT
                q_cause = v.get("cause", "FAIL")
                details.append(f"{scen}: {v.get('detail', '')[:1500]}")
                evidence.extend([str(forge_dir / f"{scen}.jsonl"), str(actual_dir / f"{scen}.jsonl")])
            elif outcome != "PASS":
                if q_status != REJECT:
                    q_status = INVALID
                    q_cause = v.get("cause", "INVALID")
                details.append(f"{scen}: {v.get('detail', '')[:1500]}")
        entry: dict = {"status": q_status, "cause": q_cause, "scenarios": q_scens, "detail": "\n".join(details)[:2000]}
        if skipped_scens:
            entry["d31Skipped"] = skipped_scens
        if evidence:
            entry["evidence"] = evidence
        results[qid] = entry

    statuses = [r["status"] for r in results.values()]
    status = REJECT if REJECT in statuses else INVALID if INVALID in statuses or not statuses else PASS
    passed = sum(1 for s in statuses if s == PASS)
    evidence_files = [str(work / "report.json")] if (work / "report.json").is_file() else []
    return gate_result(
        NAME,
        status,
        f"{passed}/{len(statuses)} question(s) match real Forge on fixed scenarios",
        questions=results,
        evidence=evidence_files,
    )
