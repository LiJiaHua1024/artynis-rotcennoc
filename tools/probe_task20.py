"""Read-only ground-truth probe for Task 20 (8 remaining client render conflict methods).

Dumps exact Forge patches, ForgeGradle patched SRG Java sources (exact text ForgeMutator edits),
Forge API Java sources, Fabric API Mixin bytecode/annotations, and Vanilla vs Forge SRG bytecode
for the 8 client render methods into .cache/probe-task20/.
"""

from __future__ import annotations

import os
import subprocess
import tempfile
import zipfile
from pathlib import Path

from env_utils import exe_name, find_jdk17
from mapping_lookup import OfficialMappingTable, remap_desc

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT = CACHE / "probe-task20"

FORGE_LIBS = CACHE / "forge-client" / "libraries"
DOWNLOADS = CACHE / "downloads"
USERDEV_JAR = DOWNLOADS / "forge-1.20.1-47.4.32-userdev.jar"
UNIVERSAL_JAR = DOWNLOADS / "forge-1.20.1-47.4.32-universal.jar"
FORGE_CLIENT_JAR = FORGE_LIBS / "net/minecraftforge/forge/1.20.1-47.4.32/forge-1.20.1-47.4.32-client.jar"
VANILLA_SRG_CLIENT_JAR = FORGE_LIBS / "net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-srg.jar"
FABRIC_API_JAR = DOWNLOADS / "fabric-api-0.92.13+1.20.1.jar"

TARGET_PATCHES = [
    "patches/net/minecraft/client/Minecraft.java.patch",
    "patches/net/minecraft/client/renderer/GameRenderer.java.patch",
    "patches/net/minecraft/client/renderer/LevelRenderer.java.patch",
    "patches/net/minecraft/client/renderer/ShaderInstance.java.patch",
    "patches/net/minecraft/client/renderer/block/LiquidBlockRenderer.java.patch",
    "patches/net/minecraft/client/renderer/chunk/ChunkRenderDispatcher.java.patch",
]

TARGET_SRG_METHODS: dict[str, list[str]] = {
    "net/minecraft/client/Minecraft": ["m_91277_"],
    "net/minecraft/client/renderer/GameRenderer": ["m_109093_"],
    "net/minecraft/client/renderer/LevelRenderer": ["m_109599_"],
    "net/minecraft/client/renderer/ShaderInstance": ["<init>", "m_173340_"],
    "net/minecraft/client/renderer/ShaderInstance$1": ["<init>", "m_142138_"],
    "net/minecraft/client/renderer/block/LiquidBlockRenderer": ["m_234369_", "vertex", "m_110984_"],
    "net/minecraft/client/renderer/chunk/ChunkRenderDispatcher$RenderChunk$RebuildTask": ["m_234467_"],
    "net/minecraft/client/renderer/chunk/ChunkRenderDispatcher$RenderChunk$ChunkCompileTask": ["<init>", "getModelData"],
}

TARGET_INTER_CLASSES = [
    "net/minecraft/class_310",
    "net/minecraft/class_757",
    "net/minecraft/class_761",
    "net/minecraft/class_5944",
    "net/minecraft/class_5944$1",
    "net/minecraft/class_775",
    "net/minecraft/class_846",
    "net/minecraft/class_846$class_851$class_4578",
]

SRG_SOURCE_TARGETS: dict[str, list[tuple[str, str | None, int]]] = {
    "net/minecraft/client/Minecraft.java": [("startUseItem (m_91277_)", "void m_91277_(", 160)],
    "net/minecraft/client/renderer/GameRenderer.java": [("render (m_109093_)", "void m_109093_(", 170)],
    "net/minecraft/client/renderer/LevelRenderer.java": [("renderLevel (m_109599_)", "void m_109599_(", 380)],
    "net/minecraft/client/renderer/ShaderInstance.java": [("full file", None, 600)],
    "net/minecraft/client/renderer/block/LiquidBlockRenderer.java": [("full file", None, 500)],
    "net/minecraft/client/renderer/chunk/ChunkRenderDispatcher.java": [("RebuildTask + ChunkCompileTask", "class ChunkCompileTask", 320)],
    "net/minecraft/client/particle/ParticleEngine.java": [("render (m_107336_)", "void m_107336_(", 110)],
    "net/minecraft/client/renderer/block/BlockRenderDispatcher.java": [("full file", None, 300)],
}


def javap_exe() -> str:
    return str(find_jdk17() / "bin" / exe_name("javap"))


def run_javap(jar_paths: list[Path], classes: list[str], flags: list[str]) -> str:
    if not classes:
        return ""
    cp = os.pathsep.join(str(p) for p in jar_paths if p.exists())
    cmd = [javap_exe(), *flags, "-cp", cp, *classes]
    proc = subprocess.run(cmd, capture_output=True, text=True, errors="replace")
    out = proc.stdout
    if proc.stderr:
        out += "\n--- STDERR ---\n" + proc.stderr
    return out


def compact_javap_v(text: str) -> str:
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


def _filter_blocks(javap_text: str, method_names: list[str], dot_class: str) -> str:
    blocks = javap_text.split("\n\n")
    out: list[str] = []
    ctor_prefixes = (f" {dot_class}(", f" {dot_class.replace('$', '.')}(")
    for idx, b in enumerate(blocks):
        if idx == 0:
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


def find_gradle_jar(rel_path: str) -> Path | None:
    gh = os.environ.get("GRADLE_USER_HOME")
    base = Path(gh) if gh else (Path.home() / ".gradle")
    p = base / rel_path
    return p if p.is_file() else None


def dump_patches() -> None:
    parts: list[str] = []
    with zipfile.ZipFile(USERDEV_JAR, "r") as zf:
        all_names = set(zf.namelist())
        for name in TARGET_PATCHES:
            parts.append(f"==================== {name} ====================")
            if name in all_names:
                parts.append(zf.read(name).decode("utf-8", errors="replace"))
            else:
                parts.append("<NOT PRESENT>")
            parts.append("")
    (OUT / "forge_patches_8.txt").write_text("\n".join(parts), encoding="utf-8")


def dump_patched_srg_sources() -> None:
    patched_jar = find_gradle_jar(
        "caches/minecraftforge/forgegradle/mavenizer/caches/forge/net/minecraftforge/forge/1.20.1-47.4.32/patched.jar"
    )
    parts: list[str] = [f"patched_jar={patched_jar}"]
    if patched_jar is None:
        (OUT / "patched_srg_sources_8.txt").write_text("patched.jar not found\n", encoding="utf-8")
        return
    with zipfile.ZipFile(patched_jar, "r") as zf:
        for entry, targets in SRG_SOURCE_TARGETS.items():
            parts.append(f"\n==================== {entry} ====================")
            if entry not in zf.namelist():
                parts.append("<NOT FOUND>")
                continue
            lines = zf.read(entry).decode("utf-8", errors="replace").splitlines()
            for label, needle, span in targets:
                if needle is None:
                    lo, hi = 1, len(lines)
                else:
                    hit = next((i + 1 for i, ln in enumerate(lines) if needle in ln), None)
                    if hit is None:
                        parts.append(f"--- {label}: needle {needle!r} NOT FOUND (total {len(lines)} lines) ---")
                        continue
                    lo = max(1, hit - 10)
                    hi = min(len(lines), hit + span)
                parts.append(f"--- {label} (lines {lo}..{hi} of {len(lines)}) ---")
                for idx in range(lo, hi + 1):
                    parts.append(f"{idx:4d}: {lines[idx - 1]}")
    (OUT / "patched_srg_sources_8.txt").write_text("\n".join(parts), encoding="utf-8")


def dump_forge_api() -> None:
    src_jar = find_gradle_jar(
        "caches/minecraftforge/forgegradle/mavenizer/caches/maven/forge/net/minecraftforge/forge/1.20.1-47.4.32/forge-1.20.1-47.4.32-sources.jar"
    )
    entries = [
        "net/minecraftforge/client/ForgeHooksClient.java",
        "net/minecraftforge/client/event/InputEvent.java",
        "net/minecraftforge/client/event/RenderLevelStageEvent.java",
        "net/minecraftforge/client/event/ScreenEvent.java",
        "net/minecraftforge/client/extensions/common/IClientFluidTypeExtensions.java",
        "net/minecraftforge/client/extensions/IForgeBakedModel.java",
        "net/minecraftforge/client/ChunkRenderTypeSet.java",
        "net/minecraftforge/client/model/data/ModelData.java",
        "net/minecraftforge/client/model/data/ModelDataManager.java",
    ]
    parts: list[str] = [f"forge_api_sources_jar={src_jar}"]
    if src_jar is not None:
        with zipfile.ZipFile(src_jar, "r") as zf:
            names = set(zf.namelist())
            for e in entries:
                parts.append(f"\n==================== {e} ====================")
                if e not in names:
                    parts.append("<NOT FOUND>")
                    continue
                txt = zf.read(e).decode("utf-8", errors="replace")
                if e.endswith("ForgeHooksClient.java"):
                    # Keep complete ForgeHooksClient with line numbers so no hook signature is missed
                    lines = txt.splitlines()
                    for idx, ln in enumerate(lines, 1):
                        parts.append(f"{idx:4d}: {ln}")
                else:
                    parts.append(txt)
    else:
        jars = [UNIVERSAL_JAR, FORGE_CLIENT_JAR, *sorted(FORGE_LIBS.rglob("*.jar"))]
        cls = [e[:-5].replace("/", ".") for e in entries]
        parts.append(run_javap(jars, cls, ["-p", "-c"]))
    (OUT / "forge_api_sources.txt").write_text("\n".join(parts), encoding="utf-8")


def dump_fabric_mixins() -> None:
    parts: list[str] = []
    target_bytes = [c.encode("ascii") for c in TARGET_INTER_CLASSES]
    with tempfile.TemporaryDirectory() as td:
        subjars: list[tuple[str, Path]] = []
        with zipfile.ZipFile(FABRIC_API_JAR, "r") as zf:
            for idx, n in enumerate(sorted(zf.namelist())):
                if n.startswith("META-INF/jars/") and n.endswith(".jar"):
                    sp = Path(td) / f"{idx:03d}_{Path(n).name}"
                    sp.write_bytes(zf.read(n))
                    subjars.append((Path(n).name, sp))
        all_paths = [FABRIC_API_JAR, *(p for _, p in subjars)]
        for mod_name, sp in subjars:
            matched_mixins: list[str] = []
            with zipfile.ZipFile(sp, "r") as szf:
                for n in sorted(szf.namelist()):
                    if not n.endswith(".class"):
                        continue
                    raw = szf.read(n)
                    cls_dot = n[:-6].replace("/", ".")
                    if (
                        "ShaderProgramImportProcessorMixin" in cls_dot
                        or "FabricShaderProgram" in cls_dot
                        or "FluidRenderHandlerRegistryImpl" in cls_dot
                    ):
                        matched_mixins.append(cls_dot)
                        continue
                    if b"org/spongepowered/asm/mixin/Mixin" in raw:
                        if any(tb in raw for tb in target_bytes):
                            matched_mixins.append(cls_dot)
            if matched_mixins:
                parts.append(f"==================== FABRIC MODULE: {mod_name} ====================")
                parts.append(f"Matched mixins ({len(matched_mixins)}): {matched_mixins}")
                with zipfile.ZipFile(sp, "r") as szf:
                    for n in sorted(szf.namelist()):
                        if n.endswith(".mixins.json"):
                            parts.append(f"--- {n} ---")
                            parts.append(szf.read(n).decode("utf-8", errors="replace"))
                parts.append(compact_javap_v(run_javap(all_paths, matched_mixins, ["-v", "-p", "-c"])))
    (OUT / "fabric_mixins_8.txt").write_text("\n".join(parts), encoding="utf-8")


def dump_vanilla_vs_forge_srg() -> None:
    parts: list[str] = []
    for moj_cls, mnames in TARGET_SRG_METHODS.items():
        dot = moj_cls.replace("/", ".")
        parts.append(f"\n==================== {moj_cls} methods={mnames} ====================")
        v_txt = run_javap([VANILLA_SRG_CLIENT_JAR], [dot], ["-p", "-c", "-l"])
        f_txt = run_javap([FORGE_CLIENT_JAR], [dot], ["-p", "-c", "-l"])
        parts.append("--- VANILLA SRG ---")
        parts.append(_filter_blocks(v_txt, mnames, dot))
        parts.append("--- FORGE SRG ---")
        parts.append(_filter_blocks(f_txt, mnames, dot))
    (OUT / "vanilla_vs_forge_srg_8.txt").write_text("\n".join(parts), encoding="utf-8")


def dump_mojang_names() -> None:
    table = OfficialMappingTable()
    lines = ["Exact Mojang method names for the 8 Task 20 methods:"]
    checks = [
        ("net/minecraft/client/Minecraft", "m_91277_", "()V"),
        ("net/minecraft/client/renderer/GameRenderer", "m_109093_", "(FJZ)V"),
        ("net/minecraft/client/renderer/LevelRenderer", "m_109599_", "(Lcom/mojang/blaze3d/vertex/PoseStack;FJZLnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/GameRenderer;Lnet/minecraft/client/renderer/LightTexture;Lorg/joml/Matrix4f;)V"),
        ("net/minecraft/client/renderer/ShaderInstance", "<init>", "(Lnet/minecraft/server/packs/resources/ResourceProvider;Ljava/lang/String;Lcom/mojang/blaze3d/vertex/VertexFormat;)V"),
        ("net/minecraft/client/renderer/ShaderInstance", "m_173340_", "(Lnet/minecraft/server/packs/resources/ResourceProvider;Lcom/mojang/blaze3d/shaders/Program$Type;Ljava/lang/String;)Lcom/mojang/blaze3d/shaders/Program;"),
        ("net/minecraft/client/renderer/ShaderInstance$1", "m_142138_", "(ZLjava/lang/String;)Ljava/lang/String;"),
        ("net/minecraft/client/renderer/block/LiquidBlockRenderer", "m_234369_", "(Lnet/minecraft/world/level/BlockAndTintGetter;Lnet/minecraft/core/BlockPos;Lcom/mojang/blaze3d/vertex/VertexConsumer;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/material/FluidState;)V"),
        ("net/minecraft/client/renderer/chunk/ChunkRenderDispatcher$RenderChunk$RebuildTask", "m_234467_", "(FFFLnet/minecraft/client/renderer/ChunkBufferBuilderPack;)Lnet/minecraft/client/renderer/chunk/ChunkRenderDispatcher$RenderChunk$RebuildTask$CompileResults;"),
    ]
    for moj, srg, desc in checks:
        obf_cls = table.moj_to_obf.get(moj)
        found = "<init>" if srg == "<init>" else None
        if found is None and obf_cls is not None:
            for mname, mdesc, obf_m in table.moj_methods_to_obf.get(moj, []):
                obf_desc = remap_desc(mdesc, table.moj_to_obf)
                msrg = table.obf_method_to_srg.get(obf_cls, {}).get((obf_m, obf_desc), obf_m)
                if msrg == srg and mdesc == desc:
                    found = mname
                    break
        lines.append(f"  {moj}#{srg}{desc} -> {found}")
    (OUT / "mojang_names_8.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")


def main() -> None:
    OUT.mkdir(parents=True, exist_ok=True)
    print("[probe20] Resolving exact Mojang method names...", flush=True)
    dump_mojang_names()
    print("[probe20] Dumping Forge patches...", flush=True)
    dump_patches()
    print("[probe20] Dumping ForgeGradle patched SRG sources...", flush=True)
    dump_patched_srg_sources()
    print("[probe20] Dumping Forge API sources...", flush=True)
    dump_forge_api()
    print("[probe20] Dumping Fabric API mixins...", flush=True)
    dump_fabric_mixins()
    print("[probe20] Dumping Vanilla vs Forge SRG bytecode...", flush=True)
    dump_vanilla_vs_forge_srg()
    print(f"[probe20] Done. Outputs in {OUT}:", flush=True)
    for p in sorted(OUT.iterdir()):
        print(f"  {p.name:36s} {p.stat().st_size:10d} bytes", flush=True)


if __name__ == "__main__":
    main()
