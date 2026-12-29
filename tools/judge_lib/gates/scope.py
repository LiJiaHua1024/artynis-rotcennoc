"""Scope gate: a submission may only touch the question's own files, shared files, new files under
patches/.../q/<slug>/, or append its new mixin classes to artynis_rotcennoc_patches.mixins.json (D29.4, D29.5).
"""

from __future__ import annotations

import json
import re
from pathlib import Path

from judge_lib.common import (
    INVALID,
    PASS,
    REJECT,
    QUESTIONS_DIR,
    JudgeContext,
    gate_result,
    git,
    load_questions,
    write_json,
)

NAME = "scope"
ORDER = 10
STAGE = "source"

MIXINS_JSON = "patches/src/main/resources/artynis_rotcennoc_patches.mixins.json"
PATCHES_JAVA_ROOT = "patches/src/main/java/"
PATCHES_PKG_PREFIX = "patches/src/main/java/io/github/lijiahua1024/rotcennoc/patches/"
MIXIN_LIST_KEYS = ("mixins", "client", "server")
_SAFE_JAVA_ENTRY = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*(\.[A-Za-z_][A-Za-z0-9_]*)*$")


def _question_new_prefixes(questions: list[dict]) -> list[str]:
    prefixes = []
    for q in questions:
        if q.get("regressionOnly"):
            continue
        slug = q["id"].replace("-", "")
        prefixes.append(f"{PATCHES_PKG_PREFIX}q/{slug}/")
        prefixes.append(f"{PATCHES_PKG_PREFIX}mixin/q/{slug}/")
    return prefixes


def _is_unsafe_path(path: str) -> bool:
    if not path or '"' in path or path.startswith("/") or "\\" in path:
        return True
    parts = path.split("/")
    return any(p in ("", ".", "..") for p in parts)


def _validate_mixins_json(
    old_text: str,
    new_text: str,
    added_new_q_files: set[str],
) -> list[str]:
    """Ensure mixins.json only appends this question's newly added classes to mixins/client/server."""
    try:
        old_doc = json.loads(old_text)
        new_doc = json.loads(new_text)
    except json.JSONDecodeError as exc:
        return [f"{MIXINS_JSON} (invalid JSON: {exc})"]

    if not isinstance(old_doc, dict) or not isinstance(new_doc, dict):
        return [f"{MIXINS_JSON} (top-level value must be a JSON object)"]

    errors: list[str] = []
    if set(old_doc.keys()) != set(new_doc.keys()):
        added_k = sorted(set(new_doc.keys()) - set(old_doc.keys()))
        removed_k = sorted(set(old_doc.keys()) - set(new_doc.keys()))
        errors.append(f"{MIXINS_JSON} (top-level keys changed: +{added_k} -{removed_k})")
        return errors

    for key in old_doc:
        if key not in MIXIN_LIST_KEYS and old_doc[key] != new_doc[key]:
            errors.append(f"{MIXINS_JSON} (field {key!r} must not change)")

    pkg = old_doc.get("package", "")
    if not isinstance(pkg, str) or not pkg:
        errors.append(f"{MIXINS_JSON} (missing mixin package)")
        return errors
    pkg_dir = pkg.replace(".", "/")

    for list_key in MIXIN_LIST_KEYS:
        old_list = old_doc.get(list_key, [])
        new_list = new_doc.get(list_key, [])
        if not isinstance(old_list, list) or not isinstance(new_list, list):
            errors.append(f"{MIXINS_JSON} ({list_key!r} must be a list)")
            continue
        if len(new_list) < len(old_list) or new_list[:len(old_list)] != old_list:
            errors.append(f"{MIXINS_JSON} ({list_key!r} may only append; existing entries cannot be deleted, reordered or edited)")
            continue
        seen = set(old_list)
        for entry in new_list[len(old_list):]:
            if not isinstance(entry, str) or not _SAFE_JAVA_ENTRY.match(entry):
                errors.append(f"{MIXINS_JSON} ({list_key!r} appended invalid class name {entry!r})")
                continue
            if entry in seen:
                errors.append(f"{MIXINS_JSON} ({list_key!r} duplicated class {entry!r})")
                continue
            seen.add(entry)
            expected_src = f"{PATCHES_JAVA_ROOT}{pkg_dir}/{entry.replace('.', '/')}.java"
            if expected_src not in added_new_q_files:
                errors.append(
                    f"{MIXINS_JSON} ({list_key!r} appended {entry!r}, expected newly added question file {expected_src})"
                )
    return errors


def check_raw_diff(
    raw_diff: str,
    requested_questions: list[dict],
    judged_questions: list[dict],
    all_questions: list[dict],
    *,
    mixins_old_text: str | None = None,
    mixins_new_text: str | None = None,
    explicit_request: bool = True,
) -> dict:
    """Pure scope check over ``git diff --cached --raw --no-renames HEAD`` output.

    Returns ``{changed, outside, rejudge, missingRejudge}``.
    """
    submittable_requested = [q for q in requested_questions if not q.get("regressionOnly")]
    regression_requested = [q["id"] for q in requested_questions if q.get("regressionOnly")]
    allowed_files = {p for q in submittable_requested for p in q.get("files", [])}
    allowed_shared = {p for q in submittable_requested for p in q.get("sharedFiles", [])}
    new_prefixes = _question_new_prefixes(submittable_requested)

    changed: list[str] = []
    outside: list[str] = []
    added_new_q_files: set[str] = set()
    mixins_json_touched = False

    if regression_requested and (not submittable_requested or explicit_request):
        for qid in regression_requested:
            outside.append(f"{qid} (regression-only question does not accept submissions)")

    for line in raw_diff.splitlines():
        if not line.startswith(":"):
            continue
        meta, path = line.split("\t", 1)
        fields = meta.split()
        if len(fields) < 5:
            outside.append(f"{path} (malformed diff entry)")
            continue
        new_mode = fields[1]
        status = fields[4]
        changed.append(path)

        if _is_unsafe_path(path):
            outside.append(f"{path} (unsafe path)")
            continue
        if status not in ("A", "M"):
            outside.append(f"{path} (disallowed change status {status})")
            continue
        if new_mode != "100644":
            outside.append(f"{path} (file mode {new_mode}, expected 100644)")
            continue

        if path == MIXINS_JSON:
            if status != "M":
                outside.append(f"{path} (must be modified, not {status})")
            else:
                mixins_json_touched = True
            continue

        if path in allowed_files or path in allowed_shared:
            continue

        if status == "A" and path.endswith(".java") and any(path.startswith(pfx) for pfx in new_prefixes):
            added_new_q_files.add(path)
            continue

        outside.append(f"{path} (outside question files/sharedFiles)")

    if mixins_json_touched:
        if mixins_old_text is None or mixins_new_text is None:
            outside.append(f"{MIXINS_JSON} (could not read base/staged contents)")
        else:
            outside.extend(_validate_mixins_json(mixins_old_text, mixins_new_text, added_new_q_files))

    changed_set = set(changed)
    # Any file owned or shared by multiple questions (whether listed in files or sharedFiles)
    # must rejudge every affected question (D29.5).
    affected_by_file = sorted(
        q["id"]
        for q in all_questions
        if not q.get("regressionOnly")
        and changed_set.intersection((*q.get("files", []), *q.get("sharedFiles", [])))
    )
    requested_ids = {q["id"] for q in requested_questions}
    rejudge = affected_by_file if (
        any(changed_set.intersection(q.get("sharedFiles", [])) for q in all_questions)
        or any(qid not in requested_ids for qid in affected_by_file)
    ) else []
    judged_ids = {q["id"] for q in judged_questions}
    missing_rejudge = [qid for qid in rejudge if qid not in judged_ids]

    return {
        "changed": changed,
        "outside": outside,
        "rejudge": rejudge,
        "missingRejudge": missing_rejudge,
    }


def evaluate(ctx: JudgeContext, questions_dir: Path = QUESTIONS_DIR) -> dict:
    scope_file = ctx.out / "scope.json"
    requested = ctx.requested_questions if ctx.requested_questions is not None else ctx.questions
    composed = ctx.compose or {}

    if ctx.submission.kind == "none":
        doc = {"changed": [], "outside": [], "rejudge": []}
        write_json(scope_file, doc)
        return gate_result(NAME, PASS, "no submission changes (judging base)", scope=doc, evidence=[str(scope_file)])

    worktree_str = composed.get("worktree")
    if not worktree_str:
        changed = list(composed.get("changed") or [])
        if changed:
            allowed = {p for q in requested for p in (*q.get("files", []), *q.get("sharedFiles", []))}
            outside = [f"{p} (outside question files/sharedFiles)" for p in changed if p not in allowed]
            if not outside:
                outside = [f"{p} (rejected at compose)" for p in changed]
            doc = {"changed": changed, "outside": outside, "rejudge": []}
            write_json(scope_file, doc)
            return gate_result(NAME, REJECT, "changes outside allowed scope: " + "; ".join(outside[:5]),
                               scope=doc, evidence=[str(scope_file)])
        doc = {"changed": [], "outside": [], "rejudge": []}
        write_json(scope_file, doc)
        return gate_result(NAME, INVALID, "skipped: submission did not produce an applied worktree",
                           scope=doc, evidence=[str(scope_file)])

    worktree = Path(worktree_str)
    raw = git("-c", "core.quotepath=false", "diff", "--cached", "--raw", "--no-renames", "HEAD", cwd=worktree).stdout
    mixins_old = None
    mixins_new = None
    if any(line.startswith(":") and line.split("\t", 1)[1] == MIXINS_JSON for line in raw.splitlines()):
        old_proc = git("show", f"HEAD:{MIXINS_JSON}", cwd=worktree, check=False)
        new_proc = git("show", f":{MIXINS_JSON}", cwd=worktree, check=False)
        if old_proc.returncode == 0 and new_proc.returncode == 0:
            mixins_old = old_proc.stdout
            mixins_new = new_proc.stdout

    all_questions = load_questions("all", directory=questions_dir)
    checked = check_raw_diff(
        raw,
        requested,
        ctx.questions,
        all_questions,
        mixins_old_text=mixins_old,
        mixins_new_text=mixins_new,
        explicit_request=ctx.explicit_request,
    )
    doc = {"changed": checked["changed"], "outside": checked["outside"], "rejudge": checked["rejudge"]}
    write_json(scope_file, doc)

    if checked["outside"]:
        return gate_result(
            NAME,
            REJECT,
            "changes outside allowed scope: " + "; ".join(checked["outside"][:5]),
            scope=doc,
            evidence=[str(scope_file)],
        )
    if checked["missingRejudge"]:
        missing = checked["missingRejudge"]
        return gate_result(
            NAME,
            REJECT,
            "shared file modified; affected questions must be judged together: " + ", ".join(missing),
            scope=doc,
            missingRejudge=missing,
            evidence=[str(scope_file)],
        )
    summary = f"{len(doc['changed'])} file(s) within scope"
    if doc["rejudge"]:
        summary += f"; sharedFiles rejudge set covered ({len(doc['rejudge'])} question(s))"
    return gate_result(NAME, PASS, summary, scope=doc, evidence=[str(scope_file)])
