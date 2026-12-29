"""Fabric-side parity gate (D31).

Compares FabricConflictsTestMod observations under Fabric + Artynis (with the submitted patches)
against Pure Fabric 0.20.1 + Fabric API 0.92.13. Any mismatch with Pure Fabric rejects the submission.
"""

from __future__ import annotations

from pathlib import Path

from judge_lib.common import INVALID, PASS, REJECT, JudgeContext, gate_result, read_json, write_json

NAME = "fabric-parity"
ORDER = 50
STAGE = "judge"


def unique_fabric_groups(questions: list[dict]) -> list[str]:
    seen: set[str] = set()
    out: list[str] = []
    for q in questions:
        grp = q.get("fabricGroup")
        if grp and grp not in seen:
            seen.add(grp)
            out.append(grp)
    return out


def diff_group_records(pure_group: dict, actual_group: dict) -> list[str]:
    diffs: list[str] = []
    for key in sorted(set(pure_group.keys()) | set(actual_group.keys())):
        if key not in actual_group:
            diffs.append(f"{key}: missing (pure={pure_group[key]!r})")
        elif key not in pure_group:
            diffs.append(f"{key}: unexpected (actual={actual_group[key]!r})")
        elif pure_group[key] != actual_group[key]:
            diffs.append(f"{key}: pure={pure_group[key]!r} became actual={actual_group[key]!r}")
    return diffs


def compare_records(questions: list[dict], pure_rec: dict | None, actual_rec: dict | None) -> dict:
    results: dict[str, dict] = {}
    for q in questions:
        qid = q["id"]
        grp = q.get("fabricGroup")
        if not grp:
            results[qid] = {"status": INVALID, "cause": "NO_FABRIC_GROUP", "detail": "question declares no fabricGroup"}
            continue
        if not isinstance(pure_rec, dict) or not isinstance(pure_rec.get(grp), dict):
            results[qid] = {"status": INVALID, "cause": "PURE_FABRIC_MISSING",
                            "detail": f"Pure Fabric produced no record for group {grp}"}
            continue
        pure_g = pure_rec[grp]
        if pure_g.get("ok") is not True:
            results[qid] = {"status": INVALID, "cause": "PURE_FABRIC_FAILED",
                            "detail": f"Pure Fabric group {grp} reported ok={pure_g.get('ok')}"}
            continue
        if not isinstance(actual_rec, dict) or not isinstance(actual_rec.get(grp), dict):
            results[qid] = {"status": REJECT, "cause": "ACTUAL_FABRIC_MISSING",
                            "detail": f"Submission side produced no Fabric parity record for group {grp}"}
            continue
        diffs = diff_group_records(pure_g, actual_rec[grp])
        if diffs:
            results[qid] = {
                "status": REJECT,
                "cause": "FABRIC_PARITY_MISMATCH",
                "group": grp,
                "diffs": diffs,
                "detail": "\n".join(diffs)[:2000],
            }
        else:
            results[qid] = {"status": PASS, "cause": "OK", "group": grp, "detail": ""}

    statuses = [r["status"] for r in results.values()]
    status = REJECT if REJECT in statuses else INVALID if INVALID in statuses or not statuses else PASS
    passed = sum(1 for s in statuses if s == PASS)
    return {
        "status": status,
        "summary": f"{passed}/{len(statuses)} question(s) match Pure Fabric on fabric-conflicts-test",
        "questions": results,
    }


def evaluate(ctx: JudgeContext) -> dict:
    pure_file = (ctx.fabric_pure_dir / "fabric-parity.json") if ctx.fabric_pure_dir else None
    actual_file = (ctx.fabric_actual_dir / "fabric-parity.json") if ctx.fabric_actual_dir else None

    pure_rec = read_json(pure_file) if pure_file and pure_file.is_file() else None
    actual_rec = read_json(actual_file) if actual_file and actual_file.is_file() else None

    evaluated = compare_records(ctx.questions, pure_rec, actual_rec)
    out_file = ctx.out / "fabric-parity-diff.json"
    write_json(out_file, {
        "status": evaluated["status"],
        "questions": evaluated["questions"],
        "pure": pure_rec,
        "actual": actual_rec,
    })
    evidence = [str(out_file)]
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
