package io.github.lijiahua1024.rotcennoc.kernel.patch;

import io.github.lijiahua1024.rotcennoc.kernel.remap.ForgeModRemapper;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.IincInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.MultiANewArrayInsnNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.jar.Manifest;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Implements D28: resolves {@code net.minecraftforge.*} class collisions between Fabric mods and
 * Forge originals strictly by bytecode structure (zero mod-ID or class-name conditionals).
 *
 * <p>Forge originals are always the base. Structural merge strategies:
 * <ol>
 *   <li><b>Dual-Origin Entity</b> (distinct non-synthetic constructor sets on both sides): adds a
 *       synthetic {@code artynis$fabricFacet} flag set in Fabric-only constructors, copies
 *       Fabric-only fields/constructors/methods, and dispatches differing shared instance methods
 *       by {@code this.artynis$fabricFacet}.</li>
 *   <li><b>Dual-Facet Companion</b> (shares state or interacts with Dual-Origin Entities with
 *       semantically divergent methods or differing generic field signatures): duplicates
 *       conflicting/stateful fields under {@code artynis$fab$*}, copies Fabric-only methods and
 *       Fabric implementations of differing/stateful methods, and dispatches by entity parameter,
 *       entity instance field, or {@code ArtynisCollisionDispatch.isFabricCaller(Class)}.</li>
 *   <li><b>Additive / Forge-Base</b> (enums, interfaces, annotations, or classes where Forge is a
 *       superset): keeps Forge base, widens access where Fabric is wider, adds missing Fabric
 *       interfaces and missing non-private Fabric fields/methods (with transitive private helpers).</li>
 * </ol>
 */
public final class ForgePackageCollisionMerger {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-d28-merger");
    private static final String FORGE_PKG_PREFIX = "net/minecraftforge/";
    private static final String FABRIC_FACET_FIELD = "artynis$fabricFacet";
    private static final String FAB_PREFIX = "artynis$fab$";
    private static final String FORGE_PREFIX = "artynis$forge$";
    private static final String DISPATCH_INTERNAL =
            "io/github/lijiahua1024/rotcennoc/kernel/bridge/ArtynisCollisionDispatch";

    private ForgePackageCollisionMerger() {}

    /**
     * Scans all Fabric mod containers currently loaded (excluding minecraft/java/fabricloader and
     * Artynis itself) for pre-existing {@code net/minecraftforge/*.class} entries BEFORE Forge jars
     * are added to KnotClassLoader, capturing the exact bytes KnotClassLoader would resolve.
     */
    public static Map<String, byte[]> collectPreExistingFabricForgeClasses(ClassLoader targetCl) {
        Map<String, byte[]> found = new TreeMap<>();
        if (targetCl == null) {
            return found;
        }
        Set<String> candidateResources = new TreeSet<>();
        Map<String, byte[]> fallbackVersionedBytes = new HashMap<>();
        int runtimeFeature = Runtime.version().feature();
        for (ModContainer mod : FabricLoader.getInstance().getAllMods()) {
            String modId = mod.getMetadata().getId();
            if ("minecraft".equals(modId)
                    || "java".equals(modId)
                    || "fabricloader".equals(modId)
                    || modId.startsWith("artynis_rotcennoc")) {
                continue;
            }
            for (Path root : mod.getRootPaths()) {
                Path forgeDir = root.resolve("net").resolve("minecraftforge");
                if (Files.isDirectory(forgeDir)) {
                    try (Stream<Path> walk = Files.walk(forgeDir)) {
                        walk.filter(Files::isRegularFile)
                                .filter(p -> p.getFileName() != null && p.getFileName().toString().endsWith(".class"))
                                .forEach(p -> {
                                    String rel = root.relativize(p).toString().replace('\\', '/');
                                    if (rel.startsWith(FORGE_PKG_PREFIX) && rel.endsWith(".class")) {
                                        candidateResources.add(rel);
                                    }
                                });
                    } catch (IOException e) {
                        LOGGER.debug("Failed walking net/minecraftforge in mod {}: {}", modId, e.toString());
                    }
                }
                if (isMultiReleaseRoot(root)) {
                    Path versionsDir = root.resolve("META-INF").resolve("versions");
                    if (Files.isDirectory(versionsDir)) {
                        List<Path> verDirs = new ArrayList<>();
                        try (Stream<Path> verStream = Files.list(versionsDir)) {
                            verStream.filter(Files::isDirectory).forEach(verDirs::add);
                        } catch (IOException e) {
                            LOGGER.debug("Failed listing META-INF/versions in mod {}: {}", modId, e.toString());
                        }
                        verDirs.sort(Comparator.comparingInt(ForgePackageCollisionMerger::parseVersionDirNumber));
                        for (Path verDir : verDirs) {
                            int ver = parseVersionDirNumber(verDir);
                            if (ver < 9 || ver > runtimeFeature) {
                                continue;
                            }
                            Path verForgeDir = verDir.resolve("net").resolve("minecraftforge");
                            if (!Files.isDirectory(verForgeDir)) {
                                continue;
                            }
                            try (Stream<Path> walk = Files.walk(verForgeDir)) {
                                walk.filter(Files::isRegularFile)
                                        .filter(p -> p.getFileName() != null && p.getFileName().toString().endsWith(".class"))
                                        .forEach(p -> {
                                            String rel = verDir.relativize(p).toString().replace('\\', '/');
                                            if (rel.startsWith(FORGE_PKG_PREFIX) && rel.endsWith(".class")) {
                                                candidateResources.add(rel);
                                                try {
                                                    fallbackVersionedBytes.put(rel, Files.readAllBytes(p));
                                                } catch (IOException ioe) {
                                                    LOGGER.debug("Failed reading versioned class {} in mod {}: {}", p, modId, ioe.toString());
                                                }
                                            }
                                        });
                            } catch (IOException e) {
                                LOGGER.debug("Failed walking META-INF/versions/{}/net/minecraftforge in mod {}: {}", ver, modId, e.toString());
                            }
                        }
                    }
                }
            }
        }
        for (String res : candidateResources) {
            String internal = res.substring(0, res.length() - 6);
            try (InputStream in = targetCl.getResourceAsStream(res)) {
                if (in != null) {
                    found.put(internal, in.readAllBytes());
                    continue;
                }
            } catch (IOException e) {
                LOGGER.debug("Failed reading pre-existing Fabric class resource {}: {}", res, e.toString());
            }
            byte[] fallback = fallbackVersionedBytes.get(res);
            if (fallback != null) {
                found.put(internal, fallback);
            }
        }
        return found;
    }

    private static boolean isMultiReleaseRoot(Path root) {
        if (root == null) return false;
        Path mfPath = root.resolve("META-INF").resolve("MANIFEST.MF");
        if (!Files.isRegularFile(mfPath)) {
            return false;
        }
        try (InputStream is = Files.newInputStream(mfPath)) {
            Manifest mf = new Manifest(is);
            return "true".equalsIgnoreCase(mf.getMainAttributes().getValue("Multi-Release"));
        } catch (IOException e) {
            return false;
        }
    }

    private static int parseVersionDirNumber(Path verDir) {
        if (verDir == null || verDir.getFileName() == null) return -1;
        try {
            return Integer.parseInt(verDir.getFileName().toString().trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /**
     * Collects all pre-existing {@code net/minecraftforge/*.class} byte variants across every
     * loaded Fabric mod container directly from each container's root paths so a second Fabric mod
     * bundling the same colliding Forge package class is never shadowed by the first mod on
     * {@code KnotClassLoader}.
     */
    public static Map<String, List<byte[]>> collectAllPreExistingFabricForgeClasses() {
        Map<String, List<byte[]>> found = new TreeMap<>();
        for (ModContainer mod : FabricLoader.getInstance().getAllMods()) {
            String modId = mod.getMetadata().getId();
            if ("minecraft".equals(modId)
                    || "java".equals(modId)
                    || "fabricloader".equals(modId)
                    || modId.startsWith("artynis_rotcennoc")) {
                continue;
            }
            for (Path root : mod.getRootPaths()) {
                for (Map.Entry<String, byte[]> entry : effectiveForgeClasses(modId, root).entrySet()) {
                    List<byte[]> list = found.computeIfAbsent(entry.getKey(), k -> new ArrayList<>());
                    boolean dup = false;
                    for (byte[] prev : list) {
                        if (Arrays.equals(prev, entry.getValue())) {
                            dup = true;
                            break;
                        }
                    }
                    if (!dup) {
                        list.add(entry.getValue());
                    }
                }
            }
        }
        return found;
    }

    /** The {@code net/minecraftforge} classes one container root contributes on this Java version. */
    private static Map<String, byte[]> effectiveForgeClasses(String modId, Path root) {
        Map<String, byte[]> effective = new TreeMap<>();
        readForgeClasses(modId, root, effective);
        Path versionsDir = root.resolve("META-INF").resolve("versions");
        if (isMultiReleaseRoot(root) && Files.isDirectory(versionsDir)) {
            int runtimeFeature = Runtime.version().feature();
            List<Path> verDirs = new ArrayList<>();
            try (Stream<Path> verStream = Files.list(versionsDir)) {
                verStream.filter(Files::isDirectory).forEach(verDirs::add);
            } catch (IOException e) {
                LOGGER.debug("Failed listing META-INF/versions in mod {}: {}", modId, e.toString());
            }
            verDirs.sort(Comparator.comparingInt(ForgePackageCollisionMerger::parseVersionDirNumber));
            for (Path verDir : verDirs) {
                int ver = parseVersionDirNumber(verDir);
                if (ver >= 9 && ver <= runtimeFeature) {
                    readForgeClasses(modId, verDir, effective);
                }
            }
        }
        return effective;
    }

    private static void readForgeClasses(String modId, Path base, Map<String, byte[]> out) {
        Path forgeDir = base.resolve("net").resolve("minecraftforge");
        if (!Files.isDirectory(forgeDir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(forgeDir)) {
            List<Path> classFiles = walk.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName() != null && p.getFileName().toString().endsWith(".class"))
                    .sorted()
                    .toList();
            for (Path p : classFiles) {
                String rel = base.relativize(p).toString().replace('\\', '/');
                if (rel.startsWith(FORGE_PKG_PREFIX)) {
                    out.put(rel.substring(0, rel.length() - 6), Files.readAllBytes(p));
                }
            }
        } catch (IOException e) {
            LOGGER.debug("Failed reading net/minecraftforge classes in mod {}: {}", modId, e.toString());
        }
    }

    /**
     * Multi-mod D28 entry point: pre-combines class variants when two or more Fabric mods bundle
     * the same {@code net.minecraftforge.*} class before running the 3-pass structural merger.
     */
    public static Map<String, byte[]> mergeMulti(
            Map<String, List<byte[]>> fabricClassVariants,
            List<Path> forgeJars,
            ClassLoader fallbackClassLoader
    ) throws IOException {
        if (fabricClassVariants == null || fabricClassVariants.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, byte[]> forgeClasses = indexForgeOriginalClasses(forgeJars);
        Map<String, byte[]> combinedFabricBytes = new TreeMap<>();
        SafeClassWriter.ClassByteSource preSource = internalName -> {
            byte[] fb = forgeClasses.get(internalName);
            if (fb != null) return fb;
            List<byte[]> vs = fabricClassVariants.get(internalName);
            if (vs != null && !vs.isEmpty()) return vs.get(0);
            return SafeClassWriter.fromMapAndClassLoader(null, fallbackClassLoader).findClassBytes(internalName);
        };
        for (Map.Entry<String, List<byte[]>> e : fabricClassVariants.entrySet()) {
            String internal = e.getKey();
            List<byte[]> variants = e.getValue();
            if (variants == null || variants.isEmpty()) continue;
            if (variants.size() == 1 || !forgeClasses.containsKey(internal)) {
                combinedFabricBytes.put(internal, variants.get(0));
                continue;
            }
            ClassNode fcn = parse(forgeClasses.get(internal));
            ClassNode combined = combineFabricVariants(fcn, variants, internal);
            ClassWriter cw = new SafeClassWriter(ClassWriter.COMPUTE_MAXS, preSource);
            combined.accept(cw);
            combinedFabricBytes.put(internal, cw.toByteArray());
        }
        return merge(combinedFabricBytes, forgeJars, fallbackClassLoader);
    }

    private static ClassNode combineFabricVariants(ClassNode fcn, List<byte[]> variants, String internal) {
        ClassNode base = parse(variants.get(0));
        if (!Objects.equals(fcn.superName, base.superName)) {
            LOGGER.error("[ArtynisRotcennoc] D28_INCOMPATIBLE_SUPERCLASS class={} forgeSuper={} fabricSuper={}",
                    internal.replace('/', '.'), fcn.superName, base.superName);
            throw new IllegalStateException("D28 incompatible superclass collision on "
                    + internal.replace('/', '.') + ": forge=" + fcn.superName + ", fabric=" + base.superName);
        }
        for (int idx = 1; idx < variants.size(); idx++) {
            ClassNode extra = parse(variants.get(idx));
            if (!Objects.equals(fcn.superName, extra.superName)) {
                LOGGER.error("[ArtynisRotcennoc] D28_INCOMPATIBLE_SUPERCLASS class={} forgeSuper={} fabricSuper={}",
                        internal.replace('/', '.'), fcn.superName, extra.superName);
                throw new IllegalStateException("D28 incompatible superclass collision on "
                        + internal.replace('/', '.') + ": forge=" + fcn.superName + ", fabric=" + extra.superName);
            }
            widenSharedAccess(base, extra);
            addMissingInterfaces(base, extra);

            String privPrefix = "artynis$fabv" + idx + "$";
            Map<String, FieldNode> forgeOrigFields = indexFields(fcn);
            Map<String, FieldNode> baseFields = indexFields(base);
            Map<String, String> extraFieldRemap = new HashMap<>();
            Map<String, String> clinitStaticFieldRemap = new HashMap<>();
            for (FieldNode ef : extra.fields) {
                FieldNode origForgeField = forgeOrigFields.get(ef.name);
                if ((ef.access & Opcodes.ACC_PRIVATE) != 0
                        && origForgeField != null
                        && Objects.equals(origForgeField.desc, ef.desc)) {
                    continue;
                }
                if ((ef.access & Opcodes.ACC_SYNTHETIC) != 0
                        && baseFields.containsKey(ef.name)
                        && Objects.equals(baseFields.get(ef.name).desc, ef.desc)) {
                    continue;
                }
                if (!baseFields.containsKey(ef.name)) {
                    FieldNode cloned = cloneField(ef);
                    if ((cloned.access & Opcodes.ACC_STATIC) != 0) {
                        cloned.access &= ~Opcodes.ACC_FINAL;
                        clinitStaticFieldRemap.put(ef.name, cloned.name);
                    }
                    base.fields.add(cloned);
                    baseFields.put(cloned.name, cloned);
                } else if ((ef.access & Opcodes.ACC_PRIVATE) != 0) {
                    String renamed = privPrefix + ef.name;
                    FieldNode cloned = cloneField(ef);
                    cloned.name = renamed;
                    if ((cloned.access & Opcodes.ACC_STATIC) != 0) {
                        cloned.access &= ~Opcodes.ACC_FINAL;
                        clinitStaticFieldRemap.put(ef.name, renamed);
                    }
                    base.fields.add(cloned);
                    baseFields.put(renamed, cloned);
                    extraFieldRemap.put(ef.name, renamed);
                }
            }

            Map<String, MethodNode> baseMethods = indexMethods(base);
            Map<String, MethodNode> extraMethods = indexMethods(extra);
            List<MethodNode> toCopy = new ArrayList<>();
            for (MethodNode em : extra.methods) {
                if ("<init>".equals(em.name) || "<clinit>".equals(em.name)) continue;
                if ((em.access & Opcodes.ACC_PRIVATE) != 0) continue;
                if ((em.access & Opcodes.ACC_SYNTHETIC) != 0 && (em.access & Opcodes.ACC_BRIDGE) == 0) continue;
                if (!baseMethods.containsKey(methodKey(em))) {
                    toCopy.add(em);
                }
            }

            Set<String> neededPrivateKeys = new LinkedHashSet<>();
            List<MethodNode> queue = new ArrayList<>(toCopy);
            MethodNode extraClinit = findMethod(extra, "<clinit>", "()V");
            if (!clinitStaticFieldRemap.isEmpty() && extraClinit != null) {
                queue.add(extraClinit);
            }
            while (!queue.isEmpty()) {
                MethodNode cur = queue.remove(0);
                if (cur.instructions == null) continue;
                for (AbstractInsnNode insn : cur.instructions) {
                    if (insn instanceof MethodInsnNode mi && mi.owner.equals(extra.name)) {
                        String k = mi.name + mi.desc;
                        MethodNode target = extraMethods.get(k);
                        if (isTransitiveHelperMethod(target) && neededPrivateKeys.add(k)) {
                            queue.add(target);
                        }
                    } else if (insn instanceof InvokeDynamicInsnNode indy && indy.bsmArgs != null) {
                        for (Object arg : indy.bsmArgs) {
                            if (arg instanceof Handle h && h.getOwner().equals(extra.name)) {
                                String k = h.getName() + h.getDesc();
                                MethodNode target = extraMethods.get(k);
                                if (isTransitiveHelperMethod(target) && neededPrivateKeys.add(k)) {
                                    queue.add(target);
                                }
                            }
                        }
                    }
                }
            }

            Map<String, String> privateRemap = new HashMap<>();
            Map<String, Boolean> privateIsInst = new HashMap<>();
            for (String k : neededPrivateKeys) {
                MethodNode pm = extraMethods.get(k);
                privateRemap.put(k, privPrefix + pm.name);
                privateIsInst.put(k, (pm.access & Opcodes.ACC_STATIC) == 0);
            }
            for (MethodNode em : toCopy) {
                base.methods.add(cloneAndRewriteMethod(
                    em, em.name, em.access, extra.name, extraFieldRemap, privateRemap, privateIsInst
                ));
            }
            for (String k : neededPrivateKeys) {
                MethodNode pm = extraMethods.get(k);
                base.methods.add(cloneAndRewriteMethod(
                    pm, privateRemap.get(k), pm.access, extra.name, extraFieldRemap, privateRemap, privateIsInst
                ));
            }
            if (!clinitStaticFieldRemap.isEmpty() && extraClinit != null) {
                Map<String, String> clinitRemap = new HashMap<>(extraFieldRemap);
                clinitRemap.putAll(clinitStaticFieldRemap);
                String clinitHelper = privPrefix + "clinit";
                MethodNode helperMn = buildFabricClinitHelper(
                    extraClinit, clinitHelper, extra.name, clinitRemap, privateRemap, privateIsInst
                );
                base.methods.add(helperMn);
                MethodNode baseClinit = findMethod(base, "<clinit>", "()V");
                if (baseClinit != null) {
                    appendStaticVoidCallBeforeReturn(baseClinit, base.name, clinitHelper);
                } else {
                    MethodNode synthClinit = new MethodNode(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
                    synthClinit.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, base.name, clinitHelper, "()V", false));
                    synthClinit.instructions.add(new InsnNode(Opcodes.RETURN));
                    base.methods.add(synthClinit);
                }
            }
        }
        return base;
    }

    /**
     * Indexes all {@code net/minecraftforge/*.class} entries from Forge's prepared runtime jars,
     * selecting the highest active Multi-Release entry ({@code <= Runtime.version().feature()}) per jar.
     */
    public static Map<String, byte[]> indexForgeOriginalClasses(List<Path> forgeJars) throws IOException {
        Map<String, byte[]> result = new HashMap<>();
        int runtimeFeature = Runtime.version().feature();
        for (Path jar : forgeJars) {
            if (jar == null || !Files.isRegularFile(jar)) continue;
            Map<String, Integer> bestVerInJar = new HashMap<>();
            Map<String, byte[]> bestBytesInJar = new LinkedHashMap<>();
            try (ZipFile zf = new ZipFile(jar.toFile())) {
                boolean multiRelease = ForgeModRemapper.isMultiReleaseZip(zf);
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    ZipEntry ze = en.nextElement();
                    if (ze.isDirectory()) continue;
                    String name = ze.getName();
                    if (!name.endsWith(".class") || name.equals("module-info.class") || name.endsWith("/module-info.class")) {
                        continue;
                    }
                    int effVer = 8;
                    String logicalName = name;
                    if (name.startsWith("META-INF/")) {
                        if (!multiRelease) continue;
                        int mrVer = ForgeModRemapper.extractMultiReleaseVersion(name);
                        if (mrVer < 9 || mrVer > runtimeFeature) continue;
                        String mrPrefix = ForgeModRemapper.extractMultiReleasePrefix(name);
                        if (mrPrefix.isEmpty()) continue;
                        logicalName = name.substring(mrPrefix.length());
                        effVer = mrVer;
                    }
                    if (!logicalName.startsWith(FORGE_PKG_PREFIX)) continue;
                    String internal = logicalName.substring(0, logicalName.length() - 6);
                    Integer prevVer = bestVerInJar.get(internal);
                    if (prevVer == null || effVer > prevVer) {
                        try (InputStream is = zf.getInputStream(ze)) {
                            bestBytesInJar.put(internal, is.readAllBytes());
                            bestVerInJar.put(internal, effVer);
                        }
                    }
                }
            }
            for (Map.Entry<String, byte[]> e : bestBytesInJar.entrySet()) {
                result.putIfAbsent(e.getKey(), e.getValue());
            }
        }
        return result;
    }

    /**
     * Structurally merges every colliding class present in both {@code fabricClasses} and
     * {@code forgeJars}, returning a map of {@code dotClassName -> mergedClassBytes} ready for
     * {@code GameTransformer.patchedClasses}.
     */
    public static Map<String, byte[]> merge(
            Map<String, byte[]> fabricClasses,
            List<Path> forgeJars,
            ClassLoader fallbackClassLoader
    ) throws IOException {
        if (fabricClasses == null || fabricClasses.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, byte[]> forgeClasses = indexForgeOriginalClasses(forgeJars);
        Map<String, ClassNode> forgeNodes = new TreeMap<>();
        Map<String, ClassNode> fabricNodes = new TreeMap<>();

        for (Map.Entry<String, byte[]> entry : fabricClasses.entrySet()) {
            String internal = entry.getKey();
            byte[] forgeBytes = forgeClasses.get(internal);
            if (forgeBytes == null) {
                continue;
            }
            ClassNode fcn = parse(forgeBytes);
            ClassNode bcn = parse(entry.getValue());
            if (!Objects.equals(fcn.superName, bcn.superName)) {
                LOGGER.error("[ArtynisRotcennoc] D28_INCOMPATIBLE_SUPERCLASS class={} forgeSuper={} fabricSuper={}",
                        internal.replace('/', '.'), fcn.superName, bcn.superName);
                throw new IllegalStateException("D28 incompatible superclass collision on "
                        + internal.replace('/', '.') + ": forge=" + fcn.superName + ", fabric=" + bcn.superName);
            }
            forgeNodes.put(internal, fcn);
            fabricNodes.put(internal, bcn);
        }

        if (forgeNodes.isEmpty()) {
            return Collections.emptyMap();
        }

        // Pass 1: Identify Dual-Origin Entity classes (distinct constructor sets on both sides)
        Set<String> entityClasses = new LinkedHashSet<>();
        for (String internal : forgeNodes.keySet()) {
            ClassNode fcn = forgeNodes.get(internal);
            ClassNode bcn = fabricNodes.get(internal);
            if (isDualOriginEntity(fcn, bcn)) {
                entityClasses.add(internal);
            }
        }

        // Pass 2: Identify Dual-Facet Companion classes
        Set<String> companionClasses = new LinkedHashSet<>();
        for (String internal : forgeNodes.keySet()) {
            if (entityClasses.contains(internal)) continue;
            ClassNode fcn = forgeNodes.get(internal);
            ClassNode bcn = fabricNodes.get(internal);
            if (isDualFacetCompanion(fcn, bcn, entityClasses)) {
                companionClasses.add(internal);
            }
        }

        SafeClassWriter.ClassByteSource byteSource = internalName -> {
            byte[] fb = forgeClasses.get(internalName);
            if (fb != null) return fb;
            byte[] bb = fabricClasses.get(internalName);
            if (bb != null) return bb;
            return SafeClassWriter.fromMapAndClassLoader(null, fallbackClassLoader).findClassBytes(internalName);
        };

        Map<String, byte[]> mergedOut = new LinkedHashMap<>();
        int entityCount = 0;
        int companionCount = 0;
        int additiveCount = 0;
        int forgeBaseCount = 0;

        for (String internal : forgeNodes.keySet()) {
            ClassNode fcn = forgeNodes.get(internal);
            ClassNode bcn = fabricNodes.get(internal);
            String dotName = internal.replace('/', '.');

            if (entityClasses.contains(internal)) {
                mergeDualOriginEntity(fcn, bcn);
                mergedOut.put(dotName, emit(fcn, byteSource));
                entityCount++;
                LOGGER.info("D28 merged Dual-Origin Entity class {}", dotName);
            } else if (companionClasses.contains(internal)) {
                mergeDualFacetCompanion(fcn, bcn, entityClasses);
                mergedOut.put(dotName, emit(fcn, byteSource));
                companionCount++;
                LOGGER.info("D28 merged Dual-Facet Companion class {}", dotName);
            } else {
                boolean modified = mergeAdditive(fcn, bcn);
                if (modified) {
                    mergedOut.put(dotName, emit(fcn, byteSource));
                    additiveCount++;
                    LOGGER.info("D28 merged Additive class {}", dotName);
                } else {
                    mergedOut.put(dotName, forgeClasses.get(internal));
                    forgeBaseCount++;
                }
            }
        }

        LOGGER.info("[ArtynisRotcennoc] D28 resolved {} net.minecraftforge.* class collision(s): entity={}, companion={}, additive={}, forgeBase={}",
                mergedOut.size(), entityCount, companionCount, additiveCount, forgeBaseCount);
        return mergedOut;
    }

    private static ClassNode parse(byte[] bytes) {
        ClassNode cn = new ClassNode();
        new ClassReader(bytes).accept(cn, 0);
        return cn;
    }

    private static byte[] emit(ClassNode cn, SafeClassWriter.ClassByteSource byteSource) {
        ClassWriter cw = new SafeClassWriter(ClassWriter.COMPUTE_FRAMES, byteSource);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static boolean isConcreteClass(ClassNode cn) {
        return (cn.access & (Opcodes.ACC_INTERFACE | Opcodes.ACC_ENUM | Opcodes.ACC_ANNOTATION)) == 0;
    }

    private static boolean isDualOriginEntity(ClassNode fcn, ClassNode bcn) {
        if (!isConcreteClass(fcn) || !isConcreteClass(bcn)) {
            return false;
        }
        Set<String> forgeCtors = new HashSet<>();
        for (MethodNode m : fcn.methods) {
            if ("<init>".equals(m.name) && (m.access & Opcodes.ACC_SYNTHETIC) == 0) {
                forgeCtors.add(m.desc);
            }
        }
        Set<String> fabricCtors = new HashSet<>();
        for (MethodNode m : bcn.methods) {
            if ("<init>".equals(m.name) && (m.access & Opcodes.ACC_SYNTHETIC) == 0) {
                fabricCtors.add(m.desc);
            }
        }
        boolean hasForgeOnlyCtor = false;
        for (String d : forgeCtors) {
            if (!fabricCtors.contains(d)) {
                hasForgeOnlyCtor = true;
                break;
            }
        }
        boolean hasFabricOnlyCtor = false;
        for (String d : fabricCtors) {
            if (!forgeCtors.contains(d)) {
                hasFabricOnlyCtor = true;
                break;
            }
        }
        return hasForgeOnlyCtor && hasFabricOnlyCtor;
    }

    private static boolean isDualFacetCompanion(ClassNode fcn, ClassNode bcn, Set<String> entityClasses) {
        if (!isConcreteClass(fcn) || !isConcreteClass(bcn)) {
            return false;
        }
        // (a) Shared field with differing generic signature
        if (hasDifferingFieldSignature(fcn, bcn)) {
            return true;
        }
        Map<String, MethodNode> forgeMethods = indexMethods(fcn);
        Map<String, MethodNode> fabricMethods = indexMethods(bcn);

        // (b) Non-private Fabric-only method alongside differing shared non-private/package-private methods
        boolean hasFabricOnlyNonPrivate = false;
        for (MethodNode bm : bcn.methods) {
            if ("<init>".equals(bm.name) || "<clinit>".equals(bm.name)) continue;
            if ((bm.access & (Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC)) != 0) continue;
            if (!forgeMethods.containsKey(methodKey(bm))) {
                hasFabricOnlyNonPrivate = true;
                break;
            }
        }
        boolean hasSharedDiff = false;
        for (MethodNode bm : bcn.methods) {
            if ("<init>".equals(bm.name) || "<clinit>".equals(bm.name)) continue;
            MethodNode fm = forgeMethods.get(methodKey(bm));
            if (fm != null && !methodsBytecodeEqual(fm, bm)) {
                hasSharedDiff = true;
                break;
            }
        }
        if (hasFabricOnlyNonPrivate && hasSharedDiff) {
            return true;
        }

        // (c) Instance field of an entity class + differing method calling external non-Forge/JDK APIs
        if (findEntityField(fcn, entityClasses) != null) {
            for (MethodNode bm : bcn.methods) {
                if ("<init>".equals(bm.name) || "<clinit>".equals(bm.name)) continue;
                MethodNode fm = forgeMethods.get(methodKey(bm));
                if (fm != null && !methodsBytecodeEqual(fm, bm) && referencesNonBaseExternal(bm, fcn.name)) {
                    return true;
                }
            }
        }

        // (d) Method taking an entity class parameter whose bytecode diverges and references external APIs
        for (MethodNode bm : bcn.methods) {
            if ("<init>".equals(bm.name) || "<clinit>".equals(bm.name)) continue;
            if (findEntityParamSlot(bm, entityClasses) >= 0) {
                MethodNode fm = forgeMethods.get(methodKey(bm));
                if (fm != null && !methodsBytecodeEqual(fm, bm) && referencesNonBaseExternal(bm, fcn.name)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasDifferingFieldSignature(ClassNode fcn, ClassNode bcn) {
        Map<String, FieldNode> ff = indexFields(fcn);
        for (FieldNode bf : bcn.fields) {
            FieldNode f = ff.get(bf.name);
            if (f != null && Objects.equals(f.desc, bf.desc) && !Objects.equals(f.signature, bf.signature)) {
                return true;
            }
        }
        return false;
    }

    private static boolean referencesNonBaseExternal(MethodNode mn, String selfOwner) {
        if (mn.instructions == null) return false;
        for (AbstractInsnNode insn : mn.instructions) {
            String refOwner = null;
            if (insn instanceof MethodInsnNode mi) {
                refOwner = mi.owner;
            } else if (insn instanceof FieldInsnNode fi) {
                refOwner = fi.owner;
            }
            if (refOwner != null && !refOwner.equals(selfOwner) && isNonBaseExternalOwner(refOwner)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isNonBaseExternalOwner(String owner) {
        return !owner.startsWith("java/")
                && !owner.startsWith("javax/")
                && !owner.startsWith("org/slf4j/")
                && !owner.startsWith("org/apache/")
                && !owner.startsWith("com/google/")
                && !owner.startsWith("com/mojang/")
                && !owner.startsWith("com/electronwill/")
                && !owner.startsWith("net/minecraftforge/")
                && !owner.startsWith("cpw/mods/");
    }

    // ==================== Pass 1: Dual-Origin Entity Merge ====================

    private static void mergeDualOriginEntity(ClassNode fcn, ClassNode bcn) {
        widenSharedAccess(fcn, bcn);
        addMissingInterfaces(fcn, bcn);

        // Add synthetic facet flag
        fcn.fields.add(new FieldNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_SYNTHETIC, FABRIC_FACET_FIELD, "Z", null, null));

        // Copy Fabric-only fields
        Map<String, FieldNode> forgeFields = indexFields(fcn);
        for (FieldNode bf : bcn.fields) {
            if (!forgeFields.containsKey(bf.name)) {
                fcn.fields.add(cloneField(bf));
            }
        }

        Map<String, MethodNode> forgeMethods = indexMethods(fcn);
        Map<String, String> fabricMethodRemap = new HashMap<>();
        Map<String, Boolean> fabricTargetIsPrivateInstance = new HashMap<>();

        // Identify shared differing instance methods + Fabric-only private methods to rename
        List<MethodNode> sharedDiffering = new ArrayList<>();
        List<MethodNode> fabricOnlyNonCtors = new ArrayList<>();
        List<MethodNode> fabricOnlyCtors = new ArrayList<>();

        for (MethodNode bm : bcn.methods) {
            if ("<clinit>".equals(bm.name)) continue;
            String key = methodKey(bm);
            MethodNode fm = forgeMethods.get(key);
            if ("<init>".equals(bm.name)) {
                if (fm == null) {
                    fabricOnlyCtors.add(bm);
                }
            } else if (fm == null) {
                fabricOnlyNonCtors.add(bm);
                if ((bm.access & Opcodes.ACC_PRIVATE) != 0) {
                    String newName = FAB_PREFIX + bm.name;
                    fabricMethodRemap.put(key, newName);
                    fabricTargetIsPrivateInstance.put(key, (bm.access & Opcodes.ACC_STATIC) == 0);
                }
            } else if ((bm.access & Opcodes.ACC_STATIC) == 0 && !methodsBytecodeEqual(fm, bm)) {
                sharedDiffering.add(bm);
                String fabName = FAB_PREFIX + bm.name;
                fabricMethodRemap.put(key, fabName);
                fabricTargetIsPrivateInstance.put(key, true);
            }
        }

        // Copy Fabric-only constructors, injecting `this.artynis$fabricFacet = true` after super.<init>
        for (MethodNode ctor : fabricOnlyCtors) {
            MethodNode copy = cloneAndRewriteMethod(
                    ctor, ctor.name, ctor.access, bcn.name, Collections.emptyMap(),
                    fabricMethodRemap, fabricTargetIsPrivateInstance
            );
            injectSetFabricFacetAfterSuperInit(copy, fcn.name, fcn.superName);
            fcn.methods.add(copy);
        }

        // Copy Fabric-only non-constructor methods
        for (MethodNode bm : fabricOnlyNonCtors) {
            String key = methodKey(bm);
            String targetName = fabricMethodRemap.getOrDefault(key, bm.name);
            MethodNode copy = cloneAndRewriteMethod(
                    bm, targetName, bm.access, bcn.name, Collections.emptyMap(),
                    fabricMethodRemap, fabricTargetIsPrivateInstance
            );
            fcn.methods.add(copy);
        }

        // Dual-dispatch shared differing instance methods via `this.artynis$fabricFacet`
        for (MethodNode bm : sharedDiffering) {
            String key = methodKey(bm);
            MethodNode fm = forgeMethods.get(key);
            String forgeHelper = FORGE_PREFIX + fm.name;
            String fabHelper = FAB_PREFIX + bm.name;

            MethodNode forgeCopy = cloneMethodBodyOnly(fm, forgeHelper, toPrivate(fm.access));
            MethodNode fabCopy = cloneAndRewriteMethod(
                    bm, fabHelper, toPrivate(bm.access), bcn.name, Collections.emptyMap(),
                    fabricMethodRemap, fabricTargetIsPrivateInstance
            );
            fcn.methods.add(forgeCopy);
            fcn.methods.add(fabCopy);

            replaceWithThisFacetDispatch(fm, fcn.name, fabHelper, forgeHelper);
        }
    }

    // ==================== Pass 2: Dual-Facet Companion Merge ====================

    private static void mergeDualFacetCompanion(ClassNode fcn, ClassNode bcn, Set<String> entityClasses) {
        widenSharedAccess(fcn, bcn);
        addMissingInterfaces(fcn, bcn);

        Map<String, FieldNode> forgeFields = indexFields(fcn);
        Map<String, String> fabricFieldRemap = new HashMap<>();

        // Determine instance fields that require dual state
        boolean needsDualInstanceState = hasDifferingFieldSignature(fcn, bcn);
        if (needsDualInstanceState) {
            for (FieldNode bf : bcn.fields) {
                if ((bf.access & Opcodes.ACC_STATIC) != 0) continue;
                FieldNode ff = forgeFields.get(bf.name);
                if (ff != null) {
                    String fabFieldName = FAB_PREFIX + bf.name;
                    fabricFieldRemap.put(bf.name, fabFieldName);
                    int acc = (bf.access & ~Opcodes.ACC_FINAL & ~Opcodes.ACC_PUBLIC & ~Opcodes.ACC_PROTECTED)
                            | Opcodes.ACC_PRIVATE;
                    fcn.fields.add(new FieldNode(acc, fabFieldName, bf.desc, bf.signature, null));
                }
            }
        }

        // Copy any Fabric-only fields
        for (FieldNode bf : bcn.fields) {
            if (!forgeFields.containsKey(bf.name)) {
                fcn.fields.add(cloneField(bf));
            }
        }

        // Determine static fields whose <clinit> initializer diverges using non-base external classes
        MethodNode forgeClinit = findMethod(fcn, "<clinit>", "()V");
        MethodNode fabricClinit = findMethod(bcn, "<clinit>", "()V");
        Set<String> divergingStaticFields = findDivergingStaticFields(fcn.name, forgeClinit, fabricClinit, forgeFields);
        for (String sfName : divergingStaticFields) {
            FieldNode ff = forgeFields.get(sfName);
            if (ff == null) continue;
            String fabFieldName = FAB_PREFIX + sfName;
            fabricFieldRemap.put(sfName, fabFieldName);
            int acc = (ff.access & ~Opcodes.ACC_FINAL & ~Opcodes.ACC_PUBLIC & ~Opcodes.ACC_PROTECTED)
                    | Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC;
            fcn.fields.add(new FieldNode(acc, fabFieldName, ff.desc, ff.signature, null));
        }

        Map<String, MethodNode> forgeMethods = indexMethods(fcn);
        Map<String, String> fabricMethodRemap = new HashMap<>();
        Map<String, Boolean> fabricTargetIsPrivateInstance = new HashMap<>();

        List<MethodNode> fabricOnlyMethods = new ArrayList<>();
        List<MethodNode> sharedDualMethods = new ArrayList<>();

        for (MethodNode bm : bcn.methods) {
            if ("<init>".equals(bm.name) || "<clinit>".equals(bm.name)) continue;
            String key = methodKey(bm);
            MethodNode fm = forgeMethods.get(key);
            if (fm == null) {
                fabricOnlyMethods.add(bm);
                if ((bm.access & Opcodes.ACC_PRIVATE) != 0) {
                    String newName = FAB_PREFIX + bm.name;
                    fabricMethodRemap.put(key, newName);
                    fabricTargetIsPrivateInstance.put(key, (bm.access & Opcodes.ACC_STATIC) == 0);
                }
            } else if (!methodsBytecodeEqual(fm, bm) || accessesAnyField(bm, bcn.name, fabricFieldRemap.keySet())) {
                sharedDualMethods.add(bm);
                String fabName = FAB_PREFIX + bm.name;
                fabricMethodRemap.put(key, fabName);
                fabricTargetIsPrivateInstance.put(key, (bm.access & Opcodes.ACC_STATIC) == 0);
            }
        }

        // If instance state was duplicated, run Fabric's <init> field initializers at end of Forge <init>
        if (needsDualInstanceState) {
            for (MethodNode bInit : bcn.methods) {
                if (!"<init>".equals(bInit.name)) continue;
                MethodNode fInit = forgeMethods.get(methodKey(bInit));
                if (fInit == null) continue;
                String initHelperName = FAB_PREFIX + "init$" + Math.abs(bInit.desc.hashCode());
                MethodNode initHelper = buildFabricInitHelper(
                        bInit, initHelperName, bcn.name, bcn.superName,
                        fabricFieldRemap, fabricMethodRemap, fabricTargetIsPrivateInstance
                );
                fcn.methods.add(initHelper);
                appendInstanceHelperCallBeforeReturn(fInit, fcn.name, initHelperName, bInit.desc);
            }
        }

        // If static fields were duplicated, run Fabric's <clinit> into duplicated static fields at end of Forge <clinit>
        if (!divergingStaticFields.isEmpty() && fabricClinit != null && forgeClinit != null) {
            String clinitHelperName = FAB_PREFIX + "clinit";
            MethodNode clinitHelper = buildFabricClinitHelper(
                    fabricClinit, clinitHelperName, bcn.name,
                    fabricFieldRemap, fabricMethodRemap, fabricTargetIsPrivateInstance
            );
            fcn.methods.add(clinitHelper);
            appendStaticVoidCallBeforeReturn(forgeClinit, fcn.name, clinitHelperName);
        }

        // Copy Fabric-only methods
        for (MethodNode bm : fabricOnlyMethods) {
            String key = methodKey(bm);
            String targetName = fabricMethodRemap.getOrDefault(key, bm.name);
            MethodNode copy = cloneAndRewriteMethod(
                    bm, targetName, bm.access, bcn.name, fabricFieldRemap,
                    fabricMethodRemap, fabricTargetIsPrivateInstance
            );
            fcn.methods.add(copy);
        }

        // Dual-dispatch shared differing or dual-state methods
        FieldNode entityField = findEntityField(fcn, entityClasses);
        for (MethodNode bm : sharedDualMethods) {
            String key = methodKey(bm);
            MethodNode fm = forgeMethods.get(key);
            String forgeHelper = FORGE_PREFIX + fm.name;
            String fabHelper = FAB_PREFIX + bm.name;

            MethodNode forgeCopy = cloneMethodBodyOnly(fm, forgeHelper, toPrivate(fm.access));
            MethodNode fabCopy = cloneAndRewriteMethod(
                    bm, fabHelper, toPrivate(bm.access), bcn.name, fabricFieldRemap,
                    fabricMethodRemap, fabricTargetIsPrivateInstance
            );
            fcn.methods.add(forgeCopy);
            fcn.methods.add(fabCopy);

            int entityParamSlot = findEntityParamSlot(fm, entityClasses);
            if (entityParamSlot >= 0) {
                String entityOwner = findEntityParamOwner(fm, entityClasses);
                replaceWithParamEntityDispatch(fm, fcn.name, entityParamSlot, entityOwner, fabHelper, forgeHelper);
            } else if ((fm.access & Opcodes.ACC_STATIC) == 0 && entityField != null) {
                String entityOwner = Type.getType(entityField.desc).getInternalName();
                replaceWithFieldEntityDispatch(fm, fcn.name, entityField.name, entityField.desc, entityOwner, fabHelper, forgeHelper);
            } else {
                replaceWithCallerOriginDispatch(fm, fcn.name, fabHelper, forgeHelper);
            }
        }
    }

    // ==================== Pass 3: Additive / Forge-Base Merge ====================

    private static boolean mergeAdditive(ClassNode fcn, ClassNode bcn) {
        boolean changed = false;
        changed |= widenSharedAccess(fcn, bcn);
        changed |= addMissingInterfaces(fcn, bcn);

        Map<String, FieldNode> forgeFields = indexFields(fcn);
        Map<String, String> fabricFieldRemap = new HashMap<>();
        Map<String, String> clinitStaticFieldRemap = new HashMap<>();
        for (FieldNode bf : bcn.fields) {
            if ((bf.access & Opcodes.ACC_PRIVATE) == 0) {
                if ((bf.access & Opcodes.ACC_SYNTHETIC) != 0) continue;
                if (!forgeFields.containsKey(bf.name)) {
                    FieldNode cloned = cloneField(bf);
                    if ((cloned.access & Opcodes.ACC_STATIC) != 0) {
                        cloned.access &= ~Opcodes.ACC_FINAL;
                        clinitStaticFieldRemap.put(bf.name, cloned.name);
                    }
                    fcn.fields.add(cloned);
                    forgeFields.put(cloned.name, cloned);
                    changed = true;
                }
            } else {
                FieldNode existing = forgeFields.get(bf.name);
                if (existing == null) {
                    FieldNode cloned = cloneField(bf);
                    if ((cloned.access & Opcodes.ACC_STATIC) != 0) {
                        cloned.access &= ~Opcodes.ACC_FINAL;
                        clinitStaticFieldRemap.put(bf.name, cloned.name);
                    }
                    fcn.fields.add(cloned);
                    forgeFields.put(cloned.name, cloned);
                    changed = true;
                } else if (!Objects.equals(existing.desc, bf.desc)) {
                    String renamed = FAB_PREFIX + bf.name;
                    FieldNode cloned = cloneField(bf);
                    cloned.name = renamed;
                    if ((cloned.access & Opcodes.ACC_STATIC) != 0) {
                        cloned.access &= ~Opcodes.ACC_FINAL;
                        clinitStaticFieldRemap.put(bf.name, renamed);
                    }
                    fcn.fields.add(cloned);
                    forgeFields.put(renamed, cloned);
                    fabricFieldRemap.put(bf.name, renamed);
                    changed = true;
                }
            }
        }

        Map<String, MethodNode> forgeMethods = indexMethods(fcn);
        Map<String, MethodNode> fabricMethods = indexMethods(bcn);
        List<MethodNode> toCopy = new ArrayList<>();
        for (MethodNode bm : bcn.methods) {
            if ("<init>".equals(bm.name) || "<clinit>".equals(bm.name)) continue;
            if ((bm.access & Opcodes.ACC_PRIVATE) != 0) continue;
            if ((bm.access & Opcodes.ACC_SYNTHETIC) != 0 && (bm.access & Opcodes.ACC_BRIDGE) == 0) continue;
            if (!forgeMethods.containsKey(methodKey(bm))) {
                toCopy.add(bm);
            }
        }

        MethodNode bClinit = findMethod(bcn, "<clinit>", "()V");
        boolean needFabricClinit = !clinitStaticFieldRemap.isEmpty() && bClinit != null;

        if (!toCopy.isEmpty() || needFabricClinit) {
            // Transitively collect private and non-bridge synthetic helpers in bcn referenced by copied methods or <clinit>
            Set<String> neededPrivateKeys = new LinkedHashSet<>();
            List<MethodNode> queue = new ArrayList<>(toCopy);
            if (needFabricClinit) {
                queue.add(bClinit);
            }
            while (!queue.isEmpty()) {
                MethodNode cur = queue.remove(0);
                if (cur.instructions == null) continue;
                for (AbstractInsnNode insn : cur.instructions) {
                    if (insn instanceof MethodInsnNode mi && mi.owner.equals(bcn.name)) {
                        String k = mi.name + mi.desc;
                        MethodNode target = fabricMethods.get(k);
                        if (isTransitiveHelperMethod(target) && neededPrivateKeys.add(k)) {
                            queue.add(target);
                        }
                    } else if (insn instanceof InvokeDynamicInsnNode indy && indy.bsmArgs != null) {
                        for (Object arg : indy.bsmArgs) {
                            if (arg instanceof Handle h && h.getOwner().equals(bcn.name)) {
                                String k = h.getName() + h.getDesc();
                                MethodNode target = fabricMethods.get(k);
                                if (isTransitiveHelperMethod(target) && neededPrivateKeys.add(k)) {
                                    queue.add(target);
                                }
                            }
                        }
                    }
                }
            }

            Map<String, String> privateRemap = new HashMap<>();
            Map<String, Boolean> privateIsInst = new HashMap<>();
            for (String k : neededPrivateKeys) {
                MethodNode pm = fabricMethods.get(k);
                privateRemap.put(k, FAB_PREFIX + pm.name);
                privateIsInst.put(k, (pm.access & Opcodes.ACC_STATIC) == 0);
            }
            for (MethodNode bm : toCopy) {
                fcn.methods.add(cloneAndRewriteMethod(
                    bm, bm.name, bm.access, bcn.name, fabricFieldRemap, privateRemap, privateIsInst
                ));
            }
            for (String k : neededPrivateKeys) {
                MethodNode pm = fabricMethods.get(k);
                fcn.methods.add(cloneAndRewriteMethod(
                    pm, privateRemap.get(k), pm.access, bcn.name, fabricFieldRemap, privateRemap, privateIsInst
                ));
            }
            if (needFabricClinit) {
                Map<String, String> clinitRemap = new HashMap<>(fabricFieldRemap);
                clinitRemap.putAll(clinitStaticFieldRemap);
                String clinitHelper = FAB_PREFIX + "clinit";
                MethodNode helperMn = buildFabricClinitHelper(
                    bClinit, clinitHelper, bcn.name, clinitRemap, privateRemap, privateIsInst
                );
                fcn.methods.add(helperMn);
                MethodNode fClinit = findMethod(fcn, "<clinit>", "()V");
                if (fClinit != null) {
                    appendStaticVoidCallBeforeReturn(fClinit, fcn.name, clinitHelper);
                } else {
                    MethodNode synthClinit = new MethodNode(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
                    synthClinit.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, fcn.name, clinitHelper, "()V", false));
                    synthClinit.instructions.add(new InsnNode(Opcodes.RETURN));
                    fcn.methods.add(synthClinit);
                }
            }
            changed = true;
        }
        return changed;
    }

    private static boolean isTransitiveHelperMethod(MethodNode target) {
        if (target == null || "<init>".equals(target.name) || "<clinit>".equals(target.name)) {
            return false;
        }
        if ((target.access & Opcodes.ACC_PRIVATE) != 0) {
            return true;
        }
        return (target.access & Opcodes.ACC_SYNTHETIC) != 0 && (target.access & Opcodes.ACC_BRIDGE) == 0;
    }

    // ==================== Bytecode Helpers ====================

    private static boolean widenSharedAccess(ClassNode fcn, ClassNode bcn) {
        boolean changed = false;
        int widenedClass = widenVisibility(fcn.access, bcn.access);
        if (widenedClass != fcn.access) {
            fcn.access = widenedClass;
            changed = true;
        }
        Map<String, FieldNode> ff = indexFields(fcn);
        for (FieldNode bf : bcn.fields) {
            FieldNode f = ff.get(bf.name);
            if (f != null && Objects.equals(f.desc, bf.desc)) {
                int w = widenVisibility(f.access, bf.access);
                if (w != f.access) {
                    f.access = w;
                    changed = true;
                }
            }
        }
        Map<String, MethodNode> fm = indexMethods(fcn);
        for (MethodNode bm : bcn.methods) {
            MethodNode f = fm.get(methodKey(bm));
            if (f != null) {
                int w = widenVisibility(f.access, bm.access);
                if (w != f.access) {
                    f.access = w;
                    changed = true;
                }
            }
        }
        return changed;
    }

    private static int widenVisibility(int forgeAccess, int fabricAccess) {
        int fv = visRank(forgeAccess);
        int bv = visRank(fabricAccess);
        if (bv <= fv) return forgeAccess;
        int base = forgeAccess & ~(Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED | Opcodes.ACC_PRIVATE);
        return switch (bv) {
            case 3 -> base | Opcodes.ACC_PUBLIC;
            case 2 -> base | Opcodes.ACC_PROTECTED;
            case 1 -> base;
            default -> forgeAccess;
        };
    }

    private static int visRank(int access) {
        if ((access & Opcodes.ACC_PUBLIC) != 0) return 3;
        if ((access & Opcodes.ACC_PROTECTED) != 0) return 2;
        if ((access & Opcodes.ACC_PRIVATE) != 0) return 0;
        return 1; // package-private
    }

    private static boolean addMissingInterfaces(ClassNode fcn, ClassNode bcn) {
        boolean changed = false;
        if (bcn.interfaces != null) {
            for (String iface : bcn.interfaces) {
                if (!fcn.interfaces.contains(iface)) {
                    fcn.interfaces.add(iface);
                    changed = true;
                }
            }
        }
        return changed;
    }

    private static Set<String> findDivergingStaticFields(
            String owner,
            MethodNode forgeClinit,
            MethodNode fabricClinit,
            Map<String, FieldNode> forgeFields
    ) {
        Set<String> result = new LinkedHashSet<>();
        if (forgeClinit == null || fabricClinit == null) {
            return result;
        }
        // Scan PUTSTATIC instructions in fabricClinit; if the preceding slice since the previous
        // PUTSTATIC references a non-base external class not used in forgeClinit, mark that field.
        Set<String> forgeExternalOwners = collectExternalOwners(forgeClinit, owner);
        Set<String> sliceOwners = new HashSet<>();
        for (AbstractInsnNode insn : fabricClinit.instructions) {
            if (insn instanceof MethodInsnNode mi && !mi.owner.equals(owner)) {
                sliceOwners.add(mi.owner);
            } else if (insn instanceof FieldInsnNode fi && !fi.owner.equals(owner)) {
                sliceOwners.add(fi.owner);
            } else if (insn instanceof FieldInsnNode fi
                    && fi.getOpcode() == Opcodes.PUTSTATIC
                    && fi.owner.equals(owner)) {
                FieldNode fn = forgeFields.get(fi.name);
                if (fn != null && !Type.getObjectType(owner).getDescriptor().equals(fn.desc)) {
                    for (String ext : sliceOwners) {
                        if (isNonBaseExternalOwner(ext) && !forgeExternalOwners.contains(ext)) {
                            result.add(fi.name);
                            break;
                        }
                    }
                }
                sliceOwners.clear();
            }
        }
        return result;
    }

    private static Set<String> collectExternalOwners(MethodNode mn, String selfOwner) {
        Set<String> owners = new HashSet<>();
        if (mn == null || mn.instructions == null) return owners;
        for (AbstractInsnNode insn : mn.instructions) {
            if (insn instanceof MethodInsnNode mi && !mi.owner.equals(selfOwner)) {
                owners.add(mi.owner);
            } else if (insn instanceof FieldInsnNode fi && !fi.owner.equals(selfOwner)) {
                owners.add(fi.owner);
            }
        }
        return owners;
    }

    private static boolean accessesAnyField(MethodNode mn, String owner, Set<String> fields) {
        if (fields.isEmpty() || mn.instructions == null) return false;
        for (AbstractInsnNode insn : mn.instructions) {
            if (insn instanceof FieldInsnNode fi && fi.owner.equals(owner) && fields.contains(fi.name)) {
                return true;
            }
        }
        return false;
    }

    private static FieldNode findEntityField(ClassNode cn, Set<String> entityClasses) {
        for (FieldNode fn : cn.fields) {
            if ((fn.access & Opcodes.ACC_STATIC) != 0) continue;
            Type t = Type.getType(fn.desc);
            if (t.getSort() == Type.OBJECT && entityClasses.contains(t.getInternalName())) {
                return fn;
            }
        }
        return null;
    }

    private static int findEntityParamSlot(MethodNode mn, Set<String> entityClasses) {
        int slot = (mn.access & Opcodes.ACC_STATIC) != 0 ? 0 : 1;
        for (Type arg : Type.getArgumentTypes(mn.desc)) {
            if (arg.getSort() == Type.OBJECT && entityClasses.contains(arg.getInternalName())) {
                return slot;
            }
            slot += arg.getSize();
        }
        return -1;
    }

    private static String findEntityParamOwner(MethodNode mn, Set<String> entityClasses) {
        for (Type arg : Type.getArgumentTypes(mn.desc)) {
            if (arg.getSort() == Type.OBJECT && entityClasses.contains(arg.getInternalName())) {
                return arg.getInternalName();
            }
        }
        return null;
    }

    private static void injectSetFabricFacetAfterSuperInit(MethodNode ctor, String owner, String superName) {
        for (AbstractInsnNode insn : ctor.instructions) {
            if (insn instanceof MethodInsnNode mi
                    && mi.getOpcode() == Opcodes.INVOKESPECIAL
                    && "<init>".equals(mi.name)
                    && mi.owner.equals(superName)) {
                InsnList patch = new InsnList();
                patch.add(new VarInsnNode(Opcodes.ALOAD, 0));
                patch.add(new InsnNode(Opcodes.ICONST_1));
                patch.add(new FieldInsnNode(Opcodes.PUTFIELD, owner, FABRIC_FACET_FIELD, "Z"));
                ctor.instructions.insert(mi, patch);
                return;
            }
        }
    }

    private static MethodNode buildFabricInitHelper(
            MethodNode bInit,
            String helperName,
            String owner,
            String superName,
            Map<String, String> fabricFieldRemap,
            Map<String, String> fabricMethodRemap,
            Map<String, Boolean> fabricTargetIsPrivateInstance
    ) {
        MethodNode copy = cloneAndRewriteMethod(
                bInit, helperName, Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC,
                owner, fabricFieldRemap, fabricMethodRemap, fabricTargetIsPrivateInstance
        );
        // Strip leading super.<init>(...) call (ALOAD 0 ... INVOKESPECIAL super.<init>)
        AbstractInsnNode superCall = null;
        for (AbstractInsnNode insn : copy.instructions) {
            if (insn instanceof MethodInsnNode mi
                    && mi.getOpcode() == Opcodes.INVOKESPECIAL
                    && "<init>".equals(mi.name)
                    && mi.owner.equals(superName)) {
                superCall = mi;
                break;
            }
        }
        if (superCall != null) {
            AbstractInsnNode cur = copy.instructions.getFirst();
            while (cur != null) {
                AbstractInsnNode next = cur.getNext();
                if (!(cur instanceof LabelNode) && !(cur instanceof LineNumberNode)) {
                    copy.instructions.remove(cur);
                }
                if (cur == superCall) break;
                cur = next;
            }
        }
        return copy;
    }

    private static MethodNode buildFabricClinitHelper(
            MethodNode fabricClinit,
            String helperName,
            String owner,
            Map<String, String> fabricFieldRemap,
            Map<String, String> fabricMethodRemap,
            Map<String, Boolean> fabricTargetIsPrivateInstance
    ) {
        MethodNode copy = cloneAndRewriteMethod(
                fabricClinit, helperName, Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC,
                owner, fabricFieldRemap, fabricMethodRemap, fabricTargetIsPrivateInstance
        );
        // Replace any PUTSTATIC to non-remapped static fields of owner with POP/POP2 so Forge's
        // singleton / logger static fields are not overwritten.
        Set<String> remappedValues = new HashSet<>(fabricFieldRemap.values());
        List<FieldInsnNode> toPop = new ArrayList<>();
        for (AbstractInsnNode insn : copy.instructions) {
            if (insn instanceof FieldInsnNode fi
                    && fi.getOpcode() == Opcodes.PUTSTATIC
                    && fi.owner.equals(owner)
                    && !remappedValues.contains(fi.name)) {
                toPop.add(fi);
            }
        }
        for (FieldInsnNode fi : toPop) {
            int popOp = Type.getType(fi.desc).getSize() == 2 ? Opcodes.POP2 : Opcodes.POP;
            copy.instructions.set(fi, new InsnNode(popOp));
        }
        return copy;
    }

    private static void appendInstanceHelperCallBeforeReturn(MethodNode fInit, String owner, String helperName, String desc) {
        List<AbstractInsnNode> returns = new ArrayList<>();
        for (AbstractInsnNode insn : fInit.instructions) {
            if (insn.getOpcode() == Opcodes.RETURN) {
                returns.add(insn);
            }
        }
        Type[] args = Type.getArgumentTypes(desc);
        for (AbstractInsnNode ret : returns) {
            InsnList call = new InsnList();
            call.add(new VarInsnNode(Opcodes.ALOAD, 0));
            int slot = 1;
            for (Type arg : args) {
                call.add(new VarInsnNode(arg.getOpcode(Opcodes.ILOAD), slot));
                slot += arg.getSize();
            }
            call.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, owner, helperName, desc, false));
            fInit.instructions.insertBefore(ret, call);
        }
    }

    private static void appendStaticVoidCallBeforeReturn(MethodNode fClinit, String owner, String helperName) {
        List<AbstractInsnNode> returns = new ArrayList<>();
        for (AbstractInsnNode insn : fClinit.instructions) {
            if (insn.getOpcode() == Opcodes.RETURN) {
                returns.add(insn);
            }
        }
        for (AbstractInsnNode ret : returns) {
            fClinit.instructions.insertBefore(ret, new MethodInsnNode(Opcodes.INVOKESTATIC, owner, helperName, "()V", false));
        }
    }

    private static void replaceWithThisFacetDispatch(
            MethodNode target, String owner, String fabHelper, String forgeHelper
    ) {
        InsnList insns = new InsnList();
        LabelNode forgeLabel = new LabelNode(new Label());
        insns.add(new VarInsnNode(Opcodes.ALOAD, 0));
        insns.add(new FieldInsnNode(Opcodes.GETFIELD, owner, FABRIC_FACET_FIELD, "Z"));
        insns.add(new JumpInsnNode(Opcodes.IFEQ, forgeLabel));
        emitDelegateCallAndReturn(insns, target, owner, fabHelper);
        insns.add(forgeLabel);
        emitDelegateCallAndReturn(insns, target, owner, forgeHelper);
        resetMethodBody(target, insns);
    }

    private static void replaceWithParamEntityDispatch(
            MethodNode target, String owner, int entityParamSlot, String entityOwner,
            String fabHelper, String forgeHelper
    ) {
        InsnList insns = new InsnList();
        LabelNode forgeLabel = new LabelNode(new Label());
        insns.add(new VarInsnNode(Opcodes.ALOAD, entityParamSlot));
        insns.add(new JumpInsnNode(Opcodes.IFNULL, forgeLabel));
        insns.add(new VarInsnNode(Opcodes.ALOAD, entityParamSlot));
        insns.add(new FieldInsnNode(Opcodes.GETFIELD, entityOwner, FABRIC_FACET_FIELD, "Z"));
        insns.add(new JumpInsnNode(Opcodes.IFEQ, forgeLabel));
        emitDelegateCallAndReturn(insns, target, owner, fabHelper);
        insns.add(forgeLabel);
        emitDelegateCallAndReturn(insns, target, owner, forgeHelper);
        resetMethodBody(target, insns);
    }

    private static void replaceWithFieldEntityDispatch(
            MethodNode target, String owner, String fieldName, String fieldDesc, String entityOwner,
            String fabHelper, String forgeHelper
    ) {
        InsnList insns = new InsnList();
        LabelNode forgeLabel = new LabelNode(new Label());
        insns.add(new VarInsnNode(Opcodes.ALOAD, 0));
        insns.add(new FieldInsnNode(Opcodes.GETFIELD, owner, fieldName, fieldDesc));
        insns.add(new JumpInsnNode(Opcodes.IFNULL, forgeLabel));
        insns.add(new VarInsnNode(Opcodes.ALOAD, 0));
        insns.add(new FieldInsnNode(Opcodes.GETFIELD, owner, fieldName, fieldDesc));
        insns.add(new FieldInsnNode(Opcodes.GETFIELD, entityOwner, FABRIC_FACET_FIELD, "Z"));
        insns.add(new JumpInsnNode(Opcodes.IFEQ, forgeLabel));
        emitDelegateCallAndReturn(insns, target, owner, fabHelper);
        insns.add(forgeLabel);
        emitDelegateCallAndReturn(insns, target, owner, forgeHelper);
        resetMethodBody(target, insns);
    }

    private static void replaceWithCallerOriginDispatch(
            MethodNode target, String owner, String fabHelper, String forgeHelper
    ) {
        InsnList insns = new InsnList();
        LabelNode forgeLabel = new LabelNode(new Label());
        insns.add(new LdcInsnNode(Type.getObjectType(owner)));
        insns.add(new MethodInsnNode(
                Opcodes.INVOKESTATIC, DISPATCH_INTERNAL, "isFabricCaller", "(Ljava/lang/Class;)Z", false
        ));
        insns.add(new JumpInsnNode(Opcodes.IFEQ, forgeLabel));
        emitDelegateCallAndReturn(insns, target, owner, fabHelper);
        insns.add(forgeLabel);
        emitDelegateCallAndReturn(insns, target, owner, forgeHelper);
        resetMethodBody(target, insns);
    }

    private static void emitDelegateCallAndReturn(InsnList insns, MethodNode target, String owner, String helperName) {
        boolean isStatic = (target.access & Opcodes.ACC_STATIC) != 0;
        int slot = 0;
        if (!isStatic) {
            insns.add(new VarInsnNode(Opcodes.ALOAD, 0));
            slot = 1;
        }
        for (Type arg : Type.getArgumentTypes(target.desc)) {
            insns.add(new VarInsnNode(arg.getOpcode(Opcodes.ILOAD), slot));
            slot += arg.getSize();
        }
        int invokeOp = isStatic ? Opcodes.INVOKESTATIC : Opcodes.INVOKESPECIAL;
        insns.add(new MethodInsnNode(invokeOp, owner, helperName, target.desc, false));
        Type ret = Type.getReturnType(target.desc);
        insns.add(new InsnNode(ret.getOpcode(Opcodes.IRETURN)));
    }

    private static void resetMethodBody(MethodNode target, InsnList newInsns) {
        target.instructions = newInsns;
        target.tryCatchBlocks = new ArrayList<>();
        target.localVariables = null;
        target.maxStack = 0;
        target.maxLocals = 0;
    }

    private static FieldNode cloneField(FieldNode src) {
        FieldNode dst = new FieldNode(src.access, src.name, src.desc, src.signature, src.value);
        if (src.visibleAnnotations != null) dst.visibleAnnotations = new ArrayList<>(src.visibleAnnotations);
        if (src.invisibleAnnotations != null) dst.invisibleAnnotations = new ArrayList<>(src.invisibleAnnotations);
        return dst;
    }

    private static MethodNode cloneMethodBodyOnly(MethodNode src, String newName, int newAccess) {
        MethodNode dst = new MethodNode(
                newAccess, newName, src.desc, src.signature,
                src.exceptions != null ? src.exceptions.toArray(new String[0]) : null
        );
        src.accept(dst);
        dst.name = newName;
        dst.access = newAccess;
        return dst;
    }

    private static MethodNode cloneAndRewriteMethod(
            MethodNode src,
            String newName,
            int newAccess,
            String owner,
            Map<String, String> fieldRemap,
            Map<String, String> methodRemap,
            Map<String, Boolean> targetIsPrivateInstance
    ) {
        MethodNode dst = cloneMethodBodyOnly(src, newName, newAccess);
        if (dst.instructions == null) return dst;
        for (AbstractInsnNode insn : dst.instructions) {
            if (insn instanceof FieldInsnNode fi && fi.owner.equals(owner)) {
                String mapped = fieldRemap.get(fi.name);
                if (mapped != null) {
                    fi.name = mapped;
                }
            } else if (insn instanceof MethodInsnNode mi && mi.owner.equals(owner)) {
                String key = mi.name + mi.desc;
                String mapped = methodRemap.get(key);
                if (mapped != null) {
                    mi.name = mapped;
                    if (Boolean.TRUE.equals(targetIsPrivateInstance.get(key))
                            && mi.getOpcode() == Opcodes.INVOKEVIRTUAL) {
                        mi.setOpcode(Opcodes.INVOKESPECIAL);
                    }
                }
            } else if (insn instanceof InvokeDynamicInsnNode indy && indy.bsmArgs != null) {
                for (int i = 0; i < indy.bsmArgs.length; i++) {
                    if (indy.bsmArgs[i] instanceof Handle h && h.getOwner().equals(owner)) {
                        String key = h.getName() + h.getDesc();
                        String mapped = methodRemap.get(key);
                        if (mapped != null) {
                            int tag = h.getTag();
                            if (Boolean.TRUE.equals(targetIsPrivateInstance.get(key)) && tag == Opcodes.H_INVOKEVIRTUAL) {
                                tag = Opcodes.H_INVOKESPECIAL;
                            }
                            indy.bsmArgs[i] = new Handle(tag, h.getOwner(), mapped, h.getDesc(), h.isInterface());
                        }
                    }
                }
            }
        }
        return dst;
    }

    private static int toPrivate(int access) {
        return (access & ~(Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED | Opcodes.ACC_FINAL))
                | Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC;
    }

    private static String methodKey(MethodNode m) {
        return m.name + m.desc;
    }

    private static Map<String, FieldNode> indexFields(ClassNode cn) {
        Map<String, FieldNode> map = new LinkedHashMap<>();
        for (FieldNode f : cn.fields) {
            map.put(f.name, f);
        }
        return map;
    }

    private static Map<String, MethodNode> indexMethods(ClassNode cn) {
        Map<String, MethodNode> map = new LinkedHashMap<>();
        for (MethodNode m : cn.methods) {
            map.put(methodKey(m), m);
        }
        return map;
    }

    private static MethodNode findMethod(ClassNode cn, String name, String desc) {
        for (MethodNode m : cn.methods) {
            if (name.equals(m.name) && desc.equals(m.desc)) return m;
        }
        return null;
    }

    private static boolean methodsBytecodeEqual(MethodNode a, MethodNode b) {
        return normalizeMethod(a).equals(normalizeMethod(b));
    }

    private static String normalizeMethod(MethodNode mn) {
        if (mn.instructions == null) return "";
        Map<LabelNode, Integer> labels = new HashMap<>();
        int nextLabel = 0;
        for (AbstractInsnNode insn : mn.instructions) {
            if (insn instanceof LabelNode ln) {
                labels.put(ln, nextLabel++);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (AbstractInsnNode insn : mn.instructions) {
            if (insn instanceof LineNumberNode || insn instanceof FrameNode || insn instanceof LabelNode) {
                continue;
            }
            sb.append(insn.getOpcode()).append(':');
            if (insn instanceof FieldInsnNode fi) {
                sb.append(fi.owner).append('.').append(fi.name).append(':').append(fi.desc);
            } else if (insn instanceof MethodInsnNode mi) {
                sb.append(mi.owner).append('.').append(mi.name).append(mi.desc);
            } else if (insn instanceof TypeInsnNode ti) {
                sb.append(ti.desc);
            } else if (insn instanceof IntInsnNode ii) {
                sb.append(ii.operand);
            } else if (insn instanceof VarInsnNode vi) {
                sb.append(vi.var);
            } else if (insn instanceof IincInsnNode ii) {
                sb.append(ii.var).append(',').append(ii.incr);
            } else if (insn instanceof LdcInsnNode li) {
                sb.append(li.cst);
            } else if (insn instanceof JumpInsnNode ji) {
                sb.append('L').append(labels.getOrDefault(ji.label, -1));
            } else if (insn instanceof InvokeDynamicInsnNode indy) {
                sb.append(indy.name).append(indy.desc).append('#').append(indy.bsm);
                if (indy.bsmArgs != null) {
                    for (Object arg : indy.bsmArgs) {
                        sb.append('|').append(arg);
                    }
                }
            } else if (insn instanceof TableSwitchInsnNode ts) {
                sb.append(ts.min).append("..").append(ts.max).append('L').append(labels.getOrDefault(ts.dflt, -1));
                for (LabelNode l : ts.labels) sb.append(",L").append(labels.getOrDefault(l, -1));
            } else if (insn instanceof LookupSwitchInsnNode ls) {
                sb.append('L').append(labels.getOrDefault(ls.dflt, -1));
                for (int i = 0; i < ls.keys.size(); i++) {
                    sb.append(',').append(ls.keys.get(i)).append("->L").append(labels.getOrDefault(ls.labels.get(i), -1));
                }
            } else if (insn instanceof MultiANewArrayInsnNode ma) {
                sb.append(ma.desc).append('x').append(ma.dims);
            }
            sb.append(';');
        }
        if (mn.tryCatchBlocks != null) {
            for (TryCatchBlockNode tcb : mn.tryCatchBlocks) {
                sb.append("TCB:").append(tcb.type).append(';');
            }
        }
        return sb.toString();
    }
}
