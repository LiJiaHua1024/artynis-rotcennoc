"""Verification runner for Task 37 (question judge fixes).

Supports:
  --mode questions --questions Q0577,Q0906,...
      Stages historical / stage3/trial verification questions cleanly (restoring the working tree
      in finally) alongside working-tree questions, and runs judge_question_test.py.
  --mode stage3-trial --shard 1/3
      Extracts all merged questions on origin/stage3/trial (excluding nothing), shards them
      deterministically, and runs the full judge on the selected shard.
  --mode merge-stage3-trial --shards-dir <dir> --expected-shards 3
      Combines sharded origin/stage3/trial full-judge reports into one JSON + Markdown summary.
  --mode q408-batch
      Stages all 9 questions added on origin/q/4-08 (Q0535, Q0548, Q0576, Q0635, Q0728, Q0916,
      Q1204, Q1224, Q1341) and judges them in one batch to verify Item 8 (no cross-question log
      pollution from Q0535's crash) plus Item 4 (Q0576, Q1341).
  --mode inspect-forge-resource
      Lists all classes in net/minecraftforge/resource/ inside the cached Forge universal jar.
"""

from __future__ import annotations

import argparse
import json
import shutil
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

TOOLS_DIR = Path(__file__).resolve().parent
if str(TOOLS_DIR) not in sys.path:
    sys.path.insert(0, str(TOOLS_DIR))

from dump_real_forge_classes import FORGE_FULL
from judge_lib.common import CACHE, ROOT, read_json, write_json
import judge_question_test as jqt

# Historical git refs where each dropped/trial verification scenario lives.
QUESTION_SOURCES: dict[str, str] = {
    "Q0577": "a967211",
    "Q0906": "73ecf12",
    "Q1193": "73ecf12",
    "Q1402": "d678ca1",
    "Q0853": "e23d765",
    "Q1112": "origin/stage3/trial",
    "Q1341": "origin/q/4-08",
    "Q0576": "origin/q/4-08",
    "Q0582": "origin/q/3-06",
    "Q0012": "73ecf12",
    "Q0622": "origin/stage3/trial",
}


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


def inspect_forge_resource(out_dir: Path) -> int:
    out_dir.mkdir(parents=True, exist_ok=True)
    jar = CACHE / "downloads" / f"forge-{FORGE_FULL}-universal.jar"
    if not jar.is_file():
        jar = ROOT / "verifier" / ".cache" / "downloads" / f"forge-{FORGE_FULL}-universal.jar"
    if not jar.is_file():
        print(f"Forge universal jar not found: {jar}", file=sys.stderr)
        return 2
    classes: list[str] = []
    with zipfile.ZipFile(jar) as zf:
        for name in sorted(zf.namelist()):
            if name.startswith("net/minecraftforge/resource/") and name.endswith(".class"):
                classes.append(name[:-6])
    write_json(out_dir / "forge-resource-classes.json", {"jar": str(jar), "classes": classes})
    print("=== net/minecraftforge/resource/ classes in Forge universal jar ===")
    for c in classes:
        print(f"  {c}")
    return 0


def run_verify_questions(qids: list[str], out_dir: Path, isolate: str, skip_prepare: bool) -> int:
    out_dir = out_dir.resolve()
    out_dir.mkdir(parents=True, exist_ok=True)

    q_tests_dir = ROOT / jqt.QUESTION_TESTS_REL
    q_src_dir = ROOT / jqt.SCENARIO_SRC_REL

    staged_info: dict[str, str] = {}
    with tempfile.TemporaryDirectory(prefix="task37-q-backup-") as tmp:
        backup_root = Path(tmp)
        backup_tests = backup_root / "question-tests"
        backup_src = backup_root / "questions"
        shutil.copytree(q_tests_dir, backup_tests)
        shutil.copytree(q_src_dir, backup_src)
        try:
            for qid in qids:
                desc_dest = q_tests_dir / f"{qid}.json"
                src_dest = q_src_dir / f"{qid}Scenario.java"
                if desc_dest.is_file() and src_dest.is_file():
                    staged_info[qid] = "worktree"
                    continue
                ref = QUESTION_SOURCES.get(qid)
                if not ref:
                    raise ValueError(f"Question {qid} not in worktree and has no historical ref in QUESTION_SOURCES")
                desc_rel = f"{jqt.QUESTION_TESTS_REL}/{qid}.json"
                src_rel = f"{jqt.SCENARIO_SRC_REL}/{qid}Scenario.java"
                desc_dest.write_bytes(_git_bytes("show", f"{ref}:{desc_rel}"))
                src_dest.write_bytes(_git_bytes("show", f"{ref}:{src_rel}"))
                staged_info[qid] = ref

            rep = jqt.judge_questions(
                ",".join(qids),
                out_dir=out_dir / "judge",
                isolate=isolate,
                skip_prepare=skip_prepare,
                skip_build=False,
            )
            rep["stagedSources"] = staged_info
            write_json(out_dir / "verify-questions-report.json", rep)
            return jqt.EXIT_CODES[rep["verdict"]]
        finally:
            shutil.rmtree(q_tests_dir, ignore_errors=True)
            shutil.rmtree(q_src_dir, ignore_errors=True)
            shutil.copytree(backup_tests, q_tests_dir)
            shutil.copytree(backup_src, q_src_dir)


def run_stage3_trial_shard(ref: str, shard_spec: str, out_dir: Path, isolate: str, skip_prepare: bool) -> int:
    out_dir = out_dir.resolve()
    out_dir.mkdir(parents=True, exist_ok=True)
    commit = _git("rev-parse", ref).strip()

    idx_s, total_s = shard_spec.split("/", 1)
    shard_idx = int(idx_s)
    shard_total = int(total_s)
    if shard_idx < 1 or shard_idx > shard_total:
        raise ValueError(f"Invalid shard {shard_spec!r}")

    desc_paths = sorted(
        p for p in _list_tree_files(commit, jqt.QUESTION_TESTS_REL)
        if Path(p).name.startswith("Q") and p.endswith(".json")
    )
    src_paths = sorted(
        p for p in _list_tree_files(commit, jqt.SCENARIO_SRC_REL)
        if p.endswith(".java")
    )
    all_qids = [Path(p).stem for p in desc_paths]
    selected = [qid for i, qid in enumerate(all_qids) if (i % shard_total) == (shard_idx - 1)]
    if not selected:
        raise RuntimeError(f"Empty shard {shard_spec} from {len(all_qids)} questions")

    print(
        f"[task37-trial] ref={ref} ({commit[:7]}) shard={shard_idx}/{shard_total} "
        f"({len(selected)}/{len(all_qids)}): {','.join(selected)}",
        flush=True,
    )

    q_tests_dir = ROOT / jqt.QUESTION_TESTS_REL
    q_src_dir = ROOT / jqt.SCENARIO_SRC_REL

    with tempfile.TemporaryDirectory(prefix="task37-trial-backup-") as tmp:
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

            rep = jqt.judge_questions(
                ",".join(selected),
                out_dir=out_dir / f"shard-{shard_idx}-of-{shard_total}",
                isolate=isolate,
                skip_prepare=skip_prepare,
                skip_build=False,
            )
            shard_doc = {
                "ref": ref,
                "commit": commit,
                "shardIndex": shard_idx,
                "shardTotal": shard_total,
                "allQuestionIds": all_qids,
                "selectedQuestionIds": selected,
                "report": rep,
            }
            write_json(out_dir / f"stage3-trial-shard-{shard_idx}-of-{shard_total}.json", shard_doc)
            return jqt.EXIT_CODES[rep["verdict"]]
        finally:
            shutil.rmtree(q_tests_dir, ignore_errors=True)
            shutil.rmtree(q_src_dir, ignore_errors=True)
            shutil.copytree(backup_tests, q_tests_dir)
            shutil.copytree(backup_src, q_src_dir)


def merge_stage3_trial_shards(shards_dir: Path, expected_shards: int, out_dir: Path) -> int:
    out_dir.mkdir(parents=True, exist_ok=True)
    shard_files = sorted(shards_dir.rglob("stage3-trial-shard-*.json"))
    if len(shard_files) != expected_shards:
        print(f"Expected {expected_shards} shard files, found {len(shard_files)}: {shard_files}", file=sys.stderr)
        return 2

    all_questions_by_id: dict[str, dict] = {}
    expected_qids: list[str] = []
    commit = ""
    ref = ""
    for sf in shard_files:
        doc = read_json(sf)
        commit = doc.get("commit", commit)
        ref = doc.get("ref", ref)
        if not expected_qids:
            expected_qids = list(doc.get("allQuestionIds") or [])
        for q in (doc.get("report") or {}).get("questions") or []:
            all_questions_by_id[q["id"]] = q

    missing = [qid for qid in expected_qids if qid not in all_questions_by_id]
    ordered = [all_questions_by_id[qid] for qid in expected_qids if qid in all_questions_by_id]
    counts: dict[str, int] = {}
    for q in ordered:
        v = q.get("verdict", "UNKNOWN")
        counts[v] = counts.get(v, 0) + 1

    merged = {
        "ref": ref,
        "commit": commit,
        "totalQuestions": len(expected_qids),
        "judgedQuestions": len(ordered),
        "missingQuestions": missing,
        "verdictCounts": counts,
        "overallVerdict": jqt.VERDICT_INVALID if missing else jqt.compute_overall_verdict(ordered),
        "questions": ordered,
    }
    write_json(out_dir / "stage3-trial-merged-report.json", merged)

    lines = [
        f"# origin/stage3/trial 完整重判结果（{commit[:7]}）",
        "",
        f"- 总题数：{merged['totalQuestions']} | 已判：{merged['judgedQuestions']} | 缺失：{len(missing)} | 汇总：{counts}",
        "",
        "| 题号 | 结论 | Forge 确定性 | 自动撤回 | 对照撤回 | Forge 分支 | Artynis 对拍 |",
        "|---|---|---|---|---|---|---|",
    ]
    for q in ordered:
        det = "PASS" if q["determinism"]["passed"] else q["determinism"]["outcome"]
        rev = q["reverts"]
        rev_str = f"{rev['caughtCount']}/{rev['executedTotal']}"
        ctrls = ",".join(c.get("status", "?") for c in (rev.get("controls") or []))
        cov = q["coverage"]
        cov_str = f"{cov.get('branchesHit', 0)}/{cov.get('branchesTotal', 0)} ({cov.get('status', '?')})"
        par = "PASS" if q["artynisParity"]["passed"] else q["artynisParity"]["outcome"]
        lines.append(f"| {q['id']} | `{q['verdict']}` | {det} | {rev_str} | {ctrls} | {cov_str} | {par} |")
    md = "\n".join(lines) + "\n"
    (out_dir / "stage3-trial-merged.md").write_text(md, encoding="utf-8", newline="\n")
    print(md, flush=True)
    return 0 if merged["overallVerdict"] == jqt.VERDICT_PASS else 1


Q408_BATCH_QUESTIONS: list[str] = [
    "Q0535",
    "Q0548",
    "Q0576",
    "Q0635",
    "Q0728",
    "Q0916",
    "Q1204",
    "Q1224",
    "Q1341",
]
Q408_MUST_PASS: list[str] = [q for q in Q408_BATCH_QUESTIONS if q != "Q0535"]


def run_q408_batch(ref: str, out_dir: Path, isolate: str, skip_prepare: bool) -> int:
    out_dir = out_dir.resolve()
    out_dir.mkdir(parents=True, exist_ok=True)
    commit = _git("rev-parse", ref).strip()

    q_tests_dir = ROOT / jqt.QUESTION_TESTS_REL
    q_src_dir = ROOT / jqt.SCENARIO_SRC_REL

    with tempfile.TemporaryDirectory(prefix="task37-q408-backup-") as tmp:
        backup_root = Path(tmp)
        backup_tests = backup_root / "question-tests"
        backup_src = backup_root / "questions"
        shutil.copytree(q_tests_dir, backup_tests)
        shutil.copytree(q_src_dir, backup_src)
        try:
            for qid in Q408_BATCH_QUESTIONS:
                desc_rel = f"{jqt.QUESTION_TESTS_REL}/{qid}.json"
                src_rel = f"{jqt.SCENARIO_SRC_REL}/{qid}Scenario.java"
                (q_tests_dir / f"{qid}.json").write_bytes(_git_bytes("show", f"{commit}:{desc_rel}"))
                (q_src_dir / f"{qid}Scenario.java").write_bytes(_git_bytes("show", f"{commit}:{src_rel}"))

            rep = jqt.judge_questions(
                ",".join(Q408_BATCH_QUESTIONS),
                out_dir=out_dir / "judge",
                isolate=isolate,
                skip_prepare=skip_prepare,
                skip_build=False,
            )
        finally:
            shutil.rmtree(q_tests_dir, ignore_errors=True)
            shutil.rmtree(q_src_dir, ignore_errors=True)
            shutil.copytree(backup_tests, q_tests_dir)
            shutil.copytree(backup_src, q_src_dir)

    by_id = {q["id"]: q for q in rep.get("questions") or []}
    failures: list[str] = []
    for qid in Q408_MUST_PASS:
        q = by_id.get(qid)
        if not q:
            failures.append(f"{qid}: missing from report")
            continue
        if q.get("verdict") != jqt.VERDICT_PASS:
            failures.append(f"{qid}: expected PASS, got {q.get('verdict')} ({q.get('parityFailReasons') or q.get('testFailReasons') or q.get('infraReasons')})")
        extra = (q.get("artynisParity") or {}).get("extraLogErrors") or []
        if extra:
            failures.append(f"{qid}: unexpected extraLogErrors={extra}")

    err_diff_path = out_dir / "judge" / "error-diff.json"
    err_diff = read_json(err_diff_path) if err_diff_path.is_file() else {}
    parity_pair = (err_diff.get("pairs") or {}).get("parity") or {}
    if not parity_pair.get("attributedByScenario"):
        failures.append("error-diff.json did not attribute logs by scenario")
    if parity_pair.get("sharedExtraErrors"):
        failures.append(f"unexpected sharedExtraErrors: {parity_pair.get('sharedExtraErrors')}")

    summary = {
        "ref": ref,
        "commit": commit,
        "passed": len(failures) == 0,
        "failures": failures,
        "mustPassQuestions": Q408_MUST_PASS,
        "verdicts": {qid: (by_id.get(qid) or {}).get("verdict", "MISSING") for qid in Q408_BATCH_QUESTIONS},
        "extraLogErrorsCount": {
            qid: len(((by_id.get(qid) or {}).get("artynisParity") or {}).get("extraLogErrors") or [])
            for qid in Q408_BATCH_QUESTIONS
        },
        "sharedExtraErrorsCount": len(parity_pair.get("sharedExtraErrors") or []),
    }
    write_json(out_dir / "q408-batch-summary.json", summary)
    print(json.dumps(summary, indent=2, ensure_ascii=False), flush=True)
    return 0 if summary["passed"] else 1


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--mode",
        required=True,
        choices=["questions", "stage3-trial", "merge-stage3-trial", "q408-batch", "inspect-forge-resource"],
    )
    parser.add_argument("--questions", default="")
    parser.add_argument("--ref", default="origin/stage3/trial")
    parser.add_argument("--shard", default="1/1")
    parser.add_argument("--shards-dir", default="")
    parser.add_argument("--expected-shards", type=int, default=3)
    parser.add_argument("--isolate", choices=["none", "docker"], default="docker")
    parser.add_argument("--skip-prepare", action="store_true")
    parser.add_argument("--out-dir", required=True)
    args = parser.parse_args()

    out_dir = Path(args.out_dir).resolve()
    if args.mode == "inspect-forge-resource":
        return inspect_forge_resource(out_dir)
    if args.mode == "questions":
        qids = [q.strip() for q in args.questions.split(",") if q.strip()]
        return run_verify_questions(qids, out_dir, args.isolate, args.skip_prepare)
    if args.mode == "stage3-trial":
        return run_stage3_trial_shard(args.ref, args.shard, out_dir, args.isolate, args.skip_prepare)
    if args.mode == "q408-batch":
        return run_q408_batch(args.ref, out_dir, args.isolate, args.skip_prepare)
    return merge_stage3_trial_shards(Path(args.shards_dir).resolve(), args.expected_shards, out_dir)


if __name__ == "__main__":
    raise SystemExit(main())
