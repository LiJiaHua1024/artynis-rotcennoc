package io.github.lijiahua1024.rotcennoc.kernel;

import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Runtime configuration for the Artynis Rotcennoc kernel patch engine.
 */
public final class KernelConfig {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-config");

    private KernelConfig() {}

    public static boolean isEnabled() {
        return Boolean.parseBoolean(System.getProperty("artynis.enabled", "true"));
    }

    public static Path cacheDir() {
        String explicit = System.getProperty("artynis.cache.dir");
        if (explicit != null && !explicit.isBlank()) {
            return Paths.get(explicit).toAbsolutePath().normalize();
        }
        // Player / production runs cache provisioned Forge+MC artifacts inside the game directory.
        Path gameDir = fabricGameDir();
        if (gameDir != null) {
            return gameDir.resolve(".artynis-cache");
        }
        Path cwd = Paths.get("").toAbsolutePath().normalize();
        Path local = cwd.resolve(".cache");
        if (Files.isDirectory(local)) return local;
        // Walk up to find repo .cache when launched from a run subdirectory
        Path cur = cwd;
        for (int i = 0; i < 5 && cur != null; i++) {
            Path cand = cur.resolve(".cache");
            if (Files.isDirectory(cand)) return cand;
            cur = cur.getParent();
        }
        return local;
    }

    private static Path fabricGameDir() {
        try {
            FabricLoader loader = FabricLoader.getInstance();
            if (loader == null) return null;
            return loader.getGameDir().toAbsolutePath().normalize();
        } catch (Throwable t) {
            LOGGER.warn("FabricLoader unavailable while resolving game directory; falling back to working directory: {}", t.toString());
            return null;
        }
    }

    public static Path forgeClientJar() {
        return resolveProp("artynis.forge.client.jar",
                cacheDir().resolve("forge-client/libraries/net/minecraftforge/forge/1.20.1-47.4.32/forge-1.20.1-47.4.32-client.jar"));
    }

    public static Path forgeServerJar() {
        return resolveProp("artynis.forge.server.jar",
                cacheDir().resolve("forge-server/libraries/net/minecraftforge/forge/1.20.1-47.4.32/forge-1.20.1-47.4.32-server.jar"));
    }

    public static Path forgeUniversalJar() {
        return resolveProp("artynis.forge.universal.jar",
                cacheDir().resolve("downloads/forge-1.20.1-47.4.32-universal.jar"));
    }

    public static Path forgeLibrariesDir() {
        return resolveProp("artynis.forge.libs.dir",
                cacheDir().resolve("forge-client/libraries"));
    }

    public static Path vanillaSrgClientJar() {
        return resolveProp("artynis.vanilla.srg.jar",
                cacheDir().resolve("forge-client/libraries/net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-srg.jar"));
    }

    public static Path vanillaSrgServerJar() {
        return resolveProp("artynis.vanilla.srg.server.jar",
                cacheDir().resolve("forge-server/libraries/net/minecraft/server/1.20.1-20230612.114412/server-1.20.1-20230612.114412-srg.jar"));
    }

    public static Path mojangMappingsPath() {
        return resolveProp("artynis.mojang.mappings",
                cacheDir().resolve("forge-client/libraries/net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-mappings.txt"));
    }

    public static Path mcpConfigZipPath() {
        return resolveProp("artynis.mcp.zip",
                cacheDir().resolve("downloads/mcp_config-1.20.1-20230612.114412.zip"));
    }

    public static Path intermediaryJarPath() {
        return resolveProp("artynis.intermediary.jar",
                cacheDir().resolve("downloads/intermediary-1.20.1-v2.jar"));
    }

    public static Path remappedCacheDir() {
        return resolveProp("artynis.remapped.dir", cacheDir().resolve("remapped"));
    }

    public static String manifestPathOverride() {
        return System.getProperty("artynis.manifest.path", "");
    }

    public static String conflictsPathOverride() {
        return System.getProperty("artynis.conflicts.path", "");
    }

    public static String bytecodeVerifyOutput() {
        return System.getProperty("artynis.verify.bytecode.out", "");
    }

    public static boolean exitAfterBytecodeVerify() {
        return Boolean.parseBoolean(System.getProperty("artynis.verify.bytecode.exit", "false"));
    }

    public static String preMixinDumpOutput() {
        return System.getProperty("artynis.dump.premixin.out", "");
    }

    public static boolean exitAfterPreMixinDump() {
        return Boolean.parseBoolean(System.getProperty("artynis.dump.premixin.exit", "false"));
    }

    public static String crossRefVerifyOutput() {
        return System.getProperty("artynis.verify.crossref.out", "");
    }

    public static boolean exitAfterCrossRefVerify() {
        return Boolean.parseBoolean(System.getProperty("artynis.verify.crossref.exit", "false"));
    }

    private static Path resolveProp(String prop, Path fallback) {
        String v = System.getProperty(prop);
        if (v != null && !v.isBlank()) {
            return Paths.get(v).toAbsolutePath().normalize();
        }
        return fallback;
    }
}
