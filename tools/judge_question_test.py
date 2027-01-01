"""One-command judge for Stage 3 per-question tests (Task 35 / D35).

Usage:
    uv run --project tools python tools/judge_question_test.py --question Q0590
    uv run --project tools python tools/judge_question_test.py --question Q0530,Q0531,Q0590 --out .cache/q-judge/batch
    uv run --project tools python tools/judge_question_test.py --question all --isolate docker

Checks per question (batched across all requested questions so each game JVM boots once):
    1. Schema & reviewer-exemption validation against verifier/split/questions.json
    2. Static anti-cheat scan of scenario bytecode (verifier/gates/scenario-forbidden-calls.json)
    3. Auto-revert generation via AutoRevertGenerator (compile errors listed separately, never counted as caught;
       forbids manualReverts that replace any compilable auto-revert)
    4. Real Forge determinism (two independent runs compared with CompareMain + verifier/rules.json)
    5. Real Forge branch coverage of all methods belonging to the question (BranchCoverage agent)
    6. Auto-revert execution via FastVerifierEngine (every compilable change must fail with a trace diff)
    7. Fabric + Artynis parity vs Real Forge Run #1 (CompareMain + verifier/rules.json + ERROR log diff).
       If all test-quality checks (1-6) pass and only parity (7) fails, classifies the question as
       SUSPECTED_KERNEL_BUG instead of instructing the author to modify the scenario.

Exit codes:
    0  PASS (all questions passed)
    1  FAIL_TEST or REJECT_CHEAT (at least one question's test needs fixing)
    2  INVALID (schema/infrastructure/environment error)
    3  SUSPECTED_KERNEL_BUG (all test-quality checks passed; only Artynis vs Forge parity failed)
"""

from __future__ import annotations

import argparse
import json
import os
import shutil
import subprocess
import sys
import time
import zipfile
from pathlib import Path

TOOLS_DIR = Path(__file__).resolve().parent
if str(TOOLS_DIR) not in sys.path:
    sys.path.insert(0, str(TOOLS_DIR))

from dump_real_forge_classes import FORGE_FULL, create_dir_link, find_jar
from env_utils import (
    default_max_threads,
    gradlew_cmd,
    is_windows,
    java17_exe,
    jdk17_env,
    jvm_thread_limit_args,
)
from judge_lib.common import CACHE, ROOT, read_json, write_json
from judge_lib.gates.coverage import (
    _find_userdev_jar,
    _find_vanilla_srg_jar,
    _is_approved,
    _missing_edges,
    _strip_desc,
    _write_properties,
)
from judge_lib.gates.error_diff import compare_log_pairs
from judge_lib.gates.random_input import _compare
from judge_lib.launch import (
    AGENT_JAR,
    FIXED_SEED,
    HARNESS_JAR,
    KERNEL_JAR,
    PATCHES_JAR,
    TESTMOD_JAR,
    TRACE_SUBDIR,
    VERIFIER_JAR,
    _fresh_fixed_server_dir,
    _plain_file,
    _run_fixed_proc,
    run_fixed_actual,
)

SPLIT_JSON = ROOT / "verifier" / "split" / "questions.json"
DEFAULT_QUESTIONS_DIR = ROOT / "verifier" / "question-tests"
SCENARIO_RULES_JSON = ROOT / "verifier" / "gates" / "scenario-forbidden-calls.json"
SCENARIO_PKG = "io.github.lijiahua1024.rotcennoc.verifier.harness.questions"
SCENARIO_SRC_DIR = (
    ROOT / "verifier" / "harness" / "src" / "main" / "java"
    / "io" / "github" / "lijiahua1024" / "rotcennoc" / "verifier" / "harness" / "questions"
)
INDEX_ENTRY = "META-INF/artynis-question-scenarios.txt"

VERDICT_PASS = "PASS"
VERDICT_FAIL_TEST = "FAIL_TEST"
VERDICT_REJECT_CHEAT = "REJECT_CHEAT"
VERDICT_SUSPECTED_KERNEL_BUG = "SUSPECTED_KERNEL_BUG"
VERDICT_INVALID = "INVALID"

EXIT_CODES = {
    VERDICT_PASS: 0,
    VERDICT_FAIL_TEST: 1,
    VERDICT_REJECT_CHEAT: 1,
    VERDICT_INVALID: 2,
    VERDICT_SUSPECTED_KERNEL_BUG: 3,
}

BEHAVIORAL_DIFF_CAUSES = {"VALUE", "MISSING_ENTRY", "EXTRA_ENTRY", "SWAPPED", "CRASHED"}


def load_split_manifest(path: Path = SPLIT_JSON) -> dict[str, dict]:
    doc = read_json(path)
    return {q["id"]: q for q in doc.get("questions") or []}


def _approved_entries(items: list | None, kind: str) -> tuple[list[dict], list[str]]:
    approved: list[dict] = []
    unapproved_errors: list[str] = []
    for idx, entry in enumerate(items or []):
        if not isinstance(entry, dict):
            unapproved_errors.append(f"{kind}[{idx}] must be a JSON object with reviewer 'approvedBy'")
            continue
        approver = str(entry.get("approvedBy") or "").strip()
        if not approver:
            unapproved_errors.append(
                f"{kind}[{idx}] has no reviewer 'approvedBy' (authors cannot self-approve exemptions)"
            )
            continue
        approved.append(entry)
    return approved, unapproved_errors


def load_and_validate_question_tests(
    spec: str,
    questions_dir: Path,
    split_index: dict[str, dict],
    *,
    scenario_src_dir: Path = SCENARIO_SRC_DIR,
    check_source_exists: bool = True,
) -> list[dict]:
    available = {p.stem: p for p in sorted(questions_dir.glob("Q*.json"))}
    if spec.strip().lower() == "all":
        wanted = list(available.keys())
    else:
        wanted = [q.strip() for q in spec.split(",") if q.strip()]
    if not wanted:
        raise ValueError(f"No questions found for --question {spec!r} in {questions_dir}")

    loaded: list[dict] = []
    for qid in wanted:
        if qid not in available:
            raise ValueError(f"Question descriptor not found: {questions_dir / (qid + '.json')}")
        path = available[qid]
        raw = read_json(path)
        schema_errors: list[str] = []
        cheat_errors: list[str] = []

        if raw.get("format") != 2:
            schema_errors.append(f"format must be 2 (got {raw.get('format')!r})")
        if raw.get("id") != qid:
            schema_errors.append(f"id {raw.get('id')!r} does not match filename {qid!r}")
        scenario = raw.get("scenario") or qid
        if scenario != qid:
            schema_errors.append(f"scenario {scenario!r} must equal question id {qid!r}")
        expected_cls = f"{SCENARIO_PKG}.{qid}Scenario"
        scenario_cls = raw.get("scenarioClass") or expected_cls
        if scenario_cls != expected_cls:
            schema_errors.append(f"scenarioClass {scenario_cls!r} must be {expected_cls!r}")

        split_q = split_index.get(qid)
        if split_q is None:
            schema_errors.append(f"question id {qid!r} not found in verifier/split/questions.json")
        elif split_q.get("client_only"):
            schema_errors.append(f"question {qid} is client_only (Task 35 supports server/common questions only)")

        src_file = scenario_src_dir / f"{qid}Scenario.java"
        if check_source_exists and not src_file.is_file():
            schema_errors.append(f"missing scenario source file: {src_file}")

        approved_unobs, err_unobs = _approved_entries(raw.get("unobservableChanges"), "unobservableChanges")
        approved_uncov, err_uncov = _approved_entries(raw.get("uncovered"), "uncovered")
        approved_manual, err_manual = _approved_entries(raw.get("manualReverts"), "manualReverts")
        cheat_errors.extend(err_unobs + err_uncov + err_manual)

        loaded.append({
            "id": qid,
            "file": str(path),
            "sourceFile": str(src_file),
            "scenario": scenario,
            "scenarioClass": scenario_cls,
            "split": split_q,
            "approvedUnobservable": {e.get("changeId", "") for e in approved_unobs if e.get("changeId")},
            "approvedUncovered": approved_uncov,
            "approvedManualReverts": approved_manual,
            "schemaErrors": schema_errors,
            "exemptionErrors": cheat_errors,
        })
    return loaded


def _find_optional_jar(roots: list[Path], pattern: str) -> Path | None:
    for root in roots:
        if not root.is_dir():
            continue
        matches = sorted(root.rglob(pattern))
        if matches:
            return matches[-1]
    return None


def _scanner_classpath() -> str:
    libs = [CACHE / "forge-server" / "libraries", ROOT / "verifier" / ".cache" / "forge-server" / "libraries"]
    jars = [
        VERIFIER_JAR,
        _find_optional_jar(libs, "asm-9.*.jar") or find_jar(CACHE / "forge-server" / "libraries", "asm-9.*.jar"),
        _find_optional_jar(libs, "asm-tree-9.*.jar") or find_jar(CACHE / "forge-server" / "libraries", "asm-tree-9.*.jar"),
        _find_optional_jar(libs, "asm-util-9.*.jar") or find_jar(CACHE / "forge-server" / "libraries", "asm-util-9.*.jar"),
        _find_optional_jar(libs, "gson-*.jar") or find_jar(CACHE / "forge-server" / "libraries", "gson-*.jar"),
    ]
    return os.pathsep.join(str(j) for j in jars)


def _suite_classpath_or_none() -> str | None:
    libs = [
        CACHE / "forge-server" / "libraries",
        ROOT / "verifier" / ".cache" / "forge-server" / "libraries",
    ]
    gradle_home = Path(os.environ.get("GRADLE_USER_HOME") or (Path.home() / ".gradle"))
    ann_roots = [*libs, gradle_home / "caches" / "modules-2" / "files-2.1" / "org.jetbrains" / "annotations"]
    required = [
        VERIFIER_JAR if VERIFIER_JAR.is_file() else None,
        _find_optional_jar(libs, "gson-*.jar"),
        _find_optional_jar(libs, "asm-9.*.jar"),
        _find_optional_jar(libs, "asm-tree-9.*.jar"),
        _find_optional_jar(libs, "asm-util-9.*.jar"),
        _find_optional_jar(ann_roots, "annotations-*.jar"),
    ]
    if any(p is None for p in required):
        return None
    return os.pathsep.join(str(p) for p in required if p is not None)


def _run_verifier_suite(args: list[str], log_path: Path) -> int:
    log_path.parent.mkdir(parents=True, exist_ok=True)
    cp = _suite_classpath_or_none()
    if cp is not None:
        cmd = [
            java17_exe(),
            f"-Drotcennoc.root={ROOT}",
            "-cp", cp,
            "io.github.lijiahua1024.rotcennoc.verifier.VerifierSuiteMain",
            *args,
        ]
    else:
        cmd = [
            *gradlew_cmd(ROOT),
            "--no-daemon",
            ":verifier:verifierRun",
            f"-PverifierArgs={' '.join(args)}",
        ]
    proc = subprocess.run(
        cmd,
        cwd=ROOT,
        env=jdk17_env(),
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    log_path.write_text(proc.stdout + proc.stderr, encoding="utf-8")
    return proc.returncode


def _read_registered_scenario_classes(harness_jar: Path) -> set[str]:
    if not harness_jar.is_file():
        return set()
    with zipfile.ZipFile(harness_jar) as zf:
        if INDEX_ENTRY not in zf.namelist():
            return set()
        text = zf.read(INDEX_ENTRY).decode("utf-8", errors="replace")
        return {ln.strip() for ln in text.splitlines() if ln.strip() and not ln.strip().startswith("#")}


def _scan_scenario_anticheat(harness_jar: Path, qentry: dict, out_json: Path) -> dict:
    qid = qentry["id"]
    cls_internal = qentry["scenarioClass"].replace(".", "/")
    prefixes = f"{cls_internal},{SCENARIO_PKG.replace('.', '/')}/{qid.lower()}/"
    proc = subprocess.run(
        [
            java17_exe(),
            "-cp", _scanner_classpath(),
            "io.github.lijiahua1024.rotcennoc.verifier.gate.ForbiddenCallScanner",
            "--scan-jar",
            str(SCENARIO_RULES_JSON),
            str(harness_jar),
            prefixes,
            str(out_json),
        ],
        cwd=ROOT,
        env=jdk17_env(),
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    if out_json.is_file():
        data = read_json(out_json)
        scanned = int(data.get("scannedClasses", 0))
        violations = list(data.get("violations") or [])
    else:
        scanned = 0
        violations = []
    if proc.returncode == 0 and scanned > 0 and not violations:
        return {"status": "PASS", "scannedClasses": scanned, "violations": []}
    if scanned == 0:
        return {
            "status": "INVALID",
            "scannedClasses": 0,
            "violations": [],
            "error": (proc.stderr or proc.stdout or f"No compiled classes found for {cls_internal}").strip()[:400],
        }
    return {
        "status": "REJECT",
        "scannedClasses": scanned,
        "violations": violations,
        "error": f"{len(violations)} forbidden call violation(s) in {qid}",
    }


def _forge_trace_summary(trace_file: Path) -> tuple[bool, int, str]:
    if not trace_file.is_file():
        return False, 0, f"missing trace file {trace_file.name}"
    lines = [ln for ln in trace_file.read_text(encoding="utf-8", errors="replace").splitlines() if ln.strip()]
    if len(lines) < 2:
        return False, 0, f"incomplete trace ({len(lines)} line(s))"
    try:
        footer = json.loads(lines[-1])
    except json.JSONDecodeError as e:
        return False, 0, f"corrupt trace footer: {e}"
    status = footer.get("status")
    entry_count = max(0, len(lines) - 2)
    if status != "COMPLETED":
        return False, entry_count, f"trace ended with status={status} ({footer.get('error', '')})"
    if entry_count == 0:
        return False, 0, "trace recorded 0 entries"
    return True, entry_count, ""


def _run_forge_batch(
    run_dir: Path,
    scenarios: list[str],
    trace_dir: Path,
    seed: int,
    extra_jvm_args: list[str],
    isolate: str,
    tag: str,
) -> dict:
    mods = [(TESTMOD_JAR, TESTMOD_JAR.name), (HARNESS_JAR, HARNESS_JAR.name)]
    _fresh_fixed_server_dir(run_dir, mods)
    create_dir_link(run_dir / "libraries", CACHE / "forge-server" / "libraries")
    trace_dir.mkdir(parents=True, exist_ok=True)
    produced = run_dir / TRACE_SUBDIR
    args_file = "win_args.txt" if is_windows() else "unix_args.txt"
    cmd = [
        java17_exe(),
        "-Xmx2G",
        *jvm_thread_limit_args(default_max_threads()),
        *extra_jvm_args,
        f"-Drotcennoc.verifier.out={produced}",
        "-Drotcennoc.verifier.side=forge-server",
        f"-Drotcennoc.verifier.seed={seed}",
        "-Drotcennoc.verifier.phase=main",
        f"-Drotcennoc.verifier.scenarios={','.join(scenarios)}",
        f"@libraries/net/minecraftforge/forge/{FORGE_FULL}/{args_file}",
        "nogui",
    ]
    code, timed_out, wall_ms = _run_fixed_proc(tag, cmd, run_dir, trace_dir / "server.log", 240, isolate)
    for name in scenarios:
        src = produced / f"{name}.jsonl"
        if _plain_file(src):
            shutil.copyfile(src, trace_dir / src.name)
    cov_src = produced / "coverage-forge.json"
    if _plain_file(cov_src):
        shutil.copyfile(cov_src, trace_dir / "coverage-forge.json")
    timings_src = produced / "timings-main.json"
    harness_timings = read_json(timings_src) if _plain_file(timings_src) else None
    return {
        "exitCode": code,
        "timedOut": timed_out,
        "wallMs": wall_ms,
        "harnessTimings": harness_timings,
        "log": str(trace_dir / "server.log"),
        "runDir": str(run_dir),
    }


def _run_artynis_batch(
    run_dir: Path,
    scenarios: list[str],
    trace_dir: Path,
    seed: int,
    isolate: str,
) -> dict:
    if seed == FIXED_SEED:
        res = run_fixed_actual(run_dir, PATCHES_JAR, scenarios, trace_dir, isolate)
        res["wallMs"] = (res.get("timings") or {}).get("totalMs", 0)
        res["runDir"] = str(run_dir)
        return res
    # Custom seed fallback (matches run_fixed_actual with explicit seed)
    from verify_fabric_api import get_fabric_classpath
    from verify_task07_c1_c2_c4 import FABRIC_API_JAR

    mods = [
        (FABRIC_API_JAR, FABRIC_API_JAR.name),
        (KERNEL_JAR, KERNEL_JAR.name),
        (PATCHES_JAR, PATCHES_JAR.name),
        (TESTMOD_JAR, TESTMOD_JAR.name),
        (HARNESS_JAR, HARNESS_JAR.name),
    ]
    _fresh_fixed_server_dir(run_dir, mods)
    trace_dir.mkdir(parents=True, exist_ok=True)
    produced = run_dir / TRACE_SUBDIR
    classpath, _ = get_fabric_classpath("server")
    cmd = [
        java17_exe(),
        "-Xmx2G",
        *jvm_thread_limit_args(default_max_threads()),
        f"-Dartynis.cache.dir={CACHE}",
        f"-Dartynis.remapped.dir={run_dir / 'remapped'}",
        f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
        f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
        f"-Drotcennoc.verifier.out={produced}",
        "-Drotcennoc.verifier.side=actual-server",
        f"-Drotcennoc.verifier.seed={seed}",
        "-Drotcennoc.verifier.phase=main",
        f"-Drotcennoc.verifier.scenarios={','.join(scenarios)}",
        "-cp", os.pathsep.join(classpath),
        "net.fabricmc.loader.impl.launch.knot.KnotServer",
        "nogui",
    ]
    code, timed_out, wall_ms = _run_fixed_proc("question-actual", cmd, run_dir, trace_dir / "server.log", 240, isolate)
    for name in scenarios:
        src = produced / f"{name}.jsonl"
        if _plain_file(src):
            shutil.copyfile(src, trace_dir / src.name)
    return {
        "exitCode": code,
        "timedOut": timed_out,
        "wallMs": wall_ms,
        "scenarios": scenarios,
        "log": str(trace_dir / "server.log"),
        "runDir": str(run_dir),
    }


def build_forge_branch_targets(question_entries: list[dict]) -> list[str]:
    targets: list[str] = []
    seen: set[str] = set()
    for qe in question_entries:
        split_q = qe.get("split") or {}
        for m in split_q.get("methods") or []:
            spec = f"{m['moj_class']}#{m['srg_method']}{m.get('desc_moj', '')}"
            if spec not in seen:
                seen.add(spec)
                targets.append(spec)
    return targets


def _method_matches_target(method_rec: dict, target_spec: str) -> bool:
    targets = method_rec.get("targets") or []
    t_no_desc = _strip_desc(target_spec)
    if targets:
        return any(t == target_spec or _strip_desc(t) == t_no_desc for t in targets)
    key = method_rec.get("key", "")
    return key == target_spec or _strip_desc(key) == t_no_desc


def evaluate_forge_branch_coverage(question_entries: list[dict], coverage_doc: dict | None) -> dict[str, dict]:
    """Evaluates real-Forge method execution and Forge-changed branch coverage for every question."""
    out: dict[str, dict] = {}
    if coverage_doc is None:
        for qe in question_entries:
            out[qe["id"]] = {
                "status": "INVALID",
                "reason": "missing coverage-forge.json",
                "targetMethodsTotal": len((qe.get("split") or {}).get("methods") or []),
                "instrumentedMethods": 0,
                "hitMethods": 0,
                "missingTargetMethods": [],
                "unhitMethods": [],
                "branchesTotal": 0,
                "branchesHit": 0,
                "uncoveredBranches": [],
            }
        return out

    cov_errors = list(coverage_doc.get("errors") or [])
    all_methods = list(coverage_doc.get("methods") or [])

    for qe in question_entries:
        qid = qe["id"]
        split_q = qe.get("split") or {}
        declared_methods = split_q.get("methods") or []
        approved = {
            (item["method"], int(item["index"]))
            for item in (qe.get("approvedUncovered") or [])
            if isinstance(item.get("method"), str) and isinstance(item.get("index"), int)
        }

        missing_targets: list[str] = []
        matched_recs_by_key: dict[str, dict] = {}
        for m in declared_methods:
            spec = f"{m['moj_class']}#{m['srg_method']}{m.get('desc_moj', '')}"
            matched = [rec for rec in all_methods if _method_matches_target(rec, spec)]
            if not matched:
                missing_targets.append(spec)
            for rec in matched:
                matched_recs_by_key.setdefault(rec["key"], rec)

        unhit_methods: list[str] = []
        uncovered_branches: list[dict] = []
        branches_total = 0
        branches_hit = 0
        for rec in matched_recs_by_key.values():
            if not rec.get("hit"):
                unhit_methods.append(rec["key"])
            for b in rec.get("branches") or []:
                branches_total += 1
                miss = _missing_edges(b)
                if not miss or _is_approved(rec["key"], b["index"], approved):
                    branches_hit += 1
                else:
                    uncovered_branches.append({
                        "method": rec["key"],
                        "index": b["index"],
                        "opcode": b["opcode"],
                        "line": b.get("line", -1),
                        "missing": miss,
                    })

        if cov_errors:
            status = "INVALID"
            reason = "; ".join(cov_errors)
        elif missing_targets or unhit_methods or uncovered_branches:
            status = "FAIL"
            parts: list[str] = []
            if missing_targets:
                parts.append("target method(s) never loaded/instrumented: " + ", ".join(missing_targets))
            if unhit_methods:
                parts.append("target method(s) not executed: " + ", ".join(unhit_methods))
            if uncovered_branches:
                parts.append(f"{len(uncovered_branches)} uncovered Forge branch(es)")
            reason = "; ".join(parts)
        else:
            status = "PASS"
            reason = ""

        out[qid] = {
            "status": status,
            "reason": reason,
            "targetMethodsTotal": len(declared_methods),
            "instrumentedMethods": len(matched_recs_by_key),
            "hitMethods": len(matched_recs_by_key) - len(unhit_methods),
            "missingTargetMethods": missing_targets,
            "unhitMethods": unhit_methods,
            "branchesTotal": branches_total,
            "branchesHit": branches_hit,
            "uncoveredBranches": uncovered_branches,
        }
    return out


def evaluate_question_verdict(
    qentry: dict,
    *,
    registered_in_jar: bool,
    anticheat: dict | None,
    plan_items: list[dict],
    fast_results_by_id: dict[str, dict],
    forge1_trace_status: tuple[bool, int, str] | None,
    determinism_verdict: dict | None,
    coverage_result: dict | None,
    parity_verdict: dict | None,
    parity_log_extra_errors: list[dict],
) -> dict:
    """Pure per-question verdict synthesizer separating test failures, cheats, and suspected kernel bugs."""
    qid = qentry["id"]
    schema_errors = list(qentry.get("schemaErrors") or [])
    exemption_errors = list(qentry.get("exemptionErrors") or [])
    manual_reverts = list(qentry.get("approvedManualReverts") or [])

    # Check if any manualRevert tries to replace a compilable auto-revert (prohibited by D35 / Task 35 #1)
    compilable_ids = {
        it["changeId"] for it in plan_items
        if it.get("compiles") or it.get("status") in ("READY", "NO_BYTECODE_DIFF")
    }
    illegal_manual_reverts = [
        mr.get("changeId", "")
        for mr in manual_reverts
        if mr.get("changeId") in compilable_ids
    ]

    cheat_reasons: list[str] = []
    if exemption_errors:
        cheat_reasons.extend(exemption_errors)
    if anticheat and anticheat.get("status") == "REJECT":
        cheat_reasons.append(anticheat.get("error") or "forbidden call violation")
    if illegal_manual_reverts:
        cheat_reasons.append(
            "manualRevert cannot replace compilable auto-revert(s): " + ", ".join(illegal_manual_reverts)
        )

    # Classify plan items & auto-revert execution
    ready_items = [it for it in plan_items if it.get("status") == "READY"]
    compile_error_items = [it for it in plan_items if it.get("status") == "COMPILE_ERROR"]
    non_patch_items = [it for it in plan_items if it.get("status") == "NON_PATCH_EDIT"]
    no_diff_items = [it for it in plan_items if it.get("status") == "NO_BYTECODE_DIFF"]
    infra_plan_errors = [
        it for it in plan_items if it.get("status") in ("REVERSE_ERROR", "CLEAN_COMPILE_ERROR")
    ]

    manual_by_change = {mr["changeId"]: mr for mr in manual_reverts if mr.get("changeId")}
    unreviewed_compile_errors = [
        it for it in compile_error_items if it["changeId"] not in manual_by_change
    ]
    unreviewed_non_patch = [
        it for it in non_patch_items if it["changeId"] not in manual_by_change
    ]

    revert_details: list[dict] = []
    caught_reverts: list[dict] = []
    missed_reverts: list[dict] = []
    revert_infra_errors: list[dict] = []

    exec_ids = [it["changeId"] for it in ready_items] + [
        mr["changeId"] for mr in manual_reverts
        if mr.get("changeId") and mr["changeId"] not in compilable_ids
    ]
    plan_by_id = {it["changeId"]: it for it in plan_items}

    for cid in exec_ids:
        fr = fast_results_by_id.get(cid)
        pit = plan_by_id.get(cid) or {}
        if fr is None:
            rec = {
                "changeId": cid,
                "status": "NOT_RUN",
                "targetMethod": pit.get("targetMethod", ""),
                "removedForgeLines": pit.get("removedForgeLines", []),
                "restoredVanillaLines": pit.get("restoredVanillaLines", []),
            }
            revert_infra_errors.append(rec)
            revert_details.append(rec)
            continue
        outcome = fr.get("outcome", "")
        cause = fr.get("cause", "")
        is_caught = outcome == "FAIL" and cause in BEHAVIORAL_DIFF_CAUSES
        rec = {
            "changeId": cid,
            "status": "CAUGHT" if is_caught else ("ERROR" if outcome in ("ERROR", "INVALID") else "MISSED"),
            "executionMode": fr.get("executionMode", ""),
            "outcome": outcome,
            "cause": cause,
            "firstDiff": fr.get("firstDiff", ""),
            "targetMethod": pit.get("targetMethod", ""),
            "removedForgeLines": pit.get("removedForgeLines", []),
            "restoredVanillaLines": pit.get("restoredVanillaLines", []),
        }
        revert_details.append(rec)
        if is_caught:
            caught_reverts.append(rec)
        elif rec["status"] == "ERROR":
            revert_infra_errors.append(rec)
        else:
            missed_reverts.append(rec)

    # Synthesize final verdict
    infra_reasons: list[str] = []
    if schema_errors:
        infra_reasons.extend(schema_errors)
    if not registered_in_jar and not schema_errors:
        infra_reasons.append(f"{qentry['scenarioClass']} not found in {INDEX_ENTRY} inside harness jar")
    if anticheat and anticheat.get("status") == "INVALID":
        infra_reasons.append(anticheat.get("error") or "anti-cheat scan invalid")
    if infra_plan_errors:
        infra_reasons.append(f"{len(infra_plan_errors)} auto-revert generator error(s)")
    if forge1_trace_status is not None and not forge1_trace_status[0]:
        infra_reasons.append("Real Forge Run #1 trace invalid: " + forge1_trace_status[2])
    if coverage_result and coverage_result.get("status") == "INVALID":
        infra_reasons.append("Forge branch coverage invalid: " + coverage_result.get("reason", ""))
    if revert_infra_errors and not cheat_reasons and not schema_errors:
        infra_reasons.append(f"{len(revert_infra_errors)} auto-revert execution error(s)")

    test_fail_reasons: list[str] = []
    det_passed = False
    if determinism_verdict is not None:
        det_passed = determinism_verdict.get("outcome") == "PASS"
        if not det_passed:
            test_fail_reasons.append(
                f"Real Forge Run #1 != Run #2 ({determinism_verdict.get('cause', 'DIFF')})"
            )
    if coverage_result and coverage_result.get("status") == "FAIL":
        test_fail_reasons.append("Forge branch coverage incomplete: " + coverage_result.get("reason", ""))
    if missed_reverts:
        test_fail_reasons.append(
            f"{len(missed_reverts)}/{len(exec_ids)} compilable auto-revert(s) NOT caught: "
            + ", ".join(r["changeId"] for r in missed_reverts[:5])
        )
    if unreviewed_compile_errors:
        test_fail_reasons.append(
            f"{len(unreviewed_compile_errors)} auto-revert compile error(s) listed separately (not counted as caught; needs reviewer disposition)"
        )
    if unreviewed_non_patch:
        test_fail_reasons.append(
            f"{len(unreviewed_non_patch)} non-patch_edit change(s) without reviewer disposition"
        )
    if no_diff_items:
        test_fail_reasons.append(
            f"{len(no_diff_items)} change(s) compiled with identical bytecode (NO_BYTECODE_DIFF; needs reviewer disposition)"
        )

    parity_passed = True
    parity_fail_reasons: list[str] = []
    if parity_verdict is None:
        parity_passed = False
        parity_fail_reasons.append("missing Artynis vs Forge comparison verdict")
    elif parity_verdict.get("outcome") != "PASS":
        parity_passed = False
        parity_fail_reasons.append(
            f"Artynis trace differs from real Forge ({parity_verdict.get('cause', 'FAIL')})"
        )
    if parity_log_extra_errors:
        parity_passed = False
        parity_fail_reasons.append(
            f"Artynis introduced {len(parity_log_extra_errors)} extra ERROR/FATAL log pattern(s)"
        )

    if cheat_reasons:
        verdict = VERDICT_REJECT_CHEAT
    elif infra_reasons:
        verdict = VERDICT_INVALID
    elif test_fail_reasons:
        verdict = VERDICT_FAIL_TEST
    elif not parity_passed:
        verdict = VERDICT_SUSPECTED_KERNEL_BUG
    else:
        verdict = VERDICT_PASS

    return {
        "id": qid,
        "verdict": verdict,
        "scenario": qentry["scenario"],
        "scenarioClass": qentry["scenarioClass"],
        "splitChangesTotal": len((qentry.get("split") or {}).get("changes") or []),
        "approvedUnobservableCount": len(qentry.get("approvedUnobservable") or set()),
        "cheatReasons": cheat_reasons,
        "infraReasons": infra_reasons,
        "testFailReasons": test_fail_reasons,
        "parityFailReasons": parity_fail_reasons,
        "anticheat": anticheat or {"status": "SKIPPED", "violations": []},
        "determinism": {
            "passed": det_passed,
            "outcome": (determinism_verdict or {}).get("outcome", "NOT_RUN"),
            "cause": (determinism_verdict or {}).get("cause", ""),
            "detail": (determinism_verdict or {}).get("detail", "")[:1500],
            "forge1Entries": forge1_trace_status[1] if forge1_trace_status else 0,
        },
        "coverage": coverage_result or {"status": "NOT_RUN"},
        "reverts": {
            "readyTotal": len(ready_items),
            "executedTotal": len(exec_ids),
            "caughtCount": len(caught_reverts),
            "missedCount": len(missed_reverts),
            "compileErrorCount": len(compile_error_items),
            "nonPatchEditCount": len(non_patch_items),
            "noBytecodeDiffCount": len(no_diff_items),
            "caught": caught_reverts,
            "missed": missed_reverts,
            "compileErrors": [
                {
                    "changeId": it["changeId"],
                    "targetMethod": it.get("targetMethod", ""),
                    "errorCategory": it.get("errorCategory", ""),
                    "compileErrors": it.get("compileErrors", []),
                    "removedForgeLines": it.get("removedForgeLines", []),
                    "restoredVanillaLines": it.get("restoredVanillaLines", []),
                }
                for it in compile_error_items
            ],
            "nonPatchEdits": [
                {"changeId": it["changeId"], "kind": it.get("kind", ""), "targetMethod": it.get("targetMethod", "")}
                for it in non_patch_items
            ],
            "noBytecodeDiff": [
                {"changeId": it["changeId"], "targetMethod": it.get("targetMethod", "")}
                for it in no_diff_items
            ],
            "details": revert_details,
        },
        "artynisParity": {
            "passed": parity_passed,
            "outcome": (parity_verdict or {}).get("outcome", "NOT_RUN"),
            "cause": (parity_verdict or {}).get("cause", ""),
            "detail": (parity_verdict or {}).get("detail", "")[:1500],
            "extraLogErrors": parity_log_extra_errors,
        },
    }


def compute_overall_verdict(question_reports: list[dict]) -> str:
    if not question_reports:
        return VERDICT_INVALID
    verdicts = [q["verdict"] for q in question_reports]
    if VERDICT_REJECT_CHEAT in verdicts:
        return VERDICT_REJECT_CHEAT
    if VERDICT_INVALID in verdicts:
        return VERDICT_INVALID
    if VERDICT_FAIL_TEST in verdicts:
        return VERDICT_FAIL_TEST
    if VERDICT_SUSPECTED_KERNEL_BUG in verdicts:
        return VERDICT_SUSPECTED_KERNEL_BUG
    return VERDICT_PASS


def render_summary_markdown(report: dict) -> str:
    lines: list[str] = [
        f"## 题目测试判定结果：{report['verdict']}",
        "",
        f"题目数：{len(report['questions'])} | 模式：{report['mode']} | 隔离：{report['isolate']} | 总耗时：{report['timings'].get('totalWallS', 0)}s",
        "",
        "| 题号 | 结论 | Forge 确定性 | 自动撤回 (抓到/可编译) | 编译错误(不计抓到) | Forge 分支 | Artynis 对拍 |",
        "|---|---|---|---|---|---|---|",
    ]
    for q in report["questions"]:
        det = "PASS" if q["determinism"]["passed"] else q["determinism"]["outcome"]
        rev = q["reverts"]
        rev_str = f"{rev['caughtCount']}/{rev['executedTotal']}"
        cerr_str = str(rev["compileErrorCount"])
        cov = q["coverage"]
        cov_str = (
            f"{cov.get('branchesHit', 0)}/{cov.get('branchesTotal', 0)} ({cov.get('status', 'N/A')})"
            if cov.get("status") != "NOT_RUN" else "NOT_RUN"
        )
        par = "PASS" if q["artynisParity"]["passed"] else q["artynisParity"]["outcome"]
        lines.append(f"| {q['id']} | `{q['verdict']}` | {det} | {rev_str} | {cerr_str} | {cov_str} | {par} |")

    for q in report["questions"]:
        if q["verdict"] == VERDICT_PASS:
            continue
        lines += ["", f"### {q['id']}：`{q['verdict']}`"]
        if q["cheatReasons"]:
            lines.append("")
            lines.append("#### 禁用调用 / 违规项（必须删除）")
            for r in q["cheatReasons"]:
                lines.append(f"- {r}")
            for v in (q["anticheat"].get("violations") or [])[:20]:
                lines.append(f"- `{v.get('class')}#{v.get('method')}` -> `{v.get('reference')}` (`{v.get('rule')}`)")
        if q["infraReasons"]:
            lines.append("")
            lines.append("#### 环境 / 格式问题")
            for r in q["infraReasons"]:
                lines.append(f"- {r}")
        if not q["determinism"]["passed"] and q["determinism"]["outcome"] != "NOT_RUN":
            lines.append("")
            lines.append("#### 真 Forge 确定性失败（消除随机/状态残留）")
            lines.append("```")
            lines.append(q["determinism"]["detail"])
            lines.append("```")
        if q["reverts"]["missed"]:
            lines.append("")
            lines.append("#### 未抓到的自动撤回（需补充用例或记录观察点）")
            for m in q["reverts"]["missed"]:
                lines.append(f"- `{m['changeId']}`（`{m['targetMethod']}`）: 结果 `{m['outcome']}/{m['cause']}`")
                if m.get("removedForgeLines"):
                    lines.append("  - 撤掉的 Forge 代码：`" + " | ".join(s.strip() for s in m["removedForgeLines"][:4]) + "`")
                if m.get("restoredVanillaLines"):
                    lines.append("  - 恢复的原版代码：`" + " | ".join(s.strip() for s in m["restoredVanillaLines"][:4]) + "`")
        if q["reverts"]["compileErrors"]:
            lines.append("")
            lines.append("#### 自动撤回编译失败（单独列出，不计入抓到，交审阅者处理）")
            for ce in q["reverts"]["compileErrors"]:
                lines.append(f"- `{ce['changeId']}` [{ce['errorCategory']}]")
                for msg in ce.get("compileErrors", [])[:4]:
                    lines.append(f"  - `{msg.splitlines()[0]}`")
        cov = q["coverage"]
        if cov.get("status") == "FAIL":
            lines.append("")
            lines.append("#### 真 Forge 未覆盖的方法 / 分支（需补充对应分支用例）")
            for mt in cov.get("missingTargetMethods", []):
                lines.append(f"- 方法未加载/未插桩：`{mt}`")
            for um in cov.get("unhitMethods", []):
                lines.append(f"- 方法未执行到：`{um}`")
            for ub in cov.get("uncoveredBranches", []):
                lines.append(
                    f"- `{ub['method']}` branch#{ub['index']} (`{ub['opcode']}` line {ub['line']}) 缺少边 `{', '.join(ub['missing'])}`"
                )
        if q["verdict"] == VERDICT_SUSPECTED_KERNEL_BUG:
            lines.append("")
            lines.append("#### 疑似内核缺陷（SUSPECTED_KERNEL_BUG）")
            lines.append(
                "> 真 Forge 两次确定性、全部自动撤回与分支覆盖均已通过，仅本项目与真 Forge 行为不一致。"
                "**禁止修改场景绕开此差异**，请将以下差异与日志原样上报审阅者排查内核/补丁。"
            )
            if q["artynisParity"].get("detail"):
                lines.append("```")
                lines.append(q["artynisParity"]["detail"])
                lines.append("```")
            for err in q["artynisParity"].get("extraLogErrors") or []:
                lines.append(f"- 额外日志错误 (x{err.get('count', 1)}): `{err.get('normalized', '')}`")

    lines += ["", "### 阶段用时（秒）", "", "```json", json.dumps(report["timings"], indent=2), "```", ""]
    return "\n".join(lines)


def _build_artifacts(skip_prepare: bool, skip_build: bool) -> dict[str, float]:
    timings: dict[str, float] = {}
    if skip_build:
        return timings
    if not skip_prepare:
        t0 = time.monotonic()
        subprocess.run([sys.executable, str(ROOT / "tools" / "setup_cache.py"), "--skip-mods"], cwd=ROOT, check=True)
        timings["setupCacheS"] = round(time.monotonic() - t0, 2)
    t_build = time.monotonic()
    need_verifier = (not skip_prepare) or (not VERIFIER_JAR.is_file()) or (not AGENT_JAR.is_file())
    need_kp = (not skip_prepare) or (not KERNEL_JAR.is_file()) or (not PATCHES_JAR.is_file())
    if need_verifier or need_kp:
        gradle_tasks = [":verifier:jar"] if need_verifier else []
        if need_kp:
            gradle_tasks += [":kernel:build", ":patches:build"]
        subprocess.run([*gradlew_cmd(ROOT), "--no-daemon", *gradle_tasks], cwd=ROOT, env=jdk17_env(), check=True)
    wrapper = gradlew_cmd(ROOT / "testmods")
    if not skip_prepare or not TESTMOD_JAR.is_file():
        subprocess.run([*wrapper, "--no-daemon", "assemble"], cwd=ROOT / "testmods", env=jdk17_env(), check=True)
    subprocess.run(
        [*wrapper, "-p", str(ROOT / "verifier" / "harness"), "--no-daemon", "assemble"],
        cwd=ROOT / "verifier" / "harness",
        env=jdk17_env(),
        check=True,
    )
    timings["buildS"] = round(time.monotonic() - t_build, 2)
    return timings


def judge_questions(
    question_spec: str,
    *,
    questions_dir: Path = DEFAULT_QUESTIONS_DIR,
    out_dir: Path = CACHE / "question-judge" / "latest",
    isolate: str = "none",
    mode: str = "auto",
    seed: int = FIXED_SEED,
    skip_prepare: bool = False,
    skip_build: bool = False,
) -> dict:
    wall_start = time.monotonic()
    questions_dir = questions_dir.resolve()
    out_dir = out_dir.resolve()
    if out_dir.exists():
        shutil.rmtree(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    timings: dict[str, float] = {}

    split_index = load_split_manifest(SPLIT_JSON)
    entries = load_and_validate_question_tests(question_spec, questions_dir, split_index)

    # Stage 1: Build & anti-cheat
    timings.update(_build_artifacts(skip_prepare=skip_prepare, skip_build=skip_build))

    t_ac = time.monotonic()
    registered_classes = _read_registered_scenario_classes(HARNESS_JAR)
    anticheat_by_q: dict[str, dict] = {}
    runnable_entries: list[dict] = []
    for qe in entries:
        qid = qe["id"]
        if qe["schemaErrors"] or qe["exemptionErrors"]:
            continue
        reg_ok = qe["scenarioClass"] in registered_classes
        ac = _scan_scenario_anticheat(HARNESS_JAR, qe, out_dir / "anticheat" / f"{qid}.json")
        anticheat_by_q[qid] = ac
        if reg_ok and ac["status"] == "PASS":
            runnable_entries.append(qe)
    timings["antiCheatS"] = round(time.monotonic() - t_ac, 2)

    # Stage 2: Auto-revert plan
    plan_items_by_q: dict[str, list[dict]] = {qe["id"]: [] for qe in entries}
    catalog_specs: list[dict] = []
    if runnable_entries:
        t_plan = time.monotonic()
        reqs: list[dict] = []
        for qe in runnable_entries:
            qid = qe["id"]
            unobs = qe["approvedUnobservable"]
            for ch in (qe["split"] or {}).get("changes") or []:
                cid = ch["id"]
                if cid in unobs:
                    continue
                reqs.append({"changeId": cid, "questionId": qid, "scenario": qid})
        reqs_file = out_dir / "auto-revert-requests.json"
        plan_file = out_dir / "auto-revert-plan.json"
        cat_file = out_dir / "auto-revert-catalog.json"
        write_json(reqs_file, reqs)
        if reqs:
            _run_verifier_suite(
                [
                    "auto-revert-plan",
                    "--spec-file", str(reqs_file),
                    "--skip-mod-build",
                    "--out", str(plan_file),
                    "--catalog-out", str(cat_file),
                ],
                out_dir / "auto-revert-plan.log",
            )
            if plan_file.is_file():
                plan_doc = read_json(plan_file)
                for item in plan_doc.get("items") or []:
                    plan_items_by_q.setdefault(item.get("questionId", ""), []).append(item)
            if cat_file.is_file():
                catalog_specs = list(read_json(cat_file))
        timings["autoRevertPlanS"] = round(time.monotonic() - t_plan, 2)

    # Filter out any question whose manualRevert illegally targets a compilable change before running games
    game_entries: list[dict] = []
    for qe in runnable_entries:
        qid = qe["id"]
        compilable_ids = {
            it["changeId"] for it in plan_items_by_q.get(qid, [])
            if it.get("compiles") or it.get("status") in ("READY", "NO_BYTECODE_DIFF")
        }
        illegal = [mr for mr in qe["approvedManualReverts"] if mr.get("changeId") in compilable_ids]
        if not illegal:
            game_entries.append(qe)
            for mr in qe["approvedManualReverts"]:
                if mr.get("mutationSpec"):
                    catalog_specs.append(mr["mutationSpec"])

    scenarios = [qe["scenario"] for qe in game_entries]
    forge1_dir = out_dir / "forge-run1"
    forge2_dir = out_dir / "forge-run2"
    actual_dir = out_dir / "artynis-actual"

    forge1_status_by_q: dict[str, tuple[bool, int, str]] = {}
    det_verdicts_by_q: dict[str, dict] = {}
    cov_by_q: dict[str, dict] = {}
    fast_results_by_id: dict[str, dict] = {}
    parity_verdicts_by_q: dict[str, dict] = {}
    parity_extra_errors: list[dict] = []

    if scenarios:
        # Stage 3A: Real Forge Run #1 (clean baseline)
        t_f1 = time.monotonic()
        f1_run = _run_forge_batch(
            out_dir / "server-forge-1", scenarios, forge1_dir, seed, [], isolate, "q-forge-1"
        )
        timings["forgeRun1S"] = round(time.monotonic() - t_f1, 2)
        for scen in scenarios:
            forge1_status_by_q[scen] = _forge_trace_summary(forge1_dir / f"{scen}.jsonl")

        # Stage 3B: Real Forge Run #2 (determinism + BranchCoverage)
        t_f2 = time.monotonic()
        cov_targets = build_forge_branch_targets(game_entries)
        f2_run_dir = out_dir / "server-forge-2"
        cov_out_in_run = f2_run_dir / TRACE_SUBDIR / "coverage-forge.json"
        cov_spec = out_dir / "coverage-forge-spec.properties"
        cov_props = {
            "side": "forge",
            "out": str(cov_out_in_run),
            "targets": ",".join(cov_targets),
        }
        vanilla_jar = _find_vanilla_srg_jar()
        userdev_jar = _find_userdev_jar()
        if vanilla_jar:
            cov_props["vanillaSrgJar"] = str(vanilla_jar)
        if userdev_jar:
            cov_props["userdevJar"] = str(userdev_jar)
        _write_properties(cov_spec, cov_props)
        f2_jvm = [f"-javaagent:{AGENT_JAR}=branchSpec={cov_spec}"] if AGENT_JAR.is_file() and cov_targets else []
        _run_forge_batch(f2_run_dir, scenarios, forge2_dir, seed, f2_jvm, isolate, "q-forge-2")
        timings["forgeRun2CovS"] = round(time.monotonic() - t_f2, 2)

        # Determinism comparison (Run #1 vs Run #2)
        det_dir = out_dir / "compare-determinism"
        det_dir.mkdir(parents=True, exist_ok=True)
        det_verdicts = _compare(scenarios, forge1_dir, forge2_dir, det_dir)
        det_verdicts_by_q = {v["scenario"]: v for v in det_verdicts}

        # Forge branch coverage evaluation
        cov_json = forge2_dir / "coverage-forge.json"
        cov_doc = read_json(cov_json) if cov_json.is_file() else None
        cov_by_q = evaluate_forge_branch_coverage(game_entries, cov_doc)

        # Stage 4: Auto-revert execution (only for specs whose baseline trace is valid)
        valid_baseline_scens = {s for s, st in forge1_status_by_q.items() if st[0]}
        active_specs = [sp for sp in catalog_specs if sp.get("scenario") in valid_baseline_scens]
        if active_specs:
            t_rev = time.monotonic()
            exec_cat = out_dir / "active-reverts-catalog.json"
            fast_out = out_dir / "fast-reverts.json"
            write_json(exec_cat, active_specs)
            _run_verifier_suite(
                [
                    "fast-catalog",
                    "question-auto-reverts",
                    str(exec_cat),
                    "--mode", mode,
                    "--no-coverage",
                    "--per-spec-scenario",
                    "--skip-mod-build",
                    "--baseline-dir", str(forge1_dir),
                    "--out", str(fast_out),
                ],
                out_dir / "fast-reverts.log",
            )
            if fast_out.is_file():
                fast_doc = read_json(fast_out)
                for det in fast_doc.get("details") or []:
                    fast_results_by_id[det["id"]] = det
            timings["autoRevertRunS"] = round(time.monotonic() - t_rev, 2)

        # Stage 5: Fabric + Artynis parity
        t_act = time.monotonic()
        act_run = _run_artynis_batch(out_dir / "server-actual", scenarios, actual_dir, seed, isolate)
        timings["artynisRunS"] = round(time.monotonic() - t_act, 2)

        par_dir = out_dir / "compare-parity"
        par_dir.mkdir(parents=True, exist_ok=True)
        parity_verdicts = _compare(scenarios, forge1_dir, actual_dir, par_dir)
        parity_verdicts_by_q = {v["scenario"]: v for v in parity_verdicts}

        err_diff = compare_log_pairs([
            (
                "parity",
                Path(f1_run["log"]),
                Path(act_run["log"]),
                Path(f1_run["runDir"]),
                Path(act_run["runDir"]),
            )
        ])
        write_json(out_dir / "error-diff.json", err_diff)
        parity_extra_errors = list((err_diff.get("pairs", {}).get("parity") or {}).get("extraErrors") or [])

    timings["totalWallS"] = round(time.monotonic() - wall_start, 2)

    question_reports: list[dict] = []
    for qe in entries:
        qid = qe["id"]
        qrep = evaluate_question_verdict(
            qe,
            registered_in_jar=qe["scenarioClass"] in registered_classes,
            anticheat=anticheat_by_q.get(qid),
            plan_items=plan_items_by_q.get(qid, []),
            fast_results_by_id=fast_results_by_id,
            forge1_trace_status=forge1_status_by_q.get(qid),
            determinism_verdict=det_verdicts_by_q.get(qid),
            coverage_result=cov_by_q.get(qid),
            parity_verdict=parity_verdicts_by_q.get(qid),
            parity_log_extra_errors=parity_extra_errors,
        )
        question_reports.append(qrep)

    report = {
        "verdict": compute_overall_verdict(question_reports),
        "mode": mode,
        "isolate": isolate,
        "seed": seed,
        "questions": question_reports,
        "timings": timings,
    }
    write_json(out_dir / "report.json", report)
    summary_md = render_summary_markdown(report)
    (out_dir / "summary.md").write_text(summary_md, encoding="utf-8", newline="\n")
    print(summary_md)
    return report


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--question", required=True, help="Question id (Qxxxx), comma-separated ids, or 'all'")
    parser.add_argument("--questions-dir", default=str(DEFAULT_QUESTIONS_DIR))
    parser.add_argument("--out", default=str(CACHE / "question-judge" / "latest"))
    parser.add_argument("--isolate", choices=["none", "docker"], default="none")
    parser.add_argument("--mode", choices=["auto", "fast", "restart"], default="auto")
    parser.add_argument("--seed", type=int, default=FIXED_SEED)
    parser.add_argument("--skip-prepare", action="store_true")
    parser.add_argument("--skip-build", action="store_true")
    args = parser.parse_args(argv)

    try:
        report = judge_questions(
            args.question,
            questions_dir=Path(args.questions_dir),
            out_dir=Path(args.out),
            isolate=args.isolate,
            mode=args.mode,
            seed=args.seed,
            skip_prepare=args.skip_prepare,
            skip_build=args.skip_build,
        )
        return EXIT_CODES[report["verdict"]]
    except Exception as exc:
        print(f"[judge_question_test] INVALID: {exc}", file=sys.stderr)
        return EXIT_CODES[VERDICT_INVALID]


if __name__ == "__main__":
    raise SystemExit(main())
