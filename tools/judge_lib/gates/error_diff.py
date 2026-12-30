"""ERROR log diff gate (ROADMAP stage 2 / D10).

Extracts ERROR and FATAL records from both sides across random, fixed, and Fabric-parity server
logs, normalizes Fabric and Forge log4j headers identically, and rejects any submission that
introduces extra ERROR/FATAL records beyond the corresponding baseline (real Forge or Pure Fabric).
"""

from __future__ import annotations

import re
from collections import Counter
from pathlib import Path

from verify_task07_c5_top100_worldrun import filter_extra_errors
from verify_world_run import EXCEPTION_LINE_RE, WORKER_RE, normalize_message

from judge_lib.common import INVALID, PASS, REJECT, JudgeContext, gate_result, write_json
from judge_lib.gates.fixed_scenario import comparable_fixed_scenarios

NAME = "error-diff"
ORDER = 60
STAGE = "judge"

# Matches both Fabric ("[12:34:56] [Thread/ERROR]: msg") and Forge ("[29Dec2026 12:34:56.789] [Thread/ERROR] [logger/]: msg").
_UNIFIED_LOG_RE = re.compile(
    r"^\[[^\]]+\] \[([^/\]]+)/(INFO|WARN|ERROR|FATAL)\](?: \[[^\]]*\])?: (.*)$"
)


def extract_error_records(lines: list[str], run_dir: Path) -> list[dict]:
    """Extracts normalized ERROR and FATAL records from a Fabric or Forge server log."""
    errors: list[dict] = []
    i = 0
    n = len(lines)
    while i < n:
        line = lines[i]
        m = _UNIFIED_LOG_RE.match(line)
        if m:
            thread, level, msg = m.group(1), m.group(2), m.group(3)
            if level in ("ERROR", "FATAL"):
                exc_summary = ""
                j = i + 1
                while j < n and not _UNIFIED_LOG_RE.match(lines[j]):
                    cand = lines[j].strip()
                    if not exc_summary and EXCEPTION_LINE_RE.match(cand):
                        exc_summary = cand
                    j += 1
                norm_thread = WORKER_RE.sub(r"\1-N", thread)
                norm_msg = normalize_message(msg, run_dir)
                if exc_summary:
                    norm_msg = f"{norm_msg} | {normalize_message(exc_summary, run_dir)}"
                errors.append({
                    "level": level,
                    "thread": norm_thread,
                    "normalized": f"[{norm_thread}/{level}]: {norm_msg}",
                    "raw": line + (f" | {exc_summary}" if exc_summary else ""),
                })
                i = j
                continue
        else:
            if " ERROR " in line or " FATAL " in line:
                norm = normalize_message(line, run_dir)
                errors.append({"level": "ERROR", "thread": "raw", "normalized": norm, "raw": line})
        i += 1
    return errors


def diff_error_counts(base_recs: list[dict], actual_recs: list[dict]) -> list[dict]:
    """Returns ERROR records appearing more frequently in actual_recs than in base_recs."""
    base_counts: Counter[str] = Counter(r["normalized"] for r in base_recs)
    actual_counts: Counter[str] = Counter(r["normalized"] for r in actual_recs)
    sample_raw: dict[str, str] = {}
    for r in actual_recs:
        sample_raw.setdefault(r["normalized"], r["raw"])
    extras: list[dict] = []
    for norm in sorted(actual_counts):
        delta = actual_counts[norm] - base_counts.get(norm, 0)
        if delta > 0:
            extras.append({
                "normalized": norm,
                "count": delta,
                "baselineCount": base_counts.get(norm, 0),
                "actualCount": actual_counts[norm],
                "sample_raw": sample_raw[norm],
            })
    return extras


def compare_log_pairs(pairs: list[tuple[str, Path | None, Path | None, Path, Path]]) -> dict:
    """Compares (pair_name, base_log, actual_log, base_run_dir, actual_run_dir) entries."""
    pair_reports: dict[str, dict] = {}
    all_extras: list[str] = []
    missing_baseline: list[str] = []

    for name, base_log, actual_log, base_dir, actual_dir in pairs:
        if base_log is None or not base_log.is_file():
            pair_reports[name] = {"status": INVALID, "reason": f"missing baseline log ({base_log})"}
            missing_baseline.append(name)
            continue
        if actual_log is None or not actual_log.is_file():
            pair_reports[name] = {"status": REJECT, "reason": f"missing submission log ({actual_log})"}
            all_extras.append(f"[{name}] missing submission log")
            continue

        base_lines = base_log.read_text(encoding="utf-8", errors="replace").splitlines()
        actual_lines = actual_log.read_text(encoding="utf-8", errors="replace").splitlines()
        base_errs = extract_error_records(base_lines, base_dir)
        actual_errs = extract_error_records(actual_lines, actual_dir)
        raw_extras = diff_error_counts(base_errs, actual_errs)
        unignored, ignored = filter_extra_errors(raw_extras)

        pair_reports[name] = {
            "status": REJECT if unignored else PASS,
            "baselineErrorCount": len(base_errs),
            "actualErrorCount": len(actual_errs),
            "extraErrorCount": sum(e["count"] for e in unignored),
            "extraErrors": unignored,
            "ignoredExtraErrors": ignored,
        }
        for e in unignored:
            all_extras.append(f"[{name} x{e['count']}] {e['normalized']}")

    if all_extras:
        status = REJECT
        summary = f"{len(all_extras)} extra ERROR/FATAL pattern(s) beyond baseline: " + "; ".join(all_extras[:3])
    elif missing_baseline or not pair_reports:
        status = INVALID
        summary = "missing baseline log(s): " + ", ".join(missing_baseline or ["none"])
    else:
        status = PASS
        summary = f"0 extra ERROR/FATAL entries across {len(pair_reports)} log pair(s)"
    return {"status": status, "summary": summary, "pairs": pair_reports}


def evaluate(ctx: JudgeContext) -> dict:
    pairs: list[tuple[str, Path | None, Path | None, Path, Path]] = [
        (
            "random",
            (ctx.forge_dir / "server.log") if ctx.forge_dir else None,
            (ctx.actual_dir / "server.log") if ctx.actual_dir else None,
            ctx.out / "server-forge",
            (ctx.actual_dir.parent / "server-actual") if ctx.actual_dir else ctx.out / "server-actual",
        ),
    ]
    if comparable_fixed_scenarios(ctx.questions):
        pairs.append((
            "fixed",
            (ctx.fixed_forge_dir / "server.log") if ctx.fixed_forge_dir else None,
            (ctx.fixed_actual_dir / "server.log") if ctx.fixed_actual_dir else None,
            ctx.out / "server-fixed-forge",
            (ctx.fixed_actual_dir.parent / "server-fixed-actual") if ctx.fixed_actual_dir else ctx.out / "server-fixed-actual",
        ))
    if ctx.fabric_pure_dir and (ctx.fabric_pure_dir / "server.log").is_file():
        pairs.append((
            "fabric",
            ctx.fabric_pure_dir / "server.log",
            (ctx.fabric_actual_dir / "server.log") if ctx.fabric_actual_dir else None,
            ctx.out / "server-fabric-pure",
            (ctx.fabric_actual_dir.parent / "server-fabric-actual") if ctx.fabric_actual_dir else ctx.out / "server-fabric-actual",
        ))

    evaluated = compare_log_pairs(pairs)
    out_file = ctx.out / "error-diff.json"
    write_json(out_file, evaluated)
    return gate_result(
        NAME,
        evaluated["status"],
        evaluated["summary"],
        pairs=evaluated["pairs"],
        evidence=[str(out_file)],
    )
