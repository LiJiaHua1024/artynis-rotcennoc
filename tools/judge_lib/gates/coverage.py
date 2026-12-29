"""Branch-coverage gate (D29.3).

Instruments both real Forge (changed instructions + patch-added helpers in each question's method)
and the submission side (@MixinMerged methods belonging to each question's Mixin classes plus any
non-@Mixin methods added/changed in the submitted patches jar).

  - Uncovered branch on real Forge -> INVALID (the scenarios are too narrow; never blamed on submission).
  - Uncovered branch on submission -> REJECT (except branches after KernelConfig.isEnabled() when the
    enabled side executed, or branches explicitly reviewed in question["uncovered"]).
"""

from __future__ import annotations

import json
import os
import re
import shutil
import subprocess
from pathlib import Path

from dump_real_forge_classes import FORGE_FULL, find_jar
from env_utils import java17_exe

from judge_lib.common import CACHE, INVALID, PASS, REJECT, ROOT, JudgeContext, gate_result, read_json, write_json
from judge_lib.launch import AGENT_JAR, PATCHES_JAR, TRACE_SUBDIR, VERIFIER_JAR

NAME = "coverage"
ORDER = 20
STAGE = "judge"

PATCHES_JAVA_PREFIX = "patches/src/main/java/"
_CLASS_IS_INTERFACE_RE = re.compile(r"\binterface\s+[A-Za-z_][A-Za-z0-9_]*")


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


def actual_jvm_args(ctx: JudgeContext) -> list[str]:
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
    diff = _diff_patches_jars(base_jar, sub_jar, ctx.out / "coverage-jar-diff.json")
    for added in diff.get("addedMixinClasses", []):
        if added not in mixin_classes:
            mixin_classes.append(added)
    diff_methods = diff.get("diffMethods", [])

    spec_file = ctx.out / "coverage-actual-spec.properties"
    out_json = ctx.out / "server-actual" / TRACE_SUBDIR / "coverage-actual.json"
    _write_properties(spec_file, {
        "side": "actual",
        "out": str(out_json),
        "mixinClasses": ",".join(mixin_classes),
        "diffMethods": ",".join(diff_methods),
    })
    return [f"-javaagent:{AGENT_JAR}=branchSpec={spec_file}"]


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


def analyze_coverage(questions: list[dict], forge_doc: dict | None, actual_doc: dict | None) -> dict:
    """Pure coverage evaluation returning per-question verdicts and overall gate status."""
    forge_methods = (forge_doc or {}).get("methods") or []
    actual_methods = (actual_doc or {}).get("methods") or []
    forge_errors = (forge_doc or {}).get("errors") or []
    actual_errors = (actual_doc or {}).get("errors") or []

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
        q_actual_methods = [
            m for m in actual_methods
            if (m.get("mixin") in q_mixins)
            or (isinstance(m.get("mixin"), str) and m["mixin"].startswith(q_mixin_prefix))
            or m["key"].startswith(q_extra_prefix)
            or (not m.get("mixin") and any(
                m["key"].startswith((_source_path_to_dot_class(p) or "").replace(".", "/") + "#")
                for p in q.get("sharedFiles", [])
            ))
        ]
        seen_mixins = {m.get("mixin") for m in q_actual_methods if m.get("mixin")}
        missing_mixins = sorted(m for m in non_iface_mixins if m not in seen_mixins)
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
    forge_dst = ctx.out / "coverage-forge.json"
    actual_dst = ctx.out / "coverage-actual.json"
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

    evaluated = analyze_coverage(ctx.questions, forge_doc, actual_doc)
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
