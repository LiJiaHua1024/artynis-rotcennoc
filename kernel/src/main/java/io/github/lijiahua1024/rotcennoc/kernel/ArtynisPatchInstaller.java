package io.github.lijiahua1024.rotcennoc.kernel;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.AdaptModels;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.MixinAutoAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.cache.CacheStamp;
import io.github.lijiahua1024.rotcennoc.kernel.cache.PlayerCacheProvisioner;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.VanillaFallbackManager;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisCollisionDispatch;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisFrapiBridge;
import io.github.lijiahua1024.rotcennoc.kernel.compat.CompatManager;
import io.github.lijiahua1024.rotcennoc.kernel.fml.ArtynisFmlBootstrap;
import io.github.lijiahua1024.rotcennoc.kernel.mod.ForgeModDiscoverer;
import io.github.lijiahua1024.rotcennoc.kernel.patch.AccessTransformerParser;
import io.github.lijiahua1024.rotcennoc.kernel.patch.FmlBytecodeTransforms;
import io.github.lijiahua1024.rotcennoc.kernel.patch.ForgeCoreModRunner;
import io.github.lijiahua1024.rotcennoc.kernel.patch.ForgePackageCollisionMerger;
import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchEngine;
import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchManifest;
import io.github.lijiahua1024.rotcennoc.kernel.patch.SafeClassWriter;
import io.github.lijiahua1024.rotcennoc.kernel.remap.ArtynisReflectionBridge;
import io.github.lijiahua1024.rotcennoc.kernel.remap.ForgeApiRemapper;
import io.github.lijiahua1024.rotcennoc.kernel.remap.ForgeModRemapper;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SyntheticLambdaResolver;
import io.github.lijiahua1024.rotcennoc.kernel.verify.BytecodeVerifier;
import io.github.lijiahua1024.rotcennoc.kernel.verify.CrossClassReferenceVerifier;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.ModOrigin;
import org.spongepowered.asm.mixin.extensibility.IMixinConfig;
import net.fabricmc.loader.impl.FabricLoaderImpl;
import net.fabricmc.loader.impl.game.patch.GameTransformer;
import net.fabricmc.loader.impl.launch.FabricLauncher;
import net.fabricmc.loader.impl.launch.FabricLauncherBase;
import net.minecraftforge.fml.loading.moddiscovery.ModFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.connect.IMixinConnector;
import org.spongepowered.asm.mixin.transformer.ClassInfo;
import org.spongepowered.asm.mixin.transformer.Config;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Installs transformed EventBus + Forge runtime libs + remapped Forge API, discovers & validates
 * external Forge mods (and Jar-in-Jar), applies manifest/D17/mod AT + coremod GameTransformer
 * patches before Mixin prepares ClassInfo, remaps & caches external mod jars onto KnotClassLoader,
 * finalizes FML LoadingModList + BackgroundScanHandler, and queues external mod Mixin configs for
 * registration during PreLaunch.
 */
public final class ArtynisPatchInstaller {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-installer");

    private static volatile boolean installed = false;
    private static volatile Throwable installFailure = null;
    private static volatile boolean externalMixinsRegistered = false;
    private static volatile PatchEngine installedEngine;
    private static volatile SrgToIntermediaryMapper installedMapper;
    private static volatile Map<String, byte[]> installedPatchedClasses;
    private static volatile MixinAutoAdapter installedAutoAdapter;
    private static volatile CompatManager installedCompatManager;
    private static volatile Path installedRemappedForgeUniversal;
    private static volatile Path installedRemappedAddedMc;
    private static volatile List<ForgeModDiscoverer.MixinConfigDecl> pendingExternalMixinConfigs = List.of();
    private static volatile List<ForgeModDiscoverer.MixinConfigDecl> pendingExternalMixinConnectors = List.of();

    private ArtynisPatchInstaller() {}

    /**
     * Collects the fixed set of Intermediary target method keys referenced by Artynis's own
     * {@code artynis_rotcennoc_patches.mixins.json} (D8 fixed patch config; zero third-party mods).
     * Used by {@link PatchEngine} so orphan added-lambda rebinding never alters methods or lambdas
     * already managed by handwritten conflict mixins.
     */
    private static Set<String> collectOwnPatchMixinTargets(ClassLoader cl) {
        if (cl == null) {
            return Collections.emptySet();
        }
        final String configPath = "artynis_rotcennoc_patches.mixins.json";
        URL cfgUrl = cl.getResource(configPath);
        if (cfgUrl == null) {
            return Collections.emptySet();
        }
        try (InputStream is = cfgUrl.openStream()) {
            JsonObject cfgObj = JsonParser.parseString(new String(is.readAllBytes(), StandardCharsets.UTF_8))
                    .getAsJsonObject();
            String pkg = cfgObj.has("package") && cfgObj.get("package").isJsonPrimitive()
                    ? cfgObj.get("package").getAsString().replace('.', '/') : "";

            AdaptModels.Refmap refmap = AdaptModels.Refmap.empty();
            if (cfgObj.has("refmap") && cfgObj.get("refmap").isJsonPrimitive()) {
                String rmPath = cfgObj.get("refmap").getAsString().trim();
                if (rmPath.startsWith("/")) {
                    rmPath = rmPath.substring(1);
                }
                try (InputStream ris = cl.getResourceAsStream(rmPath)) {
                    if (ris != null) {
                        refmap = AdaptModels.Refmap.parse(new String(ris.readAllBytes(), StandardCharsets.UTF_8));
                    }
                }
            }

            List<String> mixinInternals = new ArrayList<>();
            for (String key : new String[]{"mixins", "client", "server"}) {
                if (cfgObj.has(key) && cfgObj.get(key).isJsonArray()) {
                    for (JsonElement el : cfgObj.getAsJsonArray(key)) {
                        if (el.isJsonPrimitive()) {
                            String rel = el.getAsString().replace('.', '/');
                            mixinInternals.add(pkg.isEmpty() ? rel : (pkg + "/" + rel));
                        }
                    }
                }
            }

            Set<String> targets = new HashSet<>();
            for (String mixinInternal : mixinInternals) {
                try (InputStream mis = cl.getResourceAsStream(mixinInternal + ".class")) {
                    if (mis == null) continue;
                    ClassNode cn = new ClassNode();
                    new ClassReader(mis).accept(cn, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                    AnnotationNode mixinAnn = AdaptModels.findAnnotation(
                            cn.visibleAnnotations, cn.invisibleAnnotations, AdaptModels.MIXIN_DESC);
                    if (mixinAnn == null) continue;
                    List<String> targetClasses = new ArrayList<>();
                    Object val = AdaptModels.getAnnValue(mixinAnn, "value");
                    if (val instanceof List<?> list) {
                        for (Object o : list) {
                            if (o instanceof Type t && t.getSort() == Type.OBJECT) {
                                targetClasses.add(t.getInternalName());
                            }
                        }
                    }
                    Object tNames = AdaptModels.getAnnValue(mixinAnn, "targets");
                    if (tNames instanceof List<?> list) {
                        for (Object o : list) {
                            String raw = String.valueOf(o).replace('.', '/');
                            String mapped = refmap.remap(mixinInternal, raw);
                            if (mapped.startsWith("L") && mapped.endsWith(";")) {
                                mapped = mapped.substring(1, mapped.length() - 1);
                            }
                            targetClasses.add(mapped.replace('.', '/'));
                        }
                    }
                    if (targetClasses.isEmpty() || cn.methods == null) continue;

                    for (MethodNode mn : cn.methods) {
                        for (AnnotationNode ann : AdaptModels.allAnnotations(mn)) {
                            if (!AdaptModels.MIXIN_ANNS.containsKey(ann.desc)) {
                                continue;
                            }
                            Boolean remapFlag = (Boolean) AdaptModels.getAnnValue(ann, "remap");
                            boolean doRemap = remapFlag == null || remapFlag;
                            Object mObj = AdaptModels.getAnnValue(ann, "method");
                            List<String> rawMethods = new ArrayList<>();
                            if (mObj instanceof String s) {
                                rawMethods.add(s);
                            } else if (mObj instanceof List<?> list) {
                                for (Object o : list) rawMethods.add(String.valueOf(o));
                            } else if (AdaptModels.OVERWRITE_DESC.equals(ann.desc)) {
                                rawMethods.add(mn.name + mn.desc);
                            }
                            for (String rawMethod : rawMethods) {
                                String mapped = doRemap ? refmap.remap(mixinInternal, rawMethod) : rawMethod;
                                AdaptModels.TargetMember tm = AdaptModels.parseTargetSelector(mapped);
                                if (tm == null || tm.name == null || tm.name.isEmpty()) continue;
                                List<String> owners = tm.owner != null && !tm.owner.isEmpty()
                                        ? List.of(tm.owner) : targetClasses;
                                for (String owner : owners) {
                                    if (tm.desc != null && !tm.desc.isEmpty()) {
                                        targets.add(owner + "#" + tm.name + tm.desc);
                                    } else {
                                        targets.add(owner + "#" + tm.name);
                                    }
                                }
                            }
                        }
                    }
                }
            }
            LOGGER.info("Collected {} own handwritten patch Mixin target method key(s) from {}", targets.size(), configPath);
            return Collections.unmodifiableSet(targets);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to collect own patch Mixin targets from " + configPath, e);
        }
    }

    @SuppressWarnings("unchecked")
    public static synchronized void installOnce(String trigger) {
        if (installed) return;
        if (installFailure != null) {
            throw new RuntimeException(
                    "ArtynisPatchInstaller already failed on an earlier attempt (trigger=" + trigger + ")",
                    installFailure
            );
        }
        if (!KernelConfig.isEnabled()) {
            LOGGER.info("Artynis Rotcennoc disabled via -Dartynis.enabled=false (trigger={})", trigger);
            installed = true;
            return;
        }
        long t0 = System.currentTimeMillis();
        try {
            String side = FabricLoader.getInstance().getEnvironmentType() == EnvType.CLIENT ? "client" : "server";
            PlayerCacheProvisioner.ensure(KernelConfig.cacheDir(), side);

            Mixins.registerErrorHandlerClass(ArtynisMixinErrorHandler.class.getName());

            PatchManifest manifest = PatchManifest.load(
                    KernelConfig.manifestPathOverride(),
                    KernelConfig.conflictsPathOverride()
            );
            ArtynisMixinErrorHandler.setActiveConflictMethods(manifest.activeConflictMethods());

            SrgToIntermediaryMapper mapper = new SrgToIntermediaryMapper();
            mapper.load(
                    KernelConfig.mojangMappingsPath(),
                    KernelConfig.mcpConfigZipPath(),
                    KernelConfig.intermediaryJarPath(),
                    KernelConfig.vanillaSrgClientJar(),
                    KernelConfig.vanillaSrgServerJar(),
                    KernelConfig.forgeClientJar(),
                    KernelConfig.forgeUniversalJar()
            );
            ArtynisReflectionBridge.init(mapper);

            FabricLauncher launcher = FabricLauncherBase.getLauncher();
            Map<String, List<byte[]>> preExistingFabricForgeClasses =
                    ForgePackageCollisionMerger.collectAllPreExistingFabricForgeClasses();
            ArtynisCollisionDispatch.registerForgeCodeSourceForClass(ArtynisPatchInstaller.class);
            registerInitialContainerCodeSources();

            // 1. Add EventBus (with EventSubclassTransformer on Event) + Forge base runtime libs FIRST
            List<Path> forgeOriginalJars = new ArrayList<>();
            Path transformedEventBus = ForgeApiRemapper.prepareEventBusJar(launcher.getTargetClassLoader());
            ArtynisCollisionDispatch.registerForgeCodeSource(transformedEventBus);
            launcher.addToClassPath(transformedEventBus);
            forgeOriginalJars.add(transformedEventBus);
            List<Path> baseLibs = ForgeApiRemapper.collectBaseRuntimeLibs();
            for (Path lib : baseLibs) {
                ArtynisCollisionDispatch.registerForgeCodeSource(lib);
                launcher.addToClassPath(lib);
                forgeOriginalJars.add(lib);
            }

            // 2. Remap & D17-transform Forge universal jar + Forge-added MC classes and inject onto classpath
            Remapper baseRemapper = mapper.createRemapper();
            ForgeApiRemapper.PreparedClasspath prepared = ForgeApiRemapper.prepare(
                    mapper, baseRemapper, manifest, launcher.getTargetClassLoader());
            ArtynisCollisionDispatch.registerForgeCodeSource(prepared.remappedForgeUniversal());
            launcher.addToClassPath(prepared.remappedForgeUniversal());
            forgeOriginalJars.add(prepared.remappedForgeUniversal());
            ArtynisCollisionDispatch.registerForgeCodeSource(prepared.remappedAddedMcClasses());
            launcher.addToClassPath(prepared.remappedAddedMcClasses());
            if (launcher.getEnvironmentType() == EnvType.SERVER && prepared.remappedServerExtraMcClasses() != null) {
                ArtynisCollisionDispatch.registerForgeCodeSource(prepared.remappedServerExtraMcClasses());
                launcher.addToClassPath(prepared.remappedServerExtraMcClasses());
            }
            LOGGER.info("[{}] Added transformed EventBus, {} Forge runtime libs, remapped Forge API, and added MC classes to classpath",
                    trigger, baseLibs.size());

            // 2.5. D28: Structurally merge any colliding net.minecraftforge.* classes from Fabric mods
            //      into GameTransformer.patchedClasses BEFORE initEarlyEnvironment loads Dist/EventBus/FML.
            GameTransformer transformer = FabricLoaderImpl.INSTANCE.getGameProvider().getEntrypointTransformer();
            Field patchedField = GameTransformer.class.getDeclaredField("patchedClasses");
            patchedField.setAccessible(true);
            if (!preExistingFabricForgeClasses.isEmpty()) {
                Map<String, byte[]> mergedColliding = ForgePackageCollisionMerger.mergeMulti(
                        preExistingFabricForgeClasses, forgeOriginalJars, launcher.getTargetClassLoader()
                );
                if (mergedColliding != null && !mergedColliding.isEmpty()) {
                    Map<String, byte[]> currentPatched = (Map<String, byte[]>) patchedField.get(transformer);
                    Map<String, byte[]> withD28 = currentPatched != null ? new ConcurrentHashMap<>(currentPatched) : new ConcurrentHashMap<>();
                    Set<String> d28Internal = new HashSet<>();
                    for (Map.Entry<String, byte[]> e : mergedColliding.entrySet()) {
                        withD28.put(e.getKey(), e.getValue());
                        d28Internal.add(e.getKey().replace('.', '/'));
                        ArtynisCollisionDispatch.registerMergedClass(e.getKey());
                    }
                    patchedField.set(transformer, withD28);
                    evictStaleClassInfo(d28Internal, withD28);
                    prependD28MergedJarToClassLoader(launcher, mergedColliding);
                } else {
                    detectPreExistingForgeApiShadowing(launcher.getTargetClassLoader());
                }
            }

            // 3. Initialize early FML environment (srgNameFunction kept null while SRG coremods run)
            //    and discover + validate external Forge mods & Jar-in-Jar via Forge's ModSorter.
            ArtynisFmlBootstrap.EarlyFmlEnv earlyEnv =
                    ArtynisFmlBootstrap.initEarlyEnvironment(prepared.remappedForgeUniversal());

            Map<String, String> earlyLangSuperMap = new HashMap<>();
            Map<String, SafeClassWriter.Meta> earlyLangMetas = new HashMap<>();
            Map<String, List<String>> earlyLangInterfacesMap = new HashMap<>();
            Map<String, List<PatchManifest.AccessTransformerEntry>> earlyExtraAtsByInterClass = new HashMap<>();
            FmlBytecodeTransforms earlyLangFml = new FmlBytecodeTransforms();
            Set<Path> earlyInstalledLibraryPaths = new HashSet<>();
            StringBuilder earlyChainAcc = new StringBuilder();
            Map<Path, Path> earlyPreLangRemappedByOrig = new LinkedHashMap<>();
            ForgeModDiscoverer.DiscoveryResult discovery = ForgeModDiscoverer.discoverWithLanguageInstaller(
                    earlyEnv.gameDir(),
                    earlyEnv.dist(),
                    earlyEnv.mcModFile(),
                    earlyEnv.forgeModFile(),
                    earlyEnv.languageProvider(),
                    lpEntry -> {
                        try {
                            if (earlyLangSuperMap.isEmpty()) {
                                ForgeModRemapper.collectHierarchyFromJar(
                                        prepared.remappedForgeUniversal(), null,
                                        earlyLangSuperMap, earlyLangMetas, earlyLangInterfacesMap
                                );
                            }
                            mapper.loadHierarchy(lpEntry.originalJarPath());
                            ForgeModRemapper.collectHierarchyFromJar(
                                    lpEntry.originalJarPath(), mapper,
                                    earlyLangSuperMap, earlyLangMetas, earlyLangInterfacesMap
                            );
                            ArtynisMixinErrorHandler.registerForgeModId(lpEntry.primaryModId());
                            for (String mid : lpEntry.modIds()) {
                                ArtynisMixinErrorHandler.registerForgeModId(mid);
                            }
                            boolean isEarlyLibrary = lpEntry.fileType() != net.minecraftforge.forgespi.locating.IModFile.Type.LANGPROVIDER;
                            if (isEarlyLibrary
                                    && lpEntry.mixinConfigs().isEmpty()
                                    && lpEntry.mixinConnectors().isEmpty()
                                    && isLibraryAlreadyFullyProvided(lpEntry.originalJarPath(), launcher.getTargetClassLoader())) {
                                LOGGER.info("[{}] Skipping duplicate early library jar {} (all classes already on classpath)",
                                        trigger, lpEntry.originalJarPath().getFileName());
                                earlyInstalledLibraryPaths.add(lpEntry.originalJarPath());
                                return;
                            }
                            earlyChainAcc.append(lpEntry.primaryModId()).append(':').append(lpEntry.jarSha256(), 0, 12).append(';');
                            String chainDigest = CacheStamp.sha256Bytes(earlyChainAcc.toString().getBytes(StandardCharsets.UTF_8)).substring(0, 16);
                            String lpContext = "prelang|" + earlyEnv.dist().name() + "|" + chainDigest;
                            ForgeModRemapper.RemapSummary sum = ForgeModRemapper.remapJarToDir(
                                    KernelConfig.remappedCacheDir().resolve("prelang"),
                                    lpEntry.originalJarPath(),
                                    lpEntry.jarSha256(),
                                    lpEntry.mixinConfigs(),
                                    lpContext,
                                    mapper,
                                    baseRemapper,
                                    earlyLangFml,
                                    earlyLangSuperMap,
                                    earlyLangMetas,
                                    earlyLangInterfacesMap,
                                    earlyExtraAtsByInterClass,
                                    launcher.getTargetClassLoader(),
                                    null,
                                    earlyEnv.dist()
                            );
                            launcher.addToClassPath(sum.remappedJarPath());
                            ArtynisCollisionDispatch.registerForgeCodeSource(sum.remappedJarPath());
                            earlyPreLangRemappedByOrig.put(lpEntry.originalJarPath(), sum.remappedJarPath());
                            if (isEarlyLibrary) {
                                earlyInstalledLibraryPaths.add(lpEntry.originalJarPath());
                            }
                        } catch (IOException e) {
                            throw new java.io.UncheckedIOException(
                                    "Failed to remap pre-language jar " + lpEntry.originalJarPath(), e
                            );
                        }
                    },
                    allCandidateJars -> {
                        try {
                            if (earlyLangSuperMap.isEmpty()) {
                                ForgeModRemapper.collectHierarchyFromJar(
                                        prepared.remappedForgeUniversal(), null,
                                        earlyLangSuperMap, earlyLangMetas, earlyLangInterfacesMap
                                );
                            }
                            List<PatchManifest.AccessTransformerEntry> earlyParsedAts = new ArrayList<>();
                            for (Path candJar : allCandidateJars) {
                                mapper.loadHierarchy(candJar);
                                ForgeModRemapper.collectHierarchyFromJar(
                                        candJar, mapper,
                                        earlyLangSuperMap, earlyLangMetas, earlyLangInterfacesMap
                                );
                                try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(candJar.toFile())) {
                                    java.util.zip.ZipEntry atEntry = zf.getEntry("META-INF/accesstransformer.cfg");
                                    if (atEntry != null) {
                                        try (java.io.InputStream is = zf.getInputStream(atEntry)) {
                                            String atContent = new String(is.readAllBytes(), StandardCharsets.UTF_8);
                                            earlyParsedAts.addAll(AccessTransformerParser.parse(
                                                    atContent,
                                                    candJar.getFileName() + ":META-INF/accesstransformer.cfg",
                                                    mapper,
                                                    baseRemapper
                                            ));
                                        }
                                    }
                                }
                            }
                            if (!earlyParsedAts.isEmpty()) {
                                earlyExtraAtsByInterClass.putAll(AccessTransformerParser.groupByInterClass(earlyParsedAts));
                            }
                        } catch (IOException e) {
                            throw new java.io.UncheckedIOException(
                                    "Failed to preload candidate Forge jar hierarchies before pre-language install", e
                            );
                        }
                    }
            );

            // 4. Load external mod hierarchies & collect external mod ATs + coremods (only if discovery succeeded)
            Map<String, List<PatchManifest.AccessTransformerEntry>> extraAtsByInterClass = Collections.emptyMap();
            List<ForgeCoreModRunner.CoreModSource> extraCoreMods = List.of();
            if (!discovery.hasErrors()) {
                List<ForgeModDiscoverer.ExternalModEntry> allExternal = new ArrayList<>();
                allExternal.addAll(discovery.languageProviders());
                allExternal.addAll(discovery.sortedExternalMods());
                allExternal.addAll(discovery.gameLibraries());

                for (ForgeModDiscoverer.ExternalModEntry ext : allExternal) {
                    mapper.loadHierarchy(ext.originalJarPath());
                }

                List<PatchManifest.AccessTransformerEntry> parsedExtraAts = new ArrayList<>();
                List<ForgeCoreModRunner.CoreModSource> cmSources = new ArrayList<>();
                for (ForgeModDiscoverer.ExternalModEntry ext : allExternal) {
                    for (ForgeModDiscoverer.AccessTransformerSource atSrc : ext.accessTransformers()) {
                        parsedExtraAts.addAll(AccessTransformerParser.parse(
                                atSrc.content(), ext.primaryModId() + ":" + atSrc.sourcePath(), mapper, baseRemapper
                        ));
                    }
                    if (ext.hasCoreMods()) {
                        cmSources.add(new ForgeCoreModRunner.CoreModSource(ext.primaryModId(), ext.originalJarPath()));
                    }
                }
                if (!parsedExtraAts.isEmpty()) {
                    extraAtsByInterClass = AccessTransformerParser.groupByInterClass(parsedExtraAts);
                    LOGGER.info("[{}] Loaded {} external Forge mod Access Transformer rule(s) targeting {} class(es)",
                            trigger, parsedExtraAts.size(), extraAtsByInterClass.size());
                }
                extraCoreMods = cmSources;
            }

            // 5. Build PatchEngine (Forge + external mod JS coremods + ATs + FML launch plugins)
            //    and transform target vanilla/Forge classes into GameTransformer.patchedClasses.
            Set<String> ownPatchMixinTargets = collectOwnPatchMixinTargets(launcher.getTargetClassLoader());
            PatchEngine engine = new PatchEngine(
                    manifest, mapper, baseRemapper, extraAtsByInterClass, extraCoreMods, ownPatchMixinTargets);
            Map<String, byte[]> existing = (Map<String, byte[]>) patchedField.get(transformer);
            Map<String, byte[]> merged = existing != null ? new ConcurrentHashMap<>(existing) : new ConcurrentHashMap<>();
            LOGGER.info("[{}] Fabric Loader pre-existing GameTransformer.patchedClasses ({}): {}",
                    trigger, merged.size(), new TreeSet<>(merged.keySet()));

            SafeClassWriter.ClassByteSource byteSource = new SafeClassWriter.ClassByteSource() {
                @Override
                public byte[] findClassBytes(String internalName) {
                    String dot = internalName.replace('/', '.');
                    byte[] b = merged.get(dot);
                    if (b != null) return b;
                    try {
                        byte[] fromLauncher = launcher.getClassByteArray(dot, false);
                        if (fromLauncher != null) return fromLauncher;
                    } catch (IOException e) {
                        LOGGER.debug("Launcher getClassByteArray failed for {}: {}", dot, e.toString());
                    }
                    return SafeClassWriter.fromMapAndClassLoader(null, launcher.getTargetClassLoader()).findClassBytes(internalName);
                }

                @Override
                public ClassLoader backingClassLoader() {
                    return launcher.getTargetClassLoader();
                }
            };

            int transformed = 0;
            int recomputedFrames = 0;
            int skippedMissingOnSide = 0;
            Set<String> transformedInternal = new HashSet<>();
            Map<String, byte[]> vanillaBytesByInter = new HashMap<>();
            for (String interInternal : engine.targetInternalClasses()) {
                String dotName = interInternal.replace('/', '.');
                byte[] baseBytes = merged.get(dotName);
                if (baseBytes == null) {
                    baseBytes = launcher.getClassByteArray(dotName, false);
                }
                if (baseBytes == null) {
                    skippedMissingOnSide++;
                    continue;
                }
                ClassNode cn = new ClassNode();
                new ClassReader(baseBytes).accept(cn, 0);
                PatchEngine.TransformResult res = engine.transformClassNode(cn);
                if (res.changed()) {
                    ClassWriter cw = res.needsComputeFrames()
                            ? new SafeClassWriter(ClassWriter.COMPUTE_FRAMES, byteSource)
                            : new ClassWriter(0);
                    cn.accept(cw);
                    vanillaBytesByInter.put(interInternal, baseBytes);
                    merged.put(dotName, cw.toByteArray());
                    transformedInternal.add(interInternal);
                    transformed++;
                    if (res.needsComputeFrames()) recomputedFrames++;
                }
            }

            // 5.5. D24: Run generic Mixin auto-adaptation (Rules R1-R6) & Layer A proactive vanilla
            //      fallback across all registered Fabric Mixin configs BEFORE Mixin prepares ClassInfo.
            boolean mixinExtrasAvail = launcher.getTargetClassLoader() != null
                    && launcher.getTargetClassLoader().getResource("com/llamalad7/mixinextras/injector/ModifyExpressionValue.class") != null;
            MixinAutoAdapter autoAdapter = new MixinAutoAdapter(
                    vanillaBytesByInter, merged, mapper.buildInterHierarchy(),
                    manifest, mapper, byteSource, mixinExtrasAvail
            );
            VanillaFallbackManager.installActive(autoAdapter.fallbackManager());

            // 5.4. D30: Discover and activate per-mod compatibility packs (compat/ dirs and
            //      standalone jars via the same loading path) before generic MixinAutoAdapter runs.
            CompatManager compatManager = CompatManager.initializeAndApplyPreAutoAdapt(
                    earlyEnv.gameDir(), launcher, discovery, mapper,
                    vanillaBytesByInter, merged, autoAdapter.fallbackManager(),
                    byteSource, transformedInternal
            );

            // 5.5. D24: Run generic Mixin auto-adaptation (Rules R1-R6) & Layer A proactive vanilla
            //      fallback across all registered Fabric Mixin configs BEFORE Mixin prepares ClassInfo.
            autoAdapter.adaptRegisteredConfigs(launcher.getTargetClassLoader(), launcher.getEnvironmentType());
            transformedInternal.addAll(autoAdapter.modifiedMixinInternals());

            // 5.6. D30 Phase 2: Commit stashed retarget_injection rules and run code transformers.
            compatManager.applyPostAutoAdapt(transformedInternal);

            patchedField.set(transformer, merged);

            int evicted = evictStaleClassInfo(transformedInternal, merged);

            // 6. Activate runtime SRG -> Intermediary mapping on FMLLoader for ObfuscationReflectionHelper
            ArtynisFmlBootstrap.activateRuntimeSrgMapping(mapper);

            // 7. Remap & cache external Forge mods + JiJ libraries, inject onto KnotClassLoader,
            //    and finalize LoadingModList + BackgroundScanHandler.
            if (discovery.hasErrors()) {
                ArtynisFmlBootstrap.finalizeWithErrorList(
                        discovery.sortedOrErrorList(),
                        List.of(earlyEnv.mcModFile(), earlyEnv.forgeModFile())
                );
                pendingExternalMixinConfigs = List.of();
                pendingExternalMixinConnectors = List.of();
            } else if (discovery.sortedExternalMods().isEmpty()
                    && discovery.gameLibraries().isEmpty()
                    && discovery.languageProviders().isEmpty()) {
                ArtynisFmlBootstrap.finalizeWithModFiles(
                        List.of(earlyEnv.mcModFile(), earlyEnv.forgeModFile()),
                        discovery.brokenFiles()
                );
                pendingExternalMixinConfigs = List.of();
                pendingExternalMixinConnectors = List.of();
            } else {
                String contextDigest = computeExternalContextDigest(earlyEnv.dist(), discovery, extraAtsByInterClass, launcher.getTargetClassLoader());
                List<ForgeModDiscoverer.ExternalModEntry> orderedGameLibraries =
                        sortEntriesByClassHierarchy(discovery.gameLibraries(), mapper);
                Map<String, String> sharedSuperMap = new HashMap<>();
                Map<String, SafeClassWriter.Meta> sharedMetas = new HashMap<>();
                Map<String, List<String>> sharedInterfacesMap = new HashMap<>();
                ForgeModRemapper.collectHierarchyFromJar(
                        prepared.remappedForgeUniversal(), null, sharedSuperMap, sharedMetas, sharedInterfacesMap
                );
                for (ForgeModDiscoverer.ExternalModEntry lp : discovery.languageProviders()) {
                    ForgeModRemapper.collectHierarchyFromJar(
                            lp.originalJarPath(), mapper, sharedSuperMap, sharedMetas, sharedInterfacesMap
                    );
                }
                for (ForgeModDiscoverer.ExternalModEntry lib : orderedGameLibraries) {
                    ForgeModRemapper.collectHierarchyFromJar(
                            lib.originalJarPath(), mapper, sharedSuperMap, sharedMetas, sharedInterfacesMap
                    );
                }
                for (ForgeModDiscoverer.ExternalModEntry ext : discovery.sortedExternalMods()) {
                    ForgeModRemapper.collectHierarchyFromJar(
                            ext.originalJarPath(), mapper, sharedSuperMap, sharedMetas, sharedInterfacesMap
                    );
                }

                FmlBytecodeTransforms modFml = new FmlBytecodeTransforms();
                SyntheticLambdaResolver lambdaResolver = SyntheticLambdaResolver.forRuntime(
                        mapper,
                        baseRemapper,
                        KernelConfig.forgeClientJar(),
                        merged,
                        dot -> {
                            try {
                                return launcher.getClassByteArray(dot, false);
                            } catch (IOException e) {
                                LOGGER.debug("Could not read Intermediary bytes for {} during lambda resolution: {}", dot, e.toString());
                                return null;
                            }
                        }
                );
                List<ForgeModDiscoverer.MixinConfigDecl> mixinDecls = new ArrayList<>();
                List<ForgeModDiscoverer.MixinConfigDecl> mixinConnectors = new ArrayList<>();

                // Upgrade pre-language LANGPROVIDER jars to full context/AT/lambda-resolved remapped jars
                // and queue any declared Mixin configs/connectors.
                for (ForgeModDiscoverer.ExternalModEntry lp : discovery.languageProviders()) {
                    Path earlyJar = earlyPreLangRemappedByOrig.get(lp.originalJarPath());
                    if (earlyJar != null) {
                        ForgeModRemapper.RemapSummary sum = ForgeModRemapper.remapJar(
                                lp.originalJarPath(), lp.jarSha256(), lp.mixinConfigs(), contextDigest,
                                mapper, baseRemapper, modFml, sharedSuperMap, sharedMetas, sharedInterfacesMap,
                                extraAtsByInterClass, launcher.getTargetClassLoader(), lambdaResolver, earlyEnv.dist()
                        );
                        ArtynisCollisionDispatch.registerForgeCodeSource(sum.remappedJarPath());
                        upgradePreLangJarOnClassLoader(launcher, earlyJar, sum.remappedJarPath());
                    }
                    for (String mc : lp.mixinConfigs()) {
                        mixinDecls.add(new ForgeModDiscoverer.MixinConfigDecl(lp.primaryModId(), mc, lp.jarSha256()));
                    }
                    for (String conn : lp.mixinConnectors()) {
                        mixinConnectors.add(new ForgeModDiscoverer.MixinConfigDecl(lp.primaryModId(), conn, lp.jarSha256()));
                    }
                }

                // Remap and load JiJ / external GAMELIBRARY jars in parent-first class hierarchy order
                for (ForgeModDiscoverer.ExternalModEntry lib : orderedGameLibraries) {
                    ArtynisMixinErrorHandler.registerForgeModId(lib.primaryModId());
                    for (String mid : lib.modIds()) {
                        ArtynisMixinErrorHandler.registerForgeModId(mid);
                    }
                    if (earlyInstalledLibraryPaths.contains(lib.originalJarPath())) {
                        Path earlyJar = earlyPreLangRemappedByOrig.get(lib.originalJarPath());
                        if (earlyJar != null) {
                            ForgeModRemapper.RemapSummary sum = ForgeModRemapper.remapJar(
                                    lib.originalJarPath(), lib.jarSha256(), lib.mixinConfigs(), contextDigest,
                                    mapper, baseRemapper, modFml, sharedSuperMap, sharedMetas, sharedInterfacesMap,
                                    extraAtsByInterClass, launcher.getTargetClassLoader(), lambdaResolver, earlyEnv.dist()
                            );
                            ArtynisCollisionDispatch.registerForgeCodeSource(sum.remappedJarPath());
                            upgradePreLangJarOnClassLoader(launcher, earlyJar, sum.remappedJarPath());
                        }
                        for (String mc : lib.mixinConfigs()) {
                            mixinDecls.add(new ForgeModDiscoverer.MixinConfigDecl(lib.primaryModId(), mc, lib.jarSha256()));
                        }
                        for (String conn : lib.mixinConnectors()) {
                            mixinConnectors.add(new ForgeModDiscoverer.MixinConfigDecl(lib.primaryModId(), conn, lib.jarSha256()));
                        }
                        continue;
                    }
                    if (lib.mixinConfigs().isEmpty()
                            && lib.mixinConnectors().isEmpty()
                            && isLibraryAlreadyFullyProvided(lib.originalJarPath(), launcher.getTargetClassLoader())) {
                        LOGGER.info("[{}] Skipping duplicate library jar {} (all classes already on classpath)",
                                trigger, lib.originalJarPath().getFileName());
                        continue;
                    }
                    ForgeModRemapper.RemapSummary sum = ForgeModRemapper.remapJar(
                            lib.originalJarPath(), lib.jarSha256(), lib.mixinConfigs(), contextDigest,
                            mapper, baseRemapper, modFml, sharedSuperMap, sharedMetas, sharedInterfacesMap,
                            extraAtsByInterClass, launcher.getTargetClassLoader(), lambdaResolver, earlyEnv.dist()
                    );
                    ArtynisCollisionDispatch.registerForgeCodeSource(sum.remappedJarPath());
                    launcher.addToClassPath(sum.remappedJarPath());
                    for (String mc : lib.mixinConfigs()) {
                        mixinDecls.add(new ForgeModDiscoverer.MixinConfigDecl(lib.primaryModId(), mc, lib.jarSha256()));
                    }
                    for (String conn : lib.mixinConnectors()) {
                        mixinConnectors.add(new ForgeModDiscoverer.MixinConfigDecl(lib.primaryModId(), conn, lib.jarSha256()));
                    }
                }

                // Remap and load external Forge MOD jars in ModSorter's exact topological order
                List<ModFile> finalModFiles = new ArrayList<>();
                finalModFiles.add(earlyEnv.mcModFile());
                finalModFiles.add(earlyEnv.forgeModFile());

                for (ForgeModDiscoverer.ExternalModEntry mod : discovery.sortedExternalMods()) {
                    ArtynisMixinErrorHandler.registerForgeModId(mod.primaryModId());
                    for (String mid : mod.modIds()) {
                        ArtynisMixinErrorHandler.registerForgeModId(mid);
                    }
                    ForgeModRemapper.RemapSummary sum = ForgeModRemapper.remapJar(
                            mod.originalJarPath(), mod.jarSha256(), mod.mixinConfigs(), contextDigest,
                            mapper, baseRemapper, modFml, sharedSuperMap, sharedMetas, sharedInterfacesMap,
                            extraAtsByInterClass, launcher.getTargetClassLoader(), lambdaResolver, earlyEnv.dist()
                    );
                    ArtynisCollisionDispatch.registerForgeCodeSource(sum.remappedJarPath());
                    launcher.addToClassPath(sum.remappedJarPath());
                    ModFile remappedModFile = ArtynisFmlBootstrap.createRemappedExternalModFile(
                            sum.remappedJarPath(), mod.primaryModId(), mod.embedded()
                    );
                    finalModFiles.add(remappedModFile);
                    for (String mc : mod.mixinConfigs()) {
                        mixinDecls.add(new ForgeModDiscoverer.MixinConfigDecl(mod.primaryModId(), mc, mod.jarSha256()));
                    }
                    for (String conn : mod.mixinConnectors()) {
                        mixinConnectors.add(new ForgeModDiscoverer.MixinConfigDecl(mod.primaryModId(), conn, mod.jarSha256()));
                    }
                }

                ArtynisFmlBootstrap.finalizeWithModFiles(finalModFiles, discovery.brokenFiles());
                pendingExternalMixinConfigs = Collections.unmodifiableList(mixinDecls);
                pendingExternalMixinConnectors = Collections.unmodifiableList(mixinConnectors);
            }

            // 7.5. D30 Phase 3: Retry deferred compat rules/transformers targeting newly loaded
            //      external Forge mod classes and write optional compat diagnostics report.
            Set<String> postForgeCompatModified = compatManager.applyPostForgeRemap();
            if (!postForgeCompatModified.isEmpty()) {
                evictStaleClassInfo(postForgeCompatModified, merged);
            }
            compatManager.writeReportIfConfigured();

            installedEngine = engine;
            installedMapper = mapper;
            installedPatchedClasses = merged;
            installedAutoAdapter = autoAdapter;
            installedCompatManager = compatManager;
            installedRemappedForgeUniversal = prepared.remappedForgeUniversal();
            installedRemappedAddedMc = prepared.remappedAddedMcClasses();
            ArtynisMixinErrorHandler.installTransformerWrapper(launcher.getTargetClassLoader());
            installed = true;

            LOGGER.info("[{}] Installed pre-Mixin Forge+D17 patches on {} classes ({} COMPUTE_FRAMES, {} absent on this side, {} stale ClassInfo evicted, {} pending external Mixin configs) in {}ms",
                    trigger, transformed, recomputedFrames, skippedMissingOnSide, evicted,
                    pendingExternalMixinConfigs.size(), System.currentTimeMillis() - t0);

            runOptionalPreMixinDump(launcher, mapper, manifest, merged, prepared.remappedAddedMcClasses());
        } catch (Throwable t) {
            installFailure = t;
            throw new RuntimeException("ArtynisPatchInstaller failed (trigger=" + trigger + ")", t);
        }
    }

    /**
     * Runs an incremental Mixin auto-adaptation pass during PreLaunch for any Fabric Mixin configs
     * added dynamically after IMixinConfigPlugin.onLoad() (strictly before Forge mod Mixins register).
     */
    public static byte[] getCurrentPatchedClassBytes(String dotOrInternalName) {
        Map<String, byte[]> map = installedPatchedClasses;
        if (map == null || dotOrInternalName == null) return null;
        return map.get(dotOrInternalName.replace('/', '.'));
    }

    public static void adaptLateFabricMixins() {
        adaptLateFabricMixinsAndGetReverted();
    }

    /**
     * Guarded by the Mixin monitor, not the class lock: this runs from inside the transformer wrapper,
     * which already holds that monitor, and the lock order is class lock before Mixin monitor.
     */
    public static Set<String> adaptLateFabricMixinsAndGetReverted() {
        synchronized (ArtynisMixinErrorHandler.resolveMixinMonitor()) {
            return adaptLateFabricMixinsLocked();
        }
    }

    private static Set<String> adaptLateFabricMixinsLocked() {
        if (!KernelConfig.isEnabled() || installedAutoAdapter == null) return Collections.emptySet();
        FabricLauncher launcher = FabricLauncherBase.getLauncher();
        ArtynisMixinErrorHandler.installTransformerWrapper(launcher.getTargetClassLoader());
        Set<String> revertedMethodsBefore = new HashSet<>(installedAutoAdapter.fallbackManager().revertedMethods());
        Set<String> revertedFieldsBefore = new HashSet<>(installedAutoAdapter.fallbackManager().revertedFields());
        installedAutoAdapter.adaptRegisteredConfigs(launcher.getTargetClassLoader(), launcher.getEnvironmentType());
        if (!installedAutoAdapter.modifiedMixinInternals().isEmpty()) {
            evictStaleClassInfo(installedAutoAdapter.modifiedMixinInternals());
        }
        Set<String> newlyRevertedTargets = new LinkedHashSet<>();
        for (String methodKey : installedAutoAdapter.fallbackManager().revertedMethods()) {
            if (!revertedMethodsBefore.contains(methodKey)) {
                int hash = methodKey.indexOf('#');
                if (hash > 0) {
                    newlyRevertedTargets.add(methodKey.substring(0, hash));
                }
            }
        }
        for (String fieldKey : installedAutoAdapter.fallbackManager().revertedFields()) {
            if (!revertedFieldsBefore.contains(fieldKey)) {
                int hash = fieldKey.indexOf('#');
                if (hash > 0) {
                    newlyRevertedTargets.add(fieldKey.substring(0, hash));
                }
            }
        }
        if (!newlyRevertedTargets.isEmpty()) {
            evictStaleClassInfoHierarchy(newlyRevertedTargets, installedPatchedClasses, true);
        }
        return Collections.unmodifiableSet(newlyRevertedTargets);
    }

    public static synchronized void registerCompatMixins() {
        if (!KernelConfig.isEnabled() || installedCompatManager == null) return;
        installedCompatManager.registerMixins();
    }

    public static synchronized void invokeCompatPreLaunch() {
        if (!KernelConfig.isEnabled() || installedCompatManager == null) return;
        installedCompatManager.invokePreLaunch();
        installedCompatManager.writeReportIfConfigured();
    }

    /**
     * Phase 4 of the D30 compatibility layer: registers conditional Mixin configs declared by
     * active compat packs and invokes {@code CompatAdapter#onPreLaunch}.
     */
    public static synchronized void registerCompatMixinsAndPreLaunch() {
        registerCompatMixins();
        invokeCompatPreLaunch();
    }

    /**
     * Invoked from ArtynisPreLaunch.onPreLaunch() AFTER Fabric's initial MixinProcessor.selectConfigs()
     * loop has exited (avoiding ConcurrentModificationException on Mixins.getConfigs()) and strictly
     * BEFORE any Minecraft or Forge mod class is loaded.
     */
    public static synchronized void registerExternalModMixins() {
        if (externalMixinsRegistered || !KernelConfig.isEnabled()) return;
        externalMixinsRegistered = true;

        if (pendingExternalMixinConfigs.isEmpty() && pendingExternalMixinConnectors.isEmpty()) {
            return;
        }

        ClassLoader cl = FabricLauncherBase.getLauncher().getTargetClassLoader();
        Set<String> occupied = new LinkedHashSet<>();
        for (IMixinConfig existingCfg : MixinAutoAdapter.collectAllRegisteredConfigs()) {
            if (existingCfg != null && existingCfg.getName() != null) {
                occupied.add(existingCfg.getName());
                String normExisting = existingCfg.getName().startsWith("/")
                        ? existingCfg.getName().substring(1) : existingCfg.getName();
                occupied.add(normExisting);
            }
        }
        for (ForgeModDiscoverer.MixinConfigDecl decl : pendingExternalMixinConfigs) {
            String rawCfg = decl.configPath();
            String normCfg = rawCfg.startsWith("/") ? rawCfg.substring(1) : rawCfg;
            boolean collides = occupied.contains(rawCfg)
                    || occupied.contains(normCfg)
                    || countClasspathResources(cl, normCfg) > 1;
            String targetCfg = rawCfg;
            if (collides && decl.jarSha256() != null) {
                String isoCfg = ForgeModRemapper.isolatedMixinConfigName(decl.jarSha256(), normCfg);
                if (cl != null && cl.getResource(isoCfg) != null) {
                    targetCfg = isoCfg;
                }
            }
            if (!occupied.add(targetCfg)) continue;
            occupied.add(normCfg);
            ArtynisMixinErrorHandler.registerForgeMixinConfig(targetCfg, decl.modId());
            ArtynisMixinErrorHandler.registerForgeMixinConfig(rawCfg, decl.modId());
            Mixins.addConfiguration(targetCfg);
            for (Config cfg : allKnownSpongeConfigs()) {
                if (targetCfg.equals(cfg.getName())) {
                    decorateMixinConfigModId(cfg, decl.modId());
                }
            }
            LOGGER.info("Registered Forge mod Mixin config '{}' (declared '{}') for mod '{}'",
                    targetCfg, rawCfg, decl.modId());
        }
        Set<String> connected = new LinkedHashSet<>();
        for (ForgeModDiscoverer.MixinConfigDecl connDecl : pendingExternalMixinConnectors) {
            String connectorClass = connDecl.configPath();
            if (!connected.add(connectorClass)) continue;
            Set<String> beforeConfigs = new HashSet<>();
            for (Config cfg : allKnownSpongeConfigs()) {
                beforeConfigs.add(cfg.getName());
            }
            try {
                Class<?> cls = Class.forName(connectorClass, true, cl);
                if (!IMixinConnector.class.isAssignableFrom(cls)) {
                    throw new IllegalArgumentException("External Forge MixinConnector '" + connectorClass
                            + "' declared by mod '" + connDecl.modId() + "' does not implement "
                            + IMixinConnector.class.getName());
                }
                IMixinConnector conn = (IMixinConnector) cls.getDeclaredConstructor().newInstance();
                conn.connect();
                for (Config cfg : allKnownSpongeConfigs()) {
                    if (beforeConfigs.add(cfg.getName())) {
                        ArtynisMixinErrorHandler.registerForgeMixinConfig(cfg.getName(), connDecl.modId());
                        decorateMixinConfigModId(cfg, connDecl.modId());
                    }
                }
                LOGGER.info("Invoked external Forge IMixinConnector '{}' for mod '{}'", connectorClass, connDecl.modId());
            } catch (InvocationTargetException ite) {
                Throwable cause = ite.getTargetException() != null ? ite.getTargetException() : ite;
                if (cause instanceof RuntimeException re) {
                    throw re;
                }
                if (cause instanceof Error err) {
                    throw err;
                }
                throw new RuntimeException("Failed to invoke external Forge IMixinConnector " + connectorClass, cause);
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable t) {
                throw new RuntimeException("Failed to invoke external Forge IMixinConnector " + connectorClass, t);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Collection<Config> allKnownSpongeConfigs() {
        Map<String, Config> out = new LinkedHashMap<>();
        for (Config cfg : Mixins.getConfigs()) {
            if (cfg != null) {
                out.put(cfg.getName(), cfg);
            }
        }
        try {
            Field allField = Config.class.getDeclaredField("allConfigs");
            allField.setAccessible(true);
            Map<String, Config> allMap = (Map<String, Config>) allField.get(null);
            if (allMap != null) {
                for (Config cfg : allMap.values()) {
                    if (cfg != null) {
                        out.putIfAbsent(cfg.getName(), cfg);
                    }
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to inspect Sponge Mixin Config.allConfigs", e);
        }
        return out.values();
    }

    private static void decorateMixinConfigModId(Config cfg, String modId) {
        if (!cfg.getConfig().hasDecoration("modId")) {
            cfg.getConfig().decorate("modId", modId);
        }
        if (!cfg.getConfig().hasDecoration("fabric-modId")) {
            cfg.getConfig().decorate("fabric-modId", modId);
        }
    }

    /**
     * Detects when another mod already on KnotClassLoader shadows core Forge API classes under
     * net.minecraftforge.* before Artynis injects fmlcore/forge-universal (e.g. a Fabric port of
     * Forge's config package), surfacing the exact class and source URL cleanly in startup logs.
     */
    private static void registerInitialContainerCodeSources() {
        try {
            for (ModContainer mod : FabricLoader.getInstance().getAllMods()) {
                String modId = mod.getMetadata().getId();
                if (mod.getOrigin().getKind() != ModOrigin.Kind.PATH) continue;
                if ("minecraft".equals(modId)) {
                    for (Path p : mod.getOrigin().getPaths()) {
                        ArtynisCollisionDispatch.registerMinecraftCodeSource(p);
                    }
                } else if (modId.startsWith("artynis_rotcennoc")) {
                    for (Path p : mod.getOrigin().getPaths()) {
                        ArtynisCollisionDispatch.registerForgeCodeSource(p);
                    }
                }
            }
        } catch (Throwable t) {
            LOGGER.debug("Could not register initial container code sources: {}", t.toString());
        }
    }

    private static int countClasspathResources(ClassLoader cl, String resourcePath) {
        if (cl == null || resourcePath == null || resourcePath.isEmpty()) return 0;
        try {
            int count = 0;
            Enumeration<java.net.URL> en = cl.getResources(resourcePath);
            while (en.hasMoreElements()) {
                en.nextElement();
                count++;
                if (count > 1) return count;
            }
            return count;
        } catch (IOException e) {
            return 0;
        }
    }

    private static void detectPreExistingForgeApiShadowing(ClassLoader cl) {
        if (cl == null) return;
        for (String res : new String[]{
                "net/minecraftforge/fml/config/ModConfig.class",
                "net/minecraftforge/fml/config/ConfigTracker.class",
                "net/minecraftforge/common/ForgeConfigSpec.class"
        }) {
            java.net.URL existing = cl.getResource(res);
            if (existing != null) {
                LOGGER.error("[ArtynisRotcennoc] FORGE_API_SHADOWED class={} source={}",
                        res.substring(0, res.length() - 6).replace('/', '.'), existing);
            }
        }
    }

    private static String computeExternalContextDigest(
            net.minecraftforge.api.distmarker.Dist dist,
            ForgeModDiscoverer.DiscoveryResult discovery,
            Map<String, List<PatchManifest.AccessTransformerEntry>> extraAts,
            ClassLoader cl
    ) {
        boolean frapiAvail = ArtynisFrapiBridge.isFrapiAvailable(
                cl, dist == net.minecraftforge.api.distmarker.Dist.DEDICATED_SERVER
        );
        boolean fbmAvail = cl != null
                && cl.getResource("net/fabricmc/fabric/api/renderer/v1/model/FabricBakedModel.class") != null;
        StringBuilder sb = new StringBuilder();
        sb.append("dist=").append(dist != null ? dist.name() : "ANY").append(';');
        sb.append("java=").append(Runtime.version().feature()).append(';');
        sb.append("frapi=").append(frapiAvail).append(';');
        sb.append("fbm=").append(fbmAvail).append(';');
        for (ForgeModDiscoverer.ExternalModEntry m : discovery.sortedExternalMods()) {
            sb.append(m.primaryModId()).append(':').append(m.jarSha256(), 0, 12).append(';');
        }
        for (ForgeModDiscoverer.ExternalModEntry lp : discovery.languageProviders()) {
            sb.append(lp.primaryModId()).append(':').append(lp.jarSha256(), 0, 12).append(';');
        }
        for (ForgeModDiscoverer.ExternalModEntry l : discovery.gameLibraries()) {
            sb.append(l.primaryModId()).append(':').append(l.jarSha256(), 0, 12).append(';');
        }
        if (!extraAts.isEmpty()) {
            TreeSet<String> atKeys = new TreeSet<>(extraAts.keySet());
            for (String k : atKeys) {
                for (PatchManifest.AccessTransformerEntry e : extraAts.get(k)) {
                    sb.append(e.raw()).append('\n');
                }
            }
        }
        return ForgeModDiscoverer.sha256Bytes(sb.toString().getBytes(StandardCharsets.UTF_8)).substring(0, 16);
    }

    private static boolean isLibraryAlreadyFullyProvided(Path jarPath, ClassLoader cl) throws IOException {
        if (cl == null || jarPath == null || !Files.isRegularFile(jarPath)) return false;
        int classEntries = 0;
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
                String resourceName = name;
                if (name.startsWith("META-INF/")) {
                    if (!multiRelease) {
                        continue;
                    }
                    int mrVer = ForgeModRemapper.extractMultiReleaseVersion(name);
                    if (mrVer < 9 || mrVer > runtimeFeature) {
                        continue;
                    }
                    String mrPrefix = ForgeModRemapper.extractMultiReleasePrefix(name);
                    if (mrPrefix.isEmpty()) {
                        continue;
                    }
                    resourceName = name.substring(mrPrefix.length());
                }
                classEntries++;
                if (cl.getResource(resourceName) == null) {
                    return false;
                }
            }
        }
        return classEntries > 0;
    }

    private static void runOptionalPreMixinDump(
            FabricLauncher launcher, SrgToIntermediaryMapper mapper, PatchManifest manifest,
            Map<String, byte[]> merged, Path addedMcJar
    ) throws IOException {
        String outPath = KernelConfig.preMixinDumpOutput();
        if (outPath == null || outPath.isBlank()) return;

        long t0 = System.currentTimeMillis();
        Map<String, byte[]> addedMcBytes = new HashMap<>();
        if (addedMcJar != null && Files.exists(addedMcJar)) {
            try (ZipFile zf = new ZipFile(addedMcJar.toFile())) {
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    ZipEntry ze = en.nextElement();
                    if (!ze.getName().endsWith(".class")) continue;
                    String internal = ze.getName().substring(0, ze.getName().length() - 6);
                    try (var is = zf.getInputStream(ze)) {
                        addedMcBytes.put(internal, is.readAllBytes());
                    }
                }
            }
        }
        TreeSet<String> candidateInter = new TreeSet<>();
        for (String dot : merged.keySet()) {
            String internal = dot.replace('.', '/');
            if (isVanillaPrefix(internal)) candidateInter.add(internal);
        }
        for (PatchManifest.AddedClassEntry ac : manifest.addedClasses()) {
            if (isVanillaPrefix(ac.inter())) candidateInter.add(ac.inter());
        }
        Path[] srgJars = new Path[]{KernelConfig.vanillaSrgClientJar(), KernelConfig.vanillaSrgServerJar()};
        for (Path jar : srgJars) {
            if (jar == null || !Files.exists(jar)) continue;
            try (ZipFile zf = new ZipFile(jar.toFile())) {
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    ZipEntry ze = en.nextElement();
                    String name = ze.getName();
                    if (!name.endsWith(".class")) continue;
                    String moj = name.substring(0, name.length() - 6);
                    if (!isVanillaPrefix(moj)) continue;
                    String inter = mapper.mapClass(moj);
                    if (isVanillaPrefix(inter)) candidateInter.add(inter);
                }
            }
        }

        Path zipOut = Path.of(outPath).toAbsolutePath();
        Files.createDirectories(zipOut.getParent());
        int dumped = 0;
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zipOut))) {
            for (String inter : candidateInter) {
                String dot = inter.replace('/', '.');
                byte[] bytes = merged.get(dot);
                if (bytes == null) {
                    bytes = addedMcBytes.get(inter);
                }
                if (bytes == null) {
                    bytes = launcher.getClassByteArray(dot, false);
                }
                if (bytes == null) continue;
                zos.putNextEntry(new ZipEntry(inter + ".class"));
                zos.write(bytes);
                zos.closeEntry();
                dumped++;
            }
        }
        LOGGER.info("Dumped {} pre-Mixin vanilla/added MC classes in {}ms -> {}", dumped, System.currentTimeMillis() - t0, zipOut);
        if (KernelConfig.exitAfterPreMixinDump()) {
            System.exit(0);
        }
    }

    public static void runOptionalCrossRefVerification() {
        String outPath = KernelConfig.crossRefVerifyOutput();
        if (outPath == null || outPath.isBlank()) return;
        if (installedEngine == null || installedPatchedClasses == null) {
            throw new IllegalStateException("PatchEngine not installed before CrossClassReferenceVerifier");
        }
        try {
            Path jsonOut = Path.of(outPath).toAbsolutePath();
            String fname = jsonOut.getFileName().toString();
            String txtName = fname.endsWith(".json") ? fname.substring(0, fname.length() - 5) + ".txt" : fname + ".txt";
            Path txtOut = jsonOut.resolveSibling(txtName);
            CrossClassReferenceVerifier.verify(
                    installedEngine,
                    installedPatchedClasses,
                    FabricLauncherBase.getLauncher(),
                    installedRemappedForgeUniversal,
                    installedRemappedAddedMc,
                    jsonOut,
                    txtOut
            );
            if (KernelConfig.exitAfterCrossRefVerify()) {
                System.exit(0);
            }
        } catch (RuntimeException re) {
            throw re;
        } catch (Throwable t) {
            throw new RuntimeException("CrossClassReferenceVerifier failed", t);
        }
    }

    private static boolean isVanillaPrefix(String internal) {
        return internal.startsWith("net/minecraft/") || internal.startsWith("com/mojang/");
    }

    private static boolean shouldPreserveMixinClassInfo(ClassInfo info) {
        return info != null && info.isMixin();
    }

    static List<ForgeModDiscoverer.ExternalModEntry> sortEntriesByClassHierarchy(
            List<ForgeModDiscoverer.ExternalModEntry> entries,
            SrgToIntermediaryMapper mapper
    ) throws IOException {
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
            ForgeModRemapper.collectHierarchyFromJar(entries.get(i).originalJarPath(), mapper, sup, null, itfs);
            supersPerJar.add(sup);
            itfsPerJar.add(itfs);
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
        PriorityQueue<Integer> ready = new PriorityQueue<>();
        for (int i = 0; i < n; i++) {
            if (indegree[i] == 0) {
                ready.add(i);
            }
        }
        List<ForgeModDiscoverer.ExternalModEntry> ordered = new ArrayList<>(n);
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

    private static int evictStaleClassInfo(Set<String> transformedInternal) {
        return evictStaleClassInfoHierarchy(transformedInternal, installedPatchedClasses, false);
    }

    private static int evictStaleClassInfo(Set<String> transformedInternal, Map<String, byte[]> latestBytesByDot) {
        return evictStaleClassInfoHierarchy(transformedInternal, latestBytesByDot, false);
    }

    public static int evictStaleClassInfoHierarchy(Set<String> transformedInternal) {
        return evictStaleClassInfo(transformedInternal, installedPatchedClasses);
    }

    @SuppressWarnings("unchecked")
    public static int evictStaleClassInfoHierarchy(
            Set<String> transformedInternal,
            Map<String, byte[]> latestBytesByDot,
            boolean repopulateRoots
    ) {
        if (transformedInternal == null || transformedInternal.isEmpty()) {
            return 0;
        }
        synchronized (ArtynisMixinErrorHandler.resolveMixinMonitor()) {
            return evictStaleClassInfoLocked(transformedInternal, latestBytesByDot, repopulateRoots);
        }
    }

    @SuppressWarnings("unchecked")
    private static int evictStaleClassInfoLocked(
            Set<String> transformedInternal,
            Map<String, byte[]> latestBytesByDot,
            boolean repopulateRoots
    ) {
        Set<String> invalidatedNames = new HashSet<>(transformedInternal);
        int removed = 0;

        try {
            Field cacheField = ClassInfo.class.getDeclaredField("cache");
            cacheField.setAccessible(true);
            Map<String, ClassInfo> cache = (Map<String, ClassInfo>) cacheField.get(null);
            if (cache != null && !cache.isEmpty()) {
                Field superNameField = ClassInfo.class.getDeclaredField("superName");
                superNameField.setAccessible(true);
                Field outerNameField = ClassInfo.class.getDeclaredField("outerName");
                outerNameField.setAccessible(true);
                Field interfacesField = ClassInfo.class.getDeclaredField("interfaces");
                interfacesField.setAccessible(true);
                Field superClassField = ClassInfo.class.getDeclaredField("superClass");
                superClassField.setAccessible(true);
                Field outerClassField = ClassInfo.class.getDeclaredField("outerClass");
                outerClassField.setAccessible(true);
                Field mixinsField = ClassInfo.class.getDeclaredField("mixins");
                mixinsField.setAccessible(true);

                Set<ClassInfo> evictedInstances = Collections.newSetFromMap(new IdentityHashMap<>());
                Map<String, Set<Object>> preservedTargetMixins = new LinkedHashMap<>();

                // A prepared Mixin class keeps its ClassInfo, so hand it the new bytes instead of dropping it.
                if (latestBytesByDot != null) {
                    for (String internal : transformedInternal) {
                        ClassInfo existing = cache.get(internal);
                        if (existing == null || !shouldPreserveMixinClassInfo(existing)) {
                            continue;
                        }
                        String dot = internal.replace('/', '.');
                        byte[] updatedBytes = latestBytesByDot.get(dot);
                        if (updatedBytes != null) {
                            MixinAutoAdapter.reloadPreparedMixinBytes(null, dot, updatedBytes);
                        }
                    }
                }

                boolean progressed = true;
                while (progressed) {
                    progressed = false;
                    for (Map.Entry<String, ClassInfo> entry : new ArrayList<>(cache.entrySet())) {
                        String key = entry.getKey();
                        ClassInfo info = entry.getValue();
                        if (info == null || "java/lang/Object".equals(key)) {
                            continue;
                        }

                        ClassInfo cachedSup = (ClassInfo) superClassField.get(info);
                        ClassInfo cachedOut = (ClassInfo) outerClassField.get(info);
                        boolean supRefStale = cachedSup != null
                                && (evictedInstances.contains(cachedSup) || invalidatedNames.contains(cachedSup.getName()));
                        boolean outRefStale = cachedOut != null
                                && (evictedInstances.contains(cachedOut) || invalidatedNames.contains(cachedOut.getName()));

                        boolean stale = invalidatedNames.contains(key) || supRefStale || outRefStale;
                        if (!stale) {
                            String supName = (String) superNameField.get(info);
                            if (supName != null && invalidatedNames.contains(supName)) {
                                stale = true;
                            }
                        }
                        if (!stale) {
                            String outName = (String) outerNameField.get(info);
                            if (outName != null && invalidatedNames.contains(outName)) {
                                stale = true;
                            }
                        }
                        if (!stale) {
                            Set<String> itfs = (Set<String>) interfacesField.get(info);
                            if (itfs != null) {
                                for (String itf : itfs) {
                                    if (invalidatedNames.contains(itf)) {
                                        stale = true;
                                        break;
                                    }
                                }
                            }
                        }

                        if (!stale) {
                            continue;
                        }

                        if (shouldPreserveMixinClassInfo(info)) {
                            if (supRefStale) {
                                superClassField.set(info, null);
                            }
                            if (outRefStale) {
                                outerClassField.set(info, null);
                            }
                            continue;
                        }

                        Set<Object> attachedMixins = (Set<Object>) mixinsField.get(info);
                        if (attachedMixins != null && !attachedMixins.isEmpty()) {
                            preservedTargetMixins.computeIfAbsent(key, k -> new LinkedHashSet<>()).addAll(attachedMixins);
                        }

                        if (cache.remove(key, info)) {
                            removed++;
                            evictedInstances.add(info);
                            invalidatedNames.add(key);
                            progressed = true;
                        }
                    }
                }

                // Repopulate compressed ClassInfo (flags=0) for roots when requested (e.g. REACTIVE
                // fallback retries) or whenever an evicted target already carried prepared MixinInfo entries.
                Set<String> toRepopulate = new LinkedHashSet<>();
                if (repopulateRoots) {
                    for (String root : transformedInternal) {
                        if (root != null && !root.isEmpty()) {
                            toRepopulate.add(root);
                        }
                    }
                }
                toRepopulate.addAll(preservedTargetMixins.keySet());

                if (!toRepopulate.isEmpty()) {
                    java.lang.reflect.Constructor<ClassInfo> ciCtor = null;
                    Field mixinTargetClassesField = null;
                    boolean mixinTargetClassesResolved = false;
                    for (String target : toRepopulate) {
                        ClassInfo existingNow = cache.get(target);
                        if (existingNow != null && shouldPreserveMixinClassInfo(existingNow)) {
                            continue;
                        }
                        ClassInfo refreshed = null;
                        byte[] latestBytes = null;
                        if (latestBytesByDot != null) {
                            latestBytes = latestBytesByDot.get(target.replace('/', '.'));
                            if (latestBytes == null) {
                                latestBytes = latestBytesByDot.get(target);
                            }
                        }
                        if (latestBytes != null) {
                            cache.remove(target);
                            if (ciCtor == null) {
                                ciCtor = ClassInfo.class.getDeclaredConstructor(ClassNode.class);
                                ciCtor.setAccessible(true);
                            }
                            ClassNode cn = new ClassNode();
                            new ClassReader(latestBytes).accept(cn, 0);
                            refreshed = ciCtor.newInstance(cn);
                            cache.put(target, refreshed);
                        }
                        if (refreshed == null) {
                            try {
                                refreshed = ClassInfo.forName(target);
                            } catch (Throwable t) {
                                LOGGER.debug("ClassInfo.forName fallback unavailable for {}: {}", target, t.toString());
                                refreshed = null;
                            }
                        }
                        if (refreshed != null) {
                            Set<Object> savedMixins = preservedTargetMixins.get(target);
                            if (savedMixins != null && !savedMixins.isEmpty()) {
                                Set<Object> refreshedMixins = (Set<Object>) mixinsField.get(refreshed);
                                if (refreshedMixins != null) {
                                    refreshedMixins.addAll(savedMixins);
                                }
                                for (Object mi : savedMixins) {
                                    if (mi == null) continue;
                                    if (!mixinTargetClassesResolved) {
                                        mixinTargetClassesResolved = true;
                                        try {
                                            mixinTargetClassesField = mi.getClass().getDeclaredField("targetClasses");
                                            mixinTargetClassesField.setAccessible(true);
                                        } catch (ReflectiveOperationException e) {
                                            LOGGER.debug("Could not access MixinInfo.targetClasses: {}", e.toString());
                                            mixinTargetClassesField = null;
                                        }
                                    }
                                    if (mixinTargetClassesField != null) {
                                        try {
                                            List<ClassInfo> tcs = (List<ClassInfo>) mixinTargetClassesField.get(mi);
                                            if (tcs != null) {
                                                for (int idx = 0; idx < tcs.size(); idx++) {
                                                    ClassInfo tc = tcs.get(idx);
                                                    if (tc != null && target.equals(tc.getName())) {
                                                        tcs.set(idx, refreshed);
                                                    }
                                                }
                                            }
                                        } catch (ReflectiveOperationException e) {
                                            LOGGER.debug("Could not refresh MixinInfo.targetClasses for {}: {}", target, e.toString());
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } catch (Throwable t) {
            LOGGER.warn("Could not inspect ClassInfo.cache for stale entries: {}", t.toString());
        }

        // Evict Sponge Mixin's static LVT cache (Locals.calculatedLocalVariables, keyed by
        // "<internalName>.<methodName><methodDesc>") for all directly and transitively invalidated classes.
        try {
            Class<?> localsCls = Class.forName("org.spongepowered.asm.util.Locals", false, ClassInfo.class.getClassLoader());
            Field lvtField = localsCls.getDeclaredField("calculatedLocalVariables");
            lvtField.setAccessible(true);
            Map<String, ?> lvtCache = (Map<String, ?>) lvtField.get(null);
            if (lvtCache != null && !lvtCache.isEmpty()) {
                for (String internal : invalidatedNames) {
                    if (internal == null || internal.isEmpty()) continue;
                    String prefix = internal + ".";
                    lvtCache.keySet().removeIf(k -> k != null && k.startsWith(prefix));
                }
            }
        } catch (ReflectiveOperationException e) {
            LOGGER.warn("Could not evict Locals.calculatedLocalVariables for transformed classes: {}", e.toString());
        }

        return removed;
    }

    public static void initializeFml() {
        if (!KernelConfig.isEnabled()) return;
        if (installedMapper == null || installedRemappedForgeUniversal == null) {
            throw new IllegalStateException("PatchEngine not installed before FML bootstrap");
        }
        ArtynisFmlBootstrap.initialize(installedMapper, installedRemappedForgeUniversal);
    }

    public static void runOptionalBytecodeVerification() {
        String verifyOut = KernelConfig.bytecodeVerifyOutput();
        if (verifyOut == null || verifyOut.isBlank()) return;
        if (installedEngine == null || installedPatchedClasses == null) {
            throw new IllegalStateException("PatchEngine not installed before BytecodeVerifier");
        }
        try {
            BytecodeVerifier.VerifyReport report = BytecodeVerifier.verify(
                    installedEngine,
                    installedPatchedClasses,
                    FabricLauncherBase.getLauncher().getTargetClassLoader(),
                    Path.of(verifyOut)
            );
            if (KernelConfig.exitAfterBytecodeVerify()) {
                System.exit(report.passed() ? 0 : 2);
            }
            if (!report.passed()) {
                throw new IllegalStateException("BytecodeVerifier failed: insnMismatches="
                        + report.instructionMismatches().size()
                        + ", asmErrors=" + report.asmVerifyErrors().size()
                        + ", fieldErrors=" + report.fieldRefErrors().size());
            }
        } catch (RuntimeException re) {
            throw re;
        } catch (Throwable t) {
            throw new RuntimeException("BytecodeVerifier failed", t);
        }
    }

    private static java.net.URLClassLoader resolveBackingUrlClassLoader(ClassLoader targetCl)
            throws ReflectiveOperationException {
        if (targetCl instanceof java.net.URLClassLoader ucl) {
            return ucl;
        }
        if (targetCl != null
                && "net.fabricmc.loader.impl.launch.knot.KnotClassLoader".equals(targetCl.getClass().getName())) {
            Field urlLoaderField = targetCl.getClass().getDeclaredField("urlLoader");
            urlLoaderField.setAccessible(true);
            return (java.net.URLClassLoader) urlLoaderField.get(targetCl);
        }
        return null;
    }

    private static void replaceUrlClassLoaderUrlsInPlace(
            java.net.URLClassLoader backingUrlLoader,
            List<java.net.URL> newUrls
    ) throws ReflectiveOperationException {
        Field ucpField = java.net.URLClassLoader.class.getDeclaredField("ucp");
        Field unsafeField = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        sun.misc.Unsafe unsafe = (sun.misc.Unsafe) unsafeField.get(null);
        long ucpOffset = unsafe.objectFieldOffset(ucpField);
        java.net.URLClassLoader donor = new java.net.URLClassLoader(
                newUrls.toArray(new java.net.URL[0]), null
        );
        Object freshUcp = unsafe.getObject(donor, ucpOffset);
        unsafe.putObjectVolatile(backingUrlLoader, ucpOffset, freshUcp);
    }

    private static void upgradePreLangJarOnClassLoader(
            FabricLauncher launcher,
            Path earlyPreLangJar,
            Path finalRemappedJar
    ) {
        try {
            java.net.URL earlyUrl = earlyPreLangJar.toUri().toURL();
            java.net.URL finalUrl = finalRemappedJar.toUri().toURL();
            java.net.URLClassLoader backingUrlLoader = resolveBackingUrlClassLoader(launcher.getTargetClassLoader());
            if (backingUrlLoader != null) {
                java.net.URL[] existingUrls = backingUrlLoader.getURLs();
                List<java.net.URL> updated = new ArrayList<>(existingUrls.length + 1);
                boolean replaced = false;
                for (java.net.URL u : existingUrls) {
                    if (earlyUrl.equals(u)) {
                        if (!replaced) {
                            updated.add(finalUrl);
                            replaced = true;
                        }
                    } else if (!finalUrl.equals(u)) {
                        updated.add(u);
                    }
                }
                if (!replaced) {
                    updated.add(0, finalUrl);
                }
                replaceUrlClassLoaderUrlsInPlace(backingUrlLoader, updated);
            } else {
                launcher.addToClassPath(finalRemappedJar);
            }
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Failed to upgrade pre-language jar " + earlyPreLangJar + " -> " + finalRemappedJar, e
            );
        }
    }

    private static void prependD28MergedJarToClassLoader(
            FabricLauncher launcher,
            Map<String, byte[]> mergedColliding
    ) throws Exception {
        TreeMap<String, byte[]> sorted = new TreeMap<>(mergedColliding);
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        for (Map.Entry<String, byte[]> e : sorted.entrySet()) {
            md.update(e.getKey().getBytes(StandardCharsets.UTF_8));
            md.update((byte) 0);
            md.update(e.getValue());
            md.update((byte) 0);
        }
        byte[] digest = md.digest();
        StringBuilder fullHex = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            fullHex.append(Character.forDigit((b >> 4) & 0xF, 16));
            fullHex.append(Character.forDigit(b & 0xF, 16));
        }
        String hex = fullHex.substring(0, 16);
        Path outDir = KernelConfig.remappedCacheDir();
        Files.createDirectories(outDir);
        Path mergedJar = outDir.resolve("d28-merged-collisions-" + hex + ".jar");
        Path stampFile = outDir.resolve("d28-merged-collisions-" + hex + ".jar.stamp");
        String expectedPrefix = CacheStamp.kernelFingerprint("d28-merge-v1")
                + "|classes=" + sorted.size()
                + "|content=" + fullHex;
        if (!CacheStamp.matches(stampFile, expectedPrefix, mergedJar)) {
            Path tmp = CacheStamp.createTempSibling(mergedJar, ".tmp");
            try {
                try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(tmp))) {
                    for (Map.Entry<String, byte[]> e : sorted.entrySet()) {
                        ZipEntry ze = new ZipEntry(e.getKey().replace('.', '/') + ".class");
                        ze.setTime(0L);
                        zos.putNextEntry(ze);
                        zos.write(e.getValue());
                        zos.closeEntry();
                    }
                }
                CacheStamp.moveAtomically(tmp, mergedJar);
                CacheStamp.writeAtomically(stampFile, CacheStamp.stampFor(expectedPrefix, mergedJar));
            } catch (IOException | RuntimeException writeErr) {
                Files.deleteIfExists(tmp);
                throw writeErr;
            }
        }

        launcher.addToClassPath(mergedJar);
        ArtynisCollisionDispatch.registerForgeCodeSource(mergedJar);

        java.net.URLClassLoader backingUrlLoader = resolveBackingUrlClassLoader(launcher.getTargetClassLoader());
        if (backingUrlLoader != null) {
            java.net.URL mergedUrl = mergedJar.toUri().toURL();
            java.net.URL[] existingUrls = backingUrlLoader.getURLs();
            List<java.net.URL> reordered = new ArrayList<>(existingUrls.length + 1);
            reordered.add(mergedUrl);
            for (java.net.URL u : existingUrls) {
                if (!mergedUrl.equals(u)) {
                    reordered.add(u);
                }
            }
            replaceUrlClassLoaderUrlsInPlace(backingUrlLoader, reordered);
            LOGGER.info("Prepended D28 merged collision jar {} ({} class(es)) in-place on {}",
                    mergedJar.getFileName(), mergedColliding.size(), launcher.getTargetClassLoader().getClass().getSimpleName());
        }
    }
}
