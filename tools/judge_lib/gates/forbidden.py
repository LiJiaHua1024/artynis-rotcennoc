"""Forbidden-call gate: scans the built patches jar with ASM and rejects disallowed APIs, strings,
bootstraps, Mixin targets and native methods that were not already in the base jar (D29.4).
"""

from __future__ import annotations

import json
import os
import subprocess
from pathlib import Path

from dump_real_forge_classes import find_jar
from env_utils import java17_exe

from judge_lib.common import CACHE, INVALID, PASS, REJECT, ROOT, JudgeContext, gate_result, write_json
from judge_lib.launch import PATCHES_JAR, VERIFIER_JAR

NAME = "forbidden"
ORDER = 10
STAGE = "build"

RULES_FILE = ROOT / "verifier" / "gates" / "forbidden-calls.json"


def _scanner_classpath() -> str:
    libs = CACHE / "forge-server" / "libraries"
    asm_jar = find_jar(libs, "asm-9.*.jar")
    asm_tree_jar = find_jar(libs, "asm-tree-9.*.jar")
    gson_jar = find_jar(libs, "gson-*.jar")
    return os.pathsep.join([str(VERIFIER_JAR), str(asm_jar), str(asm_tree_jar), str(gson_jar)])


def scan_jars(base_jar: Path, submission_jar: Path, out_file: Path, rules_file: Path = RULES_FILE) -> tuple[int, list[dict], str]:
    proc = subprocess.run(
        [
            java17_exe(),
            "-cp",
            _scanner_classpath(),
            "io.github.lijiahua1024.rotcennoc.verifier.gate.ForbiddenCallScanner",
            str(rules_file),
            str(base_jar),
            str(submission_jar),
            str(out_file),
        ],
        cwd=ROOT,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    if out_file.is_file():
        return proc.returncode, json.loads(out_file.read_text(encoding="utf-8")), (proc.stdout + proc.stderr).strip()
    return proc.returncode, [], (proc.stdout + proc.stderr).strip()


def evaluate(ctx: JudgeContext) -> dict:
    out_file = ctx.out / "forbidden.json"
    built = ctx.build or {}
    if built.get("status") != PASS:
        write_json(out_file, [])
        return gate_result(NAME, INVALID, "skipped: submission did not build", evidence=[str(out_file)])

    base_jar = Path(built.get("baseJar") or PATCHES_JAR)
    sub_jar = Path(built.get("patchesJar") or PATCHES_JAR)
    if not base_jar.is_file() or not sub_jar.is_file():
        write_json(out_file, [])
        return gate_result(NAME, INVALID, f"missing jar(s) for scan: base={base_jar} sub={sub_jar}",
                           evidence=[str(out_file)])

    if base_jar.resolve() == sub_jar.resolve():
        write_json(out_file, [])
        return gate_result(NAME, PASS, "no jar changes (judging base)", violations=[], evidence=[str(out_file)])

    rc, violations, output = scan_jars(base_jar, sub_jar, out_file)
    if rc == 0 and not violations:
        return gate_result(NAME, PASS, "no forbidden calls, strings, targets or native methods",
                           violations=[], evidence=[str(out_file)])
    if rc == 1 and violations:
        preview = "; ".join(
            f"{v['class']}#{v['method']} -> {v['reference']} ({v['rule']})"
            for v in violations[:5]
        )
        return gate_result(
            NAME,
            REJECT,
            f"{len(violations)} forbidden bytecode reference(s): {preview}",
            violations=violations,
            evidence=[str(out_file)],
        )
    return gate_result(
        NAME,
        INVALID,
        f"forbidden-call scanner failed (exit {rc}): {output[:500]}",
        evidence=[str(out_file)],
    )
