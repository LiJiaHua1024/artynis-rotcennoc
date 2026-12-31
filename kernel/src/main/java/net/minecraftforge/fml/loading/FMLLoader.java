package net.minecraftforge.fml.loading;

import com.mojang.logging.LogUtils;
import cpw.mods.modlauncher.api.INameMappingService;
import cpw.mods.modlauncher.api.ServiceRunner;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.loading.moddiscovery.BackgroundScanHandler;
import net.minecraftforge.fml.loading.moddiscovery.ModFile;
import net.minecraftforge.fml.loading.targets.CommonLaunchHandler;
import net.minecraftforge.forgespi.coremod.ICoreModProvider;
import org.slf4j.Logger;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;

/**
 * Artynis Rotcennoc replacement #2/8 (fmlloader-1.20.1-47.4.32.jar):
 * Provides FML runtime environment metadata (dist, naming, versionInfo, gamePath, loadingModList,
 * languageLoadingProvider, SRG->Intermediary name mapping for ObfuscationReflectionHelper) under
 * Fabric's KnotClassLoader without ModLauncher.Launcher.INSTANCE or JPMS ModuleLayers.
 */
public class FMLLoader {
    private static final Logger LOGGER = LogUtils.getLogger();

    private static volatile ICoreModProvider coreModProvider;
    private static volatile LanguageLoadingProvider languageLoadingProvider;
    private static volatile Dist dist;
    private static volatile String naming = "srg";
    private static volatile LoadingModList loadingModList;
    private static volatile Path gamePath;
    private static volatile VersionInfo versionInfo;
    private static volatile String launchHandlerName;
    private static volatile CommonLaunchHandler commonLaunchHandler;
    public static volatile Runnable progressWindowTick = () -> {};
    public static volatile BackgroundScanHandler backgroundScanHandler;
    private static volatile boolean production = true;
    private static volatile BiFunction<INameMappingService.Domain, String, String> srgNameFunction;

    public FMLLoader() {}

    public static void initForArtynis(
            Dist targetDist,
            Path targetGamePath,
            Map<String, Object> versionArguments,
            ICoreModProvider coreMods,
            BiFunction<INameMappingService.Domain, String, String> srgToIntermediary
    ) {
        dist = targetDist;
        naming = "srg";
        production = true;
        gamePath = targetGamePath;
        launchHandlerName = (targetDist == Dist.CLIENT) ? "forgeclient" : "forgeserver";
        versionInfo = new VersionInfo(versionArguments);
        coreModProvider = coreMods;
        srgNameFunction = srgToIntermediary;
        commonLaunchHandler = new ArtynisLaunchHandler(launchHandlerName, dist, naming);
        LOGGER.debug(LogMarkers.CORE, "Initialized Artynis FMLLoader: dist={}, versionInfo={}", dist, versionInfo);
    }

    public static void setLanguageLoadingProviderForArtynis(LanguageLoadingProvider provider) {
        languageLoadingProvider = provider;
    }

    public static void setLoadingModListForArtynis(LoadingModList list) {
        loadingModList = list;
    }

    public static void setSrgNameFunctionForArtynis(BiFunction<INameMappingService.Domain, String, String> srgToIntermediary) {
        srgNameFunction = srgToIntermediary;
    }

    public static ICoreModProvider getCoreModProvider() {
        return coreModProvider;
    }

    public static LanguageLoadingProvider getLanguageLoadingProvider() {
        return languageLoadingProvider;
    }

    public static CommonLaunchHandler getLaunchHandler() {
        return commonLaunchHandler;
    }

    public static void addAccessTransformer(Path atPath, ModFile modName) {
        LOGGER.debug(LogMarkers.SCAN, "Access Transformer {} in {} already handled by Artynis PatchEngine",
                atPath, modName != null ? modName.getFilePath() : "null");
    }

    public static Dist getDist() {
        return dist;
    }

    public static void beforeStart(ModuleLayer layer) {
        ImmediateWindowHandler.acceptGameLayer(layer);
        ImmediateWindowHandler.updateProgress("Launching minecraft");
        if (progressWindowTick != null) {
            progressWindowTick.run();
        }
    }

    public static LoadingModList getLoadingModList() {
        return loadingModList;
    }

    public static Path getGamePath() {
        return gamePath;
    }

    public static String getNaming() {
        return naming;
    }

    public static Optional<BiFunction<INameMappingService.Domain, String, String>> getNameFunction(final String targetNaming) {
        if ("srg".equals(targetNaming) && srgNameFunction != null) {
            return Optional.of(srgNameFunction);
        }
        return Optional.empty();
    }

    public static String getLauncherInfo() {
        return "10.0.9";
    }

    public static List<Map<String, String>> modLauncherModList() {
        return List.of();
    }

    public static String launcherHandlerName() {
        return launchHandlerName;
    }

    public static boolean isProduction() {
        return production;
    }

    public static boolean isSecureJarEnabled() {
        return true;
    }

    public static ModuleLayer getGameLayer() {
        return ModuleLayer.boot();
    }

    public static VersionInfo versionInfo() {
        return versionInfo;
    }

    private static final class ArtynisLaunchHandler extends CommonLaunchHandler {
        private final String handlerName;
        private final Dist handlerDist;
        private final String handlerNaming;

        ArtynisLaunchHandler(String handlerName, Dist handlerDist, String handlerNaming) {
            this.handlerName = handlerName;
            this.handlerDist = handlerDist;
            this.handlerNaming = handlerNaming;
        }

        @Override
        public String name() {
            return handlerName;
        }

        @Override
        public Dist getDist() {
            return handlerDist;
        }

        @Override
        public String getNaming() {
            return handlerNaming;
        }

        @Override
        public boolean isProduction() {
            return true;
        }

        @Override
        public boolean isData() {
            return false;
        }

        @Override
        public LocatedPaths getMinecraftPaths() {
            return new LocatedPaths(List.of(), null, List.of(), List.of());
        }

        @Override
        protected ServiceRunner makeService(String[] arguments, ModuleLayer gameLayer) {
            return () -> {};
        }
    }
}
