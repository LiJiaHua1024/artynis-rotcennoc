"""Pull request handling for the compat workflows. Runs only trusted code and never checks out the PR."""

from __future__ import annotations

import json
import os
import subprocess
from pathlib import Path


def gh(*args: str) -> str:
    proc = subprocess.run(["gh", *args], capture_output=True, text=True, encoding="utf-8", errors="replace",
                          check=False, timeout=120)
    if proc.returncode != 0:
        raise RuntimeError(f"gh {' '.join(args[:3])} failed: {proc.stderr.strip()}")
    return proc.stdout


def find_pull(event: dict, repo: str) -> dict:
    """The open pull request into the default branch whose head triggered the workflow_run event."""
    run = event["workflow_run"]
    owner = run["head_repository"]["owner"]["login"]
    pulls = json.loads(gh("api", "-X", "GET", f"repos/{repo}/pulls", "-f", "state=open",
                          "-f", f"head={owner}:{run['head_branch']}"))
    default = event["repository"]["default_branch"]
    matches = [p for p in pulls if p["head"]["sha"] == run["head_sha"] and p["base"]["ref"] == default
               and p["base"]["repo"]["full_name"] == repo]
    if len(matches) != 1:
        raise RuntimeError(f"expected one open pull request at {run['head_sha']}, found {len(matches)}")
    pull = matches[0]
    return {"number": pull["number"], "head_sha": pull["head"]["sha"], "base_sha": pull["base"]["sha"],
            "head_repo": pull["head"]["repo"]["full_name"]}


def resolve(event_file: Path, repo: str) -> None:
    found = find_pull(json.loads(event_file.read_text(encoding="utf-8")), repo)
    with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as out:
        for key, value in found.items():
            out.write(f"{key}={value}\n")
    print(json.dumps(found))


def merge_decision(result: str, automerge: str, judged_base: str, current_base: str, required_prefix: str,
                   base_ref: str) -> tuple[bool, str]:
    if result != "PASS":
        return False, f"not mergeable: verdict {result or 'missing'}"
    if not base_ref.startswith(required_prefix):
        return False, f"refusing to merge into {base_ref}: only {required_prefix}* here"
    if current_base != judged_base:
        return False, f"mergeable, but {base_ref} moved since judging; run the judge again"
    if automerge != "true":
        return False, "mergeable; auto-merge is off (repository variable COMPAT_AUTOMERGE)"
    return True, "mergeable; merging"


def merge(repo: str, number: int, head_sha: str, judged_base: str, result: str, automerge: str,
          required_prefix: str) -> int:
    pull = json.loads(gh("api", f"repos/{repo}/pulls/{number}"))
    base_ref = pull["base"]["ref"]
    current = json.loads(gh("api", f"repos/{repo}/git/ref/heads/{base_ref}"))["object"]["sha"]
    do_it, reason = merge_decision(result, automerge, judged_base, current, required_prefix, base_ref)
    print(f"[compat-merge] #{number} -> {base_ref}: {reason}")
    if do_it:
        # The message is ours: the pull request's title could say [skip ci] and silence the checks on main.
        gh("pr", "merge", str(number), "--repo", repo, "--squash", "--match-head-commit", head_sha,
           "--subject", f"feat: merge compat adapter from pull request #{number}", "--body", "")
        print(f"[compat-merge] merged #{number}")
    return 0
