package io.github.lijiahua1024.rotcennoc.kernel.remap;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.kernel.mod.ForgeModDiscoverer;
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
import org.objectweb.asm.tree.AnnotationNode;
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
    public static final String MOD_REMAP_SCHEMA_VERSION = "modremap-v8-exp14-47.4.32";

    private static final String FRAPI_BRIDGE_INTERNAL =
            "io/github/lijiahua1024/rotcennoc/kernel/bridge/ArtynisFrapiBridge";
    private static final String WINDOW_BRIDGE_INTERNAL =
            "io/github/lijiahua1024/rotcennoc/kernel/bridge/ArtynisWindowBridge";
    private static final String REDIRECT_ANN_DESC =
            "Lorg/spongepowered/asm/mixin/injection/Redirect;";
    private static final String UNIQUE_ANN_DESC =
            "Lorg/spongepowered/asm/mixin/Unique;";
    private static final String FORGE_SETUP_WINDOW_TARGET =
            "Lnet/minecraftforge/fml/loading/ImmediateWindowHandler;setupMinecraftWindow(Ljava/util/function/IntSupplier;Ljava/util/function/IntSupplier;Ljava/util/function/Supplier;Ljava/util/function/LongSupplier;)J";
    private static final String VANILLA_GLFW_CREATE_TARGET =
            "Lorg/lwjgl/glfw/GLFW;glfwCreateWindow(IILjava/lang/CharSequence;JJ)J";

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
        if (jarPath == null || !Files.isRegularFile(jarPath)) return;
        try (ZipFile zf = new ZipFile(jarPath.toFile())) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                String entryName = ze.getName();
                if (ze.isDirectory() || !entryName.endsWith(".class") || entryName.startsWith("META-INF/versions/")) {
                    continue;
                }
                try (InputStream is = zf.getInputStream(ze)) {
                    ClassReader cr = new ClassReader(is);
                    String rawName = cr.getClassName();
                    String name = mapper != null ? mapper.mapClass(rawName) : rawName;
                    String rawSuper = cr.getSuperName();
                    String mappedSuper = (rawSuper != null && mapper != null) ? mapper.mapClass(rawSuper) : rawSuper;
                    if (mappedSuper != null) {
                        superMap.putIfAbsent(name, mappedSuper);
                    }
                    if (metas != null) {
                        metas.putIfAbsent(name, new SafeClassWriter.Meta(
                                mappedSuper, (cr.getAccess() & Opcodes.ACC_INTERFACE) != 0
                        ));
                    }
                }
            }
        }
    }

    /**
     * Computes a stable fingerprint of our kernel artifact (version + SHA-256 of kernel jar/classes)
     * so updating our kernel invalidates all cached remapped mod jars.
     */
    public static String kernelFingerprint() {
        String existing = cachedKernelFingerprint;
        if (existing != null) return existing;
        String fp = MOD_REMAP_SCHEMA_VERSION;
        try {
            CodeSource cs = ForgeModRemapper.class.getProtectionDomain() != null
                    ? ForgeModRemapper.class.getProtectionDomain().getCodeSource() : null;
            URL loc = cs != null ? cs.getLocation() : null;
            if (loc != null) {
                URI uri = loc.toURI();
                if ("file".equalsIgnoreCase(uri.getScheme())) {
                    Path p = Path.of(uri);
                    if (Files.isRegularFile(p)) {
                        fp = MOD_REMAP_SCHEMA_VERSION + "|" + ForgeModDiscoverer.sha256File(p).substring(0, 16);
                    } else if (Files.isDirectory(p)) {
                        Path selfCls = p.resolve(ForgeModRemapper.class.getName().replace('.', '/') + ".class");
                        if (Files.isRegularFile(selfCls)) {
                            fp = MOD_REMAP_SCHEMA_VERSION + "|dir-" + Files.getLastModifiedTime(selfCls).toMillis();
                        }
                    }
                }
            }
        } catch (Throwable t) {
            LOGGER.warn("Could not hash kernel CodeSource for mod cache key; using schema version only: {}", t.toString());
        }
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
        Path outDir = KernelConfig.remappedCacheDir().resolve("mods");
        Files.createDirectories(outDir);

        String safeName = srcJar.getFileName().toString().replaceAll("[^a-zA-Z0-9._-]", "_");
        String hashPrefix = srcSha256.substring(0, Math.min(16, srcSha256.length()));
        String distTag = targetDist != null ? (targetDist.name().toLowerCase(Locale.ROOT) + "-") : "";
        Path outJar = outDir.resolve(hashPrefix + "-" + distTag + safeName);
        Path stampFile = outDir.resolve(hashPrefix + "-" + distTag + safeName + ".stamp");
        String expectedStamp = kernelFingerprint()
                + "|" + srcSha256
                + "|" + (targetDist != null ? targetDist.name() : "ANY")
                + "|twoWayWin=" + Boolean.getBoolean("artynis.exp.twoWayWindow")
                + "|" + (contextDigest != null ? contextDigest : "");

        if (Files.isRegularFile(outJar) && Files.isRegularFile(stampFile)
                && expectedStamp.equals(Files.readString(stampFile, StandardCharsets.UTF_8).trim())) {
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
        Set<String> candidateMixinConfigs = new LinkedHashSet<>();
        if (declaredMixinConfigs != null) {
            for (String cfgPath : declaredMixinConfigs) {
                candidateMixinConfigs.add(cfgPath.startsWith("/") ? cfgPath.substring(1) : cfgPath);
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
                LOGGER.warn("Failed to parse Mixin config {} in {}: {}", normCfg, srcJar.getFileName(), e.toString());
            }
        }

        // Pass 1: inspect raw SRG ClassNodes for original @Mixin target classes and original method descriptors
        Map<String, List<String>> originalMixinTargets = new HashMap<>();
        Map<String, Map<String, String>> originalMethodMojDescsByClass = new HashMap<>();
        for (Map.Entry<String, byte[]> ce : rawClasses.entrySet()) {
            String origEntryKey = ce.getKey();
            String mrPrefix = extractMultiReleasePrefix(origEntryKey);
            String baseInternal = (mrPrefix != null && !mrPrefix.isEmpty())
                    ? origEntryKey.substring(mrPrefix.length()) : origEntryKey;
            ClassNode rawNode = new ClassNode();
            new ClassReader(ce.getValue()).accept(rawNode, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            if (declaredMixinInternals.contains(baseInternal) || MixinRemapper.isMixinClass(rawNode)) {
                declaredMixinInternals.add(baseInternal);
                List<String> targets = MixinRemapper.extractOriginalMixinTargets(rawNode);
                originalMixinTargets.putIfAbsent(baseInternal, targets);
                Map<String, String> descMap = new HashMap<>();
                if (rawNode.methods != null) {
                    for (MethodNode mn : rawNode.methods) {
                        String interDesc = remapper.mapMethodDesc(mn.desc);
                        descMap.put(mn.name + interDesc, mn.desc);
                    }
                }
                originalMethodMojDescsByClass.putIfAbsent(baseInternal, descMap);
            }
        }

        // Pass 2: remap all refmap JSON files from searge -> named:intermediary
        MixinRemapper mixinRemapper = new MixinRemapper(mapper, remapper, lambdaResolver);
        Map<String, Set<String>> combinedRefmapKeys = new HashMap<>();
        int remappedRefmaps = 0;
        for (String rmPath : refmapPaths) {
            byte[] rmBytes = rawResources.get(rmPath);
            if (rmBytes == null) continue;
            String rawJson = new String(rmBytes, StandardCharsets.UTF_8);
            MixinRemapper.RemappedRefmap rr = mixinRemapper.remapRefmapJson(rawJson, originalMixinTargets);
            rawResources.put(rmPath, rr.jsonText().getBytes(StandardCharsets.UTF_8));
            for (Map.Entry<String, Set<String>> ke : rr.keysByMixinInternal().entrySet()) {
                combinedRefmapKeys.computeIfAbsent(ke.getKey(), k -> new HashSet<>()).addAll(ke.getValue());
            }
            remappedRefmaps++;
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

            // Remap Mixin annotations and un-refmapped @Shadow/@Overwrite members
            if (isMixin) {
                totalMixinClasses++;
                List<String> owners = originalMixinTargets.getOrDefault(baseInternal, List.of());
                Map<String, String> origDescs = originalMethodMojDescsByClass.get(baseInternal);
                Set<String> rfKeys = combinedRefmapKeys.getOrDefault(cn.name, Collections.emptySet());
                mixinRemapper.remapMixinClass(cn, owners, origDescs, rfKeys, hasRefmap);
                if (Boolean.getBoolean("artynis.exp.twoWayWindow") && adaptForgeWindowRedirect(cn)) {
                    needsMaxs = true;
                }
            }

            // Apply any Access Transformer rules targeting this mod class
            if (modClassAts != null) {
                List<PatchManifest.AccessTransformerEntry> ats = modClassAts.get(cn.name);
                if (ats != null && !ats.isEmpty()) {
                    AccessTransformerApplier.apply(cn, ats);
                }
            }

            if (!isMultiReleaseEntry) {
                if (cn.superName != null) {
                    localSuperMap.put(cn.name, cn.superName);
                }
                localMetas.put(cn.name, new SafeClassWriter.Meta(cn.superName, (cn.access & Opcodes.ACC_INTERFACE) != 0));
            } else {
                if (cn.superName != null) {
                    localSuperMap.putIfAbsent(cn.name, cn.superName);
                }
                localMetas.putIfAbsent(cn.name, new SafeClassWriter.Meta(cn.superName, (cn.access & Opcodes.ACC_INTERFACE) != 0));
            }
            remappedEntries.add(new RemappedClassEntry(origEntryKey, cn, isMixin, needsMaxs, needsFrames));
        }

        // Pass 4: apply D17 FML/EventBus transforms on mod classes and write jar atomically
        SafeClassWriter.MetaSource metaSource = SafeClassWriter.fromMetaMapAndClassLoader(localMetas, hierarchyLoader);
        int capTokens = 0, objHolders = 0, eventAts = 0, eventSubs = 0, extEnums = 0, distCleaned = 0;

        Path tmp = outJar.resolveSibling(outJar.getFileName() + ".tmp");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(tmp))) {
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
                    if (injectForgeModelFrapiBridge(cn)) {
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
                jos.putNextEntry(new JarEntry(re.getKey()));
                jos.write(re.getValue());
                jos.closeEntry();
            }
        }

        Files.move(tmp, outJar, StandardCopyOption.REPLACE_EXISTING);
        Files.writeString(stampFile, expectedStamp, StandardCharsets.UTF_8);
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
                        InsnList patch = new InsnList();
                        patch.add(new InsnNode(Opcodes.SWAP));
                        patch.add(new MethodInsnNode(Opcodes.INVOKESTATIC, REFLECTION_BRIDGE_INTERNAL,
                                "remapMethodNameSimple", "(Ljava/lang/String;)Ljava/lang/String;", false));
                        patch.add(new InsnNode(Opcodes.SWAP));
                        mn.instructions.insertBefore(min, patch);
                        rewrites++;
                    }
                } else if (min.getOpcode() == Opcodes.INVOKEVIRTUAL
                        && "java/lang/invoke/MethodHandles$Lookup".equals(min.owner)) {
                    if (("findVirtual".equals(min.name) || "findStatic".equals(min.name))
                            && "(Ljava/lang/Class;Ljava/lang/String;Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/MethodHandle;".equals(min.desc)) {
                        InsnList patch = new InsnList();
                        patch.add(new InsnNode(Opcodes.SWAP));
                        patch.add(new MethodInsnNode(Opcodes.INVOKESTATIC, REFLECTION_BRIDGE_INTERNAL,
                                "remapMethodNameSimple", "(Ljava/lang/String;)Ljava/lang/String;", false));
                        patch.add(new InsnNode(Opcodes.SWAP));
                        mn.instructions.insertBefore(min, patch);
                        rewrites++;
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

    static String resolveRemappedEntryPath(String origEntryKey, String remappedInternalName) {
        String prefix = extractMultiReleasePrefix(origEntryKey);
        if (prefix != null && !prefix.isEmpty()) {
            return prefix + remappedInternalName + ".class";
        }
        return remappedInternalName + ".class";
    }

    static String extractMultiReleasePrefix(String entryPath) {
        if (entryPath == null || !entryPath.startsWith("META-INF/versions/")) {
            return "";
        }
        Matcher m = MULTI_RELEASE_PREFIX_RE.matcher(entryPath);
        return m.matches() ? m.group(1) : "";
    }

    static int extractMultiReleaseVersion(String entryPath) {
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

    /**
     * Experimental Task 14: for any concrete Forge mod class that implements Forge extended
     * BakedModel methods (5-arg getQuads, getRenderTypes, getModelData, 2-arg useAmbientOcclusion)
     * and does not already implement FabricBakedModel.emitBlockQuads, synthesizes concrete
     * isVanillaAdapter / emitBlockQuads / emitItemQuads bridges delegating to ArtynisFrapiBridge.
     * Concrete class methods take precedence over interface defaults (including Indium's MixinBakedModel).
     */
    private static boolean injectForgeModelFrapiBridge(ClassNode cn) {
        if (cn == null || cn.methods == null) return false;
        if ((cn.access & (Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT | Opcodes.ACC_ENUM | Opcodes.ACC_ANNOTATION)) != 0) {
            return false;
        }
        boolean hasForgeModelHook = false;
        boolean hasIsVanilla = false;
        boolean hasEmitBlock = false;
        boolean hasEmitItem = false;
        for (MethodNode mn : cn.methods) {
            if ("getQuads".equals(mn.name) && mn.desc.contains("Lnet/minecraftforge/client/model/data/ModelData;")) {
                hasForgeModelHook = true;
            } else if ("getRenderTypes".equals(mn.name) && mn.desc.contains("Lnet/minecraftforge/client/ChunkRenderTypeSet;")) {
                hasForgeModelHook = true;
            } else if ("getModelData".equals(mn.name) && mn.desc.contains("Lnet/minecraftforge/client/model/data/ModelData;")) {
                hasForgeModelHook = true;
            } else if ("useAmbientOcclusion".equals(mn.name) && "(Lnet/minecraft/class_2680;Lnet/minecraft/class_1921;)Z".equals(mn.desc)) {
                hasForgeModelHook = true;
            } else if ("isVanillaAdapter".equals(mn.name) && "()Z".equals(mn.desc)) {
                hasIsVanilla = true;
            } else if ("emitBlockQuads".equals(mn.name)
                    && "(Lnet/minecraft/class_1920;Lnet/minecraft/class_2680;Lnet/minecraft/class_2338;Ljava/util/function/Supplier;Lnet/fabricmc/fabric/api/renderer/v1/render/RenderContext;)V".equals(mn.desc)) {
                hasEmitBlock = true;
            } else if ("emitItemQuads".equals(mn.name)
                    && "(Lnet/minecraft/class_1799;Ljava/util/function/Supplier;Lnet/fabricmc/fabric/api/renderer/v1/render/RenderContext;)V".equals(mn.desc)) {
                hasEmitItem = true;
            }
        }
        if (!hasForgeModelHook) return false;

        boolean changed = false;
        if (!hasIsVanilla) {
            MethodNode m = new MethodNode(Opcodes.ACC_PUBLIC, "isVanillaAdapter", "()Z", null, null);
            m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
            m.instructions.add(new MethodInsnNode(
                    Opcodes.INVOKESTATIC, FRAPI_BRIDGE_INTERNAL, "isVanillaAdapter",
                    "(Lnet/minecraft/class_1087;)Z", false
            ));
            m.instructions.add(new InsnNode(Opcodes.IRETURN));
            cn.methods.add(m);
            changed = true;
        }
        if (!hasEmitBlock) {
            MethodNode m = new MethodNode(
                    Opcodes.ACC_PUBLIC, "emitBlockQuads",
                    "(Lnet/minecraft/class_1920;Lnet/minecraft/class_2680;Lnet/minecraft/class_2338;Ljava/util/function/Supplier;Lnet/fabricmc/fabric/api/renderer/v1/render/RenderContext;)V",
                    null, null
            );
            m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
            m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
            m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 2));
            m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 3));
            m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 4));
            m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 5));
            m.instructions.add(new MethodInsnNode(
                    Opcodes.INVOKESTATIC, FRAPI_BRIDGE_INTERNAL, "emitBlockQuads",
                    "(Lnet/minecraft/class_1087;Lnet/minecraft/class_1920;Lnet/minecraft/class_2680;Lnet/minecraft/class_2338;Ljava/util/function/Supplier;Lnet/fabricmc/fabric/api/renderer/v1/render/RenderContext;)V",
                    false
            ));
            m.instructions.add(new InsnNode(Opcodes.RETURN));
            cn.methods.add(m);
            changed = true;
        }
        if (!hasEmitItem) {
            MethodNode m = new MethodNode(
                    Opcodes.ACC_PUBLIC, "emitItemQuads",
                    "(Lnet/minecraft/class_1799;Ljava/util/function/Supplier;Lnet/fabricmc/fabric/api/renderer/v1/render/RenderContext;)V",
                    null, null
            );
            m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
            m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
            m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 2));
            m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 3));
            m.instructions.add(new MethodInsnNode(
                    Opcodes.INVOKESTATIC, FRAPI_BRIDGE_INTERNAL, "emitItemQuads",
                    "(Lnet/minecraft/class_1087;Lnet/minecraft/class_1799;Ljava/util/function/Supplier;Lnet/fabricmc/fabric/api/renderer/v1/render/RenderContext;)V",
                    false
            ));
            m.instructions.add(new InsnNode(Opcodes.RETURN));
            cn.methods.add(m);
            changed = true;
        }
        return changed;
    }

    /**
     * Experimental Task 14 (Q4 two-way Window.<init> solution):
     * Detects Forge Mixin @Redirect targeting ImmediateWindowHandler.setupMinecraftWindow(...)
     * in Window.<init> and rewrites it to redirect vanilla GLFW.glfwCreateWindow(...) via a
     * parameter-wrapping bridge method calling the original handler with Suppliers.
     */
    private static boolean adaptForgeWindowRedirect(ClassNode cn) {
        if (cn == null || cn.methods == null) return false;
        List<MethodNode> addedBridges = new ArrayList<>();
        for (MethodNode mn : cn.methods) {
            if (!"(Ljava/util/function/IntSupplier;Ljava/util/function/IntSupplier;Ljava/util/function/Supplier;Ljava/util/function/LongSupplier;)J".equals(mn.desc)) {
                continue;
            }
            AnnotationNode redirAnn = findAnnotation(mn.visibleAnnotations, REDIRECT_ANN_DESC);
            if (redirAnn == null || redirAnn.values == null) continue;
            AnnotationNode atAnn = null;
            for (int i = 0; i + 1 < redirAnn.values.size(); i += 2) {
                if ("at".equals(redirAnn.values.get(i)) && redirAnn.values.get(i + 1) instanceof AnnotationNode an) {
                    atAnn = an;
                    break;
                }
            }
            if (atAnn == null || atAnn.values == null) continue;
            boolean targetMatched = false;
            for (int i = 0; i + 1 < atAnn.values.size(); i += 2) {
                if ("target".equals(atAnn.values.get(i)) && FORGE_SETUP_WINDOW_TARGET.equals(atAnn.values.get(i + 1))) {
                    atAnn.values.set(i + 1, VANILLA_GLFW_CREATE_TARGET);
                    targetMatched = true;
                }
            }
            if (!targetMatched) continue;

            // Ensure remap=false on @At and @Redirect
            setAnnKey(atAnn, "remap", Boolean.FALSE);
            setAnnKey(redirAnn, "remap", Boolean.FALSE);

            // Demote original method to @Unique helper and move @Redirect onto the new bridge method
            mn.visibleAnnotations.remove(redirAnn);
            if (findAnnotation(mn.visibleAnnotations, UNIQUE_ANN_DESC) == null) {
                mn.visibleAnnotations.add(new AnnotationNode(UNIQUE_ANN_DESC));
            }
            boolean isStatic = (mn.access & Opcodes.ACC_STATIC) != 0;
            String origName = mn.name;
            String bridgeName = "artynis$winBridge$" + origName;
            int bridgeAccess = (isStatic ? Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC : Opcodes.ACC_PRIVATE);
            MethodNode bridge = new MethodNode(
                    bridgeAccess, bridgeName, "(IILjava/lang/CharSequence;JJ)J", null, null
            );
            bridge.visibleAnnotations = new ArrayList<>();
            bridge.visibleAnnotations.add(redirAnn);

            InsnList insns = bridge.instructions;
            int off = isStatic ? 0 : 1;
            if (!isStatic) {
                insns.add(new VarInsnNode(Opcodes.ALOAD, 0));
            }
            insns.add(new VarInsnNode(Opcodes.ILOAD, off));
            insns.add(new MethodInsnNode(Opcodes.INVOKESTATIC, WINDOW_BRIDGE_INTERNAL, "intSup", "(I)Ljava/util/function/IntSupplier;", false));
            insns.add(new VarInsnNode(Opcodes.ILOAD, off + 1));
            insns.add(new MethodInsnNode(Opcodes.INVOKESTATIC, WINDOW_BRIDGE_INTERNAL, "intSup", "(I)Ljava/util/function/IntSupplier;", false));
            insns.add(new VarInsnNode(Opcodes.ALOAD, off + 2));
            insns.add(new MethodInsnNode(Opcodes.INVOKESTATIC, WINDOW_BRIDGE_INTERNAL, "strSup", "(Ljava/lang/CharSequence;)Ljava/util/function/Supplier;", false));
            insns.add(new VarInsnNode(Opcodes.LLOAD, off + 3));
            insns.add(new MethodInsnNode(Opcodes.INVOKESTATIC, WINDOW_BRIDGE_INTERNAL, "longSup", "(J)Ljava/util/function/LongSupplier;", false));
            insns.add(new MethodInsnNode(
                    isStatic ? Opcodes.INVOKESTATIC : Opcodes.INVOKESPECIAL,
                    cn.name, origName, mn.desc, false
            ));
            insns.add(new InsnNode(Opcodes.LRETURN));
            addedBridges.add(bridge);
            LOGGER.info("[ArtynisWindowBridge] Adapted Forge Window.<init> @Redirect {}#{} -> GLFW.glfwCreateWindow via {}",
                    cn.name, origName, bridgeName);
        }
        if (addedBridges.isEmpty()) return false;
        cn.methods.addAll(addedBridges);
        return true;
    }

    private static AnnotationNode findAnnotation(List<AnnotationNode> list, String desc) {
        if (list == null) return null;
        for (AnnotationNode an : list) {
            if (desc.equals(an.desc)) return an;
        }
        return null;
    }

    private static void setAnnKey(AnnotationNode ann, String key, Object val) {
        if (ann.values == null) ann.values = new ArrayList<>();
        for (int i = 0; i + 1 < ann.values.size(); i += 2) {
            if (key.equals(ann.values.get(i))) {
                ann.values.set(i + 1, val);
                return;
            }
        }
        ann.values.add(key);
        ann.values.add(val);
    }
}
