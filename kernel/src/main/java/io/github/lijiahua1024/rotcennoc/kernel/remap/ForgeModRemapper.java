package io.github.lijiahua1024.rotcennoc.kernel.remap;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisFrapiBridge;
import io.github.lijiahua1024.rotcennoc.kernel.cache.CacheStamp;
import io.github.lijiahua1024.rotcennoc.kernel.patch.AccessTransformerApplier;
import io.github.lijiahua1024.rotcennoc.kernel.patch.EventSubclassApplier;
import io.github.lijiahua1024.rotcennoc.kernel.patch.FmlBytecodeTransforms;
import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchManifest;
import io.github.lijiahua1024.rotcennoc.kernel.patch.SafeClassWriter;
import net.minecraftforge.api.distmarker.Dist;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Remaps external Forge mod jars and Jar-in-Jar library jars from SRG/Mojang to Fabric Intermediary,
 * including LDC string literals, runtime reflection call sites, Mixin refmaps and annotations,
 * per-mod Access Transformers targeting mod classes, and D17 FML/EventBus transforms
 * (CapabilityTokenSubclass, ObjectHolderDefinalize, EventAccessTransformer, EventSubclassTransformer,
 * RuntimeEnumExtender).
 *
 * Results are cached on disk keyed by SHA-256 of the source jar, our kernel fingerprint/version,
 * and the active dependency/AT context so any change to the jar or our kernel automatically invalidates
 * and regenerates the cached jar.
 */
public final class ForgeModRemapper {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-mod-remapper");
    public static final String MOD_REMAP_SCHEMA_VERSION = "modremap-v11-47.4.32";

    private static final String REFLECTION_BRIDGE_INTERNAL =
            "io/github/lijiahua1024/rotcennoc/kernel/remap/ArtynisReflectionBridge";
    private static final Pattern SRG_FIELD_RE = Pattern.compile("^f_\\d+_$");
    private static final Pattern SRG_METHOD_RE = Pattern.compile("^m_\\d+_$");
    private static final Pattern MULTI_RELEASE_PREFIX_RE = Pattern.compile("^(META-INF/versions/(\\d+)/)(.+)$");

    private static volatile String cachedKernelFingerprint;

    public record RemapSummary(
            Path remappedJarPath,
            boolean cacheHit,
            int classCount,
            int remappedStrings,
            int rewrittenReflectionCalls,
            int remappedRefmaps,
            int remappedMixinClasses
    ) {}

    private ForgeModRemapper() {}

    /**
     * Collects superName mappings from a jar (such as remapped forge-universal and external mod jars)
     * so EventSubclassApplier can detect custom mod Event subclasses at arbitrary inheritance depth.
     */
    public static void collectSuperMapFromJar(
            Path jarPath,
            SrgToIntermediaryMapper mapper,
            Map<String, String> superMap,
            Map<String, SafeClassWriter.Meta> metas
    ) throws IOException {
        collectHierarchyFromJar(jarPath, mapper, superMap, metas, null);
    }

    public static void collectHierarchyFromJar(
            Path jarPath,
            SrgToIntermediaryMapper mapper,
            Map<String, String> superMap,
            Map<String, SafeClassWriter.Meta> metas,
            Map<String, List<String>> interfacesMap
    ) throws IOException {
        if (jarPath == null || !Files.isRegularFile(jarPath)) return;
        record ParsedClassHeader(int version, String superName, boolean isInterface, List<String> interfaces) {}
        Map<String, ParsedClassHeader> bestInJar = new LinkedHashMap<>();
        try (ZipFile zf = new ZipFile(jarPath.toFile())) {
            boolean multiRelease = isMultiReleaseZip(zf);
            int runtimeFeature = Runtime.version().feature();
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                String entryName = ze.getName();
                if (ze.isDirectory() || !entryName.endsWith(".class")
                        || entryName.equals("module-info.class") || entryName.endsWith("/module-info.class")) {
                    continue;
                }
                int mrVer = extractMultiReleaseVersion(entryName);
                if (entryName.startsWith("META-INF/")) {
                    if (!multiRelease || mrVer < 9 || mrVer > runtimeFeature) {
                        continue;
                    }
                }
                int effVer = mrVer >= 9 ? mrVer : 8;
                try (InputStream is = zf.getInputStream(ze)) {
                    ClassReader cr = new ClassReader(is);
                    String rawName = cr.getClassName();
                    if ("module-info".equals(rawName)) {
                        continue;
                    }
                    String name = mapper != null ? mapper.mapClass(rawName) : rawName;
                    ParsedClassHeader prev = bestInJar.get(name);
                    if (prev != null && prev.version() >= effVer) {
                        continue;
                    }
                    String rawSuper = cr.getSuperName();
                    String mappedSuper = (rawSuper != null && mapper != null) ? mapper.mapClass(rawSuper) : rawSuper;
                    String[] rawItfs = cr.getInterfaces();
                    List<String> mappedItfs;
                    if (rawItfs == null || rawItfs.length == 0) {
                        mappedItfs = List.of();
                    } else {
                        List<String> tmp = new ArrayList<>(rawItfs.length);
                        for (String itf : rawItfs) {
                            tmp.add(mapper != null ? mapper.mapClass(itf) : itf);
                        }
                        mappedItfs = List.copyOf(tmp);
                    }
                    bestInJar.put(name, new ParsedClassHeader(
                            effVer,
                            mappedSuper,
                            (cr.getAccess() & Opcodes.ACC_INTERFACE) != 0,
                            mappedItfs
                    ));
                }
            }
        }
        for (Map.Entry<String, ParsedClassHeader> e : bestInJar.entrySet()) {
            String name = e.getKey();
            ParsedClassHeader h = e.getValue();
            if (superMap != null && h.superName() != null) {
                superMap.putIfAbsent(name, h.superName());
            }
            if (metas != null) {
                metas.putIfAbsent(name, new SafeClassWriter.Meta(h.superName(), h.isInterface(), h.interfaces()));
            }
            if (interfacesMap != null) {
                interfacesMap.putIfAbsent(name, h.interfaces());
            }
        }
    }

    public static boolean isMultiReleaseZip(ZipFile zf) {
        ZipEntry mfEntry = zf.getEntry(java.util.jar.JarFile.MANIFEST_NAME);
        if (mfEntry == null) {
            return false;
        }
        try (InputStream is = zf.getInputStream(mfEntry)) {
            Manifest mf = new Manifest(is);
            return "true".equalsIgnoreCase(mf.getMainAttributes().getValue("Multi-Release"));
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean isMultiReleaseManifestBytes(byte[] mfBytes) {
        if (mfBytes == null || mfBytes.length == 0) {
            return false;
        }
        try {
            Manifest mf = new Manifest(new ByteArrayInputStream(mfBytes));
            return "true".equalsIgnoreCase(mf.getMainAttributes().getValue("Multi-Release"));
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * Computes a stable fingerprint of our kernel artifact (version + SHA-256 of kernel jar/classes)
     * so updating our kernel invalidates all cached remapped mod jars.
     */
    public static String isolatedMixinConfigName(String jarSha256, String rawConfigPath) {
        String norm = rawConfigPath.startsWith("/") ? rawConfigPath.substring(1) : rawConfigPath;
        String tag = (jarSha256 == null || jarSha256.isEmpty()
                ? "000000000000"
                : jarSha256.substring(0, Math.min(12, jarSha256.length()))).toLowerCase(Locale.ROOT);
        String flat = norm.replaceAll("[^a-zA-Z0-9._-]", "_");
        if (!flat.endsWith(".json")) {
            flat = flat + ".json";
        }
        return "artynis_forge_" + tag + "_" + flat;
    }

    public static String isolatedRefmapName(String jarSha256, String rawRefmapPath) {
        String norm = rawRefmapPath.startsWith("/") ? rawRefmapPath.substring(1) : rawRefmapPath;
        String tag = (jarSha256 == null || jarSha256.isEmpty()
                ? "000000000000"
                : jarSha256.substring(0, Math.min(12, jarSha256.length()))).toLowerCase(Locale.ROOT);
        String flat = norm.replaceAll("[^a-zA-Z0-9._-]", "_");
        if (!flat.endsWith(".json")) {
            flat = flat + ".json";
        }
        return "artynis_refmap_" + tag + "_" + flat;
    }

    public static String kernelFingerprint() {
        String existing = cachedKernelFingerprint;
        if (existing != null) return existing;
        String fp = CacheStamp.kernelFingerprint(MOD_REMAP_SCHEMA_VERSION);
        cachedKernelFingerprint = fp;
        return fp;
    }

    public static RemapSummary remapJar(
            Path srcJar,
            String srcSha256,
            List<String> declaredMixinConfigs,
            String contextDigest,
            SrgToIntermediaryMapper mapper,
            Remapper remapper,
            FmlBytecodeTransforms fml,
            Map<String, String> sharedSuperMap,
            Map<String, SafeClassWriter.Meta> sharedMetas,
            Map<String, List<PatchManifest.AccessTransformerEntry>> modClassAts,
            ClassLoader hierarchyLoader
    ) throws IOException {
        return remapJar(
                srcJar, srcSha256, declaredMixinConfigs, contextDigest, mapper, remapper,
                fml, sharedSuperMap, sharedMetas, modClassAts, hierarchyLoader, null
        );
    }

    public static RemapSummary remapJar(
            Path srcJar,
            String srcSha256,
            List<String> declaredMixinConfigs,
            String contextDigest,
            SrgToIntermediaryMapper mapper,
            Remapper remapper,
            FmlBytecodeTransforms fml,
            Map<String, String> sharedSuperMap,
            Map<String, SafeClassWriter.Meta> sharedMetas,
            Map<String, List<PatchManifest.AccessTransformerEntry>> modClassAts,
            ClassLoader hierarchyLoader,
            SyntheticLambdaResolver lambdaResolver
    ) throws IOException {
        return remapJar(
                srcJar, srcSha256, declaredMixinConfigs, contextDigest, mapper, remapper,
                fml, sharedSuperMap, sharedMetas, modClassAts, hierarchyLoader, lambdaResolver, null
        );
    }

    public static RemapSummary remapJar(
            Path srcJar,
            String srcSha256,
            List<String> declaredMixinConfigs,
            String contextDigest,
            SrgToIntermediaryMapper mapper,
            Remapper remapper,
            FmlBytecodeTransforms fml,
            Map<String, String> sharedSuperMap,
            Map<String, SafeClassWriter.Meta> sharedMetas,
            Map<String, List<PatchManifest.AccessTransformerEntry>> modClassAts,
            ClassLoader hierarchyLoader,
            SyntheticLambdaResolver lambdaResolver,
            Dist targetDist
    ) throws IOException {
        return remapJar(
                srcJar, srcSha256, declaredMixinConfigs, contextDigest, mapper, remapper,
                fml, sharedSuperMap, sharedMetas, Map.of(), modClassAts, hierarchyLoader, lambdaResolver, targetDist
        );
    }

    public static RemapSummary remapJar(
            Path srcJar,
            String srcSha256,
            List<String> declaredMixinConfigs,
            String contextDigest,
            SrgToIntermediaryMapper mapper,
            Remapper remapper,
            FmlBytecodeTransforms fml,
            Map<String, String> sharedSuperMap,
            Map<String, SafeClassWriter.Meta> sharedMetas,
            Map<String, List<String>> sharedInterfacesMap,
            Map<String, List<PatchManifest.AccessTransformerEntry>> modClassAts,
            ClassLoader hierarchyLoader,
            SyntheticLambdaResolver lambdaResolver,
            Dist targetDist
    ) throws IOException {
        return remapJarToDir(
                KernelConfig.remappedCacheDir().resolve("mods"),
                srcJar, srcSha256, declaredMixinConfigs, contextDigest,
                mapper, remapper, fml, sharedSuperMap, sharedMetas, sharedInterfacesMap,
                modClassAts, hierarchyLoader, lambdaResolver, targetDist
        );
    }

    public static RemapSummary remapJarToDir(
            Path outDir,
            Path srcJar,
            String srcSha256,
            List<String> declaredMixinConfigs,
            String contextDigest,
            SrgToIntermediaryMapper mapper,
            Remapper remapper,
            FmlBytecodeTransforms fml,
            Map<String, String> sharedSuperMap,
            Map<String, SafeClassWriter.Meta> sharedMetas,
            Map<String, List<String>> sharedInterfacesMap,
            Map<String, List<PatchManifest.AccessTransformerEntry>> modClassAts,
            ClassLoader hierarchyLoader,
            SyntheticLambdaResolver lambdaResolver,
            Dist targetDist
    ) throws IOException {
        Files.createDirectories(outDir);

        String safeName = srcJar.getFileName().toString().replaceAll("[^a-zA-Z0-9._-]", "_");
        String hashPrefix = srcSha256.substring(0, Math.min(16, srcSha256.length()));
        String distTag = targetDist != null ? (targetDist.name().toLowerCase(Locale.ROOT) + "-") : "";
        Path outJar = outDir.resolve(hashPrefix + "-" + distTag + safeName);
        Path stampFile = outDir.resolve(hashPrefix + "-" + distTag + safeName + ".stamp");
        boolean frapiAvailable = ArtynisFrapiBridge.isFrapiAvailable(
                hierarchyLoader, targetDist == Dist.DEDICATED_SERVER
        );
        boolean fabricBakedModelAvailable = hierarchyLoader != null
                && hierarchyLoader.getResource(ForgeModelFrapiSynthesizer.FABRIC_BAKED_MODEL_INTERNAL + ".class") != null;
        String hierarchyDigest = computeSharedHierarchyDigest(sharedSuperMap, sharedMetas, sharedInterfacesMap);
        String cfgAtDigest = computeConfigAndAtDigest(declaredMixinConfigs, modClassAts);
        String expectedStamp = kernelFingerprint()
                + "|" + srcSha256
                + "|" + (targetDist != null ? targetDist.name() : "ANY")
                + "|java=" + Runtime.version().feature()
                + "|frapi=" + frapiAvailable
                + "|fbm=" + fabricBakedModelAvailable
                + "|hasLambda=" + (lambdaResolver != null)
                + "|hier=" + hierarchyDigest
                + "|cfgAt=" + cfgAtDigest
                + "|" + (contextDigest != null ? contextDigest : "");

        if (modStampMatches(stampFile, expectedStamp, outJar, lambdaResolver)) {
            LOGGER.debug("Mod remap cache HIT for {} -> {}", srcJar.getFileName(), outJar.getFileName());
            return new RemapSummary(outJar, true, 0, 0, 0, 0, 0);
        }

        long t0 = System.currentTimeMillis();

        // Pass 0: read all raw zip entries (stripping JAR signatures, sanitizing MANIFEST.MF)
        Map<String, byte[]> rawClasses = new LinkedHashMap<>();
        Map<String, byte[]> rawResources = new LinkedHashMap<>();
        Set<String> refmapPaths = new LinkedHashSet<>();
        Set<String> declaredMixinInternals = new LinkedHashSet<>();

        try (ZipFile zf = new ZipFile(srcJar.toFile())) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (ze.isDirectory()) continue;
                String name = ze.getName();
                if (isSignatureFile(name)) continue;
                byte[] raw;
                try (InputStream is = zf.getInputStream(ze)) {
                    raw = is.readAllBytes();
                }
                if (name.endsWith(".class")) {
                    int mrVer = extractMultiReleaseVersion(name);
                    if (mrVer > Runtime.version().feature()) {
                        rawResources.putIfAbsent(name, raw);
                    } else {
                        rawClasses.putIfAbsent(name.substring(0, name.length() - 6), raw);
                    }
                } else {
                    if ("META-INF/MANIFEST.MF".equals(name)) {
                        raw = sanitizeManifest(raw);
                    }
                    rawResources.putIfAbsent(name, raw);
                }
            }
        }

        // Parse declared Mixin config JSONs AND auto-discover any additional Mixin config JSONs
        // bundled inside the jar (e.g. configs registered dynamically via IMixinConnector).
        Set<String> declaredMixinConfigSet = new LinkedHashSet<>();
        Set<String> candidateMixinConfigs = new LinkedHashSet<>();
        if (declaredMixinConfigs != null) {
            for (String cfgPath : declaredMixinConfigs) {
                String norm = cfgPath.startsWith("/") ? cfgPath.substring(1) : cfgPath;
                declaredMixinConfigSet.add(norm);
                candidateMixinConfigs.add(norm);
            }
        }
        for (Map.Entry<String, byte[]> re : rawResources.entrySet()) {
            String rname = re.getKey();
            if (!rname.endsWith(".json") || rname.startsWith("assets/") || rname.startsWith("data/") || rname.startsWith("META-INF/")) {
                continue;
            }
            if (candidateMixinConfigs.contains(rname)) continue;
            byte[] bytes = re.getValue();
            if (bytes.length < 20 || bytes.length > 262_144) continue;
            try {
                JsonElement el = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8));
                if (!el.isJsonObject()) continue;
                JsonObject obj = el.getAsJsonObject();
                if (obj.has("package") && obj.get("package").isJsonPrimitive()
                        && (obj.has("mixins") || obj.has("client") || obj.has("server") || obj.has("refmap"))) {
                    candidateMixinConfigs.add(rname);
                }
            } catch (Exception e) {
                LOGGER.debug("Skipping non-Mixin JSON candidate {} in {}: {}", rname, srcJar.getFileName(), e.toString());
            }
        }

        for (String normCfg : candidateMixinConfigs) {
            byte[] cfgBytes = rawResources.get(normCfg);
            if (cfgBytes == null) continue;
            try {
                JsonObject cfgObj = JsonParser.parseString(new String(cfgBytes, StandardCharsets.UTF_8)).getAsJsonObject();
                if (cfgObj.has("refmap") && cfgObj.get("refmap").isJsonPrimitive()) {
                    String rm = cfgObj.get("refmap").getAsString().trim();
                    if (!rm.isEmpty()) {
                        refmapPaths.add(rm.startsWith("/") ? rm.substring(1) : rm);
                    }
                }
                String pkg = cfgObj.has("package") && cfgObj.get("package").isJsonPrimitive()
                        ? cfgObj.get("package").getAsString().replace('.', '/') : "";
                for (String arrKey : new String[]{"mixins", "client", "server"}) {
                    if (cfgObj.has(arrKey) && cfgObj.get(arrKey).isJsonArray()) {
                        for (JsonElement el : cfgObj.getAsJsonArray(arrKey)) {
                            if (el.isJsonPrimitive()) {
                                String rel = el.getAsString().replace('.', '/');
                                declaredMixinInternals.add(pkg.isEmpty() ? rel : (pkg + "/" + rel));
                            }
                        }
                    }
                }
            } catch (Exception e) {
                if (declaredMixinConfigSet.contains(normCfg)) {
                    throw new IOException("Failed to parse declared Mixin config " + normCfg + " in " + srcJar.getFileName(), e);
                }
                LOGGER.warn("Failed to parse auto-discovered Mixin config {} in {}: {}", normCfg, srcJar.getFileName(), e.toString());
            }
        }

        // Compute active runtime Multi-Release version per base internal class name
        boolean multiReleaseJar = isMultiReleaseManifestBytes(rawResources.get(java.util.jar.JarFile.MANIFEST_NAME));
        int runtimeFeature = Runtime.version().feature();
        Map<String, Integer> activeMrVersionByBase = new HashMap<>();
        for (String origEntryKey : rawClasses.keySet()) {
            int mrVer = extractMultiReleaseVersion(origEntryKey);
            if (origEntryKey.startsWith("META-INF/")) {
                if (!multiReleaseJar || mrVer < 9 || mrVer > runtimeFeature) {
                    continue;
                }
            }
            String mrPrefix = extractMultiReleasePrefix(origEntryKey);
            String baseInternal = (mrPrefix != null && !mrPrefix.isEmpty())
                    ? origEntryKey.substring(mrPrefix.length()) : origEntryKey;
            if ("module-info".equals(baseInternal) || baseInternal.endsWith("/module-info")) {
                continue;
            }
            int effVer = mrVer >= 9 ? mrVer : 8;
            activeMrVersionByBase.merge(baseInternal, effVer, Math::max);
        }

        // Pass 1: inspect raw SRG ClassNodes for original @Mixin target classes and original method descriptors
        Map<String, List<String>> originalMixinTargets = new HashMap<>();
        Map<String, Map<String, String>> originalMethodMojDescsByClass = new HashMap<>();
        for (Map.Entry<String, byte[]> ce : rawClasses.entrySet()) {
            String origEntryKey = ce.getKey();
            String mrPrefix = extractMultiReleasePrefix(origEntryKey);
            boolean isMrEntry = mrPrefix != null && !mrPrefix.isEmpty();
            String baseInternal = isMrEntry ? origEntryKey.substring(mrPrefix.length()) : origEntryKey;
            int mrVer = extractMultiReleaseVersion(origEntryKey);
            int effVer = mrVer >= 9 ? mrVer : 8;
            boolean isActiveRuntimeEntry = (!isMrEntry || (multiReleaseJar && mrVer >= 9 && mrVer <= runtimeFeature))
                    && effVer == activeMrVersionByBase.getOrDefault(baseInternal, 8);
            ClassNode rawNode = new ClassNode();
            new ClassReader(ce.getValue()).accept(rawNode, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            if (declaredMixinInternals.contains(baseInternal) || MixinRemapper.isMixinClass(rawNode)) {
                declaredMixinInternals.add(baseInternal);
                List<String> targets = MixinRemapper.extractOriginalMixinTargets(rawNode);
                Map<String, String> descMap = new HashMap<>();
                if (rawNode.methods != null) {
                    for (MethodNode mn : rawNode.methods) {
                        String interDesc = remapper.mapMethodDesc(mn.desc);
                        descMap.put(mn.name + interDesc, mn.desc);
                    }
                }
                if (isActiveRuntimeEntry) {
                    originalMixinTargets.put(baseInternal, targets);
                    originalMethodMojDescsByClass.put(baseInternal, descMap);
                } else {
                    originalMixinTargets.putIfAbsent(baseInternal, targets);
                    originalMethodMojDescsByClass.putIfAbsent(baseInternal, descMap);
                }
            }
        }

        // Pass 2: remap all refmap JSON files from searge -> named:intermediary and emit per-jar
        // isolated refmap + Mixin config aliases so flat KnotClassLoader lookups never collide across mods.
        MixinRemapper mixinRemapper = new MixinRemapper(mapper, remapper, lambdaResolver);
        Map<String, Set<String>> combinedRefmapKeys = new HashMap<>();
        Map<String, String> isolatedRefmapByOrig = new HashMap<>();
        int remappedRefmaps = 0;
        for (String rmPath : refmapPaths) {
            byte[] rmBytes = rawResources.get(rmPath);
            if (rmBytes == null) continue;
            String rawJson = new String(rmBytes, StandardCharsets.UTF_8);
            MixinRemapper.RemappedRefmap rr = mixinRemapper.remapRefmapJson(rawJson, originalMixinTargets);
            byte[] remappedRmBytes = rr.jsonText().getBytes(StandardCharsets.UTF_8);
            rawResources.put(rmPath, remappedRmBytes);
            String isoRm = isolatedRefmapName(srcSha256, rmPath);
            rawResources.put(isoRm, remappedRmBytes);
            isolatedRefmapByOrig.put(rmPath, isoRm);
            for (Map.Entry<String, Set<String>> ke : rr.keysByMixinInternal().entrySet()) {
                combinedRefmapKeys.computeIfAbsent(ke.getKey(), k -> new HashSet<>()).addAll(ke.getValue());
            }
            remappedRefmaps++;
        }
        for (String normCfg : candidateMixinConfigs) {
            byte[] cfgBytes = rawResources.get(normCfg);
            if (cfgBytes == null) continue;
            byte[] outCfgBytes = cfgBytes;
            try {
                JsonObject cfgObj = JsonParser.parseString(new String(cfgBytes, StandardCharsets.UTF_8)).getAsJsonObject();
                if (cfgObj.has("refmap") && cfgObj.get("refmap").isJsonPrimitive()) {
                    String origRm = cfgObj.get("refmap").getAsString().trim();
                    String normRm = origRm.startsWith("/") ? origRm.substring(1) : origRm;
                    String isoRm = isolatedRefmapByOrig.get(normRm);
                    if (isoRm != null) {
                        cfgObj.addProperty("refmap", isoRm);
                        outCfgBytes = new com.google.gson.GsonBuilder()
                                .setPrettyPrinting()
                                .disableHtmlEscaping()
                                .create()
                                .toJson(cfgObj)
                                .getBytes(StandardCharsets.UTF_8);
                        rawResources.put(normCfg, outCfgBytes);
                    }
                }
            } catch (Exception e) {
                LOGGER.debug("Could not rewrite isolated refmap in Mixin config {} of {}: {}",
                        normCfg, srcJar.getFileName(), e.toString());
            }
            rawResources.put(isolatedMixinConfigName(srcSha256, normCfg), outCfgBytes);
        }
        boolean hasRefmap = remappedRefmaps > 0;

        // Pass 3: ASM remap all classes + string literal remapping + reflection call rewriting + Mixin annotation remapping
        record RemappedClassEntry(
                String origInternal,
                ClassNode node,
                boolean isMixin,
                boolean needsComputeMaxs,
                boolean needsComputeFrames
        ) {}

        List<RemappedClassEntry> remappedEntries = new ArrayList<>(rawClasses.size());
        Map<String, String> localSuperMap = new HashMap<>(sharedSuperMap);
        localSuperMap.putIfAbsent(EventSubclassApplier.GENERIC_EVENT_INTERNAL, EventSubclassApplier.EVENT_INTERNAL);
        Map<String, SafeClassWriter.Meta> localMetas = new HashMap<>(sharedMetas);
        Map<String, List<String>> localInterfacesMap = sharedInterfacesMap != null ? new HashMap<>(sharedInterfacesMap) : new HashMap<>();
        int totalRemappedStrings = 0;
        int totalReflectionRewrites = 0;
        int totalMixinClasses = 0;

        for (Map.Entry<String, byte[]> ce : rawClasses.entrySet()) {
            String origEntryKey = ce.getKey();
            String mrPrefix = extractMultiReleasePrefix(origEntryKey);
            boolean isMultiReleaseEntry = mrPrefix != null && !mrPrefix.isEmpty();
            String baseInternal = isMultiReleaseEntry ? origEntryKey.substring(mrPrefix.length()) : origEntryKey;
            ClassNode cn = mapper.remapClassToNode(ce.getValue(), remapper);
            boolean isMixin = declaredMixinInternals.contains(baseInternal) || MixinRemapper.isMixinClass(cn);
            boolean needsMaxs = false;
            boolean needsFrames = false;

            // Remap LDC string literals (Mojang class names, unique SRG names, MC descriptors)
            int strCount = remapLdcStrings(cn, mapper, remapper, isMixin);
            totalRemappedStrings += strCount;

            // Rewrite direct Java reflection calls (Class.forName / getDeclaredField / getDeclaredMethod / MethodHandles.Lookup)
            int reflCount = rewriteReflectionCalls(cn);
            if (reflCount > 0) {
                totalReflectionRewrites += reflCount;
                needsMaxs = true;
            }

                // Normalize leading '/' on ClassLoader.getResource* calls (Forge ModuleClassLoader compatibility)
                int resSlashCount = rewriteClassLoaderResourceCalls(cn);
                if (resSlashCount > 0) {
                    needsMaxs = true;
                }

                // Route programmatic Mixins.addConfiguration(s) calls (e.g. IMixinConnector) through per-jar collision resolution
                int mixinConnCount = rewriteMixinConnectorConfigCalls(cn, srcSha256);
                if (mixinConnCount > 0) {
                    needsMaxs = true;
                }

            // Remap Mixin annotations and un-refmapped @Shadow/@Overwrite members
            if (isMixin) {
                totalMixinClasses++;
                List<String> owners = originalMixinTargets.getOrDefault(baseInternal, List.of());
                Map<String, String> origDescs = originalMethodMojDescsByClass.get(baseInternal);
                Set<String> rfKeys = combinedRefmapKeys.getOrDefault(cn.name, Collections.emptySet());
                mixinRemapper.remapMixinClass(cn, owners, origDescs, rfKeys, hasRefmap);
            }

            // Apply any Access Transformer rules targeting this mod class
            if (modClassAts != null) {
                List<PatchManifest.AccessTransformerEntry> ats = modClassAts.get(cn.name);
                if (ats != null && !ats.isEmpty()) {
                    AccessTransformerApplier.apply(cn, ats);
                }
            }

            if (!"module-info".equals(cn.name)) {
                int mrVer = extractMultiReleaseVersion(origEntryKey);
                int effVer = mrVer >= 9 ? mrVer : 8;
                boolean isActiveRuntimeEntry = (!isMultiReleaseEntry || (multiReleaseJar && mrVer >= 9 && mrVer <= runtimeFeature))
                        && effVer == activeMrVersionByBase.getOrDefault(baseInternal, 8);
                List<String> itfsCopy = cn.interfaces != null ? List.copyOf(cn.interfaces) : List.of();
                if (isActiveRuntimeEntry) {
                    if (cn.superName != null) {
                        localSuperMap.put(cn.name, cn.superName);
                    } else {
                        localSuperMap.remove(cn.name);
                    }
                    localMetas.put(cn.name, new SafeClassWriter.Meta(cn.superName, (cn.access & Opcodes.ACC_INTERFACE) != 0, itfsCopy));
                    localInterfacesMap.put(cn.name, itfsCopy);
                } else {
                    if (cn.superName != null) {
                        localSuperMap.putIfAbsent(cn.name, cn.superName);
                    }
                    localMetas.putIfAbsent(cn.name, new SafeClassWriter.Meta(cn.superName, (cn.access & Opcodes.ACC_INTERFACE) != 0, itfsCopy));
                    localInterfacesMap.putIfAbsent(cn.name, itfsCopy);
                }
            }
            remappedEntries.add(new RemappedClassEntry(origEntryKey, cn, isMixin, needsMaxs, needsFrames));
        }

        // Pass 4: apply D17 FML/EventBus transforms on mod classes and write jar atomically
        SafeClassWriter.MetaSource metaSource = SafeClassWriter.fromMetaMapAndClassLoader(localMetas, hierarchyLoader);
        int capTokens = 0, objHolders = 0, eventAts = 0, eventSubs = 0, extEnums = 0, distCleaned = 0;

        Path tmp = CacheStamp.createTempSibling(outJar, ".tmp");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(tmp))) {
            byte[] manifestBytes = rawResources.get(java.util.jar.JarFile.MANIFEST_NAME);
            if (manifestBytes != null) {
                jos.putNextEntry(new JarEntry(java.util.jar.JarFile.MANIFEST_NAME));
                jos.write(manifestBytes);
                jos.closeEntry();
            }
            for (RemappedClassEntry entry : remappedEntries) {
                ClassNode cn = entry.node();
                boolean needsFrames = entry.needsComputeFrames();
                boolean needsMaxs = entry.needsComputeMaxs();

                if (!entry.isMixin() && !"module-info".equals(cn.name)) {
                    if (targetDist != null && fml.applyRuntimeDistCleaner(cn, targetDist)) {
                        distCleaned++;
                    }
                    if (fml.applyCapabilityTokenSubclass(cn)) {
                        capTokens++;
                        needsFrames = true;
                    }
                    if (fml.applyObjectHolderDefinalize(cn, entry.origInternal())) {
                        objHolders++;
                    }
                    if (fml.applyEventAccessTransformer(cn)) {
                        eventAts++;
                    }
                    if (fml.applyEventSubclassTransform(cn, localSuperMap, hierarchyLoader)) {
                        eventSubs++;
                        needsFrames = true;
                    }
                    if (fml.applyRuntimeEnumExtender(cn)) {
                        extEnums++;
                        needsFrames = true;
                    }
                    if (frapiAvailable && injectForgeModelFrapiBridge(cn, localSuperMap, localInterfacesMap, hierarchyLoader)) {
                        needsMaxs = true;
                    }
                }

                ClassWriter cw;
                if (needsFrames) {
                    cw = new SafeClassWriter(ClassWriter.COMPUTE_FRAMES, metaSource);
                } else if (needsMaxs) {
                    cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
                } else {
                    cw = new ClassWriter(0);
                }
                cn.accept(cw);
                String outEntryPath = resolveRemappedEntryPath(entry.origInternal(), cn.name);
                jos.putNextEntry(new JarEntry(outEntryPath));
                jos.write(cw.toByteArray());
                jos.closeEntry();
            }

            for (Map.Entry<String, byte[]> re : rawResources.entrySet()) {
                if (java.util.jar.JarFile.MANIFEST_NAME.equals(re.getKey())) {
                    continue;
                }
                jos.putNextEntry(new JarEntry(re.getKey()));
                jos.write(re.getValue());
                jos.closeEntry();
            }
        }

        CacheStamp.moveAtomically(tmp, outJar);
        CacheStamp.writeAtomically(stampFile, formatModStampContent(expectedStamp, outJar, mixinRemapper.recordedLambdaResolutions()));
        LOGGER.info("Remapped mod jar {} ({} classes, {} strings, {} reflCalls, {} refmaps, {} mixins, D17: dist={} cap={} oh={} eat={} esub={} enum={}) in {}ms -> {}",
                srcJar.getFileName(), remappedEntries.size(), totalRemappedStrings, totalReflectionRewrites,
                remappedRefmaps, totalMixinClasses, distCleaned, capTokens, objHolders, eventAts, eventSubs, extEnums,
                System.currentTimeMillis() - t0, outJar.getFileName());

        return new RemapSummary(
                outJar, false, remappedEntries.size(), totalRemappedStrings,
                totalReflectionRewrites, remappedRefmaps, totalMixinClasses
        );
    }

    /**
     * Remaps string LDC constants representing exact Mojang Minecraft class names (dotted or slash),
     * unique SRG field/method identifiers (f_<digits>_ / m_<digits>_), and JVM descriptors referencing
     * known Minecraft classes.
     */
    static int remapLdcStrings(ClassNode cn, SrgToIntermediaryMapper mapper, Remapper remapper, boolean isMixin) {
        if (cn.methods == null) return 0;
        int count = 0;
        for (MethodNode mn : cn.methods) {
            if (mn.instructions == null) continue;
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (!(insn instanceof LdcInsnNode ldc) || !(ldc.cst instanceof String s) || s.isEmpty()) {
                    continue;
                }
                String remapped = remapLiteralString(s, mapper, remapper, isMixin);
                if (!remapped.equals(s)) {
                    ldc.cst = remapped;
                    count++;
                }
            }
        }
        return count;
    }

    static String remapLiteralString(String s, SrgToIntermediaryMapper mapper, Remapper remapper, boolean isMixin) {
        if (SRG_FIELD_RE.matcher(s).matches() && mapper.isUniqueSrgField(s)) {
            return mapper.remapUniqueSrgField(s);
        }
        if (SRG_METHOD_RE.matcher(s).matches() && mapper.isUniqueSrgMethod(s)) {
            return mapper.remapUniqueSrgMethod(s);
        }
        if (s.startsWith("net.minecraft.") || s.startsWith("com.mojang.")) {
            String internal = s.replace('.', '/');
            if (mapper.isKnownMojClassOrInner(internal)) {
                String mapped = mapper.mapClass(internal);
                if (!mapped.equals(internal)) {
                    return mapped.replace('/', '.');
                }
            }
        } else if (!isMixin && (s.startsWith("net/minecraft/") || s.startsWith("com/mojang/"))) {
            if (mapper.isKnownMojClassOrInner(s)) {
                return mapper.mapClass(s);
            }
        } else if ((s.startsWith("Lnet/minecraft/") || s.startsWith("Lcom/mojang/")) && s.endsWith(";") && s.indexOf(';') == s.length() - 1) {
            String internal = s.substring(1, s.length() - 1);
            if (mapper.isKnownMojClassOrInner(internal)) {
                return "L" + mapper.mapClass(internal) + ";";
            }
        } else if (s.startsWith("(") && s.contains(")") && (s.contains("Lnet/minecraft/") || s.contains("Lcom/mojang/"))) {
            try {
                return remapper.mapMethodDesc(s);
            } catch (IllegalArgumentException e) {
                LOGGER.debug("Ignoring non-descriptor string literal '{}': {}", s, e.toString());
                return s;
            }
        }
        return s;
    }

    /**
     * Inserts ArtynisReflectionBridge name-translation calls right before standard Java reflection
     * lookups while keeping the original @CallerSensitive invocation intact in the caller class.
     */
    static int rewriteReflectionCalls(ClassNode cn) {
        if (cn.methods == null) return 0;
        int rewrites = 0;
        for (MethodNode mn : cn.methods) {
            if (mn.instructions == null) continue;
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (!(insn instanceof MethodInsnNode min)) continue;

                if (min.getOpcode() == Opcodes.INVOKESTATIC && "java/lang/Class".equals(min.owner) && "forName".equals(min.name)) {
                    if ("(Ljava/lang/String;)Ljava/lang/Class;".equals(min.desc)) {
                        mn.instructions.insertBefore(min, new MethodInsnNode(
                                Opcodes.INVOKESTATIC, REFLECTION_BRIDGE_INTERNAL,
                                "remapClassName", "(Ljava/lang/String;)Ljava/lang/String;", false));
                        rewrites++;
                    } else if ("(Ljava/lang/String;ZLjava/lang/ClassLoader;)Ljava/lang/Class;".equals(min.desc)) {
                        min.owner = REFLECTION_BRIDGE_INTERNAL;
                        min.name = "forName";
                        rewrites++;
                    }
                } else if (min.getOpcode() == Opcodes.INVOKEVIRTUAL && "java/lang/Class".equals(min.owner)) {
                    if (("getDeclaredField".equals(min.name) || "getField".equals(min.name))
                            && "(Ljava/lang/String;)Ljava/lang/reflect/Field;".equals(min.desc)) {
                        InsnList patch = new InsnList();
                        patch.add(new InsnNode(Opcodes.DUP2));
                        patch.add(new MethodInsnNode(Opcodes.INVOKESTATIC, REFLECTION_BRIDGE_INTERNAL,
                                "remapFieldName", "(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/String;", false));
                        patch.add(new InsnNode(Opcodes.SWAP));
                        patch.add(new InsnNode(Opcodes.POP));
                        mn.instructions.insertBefore(min, patch);
                        rewrites++;
                    } else if (("getDeclaredMethod".equals(min.name) || "getMethod".equals(min.name))
                            && "(Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/reflect/Method;".equals(min.desc)) {
                        rewrites += insertOwnerAwareMethodNamePatch(mn, min, "remapMethodName",
                                "(Ljava/lang/Class;Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/String;");
                    }
                } else if (min.getOpcode() == Opcodes.INVOKESTATIC
                        && "net/minecraftforge/fml/util/ObfuscationReflectionHelper".equals(min.owner)
                        && "findMethod".equals(min.name)
                        && "(Ljava/lang/Class;Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/reflect/Method;".equals(min.desc)) {
                    rewrites += insertOwnerAwareMethodNamePatch(mn, min, "remapMethodName",
                            "(Ljava/lang/Class;Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/String;");
                } else if (min.getOpcode() == Opcodes.INVOKEVIRTUAL
                        && "java/lang/invoke/MethodHandles$Lookup".equals(min.owner)) {
                    if (("findVirtual".equals(min.name) || "findStatic".equals(min.name))
                            && "(Ljava/lang/Class;Ljava/lang/String;Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/MethodHandle;".equals(min.desc)) {
                        rewrites += insertOwnerAwareMethodNamePatch(mn, min, "remapMethodNameForHandle",
                                "(Ljava/lang/Class;Ljava/lang/String;Ljava/lang/invoke/MethodType;)Ljava/lang/String;");
                    } else if (("findGetter".equals(min.name) || "findSetter".equals(min.name)
                            || "findStaticGetter".equals(min.name) || "findStaticSetter".equals(min.name))
                            && "(Ljava/lang/Class;Ljava/lang/String;Ljava/lang/Class;)Ljava/lang/invoke/MethodHandle;".equals(min.desc)) {
                        InsnList patch = new InsnList();
                        patch.add(new InsnNode(Opcodes.SWAP));
                        patch.add(new MethodInsnNode(Opcodes.INVOKESTATIC, REFLECTION_BRIDGE_INTERNAL,
                                "remapFieldNameSimple", "(Ljava/lang/String;)Ljava/lang/String;", false));
                        patch.add(new InsnNode(Opcodes.SWAP));
                        mn.instructions.insertBefore(min, patch);
                        rewrites++;
                    } else if (("findVarHandle".equals(min.name) || "findStaticVarHandle".equals(min.name))
                            && "(Ljava/lang/Class;Ljava/lang/String;Ljava/lang/Class;)Ljava/lang/invoke/VarHandle;".equals(min.desc)) {
                        InsnList patch = new InsnList();
                        patch.add(new InsnNode(Opcodes.SWAP));
                        patch.add(new MethodInsnNode(Opcodes.INVOKESTATIC, REFLECTION_BRIDGE_INTERNAL,
                                "remapFieldNameSimple", "(Ljava/lang/String;)Ljava/lang/String;", false));
                        patch.add(new InsnNode(Opcodes.SWAP));
                        mn.instructions.insertBefore(min, patch);
                        rewrites++;
                    }
                }
            }
        }
        return rewrites;
    }

    /**
     * Rewrites the method-name argument on the operand stack using the owner Class and parameter
     * types (or MethodType for MethodHandles.Lookup), so covariant/generic SRG collisions resolve
     * per owner instead of always using the first mapped class. Keeps the original @CallerSensitive
     * call in the caller class. Stack before: [owner, name, params]; after: [owner, newName, params].
     */
    private static int insertOwnerAwareMethodNamePatch(
            MethodNode mn, MethodInsnNode call, String bridgeMethod, String bridgeDesc
    ) {
        int tmpSlot = mn.maxLocals++;
        InsnList patch = new InsnList();
        patch.add(new VarInsnNode(Opcodes.ASTORE, tmpSlot));
        patch.add(new InsnNode(Opcodes.DUP2));
        patch.add(new VarInsnNode(Opcodes.ALOAD, tmpSlot));
        patch.add(new MethodInsnNode(Opcodes.INVOKESTATIC, REFLECTION_BRIDGE_INTERNAL,
                bridgeMethod, bridgeDesc, false));
        patch.add(new InsnNode(Opcodes.SWAP));
        patch.add(new InsnNode(Opcodes.POP));
        patch.add(new VarInsnNode(Opcodes.ALOAD, tmpSlot));
        mn.instructions.insertBefore(call, patch);
        return 1;
    }

    private static final Set<String> CLASSLOADER_RESOURCE_OWNERS = Set.of(
            "java/lang/ClassLoader",
            "java/security/SecureClassLoader",
            "java/net/URLClassLoader",
            "cpw/mods/cl/ModuleClassLoader",
            "net/fabricmc/loader/impl/launch/knot/KnotClassLoader"
    );

    /**
     * Inserts {@link ArtynisReflectionBridge#normalizeClassLoaderResourcePath(String)} right before
     * {@code ClassLoader.getResource*}, {@code ClassLoader.resources}, and {@code ClassLoader.getSystemResource*}
     * call sites inside remapped Forge mods so leading {@code '/'} paths work identically to Forge's
     * {@code ModuleClassLoader}. Leaves {@code Class.getResource*} untouched.
     */
    static int rewriteClassLoaderResourceCalls(ClassNode cn) {
        if (cn.methods == null) return 0;
        int rewrites = 0;
        for (MethodNode mn : cn.methods) {
            if (mn.instructions == null) continue;
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (!(insn instanceof MethodInsnNode min)) continue;
                boolean match = false;
                if (min.getOpcode() == Opcodes.INVOKEVIRTUAL && CLASSLOADER_RESOURCE_OWNERS.contains(min.owner)) {
                    if (("getResource".equals(min.name) && "(Ljava/lang/String;)Ljava/net/URL;".equals(min.desc))
                            || ("getResourceAsStream".equals(min.name) && "(Ljava/lang/String;)Ljava/io/InputStream;".equals(min.desc))
                            || ("getResources".equals(min.name) && "(Ljava/lang/String;)Ljava/util/Enumeration;".equals(min.desc))
                            || ("resources".equals(min.name) && "(Ljava/lang/String;)Ljava/util/stream/Stream;".equals(min.desc))) {
                        match = true;
                    }
                } else if (min.getOpcode() == Opcodes.INVOKESTATIC && "java/lang/ClassLoader".equals(min.owner)) {
                    if (("getSystemResource".equals(min.name) && "(Ljava/lang/String;)Ljava/net/URL;".equals(min.desc))
                            || ("getSystemResourceAsStream".equals(min.name) && "(Ljava/lang/String;)Ljava/io/InputStream;".equals(min.desc))
                            || ("getSystemResources".equals(min.name) && "(Ljava/lang/String;)Ljava/util/Enumeration;".equals(min.desc))) {
                        match = true;
                    }
                }
                if (match) {
                    mn.instructions.insertBefore(min, new MethodInsnNode(
                            Opcodes.INVOKESTATIC, REFLECTION_BRIDGE_INTERNAL,
                            "normalizeClassLoaderResourcePath", "(Ljava/lang/String;)Ljava/lang/String;", false));
                    rewrites++;
                }
            }
        }
        return rewrites;
    }

    static int rewriteMixinConnectorConfigCalls(ClassNode cn, String srcSha256) {
        if (cn.methods == null || srcSha256 == null || srcSha256.isEmpty()) return 0;
        int rewrites = 0;
        org.objectweb.asm.Type callerType = org.objectweb.asm.Type.getObjectType(cn.name);
        for (MethodNode mn : cn.methods) {
            if (mn.instructions == null) continue;
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (!(insn instanceof MethodInsnNode min)) continue;
                if (min.getOpcode() != Opcodes.INVOKESTATIC || !"org/spongepowered/asm/mixin/Mixins".equals(min.owner)) {
                    continue;
                }
                if ("addConfiguration".equals(min.name) && "(Ljava/lang/String;)V".equals(min.desc)) {
                    InsnList patch = new InsnList();
                    patch.add(new LdcInsnNode(srcSha256));
                    patch.add(new LdcInsnNode(callerType));
                    patch.add(new MethodInsnNode(Opcodes.INVOKESTATIC, REFLECTION_BRIDGE_INTERNAL,
                        "resolveForgeMixinConfig", "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/Class;)Ljava/lang/String;", false));
                    mn.instructions.insertBefore(min, patch);
                    rewrites++;
                } else if ("addConfiguration".equals(min.name)
                        && "(Ljava/lang/String;Lorg/spongepowered/asm/mixin/extensibility/IMixinConfigSource;)V".equals(min.desc)) {
                    InsnList patch = new InsnList();
                    patch.add(new InsnNode(Opcodes.SWAP));
                    patch.add(new LdcInsnNode(srcSha256));
                    patch.add(new LdcInsnNode(callerType));
                    patch.add(new MethodInsnNode(Opcodes.INVOKESTATIC, REFLECTION_BRIDGE_INTERNAL,
                        "resolveForgeMixinConfig", "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/Class;)Ljava/lang/String;", false));
                    patch.add(new InsnNode(Opcodes.SWAP));
                    mn.instructions.insertBefore(min, patch);
                    rewrites++;
                } else if ("addConfigurations".equals(min.name) && "([Ljava/lang/String;)V".equals(min.desc)) {
                    InsnList patch = new InsnList();
                    patch.add(new LdcInsnNode(srcSha256));
                    patch.add(new LdcInsnNode(callerType));
                    patch.add(new MethodInsnNode(Opcodes.INVOKESTATIC, REFLECTION_BRIDGE_INTERNAL,
                        "resolveForgeMixinConfigs", "([Ljava/lang/String;Ljava/lang/String;Ljava/lang/Class;)[Ljava/lang/String;", false));
                    mn.instructions.insertBefore(min, patch);
                    rewrites++;
                } else if ("addConfigurations".equals(min.name)
                        && "([Ljava/lang/String;Lorg/spongepowered/asm/mixin/extensibility/IMixinConfigSource;)V".equals(min.desc)) {
                    InsnList patch = new InsnList();
                    patch.add(new InsnNode(Opcodes.SWAP));
                    patch.add(new LdcInsnNode(srcSha256));
                    patch.add(new LdcInsnNode(callerType));
                    patch.add(new MethodInsnNode(Opcodes.INVOKESTATIC, REFLECTION_BRIDGE_INTERNAL,
                        "resolveForgeMixinConfigs", "([Ljava/lang/String;Ljava/lang/String;Ljava/lang/Class;)[Ljava/lang/String;", false));
                    patch.add(new InsnNode(Opcodes.SWAP));
                    mn.instructions.insertBefore(min, patch);
                    rewrites++;
                }
            }
        }
        return rewrites;
    }

    static String resolveRemappedEntryPath(String origEntryKey, String remappedInternalName) {
        String prefix = extractMultiReleasePrefix(origEntryKey);
        if (prefix != null && !prefix.isEmpty()) {
            return prefix + remappedInternalName + ".class";
        }
        return remappedInternalName + ".class";
    }

    public static String extractMultiReleasePrefix(String entryPath) {
        if (entryPath == null || !entryPath.startsWith("META-INF/versions/")) {
            return "";
        }
        Matcher m = MULTI_RELEASE_PREFIX_RE.matcher(entryPath);
        return m.matches() ? m.group(1) : "";
    }

    public static int extractMultiReleaseVersion(String entryPath) {
        if (entryPath == null || !entryPath.startsWith("META-INF/versions/")) {
            return -1;
        }
        Matcher m = MULTI_RELEASE_PREFIX_RE.matcher(entryPath);
        return m.matches() ? Integer.parseInt(m.group(2)) : -1;
    }

    private static boolean isSignatureFile(String name) {
        if (!name.startsWith("META-INF/")) return false;
        String upper = name.toUpperCase(Locale.ROOT);
        return upper.endsWith(".SF") || upper.endsWith(".DSA") || upper.endsWith(".RSA") || upper.endsWith(".EC");
    }

    private static byte[] sanitizeManifest(byte[] raw) throws IOException {
        Manifest src = new Manifest(new ByteArrayInputStream(raw));
        Manifest dst = new Manifest();
        copyManifestAttributes(src.getMainAttributes(), dst.getMainAttributes());
        if (dst.getMainAttributes().getValue(Attributes.Name.MANIFEST_VERSION) == null) {
            dst.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        }
        for (Map.Entry<String, Attributes> e : src.getEntries().entrySet()) {
            Attributes clean = new Attributes();
            copyManifestAttributes(e.getValue(), clean);
            if (!clean.isEmpty()) {
                dst.getEntries().put(e.getKey(), clean);
            }
        }
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        dst.write(baos);
        return baos.toByteArray();
    }

    private static void copyManifestAttributes(Attributes src, Attributes dst) {
        for (Map.Entry<Object, Object> e : src.entrySet()) {
            String key = e.getKey().toString();
            String upper = key.toUpperCase(Locale.ROOT);
            if (upper.endsWith("-DIGEST") || upper.contains("-DIGEST-") || upper.equals("MAGIC") || upper.equals("SEALED")) {
                continue;
            }
            dst.put(e.getKey(), e.getValue());
        }
    }

    private static String computeSharedHierarchyDigest(
            Map<String, String> sharedSuperMap,
            Map<String, SafeClassWriter.Meta> sharedMetas,
            Map<String, List<String>> sharedInterfacesMap
    ) {
        java.security.MessageDigest md;
        try {
            md = java.security.MessageDigest.getInstance("SHA-256");
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
        if (sharedSuperMap != null && !sharedSuperMap.isEmpty()) {
            List<String> keys = new ArrayList<>(sharedSuperMap.keySet());
            Collections.sort(keys);
            for (String k : keys) {
                if (k == null) continue;
                String v = sharedSuperMap.get(k);
                md.update((byte) 'S');
                md.update(k.getBytes(StandardCharsets.UTF_8));
                md.update((byte) '=');
                if (v != null) {
                    md.update(v.getBytes(StandardCharsets.UTF_8));
                }
                md.update((byte) '\n');
            }
        }
        if (sharedMetas != null && !sharedMetas.isEmpty()) {
            List<String> keys = new ArrayList<>(sharedMetas.keySet());
            Collections.sort(keys);
            for (String k : keys) {
                if (k == null) continue;
                SafeClassWriter.Meta meta = sharedMetas.get(k);
                if (meta == null) continue;
                md.update((byte) 'M');
                md.update(k.getBytes(StandardCharsets.UTF_8));
                md.update((byte) '=');
                if (meta.superName() != null) {
                    md.update(meta.superName().getBytes(StandardCharsets.UTF_8));
                }
                md.update((byte) (meta.isInterface() ? '1' : '0'));
                md.update((byte) '\n');
            }
        }
        if (sharedInterfacesMap != null && !sharedInterfacesMap.isEmpty()) {
            List<String> keys = new ArrayList<>(sharedInterfacesMap.keySet());
            Collections.sort(keys);
            for (String k : keys) {
                if (k == null) continue;
                List<String> itfs = sharedInterfacesMap.get(k);
                if (itfs == null || itfs.isEmpty()) continue;
                md.update((byte) 'I');
                md.update(k.getBytes(StandardCharsets.UTF_8));
                md.update((byte) '=');
                for (String itf : itfs) {
                    if (itf != null) {
                        md.update(itf.getBytes(StandardCharsets.UTF_8));
                        md.update((byte) ',');
                    }
                }
                md.update((byte) '\n');
            }
        }
        byte[] raw = md.digest();
        StringBuilder hex = new StringBuilder(16);
        for (int i = 0; i < 8; i++) {
            hex.append(Character.forDigit((raw[i] >> 4) & 0xF, 16));
            hex.append(Character.forDigit(raw[i] & 0xF, 16));
        }
        return hex.toString();
    }

    private static String computeConfigAndAtDigest(
            List<String> declaredMixinConfigs,
            Map<String, List<PatchManifest.AccessTransformerEntry>> modClassAts
    ) {
        StringBuilder sb = new StringBuilder();
        if (declaredMixinConfigs != null && !declaredMixinConfigs.isEmpty()) {
            List<String> sortedCfgs = new ArrayList<>();
            for (String c : declaredMixinConfigs) {
                if (c != null) {
                    sortedCfgs.add(c.startsWith("/") ? c.substring(1) : c);
                }
            }
            Collections.sort(sortedCfgs);
            for (String c : sortedCfgs) {
                sb.append("cfg:").append(c).append('\n');
            }
        }
        if (modClassAts != null && !modClassAts.isEmpty()) {
            List<String> sortedTargets = new ArrayList<>(modClassAts.keySet());
            Collections.sort(sortedTargets);
            for (String target : sortedTargets) {
                List<PatchManifest.AccessTransformerEntry> entries = modClassAts.get(target);
                if (entries == null || entries.isEmpty()) continue;
                List<String> raws = new ArrayList<>(entries.size());
                for (PatchManifest.AccessTransformerEntry e : entries) {
                    raws.add(e.raw());
                }
                Collections.sort(raws);
                for (String r : raws) {
                    sb.append("at:").append(target).append(':').append(r).append('\n');
                }
            }
        }
        return CacheStamp.sha256Bytes(sb.toString().getBytes(StandardCharsets.UTF_8)).substring(0, 16);
    }

    private static String formatModStampContent(
            String expectedStamp,
            Path outJar,
            List<MixinRemapper.LambdaResolution> lambdaResolutions
    ) throws IOException {
        StringBuilder sb = new StringBuilder(CacheStamp.stampFor(expectedStamp, outJar));
        for (MixinRemapper.LambdaResolution lr : lambdaResolutions) {
            sb.append('\n')
                    .append("LAMBDA\t")
                    .append(lr.ownerMoj()).append('\t')
                    .append(lr.lambdaName()).append('\t')
                    .append(lr.mojDesc()).append('\t')
                    .append(lr.resolved());
        }
        return sb.toString();
    }

    private static boolean modStampMatches(
            Path stampFile,
            String expectedStamp,
            Path outJar,
            SyntheticLambdaResolver lambdaResolver
    ) throws IOException {
        if (!Files.isRegularFile(stampFile) || !Files.isRegularFile(outJar)) {
            return false;
        }
        List<String> lines;
        try {
            lines = Files.readAllLines(stampFile, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return false;
        }
        if (lines.isEmpty()) {
            return false;
        }
        String expectedHeader = CacheStamp.stampFor(expectedStamp, outJar);
        if (!expectedHeader.equals(lines.get(0).trim())) {
            return false;
        }
        for (int i = 1; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.isBlank()) continue;
            String[] parts = line.split("\t", -1);
            if (parts.length != 5 || !"LAMBDA".equals(parts[0])) {
                return false;
            }
            String ownerMoj = parts[1];
            String lambdaName = parts[2];
            String mojDesc = parts[3].isEmpty() ? null : parts[3];
            String expectedResolved = parts[4];
            String actualResolved = lambdaResolver != null ? lambdaResolver.resolve(ownerMoj, lambdaName, mojDesc) : null;
            String normActual = actualResolved != null ? actualResolved : "";
            if (!expectedResolved.equals(normActual)) {
                return false;
            }
        }
        return true;
    }

    static boolean injectForgeModelFrapiBridge(
            ClassNode cn,
            Map<String, String> superMap,
            Map<String, List<String>> interfacesMap,
            ClassLoader hierarchyLoader
    ) {
        return ForgeModelFrapiSynthesizer.injectIfForgeBakedModel(cn, superMap, interfacesMap, hierarchyLoader);
    }
}
