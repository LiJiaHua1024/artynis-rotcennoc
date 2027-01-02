"""Rescan every question merged on stage3/trial against the current scenario allowlist rules.

Task 35 round 2 rework pass criterion (reports/35-review.md):
    Rescan all merged questions on branch stage3/trial under the new default-deny rules,
    listing every rejected question id and its disallowed/forbidden bytecode references.
"""

from __future__ import annotations

import argparse
import json
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

TOOLS_DIR = Path(__file__).resolve().parent
if str(TOOLS_DIR) not in sys.path:
    sys.path.insert(0, str(TOOLS_DIR))

from env_utils import gradlew_cmd, jdk17_env
from judge_lib.common import ROOT, write_json
from judge_lib.launch import HARNESS_JAR, VERIFIER_JAR
import judge_question_test as jqt


def _git(*args: str) -> str:
    proc = subprocess.run(
        ["git", "-C", str(ROOT), *args],
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=True,
    )
    return proc.stdout


def _git_bytes(*args: str) -> bytes:
    proc = subprocess.run(
        ["git", "-C", str(ROOT), *args],
        capture_output=True,
        check=True,
    )
    return proc.stdout


def _list_tree_files(ref: str, rel_dir: str) -> list[str]:
    out = _git("ls-tree", "-r", "--name-only", ref, "--", rel_dir)
    return [ln.strip() for ln in out.splitlines() if ln.strip()]


def scan_ref_questions(
    ref: str,
    out_dir: Path,
    *,
    rules_path: Path = jqt.SCENARIO_RULES_JSON,
    skip_verifier_build: bool = False,
) -> dict:
    out_dir = out_dir.resolve()
    out_dir.mkdir(parents=True, exist_ok=True)
    commit = _git("rev-parse", ref).strip()

    desc_paths = [
        p for p in _list_tree_files(commit, jqt.QUESTION_TESTS_REL)
        if Path(p).name.startswith("Q") and p.endswith(".json")
    ]
    src_paths = [
        p for p in _list_tree_files(commit, jqt.SCENARIO_SRC_REL)
        if p.endswith(".java")
    ]
    question_ids = sorted(Path(p).stem for p in desc_paths)
    if not question_ids:
        raise RuntimeError(f"No question descriptors found on {ref} ({commit})")

    if not skip_verifier_build or not VERIFIER_JAR.is_file():
        subprocess.run(
            [*gradlew_cmd(ROOT), "--no-daemon", ":verifier:jar"],
            cwd=ROOT,
            env=jdk17_env(),
            check=True,
        )

    q_tests_dir = ROOT / jqt.QUESTION_TESTS_REL
    q_src_dir = ROOT / jqt.SCENARIO_SRC_REL

    with tempfile.TemporaryDirectory(prefix="stage3-trial-backup-") as tmp:
        backup_root = Path(tmp)
        backup_tests = backup_root / "question-tests"
        backup_src = backup_root / "questions"
        shutil.copytree(q_tests_dir, backup_tests)
        shutil.copytree(q_src_dir, backup_src)
        try:
            shutil.rmtree(q_tests_dir)
            shutil.rmtree(q_src_dir)
            q_tests_dir.mkdir(parents=True, exist_ok=True)
            q_src_dir.mkdir(parents=True, exist_ok=True)

            for rel in desc_paths + src_paths:
                dest = ROOT / rel
                dest.parent.mkdir(parents=True, exist_ok=True)
                dest.write_bytes(_git_bytes("show", f"{commit}:{rel}"))

            wrapper = gradlew_cmd(ROOT / "testmods")
            testmod_dev_jar = ROOT / "testmods" / "build" / "libs" / "rotcennoc-testmod-0.1.0-unobfuscated.jar"
            if not testmod_dev_jar.is_file():
                subprocess.run(
                    [*wrapper, "--no-daemon", "assemble"],
                    cwd=ROOT / "testmods",
                    env=jdk17_env(),
                    check=True,
                )
            subprocess.run(
                [*wrapper, "-p", str(ROOT / "verifier" / "harness"), "--no-daemon", "assemble"],
                cwd=ROOT / "verifier" / "harness",
                env=jdk17_env(),
                check=True,
            )

            passed: list[str] = []
            rejected: list[dict] = []
            invalid: list[dict] = []
            per_question: list[dict] = []

            exemptions = jqt.load_reviewer_exemptions()
            for qid in question_ids:
                reviewer_ex = exemptions.get(qid) or {}
                qentry = {
                    "id": qid,
                    "scenarioClass": f"{jqt.SCENARIO_PKG}.{qid}Scenario",
                    "approvedAllowedOwners": [
                        e["owner"] for e in (reviewer_ex.get("allowedOwners") or []) if e.get("owner")
                    ],
                }
                ac = jqt._scan_scenario_anticheat(
                    HARNESS_JAR,
                    qentry,
                    out_dir / "per-question" / f"{qid}.json",
                    rules_path,
                )
                row = {
                    "id": qid,
                    "status": ac.get("status"),
                    "scannedClasses": ac.get("scannedClasses", 0),
                    "scannedClassNames": ac.get("scannedClassNames") or [],
                    "unexpectedClasses": ac.get("unexpectedClasses") or [],
                    "violations": ac.get("violations") or [],
                    "error": ac.get("error", ""),
                }
                per_question.append(row)
                if row["status"] == "PASS":
                    passed.append(qid)
                elif row["status"] == "REJECT":
                    rejected.append(row)
                else:
                    invalid.append(row)
        finally:
            shutil.rmtree(q_tests_dir, ignore_errors=True)
            shutil.rmtree(q_src_dir, ignore_errors=True)
            shutil.copytree(backup_tests, q_tests_dir)
            shutil.copytree(backup_src, q_src_dir)

    report = {
        "ref": ref,
        "commit": commit,
        "rulesFile": str(rules_path.relative_to(ROOT)).replace("\\", "/")
        if rules_path.is_relative_to(ROOT) else str(rules_path),
        "totalQuestions": len(question_ids),
        "sourceFiles": len(src_paths),
        "passedCount": len(passed),
        "rejectedCount": len(rejected),
        "invalidCount": len(invalid),
        "passedQuestions": passed,
        "rejectedQuestions": rejected,
        "invalidQuestions": invalid,
        "questions": per_question,
    }
    write_json(out_dir / "stage3-trial-scan-report.json", report)

    md_lines = [
        f"# stage3/trial 重扫结果（{commit[:7]}）",
        "",
        f"- 引用：`{ref}` (`{commit}`)",
        f"- 规则：`{report['rulesFile']}`",
        f"- 总题数：{report['totalQuestions']} | 通过：{report['passedCount']} | 被拒：{report['rejectedCount']} | 异常：{report['invalidCount']}",
        "",
    ]
    if rejected:
        md_lines.append("## 被拒题目与引用")
        md_lines.append("")
        for item in rejected:
            md_lines.append(f"### {item['id']}")
            for u in item["unexpectedClasses"]:
                md_lines.append(f"- unexpected class: `{u}`")
            for v in item["violations"]:
                md_lines.append(
                    f"- `{v.get('class')}#{v.get('method')}` -> `{v.get('reference')}` (`{v.get('rule')}`)"
                )
            md_lines.append("")
    if invalid:
        md_lines.append("## 扫描异常")
        md_lines.append("")
        for item in invalid:
            md_lines.append(f"- `{item['id']}`: {item['error']}")
        md_lines.append("")

    summary_md = "\n".join(md_lines)
    (out_dir / "stage3-trial-scan.md").write_text(summary_md, encoding="utf-8", newline="\n")
    print(summary_md, flush=True)
    return report


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ref", default="origin/stage3/trial")
    parser.add_argument("--out-dir", required=True)
    parser.add_argument("--rules", default=str(jqt.SCENARIO_RULES_JSON))
    parser.add_argument("--skip-verifier-build", action="store_true")
    parser.add_argument("--fail-on-reject", action="store_true")
    args = parser.parse_args()

    rep = scan_ref_questions(
        args.ref,
        Path(args.out_dir),
        rules_path=Path(args.rules).resolve(),
        skip_verifier_build=args.skip_verifier_build,
    )
    if rep["invalidCount"] > 0:
        return 2
    if args.fail_on_reject and rep["rejectedCount"] > 0:
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
