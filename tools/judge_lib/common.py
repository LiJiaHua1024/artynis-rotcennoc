"""Shared paths, question registry, plans and result types for the judge."""

from __future__ import annotations

import hashlib
import json
import random
import secrets
import subprocess
from dataclasses import dataclass, field
from pathlib import Path

from judge_lib import cases as case_generators

ROOT = Path(__file__).resolve().parent.parent.parent
CACHE = ROOT / ".cache"
QUESTIONS_DIR = ROOT / "verifier" / "questions"
RULES_JSON = ROOT / "verifier" / "rules.json"

PASS = "PASS"
REJECT = "REJECT"
INVALID = "INVALID"
EXIT_CODES = {PASS: 0, REJECT: 1, INVALID: 2}


def write_json(path: Path, data) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")


def read_json(path: Path):
    return json.loads(path.read_text(encoding="utf-8"))


def git(*args: str, cwd: Path = ROOT, check: bool = True) -> subprocess.CompletedProcess:
    return subprocess.run(["git", "-C", str(cwd), *args], capture_output=True, text=True,
                          encoding="utf-8", errors="replace", check=check)


def gate_result(gate: str, status: str, summary: str, **extra) -> dict:
    return {"gate": gate, "status": status, "summary": summary, **extra}


def overall(results: list[dict], expected: list[str]) -> str:
    """REJECT beats INVALID beats PASS; a gate that never reported is INVALID, not a pass."""
    statuses = {r["gate"]: r["status"] for r in results}
    if REJECT in statuses.values():
        return REJECT
    if INVALID in statuses.values() or any(statuses.get(name) != PASS for name in expected):
        return INVALID
    return PASS


# ---------------------------------------------------------------------------
# Questions and plans
# ---------------------------------------------------------------------------
def load_questions(spec: str, directory: Path = QUESTIONS_DIR) -> list[dict]:
    available = {p.stem: p for p in sorted(directory.glob("*.json"))}
    wanted = list(available) if spec.strip() == "all" else [q.strip() for q in spec.split(",") if q.strip()]
    if not wanted:
        raise ValueError("No question id given")
    questions = []
    for qid in wanted:
        if qid not in available:
            raise ValueError(f"Unknown question {qid!r}; available: {', '.join(available)}")
        question = read_json(available[qid])
        if question.get("id") != qid:
            raise ValueError(f"{available[qid]}: id does not match the file name")
        if question["random"]["generator"] not in case_generators.GENERATORS:
            raise ValueError(f"{qid}: unknown generator {question['random']['generator']}")
        if question.get("regressionOnly"):
            if question.get("files") or question.get("sharedFiles") or question.get("mutations"):
                raise ValueError(f"{qid}: regressionOnly question must have empty files, sharedFiles, and mutations")
        d31 = question.get("d31")
        if d31 is not None:
            if not isinstance(d31, dict):
                raise ValueError(f"{qid}: d31 must be a JSON object")
            d31_fixed = d31.get("fabricPriorityFixedScenarios") or []
            fixed_set = set(question.get("fixedScenarios") or [])
            unknown_d31 = [s for s in d31_fixed if s not in fixed_set]
            if unknown_d31:
                raise ValueError(f"{qid}: d31.fabricPriorityFixedScenarios not in fixedScenarios: {unknown_d31}")
            if fixed_set and fixed_set.issubset(set(d31_fixed)) and not question.get("fabricGroup"):
                raise ValueError(f"{qid}: all fixedScenarios are D31-exempt so fabricGroup is required")
        questions.append(question)
    return questions


def new_seed() -> int:
    return secrets.randbits(63)


def _digest(text: str) -> int:
    return int.from_bytes(hashlib.sha256(text.encode("utf-8")).digest(), "big")


def build_cases(
    questions: list[dict],
    seed: int,
    requested_questions: list[dict] | None = None,
    *,
    explicit_request: bool = True,
) -> dict:
    """The document handed to the game processes. It must never contain the seed."""
    scenarios = []
    for question in questions:
        qid = question["id"]
        spec = question["random"]
        rng = random.Random(_digest(f"{seed}/{qid}"))
        arena = case_generators.rand_arena(rng)
        cases = case_generators.GENERATORS[spec["generator"]](rng, spec["cases"], arena)
        for index, case in enumerate(cases):
            case["levelSeed"] = _digest(f"{seed}/{qid}/level/{index}") >> 193
        scenario = {"name": qid, "generator": spec["generator"], "dayTime": rng.randrange(24000),
                    "gameTime": rng.randrange(1000, 10_000_000), "cases": cases}
        if spec["generator"] in case_generators.POSITIONAL:
            scenario["arena"] = arena  # the harness force-loads it
        scenarios.append(scenario)
    server = case_generators.server_settings(random.Random(_digest(f"{seed}/server")))
    req = requested_questions if requested_questions is not None else questions
    return {
        "format": 1,
        "requestedQuestions": [q["id"] for q in req],
        "explicitRequest": explicit_request,
        "server": server,
        "scenarios": scenarios,
    }


@dataclass
class Submission:
    kind: str = "none"  # none | ref | patch
    value: str = ""

    def describe(self) -> str:
        return "the base itself" if self.kind == "none" else f"{self.kind} {self.value}"


@dataclass
class JudgeContext:
    out: Path
    questions: list[dict]
    cases: dict
    submission: Submission = field(default_factory=Submission)
    requested_questions: list[dict] | None = None
    explicit_request: bool = True
    isolation: str = "none"
    base: str = ""
    compose: dict | None = None
    build: dict | None = None
    run: dict | None = None  # the submission side's run, as reported by the actual phase
    fixed_run: dict | None = None
    fabric_run: dict | None = None
    actual_dir: Path | None = None
    forge_dir: Path | None = None
    fixed_actual_dir: Path | None = None
    fixed_forge_dir: Path | None = None
    fabric_actual_dir: Path | None = None
    fabric_pure_dir: Path | None = None
