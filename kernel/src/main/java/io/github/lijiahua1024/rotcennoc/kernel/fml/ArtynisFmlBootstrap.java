package io.github.lijiahua1024.rotcennoc.kernel.fml;

import com.electronwill.nightconfig.core.Config;
import cpw.mods.jarhandling.SecureJar;
import cpw.mods.modlauncher.api.INameMappingService;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.loading.EarlyLoadingException;
import net.minecraftforge.fml.loading.FMLConfig;
import net.minecraftforge.fml.loading.FMLLoader;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.fml.loading.ImmediateWindowHandler;
import net.minecraftforge.fml.loading.LanguageLoadingProvider;
import net.minecraftforge.fml.loading.LoadingModList;
import net.minecraftforge.fml.loading.moddiscovery.BackgroundScanHandler;
import net.minecraftforge.fml.loading.moddiscovery.ModFile;
import net.minecraftforge.fml.loading.moddiscovery.ModFileInfo;
import net.minecraftforge.fml.loading.moddiscovery.ModFileParser;
import net.minecraftforge.fml.loading.moddiscovery.ModInfo;
import net.minecraftforge.fml.loading.moddiscovery.NightConfigWrapper;
import net.minecraftforge.forgespi.language.IConfigurable;
import net.minecraftforge.forgespi.language.IModInfo;
import net.minecraftforge.forgespi.locating.IModFile;
import net.minecraftforge.forgespi.locating.IModProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Constructor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Bootstraps FML's loading state (FMLLoader, FMLPaths, FMLConfig, ImmediateWindowHandler,
 * LanguageLoadingProvider, LoadingModList with [minecraft, forge, ...externalMods], and
 * BackgroundScanHandler) during early startup BEFORE Mixin prepares external mod configs or
 * Minecraft Bootstrap initializes.
 */
public final class ArtynisFmlBootstrap {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-fml-bootstrap");
    private static volatile boolean earlyInitialized = false;
    private static volatile boolean finalized = false;

    public record EarlyFmlEnv(
            Dist dist,
            Path gameDir,
            LanguageLoadingProvider languageProvider,
            ModFile mcModFile,
            ModFile forgeModFile
    ) {}

    private static volatile EarlyFmlEnv cachedEarlyEnv;

    private ArtynisFmlBootstrap() {}

    /**
     * Stage 1 (before PatchEngine / ForgeCoreModRunner):
     * Initializes FMLLoader statics with srgNameFunction=null so Forge and external mod JS coremods
     * receive SRG names via ASMAPI.mapMethod/mapField while transforming SRG ClassNodes.
     */
    public static synchronized EarlyFmlEnv initEarlyEnvironment(Path remappedForgeUniversalJar) {
        if (earlyInitialized && cachedEarlyEnv != null) {
            return cachedEarlyEnv;
        }
        long t0 = System.currentTimeMillis();

        Dist dist = FabricLoader.getInstance().getEnvironmentType() == EnvType.CLIENT
                ? Dist.CLIENT
                : Dist.DEDICATED_SERVER;
        Path gameDir = FabricLoader.getInstance().getGameDir().toAbsolutePath().normalize();

        Map<String, Object> versionArgs = new LinkedHashMap<>();
        versionArgs.put("forgeVersion", "47.4.32");
        versionArgs.put("fmlVersion", "47.4.32");
        versionArgs.put("mcVersion", "1.20.1");
        versionArgs.put("mcpVersion", "20230612.114412");
        versionArgs.put("forgeGroup", "net.minecraftforge");
        versionArgs.put("launchTarget", dist == Dist.CLIENT ? "forgeclient" : "forgeserver");

        // Keep srgNameFunction null during PatchEngine coremod phase so ASMAPI.mapMethod/mapField return SRG names
        FMLLoader.initForArtynis(dist, gameDir, versionArgs, null, null);

        FMLPaths.loadAbsolutePaths(gameDir);
        FMLConfig.load();
        ImmediateWindowHandler.load(FMLLoader.launcherHandlerName(), new String[0]);

        LanguageLoadingProvider languageProvider = new LanguageLoadingProvider();
        FMLLoader.setLanguageLoadingProviderForArtynis(languageProvider);

        List<Path> mcPaths = FabricLoader.getInstance()
                .getModContainer("minecraft")
                .orElseThrow(() -> new IllegalStateException("FabricLoader missing minecraft mod container"))
                .getOrigin()
                .getPaths();
        if (mcPaths.isEmpty()) {
            throw new IllegalStateException("Minecraft mod container reported zero origin paths");
        }

        SecureJar mcJar = ZipSecureJar.from(mcPaths.get(0), "minecraft");
        ModFile mcModFile = new ModFile(
                mcJar,
                new ArtynisModProvider("minecraft", false),
                ArtynisFmlBootstrap::buildMinecraftModFileInfo
        );

        SecureJar forgeJar = ZipSecureJar.from(remappedForgeUniversalJar, "forge");
        ModFile forgeModFile = new ModFile(
                forgeJar,
                new ArtynisModProvider("forge", true),
                ModFileParser::modsTomlParser
        );

        if (!mcModFile.identifyMods()) {
            throw new IllegalStateException("Failed to identify synthetic minecraft ModFile");
        }
        if (!forgeModFile.identifyMods()) {
            throw new IllegalStateException("Failed to identify forge ModFile from " + remappedForgeUniversalJar);
        }
        mcModFile.identifyLanguage();
        forgeModFile.identifyLanguage();

        cachedEarlyEnv = new EarlyFmlEnv(dist, gameDir, languageProvider, mcModFile, forgeModFile);
        earlyInitialized = true;
        LOGGER.info("Initialized early FML environment in {}ms (dist={}, versionInfo={})",
                System.currentTimeMillis() - t0, dist, FMLLoader.versionInfo());
        return cachedEarlyEnv;
    }

    /**
     * Activates runtime SRG -> Intermediary name translation on FMLLoader for ObfuscationReflectionHelper
     * once PatchEngine has finished running SRG coremods.
     */
    public static void activateRuntimeSrgMapping(SrgToIntermediaryMapper mapper) {
        BiFunction<INameMappingService.Domain, String, String> srgToInter = (domain, name) -> {
            if (name == null || mapper == null) return name;
            return switch (domain) {
                case FIELD -> mapper.remapUniqueSrgField(name);
                case METHOD -> mapper.remapUniqueSrgMethod(name);
                case CLASS -> mapper.mapClass(name.replace('.', '/')).replace('/', '.');
            };
        };
        FMLLoader.setSrgNameFunctionForArtynis(srgToInter);
    }

    /**
     * Constructs a final runtime ModFile backed by a remapped external Forge mod jar.
     */
    public static ModFile createRemappedExternalModFile(Path remappedJar, String moduleHint, boolean embedded) {
        SecureJar sj = ZipSecureJar.from(remappedJar, moduleHint);
        ModFile mf = new ModFile(
                sj,
                new ArtynisModProvider(embedded ? "artynis_jij" : "artynis_mods", true),
                ModFileParser::modsTomlParser
        );
        if (!mf.identifyMods()) {
            throw new IllegalStateException("Failed to identify remapped Forge ModFile: " + remappedJar);
        }
        mf.identifyLanguage();
        return mf;
    }

    /**
     * Stage 2 (normal path): publishes the final topologically sorted LoadingModList backed by
     * remapped jars and starts BackgroundScanHandler across all mod files.
     */
    public static synchronized void finalizeWithModFiles(
            List<ModFile> orderedModFiles,
            List<IModFile> brokenFiles
    ) {
        if (finalized) return;
        List<ModInfo> sortedModInfos = new ArrayList<>();
        for (ModFile mf : orderedModFiles) {
            for (IModInfo info : mf.getModInfos()) {
                sortedModInfos.add((ModInfo) info);
            }
        }
        LoadingModList loadingModList = LoadingModList.of(orderedModFiles, sortedModInfos, null);
        loadingModList.setBrokenFiles(brokenFiles != null ? brokenFiles : List.of());
        FMLLoader.setLoadingModListForArtynis(loadingModList);

        BackgroundScanHandler scanHandler = new BackgroundScanHandler(orderedModFiles);
        loadingModList.addForScanning(scanHandler);
        FMLLoader.backgroundScanHandler = scanHandler;

        finalized = true;
        List<String> modIds = sortedModInfos.stream().map(ModInfo::getModId).toList();
        LOGGER.info("Finalized Artynis FML LoadingModList (dist={}, mods={})", FMLLoader.getDist(), modIds);
    }

    /**
     * Stage 2 (discovery/dependency error path): publishes the error LoadingModList produced by
     * Forge's ModSorter so ServerModLoader / ClientModLoader reports the exact Forge failure.
     */
    public static synchronized void finalizeWithErrorList(
            LoadingModList errorLoadingModList,
            List<ModFile> systemModFiles
    ) {
        if (finalized) return;
        FMLLoader.setLoadingModListForArtynis(errorLoadingModList);
        BackgroundScanHandler scanHandler = new BackgroundScanHandler(systemModFiles);
        errorLoadingModList.addForScanning(scanHandler);
        FMLLoader.backgroundScanHandler = scanHandler;
        finalized = true;
        LOGGER.error("Finalized Artynis FML LoadingModList in ERROR state ({} early error(s))",
                errorLoadingModList.getErrors().size());
    }

    /**
     * Fallback initializer preserving Task 05's API when called directly without external mod discovery.
     */
    public static synchronized void initialize(SrgToIntermediaryMapper mapper, Path remappedForgeUniversalJar) {
        if (finalized) return;
        EarlyFmlEnv env = initEarlyEnvironment(remappedForgeUniversalJar);
        activateRuntimeSrgMapping(mapper);
        finalizeWithModFiles(List.of(env.mcModFile(), env.forgeModFile()), List.of());
    }

    private static ModFileInfo buildMinecraftModFileInfo(IModFile iModFile) {
        ModFile mf = (ModFile) iModFile;
        Config root = Config.inMemory();
        root.set("modLoader", "minecraft");
        root.set("loaderVersion", "1");
        root.set("license", "Mojang Studios, All Rights Reserved");
        Config mcMod = Config.inMemory();
        mcMod.set("modId", "minecraft");
        mcMod.set("version", "1.20.1");
        mcMod.set("displayName", "Minecraft");
        mcMod.set("logoFile", "mcplogo.png");
        mcMod.set("credits", "Mojang, decompiled by MCP");
        mcMod.set("authors", "Mojang");
        mcMod.set("description", "Minecraft");
        root.set("mods", List.of(mcMod));
        NightConfigWrapper wrapper = new NightConfigWrapper(root);
        try {
            Constructor<ModFileInfo> ctor = ModFileInfo.class.getDeclaredConstructor(
                    ModFile.class, IConfigurable.class, Consumer.class
            );
            ctor.setAccessible(true);
            Consumer<Object> noop = info -> {};
            return ctor.newInstance(mf, wrapper, noop);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException("Failed to construct synthetic minecraft ModFileInfo", e);
        }
    }

    private static final class ArtynisModProvider implements IModProvider {
        private final String name;
        private final boolean scanClasses;

        ArtynisModProvider(String name, boolean scanClasses) {
            this.name = name;
            this.scanClasses = scanClasses;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public void scanFile(IModFile modFile, Consumer<Path> pathConsumer) {
            if (!scanClasses) {
                return;
            }
            Path root = modFile.getSecureJar().getRootPath();
            try (Stream<Path> walk = Files.walk(root)) {
                walk.filter(Files::isRegularFile)
                        .filter(p -> p.getFileName() != null && p.getFileName().toString().endsWith(".class"))
                        .forEach(pathConsumer);
            } catch (IOException e) {
                throw new UncheckedIOException("Failed to scan mod file " + modFile.getFilePath(), e);
            }
        }

        @Override
        public void initArguments(Map<String, ?> arguments) {}

        @Override
        public boolean isValid(IModFile modFile) {
            return true;
        }
    }
}
