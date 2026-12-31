"""Runtime gates and the final verdict. Runs on a machine that executed no submission code."""

from __future__ import annotations

import shutil
from pathlib import Path

from compat_lib.common import GATE_ORDER, INVALID, PASS, REJECT, gate_result, overall, read_json, write_json
from compat_lib.traces import completed, differences, find_volatile_paths, load_trace


def _read(path: Path) -> dict:
    return read_json(path) if path.is_file() else {}


def _log_tail(path: Path, lines: int = 25) -> str:
    if not path.is_file():
        return "(no log)"
    return "\n".join(path.read_text(encoding="utf-8", errors="replace").splitlines()[-lines:])


def truth_gate(truth: Path) -> tuple[dict, list[str]]:
    a, b = load_trace(truth / "truth-a" / "trace.json"), load_trace(truth / "truth-b" / "trace.json")
    for tag, trace in (("truth-a", a), ("truth-b", b)):
        if not completed(trace):
            error = (trace or {}).get("error") or _log_tail(truth / tag / "server.log")
            return gate_result("truth", REJECT, f"the script does not run on the mods' own loader: {error}"[:2000]), []
    masked, fatal = find_volatile_paths(a, b)
    if fatal:
        return gate_result("truth", REJECT, "the script observes something non-deterministic: "
                           + "; ".join(fatal[:3]), fatal=fatal[:10]), []
    scripts_count = len(a.get("scripts", {})) or 1
    mask_note = f"; auto-masked {len(masked)} volatile field(s)" if masked else ""
    return (gate_result("truth", PASS,
                        f"runs {scripts_count} script(s) twice on the own loader{mask_note}",
                        maskedPaths=masked),
            masked)


def sensitivity_gate(truth: Path, masked_paths: list[str]) -> dict:
    a = load_trace(truth / "truth-a" / "trace.json")
    without = load_trace(truth / "truth-notarget" / "trace.json")
    if not completed(a):
        return gate_result("sensitivity", INVALID, "no truth to compare with")
    if not completed(without):
        return gate_result("sensitivity", INVALID, "the run without the target mods did not complete: "
                           + _log_tail(truth / "truth-notarget" / "server.log", 5))
    changed = differences(a, without, masked_paths=masked_paths, include_mod_injections=False)
    if not changed:
        return gate_result("sensitivity", REJECT, "removing the target mods changes nothing the judge observes")
    return gate_result("sensitivity", PASS, f"the script triggers observable mod behavior: {changed[0]}")


def checkpoints_gate(truth: Path, bundle: Path) -> dict:
    """Every target-mod mixin on a Forge-modified or Forge-removed-call method must run on truth (D33)."""
    cp_doc = _read(bundle / "checkpoints.json")
    checkpoints = cp_doc.get("checkpoints", [])
    if not checkpoints:
        return gate_result("checkpoints", PASS, "0 static mixin checkpoints for target mod(s)")
    probe = _read(truth / "truth-a" / "compat-probe.json")
    trace = load_trace(truth / "truth-a" / "trace.json") or {}
    hits: dict[str, int] = {k: int(v) for k, v in (probe.get("scriptHits") or {}).items()}
    for script_data in (trace.get("scripts") or {}).values():
        for key, rec in (script_data.get("modInjections") or {}).items():
            hits[key] = max(hits.get(key, 0), int(rec.get("hits", 0)))
    missed = []
    covered = []
    for cp in checkpoints:
        cid = cp["id"]
        count = hits.get(cid, 0)
        label = f"{cp['mixin_class']}#{cp['handler_name']} -> {cp['target_class_moj']}#{cp['target_method_moj']} ({cp['reason']})"
        if count > 0:
            covered.append({"id": cid, "hits": count, "label": label})
        else:
            missed.append({"id": cid, "label": label})
    if missed:
        preview = "; ".join(m["label"] for m in missed[:4])
        return gate_result("checkpoints", REJECT,
                           f"missed {len(missed)}/{len(checkpoints)} checkpoint(s) on the own loader: {preview}",
                           missed=missed, covered=covered)
    return gate_result("checkpoints", PASS,
                       f"covered all {len(checkpoints)}/{len(checkpoints)} checkpoint(s) on the own loader",
                       covered=covered)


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


def parity_gate(truth: Path, actual: Path, info: dict, masked_paths: list[str]) -> dict:
    expected = load_trace(truth / "truth-a" / "trace.json")
    got = load_trace(actual / "with" / "trace.json")
    if not completed(expected):
        return gate_result("parity", INVALID, "no truth to compare with")
    if not completed(got):
        error = (got or {}).get("error") or _log_tail(actual / "with" / "server.log")
        return gate_result("parity", REJECT, f"with the adapter the script does not finish: {error}"[:2000])
    found = differences(expected, got, masked_paths=masked_paths, include_mod_injections=True)
    if found:
        return gate_result("parity", REJECT, "differs from the own loader: " + "; ".join(found[:5]))
    problems = _report_problems(_read(actual / "with" / "compat-report.json"), info)
    added = _fallbacks(_read(actual / "with" / "adapt-report.json")) \
        - _fallbacks(_read(actual / "without" / "adapt-report.json"))
    problems += [f"new kernel fallback with the adapter: {layer} {key}" for layer, key in sorted(added)]
    if problems:
        return gate_result("parity", REJECT, "; ".join(problems[:5]))
    return gate_result("parity", PASS, "same machine-recorded observations as the own loader; every piece applied")


def needed_gate(truth: Path, actual: Path, info: dict, masked_paths: list[str]) -> dict:
    """The script fails without the adapter, and without each of its parts (D11)."""
    expected = load_trace(truth / "truth-a" / "trace.json")
    if not completed(expected):
        return gate_result("needed", INVALID, "no truth to compare with")
    unneeded, evidence = [], ""
    variants = info.get("variants", {})
    for label in [None, *variants]:
        got = load_trace(actual / (f"without-{label}" if label else "without") / "trace.json")
        found = differences(expected, got, masked_paths=masked_paths, include_mod_injections=True) \
            if completed(got) else ["the script does not finish"]
        if not found:
            unneeded.append(variants[label] if label else "the adapter")
        elif label is None:
            evidence = found[0]
    if unneeded:
        return gate_result("needed", REJECT, "the script passes without " + ", ".join(unneeded))
    parts = len(variants)
    return gate_result("needed", PASS, f"fails without the adapter{f' and each of its {parts} parts' if parts else ''}: "
                       + evidence)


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


def _render_adapter_note(info: dict, cost: dict) -> str:
    lines = [
        f"# Adapter Note: `{info.get('name')}`",
        "",
        f"- Adapter id: `{info.get('adapterId')}`",
        f"- Loader: `{info.get('loader')}`",
        "- Targets: " + ", ".join(f"`{t['mod_id']}@{t['version']}`" for t in info.get("targets", [])),
        "",
        "## Disabled Forge changes",
        "",
    ]
    disabled = [c for c in cost.get("changes", []) if c.get("status") == "DISABLED"]
    if disabled:
        lines += ["| change | question | method | Forge hooks | reason |", "|---|---|---|---|---|"]
        for c in disabled:
            hooks = ", ".join(f"`{h}`" for h in c.get("forgeHooks", [])) or "-"
            lines.append(f"| `{c['changeId']}` | {c.get('questionId') or '-'} | `{c['mojMethod']}` | {hooks} | `{c['reason']}` |")
    else:
        lines.append("None. Every Forge change on touched Minecraft methods is preserved.")
    preserved = [c for c in cost.get("changes", []) if c.get("status") != "DISABLED"]
    lines += ["", "## Preserved Forge changes", ""]
    if preserved:
        lines += ["| change | question | method | Forge hooks | reason |", "|---|---|---|---|---|"]
        for c in preserved:
            hooks = ", ".join(f"`{h}`" for h in c.get("forgeHooks", [])) or "-"
            lines.append(f"| `{c['changeId']}` | {c.get('questionId') or '-'} | `{c['mojMethod']}` | {hooks} | `{c['reason']}` |")
    else:
        lines.append("None.")
    return "\n".join(lines) + "\n"


def forge_cost_gate(actual: Path, bundle: Path, info: dict, out: Path) -> tuple[dict, dict]:
    """Evaluates every Forge atomic change on touched methods and enforces documentation (D33)."""
    cost = _read(actual / "forge-cost.json")
    if not cost:
        return gate_result("forge-cost", REJECT, "no forge-cost analysis was produced"), {}
    (out / "adapter-note.md").write_text(_render_adapter_note(info, cost), encoding="utf-8", newline="\n")
    measured = sorted(set(cost.get("disabledChanges", [])))
    preserved = sorted(set(cost.get("preservedChanges", [])))
    declared = sorted(set(info.get("declaredDisabledForgeChanges", [])))
    problems: list[str] = []
    undocumented = sorted(set(measured) - set(declared))
    overdeclared = sorted(set(declared) - set(measured))
    if undocumented:
        problems.append("compat-spec.json disabled_forge_changes is missing: " + ", ".join(undocumented))
    if overdeclared:
        problems.append("compat-spec.json disabled_forge_changes lists non-disabled change(s): " + ", ".join(overdeclared))
    if measured:
        readme_path = bundle / "readme.md"
        readme_text = readme_path.read_text(encoding="utf-8", errors="replace") if readme_path.is_file() else ""
        missing_in_readme = [cid for cid in measured if cid not in readme_text]
        if missing_in_readme:
            problems.append("README.md must list every disabled Forge change: " + ", ".join(missing_in_readme))
    if problems:
        return gate_result("forge-cost", REJECT, "; ".join(problems),
                           disabledChanges=measured, preservedChanges=preserved,
                           changes=cost.get("changes", []), touchedMethods=cost.get("touchedMethods", [])), cost
    if measured:
        summary = f"{len(measured)} disabled Forge change(s): {', '.join(measured)} ({len(preserved)} preserved)"
    else:
        summary = f"0 disabled Forge changes ({len(preserved)} preserved)"
    return gate_result("forge-cost", PASS, summary,
                       disabledChanges=measured, preservedChanges=preserved,
                       changes=cost.get("changes", []), touchedMethods=cost.get("touchedMethods", [])), cost


def supersede_gate(truth: Path, actual: Path, info: dict, cost: dict) -> dict:
    """When replacing a merged adapter, all old scripts must run and disabled Forge changes must strictly shrink (D33)."""
    if not info.get("supersedes"):
        return gate_result("supersede", PASS, "new adapter (does not replace a merged adapter)")
    old_scripts = list(info.get("oldScripts", []))
    truth_scripts = set(((load_trace(truth / "truth-a" / "trace.json") or {}).get("scripts") or {}).keys())
    actual_scripts = set(((load_trace(actual / "with" / "trace.json") or {}).get("scripts") or {}).keys())
    missing_scripts = [s for s in old_scripts if s not in truth_scripts or s not in actual_scripts]
    if missing_scripts:
        return gate_result("supersede", REJECT,
                           "did not run all scripts of the merged adapter: " + ", ".join(missing_scripts))
    old_cost = _read(actual / "old-forge-cost.json")
    if not old_cost or not cost:
        return gate_result("supersede", INVALID, "missing forge-cost comparison for the merged base adapter")
    old_disabled = set(old_cost.get("disabledChanges", []))
    new_disabled = set(cost.get("disabledChanges", []))
    added = sorted(new_disabled - old_disabled)
    if added:
        return gate_result("supersede", REJECT,
                           "introduces disabled Forge change(s) not present in the merged adapter: " + ", ".join(added),
                           oldDisabledChanges=sorted(old_disabled), newDisabledChanges=sorted(new_disabled))
    if not (new_disabled < old_disabled):
        return gate_result("supersede", REJECT,
                           f"disabled Forge changes ({len(new_disabled)}) are not a strict subset of the merged "
                           f"adapter's disabled changes ({len(old_disabled)})",
                           oldDisabledChanges=sorted(old_disabled), newDisabledChanges=sorted(new_disabled))
    restored = sorted(old_disabled - new_disabled)
    return gate_result("supersede", PASS,
                       f"disabled Forge changes strictly reduced ({len(old_disabled)} -> {len(new_disabled)}); "
                       f"restored: {', '.join(restored)}",
                       oldDisabledChanges=sorted(old_disabled), newDisabledChanges=sorted(new_disabled),
                       restoredChanges=restored)


def render(verdict: dict) -> str:
    lines = [f"## Compat verdict: {verdict['result']}", "",
             f"Adapter `{verdict.get('name')}`, seed {verdict.get('seed')}, head {str(verdict.get('head'))[:12]}.",
             "", "| gate | status | summary |", "|---|---|---|"]
    for gate in verdict["gates"]:
        first = (gate["summary"].splitlines() or [""])[0].replace("|", "\\|")
        lines.append(f"| {gate['gate']} | {gate['status']} | {first[:300]} |")
    fc = verdict.get("forgeCost") or {}
    if fc.get("changes"):
        lines += ["", "### Forge cost", "", "| change | status | method | reason |", "|---|---|---|---|"]
        for c in fc["changes"]:
            lines.append(f"| `{c['changeId']}` | {c['status']} | `{c['mojMethod']}` | `{c['reason']}` |")
    return "\n".join(lines) + "\n"


def judge(check_dir: Path, truth: Path | None, actual: Path | None, out: Path) -> dict:
    out.mkdir(parents=True, exist_ok=True)
    checked = read_json(check_dir / "check.json")
    gates = list(checked["gates"])
    forge_cost: dict = {}
    if checked["passed"] and truth is not None and actual is not None:
        from compat_lib.build import prepare_static

        prepare_static()
        bundle = check_dir / "bundle"
        info = read_json(bundle / "bundle.json")
        work = out / "existing"
        work.mkdir(parents=True, exist_ok=True)
        t_gate, masked_paths = truth_gate(truth)
        fc_gate, forge_cost = forge_cost_gate(actual, bundle, info, out)
        gates += [
            t_gate,
            sensitivity_gate(truth, masked_paths),
            checkpoints_gate(truth, bundle),
            parity_gate(truth, actual, info, masked_paths),
            needed_gate(truth, actual, info, masked_paths),
            mismatch_gate(actual, info),
            generated_gate(actual),
            error_gate(truth, actual),
            existing_gate(truth, actual, work),
            fc_gate,
            supersede_gate(truth, actual, info, forge_cost),
        ]
    result = overall(gates, list(GATE_ORDER))
    first = next((g["gate"] for name in GATE_ORDER for g in gates if g["gate"] == name and g["status"] == REJECT),
                 None)
    verdict = {"result": result, "firstReject": first, "name": checked.get("name"), "seed": checked["seed"],
               "base": checked["base"], "head": checked["head"], "gates": gates}
    if forge_cost:
        verdict["forgeCost"] = {
            "disabledChanges": forge_cost.get("disabledChanges", []),
            "preservedChanges": forge_cost.get("preservedChanges", []),
            "touchedMethods": forge_cost.get("touchedMethods", []),
            "changes": forge_cost.get("changes", []),
        }
    write_json(out / "verdict.json", verdict)
    (out / "summary.md").write_text(render(verdict), encoding="utf-8", newline="\n")
    print(render(verdict), flush=True)
    return verdict
