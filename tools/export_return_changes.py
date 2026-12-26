"""Export Task 02 Criterion 5 list: all Forge-modified methods whose return-instruction count changed
AND that have at least one Fabric API / Top 100 mod injection targeting RETURN or TAIL.

Outputs reports/02-patch-engine/return-count-changes.csv and prints a concise summary table.
"""

from __future__ import annotations

import csv
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
IN_JSON = ROOT / ".cache" / "analysis" / "return_count_changes.json"
OUT_CSV = ROOT / "reports" / "02-patch-engine" / "return-count-changes.csv"


def main() -> None:
    if not IN_JSON.exists():
        raise FileNotFoundError(f"Missing {IN_JSON}; run tools/generate_manifest.py first")

    data = json.loads(IN_JSON.read_text(encoding="utf-8"))
    methods = data.get("methods", [])
    OUT_CSV.parent.mkdir(parents=True, exist_ok=True)

    with OUT_CSV.open("w", encoding="utf-8", newline="") as f:
        writer = csv.writer(f)
        writer.writerow([
            "类(Mojang)",
            "类(Intermediary)",
            "方法(SRG)",
            "方法(Intermediary)",
            "处理方式",
            "原版RETURN数",
            "Forge RETURN数",
            "变化量",
            "含非渲染模组",
            "注入模组与位置",
        ])
        for m in methods:
            inter_cls, inter_meth = m["method_inter"].split("#", 1)
            inj_strs = sorted({
                f"{inj['mod']}({'R' if inj['render_mod'] else 'NR'}):{inj['annotation']}@{inj['injection_point']}"
                for inj in m["injections"]
            })
            writer.writerow([
                m["moj_class"],
                inter_cls,
                m["srg_method"],
                inter_meth,
                m["action"],
                m["vanilla_returns"],
                m["forge_returns"],
                f"{m['delta']:+d}",
                "是" if m["has_non_render_mod"] else "否",
                "; ".join(inj_strs),
            ])

    s = data["summary"]
    non_render_replace = [m for m in methods if m["has_non_render_mod"] and m["action"] == "replace"]
    non_render_conflict = [m for m in methods if m["has_non_render_mod"] and m["action"] == "conflict"]
    render_only = [m for m in methods if not m["has_non_render_mod"]]

    print("=== RETURN/TAIL COUNT-CHANGED METHODS (CRITERION 5) ===")
    print(f"  Total methods:                    {s['total_methods']}")
    print(f"  With non-render mods:             {s['methods_with_non_render_mod']} (replace={len(non_render_replace)}, conflict={len(non_render_conflict)})")
    print(f"  Render-only mods:                 {len(render_only)}")
    print(f"  Exported CSV:                     {OUT_CSV}")
    print("\n  [All 33 methods]")
    for idx, m in enumerate(methods, start=1):
        mods = sorted({inj["mod"] for inj in m["injections"]})
        print(f"    {idx:2d}. [{m['action']:8s}] {m['moj_class']}#{m['srg_method']} ({m['vanilla_returns']}->{m['forge_returns']}) nr={m['has_non_render_mod']} mods={mods}")

    if not methods:
        sys.exit(1)
    print("[PASS] Criterion 5 list exported.")


if __name__ == "__main__":
    main()
