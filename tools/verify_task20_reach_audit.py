"""Task 20 Item 3: Audit pehkui and mods embedding reach-entity-attributes with Task 10's audit tool.

Verifies that on the 7 handwritten reach-distance methods:
  1. Container#stillValidBlockEntity           (net.minecraft.class_1263#method_49105)
  2. Item#getPlayerPOVHitResult                (net.minecraft.class_1792#method_7872)
  3. ServerGamePacketListenerImpl#handleUseItemOn (net.minecraft.class_3244#method_12046)
  4. ServerGamePacketListenerImpl#handleInteract  (net.minecraft.class_3244#method_12062)
  5. ServerPlayerGameMode#handleBlockBreakAction  (net.minecraft.class_3225#method_14263)
  6. MultiPlayerGameMode#getPickRange          (net.minecraft.class_636#method_2904)
  7. GameRenderer#pick                         (net.minecraft.class_757#method_3190)

every injection from pehkui and embedded reach-entity-attributes mods matches pure Fabric
identically (same applied target methods and site counts, zero mixin failures, zero load
errors, zero silent misses, zero fallbacks, zero auto-adapt rewrites needed).
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

from env_utils import default_low_priority, default_max_threads
from run_task10_audit import (
    LOCK_PATH,
    OUT_BASE,
    collect_fabric_api_ids,
    collect_jars_for_subset,
    compile_task10_audit_harness,
    ensure_jars_for_mods,
    is_baseline_unhealthy,
    jar_has_server_only_mixins,
    run_single_audit_jvm,
    run_static_classifier,
)

ROOT = Path(__file__).resolve().parent.parent

# Exact 7 handwritten reach methods (Container includes both 2-arg and 3-arg overloads):
# (intermediary dot class, intermediary method prefix) -> Mojang label
REACH_7_SPECS: list[tuple[str, str, str]] = [
    ("net.minecraft.class_1263", "method_49105(", "Container#stillValidBlockEntity"),
    ("net.minecraft.class_1263", "method_49106(", "Container#stillValidBlockEntity"),
    ("net.minecraft.class_1792", "method_7872(", "Item#getPlayerPOVHitResult"),
    ("net.minecraft.class_3244", "method_12046(", "ServerGamePacketListenerImpl#handleUseItemOn"),
    ("net.minecraft.class_3244", "method_12062(", "ServerGamePacketListenerImpl#handleInteract"),
    ("net.minecraft.class_3225", "method_14263(", "ServerPlayerGameMode#handleBlockBreakAction"),
    ("net.minecraft.class_636", "method_2904(", "MultiPlayerGameMode#getPickRange"),
    ("net.minecraft.class_757", "method_3190(", "GameRenderer#pick"),
]

REACH_7_CLASSES: set[str] = {cls for cls, _, _ in REACH_7_SPECS}


def match_reach_method(target_class: str, method_sig: str) -> str | None:
    for cls, prefix, label in REACH_7_SPECS:
        if target_class == cls and method_sig.startswith(prefix):
            return label
    return None


def match_reach_method_key(method_key: str) -> str | None:
    if "#" not in method_key:
        return None
    cls_slash, sig = method_key.split("#", 1)
    return match_reach_method(cls_slash.replace("/", "."), sig)


def select_target_mods(lock: dict) -> list[dict]:
    selected: list[dict] = []
    for m in lock.get("mods", []):
        slug = m.get("slug", "")
        all_ids = set(m.get("fmj_all_ids", []) or [])
        if m.get("fmj_mod_id"):
            all_ids.add(m["fmj_mod_id"])
        if slug == "pehkui" or "reach-entity-attributes" in all_ids:
            selected.append(m)
    return selected


def _inj_key(inj: dict) -> tuple[str, str, str, str]:
    return (
        inj.get("mixin_class", ""),
        inj.get("handler_name", ""),
        inj.get("handler_desc", ""),
        inj.get("target_class", ""),
    )


def compare_reach_injections(
    *,
    mod: dict,
    side: str,
    base_run: dict,
    eng_run: dict,
    fapi_ids: set[str],
) -> dict:
    slug = mod["slug"]
    m_ids = {mid for mid in (mod.get("fmj_all_ids", []) or []) if mid not in fapi_ids}
    if mod.get("fmj_mod_id") and mod["fmj_mod_id"] not in fapi_ids:
        m_ids.add(mod["fmj_mod_id"])

    br = base_run["result"]
    er = eng_run["result"]
    if er is None or eng_run["exit_code"] != 0 or eng_run["timed_out"]:
        return {
            "slug": slug,
            "side": side,
            "status": "FAIL",
            "reason": f"engine JVM failed (exit={eng_run['exit_code']}, timeout={eng_run['timed_out']})",
            "log_tail": eng_run["log_tail"][-10:],
            "reach_injections": [],
            "mismatches": [],
            "reach_mixin_failures": [],
            "reach_load_errors": [],
            "reach_adapt_entries": [],
            "reach_fallbacks": [],
        }

    base_by_key = {_inj_key(x): x for x in br.get("injections", [])}
    eng_by_key = {_inj_key(x): x for x in er.get("injections", [])}

    reach_injections: list[dict] = []
    mismatches: list[dict] = []
    for key, bi in sorted(base_by_key.items()):
        if bi.get("mod_id") not in m_ids:
            continue
        if bi.get("mixin_class", "").startswith("net.fabricmc.fabric.mixin."):
            continue
        tc = bi.get("target_class", "")
        if tc not in REACH_7_CLASSES:
            continue
        b_targets = bi.get("applied_target_methods", {}) or {}
        matched_labels: dict[str, int] = {}
        for msig, cnt in b_targets.items():
            lbl = match_reach_method(tc, msig)
            if lbl is not None:
                matched_labels[lbl] = matched_labels.get(lbl, 0) + int(cnt)
        if not matched_labels:
            continue

        ei = eng_by_key.get(key)
        e_targets = (ei.get("applied_target_methods", {}) or {}) if ei else {}
        e_matched_labels: dict[str, int] = {}
        for msig, cnt in e_targets.items():
            lbl = match_reach_method(tc, msig)
            if lbl is not None:
                e_matched_labels[lbl] = e_matched_labels.get(lbl, 0) + int(cnt)

        identical = (
            ei is not None
            and matched_labels == e_matched_labels
            and int(bi.get("applied_total_sites", 0)) == int(ei.get("applied_total_sites", 0))
            and b_targets == e_targets
        )
        row = {
            "mod_id": bi.get("mod_id", ""),
            "mixin_class": bi.get("mixin_class", ""),
            "handler_name": bi.get("handler_name", ""),
            "handler_desc": bi.get("handler_desc", ""),
            "annotation": bi.get("annotation", ""),
            "target_class": tc,
            "reach_methods": matched_labels,
            "baseline_sites": int(bi.get("applied_total_sites", 0)),
            "engine_sites": int(ei.get("applied_total_sites", 0)) if ei else 0,
            "baseline_targets": b_targets,
            "engine_targets": e_targets,
            "identical": identical,
        }
        reach_injections.append(row)
        if not identical:
            mismatches.append(row)

    # Also check any engine-side mixin failure or load error touching one of the 7 reach classes/methods
    base_mf_sigs = {
        (f.get("mod_id"), f.get("mixin_class"), f.get("target_class"), f.get("exception"))
        for f in br.get("mixin_failures", [])
    }
    reach_mfs = [
        f for f in er.get("mixin_failures", [])
        if f.get("target_class") in REACH_7_CLASSES
        and f.get("mod_id") in m_ids
        and (f.get("mod_id"), f.get("mixin_class"), f.get("target_class"), f.get("exception")) not in base_mf_sigs
    ]

    base_le_sigs = {
        (x.get("target_class"), x.get("kind"), x.get("root_kind"))
        for x in br.get("load_errors", [])
    }
    reach_les = [
        x for x in er.get("load_errors", [])
        if x.get("target_class") in REACH_7_CLASSES
        and (x.get("target_class"), x.get("kind"), x.get("root_kind")) not in base_le_sigs
    ]

    adapt_rep = eng_run.get("adapt_report") or {}
    reach_adapt = [
        a for a in adapt_rep.get("adapted", [])
        if match_reach_method(a.get("target_class", ""), a.get("target_method", "")) is not None
        and a.get("mod_id") in m_ids
    ]
    reach_fallbacks = [
        fb for fb in adapt_rep.get("fallbacks", [])
        if match_reach_method_key(fb.get("method_key", "")) is not None
        or any(match_reach_method_key(rm) is not None for rm in (fb.get("reverted_methods") or []))
    ]

    ok = (
        len(mismatches) == 0
        and len(reach_mfs) == 0
        and len(reach_les) == 0
        and len(reach_adapt) == 0
        and len(reach_fallbacks) == 0
    )
    return {
        "slug": slug,
        "split": mod.get("split", ""),
        "rank": mod.get("rank", 0),
        "side": side,
        "status": "PASS" if ok else "FAIL",
        "reach_injection_count": len(reach_injections),
        "reach_injections_identical": sum(1 for r in reach_injections if r["identical"]),
        "reach_methods_covered": sorted({lbl for r in reach_injections for lbl in r["reach_methods"]}),
        "reach_injections": reach_injections,
        "mismatches": mismatches,
        "reach_mixin_failures": reach_mfs,
        "reach_load_errors": reach_les,
        "reach_adapt_entries": reach_adapt,
        "reach_fallbacks": reach_fallbacks,
        "baseline_log": base_run["log_file"],
        "engine_log": eng_run["log_file"],
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", default="")
    parser.add_argument("--timeout", type=int, default=180)
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    args = parser.parse_args()

    lock = json.loads(LOCK_PATH.read_text(encoding="utf-8"))
    deps_catalog: dict[str, dict] = lock["deps"]
    mods = select_target_mods(lock)
    if not mods:
        raise SystemExit("No pehkui / reach-entity-attributes mods found in task10_mods_lock.json")

    print(f"[t20-reach-audit] Selected {len(mods)} mods: {[m['slug'] for m in mods]}", flush=True)
    mod_paths, dep_paths = ensure_jars_for_mods(mods, deps_catalog)
    compile_task10_audit_harness(args.low_priority)

    # Also run Task10StaticClassifier across all selected mods
    static_out = OUT_BASE / "task20_reach_static.json"
    static_data = run_static_classifier(mods, mod_paths, static_out)
    static_reach_findings = [
        row for row in static_data.get("findings", [])
        if match_reach_method_key(row.get("method_key", "")) is not None
    ]

    fapi_ids = collect_fabric_api_ids()
    mod_reports: list[dict] = []

    for m in mods:
        slug = m["slug"]
        jars = collect_jars_for_subset([m], deps_catalog, mod_paths, dep_paths)
        sides = ["client"]
        if jar_has_server_only_mixins(mod_paths[m["project_id"]]):
            sides.append("server")

        for side in sides:
            tag = f"t20_reach_{slug}"
            print(f"[t20-reach-audit] Auditing {slug} ({side}, {len(jars)} jars)...", flush=True)
            base = run_single_audit_jvm(
                tag=tag, side=side, mod_jars=jars, with_engine=False,
                adapt_on=False, fallback_on=False, strict_errors=False,
                timeout_s=args.timeout, max_threads=args.max_threads,
            )
            bad_base, base_reason = is_baseline_unhealthy(base)
            if bad_base:
                print(f"[t20-reach-audit] {slug} ({side}) EXCLUDED on pure Fabric: {base_reason[:160]}", flush=True)
                mod_reports.append({
                    "slug": slug,
                    "split": m.get("split", ""),
                    "rank": m.get("rank", 0),
                    "side": side,
                    "status": "EXCLUDED",
                    "excluded_reason": base_reason,
                    "reach_injection_count": 0,
                    "reach_injections_identical": 0,
                    "reach_methods_covered": [],
                })
                continue

            eng = run_single_audit_jvm(
                tag=tag, side=side, mod_jars=jars, with_engine=True,
                adapt_on=True, fallback_on=True, strict_errors=False,
                timeout_s=args.timeout, max_threads=args.max_threads,
            )
            rep = compare_reach_injections(
                mod=m, side=side, base_run=base, eng_run=eng, fapi_ids=fapi_ids,
            )
            print(
                f"[t20-reach-audit] {slug} ({side}): {rep['status']} "
                f"reach_inj={rep['reach_injections_identical']}/{rep['reach_injection_count']} "
                f"methods={len(rep['reach_methods_covered'])}/7 "
                f"mfs={len(rep['reach_mixin_failures'])} les={len(rep['reach_load_errors'])} "
                f"adapt={len(rep['reach_adapt_entries'])} fb={len(rep['reach_fallbacks'])}",
                flush=True,
            )
            mod_reports.append(rep)

    tested = [r for r in mod_reports if r["status"] != "EXCLUDED"]
    passed_mods = [r for r in tested if r["status"] == "PASS"]
    failed_mods = [r for r in tested if r["status"] == "FAIL"]
    total_reach_inj = sum(r.get("reach_injection_count", 0) for r in tested)
    total_identical = sum(r.get("reach_injections_identical", 0) for r in tested)
    covered_methods = sorted({lbl for r in tested for lbl in r.get("reach_methods_covered", [])})
    expected_methods = sorted({lbl for _, _, lbl in REACH_7_SPECS})
    missing_methods = sorted(set(expected_methods) - set(covered_methods))

    pehkui_tested = any(r["slug"] == "pehkui" and r["status"] == "PASS" for r in tested)
    rea_tested_count = sum(1 for r in tested if r["slug"] != "pehkui" and r["status"] == "PASS" and r["reach_injection_count"] > 0)

    overall_passed = (
        len(failed_mods) == 0
        and pehkui_tested
        and rea_tested_count >= 1
        and total_reach_inj > 0
        and total_identical == total_reach_inj
        and len(missing_methods) == 0
    )

    summary = {
        "passed": overall_passed,
        "mods_selected": [m["slug"] for m in mods],
        "mods_tested": len(tested),
        "mods_passed": len(passed_mods),
        "mods_failed": len(failed_mods),
        "mods_excluded": len(mod_reports) - len(tested),
        "pehkui_passed": pehkui_tested,
        "reach_entity_attributes_mods_passed": rea_tested_count,
        "total_reach_injections": total_reach_inj,
        "identical_reach_injections": total_identical,
        "reach_methods_covered": covered_methods,
        "reach_methods_missing": missing_methods,
        "static_reach_findings_count": len(static_reach_findings),
        "static_reach_findings": static_reach_findings,
        "mod_reports": mod_reports,
    }

    out_path = Path(args.out) if args.out else (OUT_BASE / "task20_reach_audit.json")
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(summary, indent=2, ensure_ascii=False), encoding="utf-8")

    print("\n================ TASK 20 REACH AUDIT SUMMARY ================", flush=True)
    print(f"  Passed: {overall_passed} | Tested: {len(tested)} (pass={len(passed_mods)}, fail={len(failed_mods)}, excl={len(mod_reports)-len(tested)})", flush=True)
    print(f"  Reach injections identical: {total_identical}/{total_reach_inj}", flush=True)
    print(f"  Reach methods covered ({len(covered_methods)}/7): {covered_methods}", flush=True)
    if missing_methods:
        print(f"  MISSING reach methods: {missing_methods}", flush=True)
    print(f"  Static findings on 7 reach methods: {len(static_reach_findings)}", flush=True)
    print(f"  Written -> {out_path}", flush=True)
    sys.exit(0 if overall_passed else 1)


if __name__ == "__main__":
    main()
