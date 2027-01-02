"""Real Forge and the submission get the same freshly generated inputs; the traces must match (D29.2)."""

from __future__ import annotations

import json
import os
import re
import shutil
import subprocess
from pathlib import Path

from dump_real_forge_classes import find_jar
from env_utils import java17_exe

from judge_lib.common import CACHE, INVALID, PASS, REJECT, ROOT, RULES_JSON, JudgeContext, gate_result, write_json
from judge_lib.launch import VERIFIER_JAR

NAME = "random-input"
ORDER = 10
STAGE = "judge"

_CASE_IN_LINE = re.compile(r'"case":(\d+)')


def forge_trace_problem(trace_file: Path, case_count: int) -> str | None:
    """Real Forge must have finished every case, otherwise nothing can be concluded."""
    if not trace_file.is_file():
        return "no Forge trace"
    lines = [line for line in trace_file.read_text(encoding="utf-8").splitlines() if line.strip()]
    if len(lines) < 2 or json.loads(lines[-1]).get("status") != "COMPLETED":
        return "Forge trace did not complete"
    done = [json.loads(line) for line in lines[1:-1] if '"cases.done"' in line]
    if len(done) != 1 or done[0]["data"].get("count") != case_count:
        return f"Forge did not run all {case_count} cases"
    return None


def failing_case(detail: str) -> int | None:
    """Case index from the Forge line of a difference, else the actual line, else the one before."""
    for prefix in ("forge:", "actual:", "previous:"):
        for line in detail.splitlines():
            if line.strip().startswith(prefix):
                match = _CASE_IN_LINE.search(line)
                if match:
                    return int(match.group(1))
    return None


def _compare(
    names: list[str],
    forge_dir: Path,
    actual_dir: Path,
    work: Path,
    *,
    remap_intermediary: bool = True,
) -> list[dict]:
    scenario_list = work / "scenarios.txt"
    scenario_list.write_text("\n".join(names) + "\n", encoding="utf-8")
    report = work / "report.json"
    gson = find_jar(CACHE / "forge-server" / "libraries", "gson-*.jar")
    jvm_props = [f"-Drotcennoc.cacheDir={CACHE}"]
    if remap_intermediary:
        jvm_props.append("-Drotcennoc.remapIntermediary=true")
    subprocess.run(
        [java17_exe(), *jvm_props, "-cp", os.pathsep.join([str(VERIFIER_JAR), str(gson)]),
         "io.github.lijiahua1024.rotcennoc.verifier.CompareMain",
         str(scenario_list), str(forge_dir), str(actual_dir), str(RULES_JSON), str(report)],
        cwd=ROOT, check=False,
    )
    return json.loads(report.read_text(encoding="utf-8")) if report.is_file() else []


def evaluate(ctx: JudgeContext) -> dict:
    work = ctx.out / "compare"
    if work.exists():
        shutil.rmtree(work)
    forge_dir, actual_dir = work / "forge", work / "actual"
    forge_dir.mkdir(parents=True)
    actual_dir.mkdir(parents=True)
    scenarios = {s["name"]: s for s in ctx.cases["scenarios"]}
    results: dict[str, dict] = {}
    comparable = []
    for name, scenario in scenarios.items():
        problem = forge_trace_problem(ctx.forge_dir / f"{name}.jsonl", len(scenario["cases"]))
        if problem:
            results[name] = {"status": INVALID, "cause": "FORGE", "detail": problem}
            continue
        comparable.append(name)
        shutil.copyfile(ctx.forge_dir / f"{name}.jsonl", forge_dir / f"{name}.jsonl")
        # Only the expected files are taken from the submission's side.
        source = ctx.actual_dir / f"{name}.jsonl"
        if source.is_file():
            shutil.copyfile(source, actual_dir / f"{name}.jsonl")

    verdicts = {v["scenario"]: v for v in (_compare(comparable, forge_dir, actual_dir, work) if comparable else [])}
    for name in comparable:
        verdict = verdicts.get(name)
        if verdict is None:
            results[name] = {"status": INVALID, "cause": "COMPARE", "detail": "comparison produced no verdict"}
            continue
        status = {"PASS": PASS, "FAIL": REJECT}.get(verdict["outcome"], INVALID)
        entry = {"status": status, "cause": verdict["cause"], "cases": len(scenarios[name]["cases"]),
                 "detail": verdict["detail"][:2000]}
        if status != PASS:
            evidence = [str(forge_dir / f"{name}.jsonl"), str(actual_dir / f"{name}.jsonl")]
            index = failing_case(verdict["detail"])
            if index is not None:
                case_file = work / f"{name}-case{index}.json"
                write_json(case_file, scenarios[name]["cases"][index])
                entry["case"] = index
                evidence.append(str(case_file))
            entry["evidence"] = evidence
        results[name] = entry

    statuses = [r["status"] for r in results.values()]
    status = REJECT if REJECT in statuses else INVALID if INVALID in statuses or not statuses else PASS
    passed = sum(1 for s in statuses if s == PASS)
    return gate_result(NAME, status, f"{passed}/{len(statuses)} question(s) match real Forge on new inputs",
                       questions=results, evidence=[str(work / "report.json")])
