"""Verify Task 35 Criterion 1: compare automatic single-change reverts against handwritten reverts
across all 28 legacy questions in verifier/questions/t11-*.json.

For every split change covered by a handwritten mutation in verifier/mutations.json:
  1. Generate and compile the automatic revert from verifier/split/questions.json + userdev.jar.
  2. Run all compilable auto-reverts through FastVerifierEngine (--mode auto --no-coverage --per-spec-scenario)
     against clean Forge baseline traces of the legacy scenarios.
  3. Compare each split change against the handwritten revert outcome and list every mismatch with
     its exact reason (compile error diagnostics, no bytecode diff, or missed behavior diff).
"""

from __future__ import annotations

import argparse
import json
import subprocess
import sys
from pathlib import Path

from env_utils import gradlew_cmd, jdk17_env
from judge_lib.common import CACHE, ROOT, load_questions, read_json, write_json
from judge_lib.gates.forge_revert import MUTATIONS_JSON, SPLIT_JSON, _index_split
from judge_lib.launch import prepare, run_fixed_forge


def collect_legacy_split_targets() -> tuple[list[dict], list[dict], list[str]]:
    """Returns (requests_for_java, metadata_rows, unique_scenarios)."""
    questions = load_questions("all")
    all_muts = {m["id"]: m for m in read_json(MUTATIONS_JSON)}
    split_doc = read_json(SPLIT_JSON)
    by_method, added_methods = _index_split(split_doc)

    requests: list[dict] = []
    rows: list[dict] = []
    scenarios_seen: list[str] = []

    for q in questions:
        qid = q["id"]
        method = q.get("method") or ""
        matches = [k for k in by_method if k == method or k.startswith(method + "(")]
        if not matches:
            if any(am == method or am.startswith(method + "(") for am in added_methods):
                rows.append({
                    "question": qid,
                    "method": method,
                    "type": "ADDED_METHOD",
                    "splitChange": None,
                    "handwrittenMutations": list(q.get("mutations") or []),
                    "scenario": (q.get("fixedScenarios") or [""])[0],
                })
            continue
        split_changes = by_method[matches[0]]["changes"]
        unobs_by_cid = {
            e["change"]: e.get("reason", "")
            for e in (q.get("unobservableChanges") or [])
            if isinstance(e, dict) and e.get("change")
        }
        hw_by_cid: dict[str, list[dict]] = {}
        for mid in q.get("mutations") or []:
            spec = all_muts.get(mid)
            if not spec:
                continue
            for cid in spec.get("splitChanges") or []:
                hw_by_cid.setdefault(cid, []).append(spec)

        default_scen = (q.get("fixedScenarios") or [""])[0]
        for cid in split_changes:
            hw_specs = hw_by_cid.get(cid, [])
            if hw_specs:
                # Prefer the scenario declared on the handwritten mutation (e.g. s15b_structures_fix / s02_destroy_block)
                scen = hw_specs[0].get("scenario") or default_scen
                if scen not in scenarios_seen:
                    scenarios_seen.append(scen)
                requests.append({
                    "changeId": cid,
                    "questionId": qid,
                    "scenario": scen,
                })
                rows.append({
                    "question": qid,
                    "method": method,
                    "type": "HANDWRITTEN_COVERED",
                    "splitChange": cid,
                    "handwrittenMutations": [s["id"] for s in hw_specs],
                    "handwrittenExpectedCatchable": any(s.get("expectedCatchable", True) for s in hw_specs),
                    "scenario": scen,
                })
            elif cid in unobs_by_cid:
                rows.append({
                    "question": qid,
                    "method": method,
                    "type": "UNOBSERVABLE",
                    "splitChange": cid,
                    "unobservableReason": unobs_by_cid[cid],
                    "handwrittenMutations": [],
                    "scenario": default_scen,
                })
            else:
                rows.append({
                    "question": qid,
                    "method": method,
                    "type": "UNCOVERED",
                    "splitChange": cid,
                    "handwrittenMutations": [],
                    "scenario": default_scen,
                })
    return requests, rows, scenarios_seen


def _run_verifier(verifier_args: str, log_file: Path) -> int:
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
    log_file.parent.mkdir(parents=True, exist_ok=True)
    log_file.write_text(proc.stdout + proc.stderr, encoding="utf-8")
    print(proc.stdout, end="", flush=True)
    if proc.stderr:
        print(proc.stderr, file=sys.stderr, end="", flush=True)
    return proc.returncode


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out-dir", default=str(CACHE / "task35" / "autorevert-28"))
    parser.add_argument("--skip-prepare", action="store_true")
    args = parser.parse_args()

    out_dir = Path(args.out_dir).resolve()
    out_dir.mkdir(parents=True, exist_ok=True)

    if not args.skip_prepare:
        prepare(with_patches=False)

    requests, rows, scenarios = collect_legacy_split_targets()
    spec_file = out_dir / "requests.json"
    plan_file = out_dir / "plan.json"
    catalog_file = out_dir / "ready-catalog.json"
    write_json(spec_file, requests)

    plan_rc = _run_verifier(
        f"auto-revert-plan --spec-file {spec_file} --out {plan_file} --catalog-out {catalog_file}",
        out_dir / "plan.log",
    )
    if not plan_file.is_file():
        print(f"[ERROR] auto-revert-plan failed (rc={plan_rc}) without writing {plan_file}", file=sys.stderr)
        return 2

    plan_doc = read_json(plan_file)
    ready_specs = read_json(catalog_file) if catalog_file.is_file() else []

    baseline_dir = out_dir / "baseline-forge"
    run_fixed_forge(out_dir / "server-baseline-forge", scenarios, baseline_dir, isolate="none")

    scen_file = out_dir / "scenarios.txt"
    scen_file.write_text("\n".join(scenarios) + "\n", encoding="utf-8", newline="\n")

    fast_report_file = out_dir / "fast-reverts.json"
    if ready_specs:
        _run_verifier(
            f"fast-catalog auto-revert-28 --catalog {catalog_file} --scenarios-file {scen_file} "
            f"--no-coverage --per-spec-scenario --mode auto --baseline-dir {baseline_dir} --out {fast_report_file}",
            out_dir / "fast-reverts.log",
        )

    fast_doc = read_json(fast_report_file) if fast_report_file.is_file() else {"details": []}
    plan_by_cid = {it["changeId"]: it for it in plan_doc.get("items", [])}
    fast_by_cid = {d["id"]: d for d in fast_doc.get("details", [])}

    comparisons: list[dict] = []
    caught = 0
    compile_errors = 0
    missed_compilable = 0
    other_mismatch = 0
    added_methods_count = 0
    unobs_count = 0

    for row in rows:
        rtype = row["type"]
        if rtype == "ADDED_METHOD":
            added_methods_count += 1
            comparisons.append({**row, "autoStatus": "ADDED_METHOD", "matched": True, "reason": "D7 Supp 2 added method (0 split changes)"})
            continue
        if rtype == "UNOBSERVABLE":
            unobs_count += 1
            comparisons.append({**row, "autoStatus": "UNOBSERVABLE", "matched": True, "reason": row.get("unobservableReason", "")})
            continue
        cid = row["splitChange"]
        p = plan_by_cid.get(cid, {})
        p_status = p.get("status", "MISSING")
        if p_status == "READY":
            f = fast_by_cid.get(cid, {})
            ok = bool(f.get("ok"))
            if ok:
                caught += 1
                comparisons.append({
                    **row,
                    "autoStatus": "CAUGHT",
                    "executionMode": f.get("executionMode"),
                    "outcome": f.get("outcome"),
                    "cause": f.get("cause"),
                    "firstDiff": f.get("firstDiff", ""),
                    "matched": True,
                    "reason": "",
                })
            else:
                missed_compilable += 1
                comparisons.append({
                    **row,
                    "autoStatus": "NOT_CAUGHT",
                    "executionMode": f.get("executionMode"),
                    "outcome": f.get("outcome"),
                    "cause": f.get("cause"),
                    "firstDiff": f.get("firstDiff", ""),
                    "matched": False,
                    "reason": f"auto-revert compiled and ran ({f.get('executionMode')}) but produced {f.get('outcome')}/{f.get('cause')}",
                })
        elif p_status == "COMPILE_ERROR":
            compile_errors += 1
            errs = p.get("compileErrors") or []
            comparisons.append({
                **row,
                "autoStatus": "COMPILE_ERROR",
                "errorCategory": p.get("errorCategory", ""),
                "compileErrors": errs,
                "matched": False,
                "reason": "auto-revert failed javac: " + (errs[0] if errs else "unknown"),
            })
        else:
            other_mismatch += 1
            comparisons.append({
                **row,
                "autoStatus": p_status,
                "errorCategory": p.get("errorCategory", ""),
                "compileErrors": p.get("compileErrors") or [],
                "matched": False,
                "reason": f"auto-revert status={p_status}",
            })

    covered_total = caught + compile_errors + missed_compilable + other_mismatch
    summary = {
        "legacyQuestions": 28,
        "addedMethodQuestions": added_methods_count,
        "unobservableSplitChanges": unobs_count,
        "handwrittenCoveredSplitChanges": covered_total,
        "autoRevertCompiledReady": len(ready_specs),
        "autoRevertCaught": caught,
        "autoRevertCompileErrors": compile_errors,
        "autoRevertCompiledButMissed": missed_compilable,
        "autoRevertOtherMismatch": other_mismatch,
        "planSummary": plan_doc.get("summary", {}),
    }
    report = {"summary": summary, "comparisons": comparisons}
    report_path = out_dir / "autorevert-28-report.json"
    write_json(report_path, report)

    print("\n=== TASK 35 CRITERION 1: 28 LEGACY QUESTIONS AUTO-REVERT COMPARISON ===")
    print(json.dumps(summary, indent=2, ensure_ascii=False))
    print("\nMismatches / Compile Errors:")
    for c in comparisons:
        if not c["matched"]:
            print(f"  - [{c['autoStatus']}] {c['question']} | {c['splitChange']} (hw={c['handwrittenMutations']}): {c['reason']}")
    print(f"\nWrote {report_path}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
