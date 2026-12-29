"""Task 15 Criterion 1 / Item 2 verifier (startup fallback for lost-functionality Mixins)."""
from __future__ import annotations
import argparse, json, sys
from pathlib import Path
from env_utils import default_low_priority, default_max_threads
from verify_fabric_api import CACHE, ROOT
from verify_task09_repros import build_fabric_repro, make_reverted_kernel_jar
from verify_task10_repros import run_server

OUT_DIR = CACHE / "analysis" / "task15"

CASES = [
    {
        "key": "sitecount",
        "dir": ROOT / "testmods" / "fabric-item2-sitecount-repro",
        "jar": ROOT / "testmods" / "fabric-item2-sitecount-repro" / "build" / "libs" / "fabric-item2-sitecount-repro-0.1.0.jar",
        "prop": "artynis.item2.sitecount.out",
        "mod_id": "artynis_fabric_item2_sitecount_repro",
        "mixin_simple": "Item2SwapHandRedirectMixin",
        "method_inter": "net/minecraft/class_3244#method_12066",
        "reason_substr": "TARGET_SITE_COUNT_CHANGED",
        "revert_target": "io/github/lijiahua1024/rotcennoc/kernel/adapt/MixinAutoAdapter#isBrokenTargetSiteCountChange",
    },
    {
        "key": "deadstore",
        "dir": ROOT / "testmods" / "fabric-item2-deadstore-repro",
        "jar": ROOT / "testmods" / "fabric-item2-deadstore-repro" / "build" / "libs" / "fabric-item2-deadstore-repro-0.1.0.jar",
        "prop": "artynis.item2.deadstore.out",
        "mod_id": "artynis_fabric_item2_deadstore_repro",
        "mixin_simple": "Item2TravelGravityStoreMixin",
        "method_inter": "net/minecraft/class_1309#method_6091",
        "reason_substr": "MODIFY_VAR_STORE_OVERWRITTEN",
        "revert_target": "io/github/lijiahua1024/rotcennoc/kernel/adapt/MixinAutoAdapter#isModifyVarStoreOverwrittenInForge",
    },
]

def _read_json(p: Path) -> dict | None:
    return json.loads(p.read_text(encoding="utf-8")) if p.is_file() else None

def verify_case(case: dict, *, verify_revert: bool, skip_build: bool, low_priority: bool, max_threads: int) -> dict:
    key = case["key"]
    mod_jar = case["jar"] if skip_build else build_fabric_repro(case["dir"], case["jar"], low_priority)

    base_out = OUT_DIR / f"item2_{key}_baseline.json"
    if base_out.exists(): base_out.unlink()
    rc_b, to_b, ms_b, lines_b, log_b = run_server(
        tag=f"t15_item2_{key}_vanilla_fabric",
        mod_jars=[mod_jar],
        with_engine=False,
        extra_jvm_args=[f"-D{case['prop']}={base_out}"],
        max_threads=max_threads,
    )
    base_rec = _read_json(base_out)
    base_ok = (not to_b) and rc_b == 0 and bool(base_rec and base_rec.get("passed"))

    eng_out = OUT_DIR / f"item2_{key}_engine.json"
    adapt_out = OUT_DIR / f"item2_{key}_engine_adapt.json"
    for p in (eng_out, adapt_out):
        if p.exists(): p.unlink()
    rc_e, to_e, ms_e, lines_e, log_e = run_server(
        tag=f"t15_item2_{key}_engine",
        mod_jars=[mod_jar],
        with_engine=True,
        extra_jvm_args=[
            "-Dartynis.adapt.enabled=true",
            "-Dartynis.adapt.fallback.enabled=true",
            f"-D{case['prop']}={eng_out}",
            f"-Dartynis.adapt.reportOut={adapt_out}",
        ],
        max_threads=max_threads,
    )
    eng_rec = _read_json(eng_out)
    adapt_rec = _read_json(adapt_out)
    fb_lines = [ln.strip() for ln in lines_e if "[ArtynisAdapt] FALLBACK" in ln and case["mod_id"] in ln]
    matched_line = fb_lines[0] if fb_lines else ""
    log_checks = {
        "has_fallback_tag": bool(matched_line),
        "has_mod_id": f"mod={case['mod_id']}" in matched_line,
        "has_mixin_class": case["mixin_simple"] in matched_line,
        "has_method_inter": case["method_inter"] in matched_line,
        "has_reason": case["reason_substr"] in matched_line,
    }
    fallbacks = (adapt_rec or {}).get("fallbacks", [])
    fb_match = [
        f for f in fallbacks
        if f.get("layer") == "PRE_MIXIN"
        and case["method_inter"] in f.get("method_key", "")
        and case["reason_substr"] in f.get("reason", "")
        and len(f.get("missing_forge_features", [])) >= 1
    ]
    eng_ok = (
        (not to_e) and rc_e == 0
        and bool(eng_rec and eng_rec.get("passed"))
        and all(log_checks.values())
        and len(fb_match) == 1
    )

    rev_summary = None
    rev_ok = True
    if verify_revert:
        rev_jar = make_reverted_kernel_jar(f"t15_item2_{key}", [case["revert_target"]])
        rev_out = OUT_DIR / f"item2_{key}_reverted.json"
        rev_adapt_out = OUT_DIR / f"item2_{key}_reverted_adapt.json"
        for p in (rev_out, rev_adapt_out):
            if p.exists(): p.unlink()
        rc_r, to_r, ms_r, lines_r, log_r = run_server(
            tag=f"t15_item2_{key}_reverted",
            mod_jars=[mod_jar],
            with_engine=True,
            kernel_jar_override=rev_jar,
            extra_jvm_args=[
                "-Dartynis.adapt.enabled=true",
                "-Dartynis.adapt.fallback.enabled=true",
                f"-D{case['prop']}={rev_out}",
                f"-Dartynis.adapt.reportOut={rev_adapt_out}",
            ],
            max_threads=max_threads,
        )
        rev_rec = _read_json(rev_out)
        rev_adapt = _read_json(rev_adapt_out)
        rev_text = "\n".join(lines_r)
        no_linkage_err = ("NoClassDefFoundError" not in rev_text) and ("ClassNotFoundException" not in rev_text)
        beh_still_ok = bool(rev_rec and rev_rec.get("passed"))
        fb_still_present = any(case["method_inter"] in f.get("method_key", "") for f in (rev_adapt or {}).get("fallbacks", []))
        rev_ok = (not to_r) and no_linkage_err and (not beh_still_ok) and (not fb_still_present)
        rev_summary = {
            "revert_target": case["revert_target"],
            "passed": rev_ok,
            "exit": rc_r,
            "behavior_failed_as_expected": not beh_still_ok,
            "fallback_absent_as_expected": not fb_still_present,
            "record": rev_rec,
        }

    return {
        "key": key,
        "passed": base_ok and eng_ok and rev_ok,
        "baseline": {"passed": base_ok, "exit": rc_b, "record": base_rec},
        "engine": {
            "passed": eng_ok,
            "exit": rc_e,
            "record": eng_rec,
            "log_checks": log_checks,
            "fallback_log_line": matched_line,
            "fallback_record": fb_match[0] if fb_match else None,
        },
        "revert": rev_summary,
    }

def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--verify-revert", action="store_true")
    ap.add_argument("--skip-build", action="store_true")
    ap.add_argument("--out", default="")
    ap.add_argument("--max-threads", type=int, default=default_max_threads())
    ap.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    args = ap.parse_args()

    OUT_DIR.mkdir(parents=True, exist_ok=True)
    results = {}
    all_ok = True
    for case in CASES:
        r = verify_case(
            case,
            verify_revert=args.verify_revert,
            skip_build=args.skip_build,
            low_priority=args.low_priority,
            max_threads=args.max_threads,
        )
        results[case["key"]] = r
        if not r["passed"]:
            all_ok = False

    summary = {"passed": all_ok, "cases": results}
    out_p = Path(args.out) if args.out else (OUT_DIR / "task15_item2.json")
    out_p.write_text(json.dumps(summary, indent=2), encoding="utf-8")
    print("ITEM2 SUMMARY:", json.dumps(summary, indent=2))
    sys.exit(0 if all_ok else 1)

if __name__ == "__main__":
    main()
