"""Task 26 (init direction) end-to-end reproduction & clean-path verification suite.

Builds synthetic Fabric, Forge (SRG), and Compat probe jars (prefixed t26_init_*, zero third-party
mod references) and runs 1 KnotServer boot + 1 Xvfb KnotClient boot to verify:
  - Defects INIT-1 .. INIT-6 (reproducible failures on unmodified kernel, passing after fix)
  - Clean initialization paths C1 .. C6 (actively verified at runtime on KnotServer & KnotClient)
"""

from __future__ import annotations

import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import threading
import time
import zipfile
from pathlib import Path

from env_utils import (
    default_low_priority,
    default_max_threads,
    java17_exe,
    javac17_exe,
    jvm_thread_limit_args,
    run_subprocess,
)
from verify_bytecode import build_fabric_client_classpath
from verify_fabric_api import (
    CACHE,
    FABRIC_API_JAR,
    KERNEL_JAR,
    PATCHES_JAR,
    ROOT,
    get_fabric_classpath,
)

OUT_LOGS = CACHE / "logs" / "t26-init"
BUILD_ROOT = CACHE / "tools-build" / "t26-init"

PRIMITIVE_DESCS = {
    "boolean": "Z",
    "byte": "B",
    "char": "C",
    "short": "S",
    "int": "I",
    "long": "J",
    "float": "F",
    "double": "D",
    "void": "V",
}


def extract_fapi_subjars() -> list[Path]:
    dst_dir = BUILD_ROOT / "fapi-subjars"
    dst_dir.mkdir(parents=True, exist_ok=True)
    out: list[Path] = []
    with zipfile.ZipFile(FABRIC_API_JAR, "r") as zf:
        for name in sorted(zf.namelist()):
            if name.startswith("META-INF/jars/") and name.endswith(".jar"):
                if any(k in name for k in ("registry-sync", "lifecycle-events", "api-base")):
                    dst = dst_dir / Path(name).name
                    if not dst.is_file():
                        dst.write_bytes(zf.read(name))
                    out.append(dst)
    return out


def _moj_type_to_obf_desc(moj_type: str, moj_cls_to_obf: dict[str, str]) -> str:
    arr = 0
    t = moj_type.strip()
    while t.endswith("[]"):
        arr += 1
        t = t[:-2].strip()
    prefix = "[" * arr
    if t in PRIMITIVE_DESCS:
        return prefix + PRIMITIVE_DESCS[t]
    slash = t.replace(".", "/")
    obf = moj_cls_to_obf.get(slash, slash)
    return f"{prefix}L{obf};"


def resolve_intermediary_symbols() -> dict[str, str]:
    moj_map = CACHE / "forge-client/libraries/net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-mappings.txt"
    mcp_zip = CACHE / "downloads/mcp_config-1.20.1-20230612.114412.zip"
    inter_jar = CACHE / "downloads/intermediary-1.20.1-v2.jar"

    moj_cls_to_obf: dict[str, str] = {}
    moj_fields: dict[tuple[str, str], str] = {}
    moj_methods_raw: list[tuple[str, str, tuple[str, ...], str, str]] = []

    cur_moj: str | None = None
    line_num_re = re.compile(r"^\d+:\d+:")
    for raw_line in moj_map.read_text(encoding="utf-8").splitlines():
        if not raw_line or raw_line.startswith("#"):
            continue
        if not raw_line[0].isspace():
            if " -> " in raw_line and raw_line.endswith(":"):
                m_cls, o_cls = raw_line[:-1].split(" -> ", 1)
                cur_moj = m_cls.strip().replace(".", "/")
                moj_cls_to_obf[cur_moj] = o_cls.strip().replace(".", "/")
            else:
                cur_moj = None
        elif cur_moj is not None and " -> " in raw_line:
            lhs, obf_member = raw_line.strip().split(" -> ", 1)
            lhs = line_num_re.sub("", lhs).strip()
            obf_member = obf_member.strip()
            if "(" in lhs and lhs.endswith(")"):
                ret_and_name, arg_str = lhs[:-1].split("(", 1)
                ret_type, m_name = ret_and_name.rsplit(" ", 1)
                args = tuple(a.strip() for a in arg_str.split(",") if a.strip())
                moj_methods_raw.append((cur_moj, m_name.strip(), args, ret_type.strip(), obf_member))
            else:
                _, f_name = lhs.rsplit(" ", 1)
                moj_fields[(cur_moj, f_name.strip())] = obf_member

    moj_methods: dict[tuple[str, str, tuple[str, ...]], tuple[str, str]] = {}
    for c_moj, m_name, args, ret_type, obf_member in moj_methods_raw:
        obf_desc = "(" + "".join(_moj_type_to_obf_desc(a, moj_cls_to_obf) for a in args) + ")" + _moj_type_to_obf_desc(ret_type, moj_cls_to_obf)
        moj_methods[(c_moj, m_name, args)] = (obf_member, obf_desc)

    obf_cls_to_inter: dict[str, str] = {}
    obf_field_to_inter: dict[str, dict[str, str]] = {}
    obf_method_to_inter: dict[str, dict[tuple[str, str], str]] = {}
    with zipfile.ZipFile(inter_jar, "r") as zf:
        tiny_lines = zf.read("mappings/mappings.tiny").decode("utf-8").splitlines()
    cur_obf: str | None = None
    for line in tiny_lines[1:]:
        if line.startswith("c\t"):
            p = line.split("\t")
            cur_obf = p[1]
            obf_cls_to_inter[cur_obf] = p[2]
        elif line.startswith("\tf\t") and cur_obf is not None:
            p = line.split("\t")
            obf_field_to_inter.setdefault(cur_obf, {})[p[3]] = p[4]
        elif line.startswith("\tm\t") and cur_obf is not None:
            p = line.split("\t")
            obf_method_to_inter.setdefault(cur_obf, {})[(p[3], p[2])] = p[4]

    obf_method_to_srg: dict[str, dict[tuple[str, str], str]] = {}
    with zipfile.ZipFile(mcp_zip, "r") as zf:
        tsrg_lines = zf.read("config/joined.tsrg").decode("utf-8").splitlines()
    cur_obf = None
    for line in tsrg_lines[1:]:
        if not line:
            continue
        if not line.startswith("\t"):
            cur_obf = line.split(" ")[0]
        elif not line.startswith("\t\t") and cur_obf is not None:
            p = line[1:].split(" ")
            if len(p) == 4 and p[1].startswith("("):
                obf_method_to_srg.setdefault(cur_obf, {})[(p[0], p[1])] = p[2]

    def inter_cls(moj_c: str) -> str:
        obf_c = moj_cls_to_obf[moj_c]
        return obf_cls_to_inter.get(obf_c, moj_c)

    def inter_field(moj_c: str, f_name: str) -> str:
        obf_c = moj_cls_to_obf[moj_c]
        obf_f = moj_fields[(moj_c, f_name)]
        res = obf_field_to_inter.get(obf_c, {}).get(obf_f)
        if not res:
            raise KeyError(f"Missing Intermediary field mapping for {moj_c}.{f_name} ({obf_c}.{obf_f})")
        return res

    def inter_method(moj_c: str, m_name: str, args: tuple[str, ...]) -> str:
        obf_c = moj_cls_to_obf[moj_c]
        obf_m, obf_desc = moj_methods[(moj_c, m_name, args)]
        res = obf_method_to_inter.get(obf_c, {}).get((obf_m, obf_desc))
        if not res:
            raise KeyError(f"Missing Intermediary method mapping for {moj_c}.{m_name}{args} ({obf_c}.{obf_m}{obf_desc})")
        return res

    def srg_method(moj_c: str, m_name: str, args: tuple[str, ...]) -> str:
        obf_c = moj_cls_to_obf[moj_c]
        obf_m, obf_desc = moj_methods[(moj_c, m_name, args)]
        return obf_method_to_srg.get(obf_c, {}).get((obf_m, obf_desc), obf_m)

    return {
        "Ingredient": inter_cls("net/minecraft/world/item/crafting/Ingredient"),
        "Ingredient_fromJson2": inter_method(
            "net/minecraft/world/item/crafting/Ingredient",
            "fromJson",
            ("com.google.gson.JsonElement", "boolean"),
        ),
        "BuiltInRegistries": inter_cls("net/minecraft/core/registries/BuiltInRegistries"),
        "BIR_RECIPE_SERIALIZER": inter_field("net/minecraft/core/registries/BuiltInRegistries", "RECIPE_SERIALIZER"),
        "BIR_LOOT_CONDITION_TYPE": inter_field("net/minecraft/core/registries/BuiltInRegistries", "LOOT_CONDITION_TYPE"),
        "Registry": inter_cls("net/minecraft/core/Registry"),
        "Registry_containsKey": inter_method(
            "net/minecraft/core/Registry",
            "containsKey",
            ("net.minecraft.resources.ResourceLocation",),
        ),
        "ResourceLocation": inter_cls("net/minecraft/resources/ResourceLocation"),
        "ResourceKey": inter_cls("net/minecraft/resources/ResourceKey"),
        "ResourceKey_createRegistryKey_srg": srg_method(
            "net/minecraft/resources/ResourceKey",
            "createRegistryKey",
            ("net.minecraft.resources.ResourceLocation",),
        ),
        "Fluids": inter_cls("net/minecraft/world/level/material/Fluids"),
        "Fluids_WATER": inter_field("net/minecraft/world/level/material/Fluids", "WATER"),
        "Fluid": inter_cls("net/minecraft/world/level/material/Fluid"),
        "ItemBlockRenderTypes": inter_cls("net/minecraft/client/renderer/ItemBlockRenderTypes"),
        "RenderType": inter_cls("net/minecraft/client/renderer/RenderType"),
        "RenderType_translucent": inter_method("net/minecraft/client/renderer/RenderType", "translucent", ()),
        "BoneMealItem": inter_cls("net/minecraft/world/item/BoneMealItem"),
        "BoneMealItem_useOn": inter_method(
            "net/minecraft/world/item/Item",
            "useOn",
            ("net.minecraft.world.item.context.UseOnContext",),
        ),
        "BoneMealItem_growCrop": inter_method(
            "net/minecraft/world/item/BoneMealItem",
            "growCrop",
            (
                "net.minecraft.world.item.ItemStack",
                "net.minecraft.world.level.Level",
                "net.minecraft.core.BlockPos",
            ),
        ),
        "UseOnContext": inter_cls("net/minecraft/world/item/context/UseOnContext"),
        "InteractionResult": inter_cls("net/minecraft/world/InteractionResult"),
        "ItemStack": inter_cls("net/minecraft/world/item/ItemStack"),
        "Level": inter_cls("net/minecraft/world/level/Level"),
        "BlockPos": inter_cls("net/minecraft/core/BlockPos"),
        "Bootstrap": inter_cls("net/minecraft/server/Bootstrap"),
        "Bootstrap_bootStrap": inter_method("net/minecraft/server/Bootstrap", "bootStrap", ()),
        "Bootstrap_bootStrap_srg": srg_method("net/minecraft/server/Bootstrap", "bootStrap", ()),
    }


def ensure_intermediary_compile_jar(low_priority: bool) -> Path:
    out_jar = BUILD_ROOT / "mc-intermediary-compile.jar"
    if out_jar.is_file() and out_jar.stat().st_size > 1_000_000:
        return out_jar

    rem_dir = BUILD_ROOT / "srg-remapper"
    if rem_dir.exists():
        shutil.rmtree(rem_dir)
    rem_dir.mkdir(parents=True, exist_ok=True)
    src = rem_dir / "T26InitSrgJarRemapper.java"
    src.write_text(
        """
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.commons.Remapper;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public final class T26InitSrgJarRemapper {
    public static void main(String[] args) throws Exception {
        Path mojMap = Paths.get(args[0]);
        Path mcpZip = Paths.get(args[1]);
        Path interJar = Paths.get(args[2]);
        Path srgClient = Paths.get(args[3]);
        Path outJar = Paths.get(args[4]);

        SrgToIntermediaryMapper mapper = new SrgToIntermediaryMapper();
        mapper.load(mojMap, mcpZip, interJar, srgClient);
        Remapper remapper = mapper.createRemapper();

        Files.createDirectories(outJar.getParent());
        Set<String> seen = new HashSet<>();
        try (ZipFile zf = new ZipFile(srgClient.toFile());
             JarOutputStream jos = new JarOutputStream(Files.newOutputStream(outJar))) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                String name = ze.getName();
                if (!name.endsWith(".class") || name.startsWith("META-INF/")) continue;
                byte[] raw;
                try (InputStream is = zf.getInputStream(ze)) {
                    raw = is.readAllBytes();
                }
                byte[] remapped = mapper.remapClassToBytes(raw, remapper);
                String outName = new ClassReader(remapped).getClassName() + ".class";
                if (seen.add(outName)) {
                    jos.putNextEntry(new JarEntry(outName));
                    jos.write(remapped);
                    jos.closeEntry();
                }
            }
        }
    }
}
""",
        encoding="utf-8",
    )
    cp_entries, _ = get_fabric_classpath("client")
    cp = os.pathsep.join([str(KERNEL_JAR), *cp_entries])
    run_subprocess(
        [javac17_exe(), "-proc:none", "-encoding", "UTF-8", "-cp", cp, "-d", str(rem_dir), str(src)],
        check=True,
        low_priority=low_priority,
    )

    moj_map = CACHE / "forge-client/libraries/net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-mappings.txt"
    mcp_zip = CACHE / "downloads/mcp_config-1.20.1-20230612.114412.zip"
    inter_jar = CACHE / "downloads/intermediary-1.20.1-v2.jar"
    srg_client = CACHE / "forge-client/libraries/net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-srg.jar"
    run_subprocess(
        [
            java17_exe(),
            "-cp",
            os.pathsep.join([str(rem_dir), cp]),
            "T26InitSrgJarRemapper",
            str(moj_map),
            str(mcp_zip),
            str(inter_jar),
            str(srg_client),
            str(out_jar),
        ],
        check=True,
        low_priority=low_priority,
    )
    return out_jar


def pack_jar(src_dir: Path, out_jar: Path) -> Path:
    out_jar.parent.mkdir(parents=True, exist_ok=True)
    if out_jar.exists():
        out_jar.unlink()
    with zipfile.ZipFile(out_jar, "w", zipfile.ZIP_DEFLATED) as zf:
        mf = src_dir / "META-INF" / "MANIFEST.MF"
        if mf.is_file():
            zf.write(mf, "META-INF/MANIFEST.MF")
        for p in sorted(src_dir.rglob("*")):
            if p.is_file():
                rel = p.relative_to(src_dir).as_posix()
                if rel == "META-INF/MANIFEST.MF":
                    continue
                zf.write(p, rel)
    return out_jar


def build_t26_init_jars(syms: dict[str, str], low_priority: bool) -> tuple[Path, Path, Path]:
    fapi_jars = extract_fapi_subjars()
    mc_inter_jar = ensure_intermediary_compile_jar(low_priority)
    cp_client_raw, _ = get_fabric_classpath("client")
    cp_client_inter = [
        str(mc_inter_jar),
        *(c for c in cp_client_raw if not c.endswith("minecraft-1.20.1-client.jar")),
    ]

    def dot(internal: str) -> str:
        return internal.replace("/", ".")

    # --- 1. Fabric probe jar (t26_init_fabric) ---
    fab_src = BUILD_ROOT / "fab-src"
    fab_cls = BUILD_ROOT / "fab-cls"
    for d in (fab_src, fab_cls):
        if d.exists():
            shutil.rmtree(d)
        d.mkdir(parents=True, exist_ok=True)

    (fab_src / "t26/init/fab").mkdir(parents=True, exist_ok=True)
    (fab_src / "t26/init/fab/mixin").mkdir(parents=True, exist_ok=True)

    (fab_src / "t26/init/fab/T26InitFabricMod.java").write_text(
        f"""package t26.init.fab;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonParser;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.registry.DynamicRegistries;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.*;

public final class T26InitFabricMod implements ModInitializer {{
    public static final Map<String, Object> REPORT = Collections.synchronizedMap(new LinkedHashMap<>());

    @Override
    public void onInitialize() {{
        ClassLoader cl = T26InitFabricMod.class.getClassLoader();
        try {{
            Object waterFluid = {dot(syms['Fluids'])}.{syms['Fluids_WATER']};
            Method getFluidType = waterFluid.getClass().getMethod("getFluidType");
            Object waterType = getFluidType.invoke(waterFluid);
            Class<?> rmCls = Class.forName("net.minecraftforge.registries.RegistryManager", true, cl);
            Object vanillaRm = rmCls.getField("VANILLA").get(null);
            Object blockRl = new {dot(syms['ResourceLocation'])}("minecraft", "block");
            Object vanillaBlockReg = rmCls.getMethod("getRegistry", {dot(syms['ResourceLocation'])}.class).invoke(vanillaRm, blockRl);
            REPORT.put("c3_water_fluid_type_present", waterType != null);
            REPORT.put("c3_vanilla_snapshot_block_present", vanillaBlockReg != null);
        }} catch (Throwable t) {{
            REPORT.put("c3_error", t.toString());
        }}

        try {{
            Object ing = {dot(syms['Ingredient'])}.{syms['Ingredient_fromJson2']}(
                    JsonParser.parseString("{{\\"item\\":\\"minecraft:stick\\"}}"), false);
            REPORT.put("init1_vanilla_ingredient_ok", ing != null);
        }} catch (Throwable t) {{
            REPORT.put("init1_vanilla_ingredient_ok", false);
            REPORT.put("init1_vanilla_ingredient_err", t.toString());
        }}

        try {{
            Class<?> ch = Class.forName("net.minecraftforge.common.crafting.CraftingHelper", true, cl);
            Object cond = ch.getMethod("getCondition", com.google.gson.JsonObject.class)
                    .invoke(null, JsonParser.parseString("{{\\"type\\":\\"forge:mod_loaded\\",\\"modid\\":\\"forge\\"}}").getAsJsonObject());
            Object nbtIng = ch.getMethod("getIngredient", com.google.gson.JsonElement.class, boolean.class)
                    .invoke(null, JsonParser.parseString("{{\\"type\\":\\"forge:nbt\\",\\"item\\":\\"minecraft:stick\\",\\"nbt\\":\\"{{Damage:0}}\\"}}"), false);
            REPORT.put("init1_crafting_helper_serializers_ok", cond != null && nbtIng != null);
        }} catch (Throwable t) {{
            REPORT.put("init1_crafting_helper_serializers_ok", false);
            REPORT.put("init1_crafting_helper_err", (t.getCause() != null ? t.getCause() : t).toString());
        }}

        try {{
            {dot(syms['ResourceLocation'])} condRecKey = new {dot(syms['ResourceLocation'])}("forge", "conditional");
            {dot(syms['ResourceLocation'])} lootIdKey = new {dot(syms['ResourceLocation'])}("forge", "loot_table_id");
            {dot(syms['ResourceLocation'])} lootToolKey = new {dot(syms['ResourceLocation'])}("forge", "can_tool_perform_action");
            boolean hasCondRecipe = (({dot(syms['Registry'])}<?>) {dot(syms['BuiltInRegistries'])}.{syms['BIR_RECIPE_SERIALIZER']}).{syms['Registry_containsKey']}(condRecKey);
            boolean hasLootId = (({dot(syms['Registry'])}<?>) {dot(syms['BuiltInRegistries'])}.{syms['BIR_LOOT_CONDITION_TYPE']}).{syms['Registry_containsKey']}(lootIdKey);
            boolean hasLootTool = (({dot(syms['Registry'])}<?>) {dot(syms['BuiltInRegistries'])}.{syms['BIR_LOOT_CONDITION_TYPE']}).{syms['Registry_containsKey']}(lootToolKey);

            Class<?> frCls = Class.forName("net.minecraftforge.registries.ForgeRegistries", true, cl);
            Class<?> ifrCls = Class.forName("net.minecraftforge.registries.IForgeRegistry", true, cl);
            Object dispReg = frCls.getField("DISPLAY_CONTEXTS").get(null);
            if (dispReg instanceof java.util.function.Supplier<?> dispSup) dispReg = dispSup.get();
            Collection<?> dispVals = dispReg != null
                    ? (Collection<?>) ifrCls.getMethod("getValues").invoke(dispReg)
                    : java.util.List.of();

            Object attrReg = frCls.getField("ATTRIBUTES").get(null);
            if (attrReg instanceof java.util.function.Supplier<?> attrSup) attrReg = attrSup.get();
            Object reachVal = attrReg != null
                    ? ifrCls.getMethod("getValue", {dot(syms['ResourceLocation'])}.class)
                            .invoke(attrReg, new {dot(syms['ResourceLocation'])}("forge", "reach_distance"))
                    : null;
            Object attackVal = attrReg != null
                    ? ifrCls.getMethod("getValue", {dot(syms['ResourceLocation'])}.class)
                            .invoke(attrReg, new {dot(syms['ResourceLocation'])}("forge", "attack_range"))
                    : null;

            boolean sawBiomeMod = false;
            boolean sawStructMod = false;
            for (var entry : DynamicRegistries.getDynamicRegistries()) {{
                Object rk = entry.getClass().getRecordComponents()[0].getAccessor().invoke(entry);
                String rkStr = String.valueOf(rk);
                if (rkStr.contains("forge:biome_modifier")) sawBiomeMod = true;
                if (rkStr.contains("forge:structure_modifier")) sawStructMod = true;
            }}

            REPORT.put("init1_has_conditional_recipe", hasCondRecipe);
            REPORT.put("init1_has_loot_conditions", hasLootId && hasLootTool);
            REPORT.put("init1_display_contexts_count", dispVals.size());
            REPORT.put("init1_attribute_aliases_ok", reachVal != null && attackVal != null);
            REPORT.put("init1_early_forge_datapack_regs_ok", sawBiomeMod && sawStructMod);
        }} catch (Throwable t) {{
            REPORT.put("init1_registries_err", (t.getCause() != null ? t.getCause() : t).toString());
        }}

        try {{
            Class<?> fmCls = Class.forName("net.minecraftforge.common.ForgeMod", true, cl);
            Field attrDrField = fmCls.getDeclaredField("ATTRIBUTES");
            attrDrField.setAccessible(true);
            Object attrDr = attrDrField.get(null);
            Collection<?> entries = (Collection<?>) attrDr.getClass().getMethod("getEntries").invoke(attrDr);
            Field seenField = attrDr.getClass().getDeclaredField("seenRegisterEvent");
            seenField.setAccessible(true);
            boolean seenReg = seenField.getBoolean(attrDr);
            REPORT.put("init1_deferred_entries_count", entries.size());
            REPORT.put("init1_deferred_seen_register_event", seenReg);
        }} catch (Throwable t) {{
            REPORT.put("init1_deferred_err", t.toString());
        }}

        try {{
            Class<?> bmi = Class.forName("{dot(syms['BoneMealItem'])}", true, cl);
            REPORT.put("init3_bonemeal_loaded", bmi != null);
            REPORT.put("init3_dyn_plugin_getmixins_called", T26InitDynMixinPlugin.GET_MIXINS_CALLED);
        }} catch (Throwable t) {{
            REPORT.put("init3_bonemeal_loaded", false);
            REPORT.put("init3_bonemeal_err", t.toString());
        }}

        flushReport();
    }}

    public static void flushReport() {{
        String out = System.getProperty("t26.init.fabric.out", "");
        if (out.isEmpty()) return;
        try {{
            REPORT.put("init5_compat_late_mixin_applied",
                    Boolean.getBoolean("t26.init.compat.late.mixin.applied"));
            Files.createDirectories(Paths.get(out).getParent());
            Files.writeString(Paths.get(out), new GsonBuilder().setPrettyPrinting().create().toJson(REPORT), StandardCharsets.UTF_8);
        }} catch (Throwable ignored) {{
        }}
    }}
}}
""",
        encoding="utf-8",
    )

    (fab_src / "t26/init/fab/T26InitFabricClientMod.java").write_text(
        f"""package t26.init.fab;

import net.fabricmc.api.ClientModInitializer;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

public final class T26InitFabricClientMod implements ClientModInitializer {{
    @Override
    public void onInitializeClient() {{
        ClassLoader cl = T26InitFabricClientMod.class.getClassLoader();
        try {{
            Class<?> cml = Class.forName("net.minecraftforge.client.loading.ClientModLoader", true, cl);
            boolean isLoading = (boolean) cml.getMethod("isLoading").invoke(null);
            T26InitFabricMod.REPORT.put("init6_client_mod_loader_is_loading_during_fabric_client_init", isLoading);
        }} catch (Throwable t) {{
            T26InitFabricMod.REPORT.put("init6_client_err", t.toString());
        }}
        try {{
            Class<?> ibrt = Class.forName("{dot(syms['ItemBlockRenderTypes'])}", true, cl);
            Method setLayer = ibrt.getMethod(
                    "setRenderLayer",
                    {dot(syms['Fluid'])}.class,
                    {dot(syms['RenderType'])}.class
            );
            setLayer.invoke(
                    null,
                    {dot(syms['Fluids'])}.{syms['Fluids_WATER']},
                    {dot(syms['RenderType'])}.{syms['RenderType_translucent']}()
            );
            T26InitFabricMod.REPORT.put("init6_early_set_render_layer_ok", true);
        }} catch (Throwable t) {{
            Throwable cause = (t instanceof InvocationTargetException && t.getCause() != null) ? t.getCause() : t;
            T26InitFabricMod.REPORT.put("init6_early_set_render_layer_ok", false);
            T26InitFabricMod.REPORT.put("init6_early_set_render_layer_err", cause.toString());
        }}
        T26InitFabricMod.flushReport();
    }}
}}
""",
        encoding="utf-8",
    )

    (fab_src / "t26/init/fab/T26InitDynMixinPlugin.java").write_text(
        """package t26.init.fab;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import java.util.List;
import java.util.Set;

public final class T26InitDynMixinPlugin implements IMixinConfigPlugin {
    public static volatile boolean GET_MIXINS_CALLED = false;

    @Override public void onLoad(String mixinPackage) {}
    @Override public String getRefMapperConfig() { return null; }
    @Override public boolean shouldApplyMixin(String targetClassName, String mixinClassName) { return true; }
    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

    @Override
    public List<String> getMixins() {
        GET_MIXINS_CALLED = true;
        return List.of("T26InitDynBoneMealMixin");
    }

    @Override public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
    @Override public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
""",
        encoding="utf-8",
    )

    use_on_sig = f"{syms['BoneMealItem_useOn']}(L{syms['UseOnContext']};)L{syms['InteractionResult']};"
    grow_crop_target = f"L{syms['BoneMealItem']};{syms['BoneMealItem_growCrop']}(L{syms['ItemStack']};L{syms['Level']};L{syms['BlockPos']};)Z"

    (fab_src / "t26/init/fab/mixin/T26InitDynBoneMealMixin.java").write_text(
        f"""package t26.init.fab.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = {dot(syms['BoneMealItem'])}.class, remap = false)
public abstract class T26InitDynBoneMealMixin {{
    @Inject(
            method = "{use_on_sig}",
            at = @At(value = "INVOKE", target = "{grow_crop_target}"),
            remap = false
    )
    private void t26Init$onGrowCrop({dot(syms['UseOnContext'])} ctx, CallbackInfoReturnable<{dot(syms['InteractionResult'])}> cir) {{
        System.setProperty("t26.init.dyn.mixin.hit", "true");
    }}
}}
""",
        encoding="utf-8",
    )



    fab_cp = os.pathsep.join([*cp_client_inter, *(str(j) for j in fapi_jars)])
    fab_java_files = [str(p) for p in sorted(fab_src.rglob("*.java"))]
    run_subprocess(
        [javac17_exe(), "-proc:none", "-encoding", "UTF-8", "-cp", fab_cp, "-d", str(fab_cls), *fab_java_files],
        check=True,
        low_priority=low_priority,
    )

    (fab_cls / "fabric.mod.json").write_text(
        json.dumps(
            {
                "schemaVersion": 1,
                "id": "t26_init_fabric",
                "version": "0.1.0",
                "name": "T26 Init Fabric Probe",
                "environment": "*",
                "entrypoints": {
                    "main": ["t26.init.fab.T26InitFabricMod"],
                    "client": ["t26.init.fab.T26InitFabricClientMod"],
                },
                "mixins": ["t26_init_fabric.mixins.json"],
            },
            indent=2,
        ),
        encoding="utf-8",
    )
    (fab_cls / "t26_init_fabric.mixins.json").write_text(
        json.dumps(
            {
                "required": True,
                "minVersion": "0.8",
                "package": "t26.init.fab.mixin",
                "compatibilityLevel": "JAVA_17",
                "plugin": "t26.init.fab.T26InitDynMixinPlugin",
                "mixins": [],
                "client": [],
                "injectors": {"defaultRequire": 1},
            },
            indent=2,
        ),
        encoding="utf-8",
    )
    fab_jar = pack_jar(fab_cls, BUILD_ROOT / "t26_init_fabric_probe.jar")

    # --- 2. Forge probe jar (t26_init_forge, compiled against real Forge SRG jars) ---
    fg_src = BUILD_ROOT / "forge-src"
    fg_cls = BUILD_ROOT / "forge-cls"
    for d in (fg_src, fg_cls):
        if d.exists():
            shutil.rmtree(d)
        d.mkdir(parents=True, exist_ok=True)
    (fg_src / "t26/init/forge").mkdir(parents=True, exist_ok=True)

    (fg_src / "t26/init/forge/T26InitForgeConnector.java").write_text(
        """package t26.init.forge;

import net.minecraftforge.fml.loading.LoadingModList;
import net.minecraftforge.fml.loading.moddiscovery.ModFileInfo;
import net.minecraftforge.forgespi.language.ModFileScanData;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.connect.IMixinConnector;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;

public final class T26InitForgeConnector implements IMixinConnector {
    public static volatile boolean SCAN_RESULT_NON_NULL = false;
    public static volatile boolean SCAN_FOUND_MOD_ANNOTATION = false;
    public static volatile boolean TRANSFORMER_WRAPPER_ALREADY_INSTALLED = false;
    public static volatile String CONNECTOR_ERROR = "";

    @Override
    public void connect() {
        try {
            Mixins.addConfiguration("t26_init_forge.mixins.json");
            ModFileInfo mfi = LoadingModList.get().getModFileById("t26_init_forge");
            ModFileScanData scan = mfi != null ? mfi.getFile().getScanResult() : null;
            SCAN_RESULT_NON_NULL = scan != null;
            if (scan != null) {
                SCAN_FOUND_MOD_ANNOTATION = scan.getAnnotations().stream()
                        .anyMatch(a -> "t26.init.forge.T26InitForgeMod".equals(a.clazz().getClassName()));
            }
            ClassLoader cl = T26InitForgeConnector.class.getClassLoader();
            Field delField = cl.getClass().getDeclaredField("delegate");
            delField.setAccessible(true);
            Object delegate = delField.get(cl);
            Field mtField = delegate.getClass().getDeclaredField("mixinTransformer");
            mtField.setAccessible(true);
            Object mt = mtField.get(delegate);
            if (mt != null) {
                if (Proxy.isProxyClass(mt.getClass())) {
                    Object ih = Proxy.getInvocationHandler(mt);
                    TRANSFORMER_WRAPPER_ALREADY_INSTALLED = ih.getClass().getName().contains("ArtynisMixinErrorHandler");
                } else {
                    TRANSFORMER_WRAPPER_ALREADY_INSTALLED = mt.getClass().getName().contains("ArtynisMixinErrorHandler");
                }
            }
        } catch (Throwable t) {
            CONNECTOR_ERROR = t.toString();
        }
    }
}
""",
        encoding="utf-8",
    )

    (fg_src / "t26/init/forge/T26InitClientKeyHelper.java").write_text(
        """package t26.init.forge;

import net.minecraft.client.KeyMapping;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.loading.ClientModLoader;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.IEventBus;

public final class T26InitClientKeyHelper {
    public static KeyMapping TEST_KEY;

    public static void register(IEventBus modBus) {
        modBus.addListener(T26InitClientKeyHelper::onRegisterKeys);
        MinecraftForge.EVENT_BUS.addListener(T26InitClientKeyHelper::onClientTick);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            recordPostLoadState();
        }, "t26-init-key-report-hook"));
    }

    private static void onRegisterKeys(RegisterKeyMappingsEvent event) {
        TEST_KEY = new KeyMapping("key.t26_init.test_action", 72, "key.categories.misc");
        event.register(TEST_KEY);
    }

    private static void onClientTick(TickEvent.ClientTickEvent event) {
        recordPostLoadState();
    }

    private static void recordPostLoadState() {
        T26InitForgeMod.REPORT.put("init6_is_loading_after_load_complete", ClientModLoader.isLoading());
        T26InitForgeMod.REPORT.put("c7_key_modifier_after_load_complete", currentKeyModifierName());
        T26InitForgeMod.flushReport();
    }

    public static String currentKeyModifierName() {
        return TEST_KEY != null ? ((net.minecraftforge.client.extensions.IForgeKeyMapping) TEST_KEY).getKeyModifier().name() : "UNREGISTERED";
    }
}
""",
        encoding="utf-8",
    )

    (fg_src / "t26/init/forge/T26InitForgeMod.java").write_text(
        f"""package t26.init.forge;

import com.google.gson.GsonBuilder;
import com.mojang.serialization.Codec;
import cpw.mods.modlauncher.api.INameMappingService;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.InterModComms;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.event.lifecycle.FMLLoadCompleteEvent;
import net.minecraftforge.fml.event.lifecycle.InterModEnqueueEvent;
import net.minecraftforge.fml.event.lifecycle.InterModProcessEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLLoader;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import net.minecraftforge.registries.DataPackRegistryEvent;
import net.minecraftforge.registries.ObjectHolder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.*;

@Mod("t26_init_forge")
public final class T26InitForgeMod {{
    @ObjectHolder(registryName = "minecraft:attribute", value = "forge:swim_speed")
    public static Attribute HELD_SWIM_SPEED = null;

    public static final ResourceKey<net.minecraft.core.Registry<String>> INIT_DP_KEY =
            ResourceKey.{syms['ResourceKey_createRegistryKey_srg']}(new ResourceLocation("t26_init_forge", "init_dp_entry"));

    public static final List<String> STAGES = Collections.synchronizedList(new ArrayList<>());
    public static final Map<String, Object> REPORT = Collections.synchronizedMap(new LinkedHashMap<>());

    public T26InitForgeMod() {{
        STAGES.add("CONSTRUCT");
        REPORT.put("init4_scan_result_non_null", T26InitForgeConnector.SCAN_RESULT_NON_NULL);
        REPORT.put("init4_scan_found_mod_annotation", T26InitForgeConnector.SCAN_FOUND_MOD_ANNOTATION);
        REPORT.put("init4_transformer_wrapper_early", T26InitForgeConnector.TRANSFORMER_WRAPPER_ALREADY_INSTALLED);
        REPORT.put("init4_connector_error", T26InitForgeConnector.CONNECTOR_ERROR);

        String remappedBoot = ObfuscationReflectionHelper.remapName(
                INameMappingService.Domain.METHOD, "{syms['Bootstrap_bootStrap_srg']}");
        REPORT.put("c2_obf_remap_bootstrap", remappedBoot);
        REPORT.put("c4_javafml_provider_present", FMLLoader.getLanguageLoadingProvider() != null);

        var modBus = FMLJavaModLoadingContext.get().getModEventBus();
        modBus.addListener(this::onDataPackNewRegistry);
        modBus.addListener(this::onCommonSetup);
        modBus.addListener(this::onClientSetup);
        modBus.addListener(this::onEnqueueImc);
        modBus.addListener(this::onProcessImc);
        modBus.addListener(this::onLoadComplete);
        if (FMLLoader.getDist() == Dist.CLIENT) {{
            T26InitClientKeyHelper.register(modBus);
        }}
        flushReport();
    }}

    private void onDataPackNewRegistry(DataPackRegistryEvent.NewRegistry event) {{
        STAGES.add("DATAPACK_NEW_REGISTRY");
        event.dataPackRegistry(INIT_DP_KEY, Codec.STRING, Codec.STRING);
        flushReport();
    }}

    private void onCommonSetup(FMLCommonSetupEvent event) {{
        STAGES.add("COMMON_SETUP");
        REPORT.put("c5_object_holder_populated_at_common_setup", HELD_SWIM_SPEED != null);
        REPORT.put("init2_dp_synced_at_common_setup", isCustomDatapackSyncedInFabric());
        flushReport();
    }}

    private void onClientSetup(FMLClientSetupEvent event) {{
        STAGES.add("CLIENT_SETUP");
        REPORT.put("init2_dp_synced_at_client_setup", isCustomDatapackSyncedInFabric());
        flushReport();
    }}

    private void onEnqueueImc(InterModEnqueueEvent event) {{
        STAGES.add("ENQUEUE_IMC");
        InterModComms.sendTo("t26_init_forge", "ping", () -> "pong_t26_init");
        flushReport();
    }}

    private void onProcessImc(InterModProcessEvent event) {{
        STAGES.add("PROCESS_IMC");
        List<?> msgs = event.getIMCStream().map(m -> m.messageSupplier().get()).toList();
        REPORT.put("c5_imc_received", msgs);
        flushReport();
    }}

    private void onLoadComplete(FMLLoadCompleteEvent event) {{
        STAGES.add("LOAD_COMPLETE");
        flushReport();
    }}

    private static boolean isCustomDatapackSyncedInFabric() {{
        try {{
            Class<?> dr = Class.forName("net.fabricmc.fabric.api.event.registry.DynamicRegistries", true,
                    T26InitForgeMod.class.getClassLoader());
            List<?> list = (List<?>) dr.getMethod("getDynamicRegistries").invoke(null);
            for (Object entry : list) {{
                Object rk = entry.getClass().getRecordComponents()[0].getAccessor().invoke(entry);
                if (rk != null && rk.toString().contains("t26_init_forge:init_dp_entry")) {{
                    return true;
                }}
            }}
        }} catch (Throwable t) {{
            REPORT.put("init2_inspect_err", t.toString());
        }}
        return false;
    }}

    public static void flushReport() {{
        String out = System.getProperty("t26.init.forge.out", "");
        if (out.isEmpty()) return;
        try {{
            REPORT.put("stages", new ArrayList<>(STAGES));
            Files.createDirectories(Paths.get(out).getParent());
            Files.writeString(Paths.get(out), new GsonBuilder().setPrettyPrinting().create().toJson(REPORT), StandardCharsets.UTF_8);
        }} catch (Throwable ignored) {{
        }}
    }}
}}
""",
        encoding="utf-8",
    )

    srg_client = CACHE / "forge-client/libraries/net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-srg.jar"
    forge_uni = CACHE / "downloads/forge-1.20.1-47.4.32-universal.jar"
    forge_lib_jars = [str(p) for p in sorted((CACHE / "forge-client/libraries").rglob("*.jar"))]
    mc_lib_jars = [str(p) for p in sorted((CACHE / "mc-client-libs").rglob("*.jar"))]
    forge_client_patched = CACHE / "forge-client/libraries/net/minecraftforge/forge/1.20.1-47.4.32/forge-1.20.1-47.4.32-client.jar"
    fg_cp = os.pathsep.join([*( [str(forge_client_patched)] if forge_client_patched.is_file() else [] ), str(forge_uni), str(srg_client), *forge_lib_jars, *mc_lib_jars])
    fg_java_files = [str(p) for p in sorted(fg_src.rglob("*.java"))]
    run_subprocess(
        [javac17_exe(), "-proc:none", "-encoding", "UTF-8", "-cp", fg_cp, "-d", str(fg_cls), *fg_java_files],
        check=True,
        low_priority=low_priority,
    )

    (fg_cls / "META-INF").mkdir(parents=True, exist_ok=True)
    (fg_cls / "META-INF/MANIFEST.MF").write_text(
        "Manifest-Version: 1.0\nMixinConnector: t26.init.forge.T26InitForgeConnector\n",
        encoding="utf-8",
    )
    (fg_cls / "META-INF/mods.toml").write_text(
        """modLoader="javafml"
loaderVersion="[47,)"
license="LGPL-2.1-only"
[[mods]]
modId="t26_init_forge"
version="0.1.0"
displayName="T26 Init Forge Probe"
description="T26 Init Forge Probe"
""",
        encoding="utf-8",
    )
    (fg_cls / "pack.mcmeta").write_text(
        json.dumps({"pack": {"description": "T26 Init Forge Probe", "pack_format": 15}}, indent=2) + "\n",
        encoding="utf-8",
    )
    (fg_cls / "t26_init_forge.mixins.json").write_text(
        json.dumps(
            {
                "required": False,
                "minVersion": "0.8",
                "package": "t26.init.forge.mixin",
                "compatibilityLevel": "JAVA_17",
                "mixins": [],
            },
            indent=2,
        ),
        encoding="utf-8",
    )
    fg_jar = pack_jar(fg_cls, BUILD_ROOT / "t26_init_forge_probe.jar")

    # --- 3. Compat pack jar (t26_init_compat) ---
    cm_src = BUILD_ROOT / "compat-src"
    cm_cls = BUILD_ROOT / "compat-cls"
    for d in (cm_src, cm_cls):
        if d.exists():
            shutil.rmtree(d)
        d.mkdir(parents=True, exist_ok=True)
    (cm_src / "t26/init/compat").mkdir(parents=True, exist_ok=True)
    (cm_src / "t26/init/compat/mixin").mkdir(parents=True, exist_ok=True)

    (cm_src / "t26/init/compat/T26InitCompatAdapter.java").write_text(
        """package t26.init.compat;

import com.google.gson.GsonBuilder;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatContext;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.transformer.Config;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.*;

public final class T26InitCompatAdapter implements CompatAdapter {
    @Override
    public void register(CompatContext context) {}

    @Override
    public void onPreLaunch(CompatContext context) {
        Map<String, Object> rep = new LinkedHashMap<>();
        Set<String> envBefore = new LinkedHashSet<>(
                org.spongepowered.asm.mixin.MixinEnvironment.getDefaultEnvironment().getMixinConfigs()
        );
        rep.put("init5_forge_mixins_registered_before_onprelaunch", envBefore.contains("t26_init_forge.mixins.json"));

        String connectorDecoratedModId = "";
        try {
            java.lang.reflect.Field allField = Config.class.getDeclaredField("allConfigs");
            allField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<String, Config> allMap = (Map<String, Config>) allField.get(null);
            Config fgCfg = allMap != null ? allMap.get("t26_init_forge.mixins.json") : null;
            if (fgCfg != null && fgCfg.getConfig().hasDecoration("modId")) {
                connectorDecoratedModId = String.valueOf((Object) fgCfg.getConfig().getDecoration("modId"));
            }
        } catch (Throwable t) {
            rep.put("init5_allconfigs_err", t.toString());
        }
        rep.put("init5_connector_mixin_decorated_mod_id", connectorDecoratedModId);

        context.registerMixinConfig("t26_init_compat_late.mixins.json");

        Set<String> envAfter = new LinkedHashSet<>(
                org.spongepowered.asm.mixin.MixinEnvironment.getDefaultEnvironment().getMixinConfigs()
        );
        rep.put("init5_late_compat_mixin_in_sponge_configs", envAfter.contains("t26_init_compat_late.mixins.json"));

        boolean lateKeepRejected = false;
        try {
            context.keepMethodVanilla("net/minecraft/server/Bootstrap", "bootStrap()V", "late test");
        } catch (IllegalStateException expected) {
            lateKeepRejected = true;
        }
        rep.put("init5_late_keep_vanilla_rejected", lateKeepRejected);

        String out = System.getProperty("t26.init.compat.out", "");
        if (!out.isEmpty()) {
            try {
                Files.createDirectories(Paths.get(out).getParent());
                Files.writeString(Paths.get(out), new GsonBuilder().setPrettyPrinting().create().toJson(rep), StandardCharsets.UTF_8);
            } catch (Throwable ignored) {
            }
        }
    }
}
""",
        encoding="utf-8",
    )

    (cm_src / "t26/init/compat/mixin/T26InitCompatBootstrapMixin.java").write_text(
        f"""package t26.init.compat.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = {dot(syms['Bootstrap'])}.class, remap = false)
public abstract class T26InitCompatBootstrapMixin {{
    @Inject(method = "{syms['Bootstrap_bootStrap']}()V", at = @At("HEAD"), remap = false)
    private static void t26Init$markCompatLateMixinApplied(CallbackInfo ci) {{
        System.setProperty("t26.init.compat.late.mixin.applied", "true");
    }}
}}
""",
        encoding="utf-8",
    )

    cm_cp = os.pathsep.join([str(KERNEL_JAR), *cp_client_inter])
    cm_java_files = [str(p) for p in sorted(cm_src.rglob("*.java"))]
    run_subprocess(
        [javac17_exe(), "-proc:none", "-encoding", "UTF-8", "-cp", cm_cp, "-d", str(cm_cls), *cm_java_files],
        check=True,
        low_priority=low_priority,
    )

    (cm_cls / "META-INF").mkdir(parents=True, exist_ok=True)
    (cm_cls / "META-INF/artynis-compat.json").write_text(
        json.dumps(
            {
                "schema_version": 1,
                "id": "t26_init_compat",
                "version": "0.1.0",
                "targets": [
                    {"mod_id": "t26_init_fabric", "loader": "fabric", "version_range": ">=0.1.0"},
                    {"mod_id": "t26_init_forge", "loader": "forge", "version_range": ">=0.1.0"},
                ],
                "entrypoints": ["t26.init.compat.T26InitCompatAdapter"],
            },
            indent=2,
        ),
        encoding="utf-8",
    )
    (cm_cls / "t26_init_compat_late.mixins.json").write_text(
        json.dumps(
            {
                "required": True,
                "minVersion": "0.8",
                "package": "t26.init.compat.mixin",
                "compatibilityLevel": "JAVA_17",
                "mixins": ["T26InitCompatBootstrapMixin"],
                "injectors": {"defaultRequire": 1},
            },
            indent=2,
        ),
        encoding="utf-8",
    )
    cm_jar = pack_jar(cm_cls, BUILD_ROOT / "t26_init_compat_pack.jar")
    return fab_jar, fg_jar, cm_jar


def run_process(
    *,
    tag: str,
    cmd: list[str],
    cwd: Path,
    stop_on_server_done: bool,
    timeout_s: int = 240,
) -> tuple[int, bool, int, list[str], Path]:
    OUT_LOGS.mkdir(parents=True, exist_ok=True)
    log_file = OUT_LOGS / f"{tag}.log"
    lines: list[str] = []
    sent_stop = False
    t0 = time.monotonic()

    proc = subprocess.Popen(
        cmd,
        cwd=cwd,
        stdin=subprocess.PIPE if stop_on_server_done else subprocess.DEVNULL,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        encoding="utf-8",
        errors="replace",
        bufsize=1,
    )

    def reader() -> None:
        nonlocal sent_stop
        assert proc.stdout is not None
        with log_file.open("w", encoding="utf-8", errors="replace") as lf:
            for raw in proc.stdout:
                lf.write(raw)
                lf.flush()
                line = raw.rstrip("\r\n")
                lines.append(line)
                if stop_on_server_done and (not sent_stop) and (")! For help, type " in line or "): For help, type " in line) and "Done (" in line:
                    sent_stop = True
                    try:
                        assert proc.stdin is not None
                        proc.stdin.write("stop\n")
                        proc.stdin.flush()
                    except Exception:
                        pass

    th = threading.Thread(target=reader, daemon=True)
    th.start()
    timed_out = False
    try:
        proc.wait(timeout=timeout_s)
    except subprocess.TimeoutExpired:
        timed_out = True
        proc.kill()
        proc.wait(timeout=15)
    th.join(timeout=10)
    elapsed_ms = int((time.monotonic() - t0) * 1000)
    print(f"[t26-init] {tag:24s} exit={proc.returncode} timeout={timed_out} elapsed={elapsed_ms}ms", flush=True)
    return proc.returncode, timed_out, elapsed_ms, lines, log_file


def load_json(p: Path) -> dict:
    return json.loads(p.read_text(encoding="utf-8")) if p.is_file() else {}


def run_server_suite(mod_jars: list[Path], max_threads: int) -> dict:
    run_dir = CACHE / "t26-init-runs" / "server"
    if run_dir.exists():
        shutil.rmtree(run_dir)
    mods_dir = run_dir / "mods"
    mods_dir.mkdir(parents=True, exist_ok=True)
    for j in (FABRIC_API_JAR, KERNEL_JAR, PATCHES_JAR, *mod_jars):
        shutil.copy2(j, mods_dir / j.name)
    (run_dir / "eula.txt").write_text("eula=true\n", encoding="utf-8")
    (run_dir / "server.properties").write_text(
        "online-mode=false\nserver-port=0\nlevel-name=world\nlevel-type=minecraft\\:flat\n"
        "spawn-protection=0\nmax-tick-time=-1\nenable-status=false\nview-distance=2\nsimulation-distance=2\n",
        encoding="utf-8",
    )

    out_base = CACHE / "analysis"
    fab_out = out_base / "t26_init_srv_fabric.json"
    fg_out = out_base / "t26_init_srv_forge.json"
    cm_out = out_base / "t26_init_srv_compat.json"
    ad_out = out_base / "t26_init_srv_adapt.json"
    for p in (fab_out, fg_out, cm_out, ad_out):
        if p.exists():
            p.unlink()

    cp_entries, _ = get_fabric_classpath("server")
    cmd = [
        java17_exe(),
        "-Xmx2G",
        *jvm_thread_limit_args(max_threads),
        f"-Dartynis.cache.dir={CACHE}",
        f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
        f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
        f"-Dartynis.remapped.dir={run_dir / 'remapped'}",
        f"-Dartynis.adapt.reportOut={ad_out}",
        f"-Dt26.init.fabric.out={fab_out}",
        f"-Dt26.init.forge.out={fg_out}",
        f"-Dt26.init.compat.out={cm_out}",
        "-cp",
        os.pathsep.join(cp_entries),
        "net.fabricmc.loader.impl.launch.knot.KnotServer",
        "nogui",
    ]
    rc, to, ms, lines, log_file = run_process(tag="t26_init_server", cmd=cmd, cwd=run_dir, stop_on_server_done=True)
    log_txt = "\n".join(lines)
    return {
        "exit": rc,
        "timed_out": to,
        "elapsed_ms": ms,
        "early_plugin_trigger": "[IMixinConfigPlugin.onLoad] Installed pre-Mixin Forge+D17 patches" in log_txt,
        "fabric": load_json(fab_out),
        "forge": load_json(fg_out),
        "compat": load_json(cm_out),
        "adapt": load_json(ad_out),
        "log": str(log_file),
    }


def run_client_suite(mod_jars: list[Path], max_threads: int) -> dict:
    run_dir = CACHE / "t26-init-runs" / "client"
    if run_dir.exists():
        shutil.rmtree(run_dir)
    mods_dir = run_dir / "mods"
    mods_dir.mkdir(parents=True, exist_ok=True)
    for j in (FABRIC_API_JAR, KERNEL_JAR, PATCHES_JAR, *mod_jars):
        shutil.copy2(j, mods_dir / j.name)

    (run_dir / "options.txt").write_text(
        "version:3465\nonboardAccessibility:false\npauseOnLostFocus:false\nsoundCategory_master:0.0\n"
        "key_key.t26_init.test_action:key.keyboard.y:ALT\n",
        encoding="utf-8",
    )

    out_base = CACHE / "analysis"
    fab_out = out_base / "t26_init_cli_fabric.json"
    fg_out = out_base / "t26_init_cli_forge.json"
    cm_out = out_base / "t26_init_cli_compat.json"
    ad_out = out_base / "t26_init_cli_adapt.json"
    for p in (fab_out, fg_out, cm_out, ad_out):
        if p.exists():
            p.unlink()

    display = os.environ.get("DISPLAY", "")
    cp_entries, main_class, meta = build_fabric_client_classpath()
    cmd = [
        java17_exe(),
        "-Xmx3G",
        *jvm_thread_limit_args(max_threads),
        f"-Djava.awt.headless={'false' if display else 'true'}",
        f"-Djava.library.path={meta['natives_dir']}",
        "-DFabricMcEmu= net.minecraft.client.main.Main ",
        f"-Dartynis.cache.dir={CACHE}",
        f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
        f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
        f"-Dartynis.remapped.dir={run_dir / 'remapped'}",
        f"-Dartynis.adapt.reportOut={ad_out}",
        "-Dartynis.test.bootExit=true",
        f"-Dt26.init.fabric.out={fab_out}",
        f"-Dt26.init.forge.out={fg_out}",
        f"-Dt26.init.compat.out={cm_out}",
        "-cp",
        os.pathsep.join(cp_entries),
        main_class,
        "--username",
        "T26InitProbe",
        "--version",
        "fabric-loader-0.20.1-1.20.1",
        "--gameDir",
        str(run_dir),
        "--assetsDir",
        meta["assets_dir"],
        "--assetIndex",
        meta["asset_index"],
        "--uuid",
        "00000000000030009000000000000026",
        "--accessToken",
        "0",
        "--userType",
        "legacy",
        "--versionType",
        "release",
        "--width",
        "640",
        "--height",
        "360",
    ]
    rc, to, ms, lines, log_file = run_process(tag="t26_init_client", cmd=cmd, cwd=run_dir, stop_on_server_done=False)
    opts_after = (run_dir / "options.txt").read_text(encoding="utf-8") if (run_dir / "options.txt").is_file() else ""
    log_txt = "\n".join(lines)
    return {
        "exit": rc,
        "timed_out": to,
        "elapsed_ms": ms,
        "early_plugin_trigger": "[IMixinConfigPlugin.onLoad] Installed pre-Mixin Forge+D17 patches" in log_txt,
        "deferred_freeze_completed": "Finalized deferred BuiltInRegistries.freeze() after Forge client mod loading" in log_txt,
        "options_preserved_forge_keybind": "key_key.t26_init.test_action:key.keyboard.y:ALT" in opts_after,
        "fabric": load_json(fab_out),
        "forge": load_json(fg_out),
        "compat": load_json(cm_out),
        "adapt": load_json(ad_out),
        "log": str(log_file),
    }


def evaluate(srv: dict, cli: dict, syms: dict[str, str]) -> dict:
    sf = srv["fabric"]
    sg = srv["forge"]
    sc = srv["compat"]
    sa = srv["adapt"]
    cf = cli["fabric"]
    cg = cli["forge"]

    dyn_adapted_srv = any(
        "T26InitDynBoneMealMixin" in (item.get("mixinClass") or item.get("mixin_class") or "")
        for item in (sa.get("adapted") or [])
    )
    dyn_fallback_srv = any(
        "T26InitDynBoneMealMixin" in (item.get("mixinClass") or item.get("mixin_class") or "")
        for item in (sa.get("fallbacks") or [])
    )

    defects = {
        "INIT-1_d27_early_forge_builtins_and_deferred_entries": {
            "passed": bool(
                sf.get("init1_vanilla_ingredient_ok") is True
                and sf.get("init1_crafting_helper_serializers_ok") is True
                and sf.get("init1_has_conditional_recipe") is True
                and sf.get("init1_has_loot_conditions") is True
                and int(sf.get("init1_display_contexts_count") or 0) >= 9
                and sf.get("init1_attribute_aliases_ok") is True
                and sf.get("init1_early_forge_datapack_regs_ok") is True
                and int(sf.get("init1_deferred_entries_count") or 0) == 6
                and sf.get("init1_deferred_seen_register_event") is True
                and cf.get("init1_vanilla_ingredient_ok") is True
                and srv["exit"] == 0
                and cli["exit"] == 0
            ),
            "server_evidence": {k: v for k, v in sf.items() if k.startswith("init1_")},
        },
        "INIT-2_client_datapack_registry_sync_after_begin": {
            "passed": bool(
                cg.get("init2_dp_synced_at_common_setup") is True
                and cg.get("init2_dp_synced_at_client_setup") is True
                and sg.get("init2_dp_synced_at_common_setup") is True
            ),
            "client_common_setup": cg.get("init2_dp_synced_at_common_setup"),
            "client_client_setup": cg.get("init2_dp_synced_at_client_setup"),
            "server_common_setup": sg.get("init2_dp_synced_at_common_setup"),
        },
        "INIT-3_dynamic_mixin_config_plugin_get_mixins_adaptation": {
            "passed": bool(
                sf.get("init3_dyn_plugin_getmixins_called") is True
                and sf.get("init3_bonemeal_loaded") is True
                and dyn_adapted_srv
                and not dyn_fallback_srv
            ),
            "dyn_plugin_called": sf.get("init3_dyn_plugin_getmixins_called"),
            "dyn_adapted_by_r1": dyn_adapted_srv,
            "dyn_reactive_fallback": dyn_fallback_srv,
        },
        "INIT-4_prelaunch_on_demand_modfile_scan_and_early_error_wrapper": {
            "passed": bool(
                sg.get("init4_scan_result_non_null") is True
                and sg.get("init4_scan_found_mod_annotation") is True
                and sg.get("init4_transformer_wrapper_early") is True
                and not sg.get("init4_connector_error")
            ),
            "evidence": {k: v for k, v in sg.items() if k.startswith("init4_")},
        },
        "INIT-5_compat_onprelaunch_order_connector_decor_mixin_reg_and_late_guard": {
            "passed": bool(
                sc.get("init5_forge_mixins_registered_before_onprelaunch") is True
                and sc.get("init5_connector_mixin_decorated_mod_id") == "t26_init_forge"
                and sc.get("init5_late_compat_mixin_in_sponge_configs") is True
                and sc.get("init5_late_keep_vanilla_rejected") is True
                and sf.get("init5_compat_late_mixin_applied") is True
            ),
            "compat_evidence": sc,
            "late_mixin_applied": sf.get("init5_compat_late_mixin_applied"),
        },
        "INIT-6_client_mod_loader_is_loading_lifecycle_and_render_layer_guard": {
            "passed": bool(
                cf.get("init6_client_mod_loader_is_loading_during_fabric_client_init") is True
                and cf.get("init6_early_set_render_layer_ok") is True
                and cg.get("init6_is_loading_after_load_complete") is False
            ),
            "is_loading_during_fabric_client_init": cf.get("init6_client_mod_loader_is_loading_during_fabric_client_init"),
            "early_set_render_layer_ok": cf.get("init6_early_set_render_layer_ok"),
            "early_set_render_layer_err": cf.get("init6_early_set_render_layer_err"),
            "is_loading_after_load_complete": cg.get("init6_is_loading_after_load_complete"),
        },
    }

    clean_paths = {
        "C1_early_plugin_pre_classinfo_patch_install": bool(srv["early_plugin_trigger"] and cli["early_plugin_trigger"]),
        "C2_runtime_srg_to_intermediary_obf_reflection_at_construct": (
            sg.get("c2_obf_remap_bootstrap") == syms["Bootstrap_bootStrap"]
        ),
        "C3_bootstrap_fluid_types_and_vanilla_snapshot_guard": bool(
            sf.get("c3_water_fluid_type_present") is True and sf.get("c3_vanilla_snapshot_block_present") is True
        ),
        "C4_language_loading_provider_manifest_resolution": sg.get("c4_javafml_provider_present") is True,
        "C5_fml_lifecycle_order_object_holder_imc_and_deferred_client_freeze": bool(
            sg.get("stages") == ["CONSTRUCT", "DATAPACK_NEW_REGISTRY", "COMMON_SETUP", "ENQUEUE_IMC", "PROCESS_IMC", "LOAD_COMPLETE"]
            and cg.get("stages") == ["CONSTRUCT", "DATAPACK_NEW_REGISTRY", "COMMON_SETUP", "CLIENT_SETUP", "ENQUEUE_IMC", "PROCESS_IMC", "LOAD_COMPLETE"]
            and sg.get("c5_object_holder_populated_at_common_setup") is True
            and sg.get("c5_imc_received") == ["pong_t26_init"]
            and cli["deferred_freeze_completed"] is True
        ),
        "C6_sponge_mixin_reload_mixin_hot_swap": bool(dyn_adapted_srv and sf.get("init3_bonemeal_loaded") is True),
        "C7_client_finish_mod_loading_reloads_forge_key_modifiers": bool(
            cli["options_preserved_forge_keybind"] is True
            and cg.get("c7_key_modifier_after_load_complete") == "ALT"
        ),
    }

    all_defects_passed = all(v["passed"] for v in defects.values())
    all_clean_passed = all(clean_paths.values())
    return {
        "passed": bool(all_defects_passed and all_clean_passed and srv["exit"] == 0 and cli["exit"] == 0),
        "all_defects_passed": all_defects_passed,
        "all_clean_paths_passed": all_clean_passed,
        "defects": defects,
        "clean_paths": clean_paths,
        "server": srv,
        "client": cli,
    }


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", type=Path, default=CACHE / "analysis" / "t26_init_verify.json")
    args = ap.parse_args()

    low_prio = default_low_priority()
    max_threads = default_max_threads()
    syms = resolve_intermediary_symbols()
    fab_jar, fg_jar, cm_jar = build_t26_init_jars(syms, low_prio)

    srv = run_server_suite([fab_jar, fg_jar, cm_jar], max_threads)
    cli = run_client_suite([fab_jar, fg_jar, cm_jar], max_threads)
    summary = evaluate(srv, cli, syms)

    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps(summary, indent=2, ensure_ascii=False), encoding="utf-8")

    print("\n================ TASK 26 INIT SUMMARY ================", flush=True)
    for k, v in summary["defects"].items():
        status = "PASS" if v["passed"] else "FAIL"
        print(f"  [{status}] {k}: {v}", flush=True)
    for k, ok in summary["clean_paths"].items():
        status = "PASS" if ok else "FAIL"
        print(f"  [{status}] {k}", flush=True)
    return 0 if summary["passed"] else 1


if __name__ == "__main__":
    sys.exit(main())
