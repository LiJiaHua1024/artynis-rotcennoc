"""Task 33 Round 2 (init direction) end-to-end reproduction & clean-path verification suite.

Builds synthetic Fabric, Forge (SRG), and Compat probe jars (all named with t33_init_* / T33Init*,
zero third-party mod references) and runs 1 KnotServer boot + 1 Xvfb KnotClient boot.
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

OUT_LOGS = CACHE / "logs" / "t33-init"
BUILD_ROOT = CACHE / "tools-build" / "t33-init"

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
        "PumpkinBlock": inter_cls("net/minecraft/world/level/block/PumpkinBlock"),
        "BlockBehaviour_use": inter_method(
            "net/minecraft/world/level/block/state/BlockBehaviour",
            "use",
            (
                "net.minecraft.world.level.block.state.BlockState",
                "net.minecraft.world.level.Level",
                "net.minecraft.core.BlockPos",
                "net.minecraft.world.entity.player.Player",
                "net.minecraft.world.InteractionHand",
                "net.minecraft.world.phys.BlockHitResult",
            ),
        ),
        "TripWireBlock": inter_cls("net/minecraft/world/level/block/TripWireBlock"),
        "Block_playerWillDestroy": inter_method(
            "net/minecraft/world/level/block/Block",
            "playerWillDestroy",
            (
                "net.minecraft.world.level.Level",
                "net.minecraft.core.BlockPos",
                "net.minecraft.world.level.block.state.BlockState",
                "net.minecraft.world.entity.player.Player",
            ),
        ),
        "BoneMealItem": inter_cls("net/minecraft/world/item/BoneMealItem"),
        "ItemStack": inter_cls("net/minecraft/world/item/ItemStack"),
        "ItemStack_is": inter_method(
            "net/minecraft/world/item/ItemStack",
            "is",
            ("net.minecraft.world.item.Item",),
        ),
        "Item": inter_cls("net/minecraft/world/item/Item"),
        "Item_Properties": inter_cls("net/minecraft/world/item/Item$Properties"),
        "BlockState": inter_cls("net/minecraft/world/level/block/state/BlockState"),
        "Level": inter_cls("net/minecraft/world/level/Level"),
        "BlockPos": inter_cls("net/minecraft/core/BlockPos"),
        "Player": inter_cls("net/minecraft/world/entity/player/Player"),
        "InteractionHand": inter_cls("net/minecraft/world/InteractionHand"),
        "BlockHitResult": inter_cls("net/minecraft/world/phys/BlockHitResult"),
        "InteractionResult": inter_cls("net/minecraft/world/InteractionResult"),
        "BuiltInRegistries": inter_cls("net/minecraft/core/registries/BuiltInRegistries"),
        "BIR_ITEM": inter_field("net/minecraft/core/registries/BuiltInRegistries", "ITEM"),
        "Registry": inter_cls("net/minecraft/core/Registry"),
        "Registry_register": inter_method(
            "net/minecraft/core/Registry",
            "register",
            ("net.minecraft.core.Registry", "net.minecraft.resources.ResourceLocation", "java.lang.Object"),
        ),
        "Registry_containsKey": inter_method(
            "net/minecraft/core/Registry",
            "containsKey",
            ("net.minecraft.resources.ResourceLocation",),
        ),
        "ResourceLocation": inter_cls("net/minecraft/resources/ResourceLocation"),
    }


def ensure_intermediary_compile_jar(low_priority: bool) -> Path:
    out_jar = BUILD_ROOT / "mc-intermediary-compile.jar"
    if out_jar.is_file() and out_jar.stat().st_size > 1_000_000:
        return out_jar

    rem_dir = BUILD_ROOT / "srg-remapper"
    if rem_dir.exists():
        shutil.rmtree(rem_dir)
    rem_dir.mkdir(parents=True, exist_ok=True)
    src = rem_dir / "T33InitSrgJarRemapper.java"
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

public final class T33InitSrgJarRemapper {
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
            "T33InitSrgJarRemapper",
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


def build_t33_init_jars(syms: dict[str, str], low_priority: bool) -> list[Path]:
    fapi_jars = extract_fapi_subjars()
    mc_inter_jar = ensure_intermediary_compile_jar(low_priority)
    cp_client_raw, _ = get_fabric_classpath("client")
    cp_client_inter = [
        str(mc_inter_jar),
        *(c for c in cp_client_raw if not c.endswith("minecraft-1.20.1-client.jar")),
    ]

    def dot(internal: str) -> str:
        return internal.replace("/", ".")

    def java_type(internal: str) -> str:
        return internal.replace("/", ".").replace("$", ".")

    item_is_target = f"L{syms['ItemStack']};{syms['ItemStack_is']}(L{syms['Item']};)Z"
    pumpkin_use_sig = (
        f"{syms['BlockBehaviour_use']}("
        f"L{syms['BlockState']};L{syms['Level']};L{syms['BlockPos']};"
        f"L{syms['Player']};L{syms['InteractionHand']};L{syms['BlockHitResult']};"
        f")L{syms['InteractionResult']};"
    )
    tripwire_destroy_sig = (
        f"{syms['Block_playerWillDestroy']}("
        f"L{syms['Level']};L{syms['BlockPos']};L{syms['BlockState']};L{syms['Player']};"
        f")V"
    )

    # --- 1. Early PreLaunch Fabric jar (a_t33_init_early_fabric): PreLaunch + IMixinConfigPlugin.getMixins() ---
    early_src = BUILD_ROOT / "early-fab-src"
    early_cls = BUILD_ROOT / "early-fab-cls"
    for d in (early_src, early_cls):
        if d.exists():
            shutil.rmtree(d)
        d.mkdir(parents=True, exist_ok=True)
    (early_src / "t33/init/early/mixin").mkdir(parents=True, exist_ok=True)

    (early_src / "t33/init/early/T33InitEarlyPreLaunch.java").write_text(
        "\n".join([
            "package t33.init.early;",
            "import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;",
            "import org.spongepowered.asm.mixin.Mixins;",
            "public final class T33InitEarlyPreLaunch implements PreLaunchEntrypoint {",
            "    @Override public void onPreLaunch() {",
            "        System.setProperty(\"t33.init.early.prelaunch.ran\", \"true\");",
            "        Mixins.addConfiguration(\"t33_init_prelaunch_dyn.mixins.json\");",
            "    }",
            "}",
        ]) + "\n",
        encoding="utf-8",
    )

    (early_src / "t33/init/early/T33InitPreLaunchDynPlugin.java").write_text(
        "\n".join([
            "package t33.init.early;",
            "import org.objectweb.asm.tree.ClassNode;",
            "import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;",
            "import org.spongepowered.asm.mixin.extensibility.IMixinInfo;",
            "import java.util.List;",
            "import java.util.Set;",
            "public final class T33InitPreLaunchDynPlugin implements IMixinConfigPlugin {",
            "    @Override public void onLoad(String mixinPackage) {}",
            "    @Override public String getRefMapperConfig() { return null; }",
            "    @Override public boolean shouldApplyMixin(String targetClassName, String mixinClassName) { return true; }",
            "    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}",
            "    @Override public List<String> getMixins() {",
            "        System.setProperty(\"t33.init.prelaunch.dyn.getmixins.called\", \"true\");",
            "        return List.of(\"T33InitPreLaunchDynTripWireMixin\");",
            "    }",
            "    @Override public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}",
            "    @Override public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}",
            "}",
        ]) + "\n",
        encoding="utf-8",
    )

    (early_src / "t33/init/early/mixin/T33InitPreLaunchDynTripWireMixin.java").write_text(
        "\n".join([
            "package t33.init.early.mixin;",
            "import org.spongepowered.asm.mixin.Mixin;",
            "import org.spongepowered.asm.mixin.injection.At;",
            "import org.spongepowered.asm.mixin.injection.Inject;",
            "import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;",
            f"@Mixin(value = {dot(syms['TripWireBlock'])}.class, remap = false)",
            "public abstract class T33InitPreLaunchDynTripWireMixin {",
            f'    @Inject(method = "{tripwire_destroy_sig}", at = @At(value = "INVOKE", target = "{item_is_target}"), remap = false)',
            f"    private void t33Init$onTripWireShearsCheck({dot(syms['Level'])} level, {dot(syms['BlockPos'])} pos, {dot(syms['BlockState'])} state, {dot(syms['Player'])} player, CallbackInfo ci) {{",
            '        System.setProperty("t33.init.tripwire.dyn.hit", "true");',
            "    }",
            "}",
        ]) + "\n",
        encoding="utf-8",
    )

    fab_cp = os.pathsep.join([*cp_client_inter, *(str(j) for j in fapi_jars)])
    early_java = [str(p) for p in sorted(early_src.rglob("*.java"))]
    run_subprocess(
        [javac17_exe(), "-proc:none", "-encoding", "UTF-8", "-cp", fab_cp, "-d", str(early_cls), *early_java],
        check=True,
        low_priority=low_priority,
    )
    (early_cls / "fabric.mod.json").write_text(
        json.dumps(
            {
                "schemaVersion": 1,
                "id": "a_t33_init_early_fabric",
                "version": "0.1.0",
                "name": "T33 Init Early PreLaunch Fabric Probe",
                "environment": "*",
                "entrypoints": {"preLaunch": ["t33.init.early.T33InitEarlyPreLaunch"]},
            },
            indent=2,
        ),
        encoding="utf-8",
    )
    (early_cls / "t33_init_prelaunch_dyn.mixins.json").write_text(
        json.dumps(
            {
                "required": True,
                "minVersion": "0.8",
                "package": "t33.init.early.mixin",
                "compatibilityLevel": "JAVA_17",
                "plugin": "t33.init.early.T33InitPreLaunchDynPlugin",
                "mixins": [],
                "injectors": {"defaultRequire": 1},
            },
            indent=2,
        ),
        encoding="utf-8",
    )
    early_fab_jar = pack_jar(early_cls, BUILD_ROOT / "a_t33_init_early_fabric.jar")

    # --- 2. Post-ArtynisPreLaunch Fabric jar (z_t33_init_post_fabric) ---
    post_src = BUILD_ROOT / "post-fab-src"
    post_cls = BUILD_ROOT / "post-fab-cls"
    for d in (post_src, post_cls):
        if d.exists():
            shutil.rmtree(d)
        d.mkdir(parents=True, exist_ok=True)
    (post_src / "t33/init/post/mixin").mkdir(parents=True, exist_ok=True)

    (post_src / "t33/init/post/T33InitPostPreLaunch.java").write_text(
        "\n".join([
            "package t33.init.post;",
            "import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;",
            "import org.spongepowered.asm.mixin.Mixins;",
            "import java.lang.reflect.Field;",
            "public final class T33InitPostPreLaunch implements PreLaunchEntrypoint {",
            "    public static volatile boolean RAN_AFTER_ARTYNIS_PRELAUNCH = false;",
            "    @Override public void onPreLaunch() {",
            "        try {",
            '            Class<?> api = Class.forName("io.github.lijiahua1024.rotcennoc.kernel.ArtynisPatchInstaller");',
            '            Field f = api.getDeclaredField("externalMixinsRegistered");',
            "            f.setAccessible(true);",
            "            RAN_AFTER_ARTYNIS_PRELAUNCH = f.getBoolean(null);",
            "        } catch (Throwable ignored) {}",
            '        System.setProperty("t33.init.post.prelaunch.after_artynis", String.valueOf(RAN_AFTER_ARTYNIS_PRELAUNCH));',
            '        Mixins.addConfiguration("t33_init_post_prelaunch.mixins.json");',
            "    }",
            "}",
        ]) + "\n",
        encoding="utf-8",
    )

    (post_src / "t33/init/post/mixin/T33InitPostPreLaunchPumpkinMixin.java").write_text(
        "\n".join([
            "package t33.init.post.mixin;",
            "import org.spongepowered.asm.mixin.Mixin;",
            "import org.spongepowered.asm.mixin.injection.At;",
            "import org.spongepowered.asm.mixin.injection.Inject;",
            "import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;",
            f"@Mixin(value = {dot(syms['PumpkinBlock'])}.class, remap = false)",
            "public abstract class T33InitPostPreLaunchPumpkinMixin {",
            f'    @Inject(method = "{pumpkin_use_sig}", at = @At(value = "INVOKE", target = "{item_is_target}"), remap = false)',
            f"    private void t33Init$onPumpkinCarveCheck({dot(syms['BlockState'])} state, {dot(syms['Level'])} level, {dot(syms['BlockPos'])} pos, {dot(syms['Player'])} player, {dot(syms['InteractionHand'])} hand, {dot(syms['BlockHitResult'])} hit, CallbackInfoReturnable<{dot(syms['InteractionResult'])}> cir) {{",
            '        System.setProperty("t33.init.pumpkin.post.hit", "true");',
            "    }",
            "}",
        ]) + "\n",
        encoding="utf-8",
    )

    (post_src / "t33/init/post/T33InitFabricMod.java").write_text(
        "\n".join([
            "package t33.init.post;",
            "import com.google.gson.GsonBuilder;",
            "import com.google.gson.JsonObject;",
            "import net.fabricmc.api.ModInitializer;",
            "import java.lang.reflect.Field;",
            "import java.lang.reflect.InvocationTargetException;",
            "import java.lang.reflect.Method;",
            "import java.nio.charset.StandardCharsets;",
            "import java.nio.file.Files;",
            "import java.nio.file.Paths;",
            "import java.util.*;",
            "public final class T33InitFabricMod implements ModInitializer {",
            "    public static final Map<String, Object> REPORT = Collections.synchronizedMap(new LinkedHashMap<>());",
            "    public static JsonObject modLoadedJson(String modId) {",
            "        JsonObject obj = new JsonObject();",
            '        obj.addProperty("type", "forge:mod_loaded");',
            '        obj.addProperty("modid", modId);',
            "        return obj;",
            "    }",
            "    @Override public void onInitialize() {",
            "        ClassLoader cl = T33InitFabricMod.class.getClassLoader();",
            '        REPORT.put("post_prelaunch_ran_after_artynis", T33InitPostPreLaunch.RAN_AFTER_ARTYNIS_PRELAUNCH);',
            "        try {",
            '            Class<?> mlCls = Class.forName("net.minecraftforge.fml.ModList", true, cl);',
            '            Object ml = mlCls.getMethod("get").invoke(null);',
            '            REPORT.put("init_r2_3_modlist_non_null", ml != null);',
            '            Class<?> chCls = Class.forName("net.minecraftforge.common.crafting.CraftingHelper", true, cl);',
            '            Class<?> icondCls = Class.forName("net.minecraftforge.common.crafting.conditions.ICondition", true, cl);',
            '            Class<?> ictxCls = Class.forName("net.minecraftforge.common.crafting.conditions.ICondition$IContext", true, cl);',
            '            Object emptyCtx = ictxCls.getField("EMPTY").get(null);',
            '            Method testMethod = icondCls.getMethod("test", ictxCls);',
            '            Method getCond = chCls.getMethod("getCondition", JsonObject.class);',
            '            boolean forgeLoaded = (boolean) testMethod.invoke(getCond.invoke(null, modLoadedJson("forge")), emptyCtx);',
            '            boolean extLoaded = (boolean) testMethod.invoke(getCond.invoke(null, modLoadedJson("t33_init_forge")), emptyCtx);',
            '            boolean absentLoaded = (boolean) testMethod.invoke(getCond.invoke(null, modLoadedJson("t33_init_absent_mod")), emptyCtx);',
            '            Class<?> fvCls = Class.forName("net.minecraftforge.versions.forge.ForgeVersion", true, cl);',
            '            Object fvStatus = fvCls.getMethod("getStatus").invoke(null);',
            '            Object fvTarget = fvCls.getMethod("getTarget").invoke(null);',
            '            REPORT.put("init_r2_3_cond_forge_loaded", forgeLoaded);',
            '            REPORT.put("init_r2_3_cond_ext_forge_mod_loaded", extLoaded);',
            '            REPORT.put("init_r2_3_cond_absent_mod_loaded", absentLoaded);',
            '            REPORT.put("init_r2_3_forge_version_status", String.valueOf(fvStatus));',
            '            REPORT.put("init_r2_3_forge_version_target", String.valueOf(fvTarget));',
            '            REPORT.put("init_r2_3_early_checks_ok", forgeLoaded && extLoaded && !absentLoaded && fvStatus != null && fvTarget != null);',
            "        } catch (Throwable t) {",
            "            Throwable cause = (t instanceof InvocationTargetException && t.getCause() != null) ? t.getCause() : t;",
            '            REPORT.put("init_r2_3_early_checks_ok", false);',
            '            REPORT.put("init_r2_3_error", cause.toString());',
            "        }",
            "        try {",
            '            Class<?> fcCls = Class.forName("net.minecraftforge.common.ForgeConfig", true, cl);',
            '            Class<?> cvCls = Class.forName("net.minecraftforge.common.ForgeConfigSpec$ConfigValue", true, cl);',
            '            Method cvGet = cvCls.getMethod("get");',
            '            Object serverObj = fcCls.getField("SERVER").get(null);',
            "            int readableCount = 0;",
            "            for (Field f : serverObj.getClass().getFields()) {",
            "                if (cvCls.isAssignableFrom(f.getType())) {",
            "                    Object cv = f.get(serverObj);",
            "                    if (cv != null && cvGet.invoke(cv) != null) readableCount++;",
            "                }",
            "            }",
            '            REPORT.put("clean_c2_early_forge_config_values_read", readableCount);',
            "        } catch (Throwable t) {",
            "            Throwable cause = (t instanceof InvocationTargetException && t.getCause() != null) ? t.getCause() : t;",
            '            REPORT.put("clean_c2_error", cause.toString());',
            "        }",
            "        try {",
            '            Class<?> rmCls = Class.forName("net.minecraftforge.registries.RegistryManager", true, cl);',
            '            Class<?> frCls = Class.forName("net.minecraftforge.registries.ForgeRegistry", true, cl);',
            '            Object vanillaRm = rmCls.getField("VANILLA").get(null);',
            '            Object activeRm = rmCls.getField("ACTIVE").get(null);',
            f'            Object itemRl = new {dot(syms["ResourceLocation"])}("minecraft", "item");',
            f'            Object vanillaItemReg = rmCls.getMethod("getRegistry", {dot(syms["ResourceLocation"])}.class).invoke(vanillaRm, itemRl);',
            f'            Object activeItemReg = rmCls.getMethod("getRegistry", {dot(syms["ResourceLocation"])}.class).invoke(activeRm, itemRl);',
            '            boolean vanillaFrozen = (boolean) frCls.getMethod("isLocked").invoke(vanillaItemReg);',
            f'            Class<?> nwCls = Class.forName("net.minecraftforge.registries.NamespacedWrapper", true, cl); Field nwLocked = nwCls.getDeclaredField("locked"); nwLocked.setAccessible(true); boolean activeFrozen = nwLocked.getBoolean({dot(syms["BuiltInRegistries"])}.{syms["BIR_ITEM"]});',
            f'            {dot(syms["ResourceLocation"])} probeId = new {dot(syms["ResourceLocation"])}("z_t33_init_post_fabric", "t33_init_fabric_item");',
            f'            {dot(syms["Item"])} probeItem = new {dot(syms["Item"])}(new {java_type(syms["Item_Properties"])}());',
            f'            {dot(syms["Registry"])}.{syms["Registry_register"]}({dot(syms["BuiltInRegistries"])}.{syms["BIR_ITEM"]}, probeId, probeItem);',
            f'            boolean inBuiltIn = (({dot(syms["Registry"])}<?>) {dot(syms["BuiltInRegistries"])}.{syms["BIR_ITEM"]}).{syms["Registry_containsKey"]}(probeId);',
            '            REPORT.put("clean_c3_vanilla_snapshot_frozen", vanillaFrozen);',
            '            REPORT.put("clean_c3_active_registry_unfrozen_during_fabric_init", !activeFrozen);',
            '            REPORT.put("clean_c3_fabric_item_registered", inBuiltIn);',
            "        } catch (Throwable t) {",
            "            Throwable cause = (t instanceof InvocationTargetException && t.getCause() != null) ? t.getCause() : t;",
            '            REPORT.put("clean_c3_error", cause.toString());',
            "        }",
            "        try {",
            f'            Class<?> pumpkinCls = Class.forName("{dot(syms["PumpkinBlock"])}", true, cl);',
            f'            Class<?> tripWireCls = Class.forName("{dot(syms["TripWireBlock"])}", true, cl);',
            f'            Class<?> boneMealCls = Class.forName("{dot(syms["BoneMealItem"])}", true, cl);',
            '            REPORT.put("init_r2_1_targets_loaded", pumpkinCls != null && tripWireCls != null && boneMealCls != null);',
            '            REPORT.put("init_r2_1_prelaunch_dyn_getmixins_called", Boolean.getBoolean("t33.init.prelaunch.dyn.getmixins.called"));',
            "        } catch (Throwable t) {",
            '            REPORT.put("init_r2_1_targets_loaded", false);',
            '            REPORT.put("init_r2_1_load_error", t.toString());',
            "        }",
            "        flushReport();",
            "    }",
            "    public static void flushReport() {",
            '        String out = System.getProperty("t33.init.fabric.out", "");',
            "        if (out.isEmpty()) return;",
            "        try {",
            "            Files.createDirectories(Paths.get(out).getParent());",
            "            Files.writeString(Paths.get(out), new GsonBuilder().setPrettyPrinting().create().toJson(REPORT), StandardCharsets.UTF_8);",
            "        } catch (Throwable ignored) {}",
            "    }",
            "}",
        ]) + "\n",
        encoding="utf-8",
    )

    (post_src / "t33/init/post/T33InitFabricClientMod.java").write_text(
        "\n".join([
            "package t33.init.post;",
            "import com.google.gson.JsonObject;",
            "import net.fabricmc.api.ClientModInitializer;",
            "import java.lang.reflect.InvocationTargetException;",
            "import java.lang.reflect.Method;",
            "public final class T33InitFabricClientMod implements ClientModInitializer {",
            "    @Override public void onInitializeClient() {",
            "        ClassLoader cl = T33InitFabricClientMod.class.getClassLoader();",
            "        try {",
            '            Class<?> chCls = Class.forName("net.minecraftforge.common.crafting.CraftingHelper", true, cl);',
            '            Class<?> icondCls = Class.forName("net.minecraftforge.common.crafting.conditions.ICondition", true, cl);',
            '            Class<?> ictxCls = Class.forName("net.minecraftforge.common.crafting.conditions.ICondition$IContext", true, cl);',
            '            Object emptyCtx = ictxCls.getField("EMPTY").get(null);',
            '            Method testMethod = icondCls.getMethod("test", ictxCls);',
            '            Object condExt = chCls.getMethod("getCondition", JsonObject.class).invoke(null, T33InitFabricMod.modLoadedJson("t33_init_forge"));',
            '            boolean extLoadedOnClientInit = (boolean) testMethod.invoke(condExt, emptyCtx);',
            '            T33InitFabricMod.REPORT.put("init_r2_3_client_init_cond_ok", extLoadedOnClientInit);',
            "        } catch (Throwable t) {",
            "            Throwable cause = (t instanceof InvocationTargetException && t.getCause() != null) ? t.getCause() : t;",
            '            T33InitFabricMod.REPORT.put("init_r2_3_client_init_cond_ok", false);',
            '            T33InitFabricMod.REPORT.put("init_r2_3_client_init_err", cause.toString());',
            "        }",
            "        T33InitFabricMod.flushReport();",
            "    }",
            "}",
        ]) + "\n",
        encoding="utf-8",
    )

    post_java = [str(p) for p in sorted(post_src.rglob("*.java"))]
    run_subprocess(
        [javac17_exe(), "-proc:none", "-encoding", "UTF-8", "-cp", fab_cp, "-d", str(post_cls), *post_java],
        check=True,
        low_priority=low_priority,
    )
    (post_cls / "fabric.mod.json").write_text(
        json.dumps(
            {
                "schemaVersion": 1,
                "id": "z_t33_init_post_fabric",
                "version": "0.1.0",
                "name": "T33 Init Post-PreLaunch Fabric Probe",
                "environment": "*",
                "depends": {"artynis_rotcennoc": "*"},
                "entrypoints": {
                    "preLaunch": ["t33.init.post.T33InitPostPreLaunch"],
                    "main": ["t33.init.post.T33InitFabricMod"],
                    "client": ["t33.init.post.T33InitFabricClientMod"],
                },
            },
            indent=2,
        ),
        encoding="utf-8",
    )
    (post_cls / "t33_init_post_prelaunch.mixins.json").write_text(
        json.dumps(
            {
                "required": True,
                "minVersion": "0.8",
                "package": "t33.init.post.mixin",
                "compatibilityLevel": "JAVA_17",
                "mixins": ["T33InitPostPreLaunchPumpkinMixin"],
                "injectors": {"defaultRequire": 1},
            },
            indent=2,
        ),
        encoding="utf-8",
    )
    post_fab_jar = pack_jar(post_cls, BUILD_ROOT / "z_t33_init_post_fabric.jar")

    # --- 3. Real SRG Forge mod jar (t33_init_forge) ---
    fg_src = BUILD_ROOT / "forge-src"
    fg_cls = BUILD_ROOT / "forge-cls"
    for d in (fg_src, fg_cls):
        if d.exists():
            shutil.rmtree(d)
        d.mkdir(parents=True, exist_ok=True)
    (fg_src / "t33/init/forge").mkdir(parents=True, exist_ok=True)

    (fg_src / "t33/init/forge/T33InitForgeMod.java").write_text(
        "\n".join([
            "package t33.init.forge;",
            "import com.google.gson.GsonBuilder;",
            "import net.minecraft.resources.ResourceLocation;",
            "import net.minecraft.world.item.Item;",
            "import net.minecraftforge.fml.ModContainer;",
            "import net.minecraftforge.fml.ModList;",
            "import net.minecraftforge.fml.common.Mod;",
            "import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;",
            "import net.minecraftforge.fml.event.lifecycle.FMLLoadCompleteEvent;",
            "import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;",
            "import net.minecraftforge.registries.ForgeRegistries;",
            "import net.minecraftforge.registries.RegisterEvent;",
            "import java.nio.charset.StandardCharsets;",
            "import java.nio.file.Files;",
            "import java.nio.file.Paths;",
            "import java.util.*;",
            '@Mod("t33_init_forge")',
            "public final class T33InitForgeMod {",
            "    public static final Map<String, Object> REPORT = Collections.synchronizedMap(new LinkedHashMap<>());",
            "    public T33InitForgeMod() {",
            '        Optional<? extends ModContainer> selfContainer = ModList.get().getModContainerById("t33_init_forge");',
            '        REPORT.put("forge_construct_container_class", selfContainer.map(c -> c.getClass().getName()).orElse("MISSING"));',
            '        REPORT.put("forge_construct_mod_object_matches_this", ModList.get().getModObjectById("t33_init_forge").map(o -> o == this).orElse(false));',
            "        var modBus = FMLJavaModLoadingContext.get().getModEventBus();",
            "        modBus.addListener(this::onRegister);",
            "        modBus.addListener(this::onCommonSetup);",
            "        modBus.addListener(this::onLoadComplete);",
            "        flushReport();",
            "    }",
            "    private void onRegister(RegisterEvent event) {",
            '        event.register(ForgeRegistries.Keys.ITEMS, helper -> helper.register(new ResourceLocation("t33_init_forge", "t33_init_forge_item"), new Item(new Item.Properties())));',
            "    }",
            "    private void onCommonSetup(FMLCommonSetupEvent event) {",
            '        REPORT.put("forge_construct_mod_object_matches_this", ModList.get().getModObjectById("t33_init_forge").map(o -> o == this).orElse(false));',
            '        REPORT.put("common_setup_has_fabric_item", ForgeRegistries.ITEMS.containsKey(new ResourceLocation("z_t33_init_post_fabric", "t33_init_fabric_item")));',
            '        REPORT.put("common_setup_has_forge_item", ForgeRegistries.ITEMS.containsKey(new ResourceLocation("t33_init_forge", "t33_init_forge_item")));',
            "        flushReport();",
            "    }",
            "    private void onLoadComplete(FMLLoadCompleteEvent event) {",
            '        REPORT.put("load_complete_reached", true);',
            "        flushReport();",
            "    }",
            "    public static void flushReport() {",
            '        String out = System.getProperty("t33.init.forge.out", "");',
            "        if (out.isEmpty()) return;",
            "        try {",
            "            Files.createDirectories(Paths.get(out).getParent());",
            "            Files.writeString(Paths.get(out), new GsonBuilder().setPrettyPrinting().create().toJson(REPORT), StandardCharsets.UTF_8);",
            "        } catch (Throwable ignored) {}",
            "    }",
            "}",
        ]) + "\n",
        encoding="utf-8",
    )

    srg_client = CACHE / "forge-client/libraries/net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-srg.jar"
    forge_uni = CACHE / "downloads/forge-1.20.1-47.4.32-universal.jar"
    forge_lib_jars = [str(p) for p in sorted((CACHE / "forge-client/libraries").rglob("*.jar"))]
    mc_lib_jars = [str(p) for p in sorted((CACHE / "mc-client-libs").rglob("*.jar"))]
    forge_client_patched = CACHE / "forge-client/libraries/net/minecraftforge/forge/1.20.1-47.4.32/forge-1.20.1-47.4.32-client.jar"
    fg_cp = os.pathsep.join([*([str(forge_client_patched)] if forge_client_patched.is_file() else []), str(forge_uni), str(srg_client), *forge_lib_jars, *mc_lib_jars])
    fg_java = [str(p) for p in sorted(fg_src.rglob("*.java"))]
    run_subprocess([javac17_exe(), "-proc:none", "-encoding", "UTF-8", "-cp", fg_cp, "-d", str(fg_cls), *fg_java], check=True, low_priority=low_priority)
    (fg_cls / "META-INF").mkdir(parents=True, exist_ok=True)
    (fg_cls / "META-INF/MANIFEST.MF").write_text("Manifest-Version: 1.0\n", encoding="utf-8")
    (fg_cls / "META-INF/mods.toml").write_text(
        'modLoader="javafml"\nloaderVersion="[47,)"\nlicense="LGPL-2.1-only"\n[[mods]]\nmodId="t33_init_forge"\nversion="0.1.0"\ndisplayName="T33 Init Forge Probe"\ndescription="T33 Init Forge Probe"\n',
        encoding="utf-8",
    )
    (fg_cls / "pack.mcmeta").write_text(json.dumps({"pack": {"description": "T33 Init Forge Probe", "pack_format": 15}}, indent=2) + "\n", encoding="utf-8")
    fg_jar = pack_jar(fg_cls, BUILD_ROOT / "t33_init_forge_probe.jar")

    # --- 4. D30 Compat pack jar (t33_init_compat) ---
    cm_src = BUILD_ROOT / "compat-src"
    cm_cls = BUILD_ROOT / "compat-cls"
    for d in (cm_src, cm_cls):
        if d.exists():
            shutil.rmtree(d)
        d.mkdir(parents=True, exist_ok=True)
    (cm_src / "t33/init/compat/mixin").mkdir(parents=True, exist_ok=True)

    (cm_src / "t33/init/compat/T33InitCompatAdapter.java").write_text(
        "\n".join([
            "package t33.init.compat;",
            "import com.google.gson.GsonBuilder;",
            "import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatAdapter;",
            "import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatContext;",
            "import java.nio.charset.StandardCharsets;",
            "import java.nio.file.Files;",
            "import java.nio.file.Paths;",
            "import java.util.LinkedHashMap;",
            "import java.util.Map;",
            "public final class T33InitCompatAdapter implements CompatAdapter {",
            "    @Override public void register(CompatContext context) {}",
            "    @Override public void onPreLaunch(CompatContext context) {",
            "        Map<String, Object> rep = new LinkedHashMap<>();",
            '        context.registerMixinConfig("t33_init_compat_forge_aware.mixins.json");',
            '        rep.put("compat_registered_forge_aware_mixin", true);',
            '        String out = System.getProperty("t33.init.compat.out", "");',
            "        if (!out.isEmpty()) {",
            "            try {",
            "                Files.createDirectories(Paths.get(out).getParent());",
            "                Files.writeString(Paths.get(out), new GsonBuilder().setPrettyPrinting().create().toJson(rep), StandardCharsets.UTF_8);",
            "            } catch (Throwable ignored) {}",
            "        }",
            "    }",
            "}",
        ]) + "\n",
        encoding="utf-8",
    )

    apply_bonemeal_desc = f"(L{syms['ItemStack']};L{syms['Level']};L{syms['BlockPos']};L{syms['Player']};)Z"
    (cm_src / "t33/init/compat/mixin/T33InitCompatForgeAwareBoneMealMixin.java").write_text(
        "\n".join([
            "package t33.init.compat.mixin;",
            "import org.spongepowered.asm.mixin.Mixin;",
            "import org.spongepowered.asm.mixin.injection.At;",
            "import org.spongepowered.asm.mixin.injection.Inject;",
            "import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;",
            f"@Mixin(value = {dot(syms['BoneMealItem'])}.class, remap = false)",
            "public abstract class T33InitCompatForgeAwareBoneMealMixin {",
            f'    @Inject(method = "applyBonemeal{apply_bonemeal_desc}", at = @At("HEAD"), remap = false)',
            f"    private static void t33Init$onForgeApplyBonemeal({dot(syms['ItemStack'])} stack, {dot(syms['Level'])} level, {dot(syms['BlockPos'])} pos, {dot(syms['Player'])} player, CallbackInfoReturnable<Boolean> cir) {{",
            '        System.setProperty("t33.init.compat.bonemeal.hit", "true");',
            "    }",
            "}",
        ]) + "\n",
        encoding="utf-8",
    )

    cm_cp = os.pathsep.join([str(KERNEL_JAR), *cp_client_inter])
    cm_java = [str(p) for p in sorted(cm_src.rglob("*.java"))]
    run_subprocess([javac17_exe(), "-proc:none", "-encoding", "UTF-8", "-cp", cm_cp, "-d", str(cm_cls), *cm_java], check=True, low_priority=low_priority)
    (cm_cls / "META-INF").mkdir(parents=True, exist_ok=True)
    (cm_cls / "META-INF/artynis-compat.json").write_text(
        json.dumps(
            {
                "schema_version": 1,
                "id": "t33_init_compat",
                "version": "0.1.0",
                "targets": [
                    {"mod_id": "z_t33_init_post_fabric", "loader": "fabric", "version_range": ">=0.1.0"},
                    {"mod_id": "t33_init_forge", "loader": "forge", "version_range": ">=0.1.0"},
                ],
                "entrypoints": ["t33.init.compat.T33InitCompatAdapter"],
            },
            indent=2,
        ),
        encoding="utf-8",
    )
    (cm_cls / "t33_init_compat_forge_aware.mixins.json").write_text(
        json.dumps(
            {
                "required": True,
                "minVersion": "0.8",
                "package": "t33.init.compat.mixin",
                "compatibilityLevel": "JAVA_17",
                "mixins": ["T33InitCompatForgeAwareBoneMealMixin"],
                "injectors": {"defaultRequire": 1},
            },
            indent=2,
        ),
        encoding="utf-8",
    )
    cm_jar = pack_jar(cm_cls, BUILD_ROOT / "t33_init_compat_pack.jar")
    return [early_fab_jar, post_fab_jar, fg_jar, cm_jar]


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
    print(f"[t33-init] {tag:24s} exit={proc.returncode} timeout={timed_out} elapsed={elapsed_ms}ms", flush=True)
    return proc.returncode, timed_out, elapsed_ms, lines, log_file


def load_json(p: Path) -> dict:
    return json.loads(p.read_text(encoding="utf-8")) if p.is_file() else {}



def run_server_suite(mod_jars: list[Path], max_threads: int) -> dict:
    run_dir = CACHE / "t33-init-runs" / "server"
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
    fab_out = out_base / "t33_init_srv_fabric.json"
    fg_out = out_base / "t33_init_srv_forge.json"
    cm_out = out_base / "t33_init_srv_compat.json"
    ad_out = out_base / "t33_init_srv_adapt.json"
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
        f"-Dt33.init.fabric.out={fab_out}",
        f"-Dt33.init.forge.out={fg_out}",
        f"-Dt33.init.compat.out={cm_out}",
        "-cp",
        os.pathsep.join(cp_entries),
        "net.fabricmc.loader.impl.launch.knot.KnotServer",
        "nogui",
    ]
    rc, to, ms, lines, log_file = run_process(tag="t33_init_server", cmd=cmd, cwd=run_dir, stop_on_server_done=True)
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
    run_dir = CACHE / "t33-init-runs" / "client"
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
    fab_out = out_base / "t33_init_cli_fabric.json"
    fg_out = out_base / "t33_init_cli_forge.json"
    cm_out = out_base / "t33_init_cli_compat.json"
    ad_out = out_base / "t33_init_cli_adapt.json"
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
        f"-Dt33.init.fabric.out={fab_out}",
        f"-Dt33.init.forge.out={fg_out}",
        f"-Dt33.init.compat.out={cm_out}",
        "-cp",
        os.pathsep.join(cp_entries),
        main_class,
        "--username",
        "T33InitProbe",
        "--version",
        "fabric-loader-0.20.1-1.20.1",
        "--gameDir",
        str(run_dir),
        "--assetsDir",
        meta["assets_dir"],
        "--assetIndex",
        meta["asset_index"],
        "--uuid",
        "00000000000030009000000000000033",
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
    rc, to, ms, lines, log_file = run_process(tag="t33_init_client", cmd=cmd, cwd=run_dir, stop_on_server_done=False)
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



def _has_mixin_entry(entries: list[dict], substr: str) -> bool:
    for item in entries or []:
        cls_name = item.get("mixinClass") or item.get("mixin_class") or ""
        if substr in cls_name:
            return True
    return False


def evaluate(srv: dict, cli: dict) -> dict:
    sf, sg, sc, sa = srv["fabric"], srv["forge"], srv["compat"], srv["adapt"]
    cf, cg, cc, ca = cli["fabric"], cli["forge"], cli["compat"], cli["adapt"]

    srv_post_adapted = _has_mixin_entry(sa.get("adapted") or [], "T33InitPostPreLaunchPumpkinMixin")
    srv_post_fallback = _has_mixin_entry(sa.get("fallbacks") or [], "T33InitPostPreLaunchPumpkinMixin")
    srv_dyn_adapted = _has_mixin_entry(sa.get("adapted") or [], "T33InitPreLaunchDynTripWireMixin")
    srv_dyn_fallback = _has_mixin_entry(sa.get("fallbacks") or [], "T33InitPreLaunchDynTripWireMixin")
    srv_compat_touched = _has_mixin_entry(sa.get("adapted") or [], "T33InitCompatForgeAwareBoneMealMixin") or _has_mixin_entry(
        sa.get("fallbacks") or [], "T33InitCompatForgeAwareBoneMealMixin"
    )

    cli_post_adapted = _has_mixin_entry(ca.get("adapted") or [], "T33InitPostPreLaunchPumpkinMixin")
    cli_dyn_adapted = _has_mixin_entry(ca.get("adapted") or [], "T33InitPreLaunchDynTripWireMixin")
    cli_compat_touched = _has_mixin_entry(ca.get("adapted") or [], "T33InitCompatForgeAwareBoneMealMixin") or _has_mixin_entry(
        ca.get("fallbacks") or [], "T33InitCompatForgeAwareBoneMealMixin"
    )

    defects = {
        "INIT-R2-1_late_prelaunch_and_prelaunch_dyn_mixin_auto_adapt": {
            "passed": bool(
                sf.get("post_prelaunch_ran_after_artynis") is True
                and sf.get("init_r2_1_targets_loaded") is True
                and sf.get("init_r2_1_prelaunch_dyn_getmixins_called") is True
                and srv_post_adapted
                and not srv_post_fallback
                and srv_dyn_adapted
                and not srv_dyn_fallback
                and sc.get("compat_registered_forge_aware_mixin") is True
                and not srv_compat_touched
                and cf.get("post_prelaunch_ran_after_artynis") is True
                and cf.get("init_r2_1_targets_loaded") is True
                and cli_post_adapted
                and cli_dyn_adapted
                and cc.get("compat_registered_forge_aware_mixin") is True
                and not cli_compat_touched
                and srv["exit"] == 0
                and cli["exit"] == 0
            ),
            "server_post_prelaunch_adapted": srv_post_adapted,
            "server_post_prelaunch_fallback": srv_post_fallback,
            "server_prelaunch_dyn_adapted": srv_dyn_adapted,
            "server_prelaunch_dyn_fallback": srv_dyn_fallback,
            "server_compat_forge_aware_untouched": not srv_compat_touched,
            "client_post_prelaunch_adapted": cli_post_adapted,
            "client_prelaunch_dyn_adapted": cli_dyn_adapted,
        },
        "INIT-R2-3_early_modlist_for_fabric_mod_initializers": {
            "passed": bool(
                sf.get("init_r2_3_modlist_non_null") is True
                and sf.get("init_r2_3_early_checks_ok") is True
                and sg.get("forge_construct_container_class") == "net.minecraftforge.fml.javafmlmod.FMLModContainer"
                and sg.get("forge_construct_mod_object_matches_this") is True
                and cf.get("init_r2_3_early_checks_ok") is True
                and cf.get("init_r2_3_client_init_cond_ok") is True
                and cg.get("forge_construct_container_class") == "net.minecraftforge.fml.javafmlmod.FMLModContainer"
                and cg.get("forge_construct_mod_object_matches_this") is True
                and srv["exit"] == 0
                and cli["exit"] == 0
            ),
            "server_fabric_evidence": {k: v for k, v in sf.items() if k.startswith("init_r2_3_")},
            "server_forge_handoff": {
                "container_class": sg.get("forge_construct_container_class"),
                "mod_object_matches": sg.get("forge_construct_mod_object_matches_this"),
            },
            "client_fabric_evidence": {k: v for k, v in cf.items() if k.startswith("init_r2_3_")},
        },
    }

    clean_paths = {
        "C2_early_forge_config_spec_defaults_before_toml_load": {
            "passed": int(sf.get("clean_c2_early_forge_config_values_read") or 0) > 0
            and int(cf.get("clean_c2_early_forge_config_values_read") or 0) > 0,
            "server_values_read": sf.get("clean_c2_early_forge_config_values_read"),
            "client_values_read": cf.get("clean_c2_early_forge_config_values_read"),
        },
        "C3_vanilla_snapshot_frozen_while_active_unlocked_for_fabric_init": {
            "passed": bool(
                sf.get("clean_c3_vanilla_snapshot_frozen") is True
                and sf.get("clean_c3_active_registry_unfrozen_during_fabric_init") is True
                and sf.get("clean_c3_fabric_item_registered") is True
                and sg.get("common_setup_has_fabric_item") is True
                and sg.get("common_setup_has_forge_item") is True
            ),
        },
        "C4_client_deferred_builtin_registries_freeze_after_forge_mod_loading": {
            "passed": bool(
                cli["deferred_freeze_completed"] is True
                and cg.get("common_setup_has_fabric_item") is True
                and cg.get("common_setup_has_forge_item") is True
                and cg.get("load_complete_reached") is True
            ),
        },
    }

    all_passed = all(v["passed"] for v in defects.values()) and all(v["passed"] for v in clean_paths.values())
    return {
        "all_passed": all_passed,
        "defects": defects,
        "clean_paths": clean_paths,
        "server_exit": srv["exit"],
        "client_exit": cli["exit"],
    }


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", type=Path, default=CACHE / "analysis" / "t33_init_verify.json")
    ap.add_argument("--max-threads", type=int, default=default_max_threads())
    ap.add_argument("--low-priority", action="store_true", default=default_low_priority())
    args = ap.parse_args()

    syms = resolve_intermediary_symbols()
    mod_jars = build_t33_init_jars(syms, low_priority=args.low_priority)
    srv = run_server_suite(mod_jars, max_threads=args.max_threads)
    cli = run_client_suite(mod_jars, max_threads=args.max_threads)
    summary = evaluate(srv, cli)
    report = {
        "summary": summary,
        "server": srv,
        "client": cli,
    }
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps(report, indent=2), encoding="utf-8")
    print(json.dumps(summary, indent=2), flush=True)
    return 0 if summary["all_passed"] else 1


if __name__ == "__main__":
    sys.exit(main())
