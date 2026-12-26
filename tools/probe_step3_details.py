"""Read-only inspector for Step 3 FML/Forge/Fabric registry & entrypoint internals."""

from __future__ import annotations

import subprocess
from pathlib import Path

from env_utils import exe_name, find_jdk17

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / ".cache"
OUT = CACHE / "probe"
FORGE_LIBS = CACHE / "forge-client" / "libraries"
FABRIC_LIBS = CACHE / "fabric-client" / "libraries"
UNIVERSAL_JAR = CACHE / "downloads" / "forge-1.20.1-47.4.32-universal.jar"
VANILLA_CLIENT_INTER = CACHE / "fabric-client" / ".fabric" / "remappedJars"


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
    all_forge_jars = sorted(FORGE_LIBS.rglob("*.jar")) + [UNIVERSAL_JAR]
    all_fabric_jars = sorted(FABRIC_LIBS.rglob("*.jar"))

    # 1. Registry wrapper + Forge bootstrap loaders (NamespacedWrapper / ServerModLoader / ClientModLoader)
    run_javap(
        all_forge_jars,
        [
            "net.minecraftforge.registries.NamespacedWrapper",
            "net.minecraftforge.registries.NamespacedDefaultedWrapper",
            "net.minecraftforge.server.loading.ServerModLoader",
            "net.minecraftforge.client.loading.ClientModLoader",
            "net.minecraftforge.fml.loading.LoadingModList",
            "net.minecraftforge.fml.loading.JarVersionLookupHandler",
            "net.minecraftforge.fml.loading.FMLPaths",
            "net.minecraftforge.fml.loading.FMLConfig",
            "net.minecraftforge.fml.loading.moddiscovery.ModFileParser",
            "net.minecraftforge.fml.loading.moddiscovery.ModFileFactory",
            "net.minecraftforge.fml.loading.moddiscovery.NightConfigWrapper",
            "net.minecraftforge.fml.loading.moddiscovery.ModValidator",
        ],
        OUT / "step3_registry_and_loaders_javap.txt",
    )

    # 2. Fabric Loader EntrypointPatch (shows exact Hooks.startClient / Hooks.startServer injection spots)
    run_javap(
        all_fabric_jars,
        [
            "net.fabricmc.loader.impl.game.minecraft.patch.EntrypointPatch",
            "net.fabricmc.loader.impl.game.minecraft.Hooks",
        ],
        OUT / "step3_fabric_entrypoint_javap.txt",
    )

    # 3. Vanilla Main & Minecraft (from Forge SRG client/server jars so names are readable)
    srg_client = FORGE_LIBS / "net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-srg.jar"
    srg_server = FORGE_LIBS.parent.parent / "forge-server/libraries/net/minecraft/server/1.20.1-20230612.114412/server-1.20.1-20230612.114412-srg.jar"
    run_javap(
        [srg_server, srg_client] + all_forge_jars,
        [
            "net.minecraft.server.Main",
        ],
        OUT / "step3_vanilla_main_javap.txt",
    )
    print(f"[probe_step3] Done writing Step 3 registry & entrypoint dumps to {OUT}")


if __name__ == "__main__":
    main()
