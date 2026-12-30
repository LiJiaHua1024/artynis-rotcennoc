"""Verify patches/conflicts.json handwritten flags against actual mixin methods.

Every conflict entry must carry a boolean handwritten field. A conflict entry is considered
handwritten when a mixin class in patches/src/main/java/.../mixin targets the same Mojang
class and method (by Mojang name, mapped back to the entry's SRG method via the cached
mappings). Mismatches fail the check.
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

from mapping_lookup import OfficialMappingTable, remap_desc

ROOT = Path(__file__).resolve().parent.parent
MIXIN_DIR = ROOT / "patches" / "src" / "main" / "java" / "io" / "github" / "lijiahua1024" / "rotcennoc" / "patches" / "mixin"
CONFLICTS = ROOT / "patches" / "conflicts.json"

IMPORT_RE = re.compile(r"^\s*import\s+([\w.]+)\.(\w+)\s*;", re.M)
MIXIN_RE = re.compile(r"@Mixin\(([^)]*)\)", re.S)
METHOD_ATTR_RE = re.compile(r"method\s*=\s*(?:\{([^}]*)\}|\"([^\"]*)\")", re.S)


def resolve_mixin_targets(text: str) -> list[str]:
    imports: dict[str, str] = {}
    for m in IMPORT_RE.finditer(text):
        imports[m.group(2)] = m.group(1) + "." + m.group(2)
    targets: list[str] = []
    for m in MIXIN_RE.finditer(text):
        body = m.group(1)
        tm = re.search(r'targets\s*=\s*\"([^\"]+)\"', body)
        if tm:
            targets.append(tm.group(1).replace("/", "."))
            continue
        cm = re.search(r'(?:value\s*=\s*)?([\w.$]+)\.class', body)
        if not cm:
            continue
        name = cm.group(1)
        if name in imports:
            targets.append(imports[name])
        elif "." in name:
            targets.append(name)
        else:
            targets.append("java.lang." + name)
    return targets


def parse_method_specs(text: str) -> list[tuple[str, str | None]]:
    specs: list[tuple[str, str | None]] = []
    for m in METHOD_ATTR_RE.finditer(text):
        if m.group(2) is not None:
            items = [m.group(2)]
        else:
            items = re.findall(r'"([^"]+)"', m.group(1))
        for item in items:
            piece = item.strip()
            if not piece:
                continue
            if "(" in piece:
                idx = piece.index("(")
                specs.append((piece[:idx].strip(), piece[idx:].strip()))
            else:
                specs.append((piece, None))
    return specs


def main() -> int:
    data = json.loads(CONFLICTS.read_text(encoding="utf-8"))
    conflicts = data.get("conflicts", [])
    errors: list[str] = []

    for i, row in enumerate(conflicts):
        if not isinstance(row.get("handwritten"), bool):
            errors.append(f"entry {i} {row.get('moj_class')}#{row.get('srg_method')} missing boolean handwritten")

    table = OfficialMappingTable()

    def srg_to_moj_names(moj_cls: str) -> dict[tuple[str, str], str]:
        moj = moj_cls.replace(".", "/")
        obf_cls = table.moj_to_obf.get(moj)
        if obf_cls is None:
            return {}
        out: dict[tuple[str, str], str] = {}
        for mname, mdesc, obf_mname in table.moj_methods_to_obf.get(moj, []):
            obf_desc = remap_desc(mdesc, table.moj_to_obf)
            srg = table.obf_method_to_srg.get(obf_cls, {}).get((obf_mname, obf_desc), obf_mname)
            out[(srg, mdesc)] = mname
        return out

    # Collect mixin targets as (moj class, moj method name, optional desc)
    mixin_targets: list[tuple[str, str, str | None]] = []
    for path in sorted(MIXIN_DIR.glob("*.java")):
        text = path.read_text(encoding="utf-8")
        if path.name.endswith("ConflictMixin.java"):
            no_comments = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
            no_comments = re.sub(r"//[^\n]*", "", no_comments)
            for bad in ("@Redirect", "@Overwrite"):
                if re.search(rf"{re.escape(bad)}\b", no_comments):
                    errors.append(f"{path.name} uses forbidden {bad} (D8 requires stackable injectors)")
        classes = resolve_mixin_targets(text)
        specs = parse_method_specs(text)
        for cls in classes:
            normalized = cls.replace(".", "/")
            for name, desc in specs:
                mixin_targets.append((normalized, name, desc))

    expected_true: set[int] = set()
    cache: dict[str, dict[tuple[str, str], str]] = {}
    for i, row in enumerate(conflicts):
        moj_cls = row.get("moj_class", "")
        if moj_cls not in cache:
            cache[moj_cls] = srg_to_moj_names(moj_cls)
        names = cache[moj_cls]
        srg = row.get("srg_method", "")
        desc = row.get("desc_moj", "")
        inter_name = row.get("inter_method", "")
        inter_desc = row.get("desc_inter", "")
        moj_name = names.get((srg, desc))
        if moj_name is None and srg == "<init>":
            moj_name = "<init>"
        if moj_name is None and not inter_name:
            continue
        for cls, mname, mdesc in mixin_targets:
            if cls != moj_cls:
                continue
            if moj_name is not None and mname == moj_name:
                if mdesc is not None and mdesc != desc:
                    continue
                expected_true.add(i)
                break
            # Synthetic lambdas cannot be remapped through the refmap, so mixins may target
            # the intermediary method name directly with remap=false.
            if inter_name and mname == inter_name:
                if mdesc is not None and mdesc != inter_desc:
                    continue
                expected_true.add(i)
                break

    for i, row in enumerate(conflicts):
        actual = row.get("handwritten")
        expected = i in expected_true
        if isinstance(actual, bool) and actual != expected:
            errors.append(
                f"entry {i} {row.get('moj_class')}#{row.get('srg_method')}{row.get('desc_moj')} "
                f"handwritten={actual} but mixins imply {expected}"
            )

    print(f"conflict entries: {len(conflicts)}, mixin-handwritten expected: {len(expected_true)}")
    if errors:
        for e in errors:
            print("  " + e)
        print(f"FAILED: {len(errors)} error(s)")
        return 1
    print("OK: conflicts.json handwritten flags match patches/ mixins")
    return 0


if __name__ == "__main__":
    sys.exit(main())
