package io.github.lijiahua1024.rotcennoc.kernel.mod;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.kernel.cache.CacheStamp;
import io.github.lijiahua1024.rotcennoc.kernel.fml.ZipSecureJar;
import io.github.lijiahua1024.rotcennoc.kernel.remap.ForgeModRemapper;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.loading.EarlyLoadingException;
import net.minecraftforge.fml.loading.FMLLoader;
import net.minecraftforge.fml.loading.LanguageLoadingProvider;
import net.minecraftforge.fml.loading.LoadingModList;
import net.minecraftforge.fml.loading.ModSorter;
import net.minecraftforge.fml.loading.moddiscovery.InvalidModFileException;
import net.minecraftforge.fml.loading.moddiscovery.ModFile;
import net.minecraftforge.fml.loading.moddiscovery.ModFileInfo;
import net.minecraftforge.fml.loading.moddiscovery.ModFileParser;
import net.minecraftforge.fml.loading.moddiscovery.ModInfo;
import net.minecraftforge.forgespi.language.IModFileInfo;
import net.minecraftforge.forgespi.language.IModInfo;
import net.minecraftforge.forgespi.locating.IModFile;
import net.minecraftforge.forgespi.locating.IModProvider;
import net.minecraftforge.forgespi.locating.ModFileLoadingException;
import org.apache.maven.artifact.versioning.ArtifactVersion;
import org.apache.maven.artifact.versioning.DefaultArtifactVersion;
import org.apache.maven.artifact.versioning.InvalidVersionSpecificationException;
import org.apache.maven.artifact.versioning.VersionRange;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.ClassNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.Consumer;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Discovers external Forge 1.20.1 mod jars from the Fabric mods/ directory (plus recursive
 * META-INF/jarjar/metadata.json embedded jars), skips dual-loader Fabric+Forge jars per Task 07
 * rules, filters clientSideOnly mods on dedicated servers identically to Forge's ModDiscoverer,
 * validates language loaders and dependencies via Forge's real ModSorter, and extracts AT/coremod/
 * Mixin declarations for downstream pre-Mixin patching and remapping.
 */
public final class ForgeModDiscoverer {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-mod-discoverer");
    private static final String JARJAR_METADATA_PATH = "META-INF/jarjar/metadata.json";
    private static final String MIXIN_CONNECTOR_SERVICE = "META-INF/services/org.spongepowered.asm.mixin.connect.IMixinConnector";

    public record AccessTransformerSource(String modId, String sourcePath, String content) {}

    public record MixinConfigDecl(String modId, String configPath, String jarSha256) {
        public MixinConfigDecl(String modId, String configPath) {
            this(modId, configPath, null);
        }
    }

    public record ExternalModEntry(
            Path originalJarPath,
            String jarSha256,
            String primaryModId,
            List<String> modIds,
            IModFile.Type fileType,
            boolean embedded,
            List<AccessTransformerSource> accessTransformers,
            boolean hasCoreMods,
            List<String> mixinConfigs,
            List<String> mixinConnectors
    ) {}

    public record DiscoveryResult(
            boolean hasErrors,
            LoadingModList sortedOrErrorList,
            List<IModFile> brokenFiles,
            List<ExternalModEntry> sortedExternalMods,
            List<ExternalModEntry> gameLibraries,
            List<ExternalModEntry> languageProviders,
            List<String> skippedFabricOrDualJars,
            List<String> skippedClientOnlyJars
    ) {}

    private record JarInspect(
            Path path,
            String sha256,
            boolean hasFabricModJson,
            boolean hasModsToml,
            String fmlModType,
            boolean hasJarJar,
            boolean hasCoreMods,
            List<String> mixinConfigs,
            List<String> mixinConnectors
    ) {
        boolean isForgeCandidate(boolean embedded) {
            if (!embedded && hasFabricModJson) return false;
            if (hasModsToml) return true;
            if (fmlModType != null && !fmlModType.isBlank()) return true;
            return embedded;
        }
    }

    private record JijCandidate(
            String coord,
            String ownerLabel,
            VersionRange requestedRange,
            ArtifactVersion artifactVersion,
            String entryPath,
            boolean obfuscated,
            byte[] jarBytes,
            String sha256
    ) {}

    private ForgeModDiscoverer() {}

    public static DiscoveryResult discover(
            Path gameDir,
            Dist dist,
            ModFile mcModFile,
            ModFile forgeModFile,
            LanguageLoadingProvider languageProvider,
            Consumer<Path> addLanguageJarToClasspath
    ) throws IOException {
        return discoverWithLanguageInstaller(
                gameDir,
                dist,
                mcModFile,
                forgeModFile,
                languageProvider,
                entry -> addLanguageJarToClasspath.accept(entry.originalJarPath())
        );
    }

    public static DiscoveryResult discoverWithLanguageInstaller(
            Path gameDir,
            Dist dist,
            ModFile mcModFile,
            ModFile forgeModFile,
            LanguageLoadingProvider languageProvider,
            Consumer<ExternalModEntry> installLanguageProviderEntry
    ) throws IOException {
        return discoverWithLanguageInstaller(
                gameDir, dist, mcModFile, forgeModFile, languageProvider,
                installLanguageProviderEntry, null
        );
    }

    public static DiscoveryResult discoverWithLanguageInstaller(
            Path gameDir,
            Dist dist,
            ModFile mcModFile,
            ModFile forgeModFile,
            LanguageLoadingProvider languageProvider,
            Consumer<ExternalModEntry> installLanguageProviderEntry,
            Consumer<List<Path>> prepareAllCandidateJars
    ) throws IOException {
        List<Path> scanJars = collectCandidateJarPaths(gameDir);
        List<String> skippedFabricOrDual = new ArrayList<>();
        List<String> skippedClientOnly = new ArrayList<>();
        List<IModFile> brokenFiles = new ArrayList<>();
        List<EarlyLoadingException.ExceptionData> discoveryErrors = new ArrayList<>();

        List<ZipSecureJar> tempOpenJars = new ArrayList<>();
        Map<Path, ModFile> rawModFilesByPath = new LinkedHashMap<>();
        Map<Path, JarInspect> inspectByPath = new LinkedHashMap<>();
        List<JarInspect> retainedTopForgeJars = new ArrayList<>();
        List<ExternalModEntry> langProviderEntries = new ArrayList<>();
        List<ExternalModEntry> gameLibraryEntries = new ArrayList<>();
        Set<String> seenJijHashes = new LinkedHashSet<>();

        try {
            // 1. Scan top-level jars in mods/ (skip dual Fabric+Forge jars and non-Forge jars)
            for (Path jarPath : scanJars) {
                JarInspect info;
                try {
                    info = inspectJar(jarPath);
                } catch (IOException | RuntimeException ex) {
                    LOGGER.error("Corrupt or unreadable jar {} in mods/: {}", jarPath.getFileName(), ex.toString());
                    discoveryErrors.add(new EarlyLoadingException.ExceptionData(
                            "fml.modloading.brokenfile", jarPath.getFileName().toString()
                    ));
                    continue;
                }
                if (info.hasFabricModJson()) {
                    skippedFabricOrDual.add(jarPath.getFileName().toString());
                    if (info.hasModsToml()) {
                        LOGGER.info("Skipping dual Fabric+Forge jar {} (handled by Fabric Loader)", jarPath.getFileName());
                    }
                    continue;
                }
                if (!info.isForgeCandidate(false)) {
                    continue;
                }

                if (info.hasModsToml()) {
                    ModFile mf = tryCreateModFile(jarPath, false, tempOpenJars, brokenFiles, discoveryErrors);
                    if (mf == null) {
                        continue;
                    }
                    if (dist == Dist.DEDICATED_SERVER && isClientSideOnly(mf)) {
                        LOGGER.warn("Skipping client-side-only Forge mod {} on dedicated server", jarPath.getFileName());
                        skippedClientOnly.add(jarPath.getFileName().toString());
                        continue;
                    }
                    rawModFilesByPath.put(jarPath, mf);
                    inspectByPath.put(jarPath, info);
                    retainedTopForgeJars.add(info);
                } else {
                    // Non-mods.toml jar with explicit FMLModType (LANGPROVIDER / GAMELIBRARY / LIBRARY)
                    IModFile.Type type = parseFmlModType(info.fmlModType());
                    if (type == IModFile.Type.MOD) {
                        LOGGER.warn("Skipping jar {} declaring FMLModType=MOD without META-INF/mods.toml",
                                jarPath.getFileName());
                        continue;
                    }
                    ExternalModEntry entry;
                    try {
                        entry = buildNonModEntry(info, type, false);
                    } catch (IOException | RuntimeException ex) {
                        LOGGER.error("Corrupt or unreadable library jar {}: {}", jarPath.getFileName(), ex.toString());
                        discoveryErrors.add(new EarlyLoadingException.ExceptionData(
                                "fml.modloading.brokenfile", jarPath.getFileName().toString()
                        ));
                        continue;
                    }
                    if (type == IModFile.Type.LANGPROVIDER) {
                        langProviderEntries.add(entry);
                    } else {
                        gameLibraryEntries.add(entry);
                    }
                    retainedTopForgeJars.add(info);
                }
            }

            // 2. Recursively extract & resolve Jar-in-Jar (META-INF/jarjar/metadata.json)
            List<Path> selectedJijJars = extractAndSelectJarInJar(
                    retainedTopForgeJars,
                    KernelConfig.remappedCacheDir().resolve("jij"),
                    discoveryErrors,
                    seenJijHashes
            );

            for (Path jijPath : selectedJijJars) {
                JarInspect info;
                try {
                    info = inspectJar(jijPath);
                } catch (IOException | RuntimeException ex) {
                    LOGGER.error("Corrupt or unreadable embedded Jar-in-Jar {}: {}", jijPath.getFileName(), ex.toString());
                    discoveryErrors.add(new EarlyLoadingException.ExceptionData(
                            "fml.modloading.brokenfile", jijPath.getFileName().toString()
                    ));
                    continue;
                }
                if (info.hasModsToml()) {
                    ModFile mf = tryCreateModFile(jijPath, true, tempOpenJars, brokenFiles, discoveryErrors);
                    if (mf == null) {
                        continue;
                    }
                    if (dist == Dist.DEDICATED_SERVER && isClientSideOnly(mf)) {
                        LOGGER.warn("Skipping client-side-only embedded Forge mod {} on dedicated server", jijPath.getFileName());
                        skippedClientOnly.add(jijPath.getFileName().toString());
                        continue;
                    }
                    rawModFilesByPath.put(jijPath, mf);
                    inspectByPath.put(jijPath, info);
                } else {
                    IModFile.Type type = parseFmlModType(info.fmlModType());
                    if (type == IModFile.Type.MOD) {
                        type = IModFile.Type.GAMELIBRARY;
                    }
                    ExternalModEntry entry;
                    try {
                        entry = buildNonModEntry(info, type, true);
                    } catch (IOException | RuntimeException ex) {
                        LOGGER.error("Corrupt or unreadable embedded library {}: {}", jijPath.getFileName(), ex.toString());
                        discoveryErrors.add(new EarlyLoadingException.ExceptionData(
                                "fml.modloading.brokenfile", jijPath.getFileName().toString()
                        ));
                        continue;
                    }
                    if (type == IModFile.Type.LANGPROVIDER) {
                        langProviderEntries.add(entry);
                    } else {
                        gameLibraryEntries.add(entry);
                    }
                }
            }

            if (!langProviderEntries.isEmpty()) {
                if (prepareAllCandidateJars != null) {
                    List<Path> allCandidateJars = new ArrayList<>(retainedTopForgeJars.size() + selectedJijJars.size());
                    for (JarInspect ji : retainedTopForgeJars) {
                        allCandidateJars.add(ji.path());
                    }
                    allCandidateJars.addAll(selectedJijJars);
                    prepareAllCandidateJars.accept(allCandidateJars);
                }
                List<ExternalModEntry> orderedPreLangEntries =
                        collectAndOrderPreLanguageEntries(langProviderEntries, gameLibraryEntries);
                for (ExternalModEntry earlyEntry : orderedPreLangEntries) {
                    installLanguageProviderEntry.accept(earlyEntry);
                }
                languageProvider.addAdditionalLanguages(List.of(forgeModFile));
                LOGGER.info("Reloaded FML LanguageLoadingProvider after installing {} pre-language jar(s) ({} LANGPROVIDER)",
                        orderedPreLangEntries.size(), langProviderEntries.size());
            }

            // 3. Validate candidate MOD files (identifyMods + identifyLanguage) identically to ModValidator
            List<ModFile> candidateModFiles = new ArrayList<>();
            candidateModFiles.add(mcModFile);
            candidateModFiles.add(forgeModFile);

            for (Map.Entry<Path, ModFile> e : rawModFilesByPath.entrySet()) {
                ModFile mf = e.getValue();
                boolean validMods;
                try {
                    validMods = mf.identifyMods();
                } catch (ModFileLoadingException ex) {
                    LOGGER.error("Invalid Forge mod file {}: {}", mf.getFileName(), ex.getMessage());
                    brokenFiles.add(mf);
                    continue;
                }
                if (!validMods) {
                    LOGGER.warn("File {} has been ignored - identifyMods returned false", mf.getFileName());
                    brokenFiles.add(mf);
                    continue;
                }
                try {
                    mf.identifyLanguage();
                } catch (EarlyLoadingException ele) {
                    LOGGER.error("Failed to identify language loader for {}: {}", mf.getFileName(), ele.getMessage());
                    discoveryErrors.addAll(ele.getAllData());
                    continue;
                }
                candidateModFiles.add(mf);
            }

            // 4. Sort and validate dependencies & version ranges via Forge's real ModSorter
            LoadingModList sortedList = ModSorter.sort(candidateModFiles, discoveryErrors);
            boolean hasErrors = !sortedList.getErrors().isEmpty();

            if (hasErrors) {
                // Ensure both system mods [minecraft, forge] remain present in the error LoadingModList
                // (ModSorter.detectSystemMods only recognizes MinecraftLocator.class for FML-System-Mods)
                EarlyLoadingException combined = combineErrors(sortedList.getErrors());
                List<ModFile> sysFiles = List.of(mcModFile, forgeModFile);
                List<ModInfo> sysInfos = new ArrayList<>();
                for (ModFile sf : sysFiles) {
                    for (IModInfo mi : sf.getModInfos()) {
                        sysInfos.add((ModInfo) mi);
                    }
                }
                LoadingModList errorList = LoadingModList.of(sysFiles, sysInfos, combined);
                errorList.setBrokenFiles(brokenFiles);
                LOGGER.error("Forge mod discovery/dependency validation failed with {} error(s); suppressing external mods so FML reports errors identically to real Forge",
                        sortedList.getErrors().size());
                return new DiscoveryResult(
                        true,
                        errorList,
                        Collections.unmodifiableList(brokenFiles),
                        List.of(),
                        List.of(),
                        List.of(),
                        Collections.unmodifiableList(skippedFabricOrDual),
                        Collections.unmodifiableList(skippedClientOnly)
                );
            }

            // 5. Extract ordered external mod entries (preserving ModSorter's exact topological order)
            Set<Path> embeddedPaths = new LinkedHashSet<>(selectedJijJars);
            List<ExternalModEntry> sortedExternal = new ArrayList<>();
            for (ModFileInfo mfi : sortedList.getModFiles()) {
                ModFile mf = mfi.getFile();
                if (mf == mcModFile || mf == forgeModFile) {
                    continue;
                }
                Path path = mf.getFilePath();
                JarInspect info = inspectByPath.get(path);
                if (info == null) {
                    continue;
                }
                List<String> modIds = mf.getModInfos().stream().map(IModInfo::getModId).toList();
                String primaryId = modIds.isEmpty() ? mfi.moduleName() : modIds.get(0);
                List<AccessTransformerSource> ats = readAccessTransformers(mf, primaryId);
                sortedExternal.add(new ExternalModEntry(
                        path,
                        info.sha256(),
                        primaryId,
                        modIds,
                        mf.getType(),
                        embeddedPaths.contains(path),
                        ats,
                        info.hasCoreMods(),
                        info.mixinConfigs(),
                        info.mixinConnectors()
                ));
            }

            sortedList.setBrokenFiles(brokenFiles);
            LOGGER.info("Discovered {} external Forge mod(s) {}, {} game library jar(s), {} lang provider(s) (skipped {} Fabric/dual, {} client-only)",
                    sortedExternal.size(),
                    sortedExternal.stream().map(ExternalModEntry::primaryModId).toList(),
                    gameLibraryEntries.size(),
                    langProviderEntries.size(),
                    skippedFabricOrDual.size(),
                    skippedClientOnly.size());

            return new DiscoveryResult(
                    false,
                    sortedList,
                    Collections.unmodifiableList(brokenFiles),
                    Collections.unmodifiableList(sortedExternal),
                    Collections.unmodifiableList(gameLibraryEntries),
                    Collections.unmodifiableList(langProviderEntries),
                    Collections.unmodifiableList(skippedFabricOrDual),
                    Collections.unmodifiableList(skippedClientOnly)
            );
        } finally {
            for (ZipSecureJar sj : tempOpenJars) {
                try {
                    sj.close();
                } catch (IOException e) {
                    LOGGER.warn("Failed to close temporary ZipSecureJar {}: {}", sj.getPrimaryPath(), e.toString());
                }
            }
        }
    }

    private static List<ExternalModEntry> collectAndOrderPreLanguageEntries(
            List<ExternalModEntry> langProviders,
            List<ExternalModEntry> gameLibraries
    ) throws IOException {
        Map<String, List<Integer>> libOwnersByClass = new HashMap<>();
        for (int i = 0; i < gameLibraries.size(); i++) {
            for (String internal : collectDefinedInternalClasses(gameLibraries.get(i).originalJarPath())) {
                libOwnersByClass.computeIfAbsent(internal, k -> new ArrayList<>()).add(i);
            }
        }

        Set<Path> selectedPaths = new LinkedHashSet<>();
        Deque<ExternalModEntry> workQueue = new ArrayDeque<>();
        for (ExternalModEntry lib : gameLibraries) {
            if (lib.fileType() == IModFile.Type.LIBRARY && selectedPaths.add(lib.originalJarPath())) {
                workQueue.add(lib);
            }
        }
        for (ExternalModEntry lp : langProviders) {
            if (selectedPaths.add(lp.originalJarPath())) {
                workQueue.add(lp);
            }
        }

        while (!workQueue.isEmpty()) {
            ExternalModEntry cur = workQueue.poll();
            if (libOwnersByClass.isEmpty()) {
                continue;
            }
            for (String refInternal : collectReferencedInternalClasses(cur.originalJarPath())) {
                List<Integer> owners = libOwnersByClass.get(refInternal);
                if (owners == null) continue;
                for (int ownerIdx : owners) {
                    ExternalModEntry depLib = gameLibraries.get(ownerIdx);
                    if (selectedPaths.add(depLib.originalJarPath())) {
                        workQueue.add(depLib);
                    }
                }
            }
        }

        List<ExternalModEntry> combined = new ArrayList<>();
        for (ExternalModEntry lib : gameLibraries) {
            if (selectedPaths.contains(lib.originalJarPath())) {
                combined.add(lib);
            }
        }
        combined.addAll(langProviders);
        return sortEntriesByRawClassHierarchy(combined);
    }

    private static Set<String> collectDefinedInternalClasses(Path jarPath) throws IOException {
        Set<String> defined = new LinkedHashSet<>();
        if (jarPath == null || !Files.isRegularFile(jarPath)) return defined;
        try (ZipFile zf = new ZipFile(jarPath.toFile())) {
            boolean multiRelease = ForgeModRemapper.isMultiReleaseZip(zf);
            int runtimeFeature = Runtime.version().feature();
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (ze.isDirectory()) continue;
                String name = ze.getName();
                if (!name.endsWith(".class") || name.equals("module-info.class") || name.endsWith("/module-info.class")) {
                    continue;
                }
                String logicalName = name;
                if (name.startsWith("META-INF/")) {
                    if (!multiRelease) continue;
                    int mrVer = ForgeModRemapper.extractMultiReleaseVersion(name);
                    if (mrVer < 9 || mrVer > runtimeFeature) continue;
                    String mrPrefix = ForgeModRemapper.extractMultiReleasePrefix(name);
                    if (mrPrefix.isEmpty()) continue;
                    logicalName = name.substring(mrPrefix.length());
                }
                defined.add(logicalName.substring(0, logicalName.length() - 6));
            }
        }
        return defined;
    }

    private static Set<String> collectReferencedInternalClasses(Path jarPath) throws IOException {
        Set<String> referenced = new HashSet<>();
        if (jarPath == null || !Files.isRegularFile(jarPath)) return referenced;
        Remapper collector = new Remapper() {
            @Override
            public String map(String internalName) {
                if (internalName != null) {
                    referenced.add(internalName);
                }
                return internalName;
            }
        };
        try (ZipFile zf = new ZipFile(jarPath.toFile())) {
            boolean multiRelease = ForgeModRemapper.isMultiReleaseZip(zf);
            int runtimeFeature = Runtime.version().feature();
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (ze.isDirectory()) continue;
                String name = ze.getName();
                if (!name.endsWith(".class") || name.equals("module-info.class") || name.endsWith("/module-info.class")) {
                    continue;
                }
                if (name.startsWith("META-INF/")) {
                    if (!multiRelease) continue;
                    int mrVer = ForgeModRemapper.extractMultiReleaseVersion(name);
                    if (mrVer < 9 || mrVer > runtimeFeature) continue;
                    if (ForgeModRemapper.extractMultiReleasePrefix(name).isEmpty()) continue;
                }
                try (InputStream is = zf.getInputStream(ze)) {
                    new ClassReader(is).accept(
                            new ClassRemapper(new ClassNode(), collector),
                            ClassReader.SKIP_FRAMES | ClassReader.SKIP_DEBUG
                    );
                }
            }
        }
        return referenced;
    }

    private static List<ExternalModEntry> sortEntriesByRawClassHierarchy(List<ExternalModEntry> entries) throws IOException {
        if (entries == null || entries.size() <= 1) {
            return entries != null ? entries : List.of();
        }
        int n = entries.size();
        Map<String, Integer> ownerByClass = new HashMap<>();
        List<Map<String, String>> supersPerJar = new ArrayList<>(n);
        List<Map<String, List<String>>> itfsPerJar = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            Map<String, String> sup = new HashMap<>();
            Map<String, List<String>> itfs = new HashMap<>();
            ForgeModRemapper.collectHierarchyFromJar(entries.get(i).originalJarPath(), null, sup, null, itfs);
            supersPerJar.add(sup);
            itfsPerJar.add(itfs);
            for (String cls : collectDefinedInternalClasses(entries.get(i).originalJarPath())) {
                ownerByClass.putIfAbsent(cls, i);
            }
            for (String cls : itfs.keySet()) {
                ownerByClass.putIfAbsent(cls, i);
            }
            for (String cls : sup.keySet()) {
                ownerByClass.putIfAbsent(cls, i);
            }
        }
        List<Set<Integer>> dependents = new ArrayList<>(n);
        int[] indegree = new int[n];
        for (int i = 0; i < n; i++) {
            dependents.add(new LinkedHashSet<>());
        }
        for (int i = 0; i < n; i++) {
            Set<Integer> parents = new LinkedHashSet<>();
            for (String sup : supersPerJar.get(i).values()) {
                Integer owner = ownerByClass.get(sup);
                if (owner != null && owner != i) {
                    parents.add(owner);
                }
            }
            for (List<String> itfList : itfsPerJar.get(i).values()) {
                for (String itf : itfList) {
                    Integer owner = ownerByClass.get(itf);
                    if (owner != null && owner != i) {
                        parents.add(owner);
                    }
                }
            }
            for (int p : parents) {
                if (dependents.get(p).add(i)) {
                    indegree[i]++;
                }
            }
        }
        // Also add callee-before-caller edges for non-inheritance bytecode references across
        // pre-language jars while preserving inheritance parent-before-child priority (cycle-free).
        for (int i = 0; i < n; i++) {
            Set<Integer> callees = new LinkedHashSet<>();
            for (String refInternal : collectReferencedInternalClasses(entries.get(i).originalJarPath())) {
                Integer refOwner = ownerByClass.get(refInternal);
                if (refOwner != null && refOwner != i) {
                    callees.add(refOwner);
                }
            }
            for (int callee : callees) {
                if (!canReachJar(dependents, i, callee, n) && dependents.get(callee).add(i)) {
                    indegree[i]++;
                }
            }
        }
        PriorityQueue<Integer> ready = new PriorityQueue<>(
                Comparator.comparingInt((Integer idx) -> preLangInstallTypeRank(entries.get(idx).fileType()))
                        .thenComparingInt(Integer::intValue)
        );
        for (int i = 0; i < n; i++) {
            if (indegree[i] == 0) {
                ready.add(i);
            }
        }
        List<ExternalModEntry> ordered = new ArrayList<>(n);
        boolean[] emitted = new boolean[n];
        while (!ready.isEmpty()) {
            int cur = ready.poll();
            emitted[cur] = true;
            ordered.add(entries.get(cur));
            for (int dep : dependents.get(cur)) {
                if (--indegree[dep] == 0) {
                    ready.add(dep);
                }
            }
        }
        for (int i = 0; i < n; i++) {
            if (!emitted[i]) {
                ordered.add(entries.get(i));
            }
        }
        return ordered;
    }

    private static boolean canReachJar(List<Set<Integer>> dependents, int from, int target, int n) {
        if (from == target) return true;
        boolean[] seen = new boolean[n];
        Deque<Integer> q = new ArrayDeque<>();
        q.add(from);
        seen[from] = true;
        while (!q.isEmpty()) {
            int cur = q.poll();
            for (int nxt : dependents.get(cur)) {
                if (nxt == target) return true;
                if (!seen[nxt]) {
                    seen[nxt] = true;
                    q.add(nxt);
                }
            }
        }
        return false;
    }

    private static int preLangInstallTypeRank(IModFile.Type type) {
        if (type == IModFile.Type.LIBRARY) return 0;
        if (type == IModFile.Type.GAMELIBRARY) return 1;
        if (type == IModFile.Type.LANGPROVIDER) return 2;
        return 3;
    }

    private static List<Path> collectCandidateJarPaths(Path gameDir) throws IOException {
        List<Path> jars = new ArrayList<>();
        Set<Path> seen = new LinkedHashSet<>();

        Path modsDir = gameDir.resolve("mods");
        if (Files.isDirectory(modsDir)) {
            try (Stream<Path> s = Files.list(modsDir)) {
                s.filter(Files::isRegularFile)
                        .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar"))
                        .sorted(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)))
                        .forEach(p -> {
                            Path norm = p.toAbsolutePath().normalize();
                            if (seen.add(norm)) jars.add(norm);
                        });
            }
        }

        String extraProp = System.getProperty("artynis.extraForgeMods", "").trim();
        if (!extraProp.isEmpty()) {
            for (String raw : extraProp.split(java.io.File.pathSeparator)) {
                if (raw.isBlank()) continue;
                Path p = Path.of(raw.trim()).toAbsolutePath().normalize();
                if (Files.isRegularFile(p) && seen.add(p)) {
                    jars.add(p);
                }
            }
        }
        return jars;
    }

    private static JarInspect inspectJar(Path jarPath) throws IOException {
        String sha256 = sha256File(jarPath);
        boolean hasFabric = false;
        boolean hasModsToml = false;
        boolean hasJarJar = false;
        boolean hasCoreMods = false;
        String fmlModType = null;
        List<String> mixinConfigs = new ArrayList<>();
        List<String> mixinConnectors = new ArrayList<>();

        try (ZipFile zf = new ZipFile(jarPath.toFile())) {
            hasFabric = zf.getEntry("fabric.mod.json") != null;
            hasModsToml = zf.getEntry("META-INF/mods.toml") != null;
            hasJarJar = zf.getEntry(JARJAR_METADATA_PATH) != null;
            hasCoreMods = zf.getEntry("META-INF/coremods.json") != null;

            ZipEntry mfEntry = zf.getEntry(JarFile.MANIFEST_NAME);
            if (mfEntry != null) {
                try (InputStream is = zf.getInputStream(mfEntry)) {
                    Manifest mf = new Manifest(is);
                    Attributes main = mf.getMainAttributes();
                    fmlModType = main.getValue("FMLModType");
                    String mcVal = main.getValue("MixinConfigs");
                    if (mcVal != null && !mcVal.isBlank()) {
                        for (String tok : mcVal.split(",")) {
                            String trimmed = tok.trim();
                            if (!trimmed.isEmpty() && !mixinConfigs.contains(trimmed)) {
                                mixinConfigs.add(trimmed);
                            }
                        }
                    }
                    String connVal = main.getValue("MixinConnector");
                    if (connVal != null && !connVal.isBlank()) {
                        for (String tok : connVal.split(",")) {
                            String trimmed = tok.trim();
                            if (!trimmed.isEmpty() && !mixinConnectors.contains(trimmed)) {
                                mixinConnectors.add(trimmed);
                            }
                        }
                    }
                }
            }

            ZipEntry connSvc = zf.getEntry(MIXIN_CONNECTOR_SERVICE);
            if (connSvc != null) {
                try (InputStream is = zf.getInputStream(connSvc)) {
                    String text = new String(is.readAllBytes(), StandardCharsets.UTF_8);
                    for (String line : text.split("\\R")) {
                        int hash = line.indexOf('#');
                        String clean = (hash >= 0 ? line.substring(0, hash) : line).trim();
                        if (!clean.isEmpty() && !mixinConnectors.contains(clean)) {
                            mixinConnectors.add(clean);
                        }
                    }
                }
            }
        }
        return new JarInspect(
                jarPath, sha256, hasFabric, hasModsToml, fmlModType, hasJarJar, hasCoreMods,
                Collections.unmodifiableList(mixinConfigs),
                Collections.unmodifiableList(mixinConnectors)
        );
    }

    private static ModFile tryCreateModFile(
            Path jarPath,
            boolean embedded,
            List<ZipSecureJar> tempOpenJars,
            List<IModFile> brokenFiles,
            List<EarlyLoadingException.ExceptionData> discoveryErrors
    ) {
        String modNameHint = sanitizeModuleHint(jarPath.getFileName().toString());
        try {
            ZipSecureJar sj = ZipSecureJar.from(jarPath, modNameHint);
            tempOpenJars.add(sj);
            return new ModFile(sj, new RawInspectionModProvider(embedded ? "jij" : "mods"), ModFileParser::modsTomlParser);
        } catch (InvalidModFileException imfe) {
            LOGGER.error("Invalid mods.toml in {}: {}", jarPath.getFileName(), imfe.getMessage());
            if (imfe.getBrokenFile() != null && imfe.getBrokenFile().getFile() != null) {
                brokenFiles.add(imfe.getBrokenFile().getFile());
            }
            discoveryErrors.add(new EarlyLoadingException.ExceptionData("fml.modloading.brokenfile", jarPath.getFileName().toString()));
            return null;
        } catch (ModFileLoadingException mfle) {
            LOGGER.error("Corrupt or unreadable mods.toml in {}: {}", jarPath.getFileName(), mfle.getMessage());
            discoveryErrors.add(new EarlyLoadingException.ExceptionData("fml.modloading.brokenfile", jarPath.getFileName().toString()));
            return null;
        } catch (RuntimeException ex) {
            LOGGER.error("Corrupt or unreadable Forge mod jar {}: {}", jarPath.getFileName(), ex.toString());
            discoveryErrors.add(new EarlyLoadingException.ExceptionData("fml.modloading.brokenfile", jarPath.getFileName().toString()));
            return null;
        }
    }

    private static boolean isClientSideOnly(ModFile mf) {
        IModFileInfo info = mf.getModFileInfo();
        if (info == null) return false;
        Object prop = info.getFileProperties().get(ModFileInfo.CLIENT_SIDE_ONLY_PROP);
        return Boolean.TRUE.equals(prop);
    }

    private static IModFile.Type parseFmlModType(String raw) {
        if (raw == null || raw.isBlank()) return IModFile.Type.GAMELIBRARY;
        try {
            return IModFile.Type.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return IModFile.Type.GAMELIBRARY;
        }
    }

    private static ExternalModEntry buildNonModEntry(JarInspect info, IModFile.Type type, boolean embedded) throws IOException {
        String baseName = sanitizeModuleHint(info.path().getFileName().toString());
        List<AccessTransformerSource> ats = new ArrayList<>();
        try (ZipFile zf = new ZipFile(info.path().toFile())) {
            ZipEntry atEntry = zf.getEntry("META-INF/accesstransformer.cfg");
            if (atEntry != null) {
                try (InputStream is = zf.getInputStream(atEntry)) {
                    ats.add(new AccessTransformerSource(baseName, "META-INF/accesstransformer.cfg",
                            new String(is.readAllBytes(), StandardCharsets.UTF_8)));
                }
            }
        }
        return new ExternalModEntry(
                info.path(),
                info.sha256(),
                baseName,
                List.of(),
                type,
                embedded,
                Collections.unmodifiableList(ats),
                info.hasCoreMods(),
                info.mixinConfigs(),
                info.mixinConnectors()
        );
    }

    private static List<AccessTransformerSource> readAccessTransformers(ModFile mf, String modId) throws IOException {
        List<AccessTransformerSource> out = new ArrayList<>();
        for (Path atPath : mf.getAccessTransformers()) {
            if (atPath != null && Files.isRegularFile(atPath)) {
                String content = Files.readString(atPath, StandardCharsets.UTF_8);
                out.add(new AccessTransformerSource(modId, atPath.toString(), content));
            }
        }
        return Collections.unmodifiableList(out);
    }

    /**
     * Recursively scans META-INF/jarjar/metadata.json from all retained Forge jars, resolves
     * versions per group:artifact using Maven VersionRange rules, and extracts selected jars
     * into content-hashed cache paths.
     */
    private static List<Path> extractAndSelectJarInJar(
            List<JarInspect> rootJars,
            Path jijCacheDir,
            List<EarlyLoadingException.ExceptionData> discoveryErrors,
            Set<String> seenHashes
    ) throws IOException {
        Map<String, List<JijCandidate>> candidatesByCoord = new LinkedHashMap<>();
        Deque<Path> queue = new ArrayDeque<>();
        for (JarInspect ji : rootJars) {
            if (ji.hasJarJar()) {
                queue.add(ji.path());
            }
        }
        Set<String> scannedContainerHashes = new LinkedHashSet<>();

        while (!queue.isEmpty()) {
            Path container = queue.poll();
            try {
                String containerHash = sha256File(container);
                if (!scannedContainerHashes.add(containerHash)) continue;

                List<JijCandidate> found = readJarJarEntries(container);
                for (JijCandidate cand : found) {
                    candidatesByCoord.computeIfAbsent(cand.coord(), k -> new ArrayList<>()).add(cand);
                    // Check if the embedded jar itself contains nested Jar-in-Jar metadata
                    Path extracted = writeCachedJijJar(jijCacheDir, cand);
                    if (hasEntry(extracted, JARJAR_METADATA_PATH)) {
                        queue.add(extracted);
                    }
                }
            } catch (IOException | RuntimeException ex) {
                LOGGER.error("Malformed or unreadable Jar-in-Jar container {}: {}", container.getFileName(), ex.toString());
                discoveryErrors.add(new EarlyLoadingException.ExceptionData(
                        "fml.modloading.brokenfile", container.getFileName().toString()
                ));
            }
        }

        if (candidatesByCoord.isEmpty()) {
            return List.of();
        }

        List<Path> selectedPaths = new ArrayList<>();
        for (Map.Entry<String, List<JijCandidate>> e : candidatesByCoord.entrySet()) {
            String coord = e.getKey();
            List<JijCandidate> cands = e.getValue();
            List<VersionRange> allRanges = cands.stream().map(JijCandidate::requestedRange).toList();

            // Pick highest artifactVersion satisfying all requested ranges (matching Forge JarSelector)
            List<JijCandidate> sorted = new ArrayList<>(cands);
            sorted.sort(Comparator.comparing(JijCandidate::artifactVersion).reversed());

            JijCandidate winner = null;
            for (JijCandidate cand : sorted) {
                boolean ok = true;
                for (VersionRange vr : allRanges) {
                    if (vr != null && !vr.containsVersion(cand.artifactVersion())) {
                        ok = false;
                        break;
                    }
                }
                if (ok) {
                    winner = cand;
                    break;
                }
            }

            if (winner == null) {
                String details = cands.stream()
                        .map(c -> c.ownerLabel() + " wants " + c.requestedRange() + " (bundled " + c.artifactVersion() + ")")
                        .reduce((a, b) -> a + "; " + b)
                        .orElse(coord);
                LOGGER.error("Incompatible Jar-in-Jar version ranges for {}: {}", coord, details);
                discoveryErrors.add(new EarlyLoadingException.ExceptionData(
                        "fml.modloading.brokenfile", "jarjar:" + coord + " (" + details + ")"
                ));
                continue;
            }

            if (seenHashes.add(winner.sha256())) {
                Path extracted = writeCachedJijJar(jijCacheDir, winner);
                selectedPaths.add(extracted);
                LOGGER.info("Selected Jar-in-Jar {}@{} from {} -> {}",
                        coord, winner.artifactVersion(), winner.ownerLabel(), extracted.getFileName());
            }
        }
        return selectedPaths;
    }

    private static List<JijCandidate> readJarJarEntries(Path containerJar) throws IOException {
        List<JijCandidate> out = new ArrayList<>();
        String ownerLabel = containerJar.getFileName().toString();
        try (ZipFile zf = new ZipFile(containerJar.toFile())) {
            ZipEntry metaEntry = zf.getEntry(JARJAR_METADATA_PATH);
            if (metaEntry == null) return out;
            String jsonText;
            try (InputStream is = zf.getInputStream(metaEntry)) {
                jsonText = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            }
            JsonElement parsed = JsonParser.parseString(jsonText);
            if (!parsed.isJsonObject()) {
                throw new IllegalArgumentException("META-INF/jarjar/metadata.json root must be a JSON object in " + ownerLabel);
            }
            JsonObject root = parsed.getAsJsonObject();
            if (!root.has("jars") || root.get("jars").isJsonNull()) {
                return out;
            }
            if (!root.get("jars").isJsonArray()) {
                throw new IllegalArgumentException("'jars' in META-INF/jarjar/metadata.json must be an array in " + ownerLabel);
            }
            JsonArray jars = root.getAsJsonArray("jars");

            for (JsonElement el : jars) {
                if (!el.isJsonObject()) {
                    throw new IllegalArgumentException("Non-object entry in META-INF/jarjar/metadata.json of " + ownerLabel);
                }
                JsonObject obj = el.getAsJsonObject();
                if (!obj.has("path") || !obj.get("path").isJsonPrimitive()) {
                    throw new IllegalArgumentException("Missing string 'path' in META-INF/jarjar/metadata.json of " + ownerLabel);
                }
                JsonObject idObj = obj.has("identifier") && obj.get("identifier").isJsonObject()
                        ? obj.getAsJsonObject("identifier") : null;
                JsonObject verObj = obj.has("version") && obj.get("version").isJsonObject()
                        ? obj.getAsJsonObject("version") : null;
                String rawPath = obj.get("path").getAsString().replace('\\', '/');
                while (rawPath.startsWith("/")) rawPath = rawPath.substring(1);
                if (rawPath.isEmpty()) {
                    throw new IllegalArgumentException("Blank 'path' in META-INF/jarjar/metadata.json of " + ownerLabel);
                }

                ZipEntry inner = zf.getEntry(rawPath);
                if (inner == null) {
                    LOGGER.warn("Jar-in-Jar entry {} declared in {} not found inside archive", rawPath, ownerLabel);
                    continue;
                }
                byte[] bytes;
                try (InputStream is = zf.getInputStream(inner)) {
                    bytes = is.readAllBytes();
                }

                String group = idObj != null && idObj.has("group") && idObj.get("group").isJsonPrimitive()
                        ? idObj.get("group").getAsString() : "unknown";
                String artifact = idObj != null && idObj.has("artifact") && idObj.get("artifact").isJsonPrimitive()
                        ? idObj.get("artifact").getAsString() : rawPath;
                String coord = group + ":" + artifact;

                String verStr = verObj != null && verObj.has("artifactVersion") && verObj.get("artifactVersion").isJsonPrimitive()
                        ? verObj.get("artifactVersion").getAsString() : "0.0.0";
                String rangeStr = verObj != null && verObj.has("range") && verObj.get("range").isJsonPrimitive()
                        ? verObj.get("range").getAsString() : "[" + verStr + ",)";
                boolean obfuscated = obj.has("isObfuscated") && obj.get("isObfuscated").isJsonPrimitive()
                        && obj.get("isObfuscated").getAsBoolean();

                VersionRange vr;
                try {
                    vr = VersionRange.createFromVersionSpec(rangeStr);
                } catch (InvalidVersionSpecificationException e) {
                    LOGGER.warn("Invalid Jar-in-Jar version range '{}' for {} in {}: {}", rangeStr, coord, ownerLabel, e.getMessage());
                    vr = null;
                }

                out.add(new JijCandidate(
                        coord, ownerLabel, vr, new DefaultArtifactVersion(verStr),
                        rawPath, obfuscated, bytes, sha256Bytes(bytes)
                ));
            }
        }
        return out;
    }

    private static Path writeCachedJijJar(Path jijCacheDir, JijCandidate cand) throws IOException {
        Files.createDirectories(jijCacheDir);
        String leaf = cand.entryPath().contains("/")
                ? cand.entryPath().substring(cand.entryPath().lastIndexOf('/') + 1)
                : cand.entryPath();
        String safeLeaf = leaf.replaceAll("[^a-zA-Z0-9._-]", "_");
        Path dst = jijCacheDir.resolve(cand.sha256().substring(0, 16) + "-" + safeLeaf);
        if (Files.isRegularFile(dst)
                && Files.size(dst) == cand.jarBytes().length
                && cand.sha256().equals(sha256File(dst))) {
            return dst;
        }
        Path tmp = CacheStamp.createTempSibling(dst, ".tmp");
        Files.write(tmp, cand.jarBytes());
        CacheStamp.moveAtomically(tmp, dst);
        return dst;
    }

    private static boolean hasEntry(Path jarPath, String entryName) throws IOException {
        try (ZipFile zf = new ZipFile(jarPath.toFile())) {
            return zf.getEntry(entryName) != null;
        }
    }

    private static EarlyLoadingException combineErrors(List<EarlyLoadingException> errors) {
        if (errors.size() == 1) {
            return errors.get(0);
        }
        List<EarlyLoadingException.ExceptionData> allData = new ArrayList<>();
        for (EarlyLoadingException e : errors) {
            allData.addAll(e.getAllData());
        }
        return new EarlyLoadingException("failure to validate mod list", null, allData);
    }

    public static String sha256File(Path path) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream is = Files.newInputStream(path)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = is.read(buf)) > 0) {
                    md.update(buf, 0, n);
                }
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (Exception e) {
            throw new IOException("SHA-256 failed for " + path, e);
        }
    }

    public static String sha256Bytes(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(bytes));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 failed", e);
        }
    }

    public static String sanitizeModuleHint(String fileName) {
        String base = fileName.endsWith(".jar") ? fileName.substring(0, fileName.length() - 4) : fileName;
        String clean = base.replaceAll("[^a-zA-Z0-9_]", "_").replaceAll("_+", "_");
        if (clean.isEmpty() || !Character.isJavaIdentifierStart(clean.charAt(0))) {
            clean = "mod_" + clean;
        }
        return clean;
    }

    private static final class RawInspectionModProvider implements IModProvider {
        private final String name;

        RawInspectionModProvider(String name) {
            this.name = name;
        }

        @Override public String name() { return name; }
        @Override public void scanFile(IModFile modFile, Consumer<Path> pathConsumer) {}
        @Override public void initArguments(Map<String, ?> arguments) {}
        @Override public boolean isValid(IModFile modFile) { return true; }
    }
}
