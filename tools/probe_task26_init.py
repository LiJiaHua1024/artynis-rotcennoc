"""Task 26 (init direction) bytecode & startup-timing forensic probe.

Inspects real Forge 47.4.32, Sponge Mixin, Fabric Loader 0.20.1, and Fabric API 0.92.13+1.20.1
jars in .cache/ to audit all kernel initialization-timing surfaces (H1..H10).
"""

from __future__ import annotations

import json
import subprocess
import zipfile
from pathlib import Path

from env_utils import exe_name, find_jdk17

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT = CACHE / "probe-t26-init"
FORGE_LIBS = CACHE / "forge-client" / "libraries"
UNIVERSAL_JAR = CACHE / "downloads" / "forge-1.20.1-47.4.32-universal.jar"
USERDEV_JAR = CACHE / "downloads" / "forge-1.20.1-47.4.32-userdev.jar"
FABRIC_API_JAR = CACHE / "downloads" / "fabric-api-0.92.13+1.20.1.jar"


def javap_exe() -> str:
    return str(find_jdk17() / "bin" / exe_name("javap"))


def run_javap(jars: list[Path], classes: list[str], out_name: str, flags: list[str] | None = None) -> None:
    if flags is None:
        flags = ["-p", "-c"]
    cp = ":".join(str(p) for p in jars if p.is_file())
    proc = subprocess.run([javap_exe(), *flags, "-cp", cp, *classes], capture_output=True, text=True)
    txt = proc.stdout
    if proc.stderr:
        txt += "\n--- STDERR ---\n" + proc.stderr
    (OUT / out_name).write_text(txt, encoding="utf-8")


def collect_all_jars() -> list[Path]:
    jars: list[Path] = []
    for base in (FORGE_LIBS, CACHE / "fabric-client", CACHE / "fabric-server", CACHE / "downloads", CACHE / "mc-client-libs"):
        if base.exists():
            jars.extend(sorted(base.rglob("*.jar")))
    seen: set[Path] = set()
    uniq: list[Path] = []
    for j in jars:
        rj = j.resolve()
        if rj.is_file() and rj not in seen:
            seen.add(rj)
            uniq.append(rj)
    return uniq


def inspect_fabric_api_mixins(all_jars: list[Path]) -> None:
    lines: list[str] = []
    extracted_dir = OUT / "fapi-extracted"
    extracted_dir.mkdir(parents=True, exist_ok=True)
    extracted_jars: list[Path] = []
    with zipfile.ZipFile(FABRIC_API_JAR, "r") as zf:
        for name in sorted(zf.namelist()):
            if name.startswith("META-INF/jars/") and name.endswith(".jar"):
                if any(k in name for k in ("registry-sync", "lifecycle-events", "object-builder", "resource-loader", "data-attachment")):
                    dst = extracted_dir / Path(name).name
                    dst.write_bytes(zf.read(name))
                    extracted_jars.append(dst)
    mixin_classes: list[str] = []
    for ej in extracted_jars:
        lines.append(f"=== {ej.name} ===")
        with zipfile.ZipFile(ej, "r") as zf:
            for n in sorted(zf.namelist()):
                if n.endswith("mixins.json"):
                    raw = zf.read(n).decode("utf-8", errors="replace")
                    lines.append(f"--- {n} ---\n{raw}")
                    try:
                        obj = json.loads(raw)
                        pkg = obj.get("package", "")
                        for sec in ("mixins", "client", "server"):
                            for m in obj.get(sec, []) or []:
                                full = f"{pkg}.{m}" if pkg else m
                                if any(k in m for k in ("Bootstrap", "Main", "Minecraft", "Registry", "Registries", "Freeze", "SaveLoading", "WorldLoader")):
                                    mixin_classes.append(full)
                    except Exception as exc:
                        lines.append(f"JSON err: {exc}")
    (OUT / "fabric_api_init_mixins.txt").write_text("\n".join(lines), encoding="utf-8")
    if mixin_classes:
        run_javap(extracted_jars + all_jars, sorted(set(mixin_classes)), "fabric_api_init_mixins_javap.txt", ["-p", "-c", "-v"])


def inspect_manifests() -> None:
    lines: list[str] = []
    for j in sorted(FORGE_LIBS.rglob("*.jar")) + [UNIVERSAL_JAR]:
        if not j.is_file():
            continue
        if any(k in j.name for k in ("fml", "language", "eventbus", "forge-", "forgespi")):
            lines.append(f"=== {j.name} ===")
            with zipfile.ZipFile(j, "r") as zf:
                if "META-INF/MANIFEST.MF" in zf.namelist():
                    lines.append(zf.read("META-INF/MANIFEST.MF").decode("utf-8", errors="replace"))
    (OUT / "forge_manifests.txt").write_text("\n".join(lines), encoding="utf-8")


def inspect_bootstrap_patches() -> None:
    wanted = [
        "patches/net/minecraft/server/Main.java.patch",
        "patches/net/minecraft/client/Minecraft.java.patch",
        "patches/net/minecraft/client/main/Main.java.patch",
        "patches/net/minecraft/server/Bootstrap.java.patch",
        "patches/net/minecraft/core/registries/BuiltInRegistries.java.patch",
        "patches/net/minecraft/client/Options.java.patch",
    ]
    lines: list[str] = []
    if USERDEV_JAR.is_file():
        with zipfile.ZipFile(USERDEV_JAR, "r") as zf:
            names = set(zf.namelist())
            for w in wanted:
                lines.append(f"==================== {w} ====================")
                if w in names:
                    lines.append(zf.read(w).decode("utf-8", errors="replace"))
                else:
                    lines.append("<MISSING>")
    (OUT / "forge_init_patches.txt").write_text("\n".join(lines), encoding="utf-8")


def scan_early_modlist_and_config_refs() -> None:
    forge_client = FORGE_LIBS / "net/minecraftforge/forge/1.20.1-47.4.32/forge-1.20.1-47.4.32-client.jar"
    lines: list[str] = []
    if forge_client.is_file():
        with zipfile.ZipFile(forge_client, "r") as zf:
            for n in sorted(zf.namelist()):
                if not n.endswith(".class"):
                    continue
                if not (n.startswith("net/minecraft/") or n.startswith("com/mojang/")):
                    continue
                raw = zf.read(n)
                hits = []
                if b"net/minecraftforge/fml/ModList" in raw:
                    hits.append("ModList")
                if b"net/minecraftforge/common/ForgeConfig" in raw:
                    hits.append("ForgeConfig")
                if b"net/minecraftforge/fml/ModLoadingContext" in raw:
                    hits.append("ModLoadingContext")
                if hits:
                    lines.append(f"{n[:-6]} -> {hits}")
    (OUT / "vanilla_patched_early_refs.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")


def main() -> None:
    OUT.mkdir(parents=True, exist_ok=True)
    all_jars = collect_all_jars()

    run_javap(
        all_jars,
        [
            "net.minecraftforge.common.ForgeMod",
            "net.minecraftforge.common.crafting.CraftingHelper",
            "net.minecraftforge.registries.GameData",
            "net.minecraftforge.registries.DeferredRegister",
            "net.minecraftforge.registries.ForgeDeferredRegistriesSetup",
            "net.minecraftforge.registries.RegistryManager",
            "net.minecraftforge.registries.NamespacedWrapper",
            "net.minecraftforge.registries.DataPackRegistriesHooks",
        ],
        "h1_h2_forgemod_gamedata_javap.txt",
    )

    run_javap(
        all_jars,
        [
            "org.spongepowered.asm.mixin.transformer.MixinConfig",
            "org.spongepowered.asm.mixin.transformer.MixinInfo",
            "org.spongepowered.asm.mixin.transformer.MixinProcessor",
            "net.fabricmc.loader.impl.launch.knot.Knot",
            "net.fabricmc.loader.impl.launch.FabricLauncherBase",
            "net.fabricmc.loader.impl.FabricLoaderImpl",
        ],
        "h4_mixin_knot_javap.txt",
    )

    run_javap(
        all_jars,
        [
            "net.minecraftforge.fml.loading.LanguageLoadingProvider",
            "net.minecraftforge.fml.loading.VersionSupportMatrix",
            "net.minecraftforge.fml.loading.moddiscovery.BackgroundScanHandler",
            "net.minecraftforge.fml.loading.moddiscovery.ModFile",
            "net.minecraftforge.fml.loading.LoadingModList",
            "net.minecraftforge.fml.ModLoader",
            "net.minecraftforge.fml.ModList",
            "net.minecraftforge.server.loading.ServerModLoader",
            "net.minecraftforge.client.loading.ClientModLoader",
            "net.minecraftforge.eventbus.EventSubclassTransformer",
        ],
        "h4_h9_fml_loaders_javap.txt",
    )

    inspect_fabric_api_mixins(all_jars)
    inspect_manifests()
    inspect_bootstrap_patches()
    scan_early_modlist_and_config_refs()
    print("[OK] Wrote Task 26 init probe outputs to", OUT)


if __name__ == "__main__":
    main()
