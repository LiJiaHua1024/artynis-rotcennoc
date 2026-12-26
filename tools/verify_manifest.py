"""Independent verifier for patches/manifest.json and patches/conflicts.json (Task 02 + D17).

Written in pure Python with a standalone JVM .class binary reader and standalone unified-diff parser
(zero shared code with ManifestGenerator.java or ASM) to independently verify that:
  1. Every one of the 662 Forge 47.4.32 patch files and 1,938 hunks has a valid attribution.
  2. Every non-source_only attribution resolves to a real entry in manifest.json and in Forge/vanilla bytecode.
  3. Every source_only attribution genuinely contains no executable bytecode change.
  4. All actions strictly belong to {"replace", "add", "conflict"}.
  5. All 457 Access Transformer entries match ats/accesstransformer.cfg verbatim.
  6. All 8 added classes, 5 non-anonymous superclass changes, 10 changed-descriptor fields,
     and all active conflicts (including D16 Fabric Loader methods) align across both files.
  7. When launch_transforms is present (or --require-launch-transforms is passed), independently
     verifies D17 coremods (from forge-universal.jar::META-INF/coremods.json), RuntimeEnumExtender
     enums, ObjectHolderDefinalize classes + field counts, and CapabilityTokenSubclass classes.
"""

from __future__ import annotations

import argparse
import json
import re
import struct
import sys
import zipfile
from dataclasses import dataclass
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
USERDEV_JAR = CACHE / "downloads" / "forge-1.20.1-47.4.32-userdev.jar"
UNIVERSAL_JAR = CACHE / "downloads" / "forge-1.20.1-47.4.32-universal.jar"
FORGE_CLIENT_JAR = CACHE / "forge-client" / "libraries" / "net" / "minecraftforge" / "forge" / "1.20.1-47.4.32" / "forge-1.20.1-47.4.32-client.jar"
VANILLA_CLIENT_JAR = CACHE / "forge-client" / "libraries" / "net" / "minecraft" / "client" / "1.20.1-20230612.114412" / "client-1.20.1-20230612.114412-srg.jar"
VANILLA_SERVER_JAR = CACHE / "forge-server" / "libraries" / "net" / "minecraft" / "server" / "1.20.1-20230612.114412" / "server-1.20.1-20230612.114412-srg.jar"
MANIFEST_PATH = ROOT / "patches" / "manifest.json"
CONFLICTS_PATH = ROOT / "patches" / "conflicts.json"

ALLOWED_ACTIONS = {"replace", "add", "conflict"}
HUNK_RE = re.compile(r"^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@")
PARAM_RE = re.compile(r"\bp_\d+_\b")

ACC_PUBLIC = 0x0001
ACC_STATIC = 0x0008
ACC_FINAL = 0x0010
ACC_ENUM = 0x4000
PSF_MASK = ACC_PUBLIC | ACC_STATIC | ACC_FINAL


# ==================== STANDALONE JVM .CLASS READER ====================

@dataclass
class ClassInfo:
    access: int
    name: str
    super_name: str | None
    interfaces: list[str]
    fields: dict[str, tuple[int, str]]   # name -> (access, desc)
    methods: set[str]                    # name + desc


def parse_class_bytes(data: bytes) -> ClassInfo:
    pos = 0
    magic, _minor, _major, cp_count = struct.unpack_from(">IHHH", data, pos)
    if magic != 0xCAFEBABE:
        raise ValueError("Invalid class magic")
    pos += 10

    cp: list[object] = [None] * cp_count
    i = 1
    while i < cp_count:
        tag = data[pos]
        pos += 1
        if tag == 1:  # Utf8
            length, = struct.unpack_from(">H", data, pos)
            pos += 2
            cp[i] = data[pos : pos + length].decode("utf-8", errors="replace")
            pos += length
        elif tag in (3, 4):  # Int, Float
            pos += 4
        elif tag in (5, 6):  # Long, Double (takes 2 slots)
            pos += 8
            i += 1
        elif tag in (7, 8, 16, 19, 20):  # Class, String, MethodType, Module, Package
            idx, = struct.unpack_from(">H", data, pos)
            pos += 2
            cp[i] = idx
        elif tag in (9, 10, 11, 12, 17, 18):  # Refs, NameAndType, Dynamic, InvokeDynamic
            pos += 4
        elif tag == 15:  # MethodHandle
            pos += 3
        else:
            raise ValueError(f"Unknown constant pool tag {tag} at offset {pos - 1}")
        i += 1

    def class_name(idx: int) -> str | None:
        if idx == 0:
            return None
        utf_idx = cp[idx]
        return str(cp[utf_idx]) if isinstance(utf_idx, int) else None

    access, this_cls, super_cls, iface_cnt = struct.unpack_from(">HHHH", data, pos)
    pos += 8
    interfaces = []
    for _ in range(iface_cnt):
        idx, = struct.unpack_from(">H", data, pos)
        pos += 2
        nm = class_name(idx)
        if nm:
            interfaces.append(nm)

    def read_members() -> list[tuple[int, str, str]]:
        nonlocal pos
        cnt, = struct.unpack_from(">H", data, pos)
        pos += 2
        out = []
        for _ in range(cnt):
            acc, name_idx, desc_idx, attr_cnt = struct.unpack_from(">HHHH", data, pos)
            pos += 8
            out.append((acc, str(cp[name_idx]), str(cp[desc_idx])))
            for _ in range(attr_cnt):
                _aname, alen = struct.unpack_from(">HI", data, pos)
                pos += 6 + alen
        return out

    fields = {n: (a, d) for a, n, d in read_members()}
    methods = {n + d for _a, n, d in read_members()}
    return ClassInfo(access, class_name(this_cls) or "", class_name(super_cls), interfaces, fields, methods)


def is_anon_class(internal_name: str) -> bool:
    idx = internal_name.rfind("$")
    return idx >= 0 and idx + 1 < len(internal_name) and internal_name[idx + 1 :].isdigit()


def verify_source_only_hunk(deleted: list[str], added: list[str]) -> bool:
    non_blank = [l.strip() for l in deleted + added if l.strip()]
    if not non_blank:
        return True
    if all(
        t.startswith(("import ", "package ", "@", "//", "/*", "*"))
        or t.endswith("*/")
        or t in ("{", "}")
        for t in non_blank
    ):
        return True
    if len(deleted) == len(added) and deleted:
        if all(
            PARAM_RE.sub("PARAM", d).strip() == PARAM_RE.sub("PARAM", a).strip()
            for d, a in zip(deleted, added)
        ):
            return True
    return False


def verify_launch_transforms(
    manifest: dict,
    vanilla_cls: dict[str, ClassInfo],
    forge_cls: dict[str, ClassInfo],
    errors: list[str],
) -> tuple[int, int, int, int]:
    lt = manifest.get("launch_transforms")
    if not isinstance(lt, dict):
        errors.append("Missing launch_transforms section in manifest.json (D17)")
        return (0, 0, 0, 0)

    # 1. Coremods from forge-universal.jar::META-INF/coremods.json
    with zipfile.ZipFile(UNIVERSAL_JAR, "r") as uzf:
        expected_cm = json.loads(uzf.read("META-INF/coremods.json").decode("utf-8"))
        # Independently extract targets from coremods/field_to_method.js & coremods/finalize_spawn_targets.json
        ftm_js = uzf.read("coremods/field_to_method.js").decode("utf-8")
        expected_ftm_targets = sorted(
            m.replace(".", "/")
            for m in re.findall(r"'name'\s*:\s*'([a-zA-Z0-9_.$]+)'", ftm_js)
        )
        expected_mr_targets = sorted(json.loads(uzf.read("coremods/finalize_spawn_targets.json").decode("utf-8")))
        univ_cls: dict[str, ClassInfo] = {}
        for n in uzf.namelist():
            if n.endswith(".class"):
                univ_cls[n[:-6]] = parse_class_bytes(uzf.read(n))

    manifest_cms = lt.get("coremods", [])
    manifest_cm_map = {c["id"]: c for c in manifest_cms}
    if set(manifest_cm_map.keys()) != set(expected_cm.keys()):
        errors.append(f"Coremod scripts mismatch: expected={sorted(expected_cm.keys())}, manifest={sorted(manifest_cm_map.keys())}")
    for cm_id, cm in manifest_cm_map.items():
        if cm.get("action") not in ALLOWED_ACTIONS:
            errors.append(f"Invalid action on coremod {cm_id}: {cm.get('action')}")
        if cm.get("script") != expected_cm.get(cm_id):
            errors.append(f"Coremod {cm_id} script mismatch: expected={expected_cm.get(cm_id)}, manifest={cm.get('script')}")
    if "field_to_method" in manifest_cm_map:
        got_ftm = sorted(t["moj"] for t in manifest_cm_map["field_to_method"].get("targets", []))
        if got_ftm != expected_ftm_targets:
            errors.append(f"field_to_method targets mismatch: expected={expected_ftm_targets}, got={got_ftm}")
    if "method_redirector" in manifest_cm_map:
        got_mr = sorted(t["moj"] for t in manifest_cm_map["method_redirector"].get("targets", []))
        if got_mr != expected_mr_targets:
            errors.append(f"method_redirector targets mismatch: expected={expected_mr_targets}, got={got_mr}")

    # 2. RuntimeEnumExtender: independently scan every enum implementing IExtensibleEnum in Forge bytecode
    expected_enums = sorted(
        k for k, ci in forge_cls.items()
        if (ci.access & ACC_ENUM) != 0 and "net/minecraftforge/common/IExtensibleEnum" in ci.interfaces
    )
    manifest_enums = lt.get("runtime_enum_extender", [])
    for e in manifest_enums:
        if e.get("action") not in ALLOWED_ACTIONS:
            errors.append(f"Invalid action on runtime_enum_extender {e.get('moj')}: {e.get('action')}")
    got_enums = sorted(e["moj"] for e in manifest_enums)
    if got_enums != expected_enums:
        errors.append(f"RuntimeEnumExtender mismatch: bytecode={expected_enums}, manifest={got_enums}")

    # 3. ObjectHolderDefinalize: check vanilla classes & field counts + Forge ConditionalRecipe
    expected_vanilla_oh = {
        "net/minecraft/world/level/block/Blocks",
        "net/minecraft/world/item/Items",
        "net/minecraft/world/item/enchantment/Enchantments",
        "net/minecraft/world/effect/MobEffects",
        "net/minecraft/core/particles/ParticleTypes",
        "net/minecraft/sounds/SoundEvents",
    }
    manifest_oh = lt.get("object_holder_definalize", [])
    got_vanilla_oh = set()
    got_forge_oh = set()
    for oh in manifest_oh:
        if oh.get("action") not in ALLOWED_ACTIONS:
            errors.append(f"Invalid action on object_holder_definalize {oh.get('moj')}: {oh.get('action')}")
        if oh.get("scope") == "vanilla":
            got_vanilla_oh.add(oh["moj"])
            ci = forge_cls.get(oh["moj"]) or vanilla_cls.get(oh["moj"])
            if ci is not None:
                expected_cnt = sum(1 for acc, desc in ci.fields.values() if (acc & PSF_MASK) == PSF_MASK and desc.startswith("L"))
                if oh.get("field_count") != expected_cnt:
                    errors.append(f"ObjectHolderDefinalize field count mismatch on {oh['moj']}: expected={expected_cnt}, got={oh.get('field_count')}")
        else:
            got_forge_oh.add(oh["moj"])
    if got_vanilla_oh != expected_vanilla_oh:
        errors.append(f"ObjectHolderDefinalize vanilla classes mismatch: expected={sorted(expected_vanilla_oh)}, got={sorted(got_vanilla_oh)}")
    if "net/minecraftforge/common/crafting/ConditionalRecipe" not in got_forge_oh:
        errors.append(f"ObjectHolderDefinalize missing Forge ConditionalRecipe: got={sorted(got_forge_oh)}")

    # 4. CapabilityTokenSubclass: independently scan universal jar for CapabilityToken + all subclasses
    expected_cap = sorted(
        k for k, ci in univ_cls.items()
        if k == "net/minecraftforge/common/capabilities/CapabilityToken"
        or ci.super_name == "net/minecraftforge/common/capabilities/CapabilityToken"
    )
    manifest_cap = lt.get("capability_token_subclass", [])
    for ct in manifest_cap:
        if ct.get("action") not in ALLOWED_ACTIONS:
            errors.append(f"Invalid action on capability_token_subclass {ct.get('moj')}: {ct.get('action')}")
    got_cap = sorted(ct["moj"] for ct in manifest_cap)
    if got_cap != expected_cap:
        errors.append(f"CapabilityTokenSubclass mismatch: bytecode={expected_cap}, manifest={got_cap}")

    return (len(manifest_cms), len(manifest_enums), len(manifest_oh), len(manifest_cap))


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--require-launch-transforms", action=argparse.BooleanOptionalAction, default=True)
    args = parser.parse_args()

    errors: list[str] = []

    manifest = json.loads(MANIFEST_PATH.read_text(encoding="utf-8"))
    conflicts = json.loads(CONFLICTS_PATH.read_text(encoding="utf-8"))

    # 1. Independently parse all 662 patch files and 1,938 hunks + 457 AT rules from userdev.jar
    parsed_hunks: dict[str, dict] = {}
    patch_file_count = 0
    expected_ats: list[str] = []

    with zipfile.ZipFile(USERDEV_JAR, "r") as ud:
        at_text = ud.read("ats/accesstransformer.cfg").decode("utf-8")
        for line in at_text.splitlines():
            clean = line.split("#", 1)[0].strip()
            if clean:
                expected_ats.append(clean)

        for name in sorted(ud.namelist()):
            if not (name.startswith("patches/") and name.endswith(".java.patch")):
                continue
            patch_file_count += 1
            text = ud.read(name).decode("utf-8", errors="replace")
            lines = text.splitlines()
            idx = 0
            hunk_no = 0
            while idx < len(lines):
                m = HUNK_RE.match(lines[idx])
                if not m:
                    idx += 1
                    continue
                hunk_no += 1
                old_start = int(m.group(1))
                old_count = int(m.group(2)) if m.group(2) is not None else 1
                new_start = int(m.group(3))
                new_count = int(m.group(4)) if m.group(4) is not None else 1
                idx += 1
                added: list[str] = []
                deleted: list[str] = []
                while idx < len(lines) and not lines[idx].startswith("@@ ") and not lines[idx].startswith("--- "):
                    l = lines[idx]
                    if l.startswith("+"):
                        added.append(l[1:])
                    elif l.startswith("-"):
                        deleted.append(l[1:])
                    idx += 1
                hid = f"{name}#{hunk_no}"
                parsed_hunks[hid] = {
                    "patch_file": name,
                    "hunk_index": hunk_no,
                    "old_start": old_start,
                    "old_count": old_count,
                    "new_start": new_start,
                    "new_count": new_count,
                    "add_only": bool(added) and not bool(deleted),
                    "added": added,
                    "deleted": deleted,
                }

    if patch_file_count != 662:
        errors.append(f"Expected 662 patch files in userdev.jar, got {patch_file_count}")
    if len(parsed_hunks) != 1938:
        errors.append(f"Expected 1938 hunks in userdev.jar, got {len(parsed_hunks)}")

    # 2. Verify manifest hunks 1:1 with parsed_hunks
    manifest_hunks = manifest.get("hunks", [])
    seen_hunk_ids: set[str] = set()

    added_classes_by_inter = {c["inter"]: c for c in manifest.get("added_classes", [])}
    classes_by_inter = {c["inter"]: c for c in manifest.get("classes", [])}
    modified_methods_by_key: dict[str, dict] = {}
    added_methods_by_key: dict[str, dict] = {}
    added_fields_by_key: dict[str, dict] = {}
    changed_fields_by_key: dict[str, dict] = {}
    added_ifaces_by_key: dict[str, dict] = {}
    super_changes_by_inter: dict[str, dict] = {}

    for c in manifest.get("added_classes", []):
        if c.get("action") not in ALLOWED_ACTIONS:
            errors.append(f"Invalid action on added_class {c.get('moj')}: {c.get('action')}")

    for c in manifest.get("classes", []):
        inter = c["inter"]
        if "super_change" in c:
            sc = c["super_change"]
            if sc.get("action") not in ALLOWED_ACTIONS:
                errors.append(f"Invalid action on super_change {inter}: {sc.get('action')}")
            super_changes_by_inter[inter] = sc
        for iface in c.get("added_interfaces", []):
            if iface.get("action") not in ALLOWED_ACTIONS:
                errors.append(f"Invalid action on added_interface {inter}: {iface.get('action')}")
            added_ifaces_by_key[f"{inter}->{iface['inter']}"] = iface
        for fld in c.get("added_fields", []):
            if fld.get("action") not in ALLOWED_ACTIONS:
                errors.append(f"Invalid action on added_field {inter}.{fld['inter']}: {fld.get('action')}")
            added_fields_by_key[f"{inter}.{fld['inter']}:{fld['desc_inter']}"] = fld
        for fld in c.get("changed_fields", []):
            if fld.get("action") not in ALLOWED_ACTIONS:
                errors.append(f"Invalid action on changed_field {inter}.{fld['inter']}: {fld.get('action')}")
            changed_fields_by_key[f"{inter}.{fld['inter']}"] = fld
        for m in c.get("methods", []):
            act = m.get("action")
            if act not in ALLOWED_ACTIONS:
                errors.append(f"Invalid action on method {inter}#{m['inter']}{m['desc_inter']}: {act}")
            mkey = f"{inter}#{m['inter']}{m['desc_inter']}"
            if act == "add":
                added_methods_by_key[mkey] = m
            else:
                modified_methods_by_key[mkey] = m
        for wm in c.get("widened_methods", []):
            if wm.get("action") not in ALLOWED_ACTIONS:
                errors.append(f"Invalid action on widened_method {inter}#{wm['inter']}{wm['desc_inter']}: {wm.get('action')}")
        for wf in c.get("widened_fields", []):
            if wf.get("action") not in ALLOWED_ACTIONS:
                errors.append(f"Invalid action on widened_field {inter}.{wf['inter']}: {wf.get('action')}")

    source_only_count = 0
    for h in manifest_hunks:
        hid = h["id"]
        if hid in seen_hunk_ids:
            errors.append(f"Duplicate hunk id in manifest: {hid}")
            continue
        seen_hunk_ids.add(hid)
        ref_h = parsed_hunks.get(hid)
        if ref_h is None:
            errors.append(f"Manifest contains unknown hunk id: {hid}")
            continue
        for field in ("old_start", "old_count", "new_start", "new_count", "add_only"):
            if h.get(field) != ref_h[field]:
                errors.append(f"Hunk {hid} mismatch on {field}: manifest={h.get(field)} parsed={ref_h[field]}")
        owners = h.get("owners", [])
        if not owners:
            errors.append(f"Hunk {hid} has NO owners")
            continue
        for own in owners:
            kind = own.get("kind")
            ref = own.get("ref")
            if kind == "modified_method":
                if ref not in modified_methods_by_key:
                    errors.append(f"Hunk {hid} references missing modified_method {ref}")
            elif kind == "added_method":
                if ref not in added_methods_by_key and ref not in modified_methods_by_key:
                    errors.append(f"Hunk {hid} references missing added_method {ref}")
            elif kind == "added_field":
                if ref not in added_fields_by_key:
                    errors.append(f"Hunk {hid} references missing added_field {ref}")
            elif kind == "changed_field":
                if ref not in changed_fields_by_key:
                    errors.append(f"Hunk {hid} references missing changed_field {ref}")
            elif kind == "super_change":
                if ref not in super_changes_by_inter:
                    errors.append(f"Hunk {hid} references missing super_change {ref}")
            elif kind == "added_interface":
                if ref not in added_ifaces_by_key:
                    errors.append(f"Hunk {hid} references missing added_interface {ref}")
            elif kind == "added_class":
                if ref not in added_classes_by_inter:
                    errors.append(f"Hunk {hid} references missing added_class {ref}")
            elif kind == "class_header_or_access":
                cls_ref = ref.split(".", 1)[0]
                if cls_ref not in classes_by_inter:
                    errors.append(f"Hunk {hid} references missing class_header_or_access {ref}")
            elif kind == "source_only":
                source_only_count += 1
                if not verify_source_only_hunk(ref_h["deleted"], ref_h["added"]):
                    errors.append(f"Hunk {hid} marked source_only but contains non-trivial code changes")
            else:
                errors.append(f"Hunk {hid} has unknown owner kind: {kind}")

    missing_hunks = set(parsed_hunks.keys()) - seen_hunk_ids
    if missing_hunks:
        errors.append(f"{len(missing_hunks)} hunks missing from manifest, e.g. {sorted(missing_hunks)[:5]}")

    # 3. Verify all 457 Access Transformer entries
    manifest_ats = manifest.get("access_transformers", [])
    manifest_at_raws = [a["raw"] for a in manifest_ats]
    if manifest_at_raws != expected_ats:
        errors.append(f"AT mismatch: expected {len(expected_ats)} entries, manifest has {len(manifest_at_raws)}")
    for a in manifest_ats:
        if a.get("action") not in ALLOWED_ACTIONS:
            errors.append(f"Invalid action on AT {a.get('raw')}: {a.get('action')}")

    # 4. Independently inspect Forge vs Vanilla .class binaries
    vanilla_cls: dict[str, ClassInfo] = {}
    for vjar in (VANILLA_CLIENT_JAR, VANILLA_SERVER_JAR):
        with zipfile.ZipFile(vjar, "r") as zf:
            for n in zf.namelist():
                if n.endswith(".class"):
                    internal = n[:-6]
                    if internal not in vanilla_cls:
                        vanilla_cls[internal] = parse_class_bytes(zf.read(n))

    forge_cls: dict[str, ClassInfo] = {}
    with zipfile.ZipFile(FORGE_CLIENT_JAR, "r") as zf:
        for n in zf.namelist():
            if n.endswith(".class"):
                forge_cls[n[:-6]] = parse_class_bytes(zf.read(n))

    # 4a. Added classes
    expected_added_classes = sorted(set(forge_cls.keys()) - set(vanilla_cls.keys()))
    manifest_added_moj = sorted(c["moj"] for c in manifest.get("added_classes", []))
    if manifest_added_moj != expected_added_classes:
        errors.append(f"Added classes mismatch: bytecode={expected_added_classes} manifest={manifest_added_moj}")

    # 4b. Non-anonymous superclass changes & changed-descriptor fields
    expected_super_moj = sorted(
        k for k, f in forge_cls.items()
        if k in vanilla_cls and not is_anon_class(k) and f.super_name != vanilla_cls[k].super_name
    )
    manifest_super_moj = sorted(c["moj"] for c in manifest.get("classes", []) if "super_change" in c)
    if manifest_super_moj != expected_super_moj:
        errors.append(f"Superclass changes mismatch: bytecode={expected_super_moj} manifest={manifest_super_moj}")

    expected_changed_fields: set[str] = set()
    for k, f in forge_cls.items():
        v = vanilla_cls.get(k)
        if not v:
            continue
        for fname, (_facc, fdesc) in f.fields.items():
            if fname in v.fields and v.fields[fname][1] != fdesc:
                expected_changed_fields.add(f"{k}.{fname}")
    manifest_changed_fields = {
        f"{c['moj']}.{cf['srg']}"
        for c in manifest.get("classes", [])
        for cf in c.get("changed_fields", [])
    }
    if manifest_changed_fields != expected_changed_fields:
        errors.append(f"Changed fields mismatch: bytecode={sorted(expected_changed_fields)} manifest={sorted(manifest_changed_fields)}")

    # 4c. Verify every manifest method/field exists in Forge or (for coremod-only) vanilla bytecode
    for c in manifest.get("classes", []):
        f = forge_cls.get(c["moj"])
        v = vanilla_cls.get(c["moj"])
        if f is None and v is None:
            errors.append(f"Manifest class missing in both Forge and vanilla jars: {c['moj']}")
            continue
        for m in c.get("methods", []):
            sig = m["srg"] + m["desc_moj"]
            src = m.get("source", "patch")
            if src == "coremod":
                owner_ci = v or f
            else:
                owner_ci = f
            if owner_ci is None or sig not in owner_ci.methods:
                errors.append(f"Manifest method missing in bytecode ({src}): {c['moj']}#{sig}")
        for fld in c.get("added_fields", []):
            if f is None or fld["srg"] not in f.fields:
                errors.append(f"Manifest added_field missing in Forge bytecode: {c['moj']}.{fld['srg']}")

    # 5. Cross-check conflicts.json against manifest.json & D16
    conflict_list = conflicts.get("conflicts", [])
    active_conflict_keys = {c["method_inter"] for c in conflict_list if c.get("active")}
    manifest_conflict_keys = {k for k, m in modified_methods_by_key.items() if m["action"] == "conflict"}
    if active_conflict_keys != manifest_conflict_keys:
        only_c = sorted(active_conflict_keys - manifest_conflict_keys)
        only_m = sorted(manifest_conflict_keys - active_conflict_keys)
        errors.append(f"Active conflict mismatch: only_in_conflicts={only_c[:5]}, only_in_manifest={only_m[:5]}")

    d16_moj_expected = {
        ("net/minecraft/client/Minecraft", "<init>"),
        ("net/minecraft/server/Main", "main"),
        ("net/minecraft/client/ClientBrandRetriever", "getClientModName"),
        ("net/minecraft/server/MinecraftServer", "getServerModName"),
    }
    active_moj_pairs = {(c["moj_class"], c["srg_method"]) for c in conflict_list if c.get("active")}
    missing_d16 = d16_moj_expected - active_moj_pairs
    if missing_d16:
        errors.append(f"Missing D16 Fabric Loader methods in active conflicts: {sorted(missing_d16)}")

    # 6. D17 Launch Transforms verification (when present or required)
    lt_counts = None
    if args.require_launch_transforms or "launch_transforms" in manifest:
        lt_counts = verify_launch_transforms(manifest, vanilla_cls, forge_cls, errors)

    print("=== INDEPENDENT MANIFEST VERIFICATION (CRITERION 1) ===")
    print(f"  Patch files verified:       {patch_file_count} / 662")
    print(f"  Hunks verified (1:1):       {len(seen_hunk_ids)} / {len(parsed_hunks)} (source_only={source_only_count})")
    print(f"  Access transformers:        {len(manifest_ats)} / {len(expected_ats)}")
    print(f"  Added classes:              {len(manifest_added_moj)} / {len(expected_added_classes)}")
    print(f"  Superclass changes:         {len(manifest_super_moj)} / {len(expected_super_moj)}")
    print(f"  Changed-descriptor fields:  {len(manifest_changed_fields)} / {len(expected_changed_fields)}")
    print(f"  Modified vanilla methods:   {len(modified_methods_by_key)} (replace={sum(1 for m in modified_methods_by_key.values() if m['action']=='replace')}, conflict={len(manifest_conflict_keys)})")
    print(f"  Added Forge methods:        {len(added_methods_by_key)}")
    print(f"  Conflicts entries:          {len(conflict_list)} (active={len(active_conflict_keys)}, render_only={sum(1 for c in conflict_list if c.get('render_only'))})")
    if lt_counts is not None:
        print(f"  D17 launch transforms:      coremods={lt_counts[0]}, enums={lt_counts[1]}, objectHolders={lt_counts[2]}, capTokens={lt_counts[3]}")
    print(f"  Errors:                     {len(errors)}")

    if errors:
        for e in errors[:30]:
            print(f"  [FAIL] {e}")
        sys.exit(1)
    print("  [PASS] Criterion 1 independently verified with 0 errors.")


if __name__ == "__main__":
    main()
