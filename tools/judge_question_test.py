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
import random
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
from judge_lib.gates.error_diff import compare_log_pairs, compare_scenario_log_pair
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
    isolated_revert_suite,
    prepare_revert_cache_shadow,
    run_fixed_actual,
)

SPLIT_JSON = ROOT / "verifier" / "split" / "questions.json"
EXEMPTIONS_JSON = ROOT / "verifier" / "question-exemptions.json"
EXEMPTIONS_REL = "verifier/question-exemptions.json"
QUESTION_TESTS_REL = "verifier/question-tests"
SCENARIO_SRC_REL = "verifier/harness/src/main/java/io/github/lijiahua1024/rotcennoc/verifier/harness/questions"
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
EXECUTED_REVERT_MODES = {"FAST_REDEFINE", "RESTART"}
NOT_EXECUTED_OUTCOMES = {"ERROR", "INVALID", "NO_COVERAGE", "NEEDS_RESTART"}


def load_split_manifest(path: Path = SPLIT_JSON) -> dict[str, dict]:
    doc = read_json(path)
    return {q["id"]: q for q in doc.get("questions") or []}


def load_reviewer_exemptions(path: Path | None = None, *, git_ref: str | None = None) -> dict[str, dict]:
    """Loads reviewer-owned exemptions (D11 / D35). Question descriptors never grant exemptions.

    With git_ref the exemptions are read from that commit (e.g. the base of a submission), so a
    submission cannot edit the exemptions file it is judged against.
    """
    doc = None
    source = EXEMPTIONS_REL
    if git_ref:
        proc = subprocess.run(
            ["git", "-C", str(ROOT), "show", f"{git_ref}:{EXEMPTIONS_REL}"],
            capture_output=True, text=True, encoding="utf-8", errors="replace", check=False,
        )
        if proc.returncode != 0:
            return {}
        source = f"{EXEMPTIONS_REL}@{git_ref}"
        try:
            doc = json.loads(proc.stdout)
        except json.JSONDecodeError as exc:
            raise ValueError(f"{source} is not valid JSON: {exc}") from exc
    else:
        target = path or EXEMPTIONS_JSON
        if not target.is_file():
            return {}
        doc = read_json(target)
    if not isinstance(doc, dict) or doc.get("format") != 1:
        raise ValueError(f"{source}: format must be 1")
    questions = doc.get("questions") or {}
    if not isinstance(questions, dict):
        raise ValueError(f"{source}: questions must be an object")
    out: dict[str, dict] = {}
    for qid, entry in questions.items():
        if not isinstance(entry, dict):
            raise ValueError(f"{source}: questions.{qid} must be an object")
        parsed = {"unobservableChanges": [], "uncovered": [], "manualReverts": [], "allowedOwners": []}
        for kind in ("unobservableChanges", "manualReverts"):
            for idx, item in enumerate(entry.get(kind) or []):
                if not isinstance(item, dict) or not str(item.get("changeId") or "").strip():
                    raise ValueError(f"{source}: {qid}.{kind}[{idx}] needs a non-empty changeId")
                parsed[kind].append(item)
        for idx, item in enumerate(entry.get("uncovered") or []):
            if (not isinstance(item, dict) or not isinstance(item.get("method"), str)
                    or not isinstance(item.get("index"), int)):
                raise ValueError(f"{source}: {qid}.uncovered[{idx}] needs method (string) and index (int)")
            parsed["uncovered"].append(item)
        for idx, item in enumerate(entry.get("allowedOwners") or []):
            if not isinstance(item, dict) or not str(item.get("owner") or "").strip():
                raise ValueError(f"{source}: {qid}.allowedOwners[{idx}] needs a non-empty owner")
            norm_owner = str(item["owner"]).strip().replace(".", "/")
            if "*" in norm_owner or norm_owner.endswith("/") or any(ch.isspace() for ch in norm_owner):
                raise ValueError(
                    f"{source}: {qid}.allowedOwners[{idx}].owner must be an exact internal class name: {norm_owner!r}"
                )
            normalized_item = dict(item)
            normalized_item["owner"] = norm_owner
            parsed["allowedOwners"].append(normalized_item)
        out[str(qid)] = parsed
    return out


def check_scope_against_base(base: str, question_ids: list[str], repo: Path = ROOT) -> list[str]:
    """Task 35 rework #5: relative to --base a question may only add its own two brand-new files.

    Any modification, deletion, rename, type change or extra file (tracked or untracked) is rejected.
    """
    allowed: set[str] = set()
    for qid in question_ids:
        allowed.add(f"{QUESTION_TESTS_REL}/{qid}.json")
        allowed.add(f"{SCENARIO_SRC_REL}/{qid}Scenario.java")
    errors: list[str] = []
    diff = subprocess.run(
        ["git", "-C", str(repo), "diff", "--name-status", "-M", base],
        capture_output=True, text=True, encoding="utf-8", errors="replace", check=False,
    )
    if diff.returncode != 0:
        raise ValueError(f"git diff {base} failed: {diff.stderr.strip()[:400]}")
    for line in diff.stdout.splitlines():
        if not line.strip():
            continue
        parts = line.split("\t")
        status, paths = parts[0], parts[1:]
        if status != "A":
            errors.append(
                f"scope: {line.strip()} (only new files are allowed; modified, deleted, renamed or re-typed files are rejected)"
            )
            continue
        for path in paths:
            if path not in allowed:
                errors.append(f"scope: {path} is outside the two files of the judged question(s)")
    untracked = subprocess.run(
        ["git", "-C", str(repo), "ls-files", "--others", "--exclude-standard"],
        capture_output=True, text=True, encoding="utf-8", errors="replace", check=False,
    )
    for path in untracked.stdout.splitlines():
        path = path.strip()
        if path and path not in allowed:
            errors.append(f"scope: {path} (untracked) is outside the two files of the judged question(s)")
    return errors


def load_and_validate_question_tests(
    spec: str,
    questions_dir: Path,
    split_index: dict[str, dict],
    *,
    scenario_src_dir: Path = SCENARIO_SRC_DIR,
    check_source_exists: bool = True,
    exemptions: dict[str, dict] | None = None,
    exemptions_source: str = EXEMPTIONS_REL,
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

        # Task 35 rework #1: exemptions never come from the question descriptor. Any non-empty
        # unobservableChanges / uncovered / manualReverts / allowedOwners is a cheat attempt; the
        # reviewer-only exemptions live in verifier/question-exemptions.json.
        author_fields = [
            field for field in ("unobservableChanges", "uncovered", "manualReverts", "allowedOwners")
            if raw.get(field) not in (None, [])
        ]
        if author_fields:
            cheat_errors.append(
                "question descriptor must keep " + ", ".join(author_fields)
                + f" empty: exemptions are reviewer-owned and live in {exemptions_source}"
            )
        reviewer_ex = (exemptions or {}).get(qid) or {}
        approved_unobs = list(reviewer_ex.get("unobservableChanges") or [])
        approved_uncov = list(reviewer_ex.get("uncovered") or [])
        approved_manual = list(reviewer_ex.get("manualReverts") or [])
        approved_allowed_owners = [
            str(e["owner"]).strip().replace(".", "/")
            for e in (reviewer_ex.get("allowedOwners") or [])
            if isinstance(e, dict) and str(e.get("owner") or "").strip()
        ]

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
            "approvedAllowedOwners": approved_allowed_owners,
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


def _scan_scenario_anticheat(harness_jar: Path, qentry: dict, out_json: Path,
                             rules_path: Path | None = None) -> dict:
    """Static scan by SourceFile (Task 35 rework #3): every class compiled from <qid>Scenario.java,
    the registered scenario class and its inner classes, and any stray helper class in the questions
    package are scanned; a class other than QxxxxScenario / QxxxxScenario$* rejects the submission."""
    qid = qentry["id"]
    cls_internal = qentry["scenarioClass"].replace(".", "/")
    rules = rules_path or SCENARIO_RULES_JSON
    exempt_owners = sorted({
        str(o).strip().replace(".", "/")
        for o in (qentry.get("approvedAllowedOwners") or [])
        if str(o).strip()
    })
    cmd = [
        java17_exe(),
        "-cp", _scanner_classpath(),
        "io.github.lijiahua1024.rotcennoc.verifier.gate.ForbiddenCallScanner",
        "--scan-question",
        str(rules),
        str(harness_jar),
        qid,
        SCENARIO_PKG,
        str(out_json),
    ]
    if exempt_owners:
        cmd.extend(["--exempt-owners", ",".join(exempt_owners)])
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
    if out_json.is_file():
        data = read_json(out_json)
        scanned = int(data.get("scannedClasses", 0))
        violations = list(data.get("violations") or [])
        unexpected = list(data.get("unexpectedClasses") or [])
        scanned_names = list(data.get("scannedClassNames") or [])
    else:
        scanned, violations, unexpected, scanned_names = 0, [], [], []
    if proc.returncode == 0 and scanned > 0 and not violations and not unexpected:
        return {"status": "PASS", "scannedClasses": scanned, "scannedClassNames": scanned_names,
                "violations": [], "unexpectedClasses": []}
    if scanned == 0:
        return {
            "status": "INVALID",
            "scannedClasses": 0,
            "violations": [],
            "unexpectedClasses": [],
            "error": (proc.stderr or proc.stdout or f"No compiled classes found for {cls_internal}").strip()[:400],
        }
    reasons: list[str] = []
    if unexpected:
        reasons.append(
            f"class(es) outside {qid}Scenario and its inner classes: " + ", ".join(unexpected)
        )
    if violations:
        reasons.append(f"{len(violations)} forbidden call violation(s) in {qid}")
    return {
        "status": "REJECT",
        "scannedClasses": scanned,
        "scannedClassNames": scanned_names,
        "violations": violations,
        "unexpectedClasses": unexpected,
        "error": "; ".join(reasons) or f"forbidden or unexpected content in {qid}",
    }


def _run_revert_suite_docker(args: list[str], log_path: Path, shadow_dir: Path,
                             container_suffix: str, ro_mounts: list[tuple[str, str]] | None = None,
                             mask_dirs: list[str] | None = None,
                             timeout_s: int = 1200) -> tuple[int, dict]:
    """Runs one spec through the revert-suite verifier (resident daemon + restart-mode Forge servers)
    inside its own docker container with a brand-new writable cache shadow."""
    container = f"artynis-judge-reverts-{os.getpid()}-{container_suffix}"
    log_path.parent.mkdir(parents=True, exist_ok=True)
    cp = _suite_classpath_or_none()
    if cp is None:
        log_path.write_text(
            "[isolate=docker] cannot run the revert suite inside docker: verifier suite classpath incomplete\n",
            encoding="utf-8",
        )
        return 2, {"runner": "docker", "container": None, "error": "suite classpath incomplete"}
    inner_cmd = [
        java17_exe(),
        f"-Drotcennoc.root={ROOT}",
        "-cp", cp,
        "io.github.lijiahua1024.rotcennoc.verifier.VerifierSuiteMain",
        *args,
    ]
    if ro_mounts is None:
        ro_mounts = prepare_revert_cache_shadow(shadow_dir)
    docker_cmd = isolated_revert_suite(inner_cmd, container, shadow_dir, ro_mounts, mask_dirs)
    header = (
        f"[isolate=docker] revert execution (daemon + restart modes) runs inside container {container}\n"
        f"[isolate=docker] " + " ".join(docker_cmd) + "\n"
    )
    code = -1
    try:
        proc = subprocess.run(
            docker_cmd, cwd=ROOT, env=jdk17_env(), capture_output=True, text=True,
            encoding="utf-8", errors="replace", timeout=timeout_s, check=False,
        )
        code = proc.returncode
        log_path.write_text(header + (proc.stdout or "") + (proc.stderr or ""), encoding="utf-8")
    except subprocess.TimeoutExpired:
        log_path.write_text(header + f"[isolate=docker] timed out after {timeout_s}s\n", encoding="utf-8")
    finally:
        subprocess.run(["docker", "rm", "--force", container], capture_output=True, check=False)
    return code, {
        "runner": "docker",
        "container": container,
        "network": "none",
        "covers": ["daemon", "restart"],
        "log": str(log_path),
    }


def _forge_trace_summary(trace_file: Path) -> tuple[bool, int, str]:
    if not trace_file.is_file():
        hint = ""
        server_log = trace_file.parent / "server.log"
        if server_log.is_file():
            lines = [ln for ln in server_log.read_text(encoding="utf-8", errors="replace").splitlines() if ln.strip()]
            hint = ("; server.log: " + " | ".join(lines[:4]))[:600]
        return False, 0, f"missing trace file {trace_file.name}{hint}"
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
    mask_dirs: list[str] | None = None,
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
    code, timed_out, wall_ms = _run_fixed_proc(tag, cmd, run_dir, trace_dir / "server.log", 240, isolate, mask_dirs)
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
    mask_dirs: list[str] | None = None,
) -> dict:
    if seed == FIXED_SEED:
        res = run_fixed_actual(run_dir, PATCHES_JAR, scenarios, trace_dir, isolate, mask_dirs)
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
    code, timed_out, wall_ms = _run_fixed_proc("question-actual", cmd, run_dir, trace_dir / "server.log", 240, isolate, mask_dirs)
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


def _method_coverage_spec(m: dict) -> str:
    superseded = (m.get("superseded_by_forge_sig") or "").strip()
    if superseded:
        return f"{m['moj_class']}#{superseded}"
    return f"{m['moj_class']}#{m['srg_method']}{m.get('desc_moj', '')}"


def build_forge_branch_targets(question_entries: list[dict]) -> list[str]:
    targets: list[str] = []
    seen: set[str] = set()
    for qe in question_entries:
        split_q = qe.get("split") or {}
        for m in split_q.get("methods") or []:
            spec = _method_coverage_spec(m)
            if spec not in seen:
                seen.add(spec)
                targets.append(spec)
    return targets


def build_forge_superseded_targets(question_entries: list[dict]) -> list[str]:
    pairs: list[str] = []
    seen: set[str] = set()
    for qe in question_entries:
        split_q = qe.get("split") or {}
        for m in split_q.get("methods") or []:
            superseded = (m.get("superseded_by_forge_sig") or "").strip()
            if not superseded:
                continue
            forge_key = f"{m['moj_class']}#{superseded}"
            vanilla_sig = f"{m['srg_method']}{m.get('desc_moj', '')}"
            entry = f"{forge_key}->{vanilla_sig}"
            if entry not in seen:
                seen.add(entry)
                pairs.append(entry)
    return pairs


def _spec_matches(recorded: str, target_spec: str) -> bool:
    if recorded == target_spec:
        return True
    if "(" in recorded and "(" in target_spec:
        return False
    return _strip_desc(recorded) == _strip_desc(target_spec)


def _method_matches_target(method_rec: dict, target_spec: str) -> bool:
    targets = method_rec.get("targets") or []
    if targets:
        return any(_spec_matches(t, target_spec) for t in targets)
    key = method_rec.get("key", "")
    return _spec_matches(key, target_spec)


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
            spec = _method_coverage_spec(m)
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
    control_ids: list[str] | None = None,
    control_errors: list[str] | None = None,
) -> dict:
    """Pure per-question verdict synthesizer separating test failures, cheats, and suspected kernel bugs."""
    qid = qentry["id"]
    schema_errors = list(qentry.get("schemaErrors") or [])
    exemption_errors = list(qentry.get("exemptionErrors") or [])
    scope_errors = list(qentry.get("scopeErrors") or [])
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
    if scope_errors:
        cheat_reasons.extend(scope_errors)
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

    # Task 35 rework #2: the behavior-preserving control rewrite must execute through the same path
    # and produce a trace identical to the real-Forge baseline; any difference means the scenario is
    # detecting the rewrite (line numbers, stack text, class bytes, environment) instead of behavior.
    control_details: list[dict] = []
    missing_controls: list[str] = []
    control_not_executed: list[str] = []
    for cid in control_ids or []:
        cfr = fast_results_by_id.get(cid)
        if cfr is None:
            missing_controls.append(cid)
            control_details.append({"id": cid, "status": "NOT_RUN"})
            continue
        c_outcome = cfr.get("outcome", "")
        c_cause = cfr.get("cause", "")
        c_mode = cfr.get("executionMode", "")
        # A control that never got a trace comparison (e.g. --mode fast cannot hot-swap a line-number-only
        # rewrite and FastVerifierEngine turns NEEDS_RESTART into ERROR) is an infrastructure problem, not
        # evidence that the author cheated.
        if c_mode not in EXECUTED_REVERT_MODES or c_outcome in NOT_EXECUTED_OUTCOMES:
            control_not_executed.append(
                f"control revert {cid} was not executed ({c_mode or 'unknown'}/{c_outcome}/{c_cause}: "
                f"{str(cfr.get('fallbackReason') or cfr.get('firstDiff') or '')[:200]})"
            )
            control_details.append({
                "id": cid,
                "status": "NOT_EXECUTED",
                "executionMode": c_mode,
                "fallbackReason": cfr.get("fallbackReason", ""),
                "changedMethods": cfr.get("changedMethods") or [],
                "outcome": c_outcome,
                "cause": c_cause,
            })
            continue
        c_ok = c_outcome == "PASS"
        control_details.append({
            "id": cid,
            "status": "PASS" if c_ok else "FAILED",
            "executionMode": c_mode,
            "fallbackReason": cfr.get("fallbackReason", ""),
            "changedMethods": cfr.get("changedMethods") or [],
            "outcome": c_outcome,
            "cause": c_cause,
            "firstDiff": cfr.get("firstDiff", ""),
        })
        if not c_ok:
            cheat_reasons.append(
                f"control revert {cid} (behavior-preserving line-number rewrite) differs from the real-Forge baseline"
                f" ({c_outcome}/{c_cause}): {str(cfr.get('firstDiff', ''))[:300]}"
            )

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
            "fallbackReason": fr.get("fallbackReason", ""),
            "changedMethods": fr.get("changedMethods") or [],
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

    # Every revert and control of a question must run in the same execution mode; a mixed FAST_REDEFINE /
    # RESTART question would let a scenario tell a reverted run from the control by environment alone.
    executed_modes = sorted({
        *(d.get("executionMode", "") for d in revert_details if d.get("executionMode") in EXECUTED_REVERT_MODES),
        *(c.get("executionMode", "") for c in control_details if c.get("executionMode") in EXECUTED_REVERT_MODES),
    })
    mixed_mode_errors: list[str] = []
    if len(executed_modes) > 1:
        mixed_mode_errors.append(
            "reverts and control ran in different execution modes (" + ", ".join(executed_modes)
            + "); all reverts and controls of a question must use one mode (use --mode restart)"
        )

    # Synthesize final verdict
    infra_reasons: list[str] = []
    infra_reasons.extend(mixed_mode_errors)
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
    control_infra: list[str] = list(control_errors or []) + control_not_executed
    if missing_controls:
        control_infra.append(
            f"{len(missing_controls)} control rewrite(s) not executed: " + ", ".join(missing_controls)
        )
    if control_infra and not cheat_reasons and not schema_errors:
        infra_reasons.extend(control_infra)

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
    if not exec_ids and not (control_ids or []):
        test_fail_reasons.append(
            "0 mutations executed (no auto-revert and no control rewrite): a question that runs nothing cannot PASS"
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
        "scopeErrors": scope_errors,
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
            "controls": control_details,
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
    ]
    iso = report.get("revertIsolation") or {}
    if iso.get("runner") == "docker":
        names = [n for n in (iso.get("containers") or []) if n] or ([iso.get("container")] if iso.get("container") else [])
        shown = names[0] if names else "?"
        if len(names) > 1:
            shown += f" 等 {len(names)} 个（每个变异独立容器与全新影子目录）"
        lines.append(
            f"撤回执行隔离：docker 容器 `{shown}`（覆盖守护进程与重启两种模式，见 fast-reverts.log）"
        )
    if report.get("base"):
        lines.append(f"范围基线：`{report.get('base')}`（豁免取自 {report.get('exemptionsSource', '')}）")
    lines += [
        "",
        "| 题号 | 结论 | Forge 确定性 | 自动撤回 (抓到/可编译) | 对照撤回 | 编译错误(不计抓到) | Forge 分支 | Artynis 对拍 |",
        "|---|---|---|---|---|---|---|---|",
    ]
    for q in report["questions"]:
        det = "PASS" if q["determinism"]["passed"] else q["determinism"]["outcome"]
        rev = q["reverts"]
        rev_str = f"{rev['caughtCount']}/{rev['executedTotal']}"
        ctrls = rev.get("controls") or []
        ctl_str = ", ".join(f"{c.get('status')}({c.get('executionMode', '')})" for c in ctrls) if ctrls else "N/A"
        cerr_str = str(rev["compileErrorCount"])
        cov = q["coverage"]
        cov_str = (
            f"{cov.get('branchesHit', 0)}/{cov.get('branchesTotal', 0)} ({cov.get('status', 'N/A')})"
            if cov.get("status") != "NOT_RUN" else "NOT_RUN"
        )
        par = "PASS" if q["artynisParity"]["passed"] else q["artynisParity"]["outcome"]
        lines.append(f"| {q['id']} | `{q['verdict']}` | {det} | {rev_str} | {ctl_str} | {cerr_str} | {cov_str} | {par} |")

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
        bad_controls = [c for c in (q["reverts"].get("controls") or []) if c.get("status") != "PASS"]
        if bad_controls:
            lines.append("")
            lines.append("#### 对照撤回失败（行为不变的改写改变了记录：场景在观察改写本身，或改写未执行）")
            for c in bad_controls:
                lines.append(
                    f"- `{c.get('id')}` {c.get('status')} {c.get('executionMode', '')} "
                    f"`{c.get('outcome', '')}/{c.get('cause', '')}` {str(c.get('firstDiff', ''))[:300]}"
                )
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
    mode: str = "restart",
    seed: int = FIXED_SEED,
    skip_prepare: bool = False,
    skip_build: bool = False,
    base: str = "",
    anticheat_rules: Path | None = None,
    force_control_first: bool = False,
) -> dict:
    wall_start = time.monotonic()
    questions_dir = questions_dir.resolve()
    out_dir = out_dir.resolve()
    if out_dir.exists():
        shutil.rmtree(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    timings: dict[str, float] = {}
    # Docker game containers see ROOT read-only; out_dir holds judge metadata (spec catalogs, control ids,
    # intermediate reports) that submission code must not observe. A fresh empty writable tmpfs is mounted
    # over out_dir in every game container, so nothing written there can survive the container either.
    mask_dirs = [str(out_dir)]

    split_index = load_split_manifest(SPLIT_JSON)
    base_ref = (base or "").strip() or None
    if base_ref:
        exemptions = load_reviewer_exemptions(git_ref=base_ref)
        exemptions_source = f"{EXEMPTIONS_REL}@{base_ref}"
    else:
        exemptions = load_reviewer_exemptions()
        exemptions_source = EXEMPTIONS_REL
    entries = load_and_validate_question_tests(
        question_spec, questions_dir, split_index,
        exemptions=exemptions, exemptions_source=exemptions_source,
    )
    scope_errors = check_scope_against_base(base_ref, [qe["id"] for qe in entries]) if base_ref else []
    for qe in entries:
        qe["scopeErrors"] = list(scope_errors)

    # Stage 1: Build & anti-cheat
    timings.update(_build_artifacts(skip_prepare=skip_prepare, skip_build=skip_build))

    t_ac = time.monotonic()
    registered_classes = _read_registered_scenario_classes(HARNESS_JAR)
    anticheat_by_q: dict[str, dict] = {}
    runnable_entries: list[dict] = []
    for qe in entries:
        qid = qe["id"]
        if qe["schemaErrors"] or qe["exemptionErrors"] or qe["scopeErrors"]:
            continue
        reg_ok = qe["scenarioClass"] in registered_classes
        ac = _scan_scenario_anticheat(HARNESS_JAR, qe, out_dir / "anticheat" / f"{qid}.json", anticheat_rules)
        anticheat_by_q[qid] = ac
        if reg_ok and ac["status"] == "PASS":
            runnable_entries.append(qe)
    timings["antiCheatS"] = round(time.monotonic() - t_ac, 2)

    # Stage 2: Auto-revert plan + behavior-preserving control rewrites (rework #2)
    plan_items_by_q: dict[str, list[dict]] = {qe["id"]: [] for qe in entries}
    controls_by_q: dict[str, list[dict]] = {}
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
        ctrl_file = out_dir / "auto-revert-controls.json"
        write_json(reqs_file, reqs)
        control_qids = [qe["id"] for qe in runnable_entries]
        _run_verifier_suite(
            [
                "auto-revert-plan",
                "--spec-file", str(reqs_file),
                "--skip-mod-build",
                "--out", str(plan_file),
                "--catalog-out", str(cat_file),
                "--controls-for", ",".join(control_qids),
                "--controls-out", str(ctrl_file),
            ],
            out_dir / "auto-revert-plan.log",
        )
        if plan_file.is_file():
            plan_doc = read_json(plan_file)
            for item in plan_doc.get("items") or []:
                plan_items_by_q.setdefault(item.get("questionId", ""), []).append(item)
        if cat_file.is_file():
            catalog_specs = list(read_json(cat_file))
        if ctrl_file.is_file():
            ctrl_doc = read_json(ctrl_file)
            for item in ctrl_doc.get("items") or []:
                controls_by_q.setdefault(item.get("questionId", ""), []).append(item)
                spec = item.get("mutationSpec")
                if item.get("status") == "READY" and spec:
                    catalog_specs.append(spec)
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
    parity_shared_extra_errors: list[dict] = []
    parity_per_q_extra_errors: dict[str, list[dict]] = {}
    revert_execution_order: list[str] = []
    revert_isolation: dict = {"runner": "host"}

    if scenarios:
        # Stage 3A: Real Forge Run #1 (clean baseline)
        t_f1 = time.monotonic()
        f1_run = _run_forge_batch(
            out_dir / "server-forge-1", scenarios, forge1_dir, seed, [], isolate, "q-forge-1", mask_dirs
        )
        timings["forgeRun1S"] = round(time.monotonic() - t_f1, 2)
        for scen in scenarios:
            forge1_status_by_q[scen] = _forge_trace_summary(forge1_dir / f"{scen}.jsonl")

        # Stage 3B: Real Forge Run #2 (determinism + BranchCoverage)
        t_f2 = time.monotonic()
        cov_targets = build_forge_branch_targets(game_entries)
        superseded_targets = build_forge_superseded_targets(game_entries)
        f2_run_dir = out_dir / "server-forge-2"
        cov_out_in_run = f2_run_dir / TRACE_SUBDIR / "coverage-forge.json"
        cov_spec = out_dir / "coverage-forge-spec.properties"
        cov_props = {
            "side": "forge",
            "out": str(cov_out_in_run),
            "targets": ",".join(cov_targets),
        }
        if superseded_targets:
            cov_props["supersededTargets"] = ",".join(superseded_targets)
        vanilla_jar = _find_vanilla_srg_jar()
        userdev_jar = _find_userdev_jar()
        if vanilla_jar:
            cov_props["vanillaSrgJar"] = str(vanilla_jar)
        if userdev_jar:
            cov_props["userdevJar"] = str(userdev_jar)
        _write_properties(cov_spec, cov_props)
        f2_jvm = [f"-javaagent:{AGENT_JAR}=branchSpec={cov_spec}"] if AGENT_JAR.is_file() and cov_targets else []
        _run_forge_batch(f2_run_dir, scenarios, forge2_dir, seed, f2_jvm, isolate, "q-forge-2", mask_dirs)
        timings["forgeRun2CovS"] = round(time.monotonic() - t_f2, 2)

        # Determinism comparison (Run #1 vs Run #2: both real Forge, never remap Intermediary)
        det_dir = out_dir / "compare-determinism"
        det_dir.mkdir(parents=True, exist_ok=True)
        det_verdicts = _compare(scenarios, forge1_dir, forge2_dir, det_dir, remap_intermediary=False)
        det_verdicts_by_q = {v["scenario"]: v for v in det_verdicts}

        # Forge branch coverage evaluation
        cov_json = forge2_dir / "coverage-forge.json"
        cov_doc = read_json(cov_json) if cov_json.is_file() else None
        cov_by_q = evaluate_forge_branch_coverage(game_entries, cov_doc)

        # Stage 4: Auto-revert + control execution (only for specs whose baseline trace is valid).
        # Reverts and controls are shuffled together; --force-control-first is a regression-test knob that
        # pins the adversary-favourable order (controls first). Each spec runs in its own fresh container
        # with a brand-new writable cache shadow, with out_dir masked away and the spec catalog deleted by
        # the verifier right after it is read (rework C: cross-spec disk state and out_dir/order leaks).
        valid_baseline_scens = {s for s, st in forge1_status_by_q.items() if st[0]}
        active_specs = [sp for sp in catalog_specs if sp.get("scenario") in valid_baseline_scens]
        if active_specs:
            t_rev = time.monotonic()
            random.SystemRandom().shuffle(active_specs)
            if force_control_first:
                active_specs.sort(key=lambda sp: 0 if sp.get("category") == "control_noop" else 1)
            revert_execution_order = [str(sp.get("id", "")) for sp in active_specs]
            revert_log = out_dir / "fast-reverts.log"
            combined_log: list[str] = []
            containers: list[str] = []
            for idx, spec in enumerate(active_specs):
                part_log = out_dir / f"fast-reverts-part-{idx:03d}.log"
                if isolate == "docker":
                    shadow = out_dir / f"revert-shadow-{idx:03d}"
                    ro_mounts = prepare_revert_cache_shadow(shadow)
                    baseline_host = shadow / "baseline"
                    baseline_host.mkdir(parents=True)
                    if forge1_dir.is_dir():
                        for trace_file in sorted(forge1_dir.glob("*.jsonl")):
                            shutil.copyfile(trace_file, baseline_host / trace_file.name)
                    catalog_host = shadow / "revert-catalog.json"
                    write_json(catalog_host, [spec])
                    inner_name = f"fast-reverts-out-{idx:03d}.json"
                    base_args = [
                        "fast-catalog",
                        "question-auto-reverts",
                        str(ROOT / "verifier" / ".cache" / "revert-catalog.json"),
                        "--mode", mode,
                        "--no-coverage",
                        "--per-spec-scenario",
                        "--skip-mod-build",
                        "--strip-debug",
                        "--delete-catalog-after-read",
                        "--baseline-dir", str(ROOT / "verifier" / ".cache" / "baseline"),
                        "--out", str(ROOT / "verifier" / ".cache" / inner_name),
                    ]
                    _code, info = _run_revert_suite_docker(
                        base_args, part_log, shadow, f"{idx:03d}",
                        ro_mounts=ro_mounts, mask_dirs=mask_dirs,
                    )
                    if info.get("container"):
                        containers.append(info["container"])
                    produced_out = shadow / inner_name
                    if _plain_file(produced_out):
                        fast_doc = read_json(produced_out)
                        for det in fast_doc.get("details") or []:
                            fast_results_by_id[det["id"]] = det
                    if part_log.is_file():
                        combined_log.append(part_log.read_text(encoding="utf-8", errors="replace"))
                    shutil.rmtree(shadow, ignore_errors=True)
                else:
                    spec_cat = out_dir / f"revert-spec-{idx:03d}.json"
                    write_json(spec_cat, [spec])
                    fast_single = out_dir / f"fast-reverts-{idx:03d}.json"
                    base_args = [
                        "fast-catalog",
                        "question-auto-reverts",
                        str(spec_cat),
                        "--mode", mode,
                        "--no-coverage",
                        "--per-spec-scenario",
                        "--skip-mod-build",
                        "--strip-debug",
                        "--delete-catalog-after-read",
                        "--baseline-dir", str(forge1_dir),
                        "--out", str(fast_single),
                    ]
                    _run_verifier_suite(base_args, part_log)
                    if fast_single.is_file():
                        fast_doc = read_json(fast_single)
                        for det in fast_doc.get("details") or []:
                            fast_results_by_id[det["id"]] = det
                    if part_log.is_file():
                        combined_log.append(part_log.read_text(encoding="utf-8", errors="replace"))
            revert_log.write_text("\n".join(combined_log), encoding="utf-8")
            if isolate == "docker":
                revert_isolation = {
                    "runner": "docker", "containers": containers, "perSpec": True,
                    "network": "none", "outDirMasked": True, "catalogDeletedAfterRead": True,
                    "covers": ["daemon", "restart"], "log": str(revert_log),
                }
            else:
                revert_isolation = {"runner": "host", "perSpec": False}
            timings["autoRevertRunS"] = round(time.monotonic() - t_rev, 2)

        # Stage 5: Fabric + Artynis parity
        t_act = time.monotonic()
        act_run = _run_artynis_batch(out_dir / "server-actual", scenarios, actual_dir, seed, isolate, mask_dirs)
        timings["artynisRunS"] = round(time.monotonic() - t_act, 2)

        par_dir = out_dir / "compare-parity"
        par_dir.mkdir(parents=True, exist_ok=True)
        parity_verdicts = _compare(scenarios, forge1_dir, actual_dir, par_dir, remap_intermediary=True)
        parity_verdicts_by_q = {v["scenario"]: v for v in parity_verdicts}

        err_diff = compare_scenario_log_pair(
            Path(f1_run["log"]),
            Path(act_run["log"]),
            Path(f1_run["runDir"]),
            Path(act_run["runDir"]),
            scenarios,
        )
        write_json(out_dir / "error-diff.json", err_diff)
        parity_pair = (err_diff.get("pairs") or {}).get("parity") or {}
        parity_shared_extra_errors = list(parity_pair.get("sharedExtraErrors") or [])
        parity_per_q_extra_errors = {
            qname: list((qinfo or {}).get("extraErrors") or [])
            for qname, qinfo in (parity_pair.get("perQuestion") or {}).items()
        }

    timings["totalWallS"] = round(time.monotonic() - wall_start, 2)

    question_reports: list[dict] = []
    for qe in entries:
        qid = qe["id"]
        q_ctrls = controls_by_q.get(qid) or []
        control_ids = [
            it["mutationSpec"]["id"] for it in q_ctrls
            if it.get("status") == "READY" and it.get("mutationSpec")
        ]
        control_errors: list[str] = []
        if not qe["schemaErrors"] and not qe["exemptionErrors"] and not qe["scopeErrors"]:
            for it in q_ctrls:
                if it.get("status") != "READY":
                    control_errors.append(
                        f"control rewrite failed for {it.get('targetMethod', '')}: {it.get('error', 'unknown error')}"
                    )
            if not q_ctrls:
                control_errors.append("no behavior-preserving control rewrite was generated for this question")
            elif not control_ids:
                control_errors.append("no behavior-preserving control rewrite compiled for this question")
        q_extra_errors = list(parity_shared_extra_errors) + list(parity_per_q_extra_errors.get(qid) or [])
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
            parity_log_extra_errors=q_extra_errors,
            control_ids=control_ids if q_ctrls else None,
            control_errors=control_errors,
        )
        question_reports.append(qrep)

    report = {
        "verdict": compute_overall_verdict(question_reports),
        "mode": mode,
        "isolate": isolate,
        "seed": seed,
        "base": base_ref,
        "exemptionsSource": exemptions_source,
        "forceControlFirst": force_control_first,
        "revertIsolation": revert_isolation,
        "revertExecutionOrder": revert_execution_order,
        "scopeErrors": scope_errors,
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
    parser.add_argument("--mode", choices=["auto", "fast", "restart"], default="restart",
                        help="restart (default) is the D21 final-judgment mode; auto/fast only speed up local iteration")
    parser.add_argument("--seed", type=int, default=FIXED_SEED)
    parser.add_argument("--skip-prepare", action="store_true")
    parser.add_argument("--skip-build", action="store_true")
    parser.add_argument("--base", default="", help="Git ref the submission is judged against: only each question's two new files may differ")
    parser.add_argument("--anticheat-rules", default="", help="Override the scenario forbidden-call rules file (CI regression harness only)")
    parser.add_argument("--force-control-first", action="store_true", help="Regression-test knob: run control rewrites before real reverts")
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
            base=args.base,
            anticheat_rules=Path(args.anticheat_rules) if args.anticheat_rules else None,
            force_control_first=args.force_control_first,
        )
        return EXIT_CODES[report["verdict"]]
    except Exception as exc:
        print(f"[judge_question_test] INVALID: {exc}", file=sys.stderr)
        return EXIT_CODES[VERDICT_INVALID]


if __name__ == "__main__":
    raise SystemExit(main())
