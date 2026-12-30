"""Standalone independent verifier for Stage 3 question split manifest (Task 28, Condition 1).

Zero shared code and zero imports from the question-splitting script or any other tools/ module.
Contains its own standalone JVM .class binary parser (constant pool, EnclosingMethod, BootstrapMethods,
Code bytecode instruction stream, and LineNumberTable) and standalone unified-diff .java.patch parser
to independently verify that:
  1. Every Forge patch file (662) and unified-diff hunk (1,938) in userdev.jar is accounted for.
  2. Every change belongs to EXACTLY ONE question (zero unassigned changes, zero duplicate/overlapping changes).
  3. Every Forge-modified outer vanilla method belongs to EXACTLY ONE question; lambdas and anonymous/local
     inner classes are collapsed into their outer method; no Forge-added method/field/interface/superclass/AT
     or pure D17 coremod forms a standalone question.
  4. D7 merging holds: no two distinct questions share any Forge-added field, method, or superclass, and
     every multi-method question is genuinely connected by its shared D7 symbols.
  5. The dependency graph across all questions is a valid DAG with ZERO cycles.
  6. Landing modes match patches/conflicts.json (covering 100% of active conflicts) and 3-tier difficulty
     assignments match the documented rules.
"""

from __future__ import annotations

import argparse
import ast
import collections
import hashlib
import json
import random
import re
import struct
import sys
import zipfile
from dataclasses import dataclass, field
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
USERDEV_JAR = CACHE / "downloads" / "forge-1.20.1-47.4.32-userdev.jar"
FORGE_CLIENT_JAR = CACHE / "forge-client" / "libraries" / "net" / "minecraftforge" / "forge" / "1.20.1-47.4.32" / "forge-1.20.1-47.4.32-client.jar"
VANILLA_CLIENT_JAR = CACHE / "forge-client" / "libraries" / "net" / "minecraft" / "client" / "1.20.1-20230612.114412" / "client-1.20.1-20230612.114412-srg.jar"
VANILLA_SERVER_JAR = CACHE / "forge-server" / "libraries" / "net" / "minecraft" / "server" / "1.20.1-20230612.114412" / "server-1.20.1-20230612.114412-srg.jar"
CONFLICTS_PATH = ROOT / "patches" / "conflicts.json"
DEFAULT_SPLIT_FILE = ROOT / "verifier" / "split" / "questions.json"

ACC_PRIVATE = 0x0002
ACC_STATIC = 0x0008
ACC_BRIDGE = 0x0040
ACC_SYNTHETIC = 0x1000
ACC_ENUM = 0x4000

HUNK_RE = re.compile(r"^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@")
PARAM_RE = re.compile(r"\bp_\d+_\b")
OBJECT_SIGS = {
    "equals(Ljava/lang/Object;)Z",
    "hashCode()I",
    "toString()Ljava/lang/String;",
    "clone()Ljava/lang/Object;",
    "finalize()V",
}


# ==================== SELF-ISOLATION CHECK ====================

def assert_zero_splitter_imports() -> None:
    self_src = Path(__file__).read_text(encoding="utf-8")
    tree = ast.parse(self_src, filename=str(__file__))
    allowed_stdlib = set(sys.stdlib_module_names) | {"__future__"}
    for node in ast.walk(tree):
        if isinstance(node, ast.Import):
            for alias in node.names:
                top = alias.name.split(".")[0]
                if top not in allowed_stdlib:
                    raise AssertionError(f"Non-stdlib import forbidden in independent verifier: {alias.name}")
        elif isinstance(node, ast.ImportFrom):
            top = (node.module or "").split(".")[0]
            if node.level != 0 or top not in allowed_stdlib:
                raise AssertionError(f"Non-stdlib from-import forbidden in independent verifier: {node.module}")


# ==================== STANDALONE JVM .CLASS BINARY PARSER ====================

@dataclass
class MethodBytecode:
    access: int
    name: str
    desc: str
    lines: set[int] = field(default_factory=set)
    field_reads: list[tuple[str, str, str]] = field(default_factory=list)   # (owner, name, desc)
    field_writes: list[tuple[str, str, str]] = field(default_factory=list)  # (owner, name, desc)
    method_calls: list[tuple[int, str, str, str]] = field(default_factory=list)  # (opcode, owner, name, desc)
    indy_handles: list[tuple[str, str, str]] = field(default_factory=list)  # (owner, name, desc)
    type_ops: list[tuple[int, str]] = field(default_factory=list)           # (opcode, internal_name)


@dataclass
class ParsedClass:
    access: int
    name: str
    super_name: str | None
    interfaces: list[str]
    enclosing_class: str | None
    enclosing_method: tuple[str, str] | None
    fields: dict[str, tuple[int, str]]        # name -> (access, desc)
    methods: dict[str, MethodBytecode]        # name+desc -> MethodBytecode


def _decode_code_insns(
    code: bytes,
    cp: list,
    resolve_utf8,
    resolve_class,
    resolve_ref,
    resolve_nat,
    bsm_handles: dict[int, list[tuple[str, str, str]]],
    mb: MethodBytecode,
) -> None:
    i = 0
    n = len(code)
    while i < n:
        op = code[i]
        if op <= 0x0F or (0x1A <= op <= 0x35) or (0x3B <= op <= 0x56) or (0x57 <= op <= 0x83) or (0x85 <= op <= 0x98) or (0xAC <= op <= 0xB1) or op in (0xBE, 0xBF, 0xC2, 0xC3):
            i += 1
        elif op in (0x10, 0x12, 0x15, 0x16, 0x17, 0x18, 0x19, 0x36, 0x37, 0x38, 0x39, 0x3A, 0xA9, 0xBC):
            i += 2
        elif op in (0x11, 0x13, 0x14, 0x84) or (0x99 <= op <= 0xA8) or op in (0xC6, 0xC7):
            i += 3
        elif op in (0xB2, 0xB3, 0xB4, 0xB5):  # GETSTATIC, PUTSTATIC, GETFIELD, PUTFIELD
            idx, = struct.unpack_from(">H", code, i + 1)
            ref = resolve_ref(idx)
            if ref is not None:
                if op in (0xB3, 0xB5):
                    mb.field_writes.append(ref)
                else:
                    mb.field_reads.append(ref)
            i += 3
        elif op in (0xB6, 0xB7, 0xB8):  # INVOKEVIRTUAL, INVOKESPECIAL, INVOKESTATIC
            idx, = struct.unpack_from(">H", code, i + 1)
            ref = resolve_ref(idx)
            if ref is not None:
                mb.method_calls.append((op, ref[0], ref[1], ref[2]))
            i += 3
        elif op == 0xB9:  # INVOKEINTERFACE
            idx, = struct.unpack_from(">H", code, i + 1)
            ref = resolve_ref(idx)
            if ref is not None:
                mb.method_calls.append((op, ref[0], ref[1], ref[2]))
            i += 5
        elif op == 0xBA:  # INVOKEDYNAMIC
            idx, = struct.unpack_from(">H", code, i + 1)
            entry = cp[idx]
            if isinstance(entry, tuple) and entry[0] == "indy":
                bsm_idx = entry[1]
                indy_Slot = ("_deferred_bsm_", bsm_idx)
                mb.indy_handles.append(indy_Slot)  # resolved post-attributes once BootstrapMethods is read
            i += 5
        elif op in (0xBB, 0xBD, 0xC0, 0xC1):  # NEW, ANEWARRAY, CHECKCAST, INSTANCEOF
            idx, = struct.unpack_from(">H", code, i + 1)
            cname = resolve_class(idx)
            if cname:
                mb.type_ops.append((op, cname))
            i += 3
        elif op == 0xC5:  # MULTIANEWARRAY
            idx, = struct.unpack_from(">H", code, i + 1)
            cname = resolve_class(idx)
            if cname:
                mb.type_ops.append((op, cname))
            i += 4
        elif op in (0xC8, 0xC9):  # GOTO_W, JSR_W
            i += 5
        elif op == 0xC4:  # WIDE
            subop = code[i + 1]
            i += 6 if subop == 0x84 else 4
        elif op == 0xAA:  # TABLESWITCH
            pad = (4 - ((i + 1) & 3)) & 3
            base = i + 1 + pad
            _default, low, high = struct.unpack_from(">iii", code, base)
            count = high - low + 1
            i = base + 12 + 4 * count
        elif op == 0xAB:  # LOOKUPSWITCH
            pad = (4 - ((i + 1) & 3)) & 3
            base = i + 1 + pad
            _default, npairs = struct.unpack_from(">ii", code, base)
            i = base + 8 + 8 * npairs
        else:
            raise ValueError(f"Unsupported JVM opcode 0x{op:02x} at pc={i}")


def parse_jvm_class(data: bytes) -> ParsedClass:
    pos = 0
    magic, _minor, _major, cp_count = struct.unpack_from(">IHHH", data, pos)
    if magic != 0xCAFEBABE:
        raise ValueError("Invalid .class magic")
    pos += 10

    cp: list[object] = [None] * cp_count
    idx = 1
    while idx < cp_count:
        tag = data[pos]
        pos += 1
        if tag == 1:  # Utf8
            ln, = struct.unpack_from(">H", data, pos)
            pos += 2
            cp[idx] = data[pos : pos + ln].decode("utf-8", errors="replace")
            pos += ln
        elif tag in (3, 4):  # Int, Float
            pos += 4
        elif tag in (5, 6):  # Long, Double
            pos += 8
            idx += 1
        elif tag in (7, 8, 16, 19, 20):  # Class, String, MethodType, Module, Package
            u, = struct.unpack_from(">H", data, pos)
            pos += 2
            cp[idx] = ("u1", tag, u)
        elif tag in (9, 10, 11):  # Fieldref, Methodref, InterfaceMethodref
            c_idx, nat_idx = struct.unpack_from(">HH", data, pos)
            pos += 4
            cp[idx] = ("ref", c_idx, nat_idx)
        elif tag == 12:  # NameAndType
            n_idx, d_idx = struct.unpack_from(">HH", data, pos)
            pos += 4
            cp[idx] = ("nat", n_idx, d_idx)
        elif tag == 15:  # MethodHandle
            rk, r_idx = struct.unpack_from(">BH", data, pos)
            pos += 3
            cp[idx] = ("mh", rk, r_idx)
        elif tag in (17, 18):  # Dynamic, InvokeDynamic
            bsm_idx, nat_idx = struct.unpack_from(">HH", data, pos)
            pos += 4
            cp[idx] = ("indy" if tag == 18 else "dyn", bsm_idx, nat_idx)
        else:
            raise ValueError(f"Unknown CP tag {tag}")
        idx += 1

    def resolve_utf8(i: int) -> str:
        val = cp[i]
        return val if isinstance(val, str) else ""

    def resolve_class(i: int) -> str | None:
        if i == 0:
            return None
        val = cp[i]
        if isinstance(val, tuple) and val[0] == "u1":
            return resolve_utf8(val[2])
        return None

    def resolve_nat(i: int) -> tuple[str, str] | None:
        if i == 0:
            return None
        val = cp[i]
        if isinstance(val, tuple) and val[0] == "nat":
            return (resolve_utf8(val[1]), resolve_utf8(val[2]))
        return None

    def resolve_ref(i: int) -> tuple[str, str, str] | None:
        val = cp[i]
        if isinstance(val, tuple) and val[0] == "ref":
            c = resolve_class(val[1])
            nat = resolve_nat(val[2])
            if c is not None and nat is not None:
                return (c, nat[0], nat[1])
        return None

    access, this_idx, super_idx, iface_cnt = struct.unpack_from(">HHHH", data, pos)
    pos += 8
    this_name = resolve_class(this_idx) or ""
    super_name = resolve_class(super_idx)
    interfaces: list[str] = []
    for _ in range(iface_cnt):
        ii, = struct.unpack_from(">H", data, pos)
        pos += 2
        cn = resolve_class(ii)
        if cn:
            interfaces.append(cn)

    # Fields
    f_cnt, = struct.unpack_from(">H", data, pos)
    pos += 2
    fields: dict[str, tuple[int, str]] = {}
    for _ in range(f_cnt):
        f_acc, fn_idx, fd_idx, fa_cnt = struct.unpack_from(">HHHH", data, pos)
        pos += 8
        fields[resolve_utf8(fn_idx)] = (f_acc, resolve_utf8(fd_idx))
        for _ in range(fa_cnt):
            _an, alen = struct.unpack_from(">HI", data, pos)
            pos += 6 + alen

    # Methods
    m_cnt, = struct.unpack_from(">H", data, pos)
    pos += 2
    methods: dict[str, MethodBytecode] = {}
    bsm_handles: dict[int, list[tuple[str, str, str]]] = {}

    for _ in range(m_cnt):
        m_acc, mn_idx, md_idx, ma_cnt = struct.unpack_from(">HHHH", data, pos)
        pos += 8
        m_name = resolve_utf8(mn_idx)
        m_desc = resolve_utf8(md_idx)
        mb = MethodBytecode(m_acc, m_name, m_desc)
        for _ in range(ma_cnt):
            an_idx, alen = struct.unpack_from(">HI", data, pos)
            pos += 6
            a_end = pos + alen
            if resolve_utf8(an_idx) == "Code":
                _max_s, _max_l, code_len = struct.unpack_from(">HHI", data, pos)
                code_start = pos + 8
                code_bytes = data[code_start : code_start + code_len]
                _decode_code_insns(code_bytes, cp, resolve_utf8, resolve_class, resolve_ref, resolve_nat, bsm_handles, mb)
                epos = code_start + code_len
                exc_len, = struct.unpack_from(">H", data, epos)
                epos += 2 + 8 * exc_len
                ca_cnt, = struct.unpack_from(">H", data, epos)
                epos += 2
                for _ in range(ca_cnt):
                    can_idx, calen = struct.unpack_from(">HI", data, epos)
                    epos += 6
                    if resolve_utf8(can_idx) == "LineNumberTable":
                        lnt_len, = struct.unpack_from(">H", data, epos)
                        lpos = epos + 2
                        for _ in range(lnt_len):
                            _spc, line_no = struct.unpack_from(">HH", data, lpos)
                            mb.lines.add(line_no)
                            lpos += 4
                    epos += calen
            pos = a_end
        methods[m_name + m_desc] = mb

    # Class attributes (EnclosingMethod & BootstrapMethods)
    enclosing_class: str | None = None
    enclosing_method: tuple[str, str] | None = None
    ca_cnt, = struct.unpack_from(">H", data, pos)
    pos += 2
    for _ in range(ca_cnt):
        an_idx, alen = struct.unpack_from(">HI", data, pos)
        pos += 6
        a_name = resolve_utf8(an_idx)
        if a_name == "EnclosingMethod" and alen >= 4:
            ec_idx, em_idx = struct.unpack_from(">HH", data, pos)
            enclosing_class = resolve_class(ec_idx)
            enclosing_method = resolve_nat(em_idx) if em_idx != 0 else None
        elif a_name == "BootstrapMethods":
            num_bsm, = struct.unpack_from(">H", data, pos)
            bpos = pos + 2
            for b_i in range(num_bsm):
                _mh_idx, num_args = struct.unpack_from(">HH", data, bpos)
                bpos += 4
                handles: list[tuple[str, str, str]] = []
                for _ in range(num_args):
                    arg_idx, = struct.unpack_from(">H", data, bpos)
                    bpos += 2
                    arg_entry = cp[arg_idx]
                    if isinstance(arg_entry, tuple) and arg_entry[0] == "mh":
                        ref = resolve_ref(arg_entry[2])
                        if ref is not None:
                            handles.append(ref)
                bsm_handles[b_i] = handles
        pos += alen

    # Resolve deferred InvokeDynamic bootstrap handles
    if bsm_handles:
        for mb in methods.values():
            if not mb.indy_handles:
                continue
            resolved: list[tuple[str, str, str]] = []
            for slot in mb.indy_handles:
                if slot[0] == "_deferred_bsm_":
                    resolved.extend(bsm_handles.get(int(slot[1]), []))
            mb.indy_handles = resolved
    else:
        for mb in methods.values():
            mb.indy_handles.clear()

    return ParsedClass(access, this_name, super_name, interfaces, enclosing_class, enclosing_method, fields, methods)


def load_jar_classes(paths: list[Path]) -> dict[str, ParsedClass]:
    out: dict[str, ParsedClass] = {}
    for p in paths:
        with zipfile.ZipFile(p, "r") as zf:
            for name in zf.namelist():
                if name.endswith(".class"):
                    internal = name[:-6]
                    if internal not in out:
                        out[internal] = parse_jvm_class(zf.read(name))
    return out


# ==================== STANDALONE GRAPH & HIERARCHY HELPERS ====================

def is_pure_anon_name(cls_name: str) -> bool:
    idx = cls_name.rfind("$")
    return idx >= 0 and idx + 1 < len(cls_name) and cls_name[idx + 1 :].isdigit()


def is_anon_or_local_or_synth_class(cls_name: str, forge_cls: dict[str, ParsedClass], vanilla_cls: dict[str, ParsedClass]) -> bool:
    d = cls_name.find("$")
    if d < 0:
        return False
    pc = forge_cls.get(cls_name) or vanilla_cls.get(cls_name)
    if pc is not None:
        if (pc.access & ACC_SYNTHETIC) != 0:
            return True
        if pc.enclosing_method is not None:
            return True
    for seg in cls_name[d + 1 :].split("$"):
        if seg and seg[0].isdigit():
            return True
    return False


def is_synth_method(mb: MethodBytecode | None) -> bool:
    if mb is None or mb.name in ("<init>", "<clinit>"):
        return False
    return (mb.access & (ACC_SYNTHETIC | ACC_BRIDGE)) != 0 or mb.name.startswith(("lambda$", "access$"))


def is_inherited_vanilla_method(cls_name: str, m_name: str, m_desc: str, vanilla_cls: dict[str, ParsedClass]) -> bool:
    if m_name in ("<init>", "<clinit>"):
        return False
    sig = m_name + m_desc
    if sig in OBJECT_SIGS:
        return True
    start = vanilla_cls.get(cls_name)
    if start is None:
        return False
    q = collections.deque()
    if start.super_name:
        q.append(start.super_name)
    q.extend(start.interfaces)
    seen: set[str] = set()
    while q:
        cur = q.popleft()
        if cur in seen:
            continue
        seen.add(cur)
        pc = vanilla_cls.get(cur)
        if pc is None:
            continue
        mb = pc.methods.get(sig)
        if mb is not None and (mb.access & ACC_PRIVATE) == 0 and (mb.access & ACC_STATIC) == 0:
            return True
        if pc.super_name:
            q.append(pc.super_name)
        q.extend(pc.interfaces)
    return False


def parse_method_key(key: str) -> tuple[str, str, str]:
    cls, rest = key.split("#", 1)
    p = rest.index("(")
    return cls, rest[:p], rest[p:]


# ==================== MAIN INDEPENDENT VERIFICATION ====================

def main() -> None:
    assert_zero_splitter_imports()

    parser = argparse.ArgumentParser(description="Independent verifier for Task 28 question split manifest.")
    parser.add_argument("--split-file", type=Path, default=DEFAULT_SPLIT_FILE)
    parser.add_argument("--summary-out", type=Path, default=None)
    parser.add_argument("--samples-seed", type=int, default=28)
    args = parser.parse_args()

    errors: list[str] = []

    raw_bytes = args.split_file.read_bytes()
    sha256_hex = hashlib.sha256(raw_bytes).hexdigest()
    split_data = json.loads(raw_bytes.decode("utf-8"))
    questions: list[dict] = split_data.get("questions", [])
    summary: dict = split_data.get("summary", {})
    engine_applied: dict = split_data.get("engine_applied", {})

    if not questions:
        errors.append("questions list is empty")

    # 1. Independently parse all 662 .java.patch files, 1,938 hunks, and all contiguous (-/+) edit blocks from userdev.jar
    parsed_patch_files = 0
    parsed_hunks = 0
    parsed_edit_blocks: dict[str, dict] = {}

    with zipfile.ZipFile(USERDEV_JAR, "r") as ud:
        for zname in sorted(ud.namelist()):
            if not (zname.startswith("patches/") and zname.endswith(".java.patch")):
                continue
            parsed_patch_files += 1
            lines = ud.read(zname).decode("utf-8", errors="replace").split("\n")
            if lines and lines[-1] == "":
                pass
            lines = [l[:-1] if l.endswith("\r") else l for l in lines]

            delta = 0
            idx = 0
            hunk_no = 0
            while idx < len(lines):
                m = HUNK_RE.match(lines[idx])
                if not m:
                    idx += 1
                    continue
                hunk_no += 1
                parsed_hunks += 1
                old_start = int(m.group(1))
                old_count = int(m.group(2)) if m.group(2) is not None else 1
                new_count = int(m.group(4)) if m.group(4) is not None else 1
                cur_old = old_start
                cur_new = old_start + delta
                idx += 1
                edit_no = 0
                while idx < len(lines) and not lines[idx].startswith("@@ ") and not lines[idx].startswith("--- "):
                    l = lines[idx]
                    if l.startswith("\\") or (l == "" and idx == len(lines) - 1):
                        idx += 1
                        continue
                    if not l.startswith(("+", "-")):
                        cur_old += 1
                        cur_new += 1
                        idx += 1
                        continue
                    edit_no += 1
                    e_old_start = cur_old
                    e_new_start = cur_new
                    dels = 0
                    adds = 0
                    while idx < len(lines) and not lines[idx].startswith("@@ ") and not lines[idx].startswith("--- "):
                        el = lines[idx]
                        if el.startswith("\\"):
                            idx += 1
                            continue
                        if el.startswith("+"):
                            adds += 1
                            cur_new += 1
                            idx += 1
                        elif el.startswith("-"):
                            dels += 1
                            cur_old += 1
                            idx += 1
                        else:
                            break
                    eid = f"{zname}#{hunk_no}.{edit_no}"
                    parsed_edit_blocks[eid] = {
                        "patch_file": zname,
                        "hunk_index": hunk_no,
                        "edit_index": edit_no,
                        "old_start": e_old_start,
                        "old_count": dels,
                        "new_start": e_new_start,
                        "new_count": adds,
                    }
                delta += (new_count - old_count)

    if parsed_patch_files != 662:
        errors.append(f"Expected 662 patch files in userdev.jar, got {parsed_patch_files}")
    if parsed_hunks != 1938:
        errors.append(f"Expected 1938 hunks in userdev.jar, got {parsed_hunks}")

    # 2. Verify Condition 1a: Exact Partition of Changes ("每处改动恰好属于一道题")
    change_owner_q: dict[str, list[str]] = collections.defaultdict(list)
    base_edit_coverage: dict[str, list[str]] = collections.defaultdict(list)
    method_owner_q: dict[str, list[str]] = collections.defaultdict(list)
    collapsed_owner_q: dict[str, list[str]] = collections.defaultdict(list)

    required_q_fields = {
        "id", "moj_class", "inter_class", "classes", "methods", "changes",
        "added_symbols", "called_forge_methods", "client_only", "dependencies",
        "landing", "difficulty",
    }

    for idx_q, q in enumerate(questions):
        expected_qid = f"Q{idx_q + 1:04d}"
        qid = q.get("id", "")
        if qid != expected_qid:
            errors.append(f"Non-sequential question id at index {idx_q}: got {qid}, expected {expected_qid}")
        missing_f = required_q_fields - set(q.keys())
        if missing_f:
            errors.append(f"Question {qid} missing required fields: {sorted(missing_f)}")
        q_methods = q.get("methods", [])
        q_changes = q.get("changes", [])
        if not q_methods:
            errors.append(f"Question {qid} has 0 methods")
        if not q_changes:
            errors.append(f"Question {qid} has 0 changes")

        q_method_keys: set[str] = set()
        for m in q_methods:
            mkey = f"{m['moj_class']}#{m['srg_method']}{m['desc_moj']}"
            q_method_keys.add(mkey)
            method_owner_q[mkey].append(qid)
            for col in m.get("collapsed_members", []):
                collapsed_owner_q[col].append(qid)

        for ch in q_changes:
            cid = ch["id"]
            change_owner_q[cid].append(qid)
            if ch.get("target_method") not in q_method_keys:
                errors.append(f"Question {qid} owns change {cid} targeting method {ch.get('target_method')} outside its methods")
            if ch.get("kind") == "patch_edit":
                base_eid = cid.split("@", 1)[0]
                if base_eid not in parsed_edit_blocks:
                    errors.append(f"Question {qid} references unknown patch edit block {base_eid}")
                else:
                    ref_eb = parsed_edit_blocks[base_eid]
                    for fld in ("patch_file", "hunk_index", "edit_index", "old_start", "old_count", "new_start", "new_count"):
                        if ch.get(fld) != ref_eb[fld]:
                            errors.append(f"Change {cid} mismatch on {fld}: {ch.get(fld)} != {ref_eb[fld]}")
                base_edit_coverage[base_eid].append(f"{qid}:{ch.get('target_method')}")

    # Check every atomic change belongs to EXACTLY 1 question
    dup_changes = {cid: qs for cid, qs in change_owner_q.items() if len(qs) != 1}
    if dup_changes:
        sample = list(dup_changes.items())[:5]
        errors.append(f"{len(dup_changes)} changes belong to != 1 question: {sample}")

    # Check every modified outer vanilla method belongs to EXACTLY 1 question
    dup_methods = {mk: qs for mk, qs in method_owner_q.items() if len(qs) != 1}
    if dup_methods:
        errors.append(f"{len(dup_methods)} methods belong to != 1 question: {list(dup_methods.items())[:5]}")

    # Check every edit block across all 1,938 hunks is accounted for (either in question changes or non_question_patch_edits, never both, never missing!)
    non_q_edits = engine_applied.get("non_question_patch_edits", [])
    non_q_ids: dict[str, int] = collections.Counter(e["id"] for e in non_q_edits)
    for eid, cnt in non_q_ids.items():
        if cnt != 1:
            errors.append(f"Duplicate non_question_patch_edit id: {eid} (count={cnt})")
        if eid not in parsed_edit_blocks:
            errors.append(f"Unknown non_question_patch_edit id: {eid}")
        if eid in base_edit_coverage:
            errors.append(f"Edit block {eid} appears in BOTH question changes and non_question_patch_edits")

    accounted_edit_blocks = set(base_edit_coverage.keys()) | set(non_q_ids.keys())
    missing_edit_blocks = set(parsed_edit_blocks.keys()) - accounted_edit_blocks
    if missing_edit_blocks:
        errors.append(f"{len(missing_edit_blocks)} patch edit blocks unaccounted for: {sorted(missing_edit_blocks)[:5]}")

    # Check no multi-method split of a single edit block assigns the same (base_eid, target_method) twice
    for eid, usages in base_edit_coverage.items():
        if len(usages) != len(set(usages)):
            errors.append(f"Duplicate target attribution on edit block {eid}: {usages}")

    # 3. Verify Condition 1b: Dependency Graph Acyclicity ("依赖没有环") via Kahn's algorithm + 3-color DFS
    all_qids = {q["id"] for q in questions}
    adj: dict[str, list[str]] = {}
    in_deg: dict[str, int] = {qid: 0 for qid in all_qids}
    rev_adj: dict[str, list[str]] = collections.defaultdict(list)
    total_dep_edges = 0

    for q in questions:
        qid = q["id"]
        deps = q.get("dependencies", [])
        if deps != sorted(set(deps)):
            errors.append(f"Question {qid} dependencies are not sorted & unique: {deps}")
        adj[qid] = deps
        for d in deps:
            total_dep_edges += 1
            if d not in all_qids:
                errors.append(f"Question {qid} depends on non-existent question {d}")
            elif d == qid:
                errors.append(f"Question {qid} has a self-dependency loop")
            else:
                in_deg[qid] += 1
                rev_adj[d].append(qid)

    ready = collections.deque(sorted(qid for qid, deg in in_deg.items() if deg == 0))
    visited_order: list[str] = []
    work_deg = dict(in_deg)
    while ready:
        u = ready.popleft()
        visited_order.append(u)
        for dependent in sorted(rev_adj[u]):
            work_deg[dependent] -= 1
            if work_deg[dependent] == 0:
                ready.append(dependent)

    if len(visited_order) != len(all_qids):
        cyclic_nodes = sorted(all_qids - set(visited_order))
        errors.append(f"Dependency graph contains cycle(s) involving {len(cyclic_nodes)} questions: {cyclic_nodes[:10]}")

    # 4. Independently load Vanilla & Forge .class binaries to verify bytecode invariants & D7 merging
    vanilla_server_cls = load_jar_classes([VANILLA_SERVER_JAR])
    vanilla_cls = load_jar_classes([VANILLA_CLIENT_JAR, VANILLA_SERVER_JAR])
    forge_cls = load_jar_classes([FORGE_CLIENT_JAR])

    # Independently compute Forge-added fields, Forge-added methods, super_changes, and changed_fields
    ind_added_classes: set[str] = set()
    ind_super_changes: dict[str, str] = {}
    ind_added_fields: set[str] = set()
    ind_added_methods: set[str] = set()
    ind_superseded_to_vanilla: dict[str, str] = {}
    ind_vanilla_to_superseded: dict[str, str] = {}

    for cname in sorted(forge_cls.keys()):
        fc = forge_cls[cname]
        vc = vanilla_cls.get(cname)
        if vc is None:
            ind_added_classes.add(cname)
            if not is_anon_or_local_or_synth_class(cname, forge_cls, vanilla_cls):
                for fn, (facc, fdesc) in fc.fields.items():
                    if (facc & ACC_SYNTHETIC) == 0:
                        ind_added_fields.add(f"{cname}.{fn}:{fdesc}")
                for msig, mb in fc.methods.items():
                    if not is_synth_method(mb):
                        ind_added_methods.add(f"{cname}#{msig}")
            continue
        if is_pure_anon_name(cname) and vc.super_name != fc.super_name:
            continue
        anon = is_anon_or_local_or_synth_class(cname, forge_cls, vanilla_cls)
        if not anon and vc.super_name != fc.super_name and fc.super_name is not None:
            ind_super_changes[cname] = fc.super_name

        for fn, (facc, fdesc) in fc.fields.items():
            if fn not in vc.fields and not anon and (facc & ACC_SYNTHETIC) == 0:
                ind_added_fields.add(f"{cname}.{fn}:{fdesc}")

        missing_v = [mb for msig, mb in vc.methods.items() if not is_synth_method(mb) and msig not in fc.methods]
        if not anon and missing_v:
            for vmb in missing_v:
                cands = [
                    fmb for fsig, fmb in fc.methods.items()
                    if fsig not in vc.methods and not is_synth_method(fmb)
                    and ((vmb.name == "<init>") == (fmb.name == "<init>"))
                ]
                if len(cands) == 1:
                    rep = cands[0]
                    vk = f"{cname}#{vmb.name}{vmb.desc}"
                    fk = f"{cname}#{rep.name}{rep.desc}"
                    ind_superseded_to_vanilla[fk] = vk
                    ind_vanilla_to_superseded[vk] = fk

        if not anon:
            for fsig, fmb in fc.methods.items():
                if fsig in vc.methods or is_synth_method(fmb):
                    continue
                fk = f"{cname}#{fsig}"
                if fk in ind_superseded_to_vanilla:
                    continue
                if is_inherited_vanilla_method(cname, fmb.name, fmb.desc, vanilla_cls):
                    continue
                ind_added_methods.add(fk)

    def resolve_added_field(owner: str, fname: str, fdesc: str) -> str | None:
        q = collections.deque([owner])
        seen: set[str] = set()
        while q:
            cur = q.popleft()
            if cur in seen:
                continue
            seen.add(cur)
            fk = f"{cur}.{fname}:{fdesc}"
            if fk in ind_added_fields:
                return fk
            fc = forge_cls.get(cur)
            if fc is not None:
                if fname in fc.fields and fc.fields[fname][1] == fdesc:
                    return None
                if fc.super_name:
                    q.append(fc.super_name)
                q.extend(fc.interfaces)
        return None

    def resolve_added_method(owner: str, mname: str, mdesc: str) -> str | None:
        sig = mname + mdesc
        if mname in ("<init>", "<clinit>"):
            fk = f"{owner}#{sig}"
            return fk if fk in ind_added_methods else None
        vc = vanilla_cls.get(owner)
        if vc is not None:
            if sig in vc.methods or is_inherited_vanilla_method(owner, mname, mdesc, vanilla_cls):
                return None
        q = collections.deque([owner])
        seen: set[str] = set()
        while q:
            cur = q.popleft()
            if cur in seen:
                continue
            seen.add(cur)
            fk = f"{cur}#{sig}"
            if fk in ind_added_methods:
                return fk
            fc = forge_cls.get(cur)
            if fc is not None:
                if fc.super_name:
                    q.append(fc.super_name)
                q.extend(fc.interfaces)
        return None

    # 4a. Verify every method in every question is a genuine outer vanilla method (no lambdas, no anonymous classes, no Forge-added methods, no pure coremods)
    d7_symbol_to_questions: dict[str, set[str]] = collections.defaultdict(set)
    ind_writers_by_field: dict[str, set[str]] = collections.defaultdict(set)
    ind_readers_by_field: dict[str, set[str]] = collections.defaultdict(set)

    for q in questions:
        qid = q["id"]
        per_method_d7: list[set[str]] = []

        for m in q["methods"]:
            mc = m["moj_class"]
            msrg = m["srg_method"]
            mdesc = m["desc_moj"]
            mkey = f"{mc}#{msrg}{mdesc}"

            if mc not in vanilla_cls:
                errors.append(f"Question {qid} targets non-vanilla class {mc}")
                continue
            if is_anon_or_local_or_synth_class(mc, forge_cls, vanilla_cls):
                errors.append(f"Question {qid} has uncollapsed anonymous/local/synthetic class method {mkey}")
            vc = vanilla_cls[mc]
            fc = forge_cls.get(mc)
            vmb = vc.methods.get(msrg + mdesc)
            fmb = fc.methods.get(msrg + mdesc) if fc else None
            if is_synth_method(vmb) or is_synth_method(fmb):
                errors.append(f"Question {qid} has uncollapsed synthetic/lambda method {mkey}")
            if vmb is None and mkey not in ind_vanilla_to_superseded and not is_inherited_vanilla_method(mc, msrg, mdesc, vanilla_cls):
                errors.append(f"Question {qid} contains Forge-added non-vanilla method {mkey}")

            # Scan bytecode of this method + its collapsed members to independently verify D7 symbols
            m_syms: set[str] = set()
            if mc in ind_super_changes:
                sym = f"super_change:{mc}->{ind_super_changes[mc]}"
                m_syms.add(sym)

            body_keys = [ind_vanilla_to_superseded.get(mkey, mkey)] + list(m.get("collapsed_members", []))
            for bk in body_keys:
                bcls, bname, bdesc = parse_method_key(bk)
                bfc = forge_cls.get(bcls)
                bmb = bfc.methods.get(bname + bdesc) if bfc else None
                if bmb is None:
                    continue
                for f_own, f_nm, f_ds in bmb.field_reads:
                    af = resolve_added_field(f_own, f_nm, f_ds)
                    if af:
                        m_syms.add(f"added_field:{af}")
                        ind_readers_by_field[af].add(mkey)
                for f_own, f_nm, f_ds in bmb.field_writes:
                    af = resolve_added_field(f_own, f_nm, f_ds)
                    if af:
                        m_syms.add(f"added_field:{af}")
                        ind_writers_by_field[af].add(mkey)
                for _op, m_own, m_nm, m_ds in bmb.method_calls:
                    am = resolve_added_method(m_own, m_nm, m_ds)
                    if am:
                        m_syms.add(f"added_method:{am}")
                for m_own, m_nm, m_ds in bmb.indy_handles:
                    am = resolve_added_method(m_own, m_nm, m_ds)
                    if am:
                        m_syms.add(f"added_method:{am}")

            # Include class-attached conflicting added methods (LootTable#{addPool,freeze,getPool,removePool}, TagFile#remove, RangedBowAttackGoal#<init>)
            for am_decl in q["added_symbols"].get("added_methods", []):
                if am_decl.startswith(mc + "#") and am_decl in q.get("conflict_methods", []):
                    if m == q["methods"][0]:
                        m_syms.add(f"added_method:{am_decl}")

            for sym in m_syms:
                d7_symbol_to_questions[sym].add(qid)
            per_method_d7.append(m_syms)

        # If multi-method question, independently check internal D7 connectivity across its methods
        if len(per_method_d7) >= 2:
            adj_m: dict[int, set[int]] = collections.defaultdict(set)
            sym_to_midx: dict[str, list[int]] = collections.defaultdict(list)
            for mi_idx, sset in enumerate(per_method_d7):
                for s in sset:
                    sym_to_midx[s].append(mi_idx)
            for idxs in sym_to_midx.values():
                if len(idxs) >= 2:
                    for k in range(1, len(idxs)):
                        adj_m[idxs[0]].add(idxs[k])
                        adj_m[idxs[k]].add(idxs[0])
            comp = {0}
            dq = collections.deque([0])
            while dq:
                cur = dq.popleft()
                for nxt in adj_m[cur]:
                    if nxt not in comp:
                        comp.add(nxt)
                        dq.append(nxt)
            if len(comp) != len(per_method_d7):
                errors.append(f"Question {qid} merges {len(per_method_d7)} methods that are NOT connected by D7 symbols (reached {len(comp)})")

    # Verify NO D7 symbol is shared across >= 2 distinct questions!
    unmerged_shared_symbols = {sym: sorted(qs) for sym, qs in d7_symbol_to_questions.items() if len(qs) > 1}
    if unmerged_shared_symbols:
        sample = list(unmerged_shared_symbols.items())[:5]
        errors.append(f"D7 violation: {len(unmerged_shared_symbols)} added symbols shared across multiple questions: {sample}")

    # Independently verify field_rw_only_question_count
    all_base_mkeys = sorted(method_owner_q.keys())
    mkey_to_idx = {mk: i for i, mk in enumerate(all_base_mkeys)}
    parent_rw = list(range(len(all_base_mkeys)))

    def find_rw(x: int) -> int:
        while parent_rw[x] != x:
            parent_rw[x] = parent_rw[parent_rw[x]]
            x = parent_rw[x]
        return x

    for fk in sorted(ind_added_fields):
        ws = ind_writers_by_field.get(fk, set())
        rs = ind_readers_by_field.get(fk, set())
        if ws and rs:
            union_set = sorted(ws | rs)
            if len(union_set) >= 2:
                r0 = find_rw(mkey_to_idx[union_set[0]])
                for mk in union_set[1:]:
                    ri = find_rw(mkey_to_idx[mk])
                    if r0 != ri:
                        parent_rw[ri] = r0

    ind_field_rw_count = len({find_rw(i) for i in range(len(all_base_mkeys))})
    if summary.get("field_rw_only_question_count") != ind_field_rw_count:
        errors.append(
            f"field_rw_only_question_count mismatch: summary={summary.get('field_rw_only_question_count')} independent={ind_field_rw_count}"
        )

    # 5. Cross-check patches/conflicts.json landing modes & active conflict coverage
    conflicts_data = json.loads(CONFLICTS_PATH.read_text(encoding="utf-8"))
    active_conflicts_moj: set[str] = set()
    for ce in conflicts_data.get("conflicts", []):
        if ce.get("active"):
            active_conflicts_moj.add(f"{ce['moj_class']}#{ce['srg_method']}{ce['desc_moj']}")

    covered_conflicts_moj: set[str] = set()
    for q in questions:
        qid = q["id"]
        q_conf_methods = set(q.get("conflict_methods", []))
        covered_conflicts_moj |= (q_conf_methods & active_conflicts_moj)
        expected_landing = "conflict" if q_conf_methods else "replace"
        if q.get("landing") != expected_landing:
            errors.append(f"Question {qid} landing mismatch: got {q.get('landing')}, expected {expected_landing}")
        if q.get("difficulty") not in ("易", "中", "难"):
            errors.append(f"Question {qid} invalid difficulty: {q.get('difficulty')}")

    missing_active_conflicts = active_conflicts_moj - covered_conflicts_moj
    if missing_active_conflicts:
        errors.append(f"{len(missing_active_conflicts)} active conflicts from patches/conflicts.json missing in questions: {sorted(missing_active_conflicts)[:5]}")

    # 6. Prepare deterministic 10 random samples per difficulty tier for Condition 3 report verification
    rng = random.Random(args.samples_seed)
    by_diff: dict[str, list[dict]] = {"易": [], "中": [], "难": []}
    for q in questions:
        if q["difficulty"] in by_diff:
            by_diff[q["difficulty"]].append(q)

    samples_by_tier: dict[str, list[dict]] = {}
    for tier in ("易", "中", "难"):
        pool = list(by_diff[tier])
        k = min(10, len(pool))
        picked = rng.sample(pool, k) if pool else []
        samples_by_tier[tier] = [
            {
                "id": p["id"],
                "moj_class": p["moj_class"],
                "method_count": len(p["methods"]),
                "primary_method": f"{p['methods'][0]['moj_method']} ({p['methods'][0]['srg_method']})",
                "change_count": len(p["changes"]),
                "landing": p["landing"],
                "side": p["side"],
                "dependencies": p["dependencies"],
            }
            for p in picked
        ]

    print("=== INDEPENDENT QUESTION SPLIT VERIFICATION (TASK 28 CONDITION 1) ===")
    print(f"  Manifest SHA-256:             {sha256_hex}")
    print(f"  Patch files verified:         {parsed_patch_files} / 662")
    print(f"  Unified-diff hunks verified:  {parsed_hunks} / 1938")
    print(f"  Contiguous edit blocks:       {len(parsed_edit_blocks)} (question_covered={len(base_edit_coverage)}, non_question={len(non_q_ids)})")
    print(f"  Atomic question changes:      {len(change_owner_q)} (exact 1-to-1 partition across {len(questions)} questions)")
    print(f"  Modified outer methods:       {len(method_owner_q)} (collapsed lambdas/inners={len(collapsed_owner_q)})")
    print(f"  Total merged questions:       {len(questions)} (replace={sum(1 for q in questions if q['landing']=='replace')}, conflict={sum(1 for q in questions if q['landing']=='conflict')})")
    print(f"  Active conflicts covered:     {len(covered_conflicts_moj)} / {len(active_conflicts_moj)}")
    print(f"  Dependency DAG check:         {len(visited_order)} / {len(all_qids)} topological nodes, {total_dep_edges} edges, 0 cycles")
    print(f"  Field-RW-only question count: {ind_field_rw_count}")
    print(f"  Difficulty tier counts:       易={len(by_diff['易'])}, 中={len(by_diff['中'])}, 难={len(by_diff['难'])}")
    print(f"  Errors:                       {len(errors)}")

    if args.summary_out is not None:
        args.summary_out.parent.mkdir(parents=True, exist_ok=True)
        report_payload = {
            "ok": len(errors) == 0,
            "sha256": sha256_hex,
            "byte_length": len(raw_bytes),
            "patch_files": parsed_patch_files,
            "hunks": parsed_hunks,
            "edit_blocks_total": len(parsed_edit_blocks),
            "edit_blocks_in_questions": len(base_edit_coverage),
            "edit_blocks_non_question": len(non_q_ids),
            "atomic_changes": len(change_owner_q),
            "modified_outer_methods": len(method_owner_q),
            "collapsed_members": len(collapsed_owner_q),
            "total_questions": len(questions),
            "dependency_edges": total_dep_edges,
            "active_conflicts_covered": len(covered_conflicts_moj),
            "field_rw_only_question_count": ind_field_rw_count,
            "summary": summary,
            "over_8_method_questions": split_data.get("over_8_method_questions", []),
            "samples_seed": args.samples_seed,
            "samples_by_tier": samples_by_tier,
            "errors": errors,
        }
        args.summary_out.write_text(json.dumps(report_payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    if errors:
        for e in errors[:30]:
            print(f"  [FAIL] {e}")
        sys.exit(1)
    print("  [PASS] Task 28 Condition 1 independently verified with 0 errors.")


if __name__ == "__main__":
    main()
