package io.github.lijiahua1024.rotcennoc.kernel.remap;

import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisFrapiBridge;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import io.github.lijiahua1024.rotcennoc.kernel.cache.CacheStamp;
import io.github.lijiahua1024.rotcennoc.kernel.patch.EventSubclassApplier;
import io.github.lijiahua1024.rotcennoc.kernel.patch.FmlBytecodeTransforms;
import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchManifest;
import io.github.lijiahua1024.rotcennoc.kernel.patch.SafeClassWriter;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Remaps the real Forge 47.4.32 universal jar and Forge-added Minecraft inner classes
 * from SRG to Fabric Intermediary, applies D17 launch-time transforms (CapabilityTokenSubclass,
 * ObjectHolderDefinalize, EventAccessTransformer, EventSubclassTransformer) to Forge & EventBus jars,
 * strips the minimal set of 8 ModLauncher-coupled FML/EventBus classes replaced by kernel/,
 * caches outputs under .cache/remapped/, and collects Forge's runtime dependency jars.
 */
public final class ForgeApiRemapper {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-forge-remap");
    private static final String STAMP_VERSION = "v14-frapi-errors-47.4.32";
    private static final String EVENTBUS_REL_PATH = "net/minecraftforge/eventbus/6.2.33/eventbus-6.2.33.jar";
    // Vanilla client-packaged classes that Forge merges into forge-server.jar and invokes on dedicated servers
    // (DedicatedServer.initServer -> new LanServerPinger when advertiseDedicatedServerToLan=true, default true).
    private static final List<String> SERVER_EXTRA_MC_MOJ_CLASSES = List.of(
            "net/minecraft/client/server/LanServerPinger"
    );

    /**
     * Exact set of 9 ModLauncher-coupled FML/EventBus classes replaced in kernel/ (0 classes replaced in forge-universal.jar).
     * Both the primary class and any nested $*.class entries are stripped from the cached runtime jar.
     */
    public static final Map<String, Set<String>> REPLACED_CLASSES_BY_JAR = Map.of(
            "eventbus-6.2.33.jar", Set.of(
                    "net/minecraftforge/eventbus/ModLauncherFactory"
            ),
            "fmlcore-1.20.1-47.4.32.jar", Set.of(
                    "net/minecraftforge/fml/Bindings",
                    "net/minecraftforge/fml/ModStateManager"
            ),
            "fmlloader-1.20.1-47.4.32.jar", Set.of(
                    "net/minecraftforge/fml/loading/FMLLoader",
                    "net/minecraftforge/fml/loading/ImmediateWindowHandler",
                    "net/minecraftforge/fml/loading/JarVersionLookupHandler",
                    "net/minecraftforge/fml/loading/LanguageLoadingProvider"
            ),
            "javafmllanguage-1.20.1-47.4.32.jar", Set.of(
                    "net/minecraftforge/fml/javafmlmod/FMLModContainer"
            ),
            "mclanguage-1.20.1-47.4.32.jar", Set.of(
                    "net/minecraftforge/fml/mclanguageprovider/MinecraftModLanguageProvider"
            )
    );

    // Forge runtime dependency jars (excluding ASM, Sponge Mixin, bootstraplauncher, and raw eventbus)
    private static final List<String> FORGE_BASE_RUNTIME_LIB_REL_PATHS = List.of(
            "cpw/mods/securejarhandler/2.1.10/securejarhandler-2.1.10.jar",
            "cpw/mods/modlauncher/10.0.9/modlauncher-10.0.9.jar",
            "net/minecraftforge/forgespi/7.0.1/forgespi-7.0.1.jar",
            "net/minecraftforge/fmlcore/1.20.1-47.4.32/fmlcore-1.20.1-47.4.32.jar",
            "net/minecraftforge/fmlloader/1.20.1-47.4.32/fmlloader-1.20.1-47.4.32.jar",
            "net/minecraftforge/fmlearlydisplay/1.20.1-47.4.32/fmlearlydisplay-1.20.1-47.4.32.jar",
            "net/minecraftforge/javafmllanguage/1.20.1-47.4.32/javafmllanguage-1.20.1-47.4.32.jar",
            "net/minecraftforge/lowcodelanguage/1.20.1-47.4.32/lowcodelanguage-1.20.1-47.4.32.jar",
            "net/minecraftforge/mclanguage/1.20.1-47.4.32/mclanguage-1.20.1-47.4.32.jar",
            "net/minecraftforge/mergetool/1.1.5/mergetool-1.1.5-api.jar",
            "net/minecraftforge/accesstransformers/8.0.4/accesstransformers-8.0.4.jar",
            "net/minecraftforge/coremods/5.2.4/coremods-5.2.4.jar",
            "net/minecraftforge/unsafe/0.2.0/unsafe-0.2.0.jar",
            "net/minecraftforge/JarJarFileSystems/0.3.19/JarJarFileSystems-0.3.19.jar",
            "net/minecraftforge/JarJarMetadata/0.3.19/JarJarMetadata-0.3.19.jar",
            "net/minecraftforge/JarJarSelector/0.3.19/JarJarSelector-0.3.19.jar",
            "com/electronwill/night-config/core/3.6.4/core-3.6.4.jar",
            "com/electronwill/night-config/toml/3.6.4/toml-3.6.4.jar",
            "org/apache/maven/maven-artifact/3.8.5/maven-artifact-3.8.5.jar",
            "net/jodah/typetools/0.6.3/typetools-0.6.3.jar",
            "org/antlr/antlr4-runtime/4.9.1/antlr4-runtime-4.9.1.jar",
            "net/minecrell/terminalconsoleappender/1.2.0/terminalconsoleappender-1.2.0.jar",
            "org/jline/jline-reader/3.12.1/jline-reader-3.12.1.jar",
            "org/jline/jline-terminal/3.12.1/jline-terminal-3.12.1.jar",
            "org/openjdk/nashorn/nashorn-core/15.4/nashorn-core-15.4.jar"
    );

    /**
     * Relative paths under forge-client/libraries of the Forge runtime libraries loaded at launch.
     */
    public static List<String> baseRuntimeLibRelPaths() {
        return FORGE_BASE_RUNTIME_LIB_REL_PATHS;
    }

    public record PreparedClasspath(
            Path remappedForgeUniversal,
            Path remappedAddedMcClasses,
            Path remappedServerExtraMcClasses
    ) {}

    /**
     * Produces cached eventbus-6.2.33-artynis.jar with EventSubclassTransformer applied to
     * net/minecraftforge/eventbus/api/Event (pure ASM, does not require EventBus/FML on classpath yet).
     */
    public static Path prepareEventBusJar(ClassLoader hierarchyLoader) throws IOException {
        Path outDir = KernelConfig.remappedCacheDir();
        Files.createDirectories(outDir);
        Path srcJar = KernelConfig.forgeLibrariesDir().resolve(EVENTBUS_REL_PATH);
        if (!Files.exists(srcJar)) {
            throw new IOException("Missing Forge eventbus jar: " + srcJar);
        }
        Path outJar = outDir.resolve("eventbus-6.2.33-artynis.jar");
        Path stampFile = outDir.resolve("eventbus.stamp");
        Set<String> replaced = REPLACED_CLASSES_BY_JAR.get("eventbus-6.2.33.jar");
        String expectedStamp = apiStampBase()
                + "|src=" + CacheStamp.sha256File(srcJar)
                + "|replaced=" + digestStringSet(replaced);

        if (CacheStamp.matches(stampFile, expectedStamp, outJar)) {
            return outJar;
        }
        long t0 = System.currentTimeMillis();
        Map<String, SafeClassWriter.Meta> metas = new HashMap<>();
        Map<String, String> eventBusSuperMap = new HashMap<>();
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipFile zf = new ZipFile(srcJar.toFile())) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (ze.isDirectory()) continue;
                String name = ze.getName();
                if (isSignatureFile(name)) continue;
                if (isReplacedClassEntry(name, replaced)) continue;
                byte[] raw;
                try (InputStream is = zf.getInputStream(ze)) {
                    raw = is.readAllBytes();
                }
                if ("META-INF/MANIFEST.MF".equals(name)) {
                    raw = sanitizeManifest(raw);
                }
                entries.put(name, raw);
                if (name.endsWith(".class")) {
                    ClassReader cr = new ClassReader(raw);
                    if (cr.getSuperName() != null) {
                        eventBusSuperMap.put(cr.getClassName(), cr.getSuperName());
                    }
                    String[] ebItfs = cr.getInterfaces();
                    metas.put(cr.getClassName(), new SafeClassWriter.Meta(cr.getSuperName(), (cr.getAccess() & Opcodes.ACC_INTERFACE) != 0, ebItfs != null ? List.of(ebItfs) : List.of()));
                }
            }
        }

        SafeClassWriter.MetaSource metaSource = SafeClassWriter.fromMetaMapAndClassLoader(metas, hierarchyLoader);
        Path tmp = CacheStamp.createTempSibling(outJar, ".tmp");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(tmp))) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                String name = e.getKey();
                byte[] data = e.getValue();
                if (name.endsWith(".class")) {
                    String internal = name.substring(0, name.length() - 6);
                    String superName = eventBusSuperMap.get(internal);
                    if (EventSubclassApplier.EVENT_INTERNAL.equals(internal)
                            || EventSubclassApplier.isSubclassOfEvent(superName, eventBusSuperMap, hierarchyLoader)) {
                        ClassNode cn = new ClassNode();
                        new ClassReader(data).accept(cn, 0);
                        if (EventSubclassApplier.transform(cn, eventBusSuperMap, hierarchyLoader)) {
                            SafeClassWriter cw = new SafeClassWriter(ClassWriter.COMPUTE_FRAMES, metaSource);
                            cn.accept(cw);
                            data = cw.toByteArray();
                        }
                    }
                }
                jos.putNextEntry(new JarEntry(name));
                jos.write(data);
                jos.closeEntry();
            }
        }
        CacheStamp.moveAtomically(tmp, outJar);
        CacheStamp.writeAtomically(stampFile, CacheStamp.stampFor(expectedStamp, outJar));
        LOGGER.info("Prepared transformed EventBus jar {} in {}ms", outJar.getFileName(), System.currentTimeMillis() - t0);
        return outJar;
    }

    /**
     * Collects all Forge runtime dependency jars (excluding eventbus, which is added via prepareEventBusJar).
     * For jars containing classes replaced in kernel/ (see REPLACED_CLASSES_BY_JAR), produces a cached
     * stripped jar under .cache/remapped/ with those classes removed and MANIFEST.MF sanitized.
     */
    public static List<Path> collectBaseRuntimeLibs() throws IOException {
        List<Path> libs = new ArrayList<>();
        Path libsRoot = KernelConfig.forgeLibrariesDir();
        for (String rel : FORGE_BASE_RUNTIME_LIB_REL_PATHS) {
            Path p = libsRoot.resolve(rel);
            if (!Files.exists(p)) {
                LOGGER.warn("Optional Forge runtime library not found at {}", p);
                continue;
            }
            Set<String> replaced = REPLACED_CLASSES_BY_JAR.get(p.getFileName().toString());
            if (replaced != null && !replaced.isEmpty()) {
                libs.add(prepareStrippedRuntimeJar(p, replaced));
            } else {
                libs.add(p);
            }
        }
        return libs;
    }

    private static Path prepareStrippedRuntimeJar(Path srcJar, Set<String> replacedClasses) throws IOException {
        Path outDir = KernelConfig.remappedCacheDir();
        Files.createDirectories(outDir);
        String fileName = srcJar.getFileName().toString();
        String baseName = fileName.endsWith(".jar") ? fileName.substring(0, fileName.length() - 4) : fileName;
        Path outJar = outDir.resolve(baseName + "-artynis.jar");
        Path stampFile = outDir.resolve(baseName + ".stamp");
        String expectedStamp = apiStampBase()
                + "|src=" + CacheStamp.sha256File(srcJar)
                + "|replaced=" + digestStringSet(replacedClasses);

        if (CacheStamp.matches(stampFile, expectedStamp, outJar)) {
            return outJar;
        }

        int stripped = 0;
        Path tmp = CacheStamp.createTempSibling(outJar, ".tmp");
        try (ZipFile zf = new ZipFile(srcJar.toFile());
             JarOutputStream jos = new JarOutputStream(Files.newOutputStream(tmp))) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (ze.isDirectory()) continue;
                String name = ze.getName();
                if (isSignatureFile(name)) continue;
                if (isReplacedClassEntry(name, replacedClasses)) {
                    stripped++;
                    continue;
                }
                byte[] raw;
                try (InputStream is = zf.getInputStream(ze)) {
                    raw = is.readAllBytes();
                }
                if ("META-INF/MANIFEST.MF".equals(name)) {
                    raw = sanitizeManifest(raw);
                }
                jos.putNextEntry(new JarEntry(name));
                jos.write(raw);
                jos.closeEntry();
            }
        }
        CacheStamp.moveAtomically(tmp, outJar);
        CacheStamp.writeAtomically(stampFile, CacheStamp.stampFor(expectedStamp, outJar));
        LOGGER.info("Prepared stripped runtime jar {} (removed {} class entries)", outJar.getFileName(), stripped);
        return outJar;
    }

    /**
     * Remaps forge-universal.jar (applying D17 CapabilityTokenSubclass, ObjectHolderDefinalize,
     * EventAccessTransformer, and EventSubclassTransformer) and the 8 Forge-added MC classes.
     * Caller must have added EventBus + base Forge runtime libs to the classpath first.
     */
    public static PreparedClasspath prepare(
            SrgToIntermediaryMapper mapper, Remapper remapper, PatchManifest manifest, ClassLoader hierarchyLoader
    ) throws IOException {
        Path outDir = KernelConfig.remappedCacheDir();
        Files.createDirectories(outDir);

        Path universalOut = outDir.resolve("forge-1.20.1-47.4.32-universal-intermediary.jar");
        Path addedMcOut = outDir.resolve("forge-1.20.1-47.4.32-added-mc-intermediary.jar");
        Path serverExtraMcOut = outDir.resolve("forge-1.20.1-47.4.32-server-extra-mc-intermediary.jar");
        Path stampFile = outDir.resolve("remap.stamp");

        Path universalSrc = KernelConfig.forgeUniversalJar();
        Path forgeClientSrc = KernelConfig.forgeClientJar();
        boolean frapiAvailable = ArtynisFrapiBridge.isFrapiAvailable(hierarchyLoader, isDedicatedServerEnv());
        String expectedStamp = apiStampBase()
                + "|univ=" + CacheStamp.sha256File(universalSrc)
                + "|client=" + CacheStamp.sha256File(forgeClientSrc)
                + "|added=" + digestAddedAndServerExtraClasses(manifest.addedClasses(), SERVER_EXTRA_MC_MOJ_CLASSES)
                + "|frapi=" + frapiAvailable;

        boolean upToDate = CacheStamp.matches(stampFile, expectedStamp, universalOut, addedMcOut, serverExtraMcOut);

        if (!upToDate) {
            long t0 = System.currentTimeMillis();
            FmlBytecodeTransforms fml = new FmlBytecodeTransforms();
            int uClasses = remapAndTransformUniversalJar(universalSrc, universalOut, mapper, remapper, fml, hierarchyLoader, frapiAvailable);
            int aClasses = remapSelectedClasses(forgeClientSrc, addedMcOut, manifest.addedClasses(), mapper, remapper);
            int sClasses = remapNamedMojClasses(forgeClientSrc, serverExtraMcOut, SERVER_EXTRA_MC_MOJ_CLASSES, mapper, remapper);
            CacheStamp.writeAtomically(stampFile, CacheStamp.stampFor(expectedStamp, universalOut, addedMcOut, serverExtraMcOut));
            LOGGER.info("Remapped & D17-transformed Forge universal ({} classes), Forge-added MC ({} classes), and server-extra MC ({} classes) in {}ms",
                    uClasses, aClasses, sClasses, System.currentTimeMillis() - t0);
        }

        return new PreparedClasspath(universalOut, addedMcOut, serverExtraMcOut);
    }

    private static int remapAndTransformUniversalJar(
            Path srcJar, Path dstJar, SrgToIntermediaryMapper mapper, Remapper remapper,
            FmlBytecodeTransforms fml, ClassLoader hierarchyLoader, boolean frapiAvailable
    ) throws IOException {
        // Pass 1: remap all classes in-memory to build complete superMap + SafeClassWriter hierarchy metas
        record ClassEntry(String origInternal, ClassNode node) {}
        List<ClassEntry> classEntries = new ArrayList<>();
        Map<String, byte[]> resourceEntries = new LinkedHashMap<>();
        Map<String, String> superMap = new HashMap<>();
        superMap.put(EventSubclassApplier.GENERIC_EVENT_INTERNAL, EventSubclassApplier.EVENT_INTERNAL);
        Map<String, SafeClassWriter.Meta> metas = new HashMap<>();
        Map<String, List<String>> interfacesMap = new HashMap<>();
        Set<String> seenClassNames = new HashSet<>();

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
                    String origInternal = name.substring(0, name.length() - 6);
                    ClassNode cn = mapper.remapClassToNode(raw, remapper);
                    if (!seenClassNames.add(cn.name)) continue;
                    classEntries.add(new ClassEntry(origInternal, cn));
                    if (cn.superName != null) {
                        superMap.put(cn.name, cn.superName);
                    }
                    List<String> cnItfs = cn.interfaces != null ? List.copyOf(cn.interfaces) : List.of();
                    metas.put(cn.name, new SafeClassWriter.Meta(cn.superName, (cn.access & Opcodes.ACC_INTERFACE) != 0, cnItfs));
                    interfacesMap.put(cn.name, cnItfs);
                } else {
                    if ("META-INF/MANIFEST.MF".equals(name)) {
                        raw = sanitizeManifest(raw);
                    }
                    resourceEntries.putIfAbsent(name, raw);
                }
            }
        }

        // Pass 2: apply FML/EventBus launch-time transforms and write with SafeClassWriter when frames/maxs changed
        SafeClassWriter.MetaSource metaSource = SafeClassWriter.fromMetaMapAndClassLoader(metas, hierarchyLoader);
        Set<String> knownMojClasses = mapper.allKnownMojClasses();
        int capTokens = 0, objHolders = 0, eventAts = 0, eventSubclasses = 0, remappedClassStrings = 0;
        Set<String> remappedStringOwners = new TreeSet<>();

        Path tmp = CacheStamp.createTempSibling(dstJar, ".tmp");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(tmp))) {
            for (ClassEntry ce : classEntries) {
                ClassNode cn = ce.node();
                int strCount = remapHardcodedMcClassNameStrings(cn, knownMojClasses, mapper);
                if (strCount > 0) {
                    remappedClassStrings += strCount;
                    remappedStringOwners.add(cn.name);
                }
                boolean needsFrames = false;
                boolean needsMaxs = false;
                if (fml.applyCapabilityTokenSubclass(cn)) {
                    capTokens++;
                    needsFrames = true;
                }
                if (fml.applyObjectHolderDefinalize(cn, ce.origInternal())) {
                    objHolders++;
                }
                if (fml.applyEventAccessTransformer(cn)) {
                    eventAts++;
                }
                if (fml.applyEventSubclassTransform(cn, superMap, hierarchyLoader)) {
                    eventSubclasses++;
                    needsFrames = true;
                }
                if (applyForgePathPackEmptyPathGuard(cn)) {
                    needsFrames = true;
                }
                if (frapiAvailable && injectForgeModelFrapiBridge(cn, superMap, interfacesMap, hierarchyLoader)) {
                    needsMaxs = true;
                }

                ClassWriter cw = needsFrames
                        ? new SafeClassWriter(ClassWriter.COMPUTE_FRAMES, metaSource)
                        : (needsMaxs ? new ClassWriter(ClassWriter.COMPUTE_MAXS) : new ClassWriter(0));
                cn.accept(cw);
                jos.putNextEntry(new JarEntry(cn.name + ".class"));
                jos.write(cw.toByteArray());
                jos.closeEntry();
            }
            for (Map.Entry<String, byte[]> re : resourceEntries.entrySet()) {
                jos.putNextEntry(new JarEntry(re.getKey()));
                jos.write(re.getValue());
                jos.closeEntry();
            }
        }
        CacheStamp.moveAtomically(tmp, dstJar);
        LOGGER.info("Applied D17 transforms to forge-universal: CapabilityToken={}, ObjectHolder={}, EventAT={}, EventSubclass={}, remappedClassStrings={} (in {})",
                capTokens, objHolders, eventAts, eventSubclasses, remappedClassStrings, remappedStringOwners);
        return classEntries.size();
    }

    /**
     * Remaps exact dotted Mojang Minecraft class-name LDC string literals (such as ObjectHolderRegistry's
     * VANILLA_OBJECT_HOLDERS table: "net.minecraft.world.level.block.Blocks" -> "net.minecraft.class_2246")
     * to Fabric Intermediary names so Class.forName lookups inside Forge API resolve under KnotClassLoader.
     */
    private static int remapHardcodedMcClassNameStrings(
            ClassNode cn, Set<String> knownMojClasses, SrgToIntermediaryMapper mapper
    ) {
        if (cn.methods == null) return 0;
        int count = 0;
        for (MethodNode mn : cn.methods) {
            if (mn.instructions == null) continue;
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof String s) {
                    if (!s.startsWith("net.minecraft.") && !s.startsWith("com.mojang.")) continue;
                    String internal = s.replace('.', '/');
                    if (!knownMojClasses.contains(internal)) continue;
                    String mappedInternal = mapper.mapClass(internal);
                    if (!mappedInternal.equals(internal)) {
                        ldc.cst = mappedInternal.replace('/', '.');
                        count++;
                    }
                }
            }
        }
        return count;
    }

    private static boolean applyForgePathPackEmptyPathGuard(ClassNode cn) {
        if (!"net/minecraftforge/resource/PathPackResources".equals(cn.name) || cn.methods == null) {
            return false;
        }
        boolean patched = false;
        for (MethodNode mn : cn.methods) {
            if ((mn.access & Opcodes.ACC_STATIC) != 0 || mn.instructions == null) continue;
            Type[] args = Type.getArgumentTypes(mn.desc);
            if (args.length != 4 || Type.getReturnType(mn.desc).getSort() != Type.VOID) continue;
            if (!"Ljava/lang/String;".equals(args[1].getDescriptor())
                    || !"Ljava/lang/String;".equals(args[2].getDescriptor())) {
                continue;
            }
            if (!"method_14408".equals(mn.name) && !"listResources".equals(mn.name) && !"m_8031_".equals(mn.name)) {
                continue;
            }
            LabelNode cont = new LabelNode();
            InsnList guard = new InsnList();
            guard.add(new VarInsnNode(Opcodes.ALOAD, 0));
            guard.add(new VarInsnNode(Opcodes.ALOAD, 1));
            guard.add(new VarInsnNode(Opcodes.ALOAD, 2));
            guard.add(new VarInsnNode(Opcodes.ALOAD, 3));
            guard.add(new VarInsnNode(Opcodes.ALOAD, 4));
            guard.add(new MethodInsnNode(
                    Opcodes.INVOKESTATIC,
                    "io/github/lijiahua1024/rotcennoc/kernel/bridge/ArtynisD32Bridge",
                    "handleDirectEmptyPathForgePack",
                    "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/String;Ljava/lang/String;Ljava/lang/Object;)Z",
                    false
            ));
            guard.add(new JumpInsnNode(Opcodes.IFEQ, cont));
            guard.add(new InsnNode(Opcodes.RETURN));
            guard.add(cont);
            mn.instructions.insert(guard);
            patched = true;
        }
        return patched;
    }

    private static int remapSelectedClasses(
            Path forgeClientJar, Path dstJar, List<PatchManifest.AddedClassEntry> addedClasses,
            SrgToIntermediaryMapper mapper, Remapper remapper
    ) throws IOException {
        Path tmp = CacheStamp.createTempSibling(dstJar, ".tmp");
        int count = 0;
        try (ZipFile zf = new ZipFile(forgeClientJar.toFile());
             JarOutputStream jos = new JarOutputStream(Files.newOutputStream(tmp))) {
            for (PatchManifest.AddedClassEntry ac : addedClasses) {
                if (ac.action() != null && !"add".equals(ac.action())) {
                    continue;
                }
                ZipEntry ze = zf.getEntry(ac.moj() + ".class");
                if (ze == null) {
                    throw new IllegalStateException("Missing Forge-added class in forge-client jar: " + ac.moj());
                }
                byte[] raw;
                try (InputStream is = zf.getInputStream(ze)) {
                    raw = is.readAllBytes();
                }
                byte[] remapped = mapper.remapClassToBytes(raw, remapper);
                jos.putNextEntry(new JarEntry(ac.inter() + ".class"));
                jos.write(remapped);
                jos.closeEntry();
                count++;
            }
        }
        CacheStamp.moveAtomically(tmp, dstJar);
        return count;
    }

    private static int remapNamedMojClasses(
            Path forgeClientJar, Path dstJar, List<String> mojClasses,
            SrgToIntermediaryMapper mapper, Remapper remapper
    ) throws IOException {
        Path tmp = CacheStamp.createTempSibling(dstJar, ".tmp");
        int count = 0;
        try (ZipFile zf = new ZipFile(forgeClientJar.toFile());
             JarOutputStream jos = new JarOutputStream(Files.newOutputStream(tmp))) {
            for (String moj : mojClasses) {
                ZipEntry ze = zf.getEntry(moj + ".class");
                if (ze == null) {
                    throw new IllegalStateException("Missing server-extra MC class in forge-client jar: " + moj);
                }
                byte[] raw;
                try (InputStream is = zf.getInputStream(ze)) {
                    raw = is.readAllBytes();
                }
                byte[] remapped = mapper.remapClassToBytes(raw, remapper);
                String inter = mapper.mapClass(moj);
                jos.putNextEntry(new JarEntry(inter + ".class"));
                jos.write(remapped);
                jos.closeEntry();
                count++;
            }
        }
        CacheStamp.moveAtomically(tmp, dstJar);
        return count;
    }

    private static String apiStampBase() {
        return CacheStamp.kernelFingerprint(STAMP_VERSION);
    }

    private static String digestStringSet(Set<String> items) {
        if (items == null || items.isEmpty()) return "none";
        List<String> sorted = new ArrayList<>(items);
        Collections.sort(sorted);
        return CacheStamp.sha256Bytes(String.join("\n", sorted).getBytes(StandardCharsets.UTF_8)).substring(0, 16);
    }

    private static String digestAddedAndServerExtraClasses(
            List<PatchManifest.AddedClassEntry> addedClasses,
            List<String> serverExtraMoj
    ) {
        StringBuilder sb = new StringBuilder();
        if (addedClasses != null) {
            for (PatchManifest.AddedClassEntry ac : addedClasses) {
                sb.append("add:").append(ac.moj()).append("->").append(ac.inter())
                        .append(':').append(ac.action()).append('\n');
            }
        }
        if (serverExtraMoj != null) {
            for (String s : serverExtraMoj) {
                sb.append("extra:").append(s).append('\n');
            }
        }
        return CacheStamp.sha256Bytes(sb.toString().getBytes(StandardCharsets.UTF_8)).substring(0, 16);
    }

    private static boolean isReplacedClassEntry(String entryName, Set<String> replacedInternalNames) {
        if (replacedInternalNames == null || replacedInternalNames.isEmpty() || !entryName.endsWith(".class")) {
            return false;
        }
        String internal = entryName.substring(0, entryName.length() - 6);
        if (replacedInternalNames.contains(internal)) {
            return true;
        }
        for (String replaced : replacedInternalNames) {
            if (internal.startsWith(replaced + "$")) {
                return true;
            }
        }
        return false;
    }

    private static boolean isSignatureFile(String name) {
        if (!name.startsWith("META-INF/")) return false;
        String upper = name.toUpperCase(Locale.ROOT);
        return upper.endsWith(".SF") || upper.endsWith(".DSA") || upper.endsWith(".RSA") || upper.endsWith(".EC");
    }

    /**
     * Preserves Manifest Main Attributes and package version metadata (Specification-/Implementation-*),
     * stripping JAR signature digests and Sealed flags so modified/stripped jars load cleanly on KnotClassLoader.
     */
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

    static boolean injectForgeModelFrapiBridge(
            ClassNode cn,
            Map<String, String> superMap,
            Map<String, List<String>> interfacesMap,
            ClassLoader hierarchyLoader
    ) {
        return ForgeModelFrapiSynthesizer.injectIfForgeBakedModel(cn, superMap, interfacesMap, hierarchyLoader);
    }

    private static boolean isDedicatedServerEnv() {
        try {
            FabricLoader loader = FabricLoader.getInstance();
            if (loader != null) {
                return loader.getEnvironmentType() == EnvType.SERVER;
            }
        } catch (Throwable t) {
            LOGGER.debug("FabricLoader environment unavailable while checking dedicated server side: {}", t.toString());
        }
        return false;
    }
}
