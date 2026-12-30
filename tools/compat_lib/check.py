"""Static gates: scope, format, target, build, forbidden. No submission code is executed here.

Writes check.json and, when every gate passes, a bundle that the game machines use.
"""

from __future__ import annotations

import json
import re
import secrets
import shutil
import zipfile
from pathlib import Path

from compat_lib.common import GateFailure, PASS, REJECT, gate_result, read_json, write_json
from compat_lib.spec import DESCRIPTOR, adapter_id, check_format, exact_pins, internal_name, rule_classes
from compat_lib.staging import check_scope, diff_entries, export_adapter
from judge_lib.common import git

STATIC_GATES = ("scope", "format", "target", "build", "forbidden")
DESCRIPTOR_ENTRY = DESCRIPTOR.removeprefix("src/main/resources/")


def check(repo: Path, base: str, head: str, out: Path, *, allow_fixtures: bool) -> dict:
    if out.exists():
        shutil.rmtree(out)
    out.mkdir(parents=True)
    gates: list[dict] = []
    doc = {"format": 1, "name": None, "base": base, "head": head, "seed": secrets.randbits(48), "gates": gates}
    try:
        _run_gates(repo, base, head, out, doc, gates, allow_fixtures)
    except GateFailure as failure:
        gates.append(gate_result(failure.gate, REJECT, "; ".join(failure.errors)[:3000], errors=failure.errors))
    doc["passed"] = [g["gate"] for g in gates if g["status"] == PASS] == list(STATIC_GATES)
    write_json(out / "check.json", doc)
    for gate in gates:
        print(f"[compat-check] {gate['gate']:10s} {gate['status']:7s} {gate['summary'][:500]}", flush=True)
    return doc


def _run_gates(repo, base, head, out, doc, gates, allow_fixtures) -> None:
    from compat_lib.build import compile_adapter, prepare_static
    from compat_lib.scan import (check_rename_rules_against_security, ensure_security_lists,
                                 scan_adapter, scan_checkpoints)
    from compat_lib.targets import resolve

    errors, name = check_scope(diff_entries(repo, base, head))
    if errors:
        raise GateFailure("scope", errors)
    merge_base = git("merge-base", "HEAD", head, cwd=repo).stdout.strip()
    if git("diff", "--quiet", merge_base, "HEAD", "--", f"compat/{name}", cwd=repo, check=False).returncode != 0:
        raise GateFailure("scope", [f"compat/{name} changed on the target branch since this branch started; rebase"])
    merged = [p.split("/")[-1] for p in git("ls-tree", "--name-only", base, "compat/", cwd=repo).stdout.split()]
    if name in merged:
        raise GateFailure("scope", [f"compat/{name} is already merged; changing it (or dropping a version it covers) "
                                    "is for a human, a new mod version gets a new directory"])
    taken = [other for other in merged if adapter_id(other) == adapter_id(name)]
    if taken:
        raise GateFailure("scope", [f"adapter id {adapter_id(name)} is already used by compat/{taken[0]}"])
    doc["name"] = name
    adir = out / "submission" / name
    files = export_adapter(repo, head, name, adir)
    gates.append(gate_result("scope", PASS, f"only compat/{name}/ changes ({len(files)} file(s))"))

    errors, docs = check_format(adir, name)
    if not errors:
        errors = overlaps(docs["spec"], _merged_descriptors(repo, base, merged))
    if errors:
        raise GateFailure("format", errors)
    descriptor, spec = docs["descriptor"], docs["spec"]
    gates.append(gate_result("format", PASS, "spec, descriptor, sources and script are well-formed"))
    doc["adapterId"] = adapter_id(name)

    prepare_static()
    sec_lists_path = ensure_security_lists()
    rename_errors = check_rename_rules_against_security(descriptor, read_json(sec_lists_path))
    if rename_errors:
        gates.pop()
        raise GateFailure("format", rename_errors)
    resolved = resolve(spec, out / "bundle" / "mods", allow_fixtures=allow_fixtures)
    foreign = [f"{where}: {cls} is not a class of the target mods" for where, cls in rule_classes(descriptor)
               if cls not in resolved["classes"]]
    if foreign:
        gates.pop()  # the format result was premature: rules reach outside the targets
        raise GateFailure("format", foreign)
    gates.append(gate_result("target", PASS, "files match their sources, mods and versions; targets are public"))

    mixin_configs = list(descriptor.get("mixins", []))
    jar = out / "bundle" / "adapter.jar"
    ok, log = compile_adapter(adir, out / "compile", jar, mixin_configs)
    (out / "compile.log").write_text(log, encoding="utf-8")
    if not ok:
        raise GateFailure("build", ["the adapter does not compile:\n" + log[-2000:]])
    with zipfile.ZipFile(jar) as built:
        adapter_classes = sorted(n[:-6] for n in built.namelist() if n.endswith(".class"))
        shadowed = sorted(c for c in adapter_classes if c in resolved["classes"])
    if shadowed:
        raise GateFailure("build", [f"adapter class {shadowed[0]} has the name of a target mod class"])
    gates.append(gate_result("build", PASS, "compiled with the trusted recipe"))

    violations = scan_adapter(jar, target_classes={internal_name(c) for c in resolved["classes"]},
                              mod_ids={t["mod_id"] for t in resolved["targets"]},
                              mixin_configs=mixin_configs, work=out / "scan",
                              security_lists_path=sec_lists_path)
    if violations:
        preview = [f"{v['class']}#{v['method']} -> {v['reference']} ({v['rule']})" for v in violations[:8]]
        raise GateFailure("forbidden", preview)
    gates.append(gate_result("forbidden", PASS, "no forbidden calls, strings, targets or test detection"))

    configs = {m: json.loads((adir / "src/main/resources" / m).read_text(encoding="utf-8")) for m in mixin_configs}
    variants = part_variants(descriptor, configs)
    if len(variants) > MAX_PARTS:
        raise GateFailure("format", [f"more than {MAX_PARTS} rules and mixins; split the adapter or generalise (D30)"])
    for label, (_, replaced) in variants.items():
        variant_jar(jar, out / "bundle" / "variants" / f"{label}.jar", replaced)

    shutil.copyfile(sec_lists_path, out / "bundle" / "security-lists.json")
    checkpoints = scan_checkpoints(resolved["loader"], resolved["targets"], out / "bundle" / "mods",
                                   out / "bundle" / "checkpoints.json")
    write_json(out / "bundle" / "bundle.json", {
        "name": name, "adapterId": doc["adapterId"], "loader": resolved["loader"],
        "targets": resolved["targets"], "deps": resolved["deps"], "allowFixtures": allow_fixtures,
        "rules": descriptor.get("rules", []), "mixins": mixin_configs,
        "entrypoints": descriptor.get("entrypoints", []),
        "adapterClasses": adapter_classes,
        "targetClasses": sorted(resolved["classes"]),
        "checkpointCount": len(checkpoints.get("checkpoints", [])),
        "scripts": list(docs["scripts"].keys()),
        "variants": {label: about for label, (about, _) in variants.items()},
    })
    write_json(out / "bundle" / "spec.json", spec)
    write_json(out / "bundle" / "script.json", docs["script"])
    write_json(out / "bundle" / "scripts.json", docs["scripts"])


def _merged_descriptors(repo: Path, base: str, merged: list[str]) -> dict[str, dict]:
    found = {}
    for other in merged:
        shown = git("show", f"{base}:compat/{other}/{DESCRIPTOR}", cwd=repo, check=False)
        if shown.returncode == 0:
            found[other] = json.loads(shown.stdout)
    return found


def overlaps(spec: dict, merged: dict[str, dict]) -> list[str]:
    """Two adapters for one mod version would both be active, and nothing ever ran them together."""
    errors = []
    for target in spec["targets"]:
        pins = exact_pins(target["loader"], target["version"])
        for other, descriptor in merged.items():
            for existing in descriptor.get("targets", []):
                version_range = str(existing.get("version_range", "*"))
                exact = re.fullmatch(r"=?[^<>^~*|,\s\[\]()]+|\[[^,\[\]()]+\]", version_range)
                if existing.get("mod_id") == target["mod_id"] and (version_range in pins or not exact):
                    errors.append(f"compat/{other} already adapts {target['mod_id']} {version_range}; "
                                  "a human has to merge the two")
    return errors


MAX_PARTS = 8  # each part costs one game run in the needed gate
MIXIN_KEYS = ("mixins", "client", "server")


def part_variants(descriptor: dict, configs: dict[str, dict]) -> dict[str, tuple[str, dict]]:
    """The adapter with one part removed: each data rule, each conditional mixin and the entry points.

    The script must fail against every variant, so nothing rides along that the script does not need (D11).
    A mixin into client-only code can never be needed here, so it cannot slip through unjudged.
    Returns {label: (description, {jar entry: replacement JSON})}.
    """
    rules = descriptor.get("rules", [])
    mixins = [(name, key, entry) for name, config in configs.items() for key in MIXIN_KEYS
              for entry in config.get(key, [])]
    entrypoints = descriptor.get("entrypoints", [])
    if len(rules) + len(mixins) + bool(entrypoints) < 2:
        return {}  # removing the only part is the same as removing the adapter
    variants: dict[str, tuple[str, dict]] = {}
    for i, rule in enumerate(rules):
        about = rule.get("method") or rule.get("mixin") or rule.get("target_class") or ""
        variants[f"rule{i}"] = (f"rules[{i}] ({rule.get('type')} {about})",
                                {DESCRIPTOR_ENTRY: {**descriptor, "rules": rules[:i] + rules[i + 1:]}})
    for j, (name, key, entry) in enumerate(mixins):
        config = {**configs[name], key: [other for other in configs[name][key] if other != entry]}
        variants[f"mixin{j}"] = (f"the mixin {entry} of {name}", {name: config})
    if entrypoints:
        variants["entrypoints"] = ("its entry points", {DESCRIPTOR_ENTRY: {**descriptor, "entrypoints": []}})
    return variants


def variant_jar(source: Path, dest: Path, replaced: dict[str, dict]) -> None:
    dest.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(source) as zin, zipfile.ZipFile(dest, "w", zipfile.ZIP_DEFLATED) as zout:
        for info in zin.infolist():
            data = zin.read(info)
            if info.filename in replaced:
                data = json.dumps(replaced[info.filename], indent=2).encode("utf-8")
            zout.writestr(info, data)
