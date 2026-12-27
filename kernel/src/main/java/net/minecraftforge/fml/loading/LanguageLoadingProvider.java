package net.minecraftforge.fml.loading;

import com.mojang.logging.LogUtils;
import cpw.mods.modlauncher.util.ServiceLoaderUtils;
import net.minecraftforge.fml.loading.moddiscovery.ExplodedDirectoryLocator;
import net.minecraftforge.fml.loading.moddiscovery.ModFile;
import net.minecraftforge.forgespi.language.IModLanguageProvider;
import org.apache.maven.artifact.versioning.ArtifactVersion;
import org.apache.maven.artifact.versioning.DefaultArtifactVersion;
import org.apache.maven.artifact.versioning.VersionRange;
import org.slf4j.Logger;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * Artynis Rotcennoc replacement #4/8 (fmlloader-1.20.1-47.4.32.jar):
 * Discovers IModLanguageProvider services (javafml, lowcodefml, minecraft) from KnotClassLoader
 * instead of ModLauncher's PLUGIN ModuleLayer.
 */
public class LanguageLoadingProvider {
    private static final Logger LOGGER = LogUtils.getLogger();
    private final List<IModLanguageProvider> languageProviders = new ArrayList<>();
    private final ServiceLoader<IModLanguageProvider> serviceLoader;
    private final Map<String, ModLanguageWrapper> languageProviderMap = new HashMap<>();
    private List<Path> languagePaths = new ArrayList<>();

    public LanguageLoadingProvider() {
        ClassLoader cl = LanguageLoadingProvider.class.getClassLoader();
        this.serviceLoader = ServiceLoader.load(IModLanguageProvider.class, cl);
        loadLanguageProviders();
    }

    public void forEach(Consumer<IModLanguageProvider> consumer) {
        languageProviders.forEach(consumer);
    }

    public <T> Stream<T> applyForEach(Function<IModLanguageProvider, T> function) {
        return languageProviders.stream().map(function);
    }

    private void loadLanguageProviders() {
        long count = ServiceLoaderUtils.streamServiceLoader(() -> serviceLoader,
                e -> LOGGER.error("Problem with language loaders", e)).count();
        LOGGER.debug(LogMarkers.CORE, "Found {} language providers", count);
        serviceLoader.forEach(languageProviders::add);
        ImmediateWindowHandler.updateProgress("Loading language providers");
        languageProviders.forEach(lp -> {
            String name = lp.name();
            Optional<String> implVer = JarVersionLookupHandler.getImplementationVersion(lp.getClass());
            String version = implVer.orElseGet(() -> fallbackVersionFor(name));
            LOGGER.debug(LogMarkers.CORE, "Found language provider {}, version {}", name, version);
            ImmediateWindowHandler.updateProgress(name + "@" + version);
            languageProviderMap.put(name, new ModLanguageWrapper(lp, new DefaultArtifactVersion(version)));
        });
    }

    private static String fallbackVersionFor(String providerName) {
        if ("minecraft".equals(providerName)) {
            return "1.0";
        }
        VersionInfo vi = FMLLoader.versionInfo();
        if (vi != null && vi.forgeVersion() != null && !vi.forgeVersion().isBlank()) {
            return vi.forgeVersion();
        }
        return "47.4";
    }

    void addForgeLanguage(Path forgePath) {
        if (!languageProviderMap.containsKey("javafml")) {
            LOGGER.debug(LogMarkers.CORE, "Reloading language providers for {}", forgePath);
            languageProviders.clear();
            languageProviderMap.clear();
            serviceLoader.reload();
            loadLanguageProviders();
        } else {
            LOGGER.debug(LogMarkers.CORE, "Skipping adding forge jar - javafml is already present");
        }
    }

    public void addAdditionalLanguages(List<ModFile> modFiles) {
        if (modFiles == null || modFiles.isEmpty()) {
            return;
        }
        languageProviders.clear();
        languageProviderMap.clear();
        serviceLoader.reload();
        loadLanguageProviders();
    }

    Stream<Path> getLibraries() {
        return languagePaths.stream();
    }

    public IModLanguageProvider findLanguage(ModFile mf, String modLoader, VersionRange modLoaderVersion) {
        final String fileName = mf.getProvider() instanceof ExplodedDirectoryLocator ? "in-development" : mf.getFileName();
        final ModLanguageWrapper mlw = languageProviderMap.get(modLoader);
        if (mlw == null) {
            LOGGER.error(LogMarkers.LOADING, "Missing language {} version {} wanted by {}", modLoader, modLoaderVersion, fileName);
            throw new EarlyLoadingException(
                    "Missing language " + modLoader,
                    null,
                    Collections.singletonList(new EarlyLoadingException.ExceptionData(
                            "fml.language.missingversion", modLoader, modLoaderVersion, fileName, "null"
                    ))
            );
        }
        if (!VersionSupportMatrix.testVersionSupportMatrix(modLoaderVersion, modLoader, "languageloader",
                (s, vr) -> vr.containsVersion(mlw.getVersion()))) {
            LOGGER.error(LogMarkers.LOADING, "Missing language {} version {} wanted by {}, found {}",
                    modLoader, modLoaderVersion, fileName, mlw.getVersion());
            throw new EarlyLoadingException(
                    "Missing language " + modLoader + " version " + modLoaderVersion + " wanted by " + fileName + ", found " + mlw.getVersion(),
                    null,
                    Collections.singletonList(new EarlyLoadingException.ExceptionData(
                            "fml.language.missingversion", modLoader, modLoaderVersion, fileName, mlw.getVersion()
                    ))
            );
        }
        return mlw.getModLanguageProvider();
    }

    private static class ModLanguageWrapper {
        private final IModLanguageProvider modLanguageProvider;
        private final ArtifactVersion version;

        public ModLanguageWrapper(IModLanguageProvider modLanguageProvider, ArtifactVersion version) {
            this.modLanguageProvider = modLanguageProvider;
            this.version = version;
        }

        public ArtifactVersion getVersion() {
            return version;
        }

        public IModLanguageProvider getModLanguageProvider() {
            return modLanguageProvider;
        }
    }
}
