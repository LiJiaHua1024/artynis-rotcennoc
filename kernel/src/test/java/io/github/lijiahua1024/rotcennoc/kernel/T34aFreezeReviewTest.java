package io.github.lijiahua1024.rotcennoc.kernel;

import io.github.lijiahua1024.rotcennoc.kernel.adapt.AdaptModels;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.MixinAutoAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.VanillaFallbackManager;
import io.github.lijiahua1024.rotcennoc.kernel.fml.ArtynisFmlBootstrap;
import io.github.lijiahua1024.rotcennoc.kernel.fml.ZipSecureJar;
import io.github.lijiahua1024.rotcennoc.kernel.patch.SafeClassWriter;
import io.github.lijiahua1024.rotcennoc.kernel.remap.ArtynisReflectionBridge;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;
import net.fabricmc.loader.impl.FabricLoaderImpl;
import net.minecraftforge.fml.loading.FMLLoader;
import net.minecraftforge.fml.loading.LoadingModList;
import net.minecraftforge.fml.loading.moddiscovery.BackgroundScanHandler;
import net.minecraftforge.fml.loading.moddiscovery.ModFile;
import net.minecraftforge.fml.loading.moddiscovery.ModFileParser;
import net.minecraftforge.forgespi.locating.IModFile;
import net.minecraftforge.forgespi.locating.IModProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.transformer.ClassInfo;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;
import sun.misc.Unsafe;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.invoke.MethodType;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipEntry;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Task 34-a (Round 3 pre-freeze kernel review) JUnit reproduction suite for T34A-1 through T34A-7.
 */
public final class T34aFreezeReviewTest {

    public static class T34aBaseBlockEntityStub {}

    public static class T34aFabricCustomBlockEntitySub extends T34aBaseBlockEntityStub {}

    @org.junit.jupiter.api.BeforeEach
    void setUp() throws Exception {
        ensureFabricLauncherPropertiesForUnitTest();
    }

    @AfterEach
    void tearDown() {
        ArtynisMixinErrorHandler.clearRecorded();
        ArtynisMixinErrorHandler.setActiveConflictMethods(Set.of());
        VanillaFallbackManager.clearActiveForTest();
    }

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
            ClassLoader cl = T34aFreezeReviewTest.class.getClassLoader();
            Object proxyLauncher = Proxy.newProxyInstance(cl, new Class<?>[]{flItf}, (proxy, method, args) -> {
                String mname = method.getName();
                if ("getEnvironmentType".equals(mname)) return EnvType.SERVER;
                if ("getTargetClassLoader".equals(mname)) return cl;
                if ("isDevelopment".equals(mname)) return Boolean.FALSE;
                if ("isClassLoaded".equals(mname)) return Boolean.FALSE;
                if ("getLoadTimeDependencies".equals(mname)) return Collections.emptyList();
                if ("getClassByteArray".equals(mname) && args != null && args.length >= 1 && args[0] instanceof String cname) {
                    String res = cname.replace('.', '/') + ".class";
                    try (InputStream is = cl.getResourceAsStream(res)) {
                        return is != null ? is.readAllBytes() : null;
                    }
                }
                if ("getResourceAsStream".equals(mname) && args != null && args.length == 1 && args[0] instanceof String rname) {
                    return cl.getResourceAsStream(rname);
                }
                if ("getClassPath".equals(mname)) return List.of();
                if (method.getReturnType() == boolean.class) return Boolean.FALSE;
                if (method.getReturnType() == int.class) return 0;
                return null;
            });
            Method setLauncher = flb.getDeclaredMethod("setLauncher", flItf);
            setLauncher.setAccessible(true);
            setLauncher.invoke(null, proxyLauncher);
        }
        org.spongepowered.asm.launch.MixinBootstrap.init();
    }

    /**
     * Defect T34A-1:
     * ArtynisMixinErrorHandler.ArtynisTransformerHandler#invoke fails to retry
     * IMixinTransformer#transformClass(MixinEnvironment, String, byte[]) when reactive fallback
     * reverts a Forge-patched class, and must keep byte[] overload parity with transformClassBytes
     * (live FabricTransformer accesswidener re-application is verified end-to-end in KnotServer t34a_rt1).
     */
    @Test
    void test_t34a_1_transformerWrapperRetriesTransformClassByteArrayOverload() throws Exception {
        String targetInter = "com/t34a/d1/TargetFurnace";
        String targetDot = targetInter.replace('/', '.');
        byte[] vanillaBytes = buildSimpleMethodClass(targetInter, "java/lang/Object", "load", "()I", 10);
        byte[] forgeBytes = buildSimpleMethodClass(targetInter, "java/lang/Object", "load", "()I", 99);

        Map<String, byte[]> vanillaByInter = new HashMap<>();
        vanillaByInter.put(targetInter, vanillaBytes);
        Map<String, byte[]> patchedByDot = new ConcurrentHashMap<>();
        patchedByDot.put(targetDot, forgeBytes);

        VanillaFallbackManager vfm = new VanillaFallbackManager(
                vanillaByInter,
                patchedByDot,
                null,
                null,
                name -> targetInter.equals(name) ? patchedByDot.get(targetDot) : null,
                new AdaptModels.AdaptReport()
        );
        VanillaFallbackManager.installActive(vfm);

        AtomicInteger calls = new AtomicInteger(0);
        AtomicReference<byte[]> secondAttemptBytes = new AtomicReference<>();
        IMixinTransformer raw = (IMixinTransformer) Proxy.newProxyInstance(
                IMixinTransformer.class.getClassLoader(),
                new Class<?>[]{IMixinTransformer.class},
                (p, m, a) -> {
                    if ("transformClass".equals(m.getName()) && a != null && a.length == 3 && a[2] instanceof byte[] inBytes) {
                        int c = calls.incrementAndGet();
                        if (c == 1) {
                            throw new RuntimeException("Injection failed in " + targetInter + "::load()I "
                                    + "in t34a_d1.mixins.json:SampleMixin from mod t34a_d1_mod");
                        }
                        secondAttemptBytes.set(inBytes);
                        return inBytes;
                    }
                    return null;
                }
        );

        Class<?> handlerCls = Class.forName(
                "io.github.lijiahua1024.rotcennoc.kernel.ArtynisMixinErrorHandler$ArtynisTransformerHandler"
        );
        Constructor<?> ctor = handlerCls.getDeclaredConstructor(IMixinTransformer.class, ClassLoader.class);
        ctor.setAccessible(true);
        InvocationHandler ih = (InvocationHandler) ctor.newInstance(raw, T34aFreezeReviewTest.class.getClassLoader());
        IMixinTransformer wrapped = (IMixinTransformer) Proxy.newProxyInstance(
                IMixinTransformer.class.getClassLoader(),
                new Class<?>[]{IMixinTransformer.class},
                ih
        );

        byte[] transformed = wrapped.transformClass(MixinEnvironment.getDefaultEnvironment(), targetDot, forgeBytes);
        assertNotNull(transformed, "IMixinTransformer#transformClass(env, name, byte[]) must retry and succeed after reactive fallback");
        assertArrayEquals(vanillaBytes, transformed, "transformClass(env, name, byte[]) must return reverted bytes");
        assertEquals(2, calls.get(), "transformClass(env, name, byte[]) must invoke retry attempt with reverted bytes");
        assertArrayEquals(vanillaBytes, secondAttemptBytes.get());
    }

    /**
     * Defect T34A-2:
     * VanillaFallbackManager#forgeAddedVisibleMembers skips Forge-added <init> constructors
     * (!mn.name.startsWith("<")) and superName changes (e.g. PartEntity), while
     * revertEntireClassToVanilla overwrites AT-only and AT-widened classes with untouched vanilla
     * access flags, stripping widened visibility and definalized flags.
     */
    @Test
    void test_t34a_2_wholeClassFallbackRefusesAddedCtorAndSuperChangeAndPreservesAts() {
        // 2a: Forge-added non-private <init>(Ljava/lang/String;)V constructor must refuse whole-class revert
        String ctorTargetInter = "com/t34a/d2/AddedCtorTarget";
        String ctorTargetDot = ctorTargetInter.replace('/', '.');
        byte[] vanillaCtorCls = buildClassWithCustomMembers(
                ctorTargetInter, "java/lang/Object", Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                List.of(),
                List.of(new MethodSpec(Opcodes.ACC_PUBLIC, "<init>", "()V", 0))
        );
        byte[] forgeCtorCls = buildClassWithCustomMembers(
                ctorTargetInter, "java/lang/Object", Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                List.of(),
                List.of(
                        new MethodSpec(Opcodes.ACC_PUBLIC, "<init>", "()V", 0),
                        new MethodSpec(Opcodes.ACC_PUBLIC, "<init>", "(Ljava/lang/String;)V", 0)
                )
        );
        Map<String, byte[]> vMap1 = Map.of(ctorTargetInter, vanillaCtorCls);
        Map<String, byte[]> pMap1 = new HashMap<>(Map.of(ctorTargetDot, forgeCtorCls));
        VanillaFallbackManager vfm1 = new VanillaFallbackManager(vMap1, pMap1, null, null, n -> null, new AdaptModels.AdaptReport());
        byte[] resCtor = vfm1.tryReactiveFallback(
                ctorTargetDot,
                new RuntimeException("Uncaught error in t34a_d2.mixins.json:BadMixin from mod t34a_d2_mod"),
                null
        );
        assertNull(resCtor, "Whole-class fallback must refuse reverting a class carrying a Forge-added <init> constructor");
        assertSame(forgeCtorCls, pMap1.get(ctorTargetDot), "Forge-added <init> constructor must remain intact");

        // 2b: Forge-changed superName (e.g. Entity -> PartEntity) must refuse whole-class revert
        String superTargetInter = "com/t34a/d2/ChangedSuperTarget";
        String superTargetDot = superTargetInter.replace('/', '.');
        byte[] vanillaSuperCls = buildClassWithCustomMembers(
                superTargetInter, "com/t34a/d2/VanillaSuper", Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                List.of(),
                List.of(new MethodSpec(Opcodes.ACC_PUBLIC, "<init>", "()V", 0))
        );
        byte[] forgeSuperCls = buildClassWithCustomMembers(
                superTargetInter, "com/t34a/d2/ForgePartSuper", Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                List.of(),
                List.of(new MethodSpec(Opcodes.ACC_PUBLIC, "<init>", "()V", 0))
        );
        Map<String, byte[]> vMap2 = Map.of(superTargetInter, vanillaSuperCls);
        Map<String, byte[]> pMap2 = new HashMap<>(Map.of(superTargetDot, forgeSuperCls));
        VanillaFallbackManager vfm2 = new VanillaFallbackManager(vMap2, pMap2, null, null, n -> null, new AdaptModels.AdaptReport());
        byte[] resSuper = vfm2.tryReactiveFallback(
                superTargetDot,
                new RuntimeException("Uncaught error in t34a_d2.mixins.json:BadMixin from mod t34a_d2_mod"),
                null
        );
        assertNull(resSuper, "Whole-class fallback must refuse reverting a class whose superName was changed by Forge");

        // 2c: AT-only class (no code change, only private final -> public mutable) must NOT be reverted to private final
        String atOnlyInter = "com/t34a/d2/AtOnlyTarget";
        String atOnlyDot = atOnlyInter.replace('/', '.');
        byte[] vanillaAtOnly = buildClassWithCustomMembers(
                atOnlyInter, "java/lang/Object", Opcodes.ACC_SUPER | Opcodes.ACC_FINAL,
                List.of(new FieldSpec(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL, "secret", "I")),
                List.of(new MethodSpec(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL, "<init>", "()V", 0))
        );
        byte[] forgeAtOnly = buildClassWithCustomMembers(
                atOnlyInter, "java/lang/Object", Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                List.of(new FieldSpec(Opcodes.ACC_PUBLIC, "secret", "I")),
                List.of(new MethodSpec(Opcodes.ACC_PUBLIC, "<init>", "()V", 0))
        );
        Map<String, byte[]> vMap3 = Map.of(atOnlyInter, vanillaAtOnly);
        Map<String, byte[]> pMap3 = new HashMap<>(Map.of(atOnlyDot, forgeAtOnly));
        VanillaFallbackManager vfm3 = new VanillaFallbackManager(vMap3, pMap3, null, null, n -> null, new AdaptModels.AdaptReport());
        byte[] resAtOnly = vfm3.tryReactiveFallback(
                atOnlyDot,
                new RuntimeException("Uncaught error in t34a_d2.mixins.json:BadMixin from mod t34a_d2_mod"),
                null
        );
        assertNull(resAtOnly, "AT-only class with zero code differences must not perform a destructive AT-stripping whole-class revert");

        // 2d: Patched class with private Forge helper + widened ATs (including private -> package-private and public)
        String atPatchedInter = "com/t34a/d2/AtPatchedTarget";
        String atPatchedDot = atPatchedInter.replace('/', '.');
        byte[] vanillaAtPatched = buildClassWithCustomMembers(
                atPatchedInter, "java/lang/Object", Opcodes.ACC_SUPER | Opcodes.ACC_FINAL,
                List.of(
                        new FieldSpec(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL, "pubField", "I"),
                        new FieldSpec(Opcodes.ACC_PRIVATE, "pkgField", "I")
                ),
                List.of(new MethodSpec(Opcodes.ACC_PROTECTED, "<init>", "()V", 0))
        );
        byte[] forgeAtPatched = buildClassWithCustomMembers(
                atPatchedInter, "java/lang/Object", Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                List.of(
                        new FieldSpec(Opcodes.ACC_PUBLIC, "pubField", "I"),
                        new FieldSpec(0, "pkgField", "I")
                ),
                List.of(
                        new MethodSpec(Opcodes.ACC_PUBLIC, "<init>", "()V", 0),
                        new MethodSpec(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "forgeInternalHelper", "()I", 7)
                )
        );
        Map<String, byte[]> vMap4 = Map.of(atPatchedInter, vanillaAtPatched);
        Map<String, byte[]> pMap4 = new HashMap<>(Map.of(atPatchedDot, forgeAtPatched));
        VanillaFallbackManager vfm4 = new VanillaFallbackManager(vMap4, pMap4, null, null, n -> null, new AdaptModels.AdaptReport());
        byte[] revertedAtPatched = vfm4.tryReactiveFallback(
                atPatchedDot,
                new RuntimeException("Uncaught error in t34a_d2.mixins.json:BadMixin from mod t34a_d2_mod"),
                null
        );
        assertNotNull(revertedAtPatched, "Class with private Forge code changes and no added visible members may revert code");
        ClassNode outCn = new ClassNode();
        new ClassReader(revertedAtPatched).accept(outCn, 0);
        assertEquals(0, outCn.access & Opcodes.ACC_FINAL, "Definalized class AT must be preserved on whole-class revert");
        assertNotEquals(0, outCn.access & Opcodes.ACC_PUBLIC, "Widened public class AT must be preserved on whole-class revert");
        FieldNode pubFn = outCn.fields.stream().filter(f -> "pubField".equals(f.name)).findFirst().orElseThrow();
        assertNotEquals(0, pubFn.access & Opcodes.ACC_PUBLIC, "Widened public field AT must be preserved");
        assertEquals(0, pubFn.access & Opcodes.ACC_FINAL, "Stripped final field AT must be preserved");
        FieldNode pkgFn = outCn.fields.stream().filter(f -> "pkgField".equals(f.name)).findFirst().orElseThrow();
        assertEquals(0, pkgFn.access & Opcodes.ACC_PRIVATE, "Widened package-private field AT must not revert to private");
        MethodNode initMn = outCn.methods.stream().filter(m -> "<init>".equals(m.name)).findFirst().orElseThrow();
        assertNotEquals(0, initMn.access & Opcodes.ACC_PUBLIC, "Widened public <init> AT must be preserved");
    }

    /**
     * Defect T34A-3:
     * ArtynisPreLaunch#onPreLaunch starts BackgroundScanHandler before subsequent Fabric
     * PreLaunchEntrypoint implementations finish registering late Mixin configs, and
     * FrontingMixinConfigSet throws ConcurrentModificationException when mutated during iteration.
     */
    @Test
    @SuppressWarnings("unchecked")
    void test_t34a_3_preLaunchDefersBackgroundScanUntilAfterAllPreLaunchEntrypointsAndSafeConfigSet(@TempDir Path tempDir)
            throws Exception {
        ensureFabricLauncherPropertiesForUnitTest();
        new ArtynisBootstrapLanguageAdapter();

        // 3a: FrontingMixinConfigSet must not throw ConcurrentModificationException when add() runs during iteration
        Class<?> flb = Class.forName("net.fabricmc.loader.impl.launch.FabricLauncherBase");
        Map<String, Object> props = (Map<String, Object>) flb.getDeclaredMethod("getProperties").invoke(null);
        Set<Object> frontingConfigs = (Set<Object>) props.get("mixin.configs");
        assertNotNull(frontingConfigs);
        String tokA = "t34a_cfg_a.mixins.json";
        String tokB = "t34a_cfg_b.mixins.json";
        String tokC = "t34a_cfg_c.mixins.json";
        frontingConfigs.add(tokA);
        frontingConfigs.add(tokB);
        try {
            assertDoesNotThrow(() -> {
                Iterator<Object> it = frontingConfigs.iterator();
                if (it.hasNext()) {
                    it.next();
                    frontingConfigs.add(tokC);
                }
                while (it.hasNext()) {
                    it.next();
                }
            }, "FrontingMixinConfigSet must support concurrent add() during iteration without ConcurrentModificationException");
        } finally {
            frontingConfigs.remove(tokA);
            frontingConfigs.remove(tokB);
            frontingConfigs.remove(tokC);
        }

        // 3b: BackgroundScanHandler must remain unstarted while later PreLaunchEntrypoints run,
        //     and start immediately after the last PreLaunchEntrypoint completes.
        Field fBgStarted = ArtynisFmlBootstrap.class.getDeclaredField("backgroundScanStarted");
        Field fPendingList = ArtynisFmlBootstrap.class.getDeclaredField("pendingScanModList");
        Field fPendingFiles = ArtynisFmlBootstrap.class.getDeclaredField("pendingScanModFiles");
        Field fInstalled = ArtynisPatchInstaller.class.getDeclaredField("installed");
        Field storageField = FabricLoaderImpl.class.getDeclaredField("entrypointStorage");
        fBgStarted.setAccessible(true);
        fPendingList.setAccessible(true);
        fPendingFiles.setAccessible(true);
        fInstalled.setAccessible(true);
        storageField.setAccessible(true);

        boolean origBgStarted = fBgStarted.getBoolean(null);
        Object origPendingList = fPendingList.get(null);
        Object origPendingFiles = fPendingFiles.get(null);
        boolean origInstalled = fInstalled.getBoolean(null);
        BackgroundScanHandler origBgHandler = FMLLoader.backgroundScanHandler;

        Object storage = storageField.get(FabricLoaderImpl.INSTANCE);
        Field entryMapField = storage.getClass().getDeclaredField("entryMap");
        entryMapField.setAccessible(true);
        Map<String, List<Object>> entryMap = (Map<String, List<Object>>) entryMapField.get(storage);
        List<Object> savedPreLaunch = entryMap.get("preLaunch");

        Path dummyJar = tempDir.resolve("t34a_empty_scan.jar");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(dummyJar))) {
            jos.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            jos.write("Manifest-Version: 1.0\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            jos.closeEntry();
        }
        ZipSecureJar sj = ZipSecureJar.from(dummyJar, "t34a_empty_scan");

        try {
            if (FMLLoader.versionInfo() == null) {
                Method initVer = ArtynisFmlBootstrap.class.getDeclaredMethod("ensureVersionInfoInitialized");
                initVer.setAccessible(true);
                initVer.invoke(null);
            }
        } catch (Throwable ignored) {
        }

        try {
            IModProvider dummyProvider = (IModProvider) Proxy.newProxyInstance(
                    IModProvider.class.getClassLoader(),
                    new Class<?>[]{IModProvider.class},
                    (p, m, a) -> "name".equals(m.getName()) ? "t34a_test" : null
            );
            ModFile mf = new ModFile(sj, dummyProvider, ModFileParser::modsTomlParser) {
                @Override
                public net.minecraftforge.forgespi.language.ModFileScanData compileContent() {
                    return new net.minecraftforge.forgespi.language.ModFileScanData();
                }
            };
            LoadingModList dummyList = LoadingModList.of(List.of(), List.of(), null);
            fBgStarted.setBoolean(null, false);
            fPendingList.set(null, dummyList);
            fPendingFiles.set(null, List.of(mf));
            fInstalled.setBoolean(null, true);
            FMLLoader.backgroundScanHandler = null;

            entryMap.remove("preLaunch");
            Method getOrCreateEntries = storage.getClass().getDeclaredMethod("getOrCreateEntries", String.class);
            getOrCreateEntries.setAccessible(true);
            Method getEntrypoints = storage.getClass().getDeclaredMethod("getEntrypoints", String.class, Class.class);
            getEntrypoints.setAccessible(true);
            Class<?> entryItf = Class.forName("net.fabricmc.loader.impl.entrypoint.EntrypointStorage$Entry");

            AtomicBoolean bgStartedDuringLatePreLaunch = new AtomicBoolean(true);
            List<String> order = new ArrayList<>();

            Object lateEntry = Proxy.newProxyInstance(
                    entryItf.getClassLoader(),
                    new Class<?>[]{entryItf},
                    (p, m, a) -> {
                        String mn = m.getName();
                        if ("getDefinition".equals(mn)) return "com.t34a.d3.LatePreLaunch";
                        if ("getModContainer".equals(mn)) return null;
                        if ("getOrCreate".equals(mn)) {
                            return (PreLaunchEntrypoint) () -> {
                                order.add("late");
                                try {
                                    bgStartedDuringLatePreLaunch.set(fBgStarted.getBoolean(null));
                                } catch (IllegalAccessException e) {
                                    throw new RuntimeException(e);
                                }
                            };
                        }
                        if ("getLanguageAdapter".equals(mn)) return "default";
                        return null;
                    }
            );
            Object artynisEntry = Proxy.newProxyInstance(
                    entryItf.getClassLoader(),
                    new Class<?>[]{entryItf},
                    (p, m, a) -> {
                        String mn = m.getName();
                        if ("getDefinition".equals(mn)) return ArtynisPreLaunch.class.getName();
                        if ("getModContainer".equals(mn)) {
                            return Proxy.newProxyInstance(ModContainer.class.getClassLoader(), new Class<?>[]{ModContainer.class}, (p2, m2, a2) -> null);
                        }
                        if ("getOrCreate".equals(mn)) {
                            return (PreLaunchEntrypoint) () -> {
                                order.add("artynis");
                                System.setProperty("artynis.enabled", "false");
                                try {
                                    new ArtynisPreLaunch().onPreLaunch();
                                } finally {
                                    System.clearProperty("artynis.enabled");
                                }
                            };
                        }
                        if ("getLanguageAdapter".equals(mn)) return "default";
                        return null;
                    }
            );

            List<Object> preLaunchEntries = (List<Object>) getOrCreateEntries.invoke(storage, "preLaunch");
            preLaunchEntries.add(lateEntry);
            preLaunchEntries.add(artynisEntry);

            List<PreLaunchEntrypoint> resolved = (List<PreLaunchEntrypoint>) getEntrypoints.invoke(
                    storage, "preLaunch", PreLaunchEntrypoint.class
            );
            for (PreLaunchEntrypoint ep : resolved) {
                ep.onPreLaunch();
            }

            assertEquals(List.of("artynis", "late"), order);
            assertFalse(bgStartedDuringLatePreLaunch.get(),
                    "BackgroundScanHandler must not start before remaining PreLaunchEntrypoints finish");
            assertTrue(fBgStarted.getBoolean(null),
                    "BackgroundScanHandler must start immediately after the last PreLaunchEntrypoint completes");
        } finally {
            entryMap.remove("preLaunch");
            if (savedPreLaunch != null) {
                entryMap.put("preLaunch", savedPreLaunch);
            }
            if (FMLLoader.backgroundScanHandler != null && FMLLoader.backgroundScanHandler != origBgHandler) {
                try {
                    FMLLoader.backgroundScanHandler.waitForScanToComplete(() -> {});
                } catch (Throwable ignored) {
                }
            }
            FMLLoader.backgroundScanHandler = origBgHandler;
            fBgStarted.setBoolean(null, origBgStarted);
            fPendingList.set(null, origPendingList);
            fPendingFiles.set(null, origPendingFiles);
            fInstalled.setBoolean(null, origInstalled);
            sj.close();
        }
    }

    /**
     * Defect T34A-4:
     * BridgeEmitter#demoteOriginalToUniqueHelper leaves @Group and @Dynamic on the demoted @Unique
     * helper instead of transferring them onto the synthetic bridge method, breaking both
     * MixinAutoAdapter#isSatisfiedBySiblingGroupMember and Sponge Mixin InjectorGroupInfo validation.
     */
    @Test
    void test_t34a_4_bridgeEmitterTransfersGroupAndDynamicAnnotationsToBridge() {
        String targetInter = "com/t34a/d4/BucketTarget";
        String targetDot = targetInter.replace('/', '.');
        byte[] vanillaTarget = buildVanillaBucketDelegateTarget(targetInter, false);
        byte[] forgeTarget = buildVanillaBucketDelegateTarget(targetInter, true);

        Map<String, byte[]> vanillaByInter = Map.of(targetInter, vanillaTarget);
        Map<String, byte[]> patchedByDot = new HashMap<>(Map.of(targetDot, forgeTarget));
        SafeClassWriter.ClassByteSource byteSource = n -> targetInter.equals(n) ? patchedByDot.get(targetDot) : null;

        MixinAutoAdapter adapter = new MixinAutoAdapter(
                vanillaByInter,
                patchedByDot,
                Map.of(targetInter, List.of("java/lang/Object")),
                null,
                null,
                byteSource,
                true
        );

        byte[] mixinBytes = buildGroupBucketMixin("com/t34a/d4/GroupBucketMixin", targetInter);
        byte[] adapted = adapter.adaptMixinClassBytes("t34a_d4_mod", "t34a_d4.mixins.json", mixinBytes, AdaptModels.Refmap.empty());
        assertNotNull(adapted, "Rule 3 must adapt primary @Group handler onto Forge 2-arg overload");
        assertTrue(adapter.fallbackManager().revertedMethods().isEmpty(),
                "Backup @Group sibling must see adapted bridge's @Group and must not trigger fallback");

        ClassNode cn = new ClassNode();
        new ClassReader(adapted).accept(cn, 0);
        MethodNode demotedOrig = cn.methods.stream()
                .filter(m -> m.name.startsWith("artynis$orig$primaryHook$"))
                .findFirst().orElseThrow();
        MethodNode bridge = cn.methods.stream()
                .filter(m -> "primaryHook".equals(m.name))
                .findFirst().orElseThrow();

        String groupDesc = "Lorg/spongepowered/asm/mixin/injection/Group;";
        String dynamicDesc = "Lorg/spongepowered/asm/mixin/Dynamic;";
        assertNull(AdaptModels.findAnnotation(demotedOrig.visibleAnnotations, demotedOrig.invisibleAnnotations, groupDesc),
                "Demoted @Unique helper must not retain orphaned @Group annotation");
        assertNull(AdaptModels.findAnnotation(demotedOrig.visibleAnnotations, demotedOrig.invisibleAnnotations, dynamicDesc),
                "Demoted @Unique helper must not retain orphaned @Dynamic annotation");
        assertNotNull(AdaptModels.findAnnotation(bridge.visibleAnnotations, bridge.invisibleAnnotations, groupDesc),
                "Generated bridge method must carry @Group annotation");
        assertNotNull(AdaptModels.findAnnotation(bridge.visibleAnnotations, bridge.invisibleAnnotations, dynamicDesc),
                "Generated bridge method must carry @Dynamic annotation");
    }

    /**
     * Defect T34A-5:
     * ArtynisMixinErrorHandler#classifyFromMixinBytecode reads raw ClassLoader jar bytes instead
     * of ArtynisPatchInstaller#getCurrentPatchedClassBytes, failing to resolve single failing
     * target methods when an adapted/renamed bridge method fails at apply time.
     */
    @Test
    @SuppressWarnings("unchecked")
    void test_t34a_5_classifyFromMixinBytecodePrefersPatchedMixinBytes() throws Exception {
        String mixinInternal = "com/t34a/d5/AdaptedSampleMixin";
        String mixinDot = mixinInternal.replace('/', '.');
        String targetInternal = "com/t34a/d5/MultiMethodTarget";
        String targetDot = targetInternal.replace('/', '.');

        byte[] rawJarMixinBytes = buildSingleModifyVarMixin(mixinInternal, targetInternal, "origOnVar", "methodA()V");
        byte[] adaptedMixinBytes = buildSingleModifyVarMixin(mixinInternal, targetInternal, "artynis$adapt$origOnVar$0", "methodA()V");

        Field fInstalledPatched = ArtynisPatchInstaller.class.getDeclaredField("installedPatchedClasses");
        fInstalledPatched.setAccessible(true);
        Map<String, byte[]> prevPatched = (Map<String, byte[]>) fInstalledPatched.get(null);

        ClassLoader jarOnlyCl = new ClassLoader(T34aFreezeReviewTest.class.getClassLoader()) {
            @Override
            public InputStream getResourceAsStream(String name) {
                if ((mixinInternal + ".class").equals(name)) {
                    return new ByteArrayInputStream(rawJarMixinBytes);
                }
                return super.getResourceAsStream(name);
            }
        };

        try {
            Map<String, byte[]> patchedMap = new ConcurrentHashMap<>();
            patchedMap.put(mixinDot, adaptedMixinBytes);
            fInstalledPatched.set(null, patchedMap);

            String errMsg = "InvalidInjectionException: InjectionPoint(Shift) could not find target in " + targetInternal
                    + " [INJECT Applicator Phase -> t34a_d5.mixins.json:AdaptedSampleMixin from mod t34a_d5_mod"
                    + " -> Apply Injections -> ->@ModifyVariable::artynis$adapt$origOnVar$0(I)I]";
            ArtynisMixinErrorHandler.FailureClassification fc = ArtynisMixinErrorHandler.classifyFromMixinBytecode(
                    targetDot, mixinDot, "t34a_d5.mixins.json", errMsg, jarOnlyCl, Set.of()
            );
            assertNotNull(fc, "classifyFromMixinBytecode must inspect adapted patchedClasses bytes before raw jar bytes");
            assertEquals(targetInternal + "#methodA()V", fc.targetMethodHint());
        } finally {
            fInstalledPatched.set(null, prevPatched);
        }
    }

    /**
     * Defect T34A-6:
     * ArtynisReflectionBridge#remapMethodName, remapFieldName, and remapMethodNameForHandle fail
     * to walk live Class<?> superclasses/interfaces when the runtime class is a Fabric/dynamic
     * subclass absent from SrgToIntermediaryMapper.mojParents, and skip owner lookup when
     * paramTypes is null.
     */
    @Test
    @SuppressWarnings("unchecked")
    void test_t34a_6_reflectionBridgeWalksLiveRuntimeClassHierarchyAndNullParamTypes() throws Exception {
        SrgToIntermediaryMapper mapper = new SrgToIntermediaryMapper();
        Field fMojToInter = SrgToIntermediaryMapper.class.getDeclaredField("mojToInter");
        Field fInterToMoj = SrgToIntermediaryMapper.class.getDeclaredField("interToMoj");
        Field fMojMeth = SrgToIntermediaryMapper.class.getDeclaredField("mojSrgMethodToInter");
        Field fUniqMeth = SrgToIntermediaryMapper.class.getDeclaredField("uniqueSrgMethodToInter");
        Field fAmbigMeth = SrgToIntermediaryMapper.class.getDeclaredField("ambiguousSrgMethods");
        Field fMojField = SrgToIntermediaryMapper.class.getDeclaredField("mojSrgFieldToInter");
        Field fUniqField = SrgToIntermediaryMapper.class.getDeclaredField("uniqueSrgFieldToInter");
        fMojToInter.setAccessible(true);
        fInterToMoj.setAccessible(true);
        fMojMeth.setAccessible(true);
        fUniqMeth.setAccessible(true);
        fAmbigMeth.setAccessible(true);
        fMojField.setAccessible(true);
        fUniqField.setAccessible(true);

        String baseInter = T34aBaseBlockEntityStub.class.getName().replace('.', '/');
        String baseMoj = "net/minecraft/world/level/block/entity/BlockEntity";
        ((Map<String, String>) fMojToInter.get(mapper)).put(baseMoj, baseInter);
        ((Map<String, String>) fInterToMoj.get(mapper)).put(baseInter, baseMoj);

        Map<String, String> baseMethods = new ConcurrentHashMap<>();
        baseMethods.put("m_58483_()Ljava/lang/Object;", "method_38235");
        ((Map<String, Map<String, String>>) fMojMeth.get(mapper)).put(baseMoj, baseMethods);
        ((Map<String, String>) fUniqMeth.get(mapper)).put("m_58483_", "method_16886");
        ((Set<String>) fAmbigMeth.get(mapper)).add("m_58483_");

        Map<String, String> baseFields = new ConcurrentHashMap<>();
        baseFields.put("f_58857_", "field_11863");
        ((Map<String, Map<String, String>>) fMojField.get(mapper)).put(baseMoj, baseFields);
        ((Map<String, String>) fUniqField.get(mapper)).put("f_58857_", "field_99999");

        Field fBridgeMapper = ArtynisReflectionBridge.class.getDeclaredField("mapper");
        fBridgeMapper.setAccessible(true);
        SrgToIntermediaryMapper prevMapper = (SrgToIntermediaryMapper) fBridgeMapper.get(null);
        try {
            ArtynisReflectionBridge.init(mapper);
            assertEquals("method_38235",
                    ArtynisReflectionBridge.remapMethodName(T34aFabricCustomBlockEntitySub.class, "m_58483_", new Class<?>[0]),
                    "remapMethodName must walk live superclass hierarchy for Fabric/runtime subclasses");
            assertEquals("method_38235",
                    ArtynisReflectionBridge.remapMethodName(T34aFabricCustomBlockEntitySub.class, "m_58483_", null),
                    "remapMethodName must treat null parameterTypes as zero-argument () signature");
            assertEquals("method_38235",
                    ArtynisReflectionBridge.remapMethodNameForHandle(
                            T34aFabricCustomBlockEntitySub.class, "m_58483_", MethodType.methodType(Object.class)
                    ),
                    "remapMethodNameForHandle must walk live superclass hierarchy for Fabric/runtime subclasses");
            assertEquals("field_11863",
                    ArtynisReflectionBridge.remapFieldName(T34aFabricCustomBlockEntitySub.class, "f_58857_"),
                    "remapFieldName must walk live superclass hierarchy for Fabric/runtime subclasses");
        } finally {
            ArtynisReflectionBridge.init(prevMapper);
        }
    }

    /**
     * Defect T34A-7:
     * ArtynisPatchInstaller#evictStaleClassInfoHierarchy calls ClassInfo.forName(target) before
     * checking latestBytesByDot and leaves evicted ClassInfo instances inside MixinInfo.targetClasses.
     */
    @Test
    @SuppressWarnings("unchecked")
    void test_t34a_7_evictStaleClassInfoPrefersLatestBytesAndUpdatesMixinInfoTargetClasses() throws Exception {
        Field cacheField = ClassInfo.class.getDeclaredField("cache");
        cacheField.setAccessible(true);
        Map<String, ClassInfo> cache = (Map<String, ClassInfo>) cacheField.get(null);
        Field mixinsField = ClassInfo.class.getDeclaredField("mixins");
        mixinsField.setAccessible(true);
        Constructor<ClassInfo> ciCtor = ClassInfo.class.getDeclaredConstructor(ClassNode.class);
        ciCtor.setAccessible(true);

        String targetInter = "java/util/ArrayList";
        String customTarget = "com/t34a/d7/EvictSuperTarget";
        String customTargetDot = customTarget.replace('/', '.');
        ClassNode oldCn = new ClassNode();
        oldCn.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, customTarget, null, targetInter, null);
        ClassInfo oldInfo = ciCtor.newInstance(oldCn);

        Class<?> mixinInfoCls = Class.forName("org.spongepowered.asm.mixin.transformer.MixinInfo");
        Field targetClassesField = mixinInfoCls.getDeclaredField("targetClasses");
        targetClassesField.setAccessible(true);
        Object dummyMixinInfo = getUnsafe().allocateInstance(mixinInfoCls);
        List<ClassInfo> targetClassesList = new ArrayList<>();
        targetClassesList.add(oldInfo);
        targetClassesField.set(dummyMixinInfo, targetClassesList);

        ((Set<Object>) mixinsField.get(oldInfo)).add(dummyMixinInfo);
        cache.put(customTarget, oldInfo);

        byte[] updatedBytes = buildSimpleMethodClass(customTarget, "java/lang/Object", "ping", "()I", 1);
        try {
            ArtynisPatchInstaller.evictStaleClassInfoHierarchy(
                    Set.of(customTarget),
                    Map.of(customTargetDot, updatedBytes),
                    true
            );
            ClassInfo refreshed = cache.get(customTarget);
            assertNotNull(refreshed, "Refreshed ClassInfo must be populated from latestBytesByDot");
            assertNotSame(oldInfo, refreshed, "Stale ClassInfo instance must be replaced");
            assertEquals("java/lang/Object", refreshed.getSuperName());
            assertSame(refreshed, targetClassesList.get(0),
                    "MixinInfo.targetClasses must have stale ClassInfo reference replaced with refreshed ClassInfo");
        } finally {
            cache.remove(customTarget);
        }
    }

    // ==================== Bytecode Helpers ====================

    private record FieldSpec(int access, String name, String desc) {}

    private record MethodSpec(int access, String name, String desc, int constRet) {}

    private static byte[] buildSimpleMethodClass(String internalName, String superName, String mName, String mDesc, int retVal) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internalName, null, superName, null);
        MethodVisitor init = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, superName, "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(1, 1);
        init.visitEnd();

        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, mName, mDesc, null, null);
        mv.visitCode();
        mv.visitIntInsn(Opcodes.BIPUSH, retVal);
        mv.visitInsn(Opcodes.IRETURN);
        mv.visitMaxs(1, 1);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildClassWithCustomMembers(
            String internalName,
            String superName,
            int classAccess,
            List<FieldSpec> fields,
            List<MethodSpec> methods
    ) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, classAccess, internalName, null, superName, null);
        for (FieldSpec fs : fields) {
            cw.visitField(fs.access(), fs.name(), fs.desc(), null, null).visitEnd();
        }
        for (MethodSpec ms : methods) {
            MethodVisitor mv = cw.visitMethod(ms.access(), ms.name(), ms.desc(), null, null);
            mv.visitCode();
            if ("<init>".equals(ms.name())) {
                mv.visitVarInsn(Opcodes.ALOAD, 0);
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, superName, "<init>", "()V", false);
                mv.visitInsn(Opcodes.RETURN);
                mv.visitMaxs(1, 2);
            } else {
                mv.visitIntInsn(Opcodes.BIPUSH, ms.constRet());
                mv.visitInsn(Opcodes.IRETURN);
                mv.visitMaxs(1, 1);
            }
            mv.visitEnd();
        }
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildVanillaBucketDelegateTarget(String internalName, boolean forgeDelegate) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internalName, null, "java/lang/Object", null);

        MethodVisitor init = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(1, 1);
        init.visitEnd();

        MethodVisitor sound = cw.visitMethod(Opcodes.ACC_PROTECTED, "playSound", "(I)V", null, null);
        sound.visitCode();
        sound.visitInsn(Opcodes.RETURN);
        sound.visitMaxs(0, 2);
        sound.visitEnd();

        if (!forgeDelegate) {
            MethodVisitor m1 = cw.visitMethod(Opcodes.ACC_PUBLIC, "empty", "(I)Z", null, null);
            m1.visitCode();
            m1.visitVarInsn(Opcodes.ALOAD, 0);
            m1.visitVarInsn(Opcodes.ILOAD, 1);
            m1.visitMethodInsn(Opcodes.INVOKEVIRTUAL, internalName, "playSound", "(I)V", false);
            m1.visitInsn(Opcodes.ICONST_1);
            m1.visitInsn(Opcodes.IRETURN);
            m1.visitMaxs(2, 2);
            m1.visitEnd();
        } else {
            MethodVisitor m1 = cw.visitMethod(Opcodes.ACC_PUBLIC, "empty", "(I)Z", null, null);
            m1.visitCode();
            m1.visitVarInsn(Opcodes.ALOAD, 0);
            m1.visitVarInsn(Opcodes.ILOAD, 1);
            m1.visitInsn(Opcodes.ACONST_NULL);
            m1.visitMethodInsn(Opcodes.INVOKEVIRTUAL, internalName, "empty", "(ILjava/lang/Object;)Z", false);
            m1.visitInsn(Opcodes.IRETURN);
            m1.visitMaxs(3, 2);
            m1.visitEnd();

            MethodVisitor m2 = cw.visitMethod(Opcodes.ACC_PUBLIC, "empty", "(ILjava/lang/Object;)Z", null, null);
            m2.visitCode();
            m2.visitVarInsn(Opcodes.ALOAD, 0);
            m2.visitVarInsn(Opcodes.ILOAD, 1);
            m2.visitMethodInsn(Opcodes.INVOKEVIRTUAL, internalName, "playSound", "(I)V", false);
            m2.visitInsn(Opcodes.ICONST_1);
            m2.visitInsn(Opcodes.IRETURN);
            m2.visitMaxs(2, 3);
            m2.visitEnd();
        }
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildGroupBucketMixin(String mixinInternal, String targetInternal) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_SUPER,
                mixinInternal, null, "java/lang/Object", null);
        AnnotationVisitor av = cw.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);
        AnnotationVisitor arr = av.visitArray("value");
        arr.visit(null, Type.getObjectType(targetInternal));
        arr.visitEnd();
        av.visit("remap", Boolean.FALSE);
        av.visitEnd();

        // Primary handler with @Group + @Dynamic + @Inject
        MethodVisitor m1 = cw.visitMethod(
                Opcodes.ACC_PRIVATE,
                "primaryHook",
                "(ILorg/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable;)V",
                null,
                null
        );
        AnnotationVisitor g1 = m1.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Group;", false);
        g1.visit("name", "g");
        g1.visit("min", 1);
        g1.visit("max", 1);
        g1.visitEnd();
        AnnotationVisitor dyn = m1.visitAnnotation("Lorg/spongepowered/asm/mixin/Dynamic;", false);
        dyn.visit("value", "t34aDynamic");
        dyn.visitEnd();
        AnnotationVisitor inj1 = m1.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        AnnotationVisitor mArr1 = inj1.visitArray("method");
        mArr1.visit(null, "empty(I)Z");
        mArr1.visitEnd();
        AnnotationVisitor atArr1 = inj1.visitArray("at");
        AnnotationVisitor at1 = atArr1.visitAnnotation(null, "Lorg/spongepowered/asm/mixin/injection/At;");
        at1.visit("value", "INVOKE");
        at1.visit("target", "L" + targetInternal + ";playSound(I)V");
        at1.visitEnd();
        atArr1.visitEnd();
        inj1.visitEnd();
        m1.visitCode();
        m1.visitInsn(Opcodes.RETURN);
        m1.visitMaxs(0, 3);
        m1.visitEnd();

        // Backup sibling handler in same @Group targeting an absent legacy hook
        MethodVisitor m2 = cw.visitMethod(
                Opcodes.ACC_PRIVATE,
                "backupHook",
                "(ILorg/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable;)V",
                null,
                null
        );
        AnnotationVisitor g2 = m2.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Group;", false);
        g2.visit("name", "g");
        g2.visit("min", 1);
        g2.visit("max", 1);
        g2.visitEnd();
        AnnotationVisitor inj2 = m2.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        AnnotationVisitor mArr2 = inj2.visitArray("method");
        mArr2.visit(null, "empty(I)Z");
        mArr2.visitEnd();
        AnnotationVisitor atArr2 = inj2.visitArray("at");
        AnnotationVisitor at2 = atArr2.visitAnnotation(null, "Lorg/spongepowered/asm/mixin/injection/At;");
        at2.visit("value", "INVOKE");
        at2.visit("target", "L" + targetInternal + ";absentLegacyCall(I)V");
        at2.visitEnd();
        atArr2.visitEnd();
        inj2.visitEnd();
        m2.visitCode();
        m2.visitInsn(Opcodes.RETURN);
        m2.visitMaxs(0, 3);
        m2.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildSingleModifyVarMixin(
            String mixinInternal,
            String targetInternal,
            String callbackName,
            String targetMethod
    ) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_SUPER,
                mixinInternal, null, "java/lang/Object", null);
        AnnotationVisitor av = cw.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);
        AnnotationVisitor arr = av.visitArray("value");
        arr.visit(null, Type.getObjectType(targetInternal));
        arr.visitEnd();
        av.visit("remap", Boolean.FALSE);
        av.visitEnd();

        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PRIVATE, callbackName, "(I)I", null, null);
        AnnotationVisitor inj = mv.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/ModifyVariable;", true);
        AnnotationVisitor mArr = inj.visitArray("method");
        mArr.visit(null, targetMethod);
        mArr.visitEnd();
        AnnotationVisitor at = inj.visitAnnotation("at", "Lorg/spongepowered/asm/mixin/injection/At;");
        at.visit("value", "STORE");
        at.visitEnd();
        inj.visitEnd();
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ILOAD, 1);
        mv.visitInsn(Opcodes.IRETURN);
        mv.visitMaxs(1, 2);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }
}
