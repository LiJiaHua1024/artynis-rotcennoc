"""Scope gate: a submission changes exactly one compat/<adapter>/ and only files the judge can use.

The pull request is read from git objects and never checked out, so nothing in it can run here.
"""

from __future__ import annotations

import re
import subprocess
from pathlib import Path

from compat_lib.common import GateFailure, Infrastructure

DIR_RE = re.compile(r"^[a-z0-9][a-z0-9_-]{1,62}$")
PATH_RE = re.compile(r"^[A-Za-z0-9._/-]+$")
ALLOWED_FILES = [re.compile(p) for p in (
    r"^compat-spec\.json$",
    r"^script\.json$",
    r"^scripts/[a-z0-9][a-z0-9_-]{0,47}\.json$",
    r"^README\.md$",
    r"^src/main/java/(?:[A-Za-z_][A-Za-z0-9_]*/)+[A-Za-z_][A-Za-z0-9_]*\.java$",
    r"^src/main/resources/META-INF/artynis-compat\.json$",
    r"^src/main/resources/[A-Za-z0-9_-]+(?:\.[A-Za-z0-9_-]+)*\.mixins\.json$",
)]
MAX_FILES = 80
MAX_FILE_BYTES = 256 * 1024
MAX_TOTAL_BYTES = 1024 * 1024


def _git(repo: Path, *args: str) -> bytes:
    proc = subprocess.run(["git", "-C", str(repo), *args], capture_output=True, check=False)
    if proc.returncode != 0:
        raise Infrastructure(f"git {' '.join(args)}: {proc.stderr.decode('utf-8', 'replace').strip()}")
    return proc.stdout


def diff_entries(repo: Path, base: str, head: str) -> list[dict]:
    """Changes of head since its merge base with base."""
    fields = _git(repo, "diff", "--raw", "--no-renames", "--no-abbrev", "-z", f"{base}...{head}").split(b"\0")
    entries = []
    for i in range(0, len(fields) - 1, 2):
        meta = fields[i].decode("ascii", "replace")
        if not meta.startswith(":"):
            raise Infrastructure(f"unexpected git diff output: {meta!r}")
        parts = meta[1:].split()
        entries.append({"oldMode": parts[0], "newMode": parts[1], "status": parts[4][0],
                        "path": fields[i + 1].decode("utf-8", "replace")})
    return entries


def check_scope(entries: list[dict]) -> tuple[list[str], str | None]:
    """Returns (errors, adapter directory name)."""
    if not entries:
        return ["the submission changes nothing"], None
    errors: list[str] = []
    names: set[str] = set()
    for entry in entries:
        path = entry["path"]
        parts = path.split("/")
        if not PATH_RE.match(path) or any(p in ("", ".", "..") for p in parts):
            errors.append(f"{path!r}: unsafe path")
            continue
        if len(parts) < 3 or parts[0] != "compat" or not DIR_RE.match(parts[1]):
            errors.append(f"{path}: outside compat/<adapter>/")
            continue
        names.add(parts[1])
        relative = "/".join(parts[2:])
        if entry["status"] not in ("A", "M", "D"):
            errors.append(f"{path}: change type {entry['status']}")
        elif entry["status"] != "D" and entry["newMode"] != "100644":
            errors.append(f"{path}: file mode {entry['newMode']}, only plain files are accepted")
        elif entry["status"] != "D" and not any(r.match(relative) for r in ALLOWED_FILES):
            errors.append(f"{path}: this file type is not accepted in a submission")
    if len(names) > 1:
        errors.append("changes more than one adapter directory: " + ", ".join(sorted(names)))
    return errors, (next(iter(names)) if len(names) == 1 else None)


SCRIPT_PATH_RE = re.compile(r"^(?:script\.json|scripts/[a-z0-9][a-z0-9_-]{0,47}\.json)$")


def list_adapter_scripts(repo: Path, rev: str, name: str) -> dict[str, str]:
    """Returns {relative_script_path: git_blob_sha} for an adapter at a given commit."""
    listing = _git(repo, "ls-tree", "-r", "-z", rev, "--", f"compat/{name}")
    prefix = f"compat/{name}/"
    scripts: dict[str, str] = {}
    for entry in listing.split(b"\0"):
        if not entry:
            continue
        meta, raw_path = entry.split(b"\t", 1)
        _, kind, sha = meta.decode("ascii").split()
        path = raw_path.decode("utf-8", "replace")
        if kind != "blob" or not path.startswith(prefix):
            continue
        relative = path[len(prefix):]
        if SCRIPT_PATH_RE.match(relative):
            scripts[relative] = sha
    return scripts


def check_merged_modification(repo: Path, base: str, head: str, name: str) -> tuple[list[str], list[str]]:
    """Enforces append-only scripts when superseding a merged adapter (D33).

    Returns (errors, base_script_paths). Existing script files from base may never be deleted or modified;
    new scripts may only be appended under scripts/*.json.
    """
    base_scripts = list_adapter_scripts(repo, base, name)
    head_scripts = list_adapter_scripts(repo, head, name)
    errors: list[str] = []
    for rel, base_sha in sorted(base_scripts.items()):
        head_sha = head_scripts.get(rel)
        if head_sha is None:
            errors.append(f"compat/{name}/{rel}: scripts of a merged adapter are append-only and cannot be deleted (D33)")
        elif head_sha != base_sha:
            errors.append(f"compat/{name}/{rel}: scripts of a merged adapter are append-only and cannot be modified (D33)")
    return errors, sorted(base_scripts.keys())


def export_adapter(repo: Path, head: str, name: str, dest: Path) -> list[str]:
    """Writes the adapter directory of head into dest. Unchanged files of other types are left out."""
    listing = _git(repo, "ls-tree", "-r", "-z", head, "--", f"compat/{name}")
    prefix = f"compat/{name}/"
    written: list[str] = []
    total = 0
    for entry in listing.split(b"\0"):
        if not entry:
            continue
        meta, raw_path = entry.split(b"\t", 1)
        mode, kind, sha = meta.decode("ascii").split()
        path = raw_path.decode("utf-8", "replace")
        relative = path[len(prefix):]
        if not path.startswith(prefix) or not any(r.match(relative) for r in ALLOWED_FILES):
            continue
        if mode != "100644" or kind != "blob":
            raise GateFailure("scope", [f"{path}: file mode {mode}, only plain files are accepted"])
        blob = _git(repo, "cat-file", "blob", sha)
        total += len(blob)
        if len(blob) > MAX_FILE_BYTES or total > MAX_TOTAL_BYTES or len(written) >= MAX_FILES:
            raise GateFailure("scope", ["the adapter directory is larger than a submission may be"])
        target = dest / relative
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(blob)
        written.append(relative)
    return written
