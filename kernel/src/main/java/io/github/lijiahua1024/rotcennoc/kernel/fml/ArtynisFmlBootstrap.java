package io.github.lijiahua1024.rotcennoc.kernel.fml;

import com.electronwill.nightconfig.core.Config;
import cpw.mods.jarhandling.SecureJar;
import cpw.mods.modlauncher.api.INameMappingService;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraftforge.api.distmarker.Dist;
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
import net.minecraftforge.forgespi.coremod.ICoreModProvider;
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
 * LanguageLoadingProvider, LoadingModList with [minecraft, forge], and BackgroundScanHandler)
 * during Fabric PreLaunch BEFORE FMLEnvironment or Minecraft Bootstrap is initialized.
 */
public final class ArtynisFmlBootstrap {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-fml-bootstrap");
    private static volatile boolean initialized = false;

    private ArtynisFmlBootstrap() {}

    public static synchronized void initialize(SrgToIntermediaryMapper mapper, Path remappedForgeUniversalJar) {
        if (initialized) return;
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

        BiFunction<INameMappingService.Domain, String, String> srgToInter = (domain, name) -> {
            if (name == null || mapper == null) return name;
            return switch (domain) {
                case FIELD -> mapper.remapUniqueSrgField(name);
                case METHOD -> mapper.remapUniqueSrgMethod(name);
                case CLASS -> mapper.mapClass(name.replace('.', '/')).replace('/', '.');
            };
        };

        // Coremods are already applied pre-Mixin by ForgeCoreModEngine in PatchEngine; instantiating
        // Forge's CoreModProvider would touch ModLauncher's Launcher.INSTANCE.blackboard().
        ICoreModProvider coreModProvider = null;

        // 1. Initialize FMLLoader statics BEFORE anything references FMLEnvironment or VersionInfo
        FMLLoader.initForArtynis(dist, gameDir, versionArgs, coreModProvider, srgToInter);

        // 2. Initialize FML paths, config, and no-early-window handler
        FMLPaths.loadAbsolutePaths(gameDir);
        FMLConfig.load();
        ImmediateWindowHandler.load(FMLLoader.launcherHandlerName(), new String[0]);

        // 3. Discover IModLanguageProvider implementations (javafml, lowcodefml, minecraft)
        LanguageLoadingProvider languageProvider = new LanguageLoadingProvider();
        FMLLoader.setLanguageLoadingProviderForArtynis(languageProvider);

        // 4. Construct ModFiles for built-in [minecraft, forge]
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

        List<ModFile> modFiles = List.of(mcModFile, forgeModFile);
        List<ModInfo> sortedModInfos = new ArrayList<>();
        for (ModFile mf : modFiles) {
            for (IModInfo info : mf.getModInfos()) {
                sortedModInfos.add((ModInfo) info);
            }
        }

        LoadingModList loadingModList = LoadingModList.of(modFiles, sortedModInfos, null);
        loadingModList.setBrokenFiles(List.of());
        FMLLoader.setLoadingModListForArtynis(loadingModList);

        // 5. Kick off BackgroundScanHandler so @Mod("forge") and @Mod.EventBusSubscriber classes are scanned
        BackgroundScanHandler scanHandler = new BackgroundScanHandler(modFiles);
        loadingModList.addForScanning(scanHandler);
        FMLLoader.backgroundScanHandler = scanHandler;

        initialized = true;
        List<String> modIds = sortedModInfos.stream().map(ModInfo::getModId).toList();
        LOGGER.info("Initialized Artynis FML bootstrap in {}ms (dist={}, versionInfo={}, mods={})",
                System.currentTimeMillis() - t0, dist, FMLLoader.versionInfo(), modIds);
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
