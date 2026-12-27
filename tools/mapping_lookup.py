"""Shared official Mojang -> SRG & Fabric Intermediary mapping resolver for Task 05 tools.

Reads directly from the cached Mojang ProGuard mappings, MCPConfig joined.tsrg, and Fabric
intermediary-1.20.1-v2.jar so verification harnesses never hardcode obfuscated class/method/field IDs.
"""

from __future__ import annotations

import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
MOJANG_MAP = (
    CACHE / "forge-client" / "libraries" / "net" / "minecraft" / "client"
    / "1.20.1-20230612.114412" / "client-1.20.1-20230612.114412-mappings.txt"
)
MCP_ZIP = CACHE / "downloads" / "mcp_config-1.20.1-20230612.114412.zip"
INTERMEDIARY_JAR = CACHE / "downloads" / "intermediary-1.20.1-v2.jar"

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


def java_type_to_desc(t: str) -> str:
    dims = 0
    while t.endswith("[]"):
        dims += 1
        t = t[:-2]
    base = PRIMITIVE_DESC.get(t)
    if base is None:
        base = "L" + t.replace(".", "/") + ";"
    return ("[" * dims) + base


def remap_desc(desc: str, class_map: dict[str, str]) -> str:
    out: list[str] = []
    i = 0
    n = len(desc)
    while i < n:
        ch = desc[i]
        if ch == "L":
            semi = desc.index(";", i)
            cls = desc[i + 1 : semi]
            out.append("L" + class_map.get(cls, cls) + ";")
            i = semi + 1
        else:
            out.append(ch)
            i += 1
    return "".join(out)


class OfficialMappingTable:
    def __init__(self) -> None:
        self.moj_to_obf: dict[str, str] = {}
        self.obf_to_moj: dict[str, str] = {}
        self.obf_to_inter: dict[str, str] = {}
        # moj_cls -> moj_field_name -> obf_field_name
        self.moj_fields_to_obf: dict[str, dict[str, str]] = {}
        # moj_cls -> list[(moj_method_name, moj_desc, obf_method_name)]
        self.moj_methods_to_obf: dict[str, list[tuple[str, str, str]]] = {}
        # obf_cls -> obf_field_name -> srg / inter
        self.obf_field_to_srg: dict[str, dict[str, str]] = {}
        self.obf_field_to_inter: dict[str, dict[str, str]] = {}
        # obf_cls -> (obf_method_name, obf_desc) -> srg / inter
        self.obf_method_to_srg: dict[str, dict[tuple[str, str], str]] = {}
        self.obf_method_to_inter: dict[str, dict[tuple[str, str], str]] = {}
        self._load()

    def _load(self) -> None:
        cur_moj: str | None = None
        for raw in MOJANG_MAP.read_text(encoding="utf-8").splitlines():
            if not raw or raw.startswith("#"):
                continue
            if not raw[0].isspace():
                left, right = raw.split(" -> ", 1)
                moj = left.strip().replace(".", "/")
                obf = right.rstrip(":").strip().replace(".", "/")
                self.moj_to_obf[moj] = obf
                self.obf_to_moj[obf] = moj
                cur_moj = moj
            elif cur_moj is not None:
                body = raw.strip()
                left, obf_name = body.split(" -> ", 1)
                obf_name = obf_name.strip()
                if "(" in left:
                    # [start:end:]ret name(args)
                    if ":" in left.split(" ", 1)[0]:
                        parts = left.split(":", 2)
                        left = parts[-1]
                    ret_type, rest = left.split(" ", 1)
                    paren = rest.index("(")
                    mname = rest[:paren]
                    args_str = rest[paren + 1 : rest.rindex(")")]
                    args = [a.strip() for a in args_str.split(",") if a.strip()]
                    moj_desc = "(" + "".join(java_type_to_desc(a) for a in args) + ")" + java_type_to_desc(ret_type)
                    self.moj_methods_to_obf.setdefault(cur_moj, []).append((mname, moj_desc, obf_name))
                else:
                    _ftype, fname = left.rsplit(" ", 1)
                    self.moj_fields_to_obf.setdefault(cur_moj, {})[fname] = obf_name

        with zipfile.ZipFile(MCP_ZIP, "r") as zf:
            lines = zf.read("config/joined.tsrg").decode("utf-8").splitlines()[1:]
            cur_obf: str | None = None
            for line in lines:
                if not line:
                    continue
                if not line.startswith("\t"):
                    cur_obf = line.split(" ")[0]
                elif not line.startswith("\t\t") and cur_obf is not None:
                    parts = line[1:].split(" ")
                    if len(parts) == 3:
                        self.obf_field_to_srg.setdefault(cur_obf, {})[parts[0]] = parts[1]
                    elif len(parts) == 4 and parts[1].startswith("("):
                        self.obf_method_to_srg.setdefault(cur_obf, {})[(parts[0], parts[1])] = parts[2]

        with zipfile.ZipFile(INTERMEDIARY_JAR, "r") as zf:
            lines = zf.read("mappings/mappings.tiny").decode("utf-8").splitlines()[1:]
            cur_obf = None
            for line in lines:
                if not line:
                    continue
                if line.startswith("c\t"):
                    parts = line.split("\t")
                    cur_obf = parts[1]
                    self.obf_to_inter[cur_obf] = parts[2]
                elif line.startswith("\tf\t") and cur_obf is not None:
                    parts = line.split("\t")
                    self.obf_field_to_inter.setdefault(cur_obf, {})[parts[3]] = parts[4]
                elif line.startswith("\tm\t") and cur_obf is not None:
                    parts = line.split("\t")
                    self.obf_method_to_inter.setdefault(cur_obf, {})[(parts[3], parts[2])] = parts[4]

    def class_name(self, moj_dot_or_slash: str, target: str) -> str:
        moj = moj_dot_or_slash.replace(".", "/")
        if target == "srg":
            return moj.replace("/", ".")
        obf = self.moj_to_obf.get(moj)
        if obf is None:
            raise KeyError(f"Unknown Mojang class: {moj}")
        inter = self.obf_to_inter.get(obf, moj)
        return inter.replace("/", ".")

    def field_name(self, moj_cls: str, moj_field: str, target: str) -> str:
        moj = moj_cls.replace(".", "/")
        obf_cls = self.moj_to_obf[moj]
        obf_field = self.moj_fields_to_obf[moj][moj_field]
        if target == "srg":
            return self.obf_field_to_srg.get(obf_cls, {}).get(obf_field, obf_field)
        mapped = self.obf_field_to_inter.get(obf_cls, {}).get(obf_field)
        if mapped is None:
            if obf_field != moj_field:
                raise KeyError(
                    f"Unmapped Intermediary field {moj}.{moj_field} (obf {obf_cls}.{obf_field}); "
                    "check declaring superclass"
                )
            return obf_field
        return mapped

    def method_name(self, moj_cls: str, moj_method: str, target: str, param_count: int | None = None, moj_desc: str | None = None) -> str:
        moj = moj_cls.replace(".", "/")
        obf_cls = self.moj_to_obf[moj]
        candidates = []
        for mname, mdesc, obf_mname in self.moj_methods_to_obf.get(moj, []):
            if mname != moj_method:
                continue
            if moj_desc is not None and mdesc != moj_desc:
                continue
            if param_count is not None and count_desc_params(mdesc) != param_count:
                continue
            candidates.append((mdesc, obf_mname))
        if not candidates:
            raise KeyError(f"Unknown Mojang method {moj}#{moj_method} (param_count={param_count}, desc={moj_desc})")
        if len(candidates) > 1:
            raise KeyError(f"Ambiguous Mojang method {moj}#{moj_method}: {[c[0] for c in candidates]}")
        mdesc, obf_mname = candidates[0]
        obf_desc = remap_desc(mdesc, self.moj_to_obf)
        if target == "srg":
            return self.obf_method_to_srg.get(obf_cls, {}).get((obf_mname, obf_desc), obf_mname)
        mapped = self.obf_method_to_inter.get(obf_cls, {}).get((obf_mname, obf_desc))
        if mapped is None:
            if obf_mname != moj_method:
                raise KeyError(
                    f"Unmapped Intermediary method {moj}#{moj_method}{mdesc} "
                    f"(obf {obf_cls}#{obf_mname}{obf_desc}); check declaring superclass/interface"
                )
            return obf_mname
        return mapped


def count_desc_params(desc: str) -> int:
    assert desc.startswith("(")
    i = 1
    cnt = 0
    while desc[i] != ")":
        while desc[i] == "[":
            i += 1
        if desc[i] == "L":
            i = desc.index(";", i) + 1
        else:
            i += 1
        cnt += 1
    return cnt
