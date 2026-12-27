"""Read-only inspector for Forge 47.4.32 coremods, FML launch plugins, bootstrap classes,
relevant vanilla patches, Fabric API registry/lifecycle hooks, and active conflicts.

Runs in GitHub Actions against the cached Forge/Fabric jars and writes structured text dumps
to .cache/probe/ for design and verification of Task 05.
"""

from __future__ import annotations

import json
import subprocess
import zipfile
from pathlib import Path

from env_utils import find_jdk17, exe_name

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT = CACHE / "probe"
FORGE_LIBS = CACHE / "forge-client" / "libraries"
USERDEV_JAR = CACHE / "downloads" / "forge-1.20.1-47.4.32-userdev.jar"
UNIVERSAL_JAR = CACHE / "downloads" / "forge-1.20.1-47.4.32-universal.jar"
FABRIC_API_JAR = CACHE / "downloads" / "fabric-api-0.92.13+1.20.1.jar"
CONFLICTS_JSON = ROOT / "patches" / "conflicts.json"


def javap_exe() -> str:
    return str(find_jdk17() / "bin" / exe_name("javap"))


def run_javap(jar_paths: list[Path], classes: list[str], out_file: Path, flags: list[str] | None = None) -> None:
    if flags is None:
        flags = ["-p", "-c"]
    cp = ":".join(str(p) for p in jar_paths if p.exists())
    cmd = [javap_exe(), *flags, "-cp", cp, *classes]
    proc = subprocess.run(cmd, capture_output=True, text=True)
    text = proc.stdout
    if proc.stderr:
        text += "\n--- STDERR ---\n" + proc.stderr
    out_file.write_text(text, encoding="utf-8")


def dump_coremods_and_services() -> None:
    lines: list[str] = []
    jars = [UNIVERSAL_JAR, USERDEV_JAR]
    for sub in ("net/minecraftforge", "cpw/mods"):
        base = FORGE_LIBS / sub
        if base.exists():
            jars.extend(sorted(base.rglob("*.jar")))

    seen: set[Path] = set()
    unique_jars: list[Path] = []
    for j in jars:
        rj = j.resolve()
        if rj.exists() and rj not in seen:
            seen.add(rj)
            unique_jars.append(rj)

    coremod_files: dict[str, str] = {}
    for jar in unique_jars:
        rel = jar.relative_to(CACHE) if CACHE in jar.parents else jar.name
        with zipfile.ZipFile(jar, "r") as zf:
            names = zf.namelist()
            svc = [n for n in names if n.startswith("META-INF/services/") and not n.endswith("/")]
            cm = [n for n in names if "coremod" in n.lower() and not n.endswith("/")]
            at = [n for n in names if "accesstransformer" in n.lower() and not n.endswith("/")]
            toml = [n for n in names if n.endswith("mods.toml") or n.endswith("MANIFEST.MF")]
            if svc or cm or at:
                lines.append(f"=== JAR: {rel} ===")
                for s in sorted(svc):
                    content = zf.read(s).decode("utf-8", errors="replace").strip()
                    lines.append(f"  [SERVICE] {s}:")
                    for cl in content.splitlines():
                        lines.append(f"    {cl}")
                for c in sorted(cm):
                    lines.append(f"  [COREMOD_ENTRY] {c}")
                    if c.endswith(".json") or c.endswith(".js"):
                        coremod_files[f"{jar.name}::{c}"] = zf.read(c).decode("utf-8", errors="replace")
                for a in sorted(at):
                    lines.append(f"  [AT_ENTRY] {a}")
            if "META-INF/mods.toml" in names and jar == UNIVERSAL_JAR:
                coremod_files[f"{jar.name}::META-INF/mods.toml"] = zf.read("META-INF/mods.toml").decode("utf-8", errors="replace")

    (OUT / "services_and_coremods_index.txt").write_text("\n".join(lines), encoding="utf-8")

    cm_dump: list[str] = []
    for k, v in sorted(coremod_files.items()):
        cm_dump.append(f"==================== {k} ====================")
        cm_dump.append(v)
        cm_dump.append("")
    (OUT / "coremods_contents.txt").write_text("\n".join(cm_dump), encoding="utf-8")


def dump_fml_class_lists() -> None:
    targets = [
        "cpw/mods/modlauncher",
        "cpw/mods/securejarhandler",
        "net/minecraftforge/fmlcore",
        "net/minecraftforge/fmlloader",
        "net/minecraftforge/fmlearlydisplay",
        "net/minecraftforge/javafmllanguage",
        "net/minecraftforge/lowcodelanguage",
        "net/minecraftforge/mclanguage",
        "net/minecraftforge/forgespi",
        "net/minecraftforge/eventbus",
        "net/minecraftforge/coremods",
        "net/minecraftforge/accesstransformers",
    ]
    lines: list[str] = []
    for t in targets:
        base = FORGE_LIBS / t
        if not base.exists():
            continue
        for jar in sorted(base.rglob("*.jar")):
            with zipfile.ZipFile(jar, "r") as zf:
                cls = sorted(n[:-6] for n in zf.namelist() if n.endswith(".class"))
            lines.append(f"=== {jar.relative_to(FORGE_LIBS)} ({len(cls)} classes) ===")
            for c in cls:
                lines.append(f"  {c}")
            lines.append("")
    (OUT / "fml_class_lists.txt").write_text("\n".join(lines), encoding="utf-8")


def dump_launch_plugins_bytecode() -> None:
    jars = sorted(FORGE_LIBS.rglob("*.jar")) + [UNIVERSAL_JAR]
    plugin_classes = [
        "net.minecraftforge.fml.common.asm.RuntimeEnumExtender",
        "net.minecraftforge.fml.common.asm.CapabilityTokenSubclass",
        "net.minecraftforge.fml.common.asm.ObjectHolderDefinalize",
        "net.minecraftforge.fml.loading.RuntimeDistCleaner",
        "net.minecraftforge.coremod.CoreModEngine",
        "net.minecraftforge.coremod.CoreMod",
        "net.minecraftforge.coremod.api.ASMAPI",
        "net.minecraftforge.coremod.transformer.CoreModClassTransformer",
        "net.minecraftforge.coremod.transformer.CoreModMethodTransformer",
        "net.minecraftforge.coremod.transformer.CoreModFieldTransformer",
    ]
    run_javap(jars, plugin_classes, OUT / "launch_plugins_javap.txt", ["-p", "-c"])


def dump_bootstrap_patches() -> None:
    wanted = [
        "patches/net/minecraft/server/Main.java.patch",
        "patches/net/minecraft/client/Minecraft.java.patch",
        "patches/net/minecraft/client/main/Main.java.patch",
        "patches/net/minecraft/server/Bootstrap.java.patch",
        "patches/net/minecraft/SharedConstants.java.patch",
        "patches/net/minecraft/core/registries/BuiltInRegistries.java.patch",
        "patches/net/minecraft/core/MappedRegistry.java.patch",
        "patches/net/minecraft/core/Registry.java.patch",
        "patches/net/minecraft/core/Holder.java.patch",
        "patches/net/minecraft/server/MinecraftServer.java.patch",
        "patches/net/minecraft/server/dedicated/DedicatedServer.java.patch",
        "patches/net/minecraft/client/server/IntegratedServer.java.patch",
        "patches/net/minecraft/server/WorldLoader.java.patch",
        "patches/net/minecraft/server/packs/repository/PackRepository.java.patch",
        "patches/net/minecraft/server/packs/repository/ServerPacksSource.java.patch",
        "patches/net/minecraft/server/packs/resources/ReloadableResourceManager.java.patch",
        "patches/net/minecraft/world/level/storage/LevelStorageSource.java.patch",
        "patches/net/minecraft/resources/RegistryDataLoader.java.patch",
        "patches/net/minecraft/client/gui/screens/TitleScreen.java.patch",
        "patches/net/minecraft/server/network/ServerLoginPacketListenerImpl.java.patch",
        "patches/net/minecraft/client/multiplayer/ClientHandshakePacketListenerImpl.java.patch",
    ]
    lines: list[str] = []
    with zipfile.ZipFile(USERDEV_JAR, "r") as zf:
        all_names = set(zf.namelist())
        for w in wanted:
            lines.append(f"==================== {w} ====================")
            if w in all_names:
                lines.append(zf.read(w).decode("utf-8", errors="replace"))
            else:
                lines.append("<NOT PRESENT>")
            lines.append("")
    (OUT / "bootstrap_patches.txt").write_text("\n".join(lines), encoding="utf-8")


def dump_fml_bootstrap_javap() -> None:
    jars = sorted(FORGE_LIBS.rglob("*.jar")) + [UNIVERSAL_JAR]
    fml_classes = [
        "net.minecraftforge.fml.loading.FMLLoader",
        "net.minecraftforge.fml.loading.FMLEnvironment",
        "net.minecraftforge.fml.loading.FMLPaths",
        "net.minecraftforge.fml.loading.FMLConfig",
        "net.minecraftforge.fml.loading.LoadingModList",
        "net.minecraftforge.fml.ModLoader",
        "net.minecraftforge.fml.ModList",
        "net.minecraftforge.fml.ModContainer",
        "net.minecraftforge.fml.ModLoadingContext",
        "net.minecraftforge.fml.ModLoadingStage",
        "net.minecraftforge.fml.ModWorkManager",
        "net.minecraftforge.fml.core.ModStateProvider",
        "net.minecraftforge.fml.core.ParallelTransition",
        "net.minecraftforge.fml.Bindings",
        "net.minecraftforge.fml.DistExecutor",
        "net.minecraftforge.fml.javafmlmod.FMLJavaModLanguageProvider",
        "net.minecraftforge.fml.javafmlmod.FMLModContainer",
        "net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext",
        "net.minecraftforge.fml.mclanguageprovider.MinecraftModLanguageProvider",
        "net.minecraftforge.fml.mclanguageprovider.MinecraftModContainer",
        "net.minecraftforge.fml.config.ConfigTracker",
        "net.minecraftforge.fml.util.ObfuscationReflectionHelper",
    ]
    run_javap(jars, fml_classes, OUT / "fml_core_javap.txt", ["-p", "-c"])

    forge_classes = [
        "net.minecraftforge.server.loading.ServerModLoader",
        "net.minecraftforge.client.loading.ClientModLoader",
        "net.minecraftforge.common.ForgeMod",
        "net.minecraftforge.common.MinecraftForge",
        "net.minecraftforge.registries.GameData",
        "net.minecraftforge.registries.ForgeRegistries",
        "net.minecraftforge.registries.RegistryManager",
        "net.minecraftforge.server.ServerLifecycleHooks",
        "net.minecraftforge.internal.ForgeBindings",
        "net.minecraftforge.common.ForgeStatesProvider",
    ]
    run_javap(jars, forge_classes, OUT / "forge_bootstrap_javap.txt", ["-p", "-c"])

    eventbus_classes = [
        "net.minecraftforge.eventbus.service.ModLauncherService",
        "net.minecraftforge.eventbus.EventBusEngine",
        "net.minecraftforge.eventbus.EventSubclassTransformer",
        "net.minecraftforge.eventbus.EventAccessTransformer",
        "net.minecraftforge.eventbus.BusBuilderImpl",
        "net.minecraftforge.eventbus.ModLauncherFactory",
        "net.minecraftforge.eventbus.ClassLoaderFactory",
        "net.minecraftforge.eventbus.EventBus",
        "net.minecraftforge.eventbus.ASMEventHandler",
        "net.minecraftforge.eventbus.api.EventListenerHelper",
        "net.minecraftforge.fml.loading.ImmediateWindowHandler",
        "net.minecraftforge.fml.ModStateManager",
        "net.minecraftforge.fml.loading.LanguageLoadingProvider",
    ]
    run_javap(jars, eventbus_classes, OUT / "eventbus_and_fml_extra_javap.txt", ["-p", "-c"])


def dump_fabric_api_hooks() -> None:
    lines: list[str] = []
    sub_jars_dir = OUT / "_tmp_fapi"
    sub_jars_dir.mkdir(parents=True, exist_ok=True)
    extracted_jars: list[Path] = []
    wanted_modules = (
        "fabric-registry-sync-v0",
        "fabric-lifecycle-events-v1",
        "fabric-resource-loader-v0",
        "fabric-networking-api-v1",
        "fabric-events-interaction-v0",
    )
    with zipfile.ZipFile(FABRIC_API_JAR, "r") as zf:
        for name in sorted(zf.namelist()):
            if name.startswith("META-INF/jars/") and name.endswith(".jar"):
                base = Path(name).name
                if any(base.startswith(m) for m in wanted_modules):
                    dst = sub_jars_dir / base
                    dst.write_bytes(zf.read(name))
                    extracted_jars.append(dst)
                    lines.append(f"=== {base} ===")
                    with zipfile.ZipFile(dst, "r") as sz:
                        for sn in sorted(sz.namelist()):
                            if sn.endswith(".class") or sn.endswith(".mixins.json") or sn == "fabric.mod.json":
                                lines.append(f"  {sn}")
                            if sn.endswith(".mixins.json") or sn == "fabric.mod.json":
                                lines.append("    ---")
                                for l in sz.read(sn).decode("utf-8", errors="replace").splitlines():
                                    lines.append(f"    {l}")
                                lines.append("    ---")
    (OUT / "fabric_api_hooks_index.txt").write_text("\n".join(lines), encoding="utf-8")

    # Dump bytecode of registry-sync and lifecycle mixins
    reg_classes: list[str] = []
    for ej in extracted_jars:
        if "registry-sync" in ej.name or "lifecycle-events" in ej.name:
            with zipfile.ZipFile(ej, "r") as sz:
                for sn in sorted(sz.namelist()):
                    if sn.endswith(".class") and "$" not in sn:
                        reg_classes.append(sn[:-6].replace("/", "."))
    if reg_classes:
        run_javap(extracted_jars, reg_classes, OUT / "fabric_api_registry_lifecycle_javap.txt", ["-p", "-c"])

    # Clean up extracted jars so artifact has zero jars
    for ej in extracted_jars:
        ej.unlink()
    sub_jars_dir.rmdir()


def dump_active_conflicts_summary() -> None:
    data = json.loads(CONFLICTS_JSON.read_text(encoding="utf-8"))
    lines: list[str] = []
    active = [c for c in data["conflicts"] if c.get("active")]
    lines.append(f"Active conflicts: {len(active)} (total={len(data['conflicts'])})")
    for i, c in enumerate(active, start=1):
        mods = ",".join(c.get("mods", []))
        lines.append(
            f"{i:3d}. {c['moj_class']}#{c['srg_method']}{c['desc_moj']}  "
            f"[{c['inter_class']}#{c['inter_method']}]  mods=[{mods}]  reason={c.get('reason_summary', '')[:120]}"
        )
    (OUT / "active_conflicts_summary.txt").write_text("\n".join(lines), encoding="utf-8")


def main() -> None:
    OUT.mkdir(parents=True, exist_ok=True)
    dump_coremods_and_services()
    dump_fml_class_lists()
    dump_launch_plugins_bytecode()
    dump_bootstrap_patches()
    dump_fml_bootstrap_javap()
    dump_fabric_api_hooks()
    dump_active_conflicts_summary()
    print(f"[probe] Wrote all dumps to {OUT}")
    for p in sorted(OUT.iterdir()):
        print(f"  {p.name:42s} {p.stat().st_size:10d} bytes")


if __name__ == "__main__":
    main()
