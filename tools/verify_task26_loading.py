"""Task 26 Loading (class loading order) runtime KnotServer verifier.

Builds synthetic Fabric and Forge test jars with zero third-party mod names and verifies:
  - t26_loading_l1_early_fabric_plugin: early Fabric IMixinConfigPlugin loading a colliding
    net.minecraftforge.* class must observe D28-merged bytecode rather than pre-empting
    GameTransformer.patchedClasses in KnotClassLoader.
  - t26_loading_l4_langprovider_remap: external FMLModType=LANGPROVIDER jars must be SRG->Intermediary
    remapped and registered as Forge CodeSources before KnotClassLoader loads them.
  - t26_loading_l5_multirelease_jar: Multi-Release Forge mod jars with META-INF/versions/17 and
    META-INF/versions/25 entries must load and scan the Java 17 runtime class without crashing
    FML BackgroundScanHandler on future-JDK versioned entries.
"""

from __future__ import annotations

import argparse
import json
import os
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
from verify_fabric_api import (
    CACHE,
    FABRIC_API_JAR,
    KERNEL_JAR,
    PATCHES_JAR,
    ROOT,
    get_fabric_classpath,
)
from verify_task09_repros import write_server_files
from verify_world_run import build_driver_jar

OUT_ANALYSIS = CACHE / "analysis"
OUT_LOGS = CACHE / "logs" / "task26-loading"
BUILD_ROOT = CACHE / "tools-build" / "t26-loading"


def _compile_java(sources: dict[str, str], classpath: list[Path | str], out_dir: Path, low_priority: bool) -> None:
    if out_dir.exists():
        shutil.rmtree(out_dir)
    src_dir = out_dir.parent / (out_dir.name + "-src")
    if src_dir.exists():
        shutil.rmtree(src_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    src_files: list[str] = []
    for rel, content in sources.items():
        p = src_dir / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(content, encoding="utf-8")
        src_files.append(str(p))
    cp_str = os.pathsep.join(str(x) for x in classpath)
    run_subprocess(
        [javac17_exe(), "-encoding", "UTF-8", "--release", "17", "-cp", cp_str, "-d", str(out_dir), *src_files],
        cwd=ROOT,
        check=True,
        low_priority=low_priority,
    )


def _collect_forge_compile_jars() -> list[Path]:
    jars: list[Path] = []
    univ = CACHE / "downloads" / "forge-1.20.1-47.4.32-universal.jar"
    if univ.is_file():
        jars.append(univ)
    lib_root = CACHE / "forge-client" / "libraries"
    if lib_root.is_dir():
        for p in sorted(lib_root.rglob("*.jar")):
            jars.append(p)
    if KERNEL_JAR.is_file():
        jars.append(KERNEL_JAR)
    return jars


def _run_knot_server(
    *,
    tag: str,
    run_dir: Path,
    mod_jars: list[Path],
    extra_jvm_args: list[str],
    max_threads: int,
    timeout_s: int = 180,
) -> tuple[int, bool, int, list[str], Path]:
    if run_dir.exists():
        shutil.rmtree(run_dir)
    run_dir.mkdir(parents=True, exist_ok=True)
    mods_dir = run_dir / "mods"
    mods_dir.mkdir(exist_ok=True)
    shutil.copy2(FABRIC_API_JAR, mods_dir / FABRIC_API_JAR.name)
    shutil.copy2(KERNEL_JAR, mods_dir / KERNEL_JAR.name)
    shutil.copy2(PATCHES_JAR, mods_dir / PATCHES_JAR.name)
    for mj in mod_jars:
        shutil.copy2(mj, mods_dir / mj.name)
    write_server_files(run_dir)

    cp_entries, _ = get_fabric_classpath("server")
    cmd = [
        java17_exe(),
        "-Xmx2G",
        *jvm_thread_limit_args(max_threads),
        f"-Dartynis.cache.dir={CACHE}",
        f"-Dartynis.manifest.path={ROOT / 'patches' / 'manifest.json'}",
        f"-Dartynis.conflicts.path={ROOT / 'patches' / 'conflicts.json'}",
        "-Dartynis.worldrun.worldName=world",
        *extra_jvm_args,
        "-cp",
        os.pathsep.join(cp_entries),
        "net.fabricmc.loader.impl.launch.knot.KnotServer",
        "nogui",
    ]

    OUT_LOGS.mkdir(parents=True, exist_ok=True)
    log_file = OUT_LOGS / f"{tag}.log"
    lines: list[str] = []
    t0 = time.monotonic()

    proc = subprocess.Popen(
        cmd,
        cwd=run_dir,
        stdin=subprocess.DEVNULL,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        encoding="utf-8",
        errors="replace",
        bufsize=1,
    )

    def reader() -> None:
        assert proc.stdout is not None
        with log_file.open("w", encoding="utf-8", errors="replace") as lf:
            for raw in proc.stdout:
                lf.write(raw)
                lf.flush()
                lines.append(raw.rstrip("\r\n"))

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
    print(f"[t26-loading] {tag:36s} exit={proc.returncode} timeout={timed_out} elapsed={elapsed_ms}ms", flush=True)
    return proc.returncode, timed_out, elapsed_ms, lines, log_file


def build_l1_jars(low_priority: bool) -> tuple[Path, Path]:
    cp_entries, _ = get_fabric_classpath("server")
    fabric_only_cp = [
        p for p in cp_entries
        if any(k in Path(p).name for k in ("fabric-loader", "sponge-mixin", "asm-"))
    ]
    l1_fab_cls = BUILD_ROOT / "l1-fabric-classes"
    _compile_java(
        {
            "net/minecraftforge/fml/config/IConfigSpec.java": """
package net.minecraftforge.fml.config;

public interface IConfigSpec<T extends IConfigSpec<T>> {
    default String t26LoadingFabricFacet() {
        return "fabric-port";
    }
}
""",
            "com/t26loading/earlyfabric/EarlyFabricLoadingPlugin.java": """
package com.t26loading.earlyfabric;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

public final class EarlyFabricLoadingPlugin implements IMixinConfigPlugin {
    @Override
    public void onLoad(String mixinPackage) {
        String out = System.getProperty("artynis.t26.l1.out", "");
        try {
            Class<?> cls = Class.forName(
                    "net.minecraftforge.fml.config.IConfigSpec",
                    false,
                    EarlyFabricLoadingPlugin.class.getClassLoader()
            );
            List<String> names = new ArrayList<>();
            for (Method m : cls.getDeclaredMethods()) {
                names.add(m.getName());
            }
            Collections.sort(names);
            boolean hasForge = names.contains("isCorrect") && names.contains("acceptConfig");
            boolean hasFabric = names.contains("t26LoadingFabricFacet");
            boolean ok = hasForge && hasFabric;
            if (!out.isEmpty()) {
                Path p = Path.of(out);
                if (p.getParent() != null) Files.createDirectories(p.getParent());
                StringBuilder sb = new StringBuilder();
                sb.append("{\\"passed\\":").append(ok)
                  .append(",\\"has_forge_methods\\":").append(hasForge)
                  .append(",\\"has_fabric_facet\\":").append(hasFabric)
                  .append(",\\"methods\\":[");
                for (int i = 0; i < names.size(); i++) {
                    if (i > 0) sb.append(',');
                    sb.append('\\"').append(names.get(i)).append('\\"');
                }
                sb.append("]}\\n");
                Files.writeString(p, sb.toString(), StandardCharsets.UTF_8);
            }
        } catch (Throwable t) {
            if (!out.isEmpty()) {
                try {
                    Path p = Path.of(out);
                    if (p.getParent() != null) Files.createDirectories(p.getParent());
                    Files.writeString(p, "{\\"passed\\":false,\\"error\\":\\"" + t.getClass().getName() + "\\"}\\n",
                            StandardCharsets.UTF_8);
                } catch (Exception ignored) {
                }
            }
        }
    }

    @Override public String getRefMapperConfig() { return null; }
    @Override public boolean shouldApplyMixin(String targetClassName, String mixinClassName) { return true; }
    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
    @Override public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
""",
        },
        fabric_only_cp,
        l1_fab_cls,
        low_priority,
    )

    fab_jar = BUILD_ROOT / "000_aaa_t26_loading_early_fabric.jar"
    with zipfile.ZipFile(fab_jar, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr(
            "fabric.mod.json",
            json.dumps(
                {
                    "schemaVersion": 1,
                    "id": "aaa_t26_loading_early_fabric",
                    "version": "0.1.0",
                    "name": "T26 Loading Early Fabric Probe",
                    "environment": "*",
                    "mixins": ["aaa_t26_loading_early_fabric.mixins.json"],
                },
                indent=2,
            ),
        )
        zf.writestr(
            "aaa_t26_loading_early_fabric.mixins.json",
            json.dumps(
                {
                    "required": True,
                    "minVersion": "0.8",
                    "package": "com.t26loading.earlyfabric.mixin",
                    "compatibilityLevel": "JAVA_17",
                    "plugin": "com.t26loading.earlyfabric.EarlyFabricLoadingPlugin",
                    "mixins": [],
                },
                indent=2,
            ),
        )
        for cls_file in sorted(l1_fab_cls.rglob("*.class")):
            zf.write(cls_file, cls_file.relative_to(l1_fab_cls).as_posix())

    forge_cp = _collect_forge_compile_jars()
    l1_fg_cls = BUILD_ROOT / "l1-forge-classes"
    _compile_java(
        {
            "com/t26loading/l1forge/T26LoadingL1ForgeMod.java": """
package com.t26loading.l1forge;

import com.electronwill.nightconfig.core.CommentedConfig;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.IConfigSpec;

@Mod("t26_loading_l1_forge")
public final class T26LoadingL1ForgeMod {
    public T26LoadingL1ForgeMod() {
        try {
            IConfigSpec.class.getMethod("isCorrect", CommentedConfig.class);
            IConfigSpec.class.getMethod("t26LoadingFabricFacet");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("IConfigSpec missing merged methods in KnotClassLoader", e);
        }
    }
}
""",
        },
        forge_cp,
        l1_fg_cls,
        low_priority,
    )
    fg_jar = BUILD_ROOT / "t26_loading_l1_forge.jar"
    with zipfile.ZipFile(fg_jar, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr(
            "META-INF/mods.toml",
            'modLoader="javafml"\nloaderVersion="[47,)"\nlicense="LGPL-2.1-only"\n'
            '[[mods]]\nmodId="t26_loading_l1_forge"\nversion="1.0.0"\ndisplayName="T26 Loading L1 Forge"\n',
        )
        for cls_file in sorted(l1_fg_cls.rglob("*.class")):
            zf.write(cls_file, cls_file.relative_to(l1_fg_cls).as_posix())

    return fab_jar, fg_jar


def _ensure_srg_stub_classes(low_priority: bool) -> Path:
    stub_cls = BUILD_ROOT / "srg-stubs"
    _compile_java(
        {
            "net/minecraft/world/item/ItemStack.java": """
package net.minecraft.world.item;

public class ItemStack {
    public static final ItemStack f_41583_ = new ItemStack();
    public boolean m_41619_() {
        return true;
    }
}
""",
        },
        [],
        stub_cls,
        low_priority,
    )
    return stub_cls


def build_l4_jars(low_priority: bool) -> tuple[Path, Path]:
    srg_stubs = _ensure_srg_stub_classes(low_priority)
    forge_cp = [srg_stubs, *_collect_forge_compile_jars()]
    l4_cls = BUILD_ROOT / "l4-lang-classes"
    _compile_java(
        {
            "com/t26loading/lang/T26LoadingSrgProbe.java": """
package com.t26loading.lang;

import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisCollisionDispatch;
import net.minecraft.world.item.ItemStack;

public final class T26LoadingSrgProbe {
    public static boolean checkSrgEmpty() {
        return ItemStack.f_41583_.m_41619_();
    }

    public static boolean checkIsFabricCaller() {
        return ArtynisCollisionDispatch.isFabricCaller(Object.class);
    }
}
""",
            "com/t26loading/lang/T26LoadingModContainer.java": """
package com.t26loading.lang;

import net.minecraftforge.fml.ModContainer;
import net.minecraftforge.forgespi.language.IModInfo;

import java.util.Objects;

public final class T26LoadingModContainer extends ModContainer {
    private final Object modInstance = "t26_loading_customlang_instance";

    public T26LoadingModContainer(IModInfo info) {
        super(info);
        this.contextExtension = () -> null;
    }

    @Override
    public boolean matches(Object mod) {
        return Objects.equals(mod, modInstance);
    }

    @Override
    public Object getMod() {
        return modInstance;
    }
}
""",
            "com/t26loading/lang/T26LoadingLanguageProvider.java": """
package com.t26loading.lang;

import net.minecraftforge.forgespi.language.ILifecycleEvent;
import net.minecraftforge.forgespi.language.IModInfo;
import net.minecraftforge.forgespi.language.IModLanguageProvider;
import net.minecraftforge.forgespi.language.ModFileScanData;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

public final class T26LoadingLanguageProvider implements IModLanguageProvider {
    @Override
    public String name() {
        return "t26loadinglang";
    }

    @Override
    public Consumer<ModFileScanData> getFileVisitor() {
        return sd -> {
            Map<String, IModLanguageLoader> targets = new java.util.LinkedHashMap<>();
            for (var fileInfo : sd.getIModInfoData()) {
                for (IModInfo modInfo : fileInfo.getMods()) {
                    targets.put(modInfo.getModId(), new Target());
                }
            }
            sd.addLanguageLoader(targets);
        };
    }

    @Override
    public <R extends ILifecycleEvent<R>> void consumeLifecycleEvent(Supplier<R> consumeEvent) {}

    public static final class Target implements IModLanguageLoader {
        @SuppressWarnings("unchecked")
        @Override
        public <T> T loadMod(IModInfo info, ModFileScanData modFileScanResults, ModuleLayer gameLayer) {
            String out = System.getProperty("artynis.t26.l4.out", "");
            boolean srgOk = T26LoadingSrgProbe.checkSrgEmpty();
            boolean isFab = T26LoadingSrgProbe.checkIsFabricCaller();
            boolean ok = srgOk && !isFab;
            if (!out.isEmpty()) {
                try {
                    Path p = Path.of(out);
                    if (p.getParent() != null) Files.createDirectories(p.getParent());
                    String json = "{\\"passed\\":" + ok
                            + ",\\"srg_itemstack_empty\\":" + srgOk
                            + ",\\"is_fabric_caller\\":" + isFab
                            + ",\\"mod_id\\":\\"" + info.getModId() + "\\"}\\n";
                    Files.writeString(p, json, StandardCharsets.UTF_8);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }
            if (!ok) {
                throw new IllegalStateException("L4 LANGPROVIDER check failed: srgOk=" + srgOk + ", isFab=" + isFab);
            }
            return (T) new T26LoadingModContainer(info);
        }
    }
}
""",
        },
        forge_cp,
        l4_cls,
        low_priority,
    )

    lang_jar = BUILD_ROOT / "t26_loading_langprovider.jar"
    with zipfile.ZipFile(lang_jar, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr(
            "META-INF/MANIFEST.MF",
            "Manifest-Version: 1.0\r\nFMLModType: LANGPROVIDER\r\nImplementation-Version: 1.0\r\n\r\n",
        )
        zf.writestr(
            "META-INF/services/net.minecraftforge.forgespi.language.IModLanguageProvider",
            "com.t26loading.lang.T26LoadingLanguageProvider\n",
        )
        for cls_file in sorted(l4_cls.rglob("*.class")):
            zf.write(cls_file, cls_file.relative_to(l4_cls).as_posix())

    consumer_jar = BUILD_ROOT / "t26_loading_customlang_mod.jar"
    with zipfile.ZipFile(consumer_jar, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr(
            "META-INF/mods.toml",
            'modLoader="t26loadinglang"\nloaderVersion="[1,)"\nlicense="LGPL-2.1-only"\n'
            '[[mods]]\nmodId="t26_loading_customlang_mod"\nversion="1.0.0"\ndisplayName="T26 Loading Custom Lang"\n',
        )

    return lang_jar, consumer_jar


def build_l5_jar(low_priority: bool) -> Path:
    srg_stubs = _ensure_srg_stub_classes(low_priority)
    forge_cp = [srg_stubs, *_collect_forge_compile_jars()]

    base_cls = BUILD_ROOT / "l5-base-classes"
    _compile_java(
        {
            "com/t26loading/mr/MrVersionedSubscriber.java": """
package com.t26loading.mr;

public final class MrVersionedSubscriber {
    public static int activeRelease() { return 8; }
    public static boolean subscriberFired() { return false; }
    public static boolean srgRemappedOk() { return false; }
}
""",
            "com/t26loading/mr/MrEventBase.java": """
package com.t26loading.mr;

public class MrEventBase {
}
""",
            "com/t26loading/mr/Jdk21OnlySubscriber.java": """
package com.t26loading.mr;

import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLConstructModEvent;

@Mod.EventBusSubscriber(modid = "t26_loading_mr_mod", bus = Mod.EventBusSubscriber.Bus.MOD)
public final class Jdk21OnlySubscriber {
    @SubscribeEvent
    public static void onConstruct(FMLConstructModEvent event) {
    }
}
""",
        },
        forge_cp,
        base_cls,
        low_priority,
    )

    v17_cls = BUILD_ROOT / "l5-v17-classes"
    _compile_java(
        {
            "com/t26loading/mr/MrVersionedSubscriber.java": """
package com.t26loading.mr;

import net.minecraft.world.item.ItemStack;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLConstructModEvent;

@Mod.EventBusSubscriber(modid = "t26_loading_mr_mod", bus = Mod.EventBusSubscriber.Bus.MOD)
public final class MrVersionedSubscriber {
    private static volatile boolean FIRED = false;
    private static volatile boolean SRG_OK = false;

    @SubscribeEvent
    public static void onConstruct(FMLConstructModEvent event) {
        FIRED = true;
        SRG_OK = ItemStack.f_41583_.m_41619_();
    }

    public static int activeRelease() { return 17; }
    public static boolean subscriberFired() { return FIRED; }
    public static boolean srgRemappedOk() { return SRG_OK; }
}
""",
            "com/t26loading/mr/MrEventBase.java": """
package com.t26loading.mr;

import net.minecraftforge.eventbus.api.Event;

public class MrEventBase extends Event {
}
""",
            "com/t26loading/mr/MrConcreteEvent.java": """
package com.t26loading.mr;

public final class MrConcreteEvent extends MrEventBase {
    private int count;
    public void increment() { count++; }
    public int count() { return count; }
}
""",
            "com/t26loading/mr/T26LoadingMrMod.java": """
package com.t26loading.mr;

import net.minecraftforge.eventbus.api.BusBuilder;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;

@Mod("t26_loading_mr_mod")
public final class T26LoadingMrMod {
    public T26LoadingMrMod() {
        FMLJavaModLoadingContext.get().getModEventBus().addListener(this::onCommonSetup);
    }

    private void onCommonSetup(FMLCommonSetupEvent event) {
        int rel = MrVersionedSubscriber.activeRelease();
        boolean fired = MrVersionedSubscriber.subscriberFired();
        boolean srgOk = MrVersionedSubscriber.srgRemappedOk();
        IEventBus testBus = BusBuilder.builder().build();
        Consumer<MrConcreteEvent> listener = MrConcreteEvent::increment;
        testBus.addListener(listener);
        MrConcreteEvent ev = new MrConcreteEvent();
        testBus.post(ev);
        boolean eventOk = (ev.count() == 1);
        boolean ok = (rel == 17 && fired && srgOk && eventOk);
        String out = System.getProperty("artynis.t26.l5.out", "");
        if (!out.isEmpty()) {
            try {
                Path p = Path.of(out);
                if (p.getParent() != null) Files.createDirectories(p.getParent());
                String json = "{\\"passed\\":" + ok
                        + ",\\"active_release\\":" + rel
                        + ",\\"subscriber_fired\\":" + fired
                        + ",\\"srg_remapped\\":" + srgOk
                        + ",\\"mr_event_posted\\":" + eventOk + "}\\n";
                Files.writeString(p, json, StandardCharsets.UTF_8);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
        if (!ok) {
            throw new IllegalStateException(
                    "L5 Multi-Release mismatch: rel=" + rel + " fired=" + fired + " srgOk=" + srgOk + " eventOk=" + eventOk
            );
        }
    }
}
""",
        },
        forge_cp,
        v17_cls,
        low_priority,
    )

    mr_jar = BUILD_ROOT / "t26_loading_mr_mod.jar"
    with zipfile.ZipFile(mr_jar, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr(
            "META-INF/MANIFEST.MF",
            "Manifest-Version: 1.0\r\nMulti-Release: true\r\n\r\n",
        )
        zf.writestr(
            "META-INF/mods.toml",
            'modLoader="javafml"\nloaderVersion="[47,)"\nlicense="LGPL-2.1-only"\n'
            '[[mods]]\nmodId="t26_loading_mr_mod"\nversion="1.0.0"\ndisplayName="T26 Loading MR Mod"\n',
        )
        zf.write(
            v17_cls / "com/t26loading/mr/T26LoadingMrMod.class",
            "com/t26loading/mr/T26LoadingMrMod.class",
        )
        zf.write(
            v17_cls / "com/t26loading/mr/MrConcreteEvent.class",
            "com/t26loading/mr/MrConcreteEvent.class",
        )
        zf.write(
            base_cls / "com/t26loading/mr/MrVersionedSubscriber.class",
            "com/t26loading/mr/MrVersionedSubscriber.class",
        )
        zf.write(
            v17_cls / "com/t26loading/mr/MrVersionedSubscriber.class",
            "META-INF/versions/17/com/t26loading/mr/MrVersionedSubscriber.class",
        )
        zf.write(
            base_cls / "com/t26loading/mr/MrEventBase.class",
            "com/t26loading/mr/MrEventBase.class",
        )
        zf.write(
            v17_cls / "com/t26loading/mr/MrEventBase.class",
            "META-INF/versions/17/com/t26loading/mr/MrEventBase.class",
        )
        jdk21_bytes = bytearray((base_cls / "com/t26loading/mr/Jdk21OnlySubscriber.class").read_bytes())
        jdk21_bytes[6] = 0
        jdk21_bytes[7] = 65
        zf.writestr("META-INF/versions/21/com/t26loading/mr/Jdk21OnlySubscriber.class", bytes(jdk21_bytes))

    return mr_jar



def build_l6_jars(low_priority: bool) -> tuple[Path, Path, Path]:
    srg_stubs = _ensure_srg_stub_classes(low_priority)
    forge_cp = [srg_stubs, *_collect_forge_compile_jars()]

    l6_lib_cls = BUILD_ROOT / "l6-stdlib-classes"
    _compile_java(
        {
            "com/t26loading/l6lib/L6LanguageStdlib.java": """
package com.t26loading.l6lib;

import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisCollisionDispatch;
import net.minecraft.world.item.ItemStack;

public final class L6LanguageStdlib {
    public static String providerName() {
        return "t26loadingl6";
    }

    public static boolean checkSrgEmpty() {
        return ItemStack.f_41583_.m_41619_();
    }

    public static boolean checkIsFabricCaller() {
        return ArtynisCollisionDispatch.isFabricCaller(Object.class);
    }
}
""",
            "com/t26loading/l6lib/L6BaseEvent.java": """
package com.t26loading.l6lib;

import net.minecraftforge.eventbus.api.Event;

public class L6BaseEvent extends Event {
}
""",
        },
        forge_cp,
        l6_lib_cls,
        low_priority,
    )

    stdlib_jar = BUILD_ROOT / "t26_loading_l6_stdlib-1.0.0.jar"
    with zipfile.ZipFile(stdlib_jar, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr(
            "META-INF/MANIFEST.MF",
            "Manifest-Version: 1.0\r\nFMLModType: LIBRARY\r\n\r\n",
        )
        for cls_file in sorted(l6_lib_cls.rglob("*.class")):
            zf.write(cls_file, cls_file.relative_to(l6_lib_cls).as_posix())

    l6_parent_cls = BUILD_ROOT / "l6-parent-lang-classes"
    _compile_java(
        {
            "com/t26loading/l6parent/L6ParentLangBase.java": """
package com.t26loading.l6parent;

import com.t26loading.l6lib.L6LanguageStdlib;
import net.minecraftforge.forgespi.language.ILifecycleEvent;
import net.minecraftforge.forgespi.language.IModLanguageProvider;

import java.util.function.Supplier;

public abstract class L6ParentLangBase implements IModLanguageProvider {
    @Override
    public String name() {
        return L6LanguageStdlib.providerName();
    }

    @Override
    public <R extends ILifecycleEvent<R>> void consumeLifecycleEvent(Supplier<R> consumeEvent) {}
}
""",
        },
        [l6_lib_cls, *forge_cp],
        l6_parent_cls,
        low_priority,
    )

    parent_lang_jar = BUILD_ROOT / "z_t26_loading_l6_parent_lang.jar"
    with zipfile.ZipFile(parent_lang_jar, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr(
            "META-INF/MANIFEST.MF",
            "Manifest-Version: 1.0\r\nFMLModType: LANGPROVIDER\r\nImplementation-Version: 1.0\r\n\r\n",
        )
        for cls_file in sorted(l6_parent_cls.rglob("*.class")):
            zf.write(cls_file, cls_file.relative_to(l6_parent_cls).as_posix())

    l6_child_cls = BUILD_ROOT / "l6-child-lang-classes"
    _compile_java(
        {
            "com/t26loading/l6child/L6ConcreteEvent.java": """
package com.t26loading.l6child;

import com.t26loading.l6lib.L6BaseEvent;

public final class L6ConcreteEvent extends L6BaseEvent {
    private int hits;
    public void recordHit() { hits++; }
    public int hits() { return hits; }
}
""",
            "com/t26loading/l6child/L6ModContainer.java": """
package com.t26loading.l6child;

import net.minecraftforge.fml.ModContainer;
import net.minecraftforge.forgespi.language.IModInfo;

import java.util.Objects;

public final class L6ModContainer extends ModContainer {
    private final Object modInstance = "t26_loading_l6_instance";

    public L6ModContainer(IModInfo info) {
        super(info);
        this.contextExtension = () -> null;
    }

    @Override
    public boolean matches(Object mod) {
        return Objects.equals(mod, modInstance);
    }

    @Override
    public Object getMod() {
        return modInstance;
    }
}
""",
            "com/t26loading/l6child/T26LoadingL6ChildLangProvider.java": """
package com.t26loading.l6child;

import com.t26loading.l6lib.L6LanguageStdlib;
import com.t26loading.l6parent.L6ParentLangBase;
import net.minecraftforge.eventbus.api.BusBuilder;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.forgespi.language.IModInfo;
import net.minecraftforge.forgespi.language.ModFileScanData;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

public final class T26LoadingL6ChildLangProvider extends L6ParentLangBase {
    @Override
    public Consumer<ModFileScanData> getFileVisitor() {
        return sd -> {
            Map<String, IModLanguageLoader> targets = new LinkedHashMap<>();
            for (var fileInfo : sd.getIModInfoData()) {
                for (IModInfo modInfo : fileInfo.getMods()) {
                    targets.put(modInfo.getModId(), new Target());
                }
            }
            sd.addLanguageLoader(targets);
        };
    }

    public static final class Target implements IModLanguageLoader {
        @SuppressWarnings("unchecked")
        @Override
        public <T> T loadMod(IModInfo info, ModFileScanData modFileScanResults, ModuleLayer gameLayer) {
            boolean srgOk = L6LanguageStdlib.checkSrgEmpty();
            boolean isFab = L6LanguageStdlib.checkIsFabricCaller();
            IEventBus bus = BusBuilder.builder().build();
            Consumer<L6ConcreteEvent> listener = L6ConcreteEvent::recordHit;
            bus.addListener(listener);
            L6ConcreteEvent ev = new L6ConcreteEvent();
            bus.post(ev);
            boolean eventOk = (ev.hits() == 1);
            boolean ok = srgOk && !isFab && eventOk;
            String out = System.getProperty("artynis.t26.l6.out", "");
            if (!out.isEmpty()) {
                try {
                    Path p = Path.of(out);
                    if (p.getParent() != null) Files.createDirectories(p.getParent());
                    String json = "{\\"passed\\":" + ok
                            + ",\\"srg_stdlib_ok\\":" + srgOk
                            + ",\\"is_fabric_caller\\":" + isFab
                            + ",\\"cross_jar_event_ok\\":" + eventOk
                            + ",\\"mod_id\\":\\"" + info.getModId() + "\\"}\\n";
                    Files.writeString(p, json, StandardCharsets.UTF_8);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }
            if (!ok) {
                throw new IllegalStateException("L6 check failed: srgOk=" + srgOk + ", isFab=" + isFab + ", eventOk=" + eventOk);
            }
            return (T) new L6ModContainer(info);
        }
    }
}
""",
        },
        [l6_parent_cls, l6_lib_cls, *forge_cp],
        l6_child_cls,
        low_priority,
    )

    child_lang_jar = BUILD_ROOT / "a_t26_loading_l6_child_lang.jar"
    with zipfile.ZipFile(child_lang_jar, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr(
            "META-INF/MANIFEST.MF",
            "Manifest-Version: 1.0\r\nFMLModType: LANGPROVIDER\r\nImplementation-Version: 1.0\r\n\r\n",
        )
        zf.writestr(
            "META-INF/services/net.minecraftforge.forgespi.language.IModLanguageProvider",
            "com.t26loading.l6child.T26LoadingL6ChildLangProvider\n",
        )
        zf.writestr(
            "META-INF/jarjar/metadata.json",
            json.dumps(
                {
                    "jars": [
                        {
                            "identifier": {"group": "com.t26loading", "artifact": "l6-stdlib"},
                            "version": {"range": "[1.0.0,)", "artifactVersion": "1.0.0"},
                            "path": "META-INF/jarjar/t26_loading_l6_stdlib-1.0.0.jar",
                            "isObfuscated": True,
                        }
                    ]
                },
                indent=2,
            ),
        )
        zf.write(stdlib_jar, "META-INF/jarjar/t26_loading_l6_stdlib-1.0.0.jar")
        for cls_file in sorted(l6_child_cls.rglob("*.class")):
            zf.write(cls_file, cls_file.relative_to(l6_child_cls).as_posix())

    consumer_jar = BUILD_ROOT / "t26_loading_l6_consumer_mod.jar"
    with zipfile.ZipFile(consumer_jar, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr(
            "META-INF/mods.toml",
            'modLoader="t26loadingl6"\nloaderVersion="[1,)"\nlicense="LGPL-2.1-only"\n'
            '[[mods]]\nmodId="t26_loading_l6_consumer_mod"\nversion="1.0.0"\ndisplayName="T26 Loading L6 Consumer"\n',
        )

    return child_lang_jar, parent_lang_jar, consumer_jar


def build_l8_jars(low_priority: bool) -> tuple[Path, Path]:
    cp_entries, _ = get_fabric_classpath("server")
    fabric_only_cp = [
        p for p in cp_entries
        if any(k in Path(p).name for k in ("fabric-loader", "sponge-mixin", "asm-"))
    ]
    l8_fab_cls = BUILD_ROOT / "l8-mr-fabric-classes"
    _compile_java(
        {
            "net/minecraftforge/fml/config/IConfigSpec.java": """
package net.minecraftforge.fml.config;

public interface IConfigSpec<T extends IConfigSpec<T>> {
    default String t26LoadingMrFabricFacet() {
        return "mr-fabric-17";
    }
}
""",
            "com/t26loading/mrfabric/MrEarlyFabricLoadingPlugin.java": """
package com.t26loading.mrfabric;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

public final class MrEarlyFabricLoadingPlugin implements IMixinConfigPlugin {
    @Override
    public void onLoad(String mixinPackage) {
        String out = System.getProperty("artynis.t26.l8.out", "");
        try {
            Class<?> cls = Class.forName(
                    "net.minecraftforge.fml.config.IConfigSpec",
                    false,
                    MrEarlyFabricLoadingPlugin.class.getClassLoader()
            );
            List<String> names = new ArrayList<>();
            for (Method m : cls.getDeclaredMethods()) {
                names.add(m.getName());
            }
            Collections.sort(names);
            boolean hasForge = names.contains("isCorrect") && names.contains("acceptConfig");
            boolean hasMrFabric = names.contains("t26LoadingMrFabricFacet");
            boolean ok = hasForge && hasMrFabric;
            if (!out.isEmpty()) {
                Path p = Path.of(out);
                if (p.getParent() != null) Files.createDirectories(p.getParent());
                StringBuilder sb = new StringBuilder();
                sb.append("{\\"passed\\":").append(ok)
                  .append(",\\"has_forge_methods\\":").append(hasForge)
                  .append(",\\"has_mr_fabric_facet\\":").append(hasMrFabric)
                  .append(",\\"methods\\":[");
                for (int i = 0; i < names.size(); i++) {
                    if (i > 0) sb.append(',');
                    sb.append('\\"').append(names.get(i)).append('\\"');
                }
                sb.append("]}\\n");
                Files.writeString(p, sb.toString(), StandardCharsets.UTF_8);
            }
        } catch (Throwable t) {
            if (!out.isEmpty()) {
                try {
                    Path p = Path.of(out);
                    if (p.getParent() != null) Files.createDirectories(p.getParent());
                    Files.writeString(p, "{\\"passed\\":false,\\"error\\":\\"" + t.getClass().getName() + "\\"}\\n",
                            StandardCharsets.UTF_8);
                } catch (Exception ignored) {
                }
            }
        }
    }

    @Override public String getRefMapperConfig() { return null; }
    @Override public boolean shouldApplyMixin(String targetClassName, String mixinClassName) { return true; }
    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
    @Override public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
""",
        },
        fabric_only_cp,
        l8_fab_cls,
        low_priority,
    )

    mr_fab_jar = BUILD_ROOT / "000_aaa_t26_loading_mr_fabric.jar"
    with zipfile.ZipFile(mr_fab_jar, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr(
            "META-INF/MANIFEST.MF",
            "Manifest-Version: 1.0\r\nMulti-Release: true\r\n\r\n",
        )
        zf.writestr(
            "fabric.mod.json",
            json.dumps(
                {
                    "schemaVersion": 1,
                    "id": "aaa_t26_loading_mr_fabric",
                    "version": "0.1.0",
                    "name": "T26 Loading MR Fabric Probe",
                    "environment": "*",
                    "mixins": ["aaa_t26_loading_mr_fabric.mixins.json"],
                },
                indent=2,
            ),
        )
        zf.writestr(
            "aaa_t26_loading_mr_fabric.mixins.json",
            json.dumps(
                {
                    "required": True,
                    "minVersion": "0.8",
                    "package": "com.t26loading.mrfabric.mixin",
                    "compatibilityLevel": "JAVA_17",
                    "plugin": "com.t26loading.mrfabric.MrEarlyFabricLoadingPlugin",
                    "mixins": [],
                },
                indent=2,
            ),
        )
        zf.write(
            l8_fab_cls / "com/t26loading/mrfabric/MrEarlyFabricLoadingPlugin.class",
            "com/t26loading/mrfabric/MrEarlyFabricLoadingPlugin.class",
        )
        # Package colliding net.minecraftforge.* class ONLY under META-INF/versions/17/ (zero root entry)
        zf.write(
            l8_fab_cls / "net/minecraftforge/fml/config/IConfigSpec.class",
            "META-INF/versions/17/net/minecraftforge/fml/config/IConfigSpec.class",
        )

    forge_cp = _collect_forge_compile_jars()
    l8_fg_cls = BUILD_ROOT / "l8-forge-classes"
    _compile_java(
        {
            "com/t26loading/l8forge/T26LoadingL8ForgeMod.java": """
package com.t26loading.l8forge;

import com.electronwill.nightconfig.core.CommentedConfig;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.IConfigSpec;

@Mod("t26_loading_l8_forge")
public final class T26LoadingL8ForgeMod {
    public T26LoadingL8ForgeMod() {
        try {
            IConfigSpec.class.getMethod("isCorrect", CommentedConfig.class);
            IConfigSpec.class.getMethod("t26LoadingMrFabricFacet");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("IConfigSpec missing Multi-Release D28 merged methods in KnotClassLoader", e);
        }
    }
}
""",
        },
        forge_cp,
        l8_fg_cls,
        low_priority,
    )
    l8_fg_jar = BUILD_ROOT / "t26_loading_l8_forge.jar"
    with zipfile.ZipFile(l8_fg_jar, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr(
            "META-INF/mods.toml",
            'modLoader="javafml"\nloaderVersion="[47,)"\nlicense="LGPL-2.1-only"\n'
            '[[mods]]\nmodId="t26_loading_l8_forge"\nversion="1.0.0"\ndisplayName="T26 Loading L8 Forge"\n',
        )
        for cls_file in sorted(l8_fg_cls.rglob("*.class")):
            zf.write(cls_file, cls_file.relative_to(l8_fg_cls).as_posix())

    return mr_fab_jar, l8_fg_jar


def _read_json(p: Path) -> dict | None:
    return json.loads(p.read_text(encoding="utf-8")) if p.is_file() else None


def main() -> None:
    parser = argparse.ArgumentParser(description="Task 26 Loading runtime KnotServer verifier.")
    parser.add_argument("--max-threads", type=int, default=default_max_threads())
    parser.add_argument("--low-priority", action=argparse.BooleanOptionalAction, default=default_low_priority())
    args = parser.parse_args()

    OUT_ANALYSIS.mkdir(parents=True, exist_ok=True)
    driver_jar = build_driver_jar()

    # 1. L1: Early Fabric IMixinConfigPlugin class loading order vs D28 merge
    l1_fab_jar, l1_fg_jar = build_l1_jars(args.low_priority)
    l1_out = OUT_ANALYSIS / "t26_loading_l1.json"
    l1_wr = OUT_ANALYSIS / "t26_loading_l1_worldrun.json"
    for p in (l1_out, l1_wr):
        if p.exists():
            p.unlink()
    rc1, to1, ms1, lines1, log1 = _run_knot_server(
        tag="t26_loading_l1_early_fabric_plugin",
        run_dir=CACHE / "t26-loading-l1",
        mod_jars=[driver_jar, l1_fab_jar, l1_fg_jar],
        extra_jvm_args=[
            "-Dartynis.worldrun.ticks=2",
            f"-Dartynis.worldrun.out={l1_wr}",
            f"-Dartynis.t26.l1.out={l1_out}",
        ],
        max_threads=args.max_threads,
    )
    rec1 = _read_json(l1_out)
    wr1 = _read_json(l1_wr)
    ok1 = (not to1) and rc1 == 0 and bool(rec1 and rec1.get("passed")) and bool(wr1 and wr1.get("passed") and wr1.get("server_target_reached"))

    # 2. L4: External LANGPROVIDER jar remapping & CodeSource registration order
    l4_lang_jar, l4_mod_jar = build_l4_jars(args.low_priority)
    l4_out = OUT_ANALYSIS / "t26_loading_l4.json"
    l4_wr = OUT_ANALYSIS / "t26_loading_l4_worldrun.json"
    for p in (l4_out, l4_wr):
        if p.exists():
            p.unlink()
    rc4, to4, ms4, lines4, log4 = _run_knot_server(
        tag="t26_loading_l4_langprovider_remap",
        run_dir=CACHE / "t26-loading-l4",
        mod_jars=[driver_jar, l4_lang_jar, l4_mod_jar],
        extra_jvm_args=[
            "-Dartynis.worldrun.ticks=2",
            f"-Dartynis.worldrun.out={l4_wr}",
            f"-Dartynis.t26.l4.out={l4_out}",
        ],
        max_threads=args.max_threads,
    )
    rec4 = _read_json(l4_out)
    wr4 = _read_json(l4_wr)
    ok4 = (not to4) and rc4 == 0 and bool(rec4 and rec4.get("passed")) and bool(wr4 and wr4.get("passed") and wr4.get("server_target_reached"))

    # 3. L5: Multi-Release Forge mod jar scanning & Java 17 class loading order
    l5_mr_jar = build_l5_jar(args.low_priority)
    l5_out = OUT_ANALYSIS / "t26_loading_l5.json"
    l5_wr = OUT_ANALYSIS / "t26_loading_l5_worldrun.json"
    for p in (l5_out, l5_wr):
        if p.exists():
            p.unlink()
    rc5, to5, ms5, lines5, log5 = _run_knot_server(
        tag="t26_loading_l5_multirelease_jar",
        run_dir=CACHE / "t26-loading-l5",
        mod_jars=[driver_jar, l5_mr_jar],
        extra_jvm_args=[
            "-Dartynis.worldrun.ticks=2",
            f"-Dartynis.worldrun.out={l5_wr}",
            f"-Dartynis.t26.l5.out={l5_out}",
        ],
        max_threads=args.max_threads,
    )
    rec5 = _read_json(l5_out)
    wr5 = _read_json(l5_wr)
    ok5 = (not to5) and rc5 == 0 and bool(rec5 and rec5.get("passed")) and bool(wr5 and wr5.get("passed") and wr5.get("server_target_reached"))

    # 4. L6: Companion LIBRARY/GAMELIBRARY & parent LANGPROVIDER class loading order before ServiceLoader reload
    l6_child_jar, l6_parent_jar, l6_mod_jar = build_l6_jars(args.low_priority)
    l6_out = OUT_ANALYSIS / "t26_loading_l6.json"
    l6_wr = OUT_ANALYSIS / "t26_loading_l6_worldrun.json"
    for p in (l6_out, l6_wr):
        if p.exists():
            p.unlink()
    rc6, to6, ms6, lines6, log6 = _run_knot_server(
        tag="t26_loading_l6_langprovider_library_order",
        run_dir=CACHE / "t26-loading-l6",
        mod_jars=[driver_jar, l6_child_jar, l6_parent_jar, l6_mod_jar],
        extra_jvm_args=[
            "-Dartynis.worldrun.ticks=2",
            f"-Dartynis.worldrun.out={l6_wr}",
            f"-Dartynis.t26.l6.out={l6_out}",
        ],
        max_threads=args.max_threads,
    )
    rec6 = _read_json(l6_out)
    wr6 = _read_json(l6_wr)
    ok6 = (not to6) and rc6 == 0 and bool(rec6 and rec6.get("passed")) and bool(wr6 and wr6.get("passed") and wr6.get("server_target_reached"))

    # 5. L8: Multi-Release Fabric mod META-INF/versions/17/net/minecraftforge/* D28 merge & fronting order
    l8_fab_jar, l8_fg_jar = build_l8_jars(args.low_priority)
    l8_out = OUT_ANALYSIS / "t26_loading_l8.json"
    l8_wr = OUT_ANALYSIS / "t26_loading_l8_worldrun.json"
    for p in (l8_out, l8_wr):
        if p.exists():
            p.unlink()
    rc8, to8, ms8, lines8, log8 = _run_knot_server(
        tag="t26_loading_l8_multirelease_d28_collision",
        run_dir=CACHE / "t26-loading-l8",
        mod_jars=[driver_jar, l8_fab_jar, l8_fg_jar],
        extra_jvm_args=[
            "-Dartynis.worldrun.ticks=2",
            f"-Dartynis.worldrun.out={l8_wr}",
            f"-Dartynis.t26.l8.out={l8_out}",
        ],
        max_threads=args.max_threads,
    )
    rec8 = _read_json(l8_out)
    wr8 = _read_json(l8_wr)
    ok8 = (not to8) and rc8 == 0 and bool(rec8 and rec8.get("passed")) and bool(wr8 and wr8.get("passed") and wr8.get("server_target_reached"))

    summary = {
        "passed": ok1 and ok4 and ok5 and ok6 and ok8,
        "cases": {
            "t26_loading_l1_early_fabric_plugin": {
                "passed": ok1,
                "exit": rc1,
                "timeout": to1,
                "elapsed_ms": ms1,
                "probe": rec1,
                "worldrun": wr1,
                "log": str(log1),
            },
            "t26_loading_l4_langprovider_remap": {
                "passed": ok4,
                "exit": rc4,
                "timeout": to4,
                "elapsed_ms": ms4,
                "probe": rec4,
                "worldrun": wr4,
                "log": str(log4),
            },
            "t26_loading_l5_multirelease_jar": {
                "passed": ok5,
                "exit": rc5,
                "timeout": to5,
                "elapsed_ms": ms5,
                "probe": rec5,
                "worldrun": wr5,
                "log": str(log5),
            },
            "t26_loading_l6_langprovider_library_order": {
                "passed": ok6,
                "exit": rc6,
                "timeout": to6,
                "elapsed_ms": ms6,
                "probe": rec6,
                "worldrun": wr6,
                "log": str(log6),
            },
            "t26_loading_l8_multirelease_d28_collision": {
                "passed": ok8,
                "exit": rc8,
                "timeout": to8,
                "elapsed_ms": ms8,
                "probe": rec8,
                "worldrun": wr8,
                "log": str(log8),
            },
        },
    }
    report_path = OUT_ANALYSIS / "task26_loading.json"
    report_path.write_text(json.dumps(summary, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(json.dumps(summary, indent=2, ensure_ascii=False), flush=True)

    for cname, lines, ok in (
        ("l1", lines1, ok1),
        ("l4", lines4, ok4),
        ("l5", lines5, ok5),
        ("l6", lines6, ok6),
        ("l8", lines8, ok8),
    ):
        if not ok:
            print(f"[FAIL] {cname} log tail:", flush=True)
            for ln in lines[-35:]:
                print(f"  [{cname}] {ln}", flush=True)

    if not summary["passed"]:
        sys.exit(1)


if __name__ == "__main__":
    main()
