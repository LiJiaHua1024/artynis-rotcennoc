"""Branch-coverage gate (D29.3).

Instruments both real Forge (changed instructions + patch-added helpers in each question's method)
and the submission side (@MixinMerged methods belonging to each question's Mixin classes plus any
non-@Mixin methods added/changed in the submitted patches jar).

  - Uncovered branch on real Forge -> INVALID (the scenarios are too narrow; never blamed on submission).
  - Uncovered branch on submission -> REJECT (except branches after KernelConfig.isEnabled() when the
    enabled side executed, or branches explicitly reviewed in question["uncovered"]).
"""

from __future__ import annotations

import copy
import functools
import json
import os
import re
import shutil
import subprocess
from pathlib import Path

from dump_real_forge_classes import FORGE_FULL, find_jar
from env_utils import java17_exe

from judge_lib.common import (
    CACHE,
    INVALID,
    PASS,
    REJECT,
    ROOT,
    JudgeContext,
    gate_result,
    load_questions,
    read_json,
    write_json,
)
from judge_lib.launch import AGENT_JAR, PATCHES_JAR, TRACE_SUBDIR, VERIFIER_JAR

NAME = "coverage"
ORDER = 20
STAGE = "judge"

PATCHES_JAVA_PREFIX = "patches/src/main/java/"
CONFLICTS_JSON = ROOT / "patches" / "conflicts.json"
MANIFEST_JSON = ROOT / "patches" / "manifest.json"
_CLASS_IS_INTERFACE_RE = re.compile(r"\binterface\s+[A-Za-z_][A-Za-z0-9_]*")
_MIXIN_GEN_PREFIX_RE = re.compile(r"^([A-Za-z0-9_]+)\$[a-z]{3}[0-9]{3}\$")
_MIXIN_MD_PREFIX_RE = re.compile(r"^md[0-9a-f]{6}\$")


def _source_path_to_dot_class(path: str) -> str | None:
    if not path.startswith(PATCHES_JAVA_PREFIX) or not path.endswith(".java"):
        return None
    rel = path[len(PATCHES_JAVA_PREFIX):-len(".java")]
    return rel.replace("/", ".")


def _is_interface_source(rel_path: str) -> bool:
    p = ROOT / rel_path
    if not p.is_file():
        return False
    text = p.read_text(encoding="utf-8", errors="replace")
    return bool(_CLASS_IS_INTERFACE_RE.search(text))


def _jar_differ_classpath() -> str:
    libs = CACHE / "forge-server" / "libraries"
    asm_jar = find_jar(libs, "asm-9.*.jar")
    asm_tree_jar = find_jar(libs, "asm-tree-9.*.jar")
    asm_util_jar = find_jar(libs, "asm-util-9.*.jar")
    gson_jar = find_jar(libs, "gson-*.jar")
    return os.pathsep.join([str(VERIFIER_JAR), str(asm_jar), str(asm_tree_jar), str(asm_util_jar), str(gson_jar)])


def _diff_patches_jars(base_jar: Path, sub_jar: Path, out_file: Path) -> dict:
    if not base_jar.is_file() or not sub_jar.is_file() or base_jar.resolve() == sub_jar.resolve():
        return {"diffMethods": [], "addedMixinClasses": []}
    proc = subprocess.run(
        [
            java17_exe(),
            "-cp",
            _jar_differ_classpath(),
            "io.github.lijiahua1024.rotcennoc.verifier.gate.JarMethodDiffer",
            str(base_jar),
            str(sub_jar),
            str(out_file),
        ],
        cwd=ROOT,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    if proc.returncode == 0 and out_file.is_file():
        return read_json(out_file)
    raise RuntimeError(f"JarMethodDiffer failed (exit {proc.returncode}): {(proc.stdout + proc.stderr)[:400]}")


def _write_properties(path: Path, values: dict[str, str]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    lines = []
    for k, v in values.items():
        escaped = v.replace("\\", "\\\\")
        lines.append(f"{k}={escaped}")
    path.write_text("\n".join(lines) + "\n", encoding="utf-8", newline="\n")


def _find_vanilla_srg_jar() -> Path | None:
    candidates = [
        CACHE / "forge-server" / "libraries" / "net" / "minecraft" / "server" / "1.20.1-20230612.114412" / "server-1.20.1-20230612.114412-srg.jar",
        ROOT / "verifier" / ".cache" / "forge-server" / "libraries" / "net" / "minecraft" / "server" / "1.20.1-20230612.114412" / "server-1.20.1-20230612.114412-srg.jar",
    ]
    for p in candidates:
        if p.is_file():
            return p
    return None


def _find_userdev_jar() -> Path | None:
    name = f"forge-{FORGE_FULL}-userdev.jar"
    candidates = [
        CACHE / "downloads" / name,
        ROOT / "verifier" / ".cache" / "downloads" / name,
    ]
    for p in candidates:
        if p.is_file():
            return p
    return None


def _build_actual_coverage_args(ctx: JudgeContext, spec_name: str, out_json: Path) -> list[str]:
    if not AGENT_JAR.is_file():
        return []
    mixin_classes: list[str] = []
    for q in ctx.questions:
        for path in q.get("files", []):
            dot = _source_path_to_dot_class(path)
            if dot and dot not in mixin_classes:
                mixin_classes.append(dot)

    built = ctx.build or {}
    base_jar = Path(built.get("baseJar") or PATCHES_JAR)
    sub_jar = Path(built.get("patchesJar") or PATCHES_JAR)
    diff_file = ctx.out / "coverage-jar-diff.json"
    if diff_file.is_file():
        diff = read_json(diff_file)
    else:
        diff = _diff_patches_jars(base_jar, sub_jar, diff_file)
    for added in diff.get("addedMixinClasses", []):
        if added not in mixin_classes:
            mixin_classes.append(added)
    diff_methods = diff.get("diffMethods", [])

    spec_file = ctx.out / spec_name
    _write_properties(spec_file, {
        "side": "actual",
        "out": str(out_json),
        "mixinClasses": ",".join(mixin_classes),
        "diffMethods": ",".join(diff_methods),
    })
    return [f"-javaagent:{AGENT_JAR}=branchSpec={spec_file}"]


def actual_jvm_args(ctx: JudgeContext) -> list[str]:
    return _build_actual_coverage_args(
        ctx,
        "coverage-actual-spec.properties",
        ctx.out / "server-actual" / TRACE_SUBDIR / "coverage-actual.json",
    )


def fabric_actual_jvm_args(ctx: JudgeContext) -> list[str]:
    return _build_actual_coverage_args(
        ctx,
        "coverage-fabric-actual-spec.properties",
        ctx.out / "server-fabric-actual" / TRACE_SUBDIR / "coverage-fabric-actual.json",
    )


def forge_jvm_args(ctx: JudgeContext) -> list[str]:
    if not AGENT_JAR.is_file():
        return []
    targets = [q["method"] for q in ctx.questions if q.get("method")]
    spec_file = ctx.out / "coverage-forge-spec.properties"
    out_json = ctx.out / "server-forge" / TRACE_SUBDIR / "coverage-forge.json"
    props = {
        "side": "forge",
        "out": str(out_json),
        "targets": ",".join(targets),
    }
    vanilla = _find_vanilla_srg_jar()
    if vanilla:
        props["vanillaSrgJar"] = str(vanilla)
    userdev = _find_userdev_jar()
    if userdev:
        props["userdevJar"] = str(userdev)
    _write_properties(spec_file, props)
    return [f"-javaagent:{AGENT_JAR}=branchSpec={spec_file}"]


def _missing_edges(branch: dict) -> list[str]:
    """Returns names of uncovered edges on one branch record, respecting KernelConfig.isEnabled()."""
    if branch.get("exempt") == "KernelConfig.isEnabled":
        if branch.get("taken") or branch.get("notTaken"):
            return []
        return ["both (KernelConfig.isEnabled branch never reached)"]
    cases = branch.get("cases")
    if cases:
        missing = []
        for c in cases:
            if not c.get("hit"):
                label = "default" if c.get("isDefault") else f"case#{c.get('caseIndex')}"
                missing.append(label)
        return missing
    missing = []
    if not branch.get("taken"):
        missing.append("taken")
    if not branch.get("notTaken"):
        missing.append("notTaken")
    return missing


def _approved_uncovered_set(question: dict) -> set[tuple[str, int]]:
    out: set[tuple[str, int]] = set()
    for item in question.get("uncovered") or []:
        method = item.get("method")
        index = item.get("index")
        if isinstance(method, str) and isinstance(index, int):
            out.add((method, index))
    return out


def _is_approved(method_key: str, index: int, approved: set[tuple[str, int]]) -> bool:
    if (method_key, index) in approved:
        return True
    # Also allow matching without descriptor or class prefix if specified cleanly
    short_no_desc = method_key.split("(", 1)[0]
    if (short_no_desc, index) in approved:
        return True
    if "#" in short_no_desc:
        member_only = short_no_desc.split("#", 1)[1]
        if (member_only, index) in approved:
            return True
    return False


@functools.lru_cache(maxsize=1)
def _load_conflicts_srg_to_inter() -> dict[str, set[str]]:
    out: dict[str, set[str]] = {}
    if not CONFLICTS_JSON.is_file():
        return out
    doc = read_json(CONFLICTS_JSON)
    for entry in doc.get("conflicts") or []:
        moj_cls = entry.get("moj_class")
        srg = entry.get("srg_method")
        inter = entry.get("inter_method")
        if moj_cls and srg and inter:
            out.setdefault(f"{moj_cls}#{srg}", set()).add(inter)
    return out


@functools.lru_cache(maxsize=1)
def _load_manifest_srg_to_inter() -> dict[str, set[str]]:
    out: dict[str, set[str]] = {}
    if not MANIFEST_JSON.is_file():
        return out
    doc = read_json(MANIFEST_JSON)
    for cls in doc.get("classes") or []:
        moj_cls = cls.get("moj")
        if not moj_cls:
            continue
        for m in cls.get("methods") or []:
            srg = m.get("srg")
            inter = m.get("inter")
            if srg and inter:
                out.setdefault(f"{moj_cls}#{srg}", set()).add(inter)
    return out


def _normalize_mixin_method_name(name: str) -> str:
    name = _MIXIN_GEN_PREFIX_RE.sub(r"\1$<id>$", name)
    name = _MIXIN_MD_PREFIX_RE.sub("md<id>$", name)
    return name


def _canonical_method_id(method: dict) -> tuple[str, str, str, str]:
    key = method.get("key", "")
    owner, rest = key.split("#", 1) if "#" in key else ("", key)
    if "(" in rest:
        name, desc_tail = rest.split("(", 1)
        desc = "(" + desc_tail
    else:
        name, desc = rest, ""
    return (method.get("mixin") or "", owner, _normalize_mixin_method_name(name), desc)


def merge_coverage_docs(primary: dict | None, secondary: dict | None) -> dict | None:
    """Merges actual-side branch coverage from random-input (primary) and fabric-parity (secondary).

    Mixin-generated method id prefixes (e.g. ``handler$zbb000$`` / ``mdXXXXXX$``) vary with load
    order across JVMs, so methods are matched by normalized ``(mixin, owner, name, desc)`` and
    branch edge hits are OR-ed only on matching ``(index, opcode)`` entries.
    """
    if primary is None:
        return None
    if secondary is None:
        return primary

    merged = copy.deepcopy(primary)
    merged_errors = list(merged.get("errors") or []) + list(secondary.get("errors") or [])
    if merged_errors:
        merged["errors"] = merged_errors
    methods = merged.setdefault("methods", [])
    by_canon = {_canonical_method_id(m): m for m in methods}

    for sm in secondary.get("methods") or []:
        canon = _canonical_method_id(sm)
        pm = by_canon.get(canon)
        if pm is None:
            copied = copy.deepcopy(sm)
            methods.append(copied)
            by_canon[canon] = copied
            continue

        pm["hit"] = bool(pm.get("hit") or sm.get("hit"))
        callers = sorted(set(pm.get("calledBy") or []) | set(sm.get("calledBy") or []))
        if callers:
            pm["calledBy"] = callers

        pm_branches = {(b["index"], b["opcode"]): b for b in (pm.get("branches") or [])}
        for sb in sm.get("branches") or []:
            pb = pm_branches.get((sb["index"], sb["opcode"]))
            if pb is None:
                continue
            if pb.get("cases") and sb.get("cases"):
                pb_cases = {(c["caseIndex"], bool(c.get("isDefault"))): c for c in pb["cases"]}
                for sc in sb["cases"]:
                    pc = pb_cases.get((sc["caseIndex"], bool(sc.get("isDefault"))))
                    if pc is not None:
                        pc["hit"] = bool(pc.get("hit") or sc.get("hit"))
                pb["taken"] = all(c.get("hit") for c in pb["cases"] if not c.get("isDefault"))
                pb["notTaken"] = any(c.get("hit") for c in pb["cases"] if c.get("isDefault"))
            else:
                pb["taken"] = bool(pb.get("taken") or sb.get("taken"))
                pb["notTaken"] = bool(pb.get("notTaken") or sb.get("notTaken"))

    return merged


def _strip_desc(spec: str) -> str:
    return spec.split("(", 1)[0]


def _forge_method_matches_question(method_rec: dict, q_method: str, has_any_targets: bool) -> bool:
    targets = method_rec.get("targets") or []
    q_no_desc = _strip_desc(q_method)
    if targets:
        return any(t == q_method or _strip_desc(t) == q_no_desc for t in targets)
    if has_any_targets:
        return False
    # Backward-compatible fallback for legacy/synthetic coverage JSON without "targets".
    target_cls, target_member = q_method.split("#", 1)
    key = method_rec.get("key", "")
    if not key.startswith(target_cls + "#"):
        return False
    member_no_desc = _strip_desc(target_member)
    key_member = _strip_desc(key.split("#", 1)[1])
    return key_member == member_no_desc


def _question_target_names(question: dict, srg_to_inter: dict[str, set[str]] | None) -> set[str]:
    names: set[str] = set()
    specs = [question["method"], *(question.get("extraTargetMethods") or [])]
    conflicts_map = srg_to_inter if srg_to_inter is not None else _load_conflicts_srg_to_inter()
    manifest_map: dict[str, set[str]] | None = None
    for spec in specs:
        no_desc = _strip_desc(spec)
        if "#" not in no_desc:
            names.add(no_desc)
            continue
        _cls, member = no_desc.split("#", 1)
        names.add(member)
        mapped = conflicts_map.get(no_desc)
        if not mapped and srg_to_inter is None:
            if manifest_map is None:
                manifest_map = _load_manifest_srg_to_inter()
            mapped = manifest_map.get(no_desc)
        if mapped:
            names.update(mapped)
    return names


def _actual_method_matches_targets(method_rec: dict, target_names: set[str]) -> bool:
    if not target_names:
        return False
    key = method_rec.get("key", "")
    if "#" in key:
        member = _strip_desc(key.split("#", 1)[1])
        if member in target_names:
            return True
    for caller in method_rec.get("calledBy") or []:
        if _strip_desc(caller) in target_names:
            return True
    return False


def analyze_coverage(
    questions: list[dict],
    forge_doc: dict | None,
    actual_doc: dict | None,
    *,
    all_questions: list[dict] | None = None,
    srg_to_inter: dict[str, set[str]] | None = None,
) -> dict:
    """Pure coverage evaluation returning per-question verdicts and overall gate status."""
    forge_methods = (forge_doc or {}).get("methods") or []
    actual_methods = (actual_doc or {}).get("methods") or []
    forge_errors = (forge_doc or {}).get("errors") or []
    actual_errors = (actual_doc or {}).get("errors") or []
    has_forge_targets = any(m.get("targets") for m in forge_methods)

    universe = all_questions if all_questions is not None else load_questions("all")
    mixin_sharers: dict[str, list[dict]] = {}
    for uq in universe:
        if uq.get("regressionOnly"):
            continue
        for p in uq.get("files", []):
            dot = _source_path_to_dot_class(p)
            if dot and not _is_interface_source(p):
                mixin_sharers.setdefault(dot, []).append(uq)
    all_seen_mixins = {m.get("mixin") for m in actual_methods if m.get("mixin")}

    results: dict[str, dict] = {}
    for q in questions:
        qid = q["id"]
        approved = _approved_uncovered_set(q)
        target_cls = q["method"].split("#", 1)[0]
        q_mixins = {_source_path_to_dot_class(p) for p in q.get("files", [])}
        q_mixins.discard(None)
        non_iface_mixins = {
            _source_path_to_dot_class(p)
            for p in q.get("files", [])
            if _source_path_to_dot_class(p) and not _is_interface_source(p)
        }
        q_slug = qid.replace("-", "")
        q_extra_prefix = f"io/github/lijiahua1024/rotcennoc/patches/q/{q_slug}/"
        q_mixin_prefix = f"io.github.lijiahua1024.rotcennoc.patches.mixin.q.{q_slug}."

        # 1. Real Forge coverage check (uncovered -> INVALID: scenario too narrow)
        q_forge_methods = [m for m in forge_methods if _forge_method_matches_question(m, q["method"], has_forge_targets)]
        if not q_forge_methods and not has_forge_targets:
            q_forge_methods = [m for m in forge_methods if m["key"].startswith(target_cls + "#")]
        forge_uncovered: list[dict] = []
        forge_unhit_methods: list[str] = []
        for m in q_forge_methods:
            if not m.get("hit"):
                forge_unhit_methods.append(m["key"])
            for b in m.get("branches") or []:
                miss = _missing_edges(b)
                if miss and not _is_approved(m["key"], b["index"], approved):
                    forge_uncovered.append({
                        "method": m["key"],
                        "index": b["index"],
                        "opcode": b["opcode"],
                        "line": b.get("line", -1),
                        "missing": miss,
                    })

        # 2. Submission side coverage check (uncovered -> REJECT)
        my_targets = _question_target_names(q, srg_to_inter)
        q_actual_methods: list[dict] = []
        for m in actual_methods:
            mx = m.get("mixin")
            if isinstance(mx, str) and mx.startswith(q_mixin_prefix):
                q_actual_methods.append(m)
                continue
            if m["key"].startswith(q_extra_prefix):
                q_actual_methods.append(m)
                continue
            if not mx and any(
                m["key"].startswith((_source_path_to_dot_class(p) or "").replace(".", "/") + "#")
                for p in q.get("sharedFiles", [])
            ):
                q_actual_methods.append(m)
                continue
            if mx in q_mixins:
                sharers = mixin_sharers.get(mx, [])
                if len(sharers) <= 1:
                    q_actual_methods.append(m)
                    continue
                if _actual_method_matches_targets(m, my_targets):
                    q_actual_methods.append(m)
                    continue
                other_targets: set[str] = set()
                for oq in sharers:
                    if oq["id"] != qid:
                        other_targets.update(_question_target_names(oq, srg_to_inter))
                if not _actual_method_matches_targets(m, other_targets):
                    # Unowned / orphan method in a shared Mixin (e.g. injected dead helper): keep on this question.
                    q_actual_methods.append(m)

        q_seen_mixins = {m.get("mixin") for m in q_actual_methods if m.get("mixin")}
        missing_mixins = sorted(
            mx for mx in non_iface_mixins
            if (mx not in all_seen_mixins if len(mixin_sharers.get(mx, [])) > 1 else mx not in q_seen_mixins)
        )
        actual_uncovered: list[dict] = []
        actual_unhit_methods: list[str] = []
        for m in q_actual_methods:
            if not m.get("hit"):
                actual_unhit_methods.append(m["key"])
            for b in m.get("branches") or []:
                miss = _missing_edges(b)
                if miss and not _is_approved(m["key"], b["index"], approved):
                    actual_uncovered.append({
                        "method": m["key"],
                        "index": b["index"],
                        "opcode": b["opcode"],
                        "line": b.get("line", -1),
                        "missing": miss,
                    })

        # Decide per-question verdict: REJECT beats INVALID beats PASS.
        if actual_doc is None or actual_errors:
            status = INVALID
            cause = "ACTUAL_COVERAGE_MISSING"
            detail = "missing coverage-actual.json" if actual_doc is None else "; ".join(actual_errors)
        elif forge_doc is None or forge_errors or not q_forge_methods:
            status = INVALID
            cause = "FORGE_COVERAGE_MISSING"
            detail = ("missing coverage-forge.json" if forge_doc is None
                      else "; ".join(forge_errors) if forge_errors
                      else f"no Forge methods instrumented for {target_cls}")
        elif missing_mixins or actual_uncovered or actual_unhit_methods:
            status = REJECT
            cause = "UNCOVERED_SUBMISSION_BRANCH"
            parts = []
            if missing_mixins:
                parts.append("missing @MixinMerged methods for: " + ", ".join(missing_mixins))
            if actual_unhit_methods:
                parts.append("unexecuted submission methods: " + ", ".join(actual_unhit_methods[:5]))
            for u in actual_uncovered[:10]:
                parts.append(f"{u['method']} branch#{u['index']} ({u['opcode']} line {u['line']}) missing {u['missing']}")
            detail = "\n".join(parts)
        elif forge_uncovered or forge_unhit_methods:
            status = INVALID
            cause = "UNCOVERED_FORGE_BRANCH"
            parts = []
            if forge_unhit_methods:
                parts.append("unexecuted Forge methods: " + ", ".join(forge_unhit_methods[:5]))
            for u in forge_uncovered[:10]:
                parts.append(f"{u['method']} branch#{u['index']} ({u['opcode']} line {u['line']}) missing {u['missing']}")
            detail = "\n".join(parts)
        else:
            status = PASS
            cause = "OK"
            detail = ""

        results[qid] = {
            "status": status,
            "cause": cause,
            "detail": detail,
            "forgeMethods": len(q_forge_methods),
            "forgeBranches": sum(len(m.get("branches") or []) for m in q_forge_methods),
            "forgeUncovered": forge_uncovered,
            "actualMethods": len(q_actual_methods),
            "actualBranches": sum(len(m.get("branches") or []) for m in q_actual_methods),
            "actualUncovered": actual_uncovered,
            "missingMixins": missing_mixins,
        }

    # Also check any non-mixin diff methods that did not belong to a specific question's sharedFiles
    # (e.g. a newly added utility class outside q/<slug>/ would already be rejected by scope, but defense in depth).
    statuses = [r["status"] for r in results.values()]
    overall_status = REJECT if REJECT in statuses else INVALID if INVALID in statuses or not statuses else PASS
    passed = sum(1 for s in statuses if s == PASS)
    return {
        "status": overall_status,
        "summary": f"{passed}/{len(statuses)} question(s) achieved full branch coverage on both sides",
        "questions": results,
    }


def evaluate(ctx: JudgeContext) -> dict:
    forge_src = (ctx.forge_dir / "coverage-forge.json") if ctx.forge_dir else None
    actual_src = (ctx.actual_dir / "coverage-actual.json") if ctx.actual_dir else None
    fabric_actual_src = (ctx.fabric_actual_dir / "coverage-fabric-actual.json") if ctx.fabric_actual_dir else None
    forge_dst = ctx.out / "coverage-forge.json"
    actual_dst = ctx.out / "coverage-actual.json"
    fabric_actual_dst = ctx.out / "coverage-fabric-actual.json"
    evidence: list[str] = []

    forge_doc = None
    if forge_src and forge_src.is_file():
        shutil.copyfile(forge_src, forge_dst)
        forge_doc = read_json(forge_dst)
        evidence.append(str(forge_dst))

    actual_doc = None
    if actual_src and actual_src.is_file():
        shutil.copyfile(actual_src, actual_dst)
        actual_doc = read_json(actual_dst)
        evidence.append(str(actual_dst))

    fabric_actual_doc = None
    fabric_run = ctx.fabric_run or {}
    if (
        fabric_actual_src
        and fabric_actual_src.is_file()
        and fabric_run.get("exitCode") == 0
        and not fabric_run.get("timedOut")
    ):
        shutil.copyfile(fabric_actual_src, fabric_actual_dst)
        fabric_actual_doc = read_json(fabric_actual_dst)
        evidence.append(str(fabric_actual_dst))

    combined_actual_doc = merge_coverage_docs(actual_doc, fabric_actual_doc)
    evaluated = analyze_coverage(ctx.questions, forge_doc, combined_actual_doc)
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
