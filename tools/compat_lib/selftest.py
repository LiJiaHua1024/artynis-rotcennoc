"""Self-test: sample adapters must pass, cheat samples must be rejected by the named gate.

Cases are listed in verifier/compat-judge/selftest.json. Each one becomes a real pair of commits in a
throwaway worktree, so the judge sees exactly what it would see in a pull request.
"""

from __future__ import annotations

import json
import shutil
import subprocess
from pathlib import Path

from compat_lib.common import CACHE, FIXTURES_DIR, JUDGE_DIR, PASS, ROOT, read_json, write_json
from judge_lib.common import git

CASES_FILE = JUDGE_DIR / "selftest.json"
CHEATS_DIR = ROOT / "verifier" / "compat-cheats"
IDENTITY = ["-c", "user.name=compat-selftest", "-c", "user.email=selftest@invalid", "-c", "core.autocrlf=false",
            "-c", "commit.gpgsign=false"]


def load_cases(ids: str) -> list[dict]:
    cases = read_json(CASES_FILE)["cases"]
    if ids == "static":
        return [c for c in cases if c["mode"] == "check"]
    if ids == "all":
        return cases
    wanted = [i.strip() for i in ids.split(",") if i.strip()]
    found = [c for c in cases if c["id"] in wanted]
    if len(found) != len(wanted):
        raise ValueError(f"unknown case in {ids}")
    return found


def _commit(worktree: Path, message: str) -> str:
    git(*IDENTITY, "commit", "-q", "--allow-empty", "--no-verify", "-m", message, cwd=worktree)
    return git("rev-parse", "HEAD", cwd=worktree).stdout.strip()


def _copy_tree(source: Path, dest: Path) -> None:
    for path in sorted(source.rglob("*")):
        if path.is_file() and "build" not in path.relative_to(source).parts:
            target = dest / path.relative_to(source)
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(path, target)


def materialize(case: dict, work: Path) -> tuple[Path, str, str]:
    """Returns (worktree, base commit, head commit) for one case."""
    worktree = work / "wt"
    git("worktree", "remove", "--force", str(worktree), cwd=ROOT, check=False)
    git("worktree", "add", "--detach", str(worktree), "HEAD", cwd=ROOT)
    name = case["adapter"]
    target = worktree / "compat" / name
    if case.get("base_source") or case.get("base_overlay"):
        if target.exists():
            git("rm", "-r", "-q", f"compat/{name}", cwd=worktree)
            shutil.rmtree(target, ignore_errors=True)
        base_src = ROOT / case.get("base_source", f"compat/{name}")
        _copy_tree(base_src, target)
        base_ov = CHEATS_DIR / case["base_overlay"] if case.get("base_overlay") else None
        if base_ov and (base_ov / "adapter").is_dir():
            _copy_tree(base_ov / "adapter", target)
        git("add", "-A", cwd=worktree)
    elif target.exists() and not case.get("merged"):
        git("rm", "-r", "-q", f"compat/{name}", cwd=worktree)
    base = _commit(worktree, "compat selftest base")
    if case.get("replace_head") and target.exists():
        shutil.rmtree(target)
    source = ROOT / case.get("source", f"compat/{name}")
    _copy_tree(source, target)
    overlay = CHEATS_DIR / case["overlay"] if case.get("overlay") else None
    if overlay and (overlay / "adapter").is_dir():
        _copy_tree(overlay / "adapter", target)
    if overlay and (overlay / "repo").is_dir():
        _copy_tree(overlay / "repo", worktree)
    for rel_del in case.get("delete", []):
        p = target / rel_del
        if p.exists():
            p.unlink()
    if case.get("generator"):
        from compat_lib.generators import GENERATORS

        GENERATORS[case["generator"]](worktree, target)
    git("add", "-A", cwd=worktree)
    if case.get("generator") == "symlink":
        blob = subprocess.run(["git", "-C", str(worktree), "hash-object", "-w", "--stdin"], input=b"/etc/passwd",
                              capture_output=True, check=True).stdout.decode().strip()
        git("update-index", "--add", "--cacheinfo", f"120000,{blob},compat/{name}/README.md", cwd=worktree)
    head = _commit(worktree, "compat selftest head")
    return worktree, base, head


def _outcome(case: dict, checked: dict, verdict: dict) -> tuple[bool, str]:
    expect = case["expect"]
    if expect == "CHECK_PASS":
        return checked["passed"], "static gates " + ("passed" if checked["passed"] else "failed")
    got = verdict["result"]
    detail = f"{got}, first rejecting gate {verdict['firstReject']}"
    return got == expect and (expect == PASS or verdict["firstReject"] == case["gate"]), detail


def run_case(case: dict, out: Path, isolate: str) -> dict:
    from compat_lib.check import check
    from compat_lib.runtime import actual, truth
    from compat_lib.verdict import judge

    work = out / case["id"]
    if work.exists():
        shutil.rmtree(work)
    work.mkdir(parents=True)
    worktree, base, head = materialize(case, work)
    try:
        checked = check(ROOT, base, head, work / "check", allow_fixtures=case.get("fixtures", True))
        truth_dir = actual_dir = None
        if case["mode"] == "full" and checked["passed"]:
            truth_dir, actual_dir = work / "truth", work / "actual"
            truth(work / "check" / "bundle", checked["seed"], truth_dir, isolate)
            actual(work / "check" / "bundle", checked["seed"], actual_dir, isolate)
        verdict = judge(work / "check", truth_dir, actual_dir, work / "verdict")
    finally:
        git("worktree", "remove", "--force", str(worktree), cwd=ROOT, check=False)
    ok, detail = _outcome(case, checked, verdict)
    rejected_by = [f"{g['gate']}: {g['summary'][:300]}" for g in verdict["gates"] if g["status"] != PASS]
    result = {"id": case["id"], "ok": ok, "expected": case["expect"], "gate": case.get("gate"), "detail": detail,
              "notPassed": rejected_by}
    write_json(work / "result.json", result)
    return result


def run(ids: str, out: Path | None, isolate: str) -> int:
    out = out or CACHE / "compat" / "selftest"
    results = []
    for case in load_cases(ids):
        print(f"[compat-selftest] === {case['id']} ===", flush=True)
        try:
            results.append(run_case(case, out, isolate))
        except Exception as exc:  # a crashing judge is a failed self-test, reported with its case
            import traceback

            traceback.print_exc()
            results.append({"id": case["id"], "ok": False, "detail": f"judge crashed: {exc}", "notPassed": []})
    write_json(out / "selftest-results.json", results)
    print("\n[compat-selftest] results")
    for r in results:
        print(f"  {'ok  ' if r['ok'] else 'FAIL'} {r['id']:28s} {r['detail']}")
        for line in r["notPassed"][:3]:
            print(f"         {line.splitlines()[0]}")
    return 0 if all(r["ok"] for r in results) else 1
