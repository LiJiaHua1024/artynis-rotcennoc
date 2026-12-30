"""Paths and result types shared by the compat judge."""

from __future__ import annotations

import hashlib

from judge_lib.common import CACHE, INVALID, PASS, REJECT, ROOT, gate_result, overall, read_json, write_json

__all__ = [
    "CACHE", "INVALID", "PASS", "REJECT", "ROOT", "gate_result", "overall", "read_json", "write_json",
    "FIXTURES_DIR", "RUNNER_DIR", "JUDGE_DIR", "RULES_FILE", "FORBIDDEN_RULES", "GATE_ORDER",
    "GateFailure", "Infrastructure", "reserved_group",
]

FIXTURES_DIR = ROOT / "verifier" / "compat-fixtures"
RUNNER_DIR = ROOT / "verifier" / "compat-runner"
JUDGE_DIR = ROOT / "verifier" / "compat-judge"
RULES_FILE = JUDGE_DIR / "rules.json"
FORBIDDEN_RULES = ROOT / "verifier" / "gates" / "forbidden-calls.json"

GATE_ORDER = ("scope", "format", "target", "build", "forbidden", "truth", "sensitivity", "checkpoints",
              "parity", "needed", "mismatch", "generated-code", "error-diff", "existing", "forge-cost", "supersede")


class GateFailure(Exception):
    """The submission is at fault: the named gate rejects it."""

    def __init__(self, gate: str, errors: list[str]):
        super().__init__(f"{gate}: " + "; ".join(errors))
        self.gate = gate
        self.errors = errors


class Infrastructure(Exception):
    """Something unrelated to the submission failed, so no verdict can be drawn."""


def reserved_group(project_id: str) -> bool:
    """D22: Modrinth projects whose SHA-256 starts with 0-3 are held back until stage 6."""
    return hashlib.sha256(project_id.encode("utf-8")).hexdigest()[0] in "0123"
