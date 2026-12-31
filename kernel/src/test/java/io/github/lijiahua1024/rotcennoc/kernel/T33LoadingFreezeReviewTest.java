package io.github.lijiahua1024.rotcennoc.kernel;

import io.github.lijiahua1024.rotcennoc.kernel.adapt.AdaptModels;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.MixinAutoAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.VanillaFallbackManager;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisCollisionDispatch;
import io.github.lijiahua1024.rotcennoc.kernel.mod.ForgeModDiscoverer;
import io.github.lijiahua1024.rotcennoc.kernel.patch.SafeClassWriter;
import io.github.lijiahua1024.rotcennoc.kernel.remap.ForgeModRemapper;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;
import net.fabricmc.loader.impl.FabricLoaderImpl;
import net.fabricmc.loader.impl.game.GameProvider;
import net.fabricmc.loader.impl.launch.FabricLauncher;
import net.minecraftforge.forgespi.locating.IModFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfig;
import org.spongepowered.asm.mixin.transformer.ClassInfo;
import sun.misc.Unsafe;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.security.cert.Certificate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class T33LoadingFreezeReviewTest {

    private static Unsafe getUnsafe() throws Exception {
        Field f = Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        return (Unsafe) f.get(null);
    }

    private static void ensureFabricLauncherPropertiesForUnitTest() throws Exception {
        Class<?> flb = Class.forName("net.fabricmc.loader.impl.launch.FabricLauncherBase");
        Method getProps = flb.getDeclaredMethod("getProperties");
        if (getProps.invoke(null) == null) {
            Method setProps = flb.getDeclaredMethod("setProperties", Map.class);
            setProps.setAccessible(true);
            setProps.invoke(null, new HashMap<String, Object>());
        }
        Method getLauncher = flb.getDeclaredMethod("getLauncher");
        if (getLauncher.invoke(null) == null) {
            Class<?> flItf = Class.forName("net.fabricmc.loader.impl.launch.FabricLauncher");
            ClassLoader cl = T33LoadingFreezeReviewTest.class.getClassLoader();
            Object proxyLauncher = Proxy.newProxyInstance(cl, new Class<?>[]{flItf}, (proxy, method, args) -> {
                String mname = method.getName();
                if ("getEnvironmentType".equals(mname)) {
                    return EnvType.CLIENT;
                }
                if ("getTargetClassLoader".equals(mname)) {
                    return cl;
                }
                if ("getClassByteArray".equals(mname) && args != null && args.length >= 1 && args[0] instanceof String cname) {
                    String res = cname.replace('.', '/') + ".class";
                    try (InputStream is = cl.getResourceAsStream(res)) {
                        return is != null ? is.readAllBytes() : null;
                    }
                }
                if ("getClassPath".equals(mname)) {
                    return List.of();
                }
                if (method.getReturnType() == boolean.class) {
                    return false;
                }
                if (method.getReturnType() == int.class) {
                    return 0;
                }
                return null;
            });
            Method setLauncher = flb.getDeclaredMethod("setLauncher", flItf);
            setLauncher.setAccessible(true);
            setLauncher.invoke(null, proxyLauncher);
        }
        org.spongepowered.asm.launch.MixinBootstrap.init();
    }

    private static SrgToIntermediaryMapper createSyntheticMapper(Path tempDir) throws IOException {
        Path mojMap = tempDir.resolve("mojang.txt");
        Files.writeString(mojMap, """
                net.minecraft.world.entity.Entity -> aaa:
                net.minecraft.world.entity.LivingEntity -> aab:
                """, StandardCharsets.UTF_8);

        Path mcpZip = tempDir.resolve("mcp.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(mcpZip))) {
            zos.putNextEntry(new ZipEntry("config/joined.tsrg"));
            zos.write("""
                    tsrg2 left right id
                    aaa aaa
                    \ti ()Z m_20145_ 0
                    aab aab
                    \ta F f_20898_ 0
                    """.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        Path interJar = tempDir.resolve("intermediary.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(interJar))) {
            zos.putNextEntry(new ZipEntry("mappings/mappings.tiny"));
            zos.write("""
                    tiny\t2\t0\tofficial\tintermediary
                    c\taaa\tnet/minecraft/class_1297
                    \tm\t()Z\ti\tmethod_5767
                    c\taab\tnet/minecraft/class_1309
                    \tf\tF\ta\tfield_6253
                    """.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        SrgToIntermediaryMapper mapper = new SrgToIntermediaryMapper();
        mapper.load(mojMap, mcpZip, interJar);
        return mapper;
    }

    private static byte[] buildSimpleClass(
            String internalName,
            String superName,
            String[] interfaces,
            boolean isInterface
    ) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        int access = Opcodes.ACC_PUBLIC | (isInterface ? (Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT) : Opcodes.ACC_SUPER);
        cw.visit(Opcodes.V17, access, internalName, null, superName, interfaces);
        if (!isInterface) {
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
            mv.visitCode();
            mv.visitVarInsn(Opcodes.ALOAD, 0);
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, superName, "<init>", "()V", false);
            mv.visitInsn(Opcodes.RETURN);
            mv.visitMaxs(1, 1);
            mv.visitEnd();
        }
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildComputeClass(String internalName, String superName, int delta) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internalName, null, superName, null);

        MethodVisitor init = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, superName, "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(1, 1);
        init.visitEnd();

        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "compute", "(I)I", null, null);
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ILOAD, 1);
        if (delta != 0) {
            mv.visitIntInsn(Opcodes.BIPUSH, delta);
            mv.visitInsn(Opcodes.IADD);
        }
        mv.visitInsn(Opcodes.IRETURN);
        mv.visitMaxs(2, 2);
        mv.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    /**
     * Defect T33-LOADING-1:
     * ArtynisBootstrapLanguageAdapter fronts artynis_rotcennoc.mixins.json in Mixin's config sets,
     * but fails to front artynis_rotcennoc's "preLaunch" entrypoint in FabricLoaderImpl.INSTANCE.entrypointStorage.
     * Because artynis_rotcennoc depends on fabric-api, earlier Fabric mods' PreLaunchEntrypoint#onPreLaunch()
     * execute BEFORE ArtynisPreLaunch#onPreLaunch() registers external Forge/compat Mixins, loading target
     * classes onto KnotClassLoader too early. In addition, MixinAutoAdapter#isInternalOrForgeConfig fails to
     * recognize "artynis-compat:*" decorations when late Mixin auto-adaptation runs.
     */
    @Test
    @SuppressWarnings("unchecked")
    void test_t33_loading_d1_preLaunchEntrypointFrontingAndCompatConfigGuard() throws Exception {
        ensureFabricLauncherPropertiesForUnitTest();
        new ArtynisBootstrapLanguageAdapter();

        Field storageField = FabricLoaderImpl.class.getDeclaredField("entrypointStorage");
        storageField.setAccessible(true);
        Object storage = storageField.get(FabricLoaderImpl.INSTANCE);
        assertNotNull(storage);

        Field entryMapField = storage.getClass().getDeclaredField("entryMap");
        entryMapField.setAccessible(true);
        Map<String, List<Object>> entryMap = (Map<String, List<Object>>) entryMapField.get(storage);
        assertNotNull(entryMap);

        Method hasEntrypoints = storage.getClass().getMethod("hasEntrypoints", String.class);
        Method getOrCreateEntries = storage.getClass().getDeclaredMethod("getOrCreateEntries", String.class);
        getOrCreateEntries.setAccessible(true);
        Method getEntrypoints = storage.getClass().getMethod("getEntrypoints", String.class, Class.class);

        Class<?> entryItf = Class.forName("net.fabricmc.loader.impl.entrypoint.EntrypointStorage$Entry");
        List<Object> savedPreLaunch = entryMap.remove("preLaunch");
        try {
            assertFalse((Boolean) hasEntrypoints.invoke(storage, "preLaunch"),
                    "Removing empty preLaunch key must keep hasEntrypoints('preLaunch') false before registration");

            List<String> order = new ArrayList<>();
            Object earlyAlpha = createPreLaunchStorageEntry(entryItf, "com.t33loading.d1.AlphaPreLaunch", () -> order.add("alpha"));
            Object earlyBeta = createPreLaunchStorageEntry(entryItf, "com.t33loading.d1.BetaPreLaunch", () -> order.add("beta"));
            Object artynisEntry = createPreLaunchStorageEntry(
                    entryItf,
                    ArtynisPreLaunch.class.getName(),
                    () -> order.add("artynis")
            );

            List<Object> preLaunchEntries = (List<Object>) getOrCreateEntries.invoke(storage, "preLaunch");
            preLaunchEntries.add(earlyAlpha);
            preLaunchEntries.add(earlyBeta);
            preLaunchEntries.add(artynisEntry);

            assertTrue((Boolean) hasEntrypoints.invoke(storage, "preLaunch"));
            List<PreLaunchEntrypoint> resolved = (List<PreLaunchEntrypoint>) getEntrypoints.invoke(
                    storage, "preLaunch", PreLaunchEntrypoint.class
            );
            for (PreLaunchEntrypoint ep : resolved) {
                ep.onPreLaunch();
            }
            assertEquals(List.of("artynis", "alpha", "beta"), order,
                    "ArtynisPreLaunch must execute before other Fabric PreLaunchEntrypoints while preserving their relative order");
        } finally {
            entryMap.remove("preLaunch");
            if (savedPreLaunch != null) {
                entryMap.put("preLaunch", savedPreLaunch);
            }
        }

        Method isInternalMethod = MixinAutoAdapter.class.getDeclaredMethod(
                "isInternalOrForgeConfig", String.class, IMixinConfig.class
        );
        isInternalMethod.setAccessible(true);
        IMixinConfig compatCfg = (IMixinConfig) Proxy.newProxyInstance(
                IMixinConfig.class.getClassLoader(),
                new Class<?>[]{IMixinConfig.class},
                (proxy, method, args) -> {
                    if ("getName".equals(method.getName())) {
                        return "t33_loading_sample_compat.mixins.json";
                    }
                    if ("getDecoration".equals(method.getName()) && args != null && args.length == 1) {
                        if ("fabric-modId".equals(args[0]) || "modId".equals(args[0])) {
                            return "artynis-compat:t33_loading_pack";
                        }
                        return null;
                    }
                    if ("hasDecoration".equals(method.getName()) && args != null && args.length == 1) {
                        return "fabric-modId".equals(args[0]) || "modId".equals(args[0]);
                    }
                    if (method.getReturnType() == boolean.class) return false;
                    if (method.getReturnType() == int.class) return 0;
                    return null;
                }
        );
        assertTrue((Boolean) isInternalMethod.invoke(null, "t33_loading_sample_compat.mixins.json", compatCfg),
                "Compat Mixin configs decorated with artynis-compat:<id> must be treated as internal by MixinAutoAdapter");
    }

    private static Object createPreLaunchStorageEntry(
            Class<?> entryItf,
            String definitionClass,
            PreLaunchEntrypoint instance
    ) {
        return Proxy.newProxyInstance(
                entryItf.getClassLoader(),
                new Class<?>[]{entryItf},
                (proxy, method, args) -> {
                    String m = method.getName();
                    if ("getDefinition".equals(m)) return definitionClass;
                    if ("isOptional".equals(m)) return false;
                    if ("getModContainer".equals(m)) return null;
                    if ("getOrCreate".equals(m)) return instance;
                    if ("equals".equals(m)) return proxy == args[0];
                    if ("hashCode".equals(m)) return System.identityHashCode(proxy);
                    if ("toString".equals(m)) return "Entry[" + definitionClass + "]";
                    return null;
                }
        );
    }

    /**
     * Defect T33-LOADING-2:
     * VanillaFallbackManager#evictClassInfo removes only the single target key from ClassInfo.cache,
     * leaving cached subclasses pointing to the dead pre-fallback ClassInfo via memoized ClassInfo.superClass,
     * failing to repopulate from in-memory patchedClassesByDot when MixinService lacks the dynamic bytes,
     * and dropping already-prepared MixinInfo registrations stored in ClassInfo.mixins.
     */
    @Test
    @SuppressWarnings("unchecked")
    void test_t33_loading_d2_reactiveFallbackEvictsSubclassHierarchyAndPreservesPreparedMixins() throws Exception {
        ensureFabricLauncherPropertiesForUnitTest();

        Field cacheField = ClassInfo.class.getDeclaredField("cache");
        cacheField.setAccessible(true);
        Map<String, ClassInfo> cache = (Map<String, ClassInfo>) cacheField.get(null);
        assertNotNull(cache);

        Field mixinsField = ClassInfo.class.getDeclaredField("mixins");
        mixinsField.setAccessible(true);

        Constructor<ClassInfo> ciCtor = ClassInfo.class.getDeclaredConstructor(ClassNode.class);
        ciCtor.setAccessible(true);

        String forgeSuper = "com/t33loading/d2/ForgeCapabilitySuper";
        String targetBase = "com/t33loading/d2/PatchedEntityBase";
        String targetBaseDot = targetBase.replace('/', '.');
        String unpatchedChild = "com/t33loading/d2/UnpatchedChildEntity";

        byte[] forgeSuperBytes = buildSimpleClass(forgeSuper, "java/lang/Object", null, false);
        byte[] vanillaBaseBytes = buildComputeClass(targetBase, "java/lang/Object", 0);
        byte[] forgeBaseBytes = buildComputeClass(targetBase, forgeSuper, 10);
        byte[] childBytes = buildSimpleClass(unpatchedChild, targetBase, null, false);

        ClassNode superCn = new ClassNode();
        new ClassReader(forgeSuperBytes).accept(superCn, 0);
        ClassNode forgeBaseCn = new ClassNode();
        new ClassReader(forgeBaseBytes).accept(forgeBaseCn, 0);
        ClassNode childCn = new ClassNode();
        new ClassReader(childBytes).accept(childCn, 0);

        Class<?> mixinInfoClass = Class.forName("org.spongepowered.asm.mixin.transformer.MixinInfo");
        Object preparedMixin = getUnsafe().allocateInstance(mixinInfoClass);

        try {
            ClassInfo superInfo = ciCtor.newInstance(superCn);
            ClassInfo oldBaseInfo = ciCtor.newInstance(forgeBaseCn);
            ClassInfo childInfo = ciCtor.newInstance(childCn);

            ((Set<Object>) mixinsField.get(oldBaseInfo)).add(preparedMixin);

            cache.put(forgeSuper, superInfo);
            cache.put(targetBase, oldBaseInfo);
            cache.put(unpatchedChild, childInfo);

            assertTrue(childInfo.hasSuperClass(forgeSuper));

            Map<String, byte[]> patchedByDot = new ConcurrentHashMap<>();
            patchedByDot.put(targetBaseDot, forgeBaseBytes);
            patchedByDot.put(forgeSuper.replace('/', '.'), forgeSuperBytes);
            patchedByDot.put(unpatchedChild.replace('/', '.'), childBytes);

            VanillaFallbackManager vfm = new VanillaFallbackManager(
                    Map.of(targetBase, vanillaBaseBytes),
                    patchedByDot,
                    null,
                    null,
                    SafeClassWriter.fromMapAndClassLoader(patchedByDot, getClass().getClassLoader()),
                    new AdaptModels.AdaptReport()
            );

            byte[] reverted = vfm.revertMethodToVanilla(
                    "REACTIVE",
                    "t33_loading_fabric_mod",
                    "com.t33loading.d2.SampleMixin",
                    targetBase,
                    "compute(I)I",
                    "t33 loading reactive fallback"
            );
            assertNotNull(reverted);

            ClassInfo refreshedBase = cache.get(targetBase);
            assertNotNull(refreshedBase,
                    "REACTIVE fallback must repopulate target ClassInfo instead of leaving null/missing entry");
            assertNotSame(oldBaseInfo, refreshedBase,
                    "REACTIVE fallback must replace stale ClassInfo instance in ClassInfo.cache");
            assertFalse(cache.containsKey(unpatchedChild),
                    "REACTIVE fallback must transitively evict cached subclass ClassInfo holding dead superClass pointer");

            Set<Object> refreshedMixins = (Set<Object>) mixinsField.get(refreshedBase);
            assertTrue(refreshedMixins.contains(preparedMixin),
                    "Repopulated target ClassInfo must preserve prepared MixinInfo registrations across eviction");
        } finally {
            cache.remove(unpatchedChild);
            cache.remove(targetBase);
            cache.remove(forgeSuper);
        }
    }

    /**
     * Defect T33-LOADING-3:
     * ForgeModDiscoverer#collectAndOrderPreLanguageEntries orders pre-language LIBRARY / GAMELIBRARY /
     * LANGPROVIDER jars using only extends/implements edges (sortEntriesByRawClassHierarchy), ignoring
     * non-inheritance bytecode call references. An alphabetically earlier LIBRARY/LANGPROVIDER jar that
     * invokes a helper class in a companion LIBRARY/GAMELIBRARY jar is installed onto KnotClassLoader
     * BEFORE its callee dependency.
     */
    @Test
    @SuppressWarnings("unchecked")
    void test_t33_loading_d3_preLanguageReferenceOrderPlacesCalleeBeforeCaller(@TempDir Path tempDir) throws Exception {
        Path callerLibJar = tempDir.resolve("aaa_t33_caller_lib.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(callerLibJar))) {
            ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
            cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                    "com/t33loading/d3/CallerBootstrap", null, "java/lang/Object", null);
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "boot", "()I", null, null);
            mv.visitCode();
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "com/t33loading/d3/CalleeHelper", "ping", "()I", false);
            mv.visitInsn(Opcodes.IRETURN);
            mv.visitMaxs(1, 0);
            mv.visitEnd();
            cw.visitEnd();

            zos.putNextEntry(new ZipEntry("com/t33loading/d3/CallerBootstrap.class"));
            zos.write(cw.toByteArray());
            zos.closeEntry();
        }

        Path calleeLibJar = tempDir.resolve("zzz_t33_callee_gamelib.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(calleeLibJar))) {
            ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
            cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                    "com/t33loading/d3/CalleeHelper", null, "java/lang/Object", null);
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "ping", "()I", null, null);
            mv.visitCode();
            mv.visitIntInsn(Opcodes.BIPUSH, 42);
            mv.visitInsn(Opcodes.IRETURN);
            mv.visitMaxs(1, 0);
            mv.visitEnd();
            cw.visitEnd();

            zos.putNextEntry(new ZipEntry("com/t33loading/d3/CalleeHelper.class"));
            zos.write(cw.toByteArray());
            zos.closeEntry();
        }

        Path langJar = tempDir.resolve("mmm_t33_lang_provider.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(langJar))) {
            ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
            cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                    "com/t33loading/d3/SampleLangProvider", null, "java/lang/Object", null);
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "initLang", "()I", null, null);
            mv.visitCode();
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "com/t33loading/d3/CallerBootstrap", "boot", "()I", false);
            mv.visitInsn(Opcodes.IRETURN);
            mv.visitMaxs(1, 0);
            mv.visitEnd();
            cw.visitEnd();

            zos.putNextEntry(new ZipEntry("com/t33loading/d3/SampleLangProvider.class"));
            zos.write(cw.toByteArray());
            zos.closeEntry();
        }

        ForgeModDiscoverer.ExternalModEntry callerEntry = new ForgeModDiscoverer.ExternalModEntry(
                callerLibJar, ForgeModDiscoverer.sha256File(callerLibJar),
                "aaa_t33_caller_lib", List.of("aaa_t33_caller_lib"),
                IModFile.Type.LIBRARY, false, List.of(), false, List.of(), List.of()
        );
        ForgeModDiscoverer.ExternalModEntry calleeEntry = new ForgeModDiscoverer.ExternalModEntry(
                calleeLibJar, ForgeModDiscoverer.sha256File(calleeLibJar),
                "zzz_t33_callee_gamelib", List.of("zzz_t33_callee_gamelib"),
                IModFile.Type.GAMELIBRARY, true, List.of(), false, List.of(), List.of()
        );
        ForgeModDiscoverer.ExternalModEntry langEntry = new ForgeModDiscoverer.ExternalModEntry(
                langJar, ForgeModDiscoverer.sha256File(langJar),
                "mmm_t33_lang_provider", List.of("mmm_t33_lang_provider"),
                IModFile.Type.LANGPROVIDER, false, List.of(), false, List.of(), List.of()
        );

        Method orderMethod = ForgeModDiscoverer.class.getDeclaredMethod(
                "collectAndOrderPreLanguageEntries", List.class, List.class
        );
        orderMethod.setAccessible(true);

        List<ForgeModDiscoverer.ExternalModEntry> ordered =
                (List<ForgeModDiscoverer.ExternalModEntry>) orderMethod.invoke(
                        null,
                        List.of(langEntry),
                        List.of(callerEntry, calleeEntry)
                );

        List<String> ids = ordered.stream().map(ForgeModDiscoverer.ExternalModEntry::primaryModId).toList();
        assertEquals(List.of("zzz_t33_callee_gamelib", "aaa_t33_caller_lib", "mmm_t33_lang_provider"), ids,
                "Callee pre-language library must be installed onto classpath before caller library and LANGPROVIDER");
    }

    /**
     * Defect T33-LOADING-4:
     * ArtynisPatchInstaller#prependD28MergedJarToClassLoader replaces KnotClassLoader.urlLoader with a new
     * DynamicURLClassLoader instance while leaving KnotClassLoader.getParent() orphaned on the old loader
     * (missing both the D28 merged jar and all external Forge jars added later), and completely skips
     * KnotCompatibilityClassLoader / URLClassLoader instances.
     */
    @Test
    void test_t33_loading_d4_prependD28MergedJarSyncsKnotParentAndSupportsCompatClassLoader(
            // The jars stay open in the class loader under test, so Windows cannot delete them.
            @TempDir(cleanup = org.junit.jupiter.api.io.CleanupMode.NEVER) Path tempDir) throws Exception {
        String collidingDot = "net.minecraftforge.t33loading.SampleCollision";
        String collidingRes = "net/minecraftforge/t33loading/SampleCollision.class";
        byte[] shadowedUnmergedBytes = buildComputeClass("net/minecraftforge/t33loading/SampleCollision", "java/lang/Object", 1);
        byte[] d28MergedBytes = buildComputeClass("net/minecraftforge/t33loading/SampleCollision", "java/lang/Object", 99);

        Path shadowedJar = tempDir.resolve("shadowed-fabric-forge.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(shadowedJar))) {
            zos.putNextEntry(new ZipEntry(collidingRes));
            zos.write(shadowedUnmergedBytes);
            zos.closeEntry();
        }

        String lateForgeRes = "com/t33loading/d4/LateForgeModClass.class";
        Path lateForgeJar = tempDir.resolve("late-forge-mod.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(lateForgeJar))) {
            zos.putNextEntry(new ZipEntry(lateForgeRes));
            zos.write(buildSimpleClass("com/t33loading/d4/LateForgeModClass", "java/lang/Object", null, false));
            zos.closeEntry();
        }

        Method prependMethod = ArtynisPatchInstaller.class.getDeclaredMethod(
                "prependD28MergedJarToClassLoader", FabricLauncher.class, Map.class
        );
        prependMethod.setAccessible(true);

        String prevRemapDir = System.getProperty("artynis.remapped.dir");
        System.setProperty("artynis.remapped.dir", tempDir.resolve("remapped").toString());
        try {
            // 1. Genuine KnotClassLoader
            Class<?> knotClClass = Class.forName("net.fabricmc.loader.impl.launch.knot.KnotClassLoader");
            Constructor<?> knotCtor = knotClClass.getDeclaredConstructor(boolean.class, EnvType.class, GameProvider.class);
            knotCtor.setAccessible(true);
            ClassLoader knotCl = (ClassLoader) knotCtor.newInstance(false, EnvType.SERVER, null);
            Method knotAddUrl = knotClClass.getMethod("addUrlFwd", URL.class);
            knotAddUrl.setAccessible(true);
            Field urlLoaderField = knotClClass.getDeclaredField("urlLoader");
            urlLoaderField.setAccessible(true);

            knotAddUrl.invoke(knotCl, shadowedJar.toUri().toURL());

            FabricLauncher knotLauncher = createClassLoaderLauncherProxy(knotCl, p -> {
                try {
                    knotAddUrl.invoke(knotCl, p.toUri().toURL());
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });

            prependMethod.invoke(null, knotLauncher, Map.of(collidingDot, d28MergedBytes));
            knotLauncher.addToClassPath(lateForgeJar);

            assertSame(knotCl.getParent(), urlLoaderField.get(knotCl),
                    "KnotClassLoader.getParent() must remain identical to urlLoader after D28 prepend");
            try (InputStream is = knotCl.getResourceAsStream(collidingRes)) {
                assertNotNull(is);
                assertArrayEquals(d28MergedBytes, is.readAllBytes(),
                        "KnotClassLoader.getResourceAsStream must resolve D28 merged bytes ahead of shadowed jar");
            }
            try (InputStream parentIs = knotCl.getParent().getResourceAsStream(collidingRes)) {
                assertNotNull(parentIs);
                assertArrayEquals(d28MergedBytes, parentIs.readAllBytes(),
                        "KnotClassLoader.getParent() must also resolve D28 merged bytes first");
            }
            assertNotNull(knotCl.getParent().getResource(lateForgeRes),
                    "External Forge jars added after D28 prepend must remain visible on KnotClassLoader.getParent()");

            // 2. Genuine KnotCompatibilityClassLoader (extends URLClassLoader directly)
            Class<?> compatClClass = Class.forName("net.fabricmc.loader.impl.launch.knot.KnotCompatibilityClassLoader");
            Constructor<?> compatCtor = compatClClass.getDeclaredConstructor(boolean.class, EnvType.class, GameProvider.class);
            compatCtor.setAccessible(true);
            URLClassLoader compatCl = (URLClassLoader) compatCtor.newInstance(false, EnvType.SERVER, null);
            Method compatAddUrl = compatClClass.getMethod("addUrlFwd", URL.class);
            compatAddUrl.setAccessible(true);

            compatAddUrl.invoke(compatCl, shadowedJar.toUri().toURL());
            FabricLauncher compatLauncher = createClassLoaderLauncherProxy(compatCl, p -> {
                try {
                    compatAddUrl.invoke(compatCl, p.toUri().toURL());
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });

            prependMethod.invoke(null, compatLauncher, Map.of(collidingDot, d28MergedBytes));
            URL resolvedCompatUrl = compatCl.findResource(collidingRes);
            assertNotNull(resolvedCompatUrl);
            try (InputStream compatIs = resolvedCompatUrl.openStream()) {
                assertArrayEquals(d28MergedBytes, compatIs.readAllBytes(),
                        "KnotCompatibilityClassLoader must also resolve D28 merged jar ahead of shadowed jar");
            }
        } finally {
            if (prevRemapDir == null) System.clearProperty("artynis.remapped.dir");
            else System.setProperty("artynis.remapped.dir", prevRemapDir);
        }
    }

    private static FabricLauncher createClassLoaderLauncherProxy(
            ClassLoader targetCl,
            java.util.function.Consumer<Path> onAddToClassPath
    ) {
        return (FabricLauncher) Proxy.newProxyInstance(
                FabricLauncher.class.getClassLoader(),
                new Class<?>[]{FabricLauncher.class},
                (proxy, method, args) -> {
                    String m = method.getName();
                    if ("getTargetClassLoader".equals(m)) return targetCl;
                    if ("addToClassPath".equals(m) && args != null && args.length >= 1 && args[0] instanceof Path p) {
                        onAddToClassPath.accept(p);
                        return null;
                    }
                    if ("getEnvironmentType".equals(m)) return EnvType.SERVER;
                    if ("getClassPath".equals(m)) return List.of();
                    if (method.getReturnType() == boolean.class) return false;
                    if (method.getReturnType() == int.class) return 0;
                    return null;
                }
        );
    }

    /**
     * Defect T33-LOADING-5:
     * SafeClassWriter.Meta omits implemented/extended interfaces and SafeClassWriter#getCommonSuperClass
     * unconditionally returns "java/lang/Object" whenever either type is an interface without checking
     * bytecode interface assignability. Merging MyInterface[] and MyImpl[] across control-flow branches
     * during COMPUTE_FRAMES produces Object[], throwing java.lang.VerifyError: Bad return type on load.
     */
    @Test
    void test_t33_loading_d5_safeClassWriterResolvesInterfaceHierarchyWithoutClassLoading(@TempDir Path tempDir) throws Exception {
        String rootItf = "com/t33loading/d5/RootItf";
        String subItf = "com/t33loading/d5/SubItf";
        String baseCls = "com/t33loading/d5/AbstractBase";
        String implCls = "com/t33loading/d5/ConcreteImpl";
        String hostCls = "com/t33loading/d5/FrameMergeHost";

        byte[] rootItfBytes = buildSimpleClass(rootItf, "java/lang/Object", null, true);
        byte[] subItfBytes = buildSimpleClass(subItf, "java/lang/Object", new String[]{rootItf}, true);
        byte[] baseClsBytes = buildSimpleClass(baseCls, "java/lang/Object", null, false);
        byte[] implClsBytes = buildSimpleClass(implCls, baseCls, new String[]{subItf}, false);

        ClassWriter rawCw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        rawCw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, hostCls, null, "java/lang/Object", null);

        MethodVisitor mv = rawCw.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                "selectArray",
                "(Z)[L" + rootItf + ";",
                null,
                null
        );
        mv.visitCode();
        Label elseLabel = new Label();
        Label mergeLabel = new Label();
        mv.visitVarInsn(Opcodes.ILOAD, 0);
        mv.visitJumpInsn(Opcodes.IFEQ, elseLabel);
        mv.visitInsn(Opcodes.ICONST_1);
        mv.visitTypeInsn(Opcodes.ANEWARRAY, rootItf);
        mv.visitJumpInsn(Opcodes.GOTO, mergeLabel);
        mv.visitLabel(elseLabel);
        mv.visitInsn(Opcodes.ICONST_1);
        mv.visitTypeInsn(Opcodes.ANEWARRAY, implCls);
        mv.visitLabel(mergeLabel);
        mv.visitInsn(Opcodes.ARETURN);
        mv.visitMaxs(2, 1);
        mv.visitEnd();
        rawCw.visitEnd();
        byte[] rawHostBytes = rawCw.toByteArray();

        Map<String, byte[]> inMemoryByDot = new LinkedHashMap<>();
        inMemoryByDot.put(rootItf.replace('/', '.'), rootItfBytes);
        inMemoryByDot.put(subItf.replace('/', '.'), subItfBytes);
        inMemoryByDot.put(baseCls.replace('/', '.'), baseClsBytes);
        inMemoryByDot.put(implCls.replace('/', '.'), implClsBytes);
        inMemoryByDot.put(hostCls.replace('/', '.'), rawHostBytes);

        ClassLoader noClassLoadTrap = new ClassLoader(null) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("com.t33loading.d5.")) {
                    throw new AssertionError("SafeClassWriter must not load game/mod classes during COMPUTE_FRAMES: " + name);
                }
                return ClassLoader.getSystemClassLoader().loadClass(name);
            }
        };

        SafeClassWriter scwFromBytes = new SafeClassWriter(
                ClassWriter.COMPUTE_FRAMES,
                SafeClassWriter.fromMapAndClassLoader(inMemoryByDot, noClassLoadTrap)
        );
        new ClassReader(rawHostBytes).accept(scwFromBytes, ClassReader.SKIP_FRAMES);
        byte[] rewrittenHostBytes = scwFromBytes.toByteArray();

        Path hierarchyJar = tempDir.resolve("t33-d5-hierarchy.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(hierarchyJar))) {
            for (Map.Entry<String, byte[]> e : inMemoryByDot.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey().replace('.', '/') + ".class"));
                zos.write(e.getValue());
                zos.closeEntry();
            }
        }
        Map<String, String> collectedSupers = new HashMap<>();
        Map<String, SafeClassWriter.Meta> collectedMetas = new HashMap<>();
        Map<String, List<String>> collectedItfs = new HashMap<>();
        ForgeModRemapper.collectHierarchyFromJar(hierarchyJar, null, collectedSupers, collectedMetas, collectedItfs);

        SafeClassWriter scwFromMetas = new SafeClassWriter(
                ClassWriter.COMPUTE_FRAMES,
                SafeClassWriter.fromMetaMapAndClassLoader(collectedMetas, noClassLoadTrap)
        );
        Method commonSuperM = SafeClassWriter.class.getDeclaredMethod("getCommonSuperClass", String.class, String.class);
        commonSuperM.setAccessible(true);
        assertEquals(rootItf, commonSuperM.invoke(scwFromMetas, rootItf, implCls));
        assertEquals(rootItf, commonSuperM.invoke(scwFromMetas, implCls, rootItf));
        assertEquals(rootItf, commonSuperM.invoke(scwFromMetas, rootItf, subItf));

        Map<String, byte[]> finalClasses = new LinkedHashMap<>(inMemoryByDot);
        finalClasses.put(hostCls.replace('/', '.'), rewrittenHostBytes);
        ClassLoader verifyLoader = new ClassLoader(getClass().getClassLoader()) {
            @Override
            protected Class<?> findClass(String name) throws ClassNotFoundException {
                byte[] b = finalClasses.get(name);
                if (b == null) throw new ClassNotFoundException(name);
                return defineClass(name, b, 0, b.length);
            }
        };

        Class<?> loadedHost = Class.forName(hostCls.replace('/', '.'), true, verifyLoader);
        Method selectArray = loadedHost.getMethod("selectArray", boolean.class);
        Object arrTrue = selectArray.invoke(null, true);
        Object arrFalse = selectArray.invoke(null, false);
        assertEquals(1, java.lang.reflect.Array.getLength(arrTrue));
        assertEquals(1, java.lang.reflect.Array.getLength(arrFalse));
    }

    /**
     * Clean Path 1 dynamic verification:
     * ArtynisBootstrapLanguageAdapter's FrontingMixinConfigSet keeps artynis_rotcennoc.mixins.json at
     * index 0 across pre-existing entries, string entries, and Config-like objects.
     */
    @Test
    @SuppressWarnings("unchecked")
    void test_t33_loading_clean1_bootstrapFrontsArtynisMixinConfigSetAcrossLateAdditions() throws Exception {
        ensureFabricLauncherPropertiesForUnitTest();
        Class<?> flb = Class.forName("net.fabricmc.loader.impl.launch.FabricLauncherBase");
        Map<String, Object> props = (Map<String, Object>) flb.getDeclaredMethod("getProperties").invoke(null);
        Object savedConfigs = props.get("mixin.configs");
        Object savedQueue = props.get("mixin.configs.queue");
        try {
            props.put("mixin.configs", new ArrayList<>(List.of("early_a.mixins.json", "early_b.mixins.json")));
            props.remove("mixin.configs.queue");
            ArtynisBootstrapLanguageAdapter.installFrontingMixinConfigSet();

            Collection<Object> configs = (Collection<Object>) props.get("mixin.configs");
            configs.add("artynis_rotcennoc.mixins.json");
            configs.add("late_c.mixins.json");

            List<Object> snapshot = new ArrayList<>(configs);
            assertEquals(
                    List.of("artynis_rotcennoc.mixins.json", "early_a.mixins.json", "early_b.mixins.json", "late_c.mixins.json"),
                    snapshot
            );
        } finally {
            if (savedConfigs != null) props.put("mixin.configs", savedConfigs);
            else props.remove("mixin.configs");
            if (savedQueue != null) props.put("mixin.configs.queue", savedQueue);
            else props.remove("mixin.configs.queue");
        }
    }

    /**
     * Clean Path 2 dynamic verification:
     * ArtynisCollisionDispatch invalidates CALLER_IS_FABRIC_CACHE as soon as a newly remapped Forge jar
     * registers its CodeSource, preventing early negative cache hits from misrouting Forge callers.
     */
    @Test
    void test_t33_loading_clean2_collisionDispatchInvalidatesFabricCallerCacheOnRegisterForgeCodeSource(@TempDir Path tempDir) throws Exception {
        Path jar = tempDir.resolve("t33-loading-clean2-caller.jar");
        String internal = "com/t33loading/clean2/CallerProbe";
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, "java/lang/Object", null);
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "isFabric", "()Z", null, null);
        mv.visitCode();
        mv.visitLdcInsn(Type.getType("Ljava/lang/Object;"));
        mv.visitMethodInsn(
                Opcodes.INVOKESTATIC,
                "io/github/lijiahua1024/rotcennoc/kernel/bridge/ArtynisCollisionDispatch",
                "isFabricCaller",
                "(Ljava/lang/Class;)Z",
                false
        );
        mv.visitInsn(Opcodes.IRETURN);
        mv.visitMaxs(1, 0);
        mv.visitEnd();
        cw.visitEnd();
        byte[] bytes = cw.toByteArray();

        Manifest mf = new Manifest();
        mf.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(jar), mf)) {
            jos.putNextEntry(new JarEntry(internal + ".class"));
            jos.write(bytes);
            jos.closeEntry();
        }

        ProtectionDomain pd = new ProtectionDomain(new CodeSource(jar.toUri().toURL(), (Certificate[]) null), null);
        Class<?> cls = new ClassLoader(getClass().getClassLoader()) {
            Class<?> define() {
                return defineClass("com.t33loading.clean2.CallerProbe", bytes, 0, bytes.length, pd);
            }
        }.define();

        Method m = cls.getMethod("isFabric");
        assertTrue((Boolean) m.invoke(null));
        ArtynisCollisionDispatch.registerForgeCodeSource(jar);
        assertFalse((Boolean) m.invoke(null));
    }

    /**
     * Clean Path 3 dynamic verification:
     * ArtynisPatchInstaller#sortEntriesByClassHierarchy orders GAMELIBRARY jars parent-first across
     * Intermediary-remapped hierarchies and Multi-Release (META-INF/versions/17 vs versions/25) jars.
     */
    @Test
    void test_t33_loading_clean3_multiReleaseAndGameLibraryParentFirstSort(@TempDir Path tempDir) throws Exception {
        SrgToIntermediaryMapper mapper = createSyntheticMapper(tempDir);

        Path childJar = tempDir.resolve("aaa_t33_child_gamelib.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(childJar))) {
            zos.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zos.write("Manifest-Version: 1.0\r\nMulti-Release: true\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();

            zos.putNextEntry(new ZipEntry("com/t33loading/clean3/ChildService.class"));
            zos.write(buildSimpleClass("com/t33loading/clean3/ChildService", "java/lang/Object", null, false));
            zos.closeEntry();

            zos.putNextEntry(new ZipEntry("META-INF/versions/17/com/t33loading/clean3/ChildService.class"));
            zos.write(buildSimpleClass(
                    "com/t33loading/clean3/ChildService",
                    "com/t33loading/clean3/ParentApi",
                    null,
                    false
            ));
            zos.closeEntry();

            byte[] v25 = buildSimpleClass("com/t33loading/clean3/FutureOnly", "java/lang/Object", null, false);
            v25[6] = 0;
            v25[7] = 69;
            zos.putNextEntry(new ZipEntry("META-INF/versions/25/com/t33loading/clean3/FutureOnly.class"));
            zos.write(v25);
            zos.closeEntry();
        }

        Path parentJar = tempDir.resolve("zzz_t33_parent_gamelib.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(parentJar))) {
            zos.putNextEntry(new ZipEntry("com/t33loading/clean3/ParentApi.class"));
            zos.write(buildSimpleClass("com/t33loading/clean3/ParentApi", "net/minecraft/world/entity/Entity", null, false));
            zos.closeEntry();
        }

        ForgeModDiscoverer.ExternalModEntry childEntry = new ForgeModDiscoverer.ExternalModEntry(
                childJar, ForgeModDiscoverer.sha256File(childJar),
                "aaa_t33_child_gamelib", List.of("aaa_t33_child_gamelib"),
                IModFile.Type.GAMELIBRARY, true, List.of(), false, List.of(), List.of()
        );
        ForgeModDiscoverer.ExternalModEntry parentEntry = new ForgeModDiscoverer.ExternalModEntry(
                parentJar, ForgeModDiscoverer.sha256File(parentJar),
                "zzz_t33_parent_gamelib", List.of("zzz_t33_parent_gamelib"),
                IModFile.Type.GAMELIBRARY, true, List.of(), false, List.of(), List.of()
        );

        List<ForgeModDiscoverer.ExternalModEntry> sorted = ArtynisPatchInstaller.sortEntriesByClassHierarchy(
                List.of(childEntry, parentEntry),
                mapper
        );
        assertEquals(
                List.of("zzz_t33_parent_gamelib", "aaa_t33_child_gamelib"),
                sorted.stream().map(ForgeModDiscoverer.ExternalModEntry::primaryModId).toList()
        );
    }

    private static byte[] buildD6TargetEngineBytes(boolean forgeVersion) {
        String owner = "com/t33loading/d6/TargetEngine";
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, owner, null, "java/lang/Object", null);

        MethodVisitor init = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(1, 1);
        init.visitEnd();

        if (!forgeVersion) {
            MethodVisitor m = cw.visitMethod(Opcodes.ACC_PUBLIC, "method_3049", "(I)V", null, null);
            m.visitCode();
            m.visitVarInsn(Opcodes.ILOAD, 1);
            m.visitInsn(Opcodes.ICONST_1);
            m.visitInsn(Opcodes.IADD);
            m.visitVarInsn(Opcodes.ISTORE, 2);
            m.visitVarInsn(Opcodes.ILOAD, 2);
            m.visitMethodInsn(Opcodes.INVOKESTATIC, "com/t33loading/d6/TargetHook", "onStep", "(I)V", false);
            m.visitInsn(Opcodes.RETURN);
            m.visitMaxs(2, 3);
            m.visitEnd();
        } else {
            MethodVisitor thin = cw.visitMethod(Opcodes.ACC_PUBLIC, "method_3049", "(I)V", null, null);
            thin.visitCode();
            thin.visitVarInsn(Opcodes.ALOAD, 0);
            thin.visitVarInsn(Opcodes.ILOAD, 1);
            thin.visitInsn(Opcodes.ACONST_NULL);
            thin.visitMethodInsn(Opcodes.INVOKEVIRTUAL, owner, "render", "(ILjava/lang/Object;)V", false);
            thin.visitInsn(Opcodes.RETURN);
            thin.visitMaxs(3, 2);
            thin.visitEnd();

            MethodVisitor full = cw.visitMethod(Opcodes.ACC_PUBLIC, "render", "(ILjava/lang/Object;)V", null, null);
            full.visitCode();
            full.visitVarInsn(Opcodes.ILOAD, 1);
            full.visitInsn(Opcodes.ICONST_1);
            full.visitInsn(Opcodes.IADD);
            full.visitVarInsn(Opcodes.ISTORE, 3);
            full.visitVarInsn(Opcodes.ALOAD, 2);
            full.visitInsn(Opcodes.POP);
            full.visitVarInsn(Opcodes.ILOAD, 3);
            full.visitMethodInsn(Opcodes.INVOKESTATIC, "com/t33loading/d6/TargetHook", "onStep", "(I)V", false);
            full.visitInsn(Opcodes.RETURN);
            full.visitMaxs(2, 4);
            full.visitEnd();
        }

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void visitD6InjectAnnotation(MethodVisitor mv, String methodSel, boolean optionalRequireZero) {
        AnnotationVisitor av = mv.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        AnnotationVisitor mArr = av.visitArray("method");
        mArr.visit(null, methodSel);
        mArr.visitEnd();
        AnnotationVisitor atArr = av.visitArray("at");
        AnnotationVisitor at = atArr.visitAnnotation(null, "Lorg/spongepowered/asm/mixin/injection/At;");
        at.visit("value", "INVOKE");
        at.visit("target", "Lcom/t33loading/d6/TargetHook;onStep(I)V");
        at.visitEnd();
        atArr.visitEnd();
        av.visit("remap", Boolean.FALSE);
        if (optionalRequireZero) {
            av.visit("require", Integer.valueOf(0));
        }
        av.visitEnd();
    }

    private static byte[] buildD6MixinBytes(String mixinInternal, boolean siblingTargetsDelegate) {
        String ciDesc = "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;";
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, mixinInternal, null, "java/lang/Object", null);

        AnnotationVisitor mixinAv = cw.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);
        AnnotationVisitor valArr = mixinAv.visitArray("value");
        valArr.visit(null, Type.getObjectType("com/t33loading/d6/TargetEngine"));
        valArr.visitEnd();
        mixinAv.visit("remap", Boolean.FALSE);
        mixinAv.visitEnd();

        MethodVisitor init = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(1, 1);
        init.visitEnd();

        MethodVisitor h1 = cw.visitMethod(Opcodes.ACC_PRIVATE, "t33$onRender", "(I" + ciDesc + ")V", null, null);
        visitD6InjectAnnotation(h1, "method_3049(I)V", false);
        h1.visitCode();
        h1.visitInsn(Opcodes.RETURN);
        h1.visitMaxs(0, 3);
        h1.visitEnd();

        if (siblingTargetsDelegate) {
            MethodVisitor h2 = cw.visitMethod(
                    Opcodes.ACC_PRIVATE,
                    "t33$onRender",
                    "(ILjava/lang/Object;" + ciDesc + ")V",
                    null,
                    null
            );
            visitD6InjectAnnotation(h2, "render(ILjava/lang/Object;)V", true);
            h2.visitCode();
            h2.visitVarInsn(Opcodes.ALOAD, 0);
            h2.visitVarInsn(Opcodes.ILOAD, 1);
            h2.visitVarInsn(Opcodes.ALOAD, 3);
            h2.visitMethodInsn(Opcodes.INVOKESPECIAL, mixinInternal, "t33$onRender", "(I" + ciDesc + ")V", false);
            h2.visitInsn(Opcodes.RETURN);
            h2.visitMaxs(3, 4);
            h2.visitEnd();
        } else {
            MethodVisitor helper = cw.visitMethod(
                    Opcodes.ACC_PRIVATE,
                    "t33$invokeFromHelper",
                    "(I" + ciDesc + ")V",
                    null,
                    null
            );
            helper.visitCode();
            helper.visitVarInsn(Opcodes.ALOAD, 0);
            helper.visitVarInsn(Opcodes.ILOAD, 1);
            helper.visitVarInsn(Opcodes.ALOAD, 2);
            helper.visitMethodInsn(Opcodes.INVOKESPECIAL, mixinInternal, "t33$onRender", "(I" + ciDesc + ")V", false);
            helper.visitInsn(Opcodes.RETURN);
            helper.visitMaxs(3, 3);
            helper.visitEnd();
        }

        cw.visitEnd();
        return cw.toByteArray();
    }

    @Test
    void test_t33_loading_d6_bridgeDemotionPreservesIntraMixinCallsAndSkipsCoveredOverload() {
        byte[] vanillaTarget = buildD6TargetEngineBytes(false);
        byte[] forgeTarget = buildD6TargetEngineBytes(true);

        Map<String, byte[]> vanillaByInter = new HashMap<>();
        vanillaByInter.put("com/t33loading/d6/TargetEngine", vanillaTarget);
        Map<String, byte[]> patchedByDot = new ConcurrentHashMap<>();
        patchedByDot.put("com.t33loading.d6.TargetEngine", forgeTarget);

        MixinAutoAdapter adapter = new MixinAutoAdapter(
                vanillaByInter,
                patchedByDot,
                Map.of(),
                null,
                null,
                name -> null,
                false
        );

        // Sub-case A: plain intra-mixin caller invokes a handler that Rule 3 demotes & bridges
        String helperMixinInternal = "com/t33loading/d6/MixinTargetWithHelper";
        byte[] rawHelperMixin = buildD6MixinBytes(helperMixinInternal, false);
        byte[] adaptedHelperMixin = adapter.adaptMixinClassBytes(
                "t33_loading_d6_mod",
                "t33_loading_d6.mixins.json",
                rawHelperMixin,
                AdaptModels.Refmap.empty()
        );
        assertNotNull(adaptedHelperMixin, "Rule 3 must bridge thin-delegate @Inject when no sibling overload covers delegate");

        ClassNode adaptedCn = new ClassNode();
        new ClassReader(adaptedHelperMixin).accept(adaptedCn, 0);
        for (MethodNode mn : adaptedCn.methods) {
            if (mn.instructions == null) continue;
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode min && helperMixinInternal.equals(min.owner)) {
                    boolean targetExists = adaptedCn.methods.stream()
                            .anyMatch(cand -> cand.name.equals(min.name) && cand.desc.equals(min.desc));
                    assertTrue(
                            targetExists,
                            "Intra-mixin call in " + mn.name + mn.desc + " points to missing method "
                                    + min.name + min.desc + " after bridge demotion"
                    );
                }
            }
        }

        // Sub-case B: sibling @Inject already targets the Forge delegate overload and delegates to the vanilla handler
        String coveredMixinInternal = "com/t33loading/d6/MixinTargetWithCoveredOverload";
        byte[] rawCoveredMixin = buildD6MixinBytes(coveredMixinInternal, true);
        byte[] adaptedCoveredMixin = adapter.adaptMixinClassBytes(
                "t33_loading_d6_mod",
                "t33_loading_d6.mixins.json",
                rawCoveredMixin,
                AdaptModels.Refmap.empty()
        );
        ClassNode finalCoveredCn = new ClassNode();
        new ClassReader(adaptedCoveredMixin != null ? adaptedCoveredMixin : rawCoveredMixin).accept(finalCoveredCn, 0);
        int delegateInjectCount = 0;
        for (MethodNode mn : finalCoveredCn.methods) {
            AnnotationNode inj = AdaptModels.findAnnotation(
                    mn.visibleAnnotations, mn.invisibleAnnotations, "Lorg/spongepowered/asm/mixin/injection/Inject;"
            );
            if (inj != null) {
                Object mVal = AdaptModels.getAnnValue(inj, "method");
                if (mVal != null && mVal.toString().contains("render(ILjava/lang/Object;)V")) {
                    delegateInjectCount++;
                }
            }
            if (mn.instructions != null) {
                for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                    if (insn instanceof MethodInsnNode min && coveredMixinInternal.equals(min.owner)) {
                        boolean targetExists = finalCoveredCn.methods.stream()
                                .anyMatch(cand -> cand.name.equals(min.name) && cand.desc.equals(min.desc));
                        assertTrue(targetExists, "Sibling overload delegates to missing method " + min.name + min.desc);
                    }
                }
            }
        }
        assertEquals(1, delegateInjectCount, "Must not duplicate @Inject on delegate overload already covered by sibling injector");

        // Sub-case C: Sponge Mixin @Group(min=1, max=1) multi-overload pair where sibling member already resolves on Forge
        String groupMixinInternal = "com/t33loading/d6/MixinTargetWithGroupPair";
        String ciDesc = "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;";
        ClassWriter gcw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        gcw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, groupMixinInternal, null, "java/lang/Object", null);
        AnnotationVisitor mAv = gcw.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);
        AnnotationVisitor vArr = mAv.visitArray("value");
        vArr.visit(null, Type.getObjectType("com/t33loading/d6/TargetEngine"));
        vArr.visitEnd();
        mAv.visit("remap", Boolean.FALSE);
        mAv.visitEnd();

        MethodVisitor gInit = gcw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        gInit.visitCode();
        gInit.visitVarInsn(Opcodes.ALOAD, 0);
        gInit.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        gInit.visitInsn(Opcodes.RETURN);
        gInit.visitMaxs(1, 1);
        gInit.visitEnd();

        MethodVisitor gm1 = gcw.visitMethod(Opcodes.ACC_PRIVATE, "t33$groupVanillaBranch", "(I" + ciDesc + ")V", null, null);
        AnnotationVisitor grp1 = gm1.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Group;", true);
        grp1.visit("name", "t33_particles_group");
        grp1.visit("min", Integer.valueOf(1));
        grp1.visit("max", Integer.valueOf(1));
        grp1.visitEnd();
        visitD6InjectAnnotation(gm1, "method_3049(I)V", true);
        gm1.visitCode();
        gm1.visitInsn(Opcodes.RETURN);
        gm1.visitMaxs(0, 3);
        gm1.visitEnd();

        MethodVisitor gm2 = gcw.visitMethod(Opcodes.ACC_PRIVATE, "t33$groupForgeBranch", "(ILjava/lang/Object;" + ciDesc + ")V", null, null);
        AnnotationVisitor grp2 = gm2.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Group;", true);
        grp2.visit("name", "t33_particles_group");
        grp2.visit("min", Integer.valueOf(1));
        grp2.visit("max", Integer.valueOf(1));
        grp2.visitEnd();
        visitD6InjectAnnotation(gm2, "render(ILjava/lang/Object;)V", true);
        gm2.visitCode();
        gm2.visitInsn(Opcodes.RETURN);
        gm2.visitMaxs(0, 4);
        gm2.visitEnd();
        gcw.visitEnd();

        byte[] adaptedGroupMixin = adapter.adaptMixinClassBytes(
                "t33_loading_d6_mod",
                "t33_loading_d6.mixins.json",
                gcw.toByteArray(),
                AdaptModels.Refmap.empty()
        );
        assertNull(
                adaptedGroupMixin,
                "Must not adapt 0-match @Group fallback branch via R1/R3 when sibling @Group member already satisfies Forge target"
        );
    }
}
