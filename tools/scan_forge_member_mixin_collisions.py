"""Task 32 inventory: Fabric @Accessor/@Invoker members colliding with Forge-added methods.

Scans every class in the Top-100 mod jars (and their external dependency jars) for @Mixin
classes, extracts @Accessor/@Invoker methods, and matches their generated method name +
descriptor against Forge-added methods recorded in patches/manifest.json.

Collisions are handled at runtime by MixinAutoAdapter's R7_FORGE_ADDED_MEMBER_SHADOW rule
(keep the Forge implementation, convert the accessor/invoker to @Shadow). Every collision is
also listed in the "review_return_value" section because the Forge method may compute a
different result than the field/private-method access the Fabric mod expected.
"""

from __future__ import annotations

import argparse
import json
import struct
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DEFAULT_OUT = ROOT / ".cache" / "analysis" / "task32_mixin_member_collisions.json"
MANIFEST = ROOT / "patches" / "manifest.json"

MIXIN_DESC = "Lorg/spongepowered/asm/mixin/Mixin;"
ACCESSOR_DESC = "Lorg/spongepowered/asm/mixin/gen/Accessor;"
INVOKER_DESC = "Lorg/spongepowered/asm/mixin/gen/Invoker;"


class _Reader:
    def __init__(self, data: bytes):
        self.data = data
        self.pos = 0

    def u1(self) -> int:
        v = self.data[self.pos]
        self.pos += 1
        return v

    def u2(self) -> int:
        v = struct.unpack_from(">H", self.data, self.pos)[0]
        self.pos += 2
        return v

    def u4(self) -> int:
        v = struct.unpack_from(">I", self.data, self.pos)[0]
        self.pos += 4
        return v

    def take(self, n: int) -> bytes:
        v = self.data[self.pos:self.pos + n]
        self.pos += n
        return v


def parse_class(data: bytes) -> dict:
    r = _Reader(data)
    if r.u4() != 0xCAFEBABE:
        raise ValueError("not a class file")
    r.u2()
    r.u2()
    cp_count = r.u2()
    cp: list[object] = [None] * cp_count
    i = 1
    while i < cp_count:
        tag = r.u1()
        if tag == 1:
            length = r.u2()
            cp[i] = r.take(length).decode("utf-8", errors="replace")
        elif tag in (3, 4):
            r.u4()
        elif tag in (5, 6):
            r.u4()
            r.u4()
            i += 1
        elif tag in (7, 8, 16, 19, 20):
            r.u2()
        elif tag in (9, 10, 11, 12, 17, 18):
            r.u4()
        elif tag == 15:
            r.u1()
            r.u2()
        else:
            raise ValueError(f"unknown constant pool tag {tag}")
        i += 1

    def utf8(idx: int) -> str:
        if 0 < idx < len(cp) and isinstance(cp[idx], str):
            return cp[idx]
        return ""

    r.u2()  # access flags
    this_idx = r.u2()
    r.u2()  # super
    for _ in range(r.u2()):
        r.u2()

    def parse_annotations(reader: _Reader) -> list[dict]:
        out = []
        for _ in range(reader.u2()):
            out.append(parse_annotation(reader))
        return out

    def parse_element_value(reader: _Reader):
        tag = chr(reader.u1())
        if tag in "BCDFIJSZ":
            return utf8(reader.u2())
        if tag == "s":
            return utf8(reader.u2())
        if tag == "e":
            reader.u2()
            return utf8(reader.u2())
        if tag == "c":
            return utf8(reader.u2())
        if tag == "@":
            return parse_annotation(reader)
        if tag == "[":
            return [parse_element_value(reader) for _ in range(reader.u2())]
        raise ValueError(f"unknown annotation element tag {tag!r}")

    def parse_annotation(reader: _Reader) -> dict:
        type_desc = utf8(reader.u2())
        values = {}
        for _ in range(reader.u2()):
            name = utf8(reader.u2())
            values[name] = parse_element_value(reader)
        return {"type": type_desc, "values": values}

    def parse_attrs(reader: _Reader, ann_sink: list[dict]):
        for _ in range(reader.u2()):
            attr_name = utf8(reader.u2())
            length = reader.u4()
            body = reader.take(length)
            if attr_name in ("RuntimeVisibleAnnotations", "RuntimeInvisibleAnnotations"):
                ar = _Reader(body)
                ann_sink.extend(parse_annotations(ar))

    class_anns: list[dict] = []
    for _ in range(r.u2()):  # fields
        r.u2()
        r.u2()
        r.u2()
        sink: list[dict] = []
        parse_attrs(r, sink)

    methods = []
    for _ in range(r.u2()):
        access = r.u2()
        name = utf8(r.u2())
        desc = utf8(r.u2())
        sink = []
        parse_attrs(r, sink)
        methods.append({"name": name, "desc": desc, "access": access, "annotations": sink})

    parse_attrs(r, class_anns)

    this_name = ""
    if 0 < this_idx < len(cp):
        # cp[this_idx] for tag 7 is not stored; re-read is unnecessary for our purposes
        pass
    return {"methods": methods, "annotations": class_anns, "this_idx": this_idx, "cp": cp}


def class_internal_name(parsed: dict) -> str:
    # For tag 7 entries we stored nothing; resolve through a second lightweight pass is complex.
    # Instead the scanner passes the zip entry name (which equals the internal name) to the caller.
    return ""


def parse_class_with_name(data: bytes, entry_name: str) -> dict:
    parsed = parse_class(data)
    parsed["name"] = entry_name[:-6] if entry_name.endswith(".class") else entry_name
    return parsed


def load_forge_added(manifest_path: Path) -> tuple[dict[tuple[str, str, str], dict], dict[str, dict]]:
    root = json.loads(manifest_path.read_text(encoding="utf-8"))
    by_key: dict[tuple[str, str, str], dict] = {}
    by_class: dict[str, dict] = {}
    for cls in root.get("classes", []):
        inter = cls.get("inter", "")
        by_class[inter] = cls
        for method in cls.get("methods", []):
            if method.get("action") != "add":
                continue
            name = method.get("inter", "")
            if name in ("<init>", "<clinit>"):
                continue
            key = (inter, name, method.get("desc_inter", ""))
            by_key[key] = {
                "class_moj": cls.get("moj", ""),
                "class_inter": inter,
                "method": name,
                "desc_inter": method.get("desc_inter", ""),
                "kind": method.get("kind", ""),
                "source": method.get("source", ""),
                "hunk_ids": method.get("hunk_ids", []),
            }
    return by_key, by_class


def mixin_targets(class_anns: list[dict]) -> list[str]:
    targets: list[str] = []
    for ann in class_anns:
        if ann.get("type") != MIXIN_DESC:
            continue
        values = ann.get("values", {})
        for v in values.get("value", []) or []:
            if isinstance(v, str):
                if v.startswith("L") and v.endswith(";"):
                    targets.append(v[1:-1])
                else:
                    targets.append(v.replace(".", "/"))
        raw_targets = values.get("targets", [])
        if isinstance(raw_targets, str):
            raw_targets = [raw_targets]
        for v in raw_targets or []:
            if isinstance(v, str):
                targets.append(v.replace(".", "/"))
    return list(dict.fromkeys(targets))


def scan_jar(jar_path: Path, source: str, forge_added: dict, by_class: dict) -> dict:
    stats = {"jars": 1, "classes": 0, "mixins": 0, "accessors": 0, "invokers": 0}
    collisions = []
    try:
        zf = zipfile.ZipFile(jar_path)
    except zipfile.BadZipFile:
        return {"stats": stats, "collisions": collisions, "errors": [f"bad zip: {jar_path.name}"]}
    errors = []
    with zf:
        for info in zf.infolist():
            name = info.filename
            if not name.endswith(".class") or name.endswith("/module-info.class"):
                continue
            try:
                raw = zf.read(info)
            except Exception as exc:  # noqa: BLE001 - report unreadable entries
                errors.append(f"{name}: {exc}")
                continue
            if b"org/spongepowered/asm/mixin" not in raw and b"Accessor" not in raw and b"Invoker" not in raw:
                stats["classes"] += 1
                continue
            try:
                parsed = parse_class_with_name(raw, name)
            except Exception as exc:  # noqa: BLE001 - report unparseable classes
                errors.append(f"{name}: {exc}")
                continue
            stats["classes"] += 1
            targets = mixin_targets(parsed["annotations"])
            if not targets:
                continue
            stats["mixins"] += 1
            for mn in parsed["methods"]:
                for ann in mn["annotations"]:
                    atype = ann.get("type")
                    if atype not in (ACCESSOR_DESC, INVOKER_DESC):
                        continue
                    if atype == ACCESSOR_DESC:
                        stats["accessors"] += 1
                    else:
                        stats["invokers"] += 1
                    key_name = mn["name"]
                    key_desc = mn["desc"]
                    for target in targets:
                        forge = forge_added.get((target, key_name, key_desc))
                        if forge is None:
                            continue
                        kind = "@Accessor" if atype == ACCESSOR_DESC else "@Invoker"
                        collisions.append({
                            "source": source,
                            "jar": jar_path.name,
                            "mixin_class": parsed["name"].replace("/", "."),
                            "annotation": kind,
                            "annotation_value": ann.get("values", {}).get("value", ""),
                            "member_name": key_name,
                            "member_desc": key_desc,
                            "target_class_inter": target,
                            "target_class_moj": forge["class_moj"],
                            "forge_member": forge["method"] + forge["desc_inter"],
                            "forge_kind": forge["kind"],
                            "forge_source": forge["source"],
                            "forge_hunk_ids": forge["hunk_ids"],
                            "decision": "R7_FORGE_ADDED_MEMBER_SHADOW: keep Forge implementation; @Accessor/@Invoker converted to @Shadow",
                            "review_return_value": True,
                        })
    return {"stats": stats, "collisions": collisions, "errors": errors}


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--mods-dir", default=str(ROOT / ".cache" / "mods"))
    parser.add_argument("--deps-dir", default=str(ROOT / ".cache" / "mods-deps"))
    parser.add_argument("--manifest", default=str(MANIFEST))
    parser.add_argument("--out", default=str(DEFAULT_OUT))
    args = parser.parse_args()

    forge_added, by_class = load_forge_added(Path(args.manifest))
    scan_dirs = [
        ("top100", Path(args.mods_dir)),
        ("external_deps", Path(args.deps_dir)),
    ]
    totals = {"jars": 0, "classes": 0, "mixins": 0, "accessors": 0, "invokers": 0}
    collisions = []
    errors = []
    scanned_jars = []
    for source, directory in scan_dirs:
        if not directory.is_dir():
            continue
        for jar in sorted(directory.glob("*.jar")):
            res = scan_jar(jar, source, forge_added, by_class)
            scanned_jars.append({"source": source, "jar": jar.name})
            for k in totals:
                totals[k] += res["stats"][k]
            collisions.extend(res["collisions"])
            errors.extend(f"{jar.name}: {e}" for e in res["errors"])

    report = {
        "schema": 1,
        "forge_added_methods": len(forge_added),
        "manifest_classes": len(by_class),
        "scanned_jars": scanned_jars,
        "totals": totals,
        "collision_count": len(collisions),
        "collisions": collisions,
        "review_return_value": [
            c for c in collisions if c.get("review_return_value")
        ],
        "errors": errors,
    }
    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")
    lines = [
        "=== Task 32 @Accessor/@Invoker vs Forge-added method inventory ===",
        f"jars={totals['jars']} classes={totals['classes']} mixins={totals['mixins']} "
        f"accessors={totals['accessors']} invokers={totals['invokers']} collisions={len(collisions)}",
    ]
    for c in collisions:
        lines.append(
            f"[{c['source']}] {c['jar']} :: {c['mixin_class']} {c['annotation']}({c['annotation_value']!r}) "
            f"{c['member_name']}{c['member_desc']} -> Forge-added {c['target_class_inter']}#{c['forge_member']} "
            f"| {c['decision']} | hunk_ids={','.join(c['forge_hunk_ids'])}"
        )
    text = "\n".join(lines) + "\n"
    out.with_suffix(".txt").write_text(text, encoding="utf-8")
    print(text)
    if errors:
        print(f"WARN: {len(errors)} scan errors; see JSON", flush=True)


if __name__ == "__main__":
    main()
