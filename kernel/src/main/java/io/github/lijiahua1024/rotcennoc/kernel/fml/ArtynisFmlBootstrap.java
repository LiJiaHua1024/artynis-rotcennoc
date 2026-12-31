package io.github.lijiahua1024.rotcennoc.kernel.fml;

import com.electronwill.nightconfig.core.Config;
import cpw.mods.jarhandling.SecureJar;
import cpw.mods.modlauncher.api.IEnvironment;
import cpw.mods.modlauncher.api.ILaunchHandlerService;
import cpw.mods.modlauncher.api.IModuleLayerManager;
import cpw.mods.modlauncher.api.INameMappingService;
import cpw.mods.modlauncher.api.TypesafeMap;
import cpw.mods.modlauncher.serviceapi.ILaunchPluginService;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.ModContainer;
import net.minecraftforge.fml.ModList;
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
import net.minecraftforge.forgespi.Environment;
import net.minecraftforge.forgespi.language.IConfigurable;
import net.minecraftforge.forgespi.language.IModInfo;
import net.minecraftforge.forgespi.language.ModFileScanData;
import net.minecraftforge.forgespi.locating.IModFile;
import net.minecraftforge.forgespi.locating.IModProvider;
import net.minecraftforge.forgespi.locating.ModFileFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.invoke.VarHandle;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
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
    private static volatile boolean backgroundScanStarted = false;
    private static volatile LoadingModList pendingScanModList;
    private static volatile List<ModFile> pendingScanModFiles;
    private static final Map<ModFile, LazyOnDemandScanFuture> pendingLazyScanners = new IdentityHashMap<>();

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
        if (Environment.get() == null) {
            Environment.build(new ArtynisEnvironment(dist, gameDir));
        }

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

        // Attach synchronous on-demand scan futures so early IMixinConnector.connect() callers can
        // query ModFile.getScanResult() without spawning background threads during Mixins.addConfiguration().
        pendingLazyScanners.clear();
        attachLazyOnDemandScanners(orderedModFiles);
        seedEarlyBootstrapModList(orderedModFiles, sortedModInfos);
        pendingScanModList = loadingModList;
        pendingScanModFiles = List.copyOf(orderedModFiles);

        finalized = true;
        List<String> modIds = sortedModInfos.stream().map(ModInfo::getModId).toList();
        LOGGER.info("Finalized Artynis FML LoadingModList (dist={}, mods={})", FMLLoader.getDist(), modIds);
    }

    private static void seedEarlyBootstrapModList(List<ModFile> orderedModFiles, List<ModInfo> sortedModInfos) {
        ModList earlyModList = ModList.of(orderedModFiles, sortedModInfos);
        List<ModContainer> placeholders = new ArrayList<>(sortedModInfos.size());
        for (ModInfo info : sortedModInfos) {
            placeholders.add(new EarlyBootstrapModContainer(info));
        }
        try {
            Method setLoadedMods = ModList.class.getDeclaredMethod("setLoadedMods", List.class);
            setLoadedMods.setAccessible(true);
            setLoadedMods.invoke(earlyModList, placeholders);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to seed early bootstrap ModList containers", e);
        }
    }

    private static final class EarlyBootstrapModContainer extends ModContainer {
        EarlyBootstrapModContainer(IModInfo info) {
            super(info);
        }

        @Override
        public boolean matches(Object mod) {
            return false;
        }

        @Override
        public Object getMod() {
            return null;
        }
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
        pendingLazyScanners.clear();
        attachLazyOnDemandScanners(systemModFiles);
        if (errorLoadingModList.getModFiles() != null) {
            for (ModFileInfo mfi : errorLoadingModList.getModFiles()) {
                if (mfi != null && mfi.getFile() != null) {
                    attachLazyOnDemandScanner(mfi.getFile());
                }
            }
        }
        FMLLoader.setLoadingModListForArtynis(errorLoadingModList);
        pendingScanModList = errorLoadingModList;
        pendingScanModFiles = List.copyOf(systemModFiles);
        finalized = true;
        LOGGER.error("Finalized Artynis FML LoadingModList in ERROR state ({} early error(s))",
                errorLoadingModList.getErrors().size());
    }

    /**
     * Starts FML's BackgroundScanHandler strictly AFTER all external Mixin configurations and
     * IMixinConnectors have been registered, avoiding concurrent iteration of Mixins' config map.
     */
    private static void attachLazyOnDemandScanners(List<ModFile> modFiles) {
        if (modFiles == null) return;
        for (ModFile mf : modFiles) {
            if (mf != null) {
                attachLazyOnDemandScanner(mf);
            }
        }
    }

    private static void attachLazyOnDemandScanner(ModFile mf) {
        LazyOnDemandScanFuture lazy = new LazyOnDemandScanFuture(mf);
        mf.setFutureScanResult(lazy);
        pendingLazyScanners.put(mf, lazy);
    }

    private static final Field MOD_FILE_FUTURE_FIELD;
    private static final Field MOD_FILE_SCAN_DATA_FIELD;
    private static final Field MOD_FILE_SCAN_ERROR_FIELD;
    private static final Field BG_ALL_FILES_FIELD;
    private static final Field BG_SCANNED_FILES_FIELD;

    static {
        try {
            MOD_FILE_FUTURE_FIELD = ModFile.class.getDeclaredField("futureScanResult");
            MOD_FILE_FUTURE_FIELD.setAccessible(true);
            MOD_FILE_SCAN_DATA_FIELD = ModFile.class.getDeclaredField("fileModFileScanData");
            MOD_FILE_SCAN_DATA_FIELD.setAccessible(true);
            MOD_FILE_SCAN_ERROR_FIELD = ModFile.class.getDeclaredField("scanError");
            MOD_FILE_SCAN_ERROR_FIELD.setAccessible(true);
            BG_ALL_FILES_FIELD = BackgroundScanHandler.class.getDeclaredField("allFiles");
            BG_ALL_FILES_FIELD.setAccessible(true);
            BG_SCANNED_FILES_FIELD = BackgroundScanHandler.class.getDeclaredField("scannedFiles");
            BG_SCANNED_FILES_FIELD.setAccessible(true);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static void publishScanResultSafely(ModFile modFile, ModFileScanData data, Throwable err) {
        try {
            // Write scanData/scanError and issue a release fence BEFORE setScanResult clears futureScanResult,
            // preventing concurrent ModFile.getScanResult() readers from observing futureScanResult == null
            // while fileModFileScanData is still unpopulated.
            MOD_FILE_SCAN_DATA_FIELD.set(modFile, data);
            MOD_FILE_SCAN_ERROR_FIELD.set(modFile, err);
            VarHandle.releaseFence();
        } catch (IllegalAccessException e) {
            LOGGER.debug("Reflective pre-publish of ModFile scan result fell back to setScanResult: {}", e.toString());
        }
        modFile.setScanResult(data, err);
    }

    private static boolean isModFileAlreadyScanned(ModFile modFile) {
        try {
            return MOD_FILE_SCAN_DATA_FIELD.get(modFile) != null || MOD_FILE_SCAN_ERROR_FIELD.get(modFile) != null;
        } catch (IllegalAccessException e) {
            LOGGER.debug("Could not inspect ModFile scan fields: {}", e.toString());
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    private static void recordPreScannedFileInHandler(BackgroundScanHandler scanHandler, ModFile modFile) {
        try {
            List<ModFile> allFiles = (List<ModFile>) BG_ALL_FILES_FIELD.get(scanHandler);
            if (allFiles != null && !allFiles.contains(modFile)) {
                allFiles.add(modFile);
            }
            List<ModFile> scannedFiles = (List<ModFile>) BG_SCANNED_FILES_FIELD.get(scanHandler);
            if (scannedFiles != null && !scannedFiles.contains(modFile)) {
                scannedFiles.add(modFile);
            }
        } catch (IllegalAccessException e) {
            LOGGER.debug("Could not record pre-scanned ModFile in BackgroundScanHandler lists: {}", e.toString());
        }
    }

    private static final class LazyOnDemandScanFuture extends CompletableFuture<ModFileScanData> {
        private static final int STATE_UNCLAIMED = 0;
        private static final int STATE_ON_DEMAND = 1;
        private static final int STATE_BACKGROUND = 2;

        private final ModFile modFile;
        private final Object stateLock = new Object();
        private final Object onDemandExecLock = new Object();
        private int state = STATE_UNCLAIMED;

        LazyOnDemandScanFuture(ModFile modFile) {
            this.modFile = modFile;
        }

        private void ensureCompletedOnCallerIfUnclaimed() {
            boolean runOnCaller;
            synchronized (stateLock) {
                if (state == STATE_BACKGROUND) {
                    runOnCaller = false;
                } else {
                    state = STATE_ON_DEMAND;
                    runOnCaller = true;
                }
            }
            if (!runOnCaller) {
                return;
            }
            synchronized (onDemandExecLock) {
                if (super.isDone()) {
                    return;
                }
                try {
                    ModFileScanData data = modFile.compileContent();
                    publishScanResultSafely(modFile, data, null);
                    super.complete(data);
                } catch (Throwable t) {
                    publishScanResultSafely(modFile, null, t);
                    super.completeExceptionally(t);
                }
            }
        }

        @SuppressWarnings("unchecked")
        void handOffOrSyncWithBackground(BackgroundScanHandler scanHandler) {
            boolean submitAsync;
            synchronized (stateLock) {
                if (state == STATE_UNCLAIMED) {
                    state = STATE_BACKGROUND;
                    submitAsync = true;
                } else {
                    submitAsync = false;
                }
            }
            if (submitAsync) {
                scanHandler.submitForScanning(modFile);
                try {
                    Object installed = MOD_FILE_FUTURE_FIELD.get(modFile);
                    if (installed instanceof CompletableFuture<?> cf && cf != this) {
                        ((CompletableFuture<ModFileScanData>) cf).whenComplete((data, err) -> {
                            if (err != null) {
                                super.completeExceptionally(err);
                            } else {
                                super.complete(data);
                            }
                        });
                    }
                } catch (IllegalAccessException e) {
                    LOGGER.debug("Could not bridge BackgroundScanHandler future back to lazy future: {}", e.toString());
                }
            } else {
                synchronized (onDemandExecLock) {
                    recordPreScannedFileInHandler(scanHandler, modFile);
                }
            }
        }

        @Override
        public ModFileScanData get() throws InterruptedException, ExecutionException {
            ensureCompletedOnCallerIfUnclaimed();
            return super.get();
        }

        @Override
        public ModFileScanData get(long timeout, TimeUnit unit)
                throws InterruptedException, ExecutionException, java.util.concurrent.TimeoutException {
            ensureCompletedOnCallerIfUnclaimed();
            return super.get(timeout, unit);
        }

        @Override
        public ModFileScanData join() {
            ensureCompletedOnCallerIfUnclaimed();
            return super.join();
        }

        @Override
        public ModFileScanData getNow(ModFileScanData valueIfAbsent) {
            ensureCompletedOnCallerIfUnclaimed();
            return super.getNow(valueIfAbsent);
        }
    }

    private static final String[] MODSCAN_PREWARM_CLASSES = {
            "net.minecraftforge.fml.loading.modscan.Scanner",
            "net.minecraftforge.fml.loading.modscan.ModClassVisitor",
            "net.minecraftforge.fml.loading.modscan.ModAnnotation",
            "net.minecraftforge.fml.loading.modscan.ModAnnotation$EnumHolder",
            "net.minecraftforge.fml.loading.modscan.ModAnnotationVisitor",
            "net.minecraftforge.fml.loading.modscan.ModFieldVisitor",
            "net.minecraftforge.fml.loading.modscan.ModMethodVisitor"
    };

    private static void prewarmModScanClasses() {
        ClassLoader cl = ArtynisFmlBootstrap.class.getClassLoader();
        for (String clsName : MODSCAN_PREWARM_CLASSES) {
            try {
                Class.forName(clsName, true, cl);
            } catch (Throwable t) {
                LOGGER.debug("Prewarm of modscan class {} skipped: {}", clsName, t.toString());
            }
        }
    }

    public static synchronized void startBackgroundScan() {
        if (backgroundScanStarted || pendingScanModList == null || pendingScanModFiles == null) {
            return;
        }
        prewarmModScanClasses();
        BackgroundScanHandler scanHandler = new BackgroundScanHandler(pendingScanModFiles);
        FMLLoader.backgroundScanHandler = scanHandler;
        scanHandler.setLoadingModList(pendingScanModList);
        List<ModFileInfo> modFiles = pendingScanModList.getModFiles();
        if (modFiles != null) {
            for (ModFileInfo mfi : modFiles) {
                if (mfi == null || mfi.getFile() == null) {
                    continue;
                }
                ModFile mf = mfi.getFile();
                LazyOnDemandScanFuture lazy = pendingLazyScanners.remove(mf);
                if (lazy != null) {
                    lazy.handOffOrSyncWithBackground(scanHandler);
                } else if (!isModFileAlreadyScanned(mf)) {
                    scanHandler.submitForScanning(mf);
                } else {
                    recordPreScannedFileInHandler(scanHandler, mf);
                }
            }
        }
        pendingLazyScanners.clear();
        backgroundScanStarted = true;
    }

    /**
     * Fallback initializer preserving Task 05's API when called directly without external mod discovery.
     */
    public static synchronized void initialize(SrgToIntermediaryMapper mapper, Path remappedForgeUniversalJar) {
        if (!finalized) {
            EarlyFmlEnv env = initEarlyEnvironment(remappedForgeUniversalJar);
            activateRuntimeSrgMapping(mapper);
            finalizeWithModFiles(List.of(env.mcModFile(), env.forgeModFile()), List.of());
        }
        startBackgroundScan();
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
                        .filter(p -> {
                            Path fn = p.getFileName();
                            if (fn == null || !fn.toString().endsWith(".class")) {
                                return false;
                            }
                            Path rel = root.relativize(p);
                            return rel.getNameCount() > 1 && !"META-INF".equals(rel.getName(0).toString());
                        })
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

    private static final class ArtynisEnvironment implements IEnvironment {
        private final TypesafeMap properties = new TypesafeMap(IEnvironment.class);

        ArtynisEnvironment(Dist dist, Path gameDir) {
            ModFileFactory factory = ModFile::new;
            properties.computeIfAbsent(Environment.Keys.DIST.get(), k -> dist);
            properties.computeIfAbsent(Environment.Keys.MODFILEFACTORY.get(), k -> factory);
            properties.computeIfAbsent(IEnvironment.Keys.GAMEDIR.get(), k -> gameDir);
            properties.computeIfAbsent(IEnvironment.Keys.LAUNCHTARGET.get(),
                    k -> dist == Dist.CLIENT ? "forgeclient" : "forgeserver");
            properties.computeIfAbsent(IEnvironment.Keys.NAMING.get(), k -> "srg");
            properties.computeIfAbsent(IEnvironment.Keys.VERSION.get(), k -> "1.20.1");
            properties.computeIfAbsent(IEnvironment.Keys.MLSPEC_VERSION.get(), k -> "10.0");
            properties.computeIfAbsent(IEnvironment.Keys.MLIMPL_VERSION.get(), k -> "10.0.9");
            properties.computeIfAbsent(IEnvironment.Keys.SECURED_JARS_ENABLED.get(), k -> Boolean.TRUE);
        }

        @Override
        public <T> Optional<T> getProperty(TypesafeMap.Key<T> key) {
            return properties.get(key);
        }

        @Override
        public <T> T computePropertyIfAbsent(
                TypesafeMap.Key<T> key,
                Function<? super TypesafeMap.Key<T>, ? extends T> valueFunction
        ) {
            return properties.computeIfAbsent(key, valueFunction);
        }

        @Override
        public Optional<ILaunchPluginService> findLaunchPlugin(String name) {
            return Optional.empty();
        }

        @Override
        public Optional<ILaunchHandlerService> findLaunchHandler(String name) {
            return Optional.empty();
        }

        @Override
        public Optional<IModuleLayerManager> findModuleLayerManager() {
            return Optional.empty();
        }

        @Override
        public Optional<BiFunction<INameMappingService.Domain, String, String>> findNameMapping(String targetMapping) {
            return FMLLoader.getNameFunction(targetMapping);
        }
    }
}
