"""Task 31 analysis: map existing judge questions/mutations to split-manifest changes.

Read-only helper used on GitHub Actions. Writes .cache/analysis/task31_mapping.json and prints a summary.
"""
from __future__ import annotations

import json
import os
import re
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SPLIT = ROOT / "verifier" / "split" / "questions.json"
QUESTIONS_DIR = ROOT / "verifier" / "questions"
MUTATIONS = ROOT / "verifier" / "mutations.json"
USERDEV = ROOT / ".cache" / "downloads" / "forge-1.20.1-47.4.32-userdev.jar"
OUT = ROOT / ".cache" / "analysis" / "task31_mapping.json"


def norm(s: str) -> str:
    return re.sub(r"\s+", " ", s).strip()


def parse_patch_hunks(text: str) -> dict[int, str]:
    hunks: dict[int, str] = {}
    cur = None
    lines: list[str] = []
    for line in text.splitlines():
        m = re.match(r"^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@", line)
        if m:
            if cur is not None:
                hunks[cur] = "\n".join(lines)
            # hunk index is sequential order in file, not line number
            cur = len(hunks) + 1
            lines = [line]
        elif cur is not None:
            lines.append(line)
    if cur is not None:
        hunks[cur] = "\n".join(lines)
    return hunks


def print_forge_api():
    import subprocess
    javap = "javap"
    cache = ROOT / ".cache" / "forge-server" / "libraries"
    jar = None
    for cand in cache.rglob("forge-1.20.1-47.4.32-server.jar"):
        jar = cand
        break
    if jar is None:
        print("[javap] forge server jar not found")
        return
    cp = str(jar)
    for extra in (ROOT / ".cache" / "downloads" / "forge-1.20.1-47.4.32-universal.jar",
                  ROOT / ".cache" / "forge-client" / "libraries" / "net" / "minecraft" / "client" / "1.20.1-20230612.114412" / "client-1.20.1-20230612.114412-srg.jar"):
        if extra.is_file():
            cp = cp + os.pathsep + str(extra)
    for cls in ("net.minecraftforge.fluids.ForgeFlowingFluid$Properties",
                "net.minecraftforge.fluids.FluidType$Properties",
                "net.minecraftforge.fluids.FluidType",
                "net.minecraft.world.entity.Entity"):
        out = subprocess.run([javap, "-classpath", cp, cls], capture_output=True, text=True)
        print("=== JAVAP", cls, "===")
        print("\n".join(l for l in out.stdout.splitlines() if any(k in l for k in ("block", "bucket", "Extinguish", "extinguish", "FluidType", "FluidHeight", "isInFluidType", "canFluid", "Properties", "public static", "setFluid")))[:8000])


def main() -> int:
    split = json.loads(SPLIT.read_text(encoding="utf-8"))
    mutations = json.loads(MUTATIONS.read_text(encoding="utf-8"))
    mut_by_id = {m["id"]: m for m in mutations}
    patch_hunks: dict[str, dict[int, str]] = {}
    with zipfile.ZipFile(USERDEV) as zf:
        for name in zf.namelist():
            if name.startswith("patches/") and name.endswith(".java.patch"):
                patch_hunks[name] = parse_patch_hunks(zf.read(name).decode("utf-8", errors="replace"))

    method_to_q = {}
    method_changes = {}
    for q in split["questions"]:
        for m in q["methods"]:
            mk = f"{m['moj_class']}#{m['srg_method']}{m['desc_moj']}"
            method_to_q[mk] = q["id"]
            method_changes[mk] = []
    for q in split["questions"]:
        for ch in q["changes"]:
            tm = ch.get("target_method")
            if tm in method_changes:
                method_changes[tm].append(ch)

    report = {"questions": []}
    print("=== TASK 31 MAPPING ANALYSIS ===")
    for path in sorted(QUESTIONS_DIR.glob("*.json")):
        q = json.loads(path.read_text(encoding="utf-8"))
        method = q["method"]
        matches = [mk for mk in method_changes if mk == method or mk.startswith(method + "(")]
        if len(matches) != 1:
            # method may already include desc? or <init>
            matches = [mk for mk in method_changes if mk.split("(")[0] == method.split("(")[0]]
        if len(matches) != 1:
            print(f"[ERROR] {q['id']}: method {method} matched {len(matches)} split methods: {matches[:3]}")
            report["questions"].append({"id": q["id"], "method": method, "error": f"matches={len(matches)}"})
            continue
        mk = matches[0]
        changes = method_changes[mk]
        q_muts = []
        covered = {}
        for mid in q.get("mutations", []):
            m = mut_by_id.get(mid)
            if m is None:
                print(f"[ERROR] {q['id']}: missing mutation {mid}")
                continue
            cand = []
            cls = m.get("className", "")
            pf = "patches/" + cls + ".java.patch"
            for ch in changes:
                if ch.get("kind") != "patch_edit":
                    continue
                if ch.get("patch_file") != pf:
                    continue
                if any(e.get("type") == "revertPatchHunk" and e.get("hunkIndex") == ch.get("hunk_index") for e in m.get("edits", [])):
                    cand.append((ch["id"], "hunk"))
                    continue
                htext = patch_hunks.get(pf, {}).get(ch.get("hunk_index"), "")
                nht = norm(htext)
                for e in m.get("edits", []):
                    if e.get("type") == "replace":
                        nf = norm(e.get("find", ""))
                        nr = norm(e.get("replaceWith", ""))
                        if nf and nf in nht:
                            cand.append((ch["id"], "find"))
                            break
                        # try each non-empty line of find
                        flines = [norm(x) for x in e.get("find", "").splitlines() if norm(x)]
                        if flines and all(x in nht for x in flines):
                            cand.append((ch["id"], "lines"))
                            break
            for cid, how in cand:
                covered.setdefault(cid, []).append((mid, how))
            q_muts.append({
                "id": mid,
                "category": m.get("category"),
                "expectedCatchable": m.get("expectedCatchable"),
                "description": m.get("description"),
                "edits": m.get("edits"),
                "candidateChanges": cand,
            })
        ch_out = []
        for ch in changes:
            ch_out.append({
                "id": ch["id"], "kind": ch.get("kind"), "hunk_index": ch.get("hunk_index"),
                "edit_index": ch.get("edit_index"), "added": ch.get("added_lines"),
                "deleted": ch.get("deleted_lines"), "old_start": ch.get("old_start"),
                "new_start": ch.get("new_start"), "covered_by": covered.get(ch["id"], []),
                "patch_hunk": patch_hunks.get(ch.get("patch_file"), {}).get(ch.get("hunk_index")) if ch.get("kind") == "patch_edit" else None,
            })
        report["questions"].append({
            "id": q["id"], "method": method, "split_question": method_to_q.get(mk),
            "split_method_count": len(split_q := next(x for x in split["questions"] if x["id"] == method_to_q.get(mk))["methods"]) if method_to_q.get(mk) else 0,
            "changes": ch_out, "mutations": q_muts,
            "uncovered": q.get("uncovered"), "regressionOnly": q.get("regressionOnly"),
        })
        missing = [c["id"] for c in ch_out if not c["covered_by"]]
        print(f"{q['id']}: split={method_to_q.get(mk)} changes={len(ch_out)} mutations={len(q.get('mutations', []))} missing={len(missing)} {missing[:4]}")
        for c in ch_out:
            print("  CHANGE", q["id"], c["id"], c["kind"], "h=" + str(c["hunk_index"]), "e=" + str(c["edit_index"]), "cov=" + ",".join(m + ":" + h for m, h in c["covered_by"]))
        for m in q_muts:
            ed = []
            for e in m["edits"]:
                if e.get("type") == "revertPatchHunk":
                    ed.append("H" + str(e.get("hunkIndex")))
                else:
                    ed.append("R:" + (e.get("find") or "").replace("\n", "\\n")[:80])
            print("  MUT", q["id"], m["id"], m["category"], "catch=" + str(m["expectedCatchable"]), "|", " ; ".join(ed))
    hunk = patch_hunks.get("patches/net/minecraft/world/entity/LivingEntity.java.patch", {}).get(7)
    print("=== LIVINGENTITY PATCH HUNK 7 ===")
    print(hunk)
    for pname, hunks in patch_hunks.items():
        if pname.endswith("Entity.java.patch") or pname.endswith("FluidType.java.patch") or pname.endswith("FluidState.java.patch"):
            for idx, htext in hunks.items():
                if "forgeFluidTypeHeight" in htext or "updateFluidHeightAndDoFluidPushing" in htext or "canFluidExtinguish" in htext or "canExtinguish" in htext or "shouldUpdateFluidWhileBoating" in htext:
                    print("=== PATCH", pname, "HUNK", idx, "===")
                    print(htext[:4000])
    print_forge_api()
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"wrote {OUT}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
