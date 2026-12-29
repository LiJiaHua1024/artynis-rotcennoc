"""Apply a submission to a clean worktree of the trusted base.

Only the submitted product sources are taken. Verifier, harness, tools, test mods and build scripts
always come from the base, so a submission cannot change how it is judged.
"""

from __future__ import annotations

import shutil
from pathlib import Path

from judge_lib.common import INVALID, PASS, REJECT, ROOT, JudgeContext, git

ALLOWED_PREFIX = "patches/src/main/"


def forbidden_paths(raw_diff: str) -> list[str]:
    """Entries of ``git diff --raw --no-renames`` that the judge refuses to take."""
    bad = []
    for line in raw_diff.splitlines():
        if not line.startswith(":"):
            continue
        meta, path = line.split("\t", 1)
        new_mode = meta.split()[1]
        if not path.startswith(ALLOWED_PREFIX) or '"' in path:
            bad.append(f"{path} (outside {ALLOWED_PREFIX})")
        elif new_mode not in ("100644", "100755", "000000"):
            bad.append(f"{path} (file mode {new_mode})")
    return bad


def compose(ctx: JudgeContext) -> dict:
    """Returns {status, summary, changed, worktree}; worktree is None when the base itself is judged."""
    ctx.base = git("rev-parse", "HEAD").stdout.strip()
    submission = ctx.submission
    if submission.kind == "none":
        return {"status": PASS, "summary": "judging the base itself", "changed": [], "worktree": None}

    ctx.out.mkdir(parents=True, exist_ok=True)
    patch = ctx.out / "submission.patch"
    if submission.kind == "ref":
        diff = git("diff", "--binary", "--full-index", "--no-renames", f"--output={patch}",
                   f"{ctx.base}...{submission.value}", check=False)
        if diff.returncode != 0:
            return {"status": INVALID, "summary": f"cannot diff base against {submission.value}: "
                                                  f"{diff.stderr.strip()}", "changed": [], "worktree": None}
    else:
        source = Path(submission.value)
        if not source.is_file():
            return {"status": INVALID, "summary": f"patch file not found: {source}", "changed": [],
                    "worktree": None}
        shutil.copyfile(source, patch)
    if not patch.read_bytes().strip():
        return {"status": INVALID, "summary": "the submission changes nothing", "changed": [], "worktree": None}

    worktree = ctx.out / "compose"
    remove_worktree(worktree)
    git("worktree", "add", "--detach", str(worktree), ctx.base)
    applied = git("apply", "--index", "--whitespace=nowarn", str(patch), cwd=worktree, check=False)
    if applied.returncode != 0:
        remove_worktree(worktree)
        return {"status": REJECT, "summary": f"does not apply to base {ctx.base[:7]}: {applied.stderr.strip()}",
                "changed": [], "worktree": None}
    raw = git("diff", "--cached", "--raw", "--no-renames", "HEAD", cwd=worktree).stdout
    changed = [line.split("\t", 1)[1] for line in raw.splitlines() if line.startswith(":")]
    bad = forbidden_paths(raw)
    if bad:
        remove_worktree(worktree)
        return {"status": REJECT, "summary": "touches files the judge does not take: " + "; ".join(bad),
                "changed": changed, "worktree": None}
    return {"status": PASS, "summary": f"{len(changed)} product file(s) from {submission.describe()}",
            "changed": changed, "worktree": str(worktree)}


def remove_worktree(worktree: Path) -> None:
    """Removes only the worktree this judge created (never prunes the shared repository)."""
    git("worktree", "remove", "--force", str(worktree), cwd=ROOT, check=False)
    if worktree.exists():
        shutil.rmtree(worktree)
