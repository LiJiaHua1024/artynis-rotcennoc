"""Read-only bytecode and structural probe for Task 09 (Items 1-6).

Runs on GitHub Actions against cached MC 1.20.1 / Forge 47.4.32 / Fabric 0.20.1 / Top-100 mods
and dumps exact ground-truth facts to .cache/probe-task09/ without modifying any repo files.
"""

from __future__ import annotations

import argparse
import io
import json
import os
import re
import subprocess
import tempfile
import urllib.request
import zipfile
from pathlib import Path

from env_utils import exe_name, find_jdk17

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT = CACHE / "probe-task09"

FORGE_LIBS = CACHE / "forge-client" / "libraries"
FABRIC_LIBS = CACHE / "fabric-client" / "libraries"
DOWNLOADS = CACHE / "downloads"
MODS_DIR = CACHE / "mods"
DEPS_DIR = CACHE / "mods-deps"

USERDEV_JAR = DOWNLOADS / "forge-1.20.1-47.4.32-userdev.jar"
UNIVERSAL_JAR = DOWNLOADS / "forge-1.20.1-47.4.32-universal.jar"
FORGE_CLIENT_JAR = FORGE_LIBS / "net/minecraftforge/forge/1.20.1-47.4.32/forge-1.20.1-47.4.32-client.jar"
VANILLA_SRG_CLIENT_JAR = FORGE_LIBS / "net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-srg.jar"
MCP_ZIP = DOWNLOADS / "mcp_config-1.20.1-20230612.114412.zip"
INTERMEDIARY_JAR = DOWNLOADS / "intermediary-1.20.1-v2.jar"
MOJANG_MAP = DOWNLOADS / "client.txt"


def javap_exe() -> str:
    return str(find_jdk17() / "bin" / exe_name("javap"))


def run_javap(jar_paths: list[Path], classes: list[str], flags: list[str] | None = None) -> str:
    if flags is None:
        flags = ["-p", "-c"]
    cp = os.pathsep.join(str(p) for p in jar_paths if p.exists())
    cmd = [javap_exe(), *flags, "-cp", cp, *classes]
    proc = subprocess.run(cmd, capture_output=True, text=True, errors="replace")
    out = proc.stdout
    if proc.stderr:
        out += "\n--- STDERR ---\n" + proc.stderr
    return out


def extract_userdev_patches(names: list[str]) -> str:
    parts: list[str] = []
    with zipfile.ZipFile(USERDEV_JAR, "r") as zf:
        all_names = set(zf.namelist())
        for name in names:
            parts.append(f"==================== {name} ====================")
            if name in all_names:
                parts.append(zf.read(name).decode("utf-8", errors="replace"))
            else:
                parts.append("<NOT PRESENT>")
            parts.append("")
    return "\n".join(parts)


def probe_item1_d27() -> None:
    patches = [
        "patches/net/minecraft/server/Bootstrap.java.patch",
        "patches/net/minecraft/world/entity/LivingEntity.java.patch",
        "patches/net/minecraft/world/entity/Mob.java.patch",
        "patches/net/minecraft/world/entity/ai/attributes/DefaultAttributes.java.patch",
        "patches/net/minecraft/world/level/material/Fluid.java.patch",
        "patches/net/minecraft/world/level/material/WaterFluid.java.patch",
        "patches/net/minecraft/world/level/material/LavaFluid.java.patch",
        "patches/net/minecraft/world/level/material/EmptyFluid.java.patch",
        "patches/net/minecraft/world/level/block/Blocks.java.patch",
        "patches/net/minecraft/core/registries/BuiltInRegistries.java.patch",
    ]
    text = extract_userdev_patches(patches)

    # Scan forge-universal.jar for all classes referencing DeferredRegister or RegisterEvent
    reg_refs: list[str] = []
    with zipfile.ZipFile(UNIVERSAL_JAR, "r") as zf:
        for name in sorted(zf.namelist()):
            if not name.endswith(".class"):
                continue
            raw = zf.read(name)
            hits = []
            for tok in (b"DeferredRegister", b"RegisterEvent", b"ForgeRegistries$Keys", b"createVanilla"):
                if tok in raw:
                    hits.append(tok.decode("ascii"))
            if hits:
                reg_refs.append(f"  {name[:-6]}: {', '.join(hits)}")

    text += "\n==================== FORGE-UNIVERSAL REGISTRY REFERENCES ====================\n"
    text += "\n".join(reg_refs) + "\n"
    (OUT / "d27_patches_and_refs.txt").write_text(text, encoding="utf-8")

    jars = [UNIVERSAL_JAR, FORGE_CLIENT_JAR, *sorted(FORGE_LIBS.rglob("*.jar"))]
    classes = [
        "net.minecraftforge.common.ForgeMod",
        "net.minecraftforge.registries.GameData",
        "net.minecraftforge.registries.DeferredRegister",
        "net.minecraftforge.registries.RegistryObject",
        "net.minecraftforge.registries.NamespacedWrapper",
        "net.minecraftforge.common.ForgeStatesProvider",
        "net.minecraftforge.server.loading.ServerModLoader",
        "net.minecraftforge.client.loading.ClientModLoader",
    ]
    (OUT / "d27_forge_registries_javap.txt").write_text(run_javap(jars, classes, ["-p", "-c"]), encoding="utf-8")

    extra_d27 = [
        "net.minecraftforge.registries.ForgeDeferredRegistriesSetup",
        "net.minecraftforge.registries.RegistryManager",
        "net.minecraftforge.registries.ForgeRegistry",
        "net.minecraftforge.registries.NewRegistryEvent",
        "net.minecraftforge.registries.RegisterEvent",
    ]
    (OUT / "d27_extra_registries_javap.txt").write_text(run_javap(jars, extra_d27, ["-p", "-c"]), encoding="utf-8")


def parse_javap_signature_summary(javap_ps: str) -> dict:
    """Parses `javap -p -s` output for a single class into header, fields, and methods."""
    header = ""
    fields: list[str] = []
    methods: list[str] = []
    lines = javap_ps.splitlines()
    i = 0
    while i < len(lines):
        ln = lines[i].strip()
        if not ln or ln.startswith("Compiled from") or ln == "}":
            i += 1
            continue
        if ln.endswith("{") and not header:
            header = ln[:-1].strip()
            i += 1
            continue
        if ln.endswith(";"):
            decl = ln[:-1].strip()
            desc = ""
            if i + 1 < len(lines) and lines[i + 1].strip().startswith("descriptor:"):
                desc = lines[i + 1].strip().split("descriptor:", 1)[1].strip()
                i += 1
            entry = f"{decl}  |  {desc}"
            if "(" in decl:
                methods.append(entry)
            else:
                fields.append(entry)
        i += 1
    return {"header": header, "fields": fields, "methods": methods}


def _scan_jar_for_forge_pkg(jar_label: str, raw_bytes: bytes, out_list: list[tuple[str, bytes, list[str]]]) -> None:
    with zipfile.ZipFile(io.BytesIO(raw_bytes), "r") as zf:
        forge_classes = sorted(
            n[:-6] for n in zf.namelist()
            if n.startswith("net/minecraftforge/") and n.endswith(".class")
        )
        if forge_classes:
            out_list.append((jar_label, raw_bytes, forge_classes))
        for n in sorted(zf.namelist()):
            if n.startswith("META-INF/jars/") and n.endswith(".jar"):
                _scan_jar_for_forge_pkg(f"{jar_label}!{n}", zf.read(n), out_list)


def probe_item2_d28() -> None:
    # 1. Index all Forge original jars containing net/minecraftforge/*.class
    forge_jars: list[Path] = [UNIVERSAL_JAR]
    for sub in ("net/minecraftforge",):
        base = FORGE_LIBS / sub
        if base.exists():
            forge_jars.extend(sorted(base.rglob("*.jar")))
    forge_class_to_jar: dict[str, Path] = {}
    for fj in forge_jars:
        if not fj.exists():
            continue
        with zipfile.ZipFile(fj, "r") as zf:
            for n in zf.namelist():
                if n.startswith("net/minecraftforge/") and n.endswith(".class"):
                    cls = n[:-6]
                    forge_class_to_jar.setdefault(cls, fj)

    # 2. Scan all Top-100 Fabric mods and deps (including JiJ)
    fabric_hits: list[tuple[str, bytes, list[str]]] = []
    for d in (MODS_DIR, DEPS_DIR):
        if not d.exists():
            continue
        for jp in sorted(d.glob("*.jar")):
            _scan_jar_for_forge_pkg(jp.name, jp.read_bytes(), fabric_hits)

    summary_lines: list[str] = []
    summary_lines.append(f"Total Forge original net/minecraftforge/* classes indexed: {len(forge_class_to_jar)}")
    summary_lines.append(f"Fabric mod/JiJ jars containing net/minecraftforge/* classes: {len(fabric_hits)}")
    for label, _raw, clist in fabric_hits:
        colliding = [c for c in clist if c in forge_class_to_jar]
        fabric_only = [c for c in clist if c not in forge_class_to_jar]
        summary_lines.append(
            f"  - {label}: total={len(clist)}, colliding_with_forge={len(colliding)}, fabric_only={len(fabric_only)}"
        )

    json_report: dict = {
        "forge_total_classes": len(forge_class_to_jar),
        "fabric_jars": [],
    }
    full_javap_parts: list[str] = []

    with tempfile.TemporaryDirectory() as td:
        td_path = Path(td)
        for idx, (label, raw, clist) in enumerate(fabric_hits):
            tmp_jar = td_path / f"fab_{idx}.jar"
            tmp_jar.write_bytes(raw)
            colliding = [c for c in clist if c in forge_class_to_jar]
            fabric_only = [c for c in clist if c not in forge_class_to_jar]

            jar_entry: dict = {
                "jar": label,
                "total_classes": len(clist),
                "fabric_only_classes": fabric_only,
                "colliding_classes": [],
            }
            summary_lines.append("")
            summary_lines.append(f"================ COLLISION DETAIL: {label} ================")
            summary_lines.append(f"Fabric-only net/minecraftforge/* classes ({len(fabric_only)}):")
            for c in fabric_only:
                summary_lines.append(f"  + {c}")

            for cls in colliding:
                fj = forge_class_to_jar[cls]
                dot = cls.replace("/", ".")
                f_ps = run_javap([fj], [dot], ["-p", "-s"])
                b_ps = run_javap([tmp_jar], [dot], ["-p", "-s"])
                f_sum = parse_javap_signature_summary(f_ps)
                b_sum = parse_javap_signature_summary(b_ps)

                f_fields = set(f_sum["fields"])
                b_fields = set(b_sum["fields"])
                f_methods = set(f_sum["methods"])
                b_methods = set(b_sum["methods"])

                # Also compare by member name + descriptor ignoring modifiers
                def sig_key(entry: str) -> str:
                    decl, _, desc = entry.partition("  |  ")
                    # last token before '(' or end of decl
                    head = decl.split("(", 1)[0].strip()
                    name = head.split()[-1] if head.split() else head
                    return f"{name}:{desc}"

                f_fkeys = {sig_key(x): x for x in f_fields}
                b_fkeys = {sig_key(x): x for x in b_fields}
                f_mkeys = {sig_key(x): x for x in f_methods}
                b_mkeys = {sig_key(x): x for x in b_methods}

                common_f = sorted(set(f_fkeys) & set(b_fkeys))
                only_forge_f = sorted(set(f_fkeys) - set(b_fkeys))
                only_fab_f = sorted(set(b_fkeys) - set(f_fkeys))

                common_m = sorted(set(f_mkeys) & set(b_mkeys))
                only_forge_m = sorted(set(f_mkeys) - set(b_mkeys))
                only_fab_m = sorted(set(b_mkeys) - set(f_mkeys))

                header_diff = f_sum["header"] != b_sum["header"]
                cls_info = {
                    "class": cls,
                    "forge_jar": fj.name,
                    "forge_header": f_sum["header"],
                    "fabric_header": b_sum["header"],
                    "header_diff": header_diff,
                    "fields_common": len(common_f),
                    "fields_only_forge": [f_fkeys[k] for k in only_forge_f],
                    "fields_only_fabric": [b_fkeys[k] for k in only_fab_f],
                    "methods_common": len(common_m),
                    "methods_only_forge": [f_mkeys[k] for k in only_forge_m],
                    "methods_only_fabric": [b_mkeys[k] for k in only_fab_m],
                    "common_method_modifier_diffs": [
                        {"key": k, "forge": f_mkeys[k], "fabric": b_mkeys[k]}
                        for k in common_m
                        if f_mkeys[k] != b_mkeys[k]
                    ],
                    "common_field_modifier_diffs": [
                        {"key": k, "forge": f_fkeys[k], "fabric": b_fkeys[k]}
                        for k in common_f
                        if f_fkeys[k] != b_fkeys[k]
                    ],
                }
                jar_entry["colliding_classes"].append(cls_info)

                summary_lines.append(f"\n--- CLASS: {cls} (forge={fj.name}) ---")
                if header_diff:
                    summary_lines.append(f"  [HEADER DIFF]")
                    summary_lines.append(f"    FORGE : {f_sum['header']}")
                    summary_lines.append(f"    FABRIC: {b_sum['header']}")
                else:
                    summary_lines.append(f"  HEADER: {f_sum['header']}")
                summary_lines.append(f"  FIELDS : common={len(common_f)} only_forge={len(only_forge_f)} only_fabric={len(only_fab_f)}")
                for k in only_forge_f:
                    summary_lines.append(f"    -F {f_fkeys[k]}")
                for k in only_fab_f:
                    summary_lines.append(f"    +B {b_fkeys[k]}")
                for d_item in cls_info["common_field_modifier_diffs"]:
                    summary_lines.append(f"    ~F FORGE={d_item['forge']}  |  FABRIC={d_item['fabric']}")
                summary_lines.append(f"  METHODS: common={len(common_m)} only_forge={len(only_forge_m)} only_fabric={len(only_fab_m)}")
                for k in only_forge_m:
                    summary_lines.append(f"    -M {f_mkeys[k]}")
                for k in only_fab_m:
                    summary_lines.append(f"    +M {b_mkeys[k]}")
                for d_item in cls_info["common_method_modifier_diffs"]:
                    summary_lines.append(f"    ~M FORGE={d_item['forge']}  |  FABRIC={d_item['fabric']}")

                # Dump bytecode for first colliding jar's classes (and any differing classes)
                if idx == 0 or "032_forge-config-api-port" in label:
                    full_javap_parts.append(f"================ {label} :: {cls} [FORGE: {fj.name}] ================")
                    full_javap_parts.append(run_javap([fj], [dot], ["-p", "-c"]))
                    full_javap_parts.append(f"================ {label} :: {cls} [FABRIC: {label}] ================")
                    full_javap_parts.append(run_javap([tmp_jar], [dot], ["-p", "-c"]))

            json_report["fabric_jars"].append(jar_entry)

    (OUT / "d28_class_collisions.txt").write_text("\n".join(summary_lines), encoding="utf-8")
    (OUT / "d28_class_collisions.json").write_text(json.dumps(json_report, indent=2), encoding="utf-8")
    (OUT / "d28_forge_vs_fcap_javap.txt").write_text("\n".join(full_javap_parts), encoding="utf-8")

    # 3. Inspect Fabric Loader 0.20.1 KnotClassLoader / KnotClassDelegate / UrlClassLoader / GameTransformer
    fl_jar = FABRIC_LIBS / "net/fabricmc/fabric-loader/0.20.1/fabric-loader-0.20.1.jar"
    fl_classes = [
        "net.fabricmc.loader.impl.launch.knot.KnotClassLoader",
        "net.fabricmc.loader.impl.launch.knot.KnotClassDelegate",
        "net.fabricmc.loader.impl.launch.knot.Knot",
        "net.fabricmc.loader.impl.game.patch.GameTransformer",
    ]
    (OUT / "d28_fabric_loader_classloading.txt").write_text(
        run_javap([fl_jar], fl_classes, ["-p", "-c"]), encoding="utf-8"
    )

    # 4. Dump all fuzs/* classes in 032_forge-config-api-port.jar + CreativeCore's net/minecraftforge/* classes
    fcap_jar = MODS_DIR / "032_forge-config-api-port.jar"
    if fcap_jar.exists():
        with zipfile.ZipFile(fcap_jar, "r") as zf:
            fuzs_classes = sorted(
                n[:-6].replace("/", ".")
                for n in zf.namelist()
                if n.startswith("fuzs/") and n.endswith(".class")
            )
        (OUT / "d28_fcap_fuzs_javap.txt").write_text(
            run_javap([fcap_jar], fuzs_classes, ["-p", "-c"]), encoding="utf-8"
        )

    cc_jar = MODS_DIR / "042_creativecore.jar"
    if cc_jar.exists():
        with zipfile.ZipFile(cc_jar, "r") as zf:
            cc_forge_classes = sorted(
                n[:-6].replace("/", ".")
                for n in zf.namelist()
                if n.startswith("net/minecraftforge/") and n.endswith(".class")
            )
        (OUT / "d28_creativecore_javap.txt").write_text(
            run_javap([cc_jar], cc_forge_classes, ["-p", "-c"]), encoding="utf-8"
        )


def probe_item3_window() -> None:
    parts: list[str] = []
    parts.append(extract_userdev_patches(["patches/com/mojang/blaze3d/platform/Window.java.patch"]))
    parts.append("==================== VANILLA SRG Window ====================")
    parts.append(run_javap([VANILLA_SRG_CLIENT_JAR], ["com.mojang.blaze3d.platform.Window"], ["-p", "-c"]))
    parts.append("==================== FORGE SRG Window ====================")
    parts.append(run_javap([FORGE_CLIENT_JAR], ["com.mojang.blaze3d.platform.Window"], ["-p", "-c"]))

    # Inspect Sodium, Embeddium, Iris WindowMixin bytecode & annotations
    for pattern, label in (("*sodium*.jar", "sodium"), ("*embeddium*.jar", "embeddium"), ("*iris*.jar", "iris")):
        for jp in sorted(MODS_DIR.glob(pattern)):
            with zipfile.ZipFile(jp, "r") as zf:
                win_classes = [
                    n[:-6].replace("/", ".")
                    for n in sorted(zf.namelist())
                    if n.endswith(".class") and "Window" in n and "Mixin" in n
                ]
                if win_classes:
                    parts.append(f"==================== {jp.name} ({label}) Window Mixins ====================")
                    parts.append(run_javap([jp], win_classes, ["-v", "-p"]))

    (OUT / "item3_window_init.txt").write_text("\n".join(parts), encoding="utf-8")


def probe_item4_gaps() -> None:
    parts: list[str] = []

    # 1. Inspect m_6299_ and m_6411_ across joined.tsrg, mappings.tiny, client.txt
    parts.append("==================== joined.tsrg matches (m_6299_, m_6411_) ====================")
    with zipfile.ZipFile(MCP_ZIP, "r") as zf:
        tsrg = zf.read("config/joined.tsrg").decode("utf-8", errors="replace").splitlines()
    cur_cls = ""
    found_obf_classes: set[str] = set()
    for ln in tsrg:
        if not ln.startswith("\t"):
            cur_cls = ln.strip()
        elif "m_6299_" in ln or "m_6411_" in ln:
            parts.append(f"  CLASS {cur_cls}  ->  {ln.strip()}")
            found_obf_classes.add(cur_cls.split()[0])

    parts.append("\n==================== client.txt matches for those obf classes ====================")
    if MOJANG_MAP.exists():
        moj_lines = MOJANG_MAP.read_text(encoding="utf-8", errors="replace").splitlines()
        cur_header = ""
        in_match = False
        for ln in moj_lines:
            if not ln.startswith(" ") and " -> " in ln and ln.endswith(":"):
                cur_header = ln
                obf = ln.split(" -> ", 1)[1][:-1].strip()
                in_match = (obf in found_obf_classes) or any(
                    k in ln for k in ("MultiBufferSource", "FormattedCharSink", "Font$StringRenderOutput")
                )
                if in_match:
                    parts.append(f"  {ln}")
            elif in_match:
                parts.append(f"    {ln.strip()}")

    parts.append("\n==================== mappings.tiny matches for those obf classes ====================")
    with zipfile.ZipFile(INTERMEDIARY_JAR, "r") as zf:
        tiny = zf.read("mappings/mappings.tiny").decode("utf-8", errors="replace").splitlines()
    in_tiny = False
    for ln in tiny:
        if ln.startswith("c\t"):
            p = ln.split("\t")
            in_tiny = (p[1] in found_obf_classes) or (p[2] in (
                "net/minecraft/class_4597", "net/minecraft/class_4597$class_4598",
                "net/minecraft/class_327$class_5232", "net/minecraft/class_5224",
            ))
            if in_tiny:
                parts.append(f"  {ln}")
        elif in_tiny:
            parts.append(f"    {ln}")

    # 2. Inspect MinecraftServer.reloadResources and all lambda$reloadResources$* in vanilla vs Forge
    parts.append("\n==================== MinecraftServer.java.patch (reloadResources context) ====================")
    ms_patch = extract_userdev_patches(["patches/net/minecraft/server/MinecraftServer.java.patch"])
    for block in ms_patch.split("@@"):
        if "reloadResources" in block:
            parts.append("@@" + block)

    parts.append("\n==================== VANILLA SRG MinecraftServer methods (reloadResources / lambda) ====================")
    v_ms = run_javap([VANILLA_SRG_CLIENT_JAR], ["net.minecraft.server.MinecraftServer"], ["-p", "-s"])
    for ln in v_ms.splitlines():
        if "reloadResources" in ln or "m_129861_" in ln or "lambda$" in ln:
            parts.append("  " + ln)

    parts.append("\n==================== FORGE SRG MinecraftServer methods (reloadResources / lambda) ====================")
    f_ms = run_javap([FORGE_CLIENT_JAR], ["net.minecraft.server.MinecraftServer"], ["-p", "-s"])
    for ln in f_ms.splitlines():
        if "reloadResources" in ln or "m_129861_" in ln or "lambda$" in ln:
            parts.append("  " + ln)

    parts.append("\n==================== VANILLA SRG MinecraftServer full bytecode (reloadResources + its lambdas) ====================")
    v_full = run_javap([VANILLA_SRG_CLIENT_JAR], ["net.minecraft.server.MinecraftServer"], ["-p", "-c"])
    parts.append(_filter_methods_from_javap(v_full, ("m_129861_", "reloadResources")))

    parts.append("\n==================== FORGE SRG MinecraftServer full bytecode (reloadResources + its lambdas) ====================")
    f_full = run_javap([FORGE_CLIENT_JAR], ["net.minecraft.server.MinecraftServer"], ["-p", "-c"])
    parts.append(_filter_methods_from_javap(f_full, ("m_129861_", "reloadResources")))

    (OUT / "item4_four_gaps.txt").write_text("\n".join(parts), encoding="utf-8")


def _filter_methods_from_javap(javap_text: str, needles: tuple[str, ...]) -> str:
    blocks = javap_text.split("\n\n")
    kept = [b for b in blocks if any(n in b for n in needles)]
    return "\n\n".join(kept)


def probe_item6_packets() -> None:
    parts: list[str] = []
    parts.append(extract_userdev_patches(["patches/net/minecraft/network/ConnectionProtocol.java.patch"]))
    parts.append("==================== VANILLA SRG ConnectionProtocol ====================")
    parts.append(run_javap([VANILLA_SRG_CLIENT_JAR], ["net.minecraft.network.ConnectionProtocol"], ["-p", "-c"]))
    parts.append("==================== FORGE SRG ConnectionProtocol ====================")
    parts.append(run_javap([FORGE_CLIENT_JAR], ["net.minecraft.network.ConnectionProtocol"], ["-p", "-c"]))
    (OUT / "item6_packets.txt").write_text("\n".join(parts), encoding="utf-8")


def probe_followup() -> None:
    # 1. Bootstrap.bootStrap bytecode in Forge
    boot_out: list[str] = []
    boot_out.append("==================== FORGE SRG Bootstrap ====================")
    boot_out.append(run_javap([FORGE_CLIENT_JAR], ["net.minecraft.server.Bootstrap"], ["-p", "-c"]))
    (OUT / "followup_bootstrap.txt").write_text("\n".join(boot_out), encoding="utf-8")

    # 2. Moonlight FireBlockMixin + refmap + Forge FireBlock
    ml_out: list[str] = []
    ml_out.append(extract_userdev_patches(["patches/net/minecraft/world/level/block/FireBlock.java.patch"]))
    ml_out.append("==================== VANILLA SRG FireBlock ====================")
    ml_out.append(run_javap([VANILLA_SRG_CLIENT_JAR], ["net.minecraft.world.level.block.FireBlock"], ["-p", "-s"]))
    ml_out.append("==================== FORGE SRG FireBlock ====================")
    ml_out.append(run_javap([FORGE_CLIENT_JAR], ["net.minecraft.world.level.block.FireBlock"], ["-p", "-s"]))
    ml_out.append("==================== FORGE SRG FireBlock tryCatchFire bytecode ====================")
    ml_out.append(_filter_methods_from_javap(
        run_javap([FORGE_CLIENT_JAR], ["net.minecraft.world.level.block.FireBlock"], ["-p", "-c"]),
        ("tryCatchFire", "m_221150_"),
    ))
    try:
        req = urllib.request.Request(
            "https://api.modrinth.com/v2/project/twkfQtEc/version?loaders=%5B%22forge%22%5D&game_versions=%5B%221.20.1%22%5D",
            headers={"User-Agent": "artynis-rotcennoc-probe/0.1"},
        )
        with urllib.request.urlopen(req, timeout=30) as resp:
            versions = json.loads(resp.read().decode("utf-8"))
        file_url = None
        for v in versions:
            for f in v.get("files", []):
                if f.get("primary") or f.get("filename", "").endswith(".jar"):
                    file_url = f["url"]
                    break
            if file_url:
                break
        if file_url:
            with tempfile.TemporaryDirectory() as td:
                ml_jar = Path(td) / "moonlight.jar"
                req2 = urllib.request.Request(file_url, headers={"User-Agent": "artynis-rotcennoc-probe/0.1"})
                with urllib.request.urlopen(req2, timeout=60) as resp2:
                    ml_jar.write_bytes(resp2.read())
                with zipfile.ZipFile(ml_jar, "r") as zf:
                    for name in sorted(zf.namelist()):
                        if name.endswith(".json") and ("mixin" in name.lower() or "refmap" in name.lower()):
                            raw = zf.read(name).decode("utf-8", errors="replace")
                            if "refmap" in name.lower():
                                ml_out.append(f"==================== {name} (FireBlock/tryCatchFire/reloadResources entries) ====================")
                                obj = json.loads(raw)
                                for sec_name, sec in (("mappings", obj.get("mappings", {})), ("data.searge", obj.get("data", {}).get("searge", {}))):
                                    for k, v in sec.items():
                                        if "FireBlock" in k or "MinecraftServer" in k:
                                            ml_out.append(f"  [{sec_name}] {k}: {json.dumps(v, indent=2)}")
                            else:
                                ml_out.append(f"==================== {name} ====================")
                                ml_out.append(raw)
                    fb_classes = [
                        n[:-6].replace("/", ".")
                        for n in sorted(zf.namelist())
                        if n.endswith(".class") and "FireBlock" in n
                    ]
                    if fb_classes:
                        ml_out.append("==================== Moonlight FireBlockMixin javap -v -p ====================")
                        ml_out.append(run_javap([ml_jar], fb_classes, ["-v", "-p"]))
                    net_classes = [
                        n[:-6].replace("/", ".")
                        for n in sorted(zf.namelist())
                        if n.endswith(".class") and (
                            "ModMessages" in n
                            or "core/network/" in n
                            or "platform/network/forge/" in n
                            or "LocalPlayer" in zf.read(n).decode("latin1", errors="ignore")
                        )
                    ]
                    ml_out.append(f"==================== Moonlight network/LocalPlayer classes ({len(net_classes)}) ====================")
                    for nc in net_classes:
                        ml_out.append(f"  - {nc}")
                    target_net = [
                        c for c in net_classes
                        if "ModMessages" in c or "ForgeChannelHandler" in c or "ClientBound" in c
                    ][:20]
                    if target_net:
                        ml_out.append("==================== javap -c -p -v (ModMessages & network) ====================")
                        ml_out.append(run_javap([ml_jar], [c for c in net_classes if "ModMessages" in c], ["-c", "-p", "-v"]))
                        ml_out.append(run_javap([ml_jar], [c for c in target_net if "ModMessages" not in c], ["-c", "-p"]))
        fmlloader_jars = sorted(FORGE_LIBS.rglob("fmlloader-*.jar"))
        if fmlloader_jars:
            ml_out.append("==================== fmlloader RuntimeDistCleaner ====================")
            ml_out.append(run_javap(fmlloader_jars, ["net.minecraftforge.fml.loading.RuntimeDistCleaner"], ["-p", "-c"]))
    except Exception as exc:
        ml_out.append(f"ERROR fetching moonlight: {exc!r}")
    (OUT / "followup_moonlight_fireblock.txt").write_text("\n".join(ml_out), encoding="utf-8")

    # 3. Exhaustive scan of IForge* vs Fabric API* default-method collisions on all MC classes
    coll_out: list[str] = []
    manifest = json.loads((ROOT / "patches" / "manifest.json").read_text(encoding="utf-8"))
    # Map Mojang -> Intermediary class names from manifest + mappings.tiny
    # Collect all Forge-added interfaces on MC classes from manifest AND FORGE_CLIENT_JAR
    mc_forge_ifaces: dict[str, set[str]] = {}
    moj_to_inter: dict[str, str] = {}
    for cls_entry in manifest.get("classes", []):
        moj = cls_entry["moj"]
        inter = cls_entry["inter"]
        moj_to_inter[moj] = inter
        for iface in cls_entry.get("added_interfaces", []):
            iface_name = iface["inter"] if isinstance(iface, dict) else iface
            mc_forge_ifaces.setdefault(inter, set()).add(iface_name)

    # Also build full moj->inter class map from joined.tsrg + mappings.tiny
    obf_to_moj: dict[str, str] = {}
    with zipfile.ZipFile(MCP_ZIP, "r") as zf:
        for ln in zf.read("config/joined.tsrg").decode("utf-8", errors="replace").splitlines():
            if ln and not ln.startswith("\t") and not ln.startswith("tsrg2"):
                parts = ln.split()
                if len(parts) >= 2:
                    obf_to_moj[parts[0]] = parts[1]
    with zipfile.ZipFile(INTERMEDIARY_JAR, "r") as zf:
        for ln in zf.read("mappings/mappings.tiny").decode("utf-8", errors="replace").splitlines():
            if ln.startswith("c\t"):
                parts = ln.split("\t")
                if len(parts) >= 3:
                    moj = obf_to_moj.get(parts[1])
                    if moj:
                        moj_to_inter[moj] = parts[2]
    inter_to_moj = {v: k for k, v in moj_to_inter.items()}

    # Find fabric-api jar in downloads
    fapi_jars = sorted(DOWNLOADS.glob("fabric-api-*.jar"))
    mc_fabric_ifaces: dict[str, set[str]] = {}
    fabric_iface_jars: list[Path] = []
    with tempfile.TemporaryDirectory() as td:
        td_path = Path(td)
        for fapi in fapi_jars:
            with zipfile.ZipFile(fapi, "r") as zf:
                sub_jars: list[tuple[str, bytes]] = [(fapi.name, fapi.read_bytes())]
                for n in sorted(zf.namelist()):
                    if n.startswith("META-INF/jars/") and n.endswith(".jar"):
                        sub_jars.append((Path(n).name, zf.read(n)))
            for idx, (sname, sbytes) in enumerate(sub_jars):
                sp = td_path / f"{idx}_{sname}"
                sp.write_bytes(sbytes)
                fabric_iface_jars.append(sp)
                with zipfile.ZipFile(sp, "r") as szf:
                    if "fabric.mod.json" in szf.namelist():
                        fmj = json.loads(szf.read("fabric.mod.json").decode("utf-8", errors="replace"))
                        inj = fmj.get("custom", {}).get("loom:injected_interfaces", {})
                        for target_cls, ifaces in inj.items():
                            for iface in ifaces:
                                mc_fabric_ifaces.setdefault(target_cls, set()).add(iface)

        # Also inspect Mixin classes in fabric-api for @Mixin targets implementing net/fabricmc interfaces
        coll_out.append(f"MC classes with Forge added_interfaces: {len(mc_forge_ifaces)}")
        coll_out.append(f"MC classes with Fabric loom:injected_interfaces: {len(mc_fabric_ifaces)}")
        overlap_classes = sorted(set(mc_forge_ifaces) & set(mc_fabric_ifaces))
        coll_out.append(f"MC classes having BOTH Forge & Fabric interfaces: {len(overlap_classes)}")

        def extract_default_methods(jars: list[Path], iface_internal: str, remap_desc_moj: bool) -> dict[str, str]:
            out_m: dict[str, str] = {}
            txt = run_javap(jars, [iface_internal.replace("/", ".")], ["-p", "-s"])
            lines = txt.splitlines()
            i = 0
            while i < len(lines):
                ln = lines[i].strip()
                if ln.startswith("public default ") and "(" in ln:
                    decl = ln[:-1].strip()
                    desc = ""
                    if i + 1 < len(lines) and lines[i + 1].strip().startswith("descriptor:"):
                        desc = lines[i + 1].strip().split("descriptor:", 1)[1].strip()
                        i += 1
                    head = decl.split("(", 1)[0].strip()
                    mname = head.split()[-1]
                    if remap_desc_moj:
                        desc = re.sub(
                            r"L([^;]+);",
                            lambda m: f"L{moj_to_inter.get(m.group(1), m.group(1))};",
                            desc,
                        )
                    out_m[f"{mname}{desc}"] = f"{iface_internal}#{mname}{desc}"
                i += 1
            return out_m

        forge_all_jars = [UNIVERSAL_JAR, FORGE_CLIENT_JAR]
        for inter_cls in overlap_classes:
            f_ifaces = sorted(mc_forge_ifaces[inter_cls])
            b_ifaces = sorted(mc_fabric_ifaces[inter_cls])
            coll_out.append(f"\n=== {inter_cls} ({inter_to_moj.get(inter_cls, '?')}) ===")
            coll_out.append(f"  Forge ifaces : {f_ifaces}")
            coll_out.append(f"  Fabric ifaces: {b_ifaces}")
            f_defs: dict[str, str] = {}
            for fi in f_ifaces:
                f_defs.update(extract_default_methods(forge_all_jars, fi, True))
            b_defs: dict[str, str] = {}
            for bi in b_ifaces:
                b_defs.update(extract_default_methods(fabric_iface_jars, bi, False))
            common = sorted(set(f_defs) & set(b_defs))
            if common:
                coll_out.append(f"  !!! CONFLICTING DEFAULT METHODS ({len(common)}) !!!")
                for sig in common:
                    coll_out.append(f"    COLLISION: {f_defs[sig]}  <-->  {b_defs[sig]}")
            else:
                # Also check same-name different-desc just in case
                f_names = {k.split("(")[0] for k in f_defs}
                b_names = {k.split("(")[0] for k in b_defs}
                same_name = sorted(f_names & b_names)
                coll_out.append(f"  No exact-desc collisions (same-name methods: {same_name})")
    (OUT / "followup_default_method_collisions.txt").write_text("\n".join(coll_out), encoding="utf-8")

    # 4. Find where "Invalid path : " is logged in Forge / Vanilla jars
    inv_out: list[str] = []
    for jp in [UNIVERSAL_JAR, FORGE_CLIENT_JAR, VANILLA_SRG_CLIENT_JAR, *sorted(FORGE_LIBS.rglob("*.jar"))]:
        if not jp.exists():
            continue
        try:
            with zipfile.ZipFile(jp, "r") as zf:
                for n in zf.namelist():
                    if not n.endswith(".class"):
                        continue
                    raw = zf.read(n)
                    if b"Invalid path " in raw or b"Invalid path:" in raw:
                        inv_out.append(f"HIT: {jp.name}!{n}")
                        inv_out.append(run_javap([jp], [n[:-6].replace("/", ".")], ["-p", "-c"]))
        except Exception:
            pass
    (OUT / "followup_invalid_path.txt").write_text("\n".join(inv_out), encoding="utf-8")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--followup", action="store_true", help="Run only the followup diagnostic probe")
    args = parser.parse_args()
    OUT.mkdir(parents=True, exist_ok=True)
    if args.followup:
        print("[probe09] Running followup diagnostic probe...", flush=True)
        probe_followup()
    else:
        print("[probe09] Running Item 1 (D27) probe...", flush=True)
        probe_item1_d27()
        print("[probe09] Running Item 2 (D28) probe...", flush=True)
        probe_item2_d28()
        print("[probe09] Running Item 3 (Window.<init>) probe...", flush=True)
        probe_item3_window()
        print("[probe09] Running Item 4 (4 gaps) probe...", flush=True)
        probe_item4_gaps()
        print("[probe09] Running Item 6 (ConnectionProtocol) probe...", flush=True)
        probe_item6_packets()

    print(f"[probe09] Done. Outputs in {OUT}:", flush=True)
    for p in sorted(OUT.iterdir()):
        print(f"  {p.name:42s} {p.stat().st_size:10d} bytes", flush=True)


if __name__ == "__main__":
    main()
