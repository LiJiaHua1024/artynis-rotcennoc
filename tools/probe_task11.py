"""Read-only ground-truth probe for Task 11 (D32 data/resource loading + 28 server fabric-api conflicts).

Runs on GitHub Actions against cached MC 1.20.1 / Forge 47.4.32 / Fabric API 0.92.13 / Top-100 mods
and dumps exact Forge patches, Forge API bytecode, Fabric API mixins, and NR1 sample JSONs to
.cache/probe-task11/ without modifying any repository files.
"""

from __future__ import annotations

import json
import os
import re
import subprocess
import tempfile
import zipfile
from pathlib import Path

from env_utils import exe_name, find_jdk17

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT = CACHE / "probe-task11"

FORGE_LIBS = CACHE / "forge-client" / "libraries"
DOWNLOADS = CACHE / "downloads"
MODS_DIR = CACHE / "mods"

USERDEV_JAR = DOWNLOADS / "forge-1.20.1-47.4.32-userdev.jar"
UNIVERSAL_JAR = DOWNLOADS / "forge-1.20.1-47.4.32-universal.jar"
FORGE_CLIENT_JAR = FORGE_LIBS / "net/minecraftforge/forge/1.20.1-47.4.32/forge-1.20.1-47.4.32-client.jar"
VANILLA_SRG_CLIENT_JAR = FORGE_LIBS / "net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-srg.jar"
FABRIC_API_JAR = DOWNLOADS / "fabric-api-0.92.13+1.20.1.jar"
CONFLICTS_JSON = ROOT / "patches" / "conflicts.json"


def javap_exe() -> str:
    return str(find_jdk17() / "bin" / exe_name("javap"))


def run_javap(jar_paths: list[Path], classes: list[str], flags: list[str] | None = None) -> str:
    if not classes:
        return ""
    if flags is None:
        flags = ["-p", "-c"]
    cp = os.pathsep.join(str(p) for p in jar_paths if p.exists())
    cmd = [javap_exe(), *flags, "-cp", cp, *classes]
    proc = subprocess.run(cmd, capture_output=True, text=True, errors="replace")
    out = proc.stdout
    if proc.stderr:
        out += "\n--- STDERR ---\n" + proc.stderr
    return out


def compact_javap_v(text: str) -> str:
    """Strips huge Constant pool sections from javap -v -p -c while preserving annotations, LVTs, and code."""
    out_lines: list[str] = []
    skip_cp = False
    for ln in text.splitlines():
        if ln == "Constant pool:":
            skip_cp = True
            out_lines.append("Constant pool: <omitted>")
            continue
        if skip_cp:
            if ln.startswith("{"):
                skip_cp = False
                out_lines.append(ln)
            continue
        out_lines.append(ln)
    return "\n".join(out_lines)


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


def load_28_server_fabric_conflicts() -> list[dict]:
    data = json.loads(CONFLICTS_JSON.read_text(encoding="utf-8"))
    out: list[dict] = []
    for row in data.get("conflicts", []):
        if not row.get("active"):
            continue
        if "fabric-api" not in row.get("mods", []):
            continue
        moj = row.get("moj_class", "")
        if moj.startswith("net/minecraft/client/") or moj.startswith("com/mojang/blaze3d/"):
            continue
        out.append(row)
    return out


def probe_d32_forge() -> None:
    # 1. Scan ALL Forge patches for D32 data/resource loading hooks
    keywords = (
        "processConditions",
        "CraftingHelper",
        "ICondition",
        "GeometryLoaderManager",
        "ExtendedBlockModelDeserializer",
        "getIngredient",
        "loadLootTable",
        "PathPackResources",
        "DelegatingPackResources",
        "ResourcePackLoader",
        "\"conditions\"",
        "\"loader\"",
    )
    matched_patches: list[tuple[str, list[str]]] = []
    with zipfile.ZipFile(USERDEV_JAR, "r") as zf:
        for name in sorted(zf.namelist()):
            if not name.endswith(".java.patch"):
                continue
            text = zf.read(name).decode("utf-8", errors="replace")
            hits = [kw for kw in keywords if kw in text]
            if hits:
                matched_patches.append((name, hits))

    index_lines = [f"Matched {len(matched_patches)} Forge .java.patch files for D32 keywords:"]
    for name, hits in matched_patches:
        index_lines.append(f"  - {name}: {', '.join(hits)}")

    explicit_patches = [
        "patches/net/minecraft/world/item/crafting/RecipeManager.java.patch",
        "patches/net/minecraft/server/ServerAdvancementManager.java.patch",
        "patches/net/minecraft/server/packs/resources/SimpleJsonResourceReloadListener.java.patch",
        "patches/net/minecraft/client/renderer/block/model/BlockModel.java.patch",
        "patches/net/minecraft/client/resources/model/ModelBakery.java.patch",
        "patches/net/minecraft/world/level/storage/loot/LootDataManager.java.patch",
        "patches/net/minecraft/world/level/storage/loot/LootDataType.java.patch",
        "patches/net/minecraft/world/item/crafting/Ingredient.java.patch",
        "patches/net/minecraft/world/item/crafting/ShapedRecipe.java.patch",
        "patches/net/minecraft/world/item/crafting/ShapelessRecipe.java.patch",
        "patches/net/minecraft/server/packs/PathPackResources.java.patch",
        "patches/net/minecraft/server/packs/resources/Resource.java.patch",
        "patches/net/minecraft/server/packs/resources/FallbackResourceManager.java.patch",
        "patches/net/minecraft/server/packs/resources/MultiPackResourceManager.java.patch",
        "patches/net/minecraft/server/packs/repository/PackRepository.java.patch",
        "patches/net/minecraft/server/packs/repository/ServerPacksSource.java.patch",
        "patches/net/minecraft/client/resources/ClientPackSource.java.patch",
        "patches/net/minecraft/server/ReloadableServerResources.java.patch",
        "patches/net/minecraft/world/level/storage/loot/LootPool.java.patch",
    ]
    all_to_dump = list(dict.fromkeys([*explicit_patches, *(n for n, _ in matched_patches)]))
    content = "\n".join(index_lines) + "\n\n" + extract_userdev_patches(all_to_dump)
    (OUT / "d32_forge_patches.txt").write_text(content, encoding="utf-8")

    # 2. Dump key Forge API classes involved in D32
    jars = [UNIVERSAL_JAR, FORGE_CLIENT_JAR, *sorted(FORGE_LIBS.rglob("*.jar"))]
    api_classes = [
        "net.minecraftforge.common.crafting.CraftingHelper",
        "net.minecraftforge.common.crafting.conditions.ICondition",
        "net.minecraftforge.common.crafting.conditions.ICondition$IContext",
        "net.minecraftforge.client.model.ExtendedBlockModelDeserializer",
        "net.minecraftforge.client.model.geometry.GeometryLoaderManager",
        "net.minecraftforge.resource.PathPackResources",
        "net.minecraftforge.resource.DelegatingPackResources",
        "net.minecraftforge.resource.ResourcePackLoader",
        "net.minecraftforge.common.crafting.AbstractIngredient",
        "net.minecraftforge.common.crafting.CompoundIngredient",
        "net.minecraftforge.common.crafting.VanillaIngredientSerializer",
    ]
    (OUT / "d32_forge_api_javap.txt").write_text(run_javap(jars, api_classes, ["-p", "-c"]), encoding="utf-8")

    # Also filter ForgeHooks for loot/condition/resource/pack helpers
    fh = run_javap(jars, ["net.minecraftforge.common.ForgeHooks"], ["-p", "-c"])
    blocks = fh.split("\n\n")
    fh_kept = [
        b for b in blocks
        if any(k in b for k in ("loadLootTable", "LootTable", "getBurnTime", "onBlockBreakEvent",
                                "onPlayerSpawnSet", "canEntityDestroy", "onTravelToDimension",
                                "onItemAttributeModifier", "isCorrectToolForDrops", "getCraftingPlayer"))
    ]
    (OUT / "d32_forge_hooks_relevant.txt").write_text("\n\n".join(fh_kept), encoding="utf-8")


def extract_fabric_api_subjars(tmp_dir: Path) -> list[tuple[str, Path]]:
    subjars: list[tuple[str, Path]] = []
    with zipfile.ZipFile(FABRIC_API_JAR, "r") as zf:
        for idx, n in enumerate(sorted(zf.namelist())):
            if n.startswith("META-INF/jars/") and n.endswith(".jar"):
                sp = tmp_dir / f"{idx:03d}_{Path(n).name}"
                sp.write_bytes(zf.read(n))
                subjars.append((Path(n).name, sp))
    return subjars


def probe_d32_fabric_and_nr1() -> None:
    parts: list[str] = []
    with tempfile.TemporaryDirectory() as td:
        subjars = extract_fabric_api_subjars(Path(td))
        all_paths = [FABRIC_API_JAR, *(p for _, p in subjars)]
        target_modules = (
            "fabric-resource-conditions-api-v1",
            "fabric-recipe-api-v1",
            "fabric-resource-loader-v0",
            "fabric-loot-api-v2",
        )
        for name, sp in subjars:
            if not any(m in name for m in target_modules):
                continue
            with zipfile.ZipFile(sp, "r") as szf:
                cls_names = sorted(
                    n[:-6].replace("/", ".")
                    for n in szf.namelist()
                    if n.endswith(".class")
                )
                mixins_jsons = [n for n in sorted(szf.namelist()) if n.endswith(".mixins.json")]
                parts.append(f"==================== MODULE: {name} ({len(cls_names)} classes) ====================")
                for mj in mixins_jsons:
                    parts.append(f"--- {mj} ---")
                    parts.append(szf.read(mj).decode("utf-8", errors="replace"))
                # Filter resource-loader-v0 to key pack/manager/mixin classes so file stays concise
                if "fabric-resource-loader-v0" in name:
                    cls_names = [
                        c for c in cls_names
                        if any(k in c for k in ("ModResourcePack", "ModNioResourcePack", "GroupResourcePack",
                                                "ModResourcePackCreator", "ResourceManager", "Pack", "Mixin"))
                    ]
                parts.append(compact_javap_v(run_javap(all_paths, cls_names, ["-v", "-p", "-c"])))
    (OUT / "d32_fabric_api_javap.txt").write_text("\n".join(parts), encoding="utf-8")

    # Sample NR1 JSON files from cached Top-100 jars (Supplementaries & Cobblemon)
    nr1_parts: list[str] = []
    for pattern, sample_entries in (
        ("*supplementaries*.jar", [
            "data/supplementaries/advancements/adventure/globe.json",
            "data/supplementaries/recipes/altimeter.json",
            "data/supplementaries/recipes/sign_post_bamboo.json",
            "data/supplementaries/recipes/sign_post_cherry.json",
            "data/supplementaries/recipes/sign_post_oak.json",
            "assets/supplementaries/models/block/blackboard.json",
            "assets/supplementaries/models/block/sign_post.json",
            "assets/supplementaries/models/block/timber_frame_loader.json",
        ]),
        ("*cobblemon*.jar", [
            "data/adorn/loot_tables/blocks/cobblemon/apricorn_bench.json",
            "data/adorn/loot_tables/blocks/cobblemon/apricorn_chair.json",
        ]),
    ):
        for jp in sorted(MODS_DIR.glob(pattern)):
            nr1_parts.append(f"==================== {jp.name} ====================")
            with zipfile.ZipFile(jp, "r") as zf:
                names = set(zf.namelist())
                for entry in sample_entries:
                    nr1_parts.append(f"--- {entry} ---")
                    if entry in names:
                        nr1_parts.append(zf.read(entry).decode("utf-8", errors="replace"))
                    else:
                        nr1_parts.append("<NOT FOUND>")
                # Also check any recipe with array ingredients in supplementaries
                if "supplementaries" in jp.name:
                    arr_hits = []
                    for n in sorted(names):
                        if n.startswith("data/supplementaries/recipes/") and n.endswith(".json"):
                            raw = zf.read(n).decode("utf-8", errors="replace")
                            if "sign_post" in n and "\"conditions\"" not in raw:
                                arr_hits.append((n, raw))
                    nr1_parts.append(f"--- sign_post recipes without conditions ({len(arr_hits)}) ---")
                    for n, raw in arr_hits[:5]:
                        nr1_parts.append(f"  FILE: {n}\n{raw}")
    (OUT / "d32_nr1_samples.txt").write_text("\n".join(nr1_parts), encoding="utf-8")


def probe_28_conflicts() -> None:
    rows = load_28_server_fabric_conflicts()
    summary_lines = [f"Total active server-side fabric-api conflicts: {len(rows)}"]
    moj_outer_classes: list[str] = []
    target_inter_classes: set[str] = set()

    for idx, r in enumerate(rows, 1):
        summary_lines.append(
            f"{idx:02d}. {r['moj_class']}#{r['srg_method']}{r['desc_moj']} "
            f"({r['inter_class']}#{r['inter_method']}{r['desc_inter']})\n"
            f"    reason: {r['reason_summary']}"
        )
        outer = r["moj_class"].split("$", 1)[0]
        if outer not in moj_outer_classes:
            moj_outer_classes.append(outer)
        target_inter_classes.add(r["inter_class"])
        target_inter_classes.add(r["inter_class"].split("$", 1)[0])

    # 1. Dump all Forge .java.patch files for those classes
    patch_names = [f"patches/{c}.java.patch" for c in moj_outer_classes]
    patch_text = "\n".join(summary_lines) + "\n\n" + extract_userdev_patches(patch_names)
    (OUT / "conflicts28_forge_patches.txt").write_text(patch_text, encoding="utf-8")

    # 2. Dump relevant Forge API helper classes invoked by those 28 methods
    jars = [UNIVERSAL_JAR, FORGE_CLIENT_JAR, *sorted(FORGE_LIBS.rglob("*.jar"))]
    helper_classes = [
        "net.minecraftforge.items.VanillaInventoryCodeHooks",
        "net.minecraftforge.common.brewing.BrewingRecipeRegistry",
        "net.minecraftforge.event.ForgeEventFactory",
        "net.minecraftforge.common.extensions.IForgeItem",
        "net.minecraftforge.common.extensions.IForgeItemStack",
        "net.minecraftforge.common.extensions.IForgeBlock",
        "net.minecraftforge.common.extensions.IForgeBlockState",
        "net.minecraftforge.common.extensions.IForgeEntity",
        "net.minecraftforge.common.extensions.IForgeLivingEntity",
        "net.minecraftforge.common.util.ITeleporter",
    ]
    (OUT / "conflicts28_forge_helpers_javap.txt").write_text(
        run_javap(jars, helper_classes, ["-p", "-c"]), encoding="utf-8"
    )

    # 3. Find ALL Fabric API mixins referencing any of the target Intermediary classes
    mixin_parts: list[str] = []
    with tempfile.TemporaryDirectory() as td:
        subjars = extract_fabric_api_subjars(Path(td))
        all_paths = [FABRIC_API_JAR, *(p for _, p in subjars)]
        target_bytes = [c.encode("ascii") for c in sorted(target_inter_classes)]
        for mod_name, sp in subjars:
            matched_mixins: list[str] = []
            matched_api_ifaces: list[str] = []
            with zipfile.ZipFile(sp, "r") as szf:
                for n in sorted(szf.namelist()):
                    if not n.endswith(".class"):
                        continue
                    raw = szf.read(n)
                    if b"org/spongepowered/asm/mixin/Mixin" in raw:
                        if any(tb in raw for tb in target_bytes):
                            matched_mixins.append(n[:-6].replace("/", "."))
            if matched_mixins:
                mixin_parts.append(f"==================== FABRIC MODULE: {mod_name} ====================")
                mixin_parts.append(f"Matched mixins ({len(matched_mixins)}): {matched_mixins}")
                with zipfile.ZipFile(sp, "r") as szf:
                    for n in sorted(szf.namelist()):
                        if n.endswith(".mixins.json"):
                            mixin_parts.append(f"--- {n} ---")
                            mixin_parts.append(szf.read(n).decode("utf-8", errors="replace"))
                        elif n.endswith(".class") and "/api/" in n and "$" not in n:
                            matched_api_ifaces.append(n[:-6].replace("/", "."))
                mixin_parts.append(compact_javap_v(run_javap(all_paths, matched_mixins, ["-v", "-p", "-c"])))
                if matched_api_ifaces:
                    mixin_parts.append(f"--- Public API signatures in {mod_name} ---")
                    mixin_parts.append(run_javap(all_paths, matched_api_ifaces[:25], ["-p", "-s"]))
    (OUT / "conflicts28_fabric_mixins.txt").write_text("\n".join(mixin_parts), encoding="utf-8")

    # 4. Dump method-only vanilla SRG vs Forge SRG bytecode for all 28 conflict methods + coupled methods
    extra_methods = [
        ("net/minecraft/tags/TagFile", "m_215966_"),
        ("net/minecraft/world/level/block/entity/AbstractFurnaceBlockEntity", "m_155005_"),
        ("net/minecraft/world/level/block/entity/AbstractFurnaceBlockEntity", "m_266209_"),
    ]
    by_class: dict[str, set[str]] = {}
    for r in rows:
        by_class.setdefault(r["moj_class"], set()).add(r["srg_method"])
    for cls, m in extra_methods:
        by_class.setdefault(cls, set()).add(m)

    bc_parts: list[str] = []
    for moj_cls in sorted(by_class):
        dot = moj_cls.replace("/", ".")
        mnames = sorted(by_class[moj_cls])
        bc_parts.append(f"==================== {moj_cls} methods={mnames} ====================")
        v_txt = run_javap([VANILLA_SRG_CLIENT_JAR], [dot], ["-p", "-c"])
        f_txt = run_javap([FORGE_CLIENT_JAR], [dot], ["-p", "-c"])
        bc_parts.append("--- VANILLA SRG ---")
        bc_parts.append(_filter_blocks(v_txt, mnames, dot))
        bc_parts.append("--- FORGE SRG ---")
        bc_parts.append(_filter_blocks(f_txt, mnames, dot))
    (OUT / "conflicts28_srg_methods.txt").write_text("\n".join(bc_parts), encoding="utf-8")


def _filter_blocks(javap_text: str, method_names: list[str], dot_class: str) -> str:
    blocks = javap_text.split("\n\n")
    out: list[str] = []
    ctor_prefixes = (f" {dot_class}(", f" {dot_class.replace('$', '.')}(")
    for idx, b in enumerate(blocks):
        if idx == 0:
            # class header + fields
            out.append(b)
            continue
        first_line = b.splitlines()[0] if b.splitlines() else ""
        if any(
            (m == "<init>" and any(cp in first_line for cp in ctor_prefixes))
            or f" {m}(" in first_line
            or f".{m}(" in first_line
            for m in method_names
        ):
            out.append(b)
    return "\n\n".join(out)


def main() -> None:
    OUT.mkdir(parents=True, exist_ok=True)
    print("[probe11] Probing D32 Forge patches & API...", flush=True)
    probe_d32_forge()
    print("[probe11] Probing D32 Fabric API & NR1 samples...", flush=True)
    probe_d32_fabric_and_nr1()
    print("[probe11] Probing 28 server fabric-api conflict methods...", flush=True)
    probe_28_conflicts()
    print(f"[probe11] Done. Outputs in {OUT}:", flush=True)
    for p in sorted(OUT.iterdir()):
        print(f"  {p.name:42s} {p.stat().st_size:10d} bytes", flush=True)


if __name__ == "__main__":
    main()
