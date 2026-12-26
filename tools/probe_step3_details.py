"""Read-only inspector for Step 2 LootTable conflict details and Step 3 FML/Forge/Fabric bootstrap internals."""

from __future__ import annotations

import subprocess
import zipfile
from pathlib import Path

from env_utils import exe_name, find_jdk17

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT = CACHE / "probe"
FORGE_LIBS = CACHE / "forge-client" / "libraries"
USERDEV_JAR = CACHE / "downloads" / "forge-1.20.1-47.4.32-userdev.jar"
UNIVERSAL_JAR = CACHE / "downloads" / "forge-1.20.1-47.4.32-universal.jar"
FABRIC_API_JAR = CACHE / "downloads" / "fabric-api-0.92.13+1.20.1.jar"


def javap_exe() -> str:
    return str(find_jdk17() / "bin" / exe_name("javap"))


def run_javap(jar_paths: list[Path], classes: list[str], out_file: Path) -> None:
    cp = ":".join(str(p) for p in jar_paths if p.exists())
    cmd = [javap_exe(), "-p", "-c", "-cp", cp, *classes]
    proc = subprocess.run(cmd, capture_output=True, text=True)
    text = proc.stdout
    if proc.stderr:
        text += "\n--- STDERR ---\n" + proc.stderr
    out_file.write_text(text, encoding="utf-8")


def main() -> None:
    OUT.mkdir(parents=True, exist_ok=True)

    # 1. Extra patches for Step 2/3 conflict methods
    wanted_patches = [
        "patches/net/minecraft/world/level/storage/loot/LootTable.java.patch",
        "patches/net/minecraft/world/level/storage/loot/LootDataManager.java.patch",
        "patches/net/minecraft/world/level/storage/loot/LootDataType.java.patch",
        "patches/net/minecraft/world/item/alchemy/PotionBrewing.java.patch",
        "patches/net/minecraft/world/level/block/entity/AbstractFurnaceBlockEntity.java.patch",
        "patches/net/minecraft/client/Options.java.patch",
    ]
    patch_lines: list[str] = []
    with zipfile.ZipFile(USERDEV_JAR, "r") as zf:
        for w in wanted_patches:
            patch_lines.append(f"==================== {w} ====================")
            patch_lines.append(zf.read(w).decode("utf-8", errors="replace") if w in zf.namelist() else "<MISSING>")
            patch_lines.append("")
    (OUT / "step3_extra_patches.txt").write_text("\n".join(patch_lines), encoding="utf-8")

    # 2. Manifests of Forge/FML/Language/EventBus jars
    manifest_lines: list[str] = []
    jar_candidates = [UNIVERSAL_JAR] + [
        p for p in sorted(FORGE_LIBS.rglob("*.jar"))
        if any(k in p.name for k in ("fmlloader", "fmlcore", "javafmllanguage", "mclanguage", "lowcodelanguage", "eventbus", "forgespi"))
    ]
    for jp in jar_candidates:
        manifest_lines.append(f"=== {jp.name} ===")
        with zipfile.ZipFile(jp, "r") as zf:
            if "META-INF/MANIFEST.MF" in zf.namelist():
                manifest_lines.append(zf.read("META-INF/MANIFEST.MF").decode("utf-8", errors="replace").strip())
            if "META-INF/mods.toml" in zf.namelist():
                manifest_lines.append("--- META-INF/mods.toml ---")
                manifest_lines.append(zf.read("META-INF/mods.toml").decode("utf-8", errors="replace").strip())
        manifest_lines.append("")
    (OUT / "step3_manifests.txt").write_text("\n".join(manifest_lines), encoding="utf-8")

    # 3. Bytecode of FML discovery/loading/resource/network classes needed for Step 3 bridge
    all_jars = sorted(FORGE_LIBS.rglob("*.jar")) + [UNIVERSAL_JAR]
    run_javap(
        all_jars,
        [
            "net.minecraftforge.fml.loading.VersionInfo",
            "net.minecraftforge.fml.loading.targets.CommonLaunchHandler",
            "net.minecraftforge.fml.loading.moddiscovery.ModFile",
            "net.minecraftforge.fml.loading.moddiscovery.ModFileInfo",
            "net.minecraftforge.fml.loading.moddiscovery.ModInfo",
            "net.minecraftforge.fml.loading.moddiscovery.Scanner",
            "net.minecraftforge.fml.loading.moddiscovery.BackgroundScanHandler",
            "net.minecraftforge.fml.loading.moddiscovery.MinecraftLocator",
            "net.minecraftforge.fml.loading.moddiscovery.AbstractModProvider",
            "net.minecraftforge.fml.loading.moddiscovery.AbstractJarFileModProvider",
            "net.minecraftforge.fml.loading.ImmediateWindowHandler$DummyProvider",
            "net.minecraftforge.fml.javafmlmod.FMLJavaModLanguageProvider$FMLModTarget",
            "net.minecraftforge.fml.mclanguageprovider.MinecraftModLanguageProvider$MinecraftModTarget",
            "net.minecraftforge.eventbus.ClassLoaderFactory$ASMClassLoader",
            "net.minecraftforge.resource.ResourcePackLoader",
            "net.minecraftforge.internal.BrandingControl",
            "net.minecraftforge.network.DualStackUtils",
        ],
        OUT / "step3_fml_extra_javap.txt",
    )

    # 4. Fabric API fabric-loot-api-v2 LootTableMixin inspection
    tmp_dir = OUT / "_tmp_loot"
    tmp_dir.mkdir(parents=True, exist_ok=True)
    extracted: list[Path] = []
    loot_classes: list[str] = []
    with zipfile.ZipFile(FABRIC_API_JAR, "r") as zf:
        for name in sorted(zf.namelist()):
            if name.startswith("META-INF/jars/fabric-loot-api-v2") and name.endswith(".jar"):
                dst = tmp_dir / Path(name).name
                dst.write_bytes(zf.read(name))
                extracted.append(dst)
                with zipfile.ZipFile(dst, "r") as sz:
                    for sn in sorted(sz.namelist()):
                        if sn.endswith(".class") and "LootTable" in sn:
                            loot_classes.append(sn[:-6].replace("/", "."))
    if loot_classes:
        run_javap(extracted, loot_classes, OUT / "step3_fabric_loot_javap.txt")
    for p in extracted:
        p.unlink()
    tmp_dir.rmdir()
    print(f"[probe_step3] Done writing Step 3 details to {OUT}")


if __name__ == "__main__":
    main()
