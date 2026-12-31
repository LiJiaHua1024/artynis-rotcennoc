"""Forge single-hunk revert gate (D11).

Verifies that every Forge change listed in each question's ``mutations`` (from verifier/mutations.json)
is caught when reverted individually on real Forge. A missed revert means the frozen scenarios are
too narrow -> INVALID (never blamed on the submission).
"""

from __future__ import annotations

import json
import shutil
import subprocess
from pathlib import Path

from env_utils import gradlew_cmd, jdk17_env

from judge_lib.common import INVALID, PASS, ROOT, JudgeContext, gate_result, read_json, write_json
from judge_lib.gates.fixed_scenario import unique_fixed_scenarios
from judge_lib.launch import run_fixed_forge

NAME = "forge-revert"
ORDER = 40
STAGE = "judge"

MUTATIONS_JSON = ROOT / "verifier" / "mutations.json"
SPLIT_JSON = ROOT / "verifier" / "split" / "questions.json"
UNOBSERVABLE_KEY = "unobservableChanges"


def _index_split(split_doc: dict) -> tuple[dict[str, dict], set[str]]:
    """Map each split-manifest method key to its changes; return the D7 Supp 2 added-method keys."""
    by_method: dict[str, dict] = {}
    for q in split_doc.get("questions") or []:
        keys = []
        for m in q.get("methods") or []:
            key = f"{m['moj_class']}#{m['srg_method']}{m['desc_moj']}"
            by_method[key] = {"splitQuestion": q.get("id"), "changes": []}
            keys.append(key)
        for ch in q.get("changes") or []:
            target = ch.get("target_method")
            if target in by_method:
                by_method[target]["changes"].append(ch["id"])
    added = set((split_doc.get("engine_applied") or {}).get("added_methods") or [])
    return by_method, added


def check_completeness(questions: list[dict], split_doc: dict, spec_by_id: dict[str, dict]) -> dict[str, dict]:
    """D33 revert-list completeness: every split change of the question's method must be in
    the question's revert list (a mutation declaring it in splitChanges) or in its reviewer-listed
    unobservableChanges with a reason. Anything missing is INVALID, never blamed on the submission."""
    by_method, added_methods = _index_split(split_doc)
    results: dict[str, dict] = {}
    for q in questions:
        qid = q["id"]
        method = q.get("method") or ""
        matches = [key for key in by_method if key == method or key.startswith(method + "(")]
        if len(matches) > 1:
            results[qid] = {"status": INVALID, "cause": "AMBIGUOUS_SPLIT_METHOD", "detail": f"{method} matches {len(matches)} split methods"}
            continue
        if not matches:
            if any(am == method or am.startswith(method + "(") for am in added_methods):
                results[qid] = {"status": PASS, "cause": "ADDED_METHOD", "covered": 0, "expected": 0, "detail": ""}
            else:
                results[qid] = {"status": INVALID, "cause": "UNKNOWN_SPLIT_METHOD", "detail": f"{method} is not in verifier/split/questions.json"}
            continue
        changes = by_method[matches[0]]["changes"]
        if not changes:
            results[qid] = {"status": INVALID, "cause": "NO_SPLIT_CHANGES", "detail": f"{method} has no changes in verifier/split/questions.json"}
            continue
        change_set = set(changes)
        covered: dict[str, list[str]] = {}
        problems: list[str] = []
        for mid in q.get("mutations") or []:
            spec = spec_by_id.get(mid)
            if spec is None:
                continue  # reported separately as UNKNOWN_MUTATION
            declared = spec.get("splitChanges")
            if declared is None:
                continue
            if not isinstance(declared, list) or any(not isinstance(x, str) for x in declared):
                problems.append(f"{mid}: splitChanges must be a list of change ids")
                continue
            for cid in declared:
                if cid not in change_set:
                    problems.append(f"{mid}: splitChanges names a change outside this question's method: {cid}")
                else:
                    covered.setdefault(cid, []).append(mid)
        for entry in q.get(UNOBSERVABLE_KEY) or []:
            if not isinstance(entry, dict):
                problems.append(f"{UNOBSERVABLE_KEY} entry must be an object")
                continue
            cid = entry.get("change")
            reason = entry.get("reason")
            if not isinstance(cid, str) or not cid:
                problems.append(f"{UNOBSERVABLE_KEY} entry missing change id")
                continue
            if cid not in change_set:
                problems.append(f"{UNOBSERVABLE_KEY} names a change outside this question's method: {cid}")
                continue
            if not isinstance(reason, str) or not reason.strip():
                problems.append(f"{UNOBSERVABLE_KEY} entry for {cid} missing reason")
                continue
            if cid in covered:
                problems.append(f"change {cid} is both reverted and listed unobservable")
                continue
            covered.setdefault(cid, []).append("unobservable")
        missing = [cid for cid in changes if cid not in covered]
        if problems:
            results[qid] = {"status": INVALID, "cause": "INVALID_COVERAGE_ENTRY", "detail": "\n".join(problems)[:2000]}
        elif missing:
            results[qid] = {"status": INVALID, "cause": "MISSING_REVERT_ENTRY",
                            "detail": "split changes missing from revert list and unobservableChanges: " + ", ".join(missing)}
        else:
            results[qid] = {"status": PASS, "cause": "OK", "covered": len(changes), "expected": len(changes), "detail": ""}
    return results


def evaluate_report(questions: list[dict], report: dict | None, missing_ids_by_q: dict[str, list[str]],
                    completeness: dict[str, dict] | None = None) -> dict:
    """Pure evaluation of a VerifierSuiteMain fast-catalog report per question."""
    by_id: dict[str, dict] = {}
    if report:
        for item in report.get("details") or report.get("outcomes") or []:
            by_id[item["id"]] = item

    results: dict[str, dict] = {}
    for q in questions:
        qid = q["id"]
        mids = list(q.get("mutations") or [])
        missing_defs = missing_ids_by_q.get(qid) or []
        if completeness is not None:
            comp = completeness.get(qid) or {"status": INVALID, "cause": "NO_COMPLETENESS_RESULT",
                                              "detail": "question missing from split-manifest completeness check"}
            if comp.get("status") != PASS:
                results[qid] = {"status": INVALID, "cause": comp.get("cause", "INCOMPLETE_REVERT_LIST"),
                                "detail": comp.get("detail", "")}
                continue
        if not mids:
            if q.get("regressionOnly") is True:
                results[qid] = {
                    "status": PASS,
                    "cause": "REGRESSION_ONLY",
                    "caught": 0,
                    "expected": 0,
                    "detail": "",
                }
            else:
                results[qid] = {"status": INVALID, "cause": "NO_MUTATIONS", "detail": "question declares no Forge mutations"}
            continue
        if missing_defs:
            results[qid] = {
                "status": INVALID,
                "cause": "UNKNOWN_MUTATION",
                "detail": "mutation id(s) missing from verifier/mutations.json: " + ", ".join(missing_defs),
            }
            continue
        if report is None:
            results[qid] = {"status": INVALID, "cause": "RUNNER_FAILED", "detail": "forge-revert runner produced no report"}
            continue

        missed: list[str] = []
        caught = 0
        expected = 0
        for mid in mids:
            item = by_id.get(mid)
            if item is None:
                missed.append(f"{mid}: missing from report")
                continue
            if item.get("expectedCatchable", True):
                expected += 1
                if item.get("ok") is True:
                    caught += 1
                else:
                    missed.append(f"{mid}: outcome={item.get('outcome')} cause={item.get('cause')} "
                                  f"({item.get('firstDiff') or ''})")
            elif item.get("ok") is not True:
                missed.append(f"{mid}: unobservable mismatch ({item.get('outcome')}/{item.get('cause')})")

        if missed:
            results[qid] = {
                "status": INVALID,
                "cause": "REVERT_NOT_CAUGHT",
                "caught": caught,
                "expected": expected,
                "detail": "\n".join(missed)[:2000],
            }
        else:
            results[qid] = {
                "status": PASS,
                "cause": "OK",
                "caught": caught,
                "expected": expected,
                "detail": "",
            }

    statuses = [r["status"] for r in results.values()]
    status = INVALID if (INVALID in statuses or not statuses) else PASS
    passed = sum(1 for s in statuses if s == PASS)
    return {
        "status": status,
        "summary": f"{passed}/{len(statuses)} question(s) caught every single-change Forge revert (D11)",
        "questions": results,
    }


def evaluate(ctx: JudgeContext) -> dict:
    all_specs = read_json(MUTATIONS_JSON)
    spec_by_id = {s["id"]: s for s in all_specs}
    split_doc = read_json(SPLIT_JSON)
    completeness = check_completeness(ctx.questions, split_doc, spec_by_id)
    incomplete = {qid: r for qid, r in completeness.items() if r["status"] != PASS}
    if incomplete:
        results = {}
        for q in ctx.questions:
            qid = q["id"]
            if qid in incomplete:
                results[qid] = {"status": INVALID, "cause": incomplete[qid]["cause"], "detail": incomplete[qid]["detail"]}
            else:
                results[qid] = {"status": PASS, "cause": "SKIPPED", "caught": 0, "expected": 0,
                                "detail": "revert execution skipped because another question failed completeness"}
        return gate_result(NAME, INVALID,
                           f"{len(incomplete)}/{len(completeness)} question(s) failed revert-list completeness (D33)",
                           questions=results)

    subset_specs: list[dict] = []
    seen_ids: set[str] = set()
    missing_ids_by_q: dict[str, list[str]] = {}
    for q in ctx.questions:
        qid = q["id"]
        missing = []
        for mid in q.get("mutations") or []:
            if mid not in spec_by_id:
                missing.append(mid)
            elif mid not in seen_ids:
                seen_ids.add(mid)
                subset_specs.append(spec_by_id[mid])
        if missing:
            missing_ids_by_q[qid] = missing

    work = ctx.out / "forge-revert"
    work.mkdir(parents=True, exist_ok=True)
    report_file = ctx.out / "forge-reverts.json"

    if not subset_specs:
        evaluated = evaluate_report(ctx.questions, None, missing_ids_by_q)
        return gate_result(NAME, evaluated["status"], evaluated["summary"], questions=evaluated["questions"])

    scenarios = unique_fixed_scenarios(ctx.questions)
    baseline_dir = work / "baseline"
    if baseline_dir.exists():
        shutil.rmtree(baseline_dir)
    baseline_dir.mkdir(parents=True)
    if ctx.fixed_forge_dir is not None and ctx.fixed_forge_dir.is_dir():
        for name in scenarios:
            src = ctx.fixed_forge_dir / f"{name}.jsonl"
            if src.is_file():
                shutil.copyfile(src, baseline_dir / src.name)
    missing_baselines = [name for name in scenarios if not (baseline_dir / f"{name}.jsonl").is_file()]
    if missing_baselines:
        run_fixed_forge(work / "server-baseline-forge", missing_baselines, baseline_dir, isolate=ctx.isolation)

    scen_file = work / "scenarios.txt"
    scen_file.write_text("\n".join(scenarios) + "\n", encoding="utf-8", newline="\n")
    catalog_file = work / "mutations-subset.json"
    write_json(catalog_file, subset_specs)

    log_file = work / "forge-revert.log"
    verifier_args = (
        f"fast-catalog patch-reverts --catalog {catalog_file} --scenarios-file {scen_file} "
        f"--no-coverage --mode auto --baseline-dir {baseline_dir} --out {report_file}"
    )
    proc = subprocess.run(
        [*gradlew_cmd(ROOT), "--no-daemon", ":verifier:verifierRun", f"-PverifierArgs={verifier_args}"],
        cwd=ROOT,
        env=jdk17_env(),
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    log_file.write_text(proc.stdout + proc.stderr, encoding="utf-8")

    report = read_json(report_file) if report_file.is_file() else None
    evaluated = evaluate_report(ctx.questions, report, missing_ids_by_q, completeness)
    evidence = [str(report_file)] if report_file.is_file() else []
    evidence.append(str(log_file))
    for qres in evaluated["questions"].values():
        if qres["status"] != PASS:
            qres["evidence"] = list(evidence)

    return gate_result(
        NAME,
        evaluated["status"],
        evaluated["summary"],
        questions=evaluated["questions"],
        evidence=evidence,
    )
