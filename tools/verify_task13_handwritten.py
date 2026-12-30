"""Verify patches/conflicts.json handwritten flags against actual mixin methods.

Every conflict entry must carry a boolean handwritten field. A conflict entry is considered
handwritten when a mixin class in patches/src/main/java/.../mixin targets the same Mojang
class and method, either through an injection annotation `method = ...` or by declaring a
method with the same name and JVM descriptor as the conflict entry (Forge-added methods
implemented directly on the target class, e.g. LootTable#addPool). Mismatches fail the check.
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
ANNOTATION_RE = re.compile(r"@([A-Za-z_][\w.]*)")
MEMBER_RE = re.compile(
    r"(?P<anns>(?:__AT_\w+__\s*)*)"
    r"(?:public|protected|private)\s+"
    r"(?:(?:static|final|synchronized|abstract|native)\s+)*"
    r"(?:<[^>]+>\s+)?"
    r"(?P<ret>[A-Za-z_][\w.$]*(?:\s*<[^{};]*?>)?(?:\s*\[\s*\])*)\s+"
    r"(?P<name>[A-Za-z_]\w*)\s*\((?P<params>[^()]*)\)\s*(?:throws\s+[\w.,\s]+)?\{",
    re.S,
)
PRIMITIVE_DESC = {
    "void": "V",
    "boolean": "Z",
    "byte": "B",
    "char": "C",
    "short": "S",
    "int": "I",
    "long": "J",
    "float": "F",
    "double": "D",
}
JAVA_LANG = {
    "String", "Object", "Class", "Throwable", "Exception", "RuntimeException", "Iterable",
    "CharSequence", "Integer", "Boolean", "Float", "Double", "Long", "Short", "Byte",
    "Character", "Number", "Void",
}
INJECTOR_ANNOTATIONS = {
    "Shadow", "Unique", "Inject", "Redirect", "ModifyArg", "ModifyArgs", "ModifyConstant",
    "ModifyExpressionValue", "ModifyVariable", "ModifyReturnValue", "ModifyReceiver",
    "WrapOperation", "WrapWithCondition", "WrapMethod", "Accessor", "Invoker", "Overwrite",
    "Intrinsic", "Coerce",
}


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
        cm = re.search(r"(?:value\s*=\s*)?([\w.$]+)\.class", body)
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
            items = re.findall(r'\"([^\"]+)\"', m.group(1))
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


def strip_comments(text: str) -> str:
    text = re.sub(r"/\*.*?\*/", " ", text, flags=re.S)
    text = re.sub(r"//[^\n]*", " ", text)
    return text


def mark_annotations(text: str) -> str:
    out: list[str] = []
    i = 0
    n = len(text)
    while i < n:
        ch = text[i]
        if ch == "@" and (i == 0 or not (text[i - 1].isalnum() or text[i - 1] in "_$")):
            m = ANNOTATION_RE.match(text, i)
            if m:
                name = m.group(1).split(".")[-1]
                j = m.end()
                while j < n and text[j] in " \t\r\n":
                    j += 1
                if j < n and text[j] == "(":
                    depth = 0
                    k = j
                    while k < n:
                        if text[k] == "(":
                            depth += 1
                        elif text[k] == ")":
                            depth -= 1
                            if depth == 0:
                                k += 1
                                break
                        k += 1
                    j = k
                out.append(f" __AT_{name}__ ")
                i = j
                continue
        out.append(ch)
        i += 1
    return "".join(out)


def type_to_desc(java_type: str, imports: dict[str, str]) -> str:
    t = re.sub(r"\s+", "", java_type)
    while "<" in t:
        stripped = re.sub(r"<[^<>]*>", "", t)
        if stripped == t:
            break
        t = stripped
    dims = 0
    while t.endswith("[]"):
        dims += 1
        t = t[:-2]
    base = PRIMITIVE_DESC.get(t)
    if base is None:
        if "." in t:
            dotted = t
        elif t in imports:
            dotted = imports[t]
        elif t in JAVA_LANG:
            dotted = "java.lang." + t
        else:
            dotted = t
        base = "L" + dotted.replace(".", "/") + ";"
    return "[" * dims + base


def split_params(params: str) -> list[str]:
    out: list[str] = []
    depth = 0
    cur: list[str] = []
    for ch in params:
        if ch == "<":
            depth += 1
        elif ch == ">":
            depth -= 1
        if ch == "," and depth == 0:
            out.append("".join(cur))
            cur = []
        else:
            cur.append(ch)
    if "".join(cur).strip():
        out.append("".join(cur))
    return out


def declared_methods(text: str, imports: dict[str, str]) -> list[tuple[str, str]]:
    """Return (name, JVM descriptor) for unannotated methods declared in a mixin class."""
    prepared = mark_annotations(strip_comments(text))
    out: list[tuple[str, str]] = []
    for m in MEMBER_RE.finditer(prepared):
        anns = m.group("anns") or ""
        ann_names = set(re.findall(r"__AT_(\w+)__", anns))
        if ann_names & INJECTOR_ANNOTATIONS:
            continue
        name = m.group("name")
        if name.startswith("artynis$"):
            continue
        ret = type_to_desc(m.group("ret"), imports)
        desc_parts: list[str] = []
        ok = True
        for raw in split_params(m.group("params")):
            piece = raw.strip()
            if not piece:
                continue
            piece = re.sub(r"\bfinal\s+", "", piece).strip()
            piece = re.sub(r"@\w+(?:\([^)]*\))?\s*", "", piece).strip()
            if " " not in piece:
                ok = False
                break
            ptype, _pname = piece.rsplit(" ", 1)
            desc_parts.append(type_to_desc(ptype, imports))
        if not ok:
            continue
        out.append((name, "(" + "".join(desc_parts) + ")" + ret))
    return out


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

    # Collect mixin targets as (moj class slash, moj method name, optional desc)
    mixin_targets: list[tuple[str, str, str | None]] = []
    declared_targets: list[tuple[str, str, str]] = []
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
        imports: dict[str, str] = {}
        for m in IMPORT_RE.finditer(text):
            imports[m.group(2)] = m.group(1) + "." + m.group(2)
        declared = declared_methods(text, imports)
        for cls in classes:
            normalized = cls.replace(".", "/")
            for name, desc in specs:
                mixin_targets.append((normalized, name, desc))
            for name, desc in declared:
                declared_targets.append((normalized, name, desc))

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
        # Forge-added (non-obfuscated) methods keep their Mojang name as SRG name.
        if moj_name is None and not inter_name:
            moj_name = srg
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
        if i in expected_true:
            continue
        for cls, mname, mdesc in declared_targets:
            if cls == moj_cls and mname == moj_name and mdesc == desc:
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
