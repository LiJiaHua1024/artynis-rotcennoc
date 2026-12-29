"""Task 15 Criterion 0 verifier (IllegalClassLoadError on R2-adapted Mixins)."""
from __future__ import annotations
import argparse, json, sys
from pathlib import Path
from env_utils import default_low_priority, default_max_threads
from verify_fabric_api import CACHE, ROOT
from verify_task09_repros import build_fabric_repro, make_reverted_kernel_jar
from verify_task10_repros import ensure_forge_probe_built, run_server

OUT_DIR = CACHE / "analysis" / "task15"
ITEM0_DIR = ROOT / "testmods" / "fabric-item0-repro"
ITEM0_JAR = ITEM0_DIR / "build" / "libs" / "fabric-item0-repro-0.1.0.jar"
REVERT_TARGET = "io/github/lijiahua1024/rotcennoc/kernel/ArtynisPatchInstaller#shouldPreserveMixinClassInfo"

def _read_json(p: Path) -> dict | None:
    return json.loads(p.read_text(encoding="utf-8")) if p.is_file() else None

def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--expect-pre-fix-crash", action="store_true")
    ap.add_argument("--verify-revert", action="store_true")
    ap.add_argument("--skip-build", action="store_true")
    ap.add_argument("--out", default="")
    ap.add_argument("--max-threads", type=int, default=default_max_threads())
    ap.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    args = ap.parse_args()

    OUT_DIR.mkdir(parents=True, exist_ok=True)
    if args.skip_build:
        item0_jar = ITEM0_JAR
        probe_jar = ROOT / "testmods" / "modloading-test" / "build" / "libs" / "forge-adapt-probe-0.1.0.jar"
    else:
        item0_jar = build_fabric_repro(ITEM0_DIR, ITEM0_JAR, args.low_priority)
        probe_jar = ensure_forge_probe_built(args.low_priority)

    base_out = OUT_DIR / "item0_baseline_mod.json"
    if base_out.exists(): base_out.unlink()
    rc_b, to_b, ms_b, lines_b, log_b = run_server(
        tag="t15_item0_vanilla_fabric",
        mod_jars=[item0_jar],
        with_engine=False,
        extra_jvm_args=[f"-Dartynis.item0.out={base_out}"],
        max_threads=args.max_threads,
    )
    base_rec = _read_json(base_out)
    base_ok = (not to_b) and rc_b == 0 and bool(base_rec and base_rec.get("passed")) and base_rec.get("hits") == 1 and base_rec.get("last_bonus") == 8

    eng_out = OUT_DIR / "item0_engine_mod.json"
    forge_out = OUT_DIR / "item0_engine_forge.json"
    adapt_out = OUT_DIR / "item0_engine_adapt.json"
    trace_out = OUT_DIR / "item0_engine_trace.json"
    for p in (eng_out, forge_out, adapt_out, trace_out):
        if p.exists(): p.unlink()

    rc_e, to_e, ms_e, lines_e, log_e = run_server(
        tag="t15_item0_engine",
        mod_jars=[item0_jar, probe_jar],
        with_engine=True,
        extra_jvm_args=[
            "-Dartynis.adapt.enabled=true",
            "-Dartynis.adapt.fallback.enabled=true",
            f"-Dartynis.item0.out={eng_out}",
            f"-Dartynis.adapt.forgeEventsOut={forge_out}",
            f"-Dartynis.adapt.reportOut={adapt_out}",
            f"-Dartynis.adapt.traceOut={trace_out}",
        ],
        max_threads=args.max_threads,
    )
    eng_text = "\n".join(lines_e)

    if args.expect_pre_fix_crash:
        crashed_ok = (not to_e) and rc_e != 0 and ("IllegalClassLoadError" in eng_text) and ("Item0LivingHealLambdaMixin" in eng_text)
        summary = {
            "mode": "pre_fix_crash_proof",
            "passed": base_ok and crashed_ok,
            "baseline": {"passed": base_ok, "exit": rc_b, "record": base_rec},
            "pre_fix_engine": {"crashed_with_illegal_classload": crashed_ok, "exit": rc_e},
        }
        out_p = Path(args.out) if args.out else (OUT_DIR / "task15_item0_prefix.json")
        out_p.write_text(json.dumps(summary, indent=2), encoding="utf-8")
        print("PRE-FIX SUMMARY:", json.dumps(summary, indent=2))
        sys.exit(0 if summary["passed"] else 1)

    eng_rec = _read_json(eng_out)
    forge_rec = _read_json(forge_out)
    adapt_rec = _read_json(adapt_out)
    trace_rec = _read_json(trace_out)
    adapted_list = (adapt_rec or {}).get("adapted", [])
    r2_matched = any("Item0LivingHealLambdaMixin" in a.get("mixin_class", "") and "R2_ORDINAL_AND_COUNT_ALIGN" in a.get("rule_id", "") for a in adapted_list)
    heal_events = int((forge_rec or {}).get("living_heal_events", -1))
    trace_exec = int((trace_rec or {}).get("executed_count", 0)) >= 1
    eng_ok = (
        (not to_e) and rc_e == 0
        and bool(eng_rec and eng_rec.get("passed"))
        and eng_rec.get("hits") == 1 and eng_rec.get("last_bonus") == 8
        and heal_events == 1 and r2_matched and trace_exec
        and len((adapt_rec or {}).get("fallbacks", [])) == 0
        and "IllegalClassLoadError" not in eng_text
    )

    rev_summary = None
    rev_ok = True
    if args.verify_revert:
        rev_jar = make_reverted_kernel_jar("t15_item0", [REVERT_TARGET])
        rc_r, to_r, ms_r, lines_r, log_r = run_server(
            tag="t15_item0_reverted",
            mod_jars=[item0_jar, probe_jar],
            with_engine=True,
            kernel_jar_override=rev_jar,
            extra_jvm_args=["-Dartynis.adapt.enabled=true", "-Dartynis.adapt.fallback.enabled=true"],
            max_threads=args.max_threads,
        )
        rev_text = "\n".join(lines_r)
        rev_ok = (not to_r) and rc_r != 0 and ("IllegalClassLoadError" in rev_text) and ("Item0LivingHealLambdaMixin" in rev_text)
        rev_summary = {"revert_target": REVERT_TARGET, "passed": rev_ok, "exit": rc_r}

    summary = {
        "mode": "post_fix_and_revert",
        "passed": base_ok and eng_ok and rev_ok,
        "baseline": {"passed": base_ok, "exit": rc_b, "record": base_rec},
        "engine": {"passed": eng_ok, "exit": rc_e, "record": eng_rec, "living_heal_events": heal_events, "r2_adapted": r2_matched, "trace_executed": trace_exec},
        "revert": rev_summary,
    }
    out_p = Path(args.out) if args.out else (OUT_DIR / "task15_item0.json")
    out_p.write_text(json.dumps(summary, indent=2), encoding="utf-8")
    print("ITEM0 SUMMARY:", json.dumps(summary, indent=2))
    if not eng_ok:
        print("ENGINE LOG TAIL:\n" + "\n".join(lines_e[-45:]))
    sys.exit(0 if summary["passed"] else 1)

if __name__ == "__main__":
    main()
