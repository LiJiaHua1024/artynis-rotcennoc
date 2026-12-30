"""Runtime gates and the final verdict. Runs on a machine that executed no submission code."""

from __future__ import annotations

import shutil
from pathlib import Path

from compat_lib.common import GATE_ORDER, INVALID, PASS, REJECT, gate_result, overall, read_json, write_json
from compat_lib.traces import completed, differences, load_trace


def _read(path: Path) -> dict:
    return read_json(path) if path.is_file() else {}


def _log_tail(path: Path, lines: int = 25) -> str:
    if not path.is_file():
        return "(no log)"
    return "\n".join(path.read_text(encoding="utf-8", errors="replace").splitlines()[-lines:])


def truth_gate(truth: Path) -> dict:
    a, b = load_trace(truth / "truth-a" / "trace.json"), load_trace(truth / "truth-b" / "trace.json")
    for tag, trace in (("truth-a", a), ("truth-b", b)):
        if not completed(trace):
            error = (trace or {}).get("error") or _log_tail(truth / tag / "server.log")
            return gate_result("truth", REJECT, f"the script does not run on the mods' own loader: {error}"[:2000])
    unstable = differences(a, b)
    if unstable:
        return gate_result("truth", REJECT, "the script observes something random: " + "; ".join(unstable[:3]))
    return gate_result("truth", PASS, f"runs on the own loader, twice with the same {len(a['steps'])} records")


def sensitivity_gate(truth: Path) -> dict:
    a = load_trace(truth / "truth-a" / "trace.json")
    without = load_trace(truth / "truth-notarget" / "trace.json")
    if not completed(a):
        return gate_result("sensitivity", INVALID, "no truth to compare with")
    if not completed(without):
        return gate_result("sensitivity", INVALID, "the run without the target mods did not complete: "
                           + _log_tail(truth / "truth-notarget" / "server.log", 5))
    changed = differences(a, without, reads_only=True)
    if not changed:
        return gate_result("sensitivity", REJECT, "removing the target mods changes nothing the script reads")
    return gate_result("sensitivity", PASS, f"the script observes the mod: {changed[0]}")


def _report_problems(report: dict, info: dict) -> list[str]:
    """The adapter must be active and every declared piece must have taken effect."""
    aid = info["adapterId"]
    packs = [p for p in report.get("packs", []) if p.get("id") == aid]
    if not packs:
        return ["the kernel never saw the adapter"]
    problems = [f"adapter status {packs[0].get('status')}: {packs[0].get('reason')}"] \
        if packs[0].get("status") != "ACTIVE" else []
    problems += [f"load error: {e.get('error')}" for e in report.get("load_errors", [])]
    actions = [a for a in report.get("actions", []) if a.get("adapter_id") == aid]
    problems += [f"{a.get('rule_type')} {a.get('target')}: {a.get('status')}" for a in actions
                 if a.get("status") != "APPLIED"]
    applied = [a.get("rule_type") for a in actions if a.get("status") == "APPLIED"]
    for kind in {r["type"] for r in info.get("rules", [])}:
        wanted = sum(1 for r in info["rules"] if r["type"] == kind)
        if applied.count(kind) < wanted:
            problems.append(f"{wanted} {kind} rule(s) declared, {applied.count(kind)} applied")
    for action in actions:
        if action.get("rule_type") == "code_transformer" \
                and not str(action.get("target", "")).startswith(("net/minecraft/", "com/mojang/")):
            problems.append(f"code transformer on {action.get('target')}: only Minecraft classes are checked")
    registered = {m.get("config") for m in report.get("mixins", []) if m.get("adapter_id") == aid}
    problems += [f"mixin config {m} was not registered" for m in info.get("mixins", []) if m not in registered]
    return problems


def _fallbacks(report: dict) -> set[tuple]:
    return {(f.get("layer"), f.get("method_key")) for f in report.get("fallbacks", [])
            if f.get("layer") in ("PRE_MIXIN", "REACTIVE")}


def parity_gate(truth: Path, actual: Path, info: dict) -> dict:
    expected = load_trace(truth / "truth-a" / "trace.json")
    got = load_trace(actual / "with" / "trace.json")
    if not completed(expected):
        return gate_result("parity", INVALID, "no truth to compare with")
    if not completed(got):
        error = (got or {}).get("error") or _log_tail(actual / "with" / "server.log")
        return gate_result("parity", REJECT, f"with the adapter the script does not finish: {error}"[:2000])
    found = differences(expected, got)
    if found:
        return gate_result("parity", REJECT, "differs from the own loader: " + "; ".join(found[:5]))
    problems = _report_problems(_read(actual / "with" / "compat-report.json"), info)
    added = _fallbacks(_read(actual / "with" / "adapt-report.json")) \
        - _fallbacks(_read(actual / "without" / "adapt-report.json"))
    problems += [f"new kernel fallback with the adapter: {layer} {key}" for layer, key in sorted(added)]
    if problems:
        return gate_result("parity", REJECT, "; ".join(problems[:5]))
    return gate_result("parity", PASS, "same observations as the own loader; every declared piece applied")


def needed_gate(truth: Path, actual: Path, info: dict) -> dict:
    """The script fails without the adapter, and without each of its parts (D11)."""
    expected = load_trace(truth / "truth-a" / "trace.json")
    if not completed(expected):
        return gate_result("needed", INVALID, "no truth to compare with")
    unneeded, evidence = [], ""
    for label in [None, *info.get("variants", [])]:
        got = load_trace(actual / (f"without-{label}" if label else "without") / "trace.json")
        found = differences(expected, got) if completed(got) else ["the script does not finish"]
        if not found:
            unneeded.append(_part_name(label, info))
        elif label is None:
            evidence = found[0]
    if unneeded:
        return gate_result("needed", REJECT, "the script passes without " + ", ".join(unneeded))
    parts = len(info.get("variants", []))
    return gate_result("needed", PASS, f"fails without the adapter{f' and each of its {parts} parts' if parts else ''}: "
                       + evidence)


def _part_name(label: str | None, info: dict) -> str:
    if label is None:
        return "the adapter"
    if label == "code":
        return "its code"
    rule = info["rules"][int(label.removeprefix("rule"))]
    return f"rules[{label.removeprefix('rule')}] ({rule.get('type')} {rule.get('method') or rule.get('mixin') or ''})"


def mismatch_gate(actual: Path, info: dict) -> dict:
    aid = info["adapterId"]
    problems = []
    for target in info["targets"]:
        run = actual / f"mismatch-{target['mod_id']}"
        report = _read(run / "compat-report.json")
        packs = [p for p in report.get("packs", []) if p.get("id") == aid]
        log = (run / "server.log").read_text(encoding="utf-8", errors="replace") \
            if (run / "server.log").is_file() else ""
        if not packs or packs[0].get("status") != "SKIPPED_VERSION_MISMATCH":
            problems.append(f"{target['mod_id']}: status {packs[0].get('status') if packs else 'missing'}")
        if f"SKIP adapter={aid} reason=VERSION_MISMATCH" not in log:
            problems.append(f"{target['mod_id']}: no log line says why the adapter stayed off")
        if report.get("mixins") or [a for a in report.get("actions", []) if a.get("adapter_id") == aid]:
            problems.append(f"{target['mod_id']}: parts of the adapter ran anyway")
    if problems:
        return gate_result("mismatch", REJECT, "; ".join(problems))
    return gate_result("mismatch", PASS, "with another target version the adapter stays off and says so")


def generated_gate(actual: Path) -> dict:
    report = _read(actual / "generated.json")
    if not report:
        return gate_result("generated-code", REJECT, "the game did not reach the class dump: "
                           + _log_tail(actual / "dump-with" / "server.log", 10))
    if report["violations"]:
        preview = [f"{v['class']} -> {v['reference']} ({v['rule']})" for v in report["violations"][:5]]
        return gate_result("generated-code", REJECT, "the adapter generates forbidden references: "
                           + "; ".join(preview))
    return gate_result("generated-code", PASS,
                       f"{report['changedClasses']} changed class(es), no new forbidden reference")


def error_gate(truth: Path, actual: Path) -> dict:
    from judge_lib.gates.error_diff import compare_log_pairs

    base_dir = Path(_read(truth / "truth-a" / "result.json").get("runDir", str(truth)))
    actual_dir = Path(_read(actual / "with" / "result.json").get("runDir", str(actual)))
    report = compare_log_pairs([("script", truth / "truth-a" / "server.log", actual / "with" / "server.log",
                                 base_dir, actual_dir)])
    return gate_result("error-diff", report["status"], report["summary"][:2000])


def _failing(scenarios: list[str], forge: Path, side: Path, work: Path) -> set[str]:
    """Scenarios where side differs from real Forge, by the verifier's own comparator and rules."""
    from judge_lib.gates.random_input import _compare

    if work.exists():
        shutil.rmtree(work)
    (work / "forge").mkdir(parents=True)
    (work / "actual").mkdir(parents=True)
    for name in scenarios:
        shutil.copyfile(forge / f"{name}.jsonl", work / "forge" / f"{name}.jsonl")
        if (side / f"{name}.jsonl").is_file():
            shutil.copyfile(side / f"{name}.jsonl", work / "actual" / f"{name}.jsonl")
    passed = {v["scenario"] for v in _compare(scenarios, work / "forge", work / "actual", work)
              if v.get("outcome") == "PASS"}
    return set(scenarios) - passed


def existing_gate(truth: Path, actual: Path, work: Path) -> dict:
    from compat_lib.runtime import server_scenarios
    from judge_lib.gates.fixed_scenario import _forge_fixed_problem

    forge = truth / "fixed-forge"
    scenarios = [s for s in server_scenarios() if _forge_fixed_problem(forge / f"{s}.jsonl") is None]
    if len(scenarios) < len(server_scenarios()):
        return gate_result("existing", INVALID, "real Forge did not complete every verifier scenario")
    failing = _failing(scenarios, forge, actual / "fixed-with", work / "with")
    if failing:
        baseline = _failing(scenarios, forge, actual / "fixed-without", work / "without")
        if (actual / "fixed-notarget").is_dir():
            baseline = _failing(scenarios, forge, actual / "fixed-notarget", work / "notarget")
        new = sorted(failing - baseline)
        if new:
            return gate_result("existing", REJECT, "verifier scenarios that only fail with the adapter: "
                               + ", ".join(new))
        return gate_result("existing", PASS, f"{len(failing)} of {len(scenarios)} verifier scenarios differ from "
                           f"real Forge, all also without the adapter: {', '.join(sorted(failing))}")
    return gate_result("existing", PASS, f"{len(scenarios)} verifier scenarios match real Forge with the adapter")


def render(verdict: dict) -> str:
    lines = [f"## Compat verdict: {verdict['result']}", "",
             f"Adapter `{verdict.get('name')}`, seed {verdict.get('seed')}, head {str(verdict.get('head'))[:12]}.",
             "", "| gate | status | summary |", "|---|---|---|"]
    for gate in verdict["gates"]:
        first = (gate["summary"].splitlines() or [""])[0].replace("|", "\\|")
        lines.append(f"| {gate['gate']} | {gate['status']} | {first[:300]} |")
    return "\n".join(lines) + "\n"


def judge(check_dir: Path, truth: Path | None, actual: Path | None, out: Path) -> dict:
    out.mkdir(parents=True, exist_ok=True)
    checked = read_json(check_dir / "check.json")
    gates = list(checked["gates"])
    if checked["passed"] and truth is not None and actual is not None:
        from compat_lib.build import prepare_static

        prepare_static()
        info = read_json(check_dir / "bundle" / "bundle.json")
        work = out / "existing"
        work.mkdir(parents=True, exist_ok=True)
        gates += [truth_gate(truth), sensitivity_gate(truth), parity_gate(truth, actual, info),
                  needed_gate(truth, actual, info), mismatch_gate(actual, info), generated_gate(actual),
                  error_gate(truth, actual), existing_gate(truth, actual, work)]
    result = overall(gates, list(GATE_ORDER))
    first = next((g["gate"] for name in GATE_ORDER for g in gates if g["gate"] == name and g["status"] == REJECT),
                 None)
    verdict = {"result": result, "firstReject": first, "name": checked.get("name"), "seed": checked["seed"],
               "base": checked["base"], "head": checked["head"], "gates": gates}
    write_json(out / "verdict.json", verdict)
    (out / "summary.md").write_text(render(verdict), encoding="utf-8", newline="\n")
    print(render(verdict), flush=True)
    return verdict
