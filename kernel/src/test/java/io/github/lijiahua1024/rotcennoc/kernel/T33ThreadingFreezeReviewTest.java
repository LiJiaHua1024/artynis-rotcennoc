package io.github.lijiahua1024.rotcennoc.kernel;

import com.electronwill.nightconfig.core.Config;
import com.sun.net.httpserver.HttpServer;
import cpw.mods.jarhandling.SecureJar;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.AdaptModels;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.ArtynisAdaptRuntime;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.MixinAutoAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.VanillaFallbackManager;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatHooks;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisCollisionDispatch;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisD32Bridge;
import io.github.lijiahua1024.rotcennoc.kernel.cache.CacheStamp;
import io.github.lijiahua1024.rotcennoc.kernel.cache.PlayerCacheProvisioner;
import io.github.lijiahua1024.rotcennoc.kernel.compat.CompatManager;
import io.github.lijiahua1024.rotcennoc.kernel.fml.ArtynisFmlBootstrap;
import io.github.lijiahua1024.rotcennoc.kernel.fml.ZipSecureJar;
import io.github.lijiahua1024.rotcennoc.kernel.patch.EventSubclassApplier;
import io.github.lijiahua1024.rotcennoc.kernel.patch.FmlBytecodeTransforms;
import io.github.lijiahua1024.rotcennoc.kernel.patch.SafeClassWriter;
import io.github.lijiahua1024.rotcennoc.kernel.remap.ArtynisReflectionBridge;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SyntheticLambdaResolver;
import net.fabricmc.api.EnvType;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.ModLoadingPhase;
import net.minecraftforge.fml.ModStateManager;
import net.minecraftforge.fml.loading.FMLLoader;
import net.minecraftforge.fml.loading.JarVersionLookupHandler;
import net.minecraftforge.fml.loading.LanguageLoadingProvider;
import net.minecraftforge.fml.loading.LoadingModList;
import net.minecraftforge.fml.loading.moddiscovery.BackgroundScanHandler;
import net.minecraftforge.fml.loading.moddiscovery.ModFile;
import net.minecraftforge.fml.loading.moddiscovery.ModFileInfo;
import net.minecraftforge.fml.loading.moddiscovery.NightConfigWrapper;
import net.minecraftforge.forgespi.language.IConfigurable;
import net.minecraftforge.forgespi.language.ModFileScanData;
import net.minecraftforge.forgespi.locating.IModFile;
import net.minecraftforge.forgespi.locating.IModProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.LocalVariableNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.extensibility.IMixinConfig;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;
import org.spongepowered.asm.mixin.transformer.ext.IExtensionRegistry;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.lang.invoke.MethodType;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Task 33 second-round pre-freeze kernel concurrency review suite ({@code threading} direction).
 * Contains reproducible multi-threaded defect tests ({@code t33_threading_d1..d5}) and active
 * multi-threaded stress harnesses for audited clean concurrency paths ({@code t33_threading_clean_c1..c4}).
 * Zero third-party mod names or identifiers.
 */
final class T33ThreadingFreezeReviewTest {

    @BeforeAll
    static void initMixinBootstrapForUnitTests() throws Exception {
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
            ClassLoader cl = T33ThreadingFreezeReviewTest.class.getClassLoader();
            Object proxyLauncher = Proxy.newProxyInstance(cl, new Class<?>[]{flItf}, (proxy, method, args) -> {
                String mname = method.getName();
                if ("getEnvironmentType".equals(mname)) return EnvType.CLIENT;
                if ("getTargetClassLoader".equals(mname)) return cl;
                if ("getClassByteArray".equals(mname) && args != null && args.length >= 1 && args[0] instanceof String cname) {
                    String res = cname.replace('.', '/') + ".class";
                    try (InputStream is = cl.getResourceAsStream(res)) {
                        return is != null ? is.readAllBytes() : null;
                    }
                }
                if ("getClassPath".equals(mname)) return List.of();
                if (method.getReturnType() == boolean.class) return false;
                if (method.getReturnType() == int.class) return 0;
                return null;
            });
            Method setLauncher = flb.getDeclaredMethod("setLauncher", flItf);
            setLauncher.setAccessible(true);
            setLauncher.invoke(null, proxyLauncher);
        }
        org.spongepowered.asm.launch.MixinBootstrap.init();
    }

    @AfterEach
    void resetTestGlobals() {
        CompatHooks.clearForTest();
        ArtynisAdaptRuntime.resetTraceForTest();
        ArtynisMixinErrorHandler.clearRecorded();
        ArtynisMixinErrorHandler.clearForgeRegistrationsForTest();
        VanillaFallbackManager.clearActiveForTest();
    }

    // =========================================================================
    // Defect D1: SyntheticLambdaResolver concurrent MethodNode.accept mutates
    //            shared cached LabelNode / Label.info and splices InsnLists
    // =========================================================================

    @Test
    void t33_threading_d1_syntheticLambdaResolverConcurrentAcceptCorruptsSharedLabels(@TempDir Path tempDir)
            throws Exception {
        SrgToIntermediaryMapper mapper = createSyntheticMapper(tempDir);
        Remapper baseRemapper = mapper.createRemapper();

        Handle lmf = new Handle(
                Opcodes.H_INVOKESTATIC,
                "java/lang/invoke/LambdaMetafactory",
                "metafactory",
                "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;"
                        + "Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;"
                        + "Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;",
                false
        );

        String mojOwner = "net/minecraft/world/entity/LivingEntity";
        String interOwner = "net/minecraft/class_1309";

        ClassNode forgeSrg = new ClassNode();
        forgeSrg.version = Opcodes.V17;
        forgeSrg.name = mojOwner;
        forgeSrg.superName = "java/lang/Object";

        MethodNode srgEnclosing = new MethodNode(Opcodes.ACC_PUBLIC, "m_6469_", "(I)V", null, null);
        srgEnclosing.instructions.add(new InvokeDynamicInsnNode(
                "accept",
                "()Ljava/util/function/IntConsumer;",
                lmf,
                Type.getMethodType("(I)V"),
                new Handle(Opcodes.H_INVOKESTATIC, mojOwner, "lambda$work$0", "(I)V", false),
                Type.getMethodType("(I)V")
        ));
        srgEnclosing.instructions.add(new InvokeDynamicInsnNode(
                "accept",
                "()Ljava/util/function/IntConsumer;",
                lmf,
                Type.getMethodType("(I)V"),
                new Handle(Opcodes.H_INVOKESTATIC, mojOwner, "lambda$work$1", "(I)V", false),
                Type.getMethodType("(I)V")
        ));
        srgEnclosing.instructions.add(new InsnNode(Opcodes.RETURN));
        forgeSrg.methods.add(srgEnclosing);

        MethodNode forgeLam0 = new MethodNode(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC,
                "lambda$work$0", "(I)V", null, null
        );
        forgeLam0.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, mojOwner, "m_1002_", "()V", false));
        forgeLam0.instructions.add(new InsnNode(Opcodes.RETURN));
        forgeSrg.methods.add(forgeLam0);

        MethodNode forgeLam1 = new MethodNode(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC,
                "lambda$work$1", "(I)V", null, null
        );
        LabelNode l0 = new LabelNode();
        LabelNode l1 = new LabelNode();
        forgeLam1.instructions.add(l0);
        forgeLam1.instructions.add(new LineNumberNode(10, l0));
        forgeLam1.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, mojOwner, "m_1001_", "()V", false));
        forgeLam1.instructions.add(l1);
        forgeLam1.instructions.add(new LineNumberNode(11, l1));
        forgeLam1.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, mojOwner, "m_1003_", "()V", false));
        forgeLam1.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, mojOwner, "m_1003_", "()V", false));
        forgeLam1.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, mojOwner, "m_1003_", "()V", false));
        forgeLam1.instructions.add(new InsnNode(Opcodes.RETURN));
        forgeSrg.methods.add(forgeLam1);

        ClassNode targetInter = new ClassNode();
        targetInter.version = Opcodes.V17;
        targetInter.name = interOwner;
        targetInter.superName = "java/lang/Object";

        MethodNode interEnclosing = new MethodNode(Opcodes.ACC_PUBLIC, "method_5643", "(I)V", null, null);
        interEnclosing.instructions.add(new InvokeDynamicInsnNode(
                "accept",
                "()Ljava/util/function/IntConsumer;",
                lmf,
                Type.getMethodType("(I)V"),
                new Handle(Opcodes.H_INVOKESTATIC, interOwner, "method_9001", "(I)V", false),
                Type.getMethodType("(I)V")
        ));
        interEnclosing.instructions.add(new InvokeDynamicInsnNode(
                "accept",
                "()Ljava/util/function/IntConsumer;",
                lmf,
                Type.getMethodType("(I)V"),
                new Handle(Opcodes.H_INVOKESTATIC, interOwner, "method_9002", "(I)V", false),
                Type.getMethodType("(I)V")
        ));
        interEnclosing.instructions.add(new InsnNode(Opcodes.RETURN));
        targetInter.methods.add(interEnclosing);

        // Candidate 0 (method_9001): wrong match {method_1001:1, method_1002:1}
        MethodNode interCand0 = new MethodNode(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC,
                "method_9001", "(I)V", null, null
        );
        interCand0.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, interOwner, "method_1001", "()V", false));
        interCand0.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, interOwner, "method_1002", "()V", false));
        interCand0.instructions.add(new InsnNode(Opcodes.RETURN));
        targetInter.methods.add(interCand0);

        // Candidate 1 (method_9002): true match {method_1001:1, method_1003:3}
        MethodNode interCand1 = new MethodNode(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC,
                "method_9002", "(I)V", null, null
        );
        interCand1.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, interOwner, "method_1001", "()V", false));
        interCand1.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, interOwner, "method_1003", "()V", false));
        interCand1.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, interOwner, "method_1003", "()V", false));
        interCand1.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, interOwner, "method_1003", "()V", false));
        interCand1.instructions.add(new InsnNode(Opcodes.RETURN));
        targetInter.methods.add(interCand1);

        CountDownLatch bothStarted = new CountDownLatch(2);
        CountDownLatch t1AtFirstM1003 = new CountDownLatch(1);
        CountDownLatch t2AtFirstM1003 = new CountDownLatch(1);
        CountDownLatch t1Done = new CountDownLatch(1);
        AtomicBoolean t1Hooked = new AtomicBoolean(false);
        AtomicBoolean t2HookedM1001 = new AtomicBoolean(false);
        AtomicBoolean t2HookedM1003 = new AtomicBoolean(false);

        Remapper coordinatingRemapper = new Remapper() {
            @Override
            public String map(String internalName) {
                return baseRemapper.map(internalName);
            }

            @Override
            public String mapMethodName(String owner, String name, String descriptor) {
                String tName = Thread.currentThread().getName();
                if ("t33-d1-t1".equals(tName) && "m_1003_".equals(name) && t1Hooked.compareAndSet(false, true)) {
                    t1AtFirstM1003.countDown();
                    awaitQuietly(t2AtFirstM1003, 250);
                } else if ("t33-d1-t2".equals(tName)) {
                    if ("m_1001_".equals(name) && t2HookedM1001.compareAndSet(false, true)) {
                        awaitQuietly(t1AtFirstM1003, 250);
                    } else if ("m_1003_".equals(name) && t2HookedM1003.compareAndSet(false, true)) {
                        t2AtFirstM1003.countDown();
                        awaitQuietly(t1Done, 250);
                    }
                }
                return baseRemapper.mapMethodName(owner, name, descriptor);
            }

            @Override
            public String mapFieldName(String owner, String name, String descriptor) {
                return baseRemapper.mapFieldName(owner, name, descriptor);
            }
        };

        byte[] forgeBytes = toBytesNoFrames(forgeSrg);
        byte[] targetBytes = toBytesNoFrames(targetInter);

        SyntheticLambdaResolver resolver = new SyntheticLambdaResolver(
                mapper,
                coordinatingRemapper,
                moj -> mojOwner.equals(moj) ? fromBytes(forgeBytes) : null,
                inter -> interOwner.equals(inter) ? fromBytes(targetBytes) : null
        );

        CompletableFuture<String> f1 = new CompletableFuture<>();
        CompletableFuture<String> f2 = new CompletableFuture<>();

        Thread t1 = new Thread(() -> {
            try {
                bothStarted.countDown();
                awaitQuietly(bothStarted, 500);
                f1.complete(resolver.resolve(mojOwner, "lambda$work$1", "(I)V"));
            } catch (Throwable t) {
                f1.completeExceptionally(t);
            } finally {
                t1Done.countDown();
            }
        }, "t33-d1-t1");

        Thread t2 = new Thread(() -> {
            try {
                bothStarted.countDown();
                awaitQuietly(bothStarted, 500);
                f2.complete(resolver.resolve(mojOwner, "lambda$work$1", "(I)V"));
            } catch (Throwable t) {
                f2.completeExceptionally(t);
            }
        }, "t33-d1-t2");

        t1.start();
        t2.start();
        t1.join(5000);
        t2.join(5000);

        assertEquals("method_9002", f1.get(2, TimeUnit.SECONDS),
                "Concurrent SyntheticLambdaResolver#resolve corrupted shared LabelNode/InsnList on thread 1");
        assertEquals("method_9002", f2.get(2, TimeUnit.SECONDS),
                "Concurrent SyntheticLambdaResolver#resolve corrupted shared LabelNode/InsnList on thread 2");
    }

    // =========================================================================
    // Defect D2: ArtynisFmlBootstrap.LazyOnDemandScanFuture join()/getNow() hang
    //            and duplicate concurrent compileContent() via startBackgroundScan
    // =========================================================================

    @Test
    @SuppressWarnings("unchecked")
    void t33_threading_d2_lazyOnDemandScanFutureJoinAndBackgroundRescanRace(@TempDir Path tempDir)
            throws Exception {
        Field fFinalized = ArtynisFmlBootstrap.class.getDeclaredField("finalized");
        Field fBgStarted = ArtynisFmlBootstrap.class.getDeclaredField("backgroundScanStarted");
        Field fPendingList = ArtynisFmlBootstrap.class.getDeclaredField("pendingScanModList");
        Field fPendingFiles = ArtynisFmlBootstrap.class.getDeclaredField("pendingScanModFiles");
        Field fFmlModList = FMLLoader.class.getDeclaredField("loadingModList");
        Field fLmlInstance = LoadingModList.class.getDeclaredField("INSTANCE");
        Field fFutureScan = ModFile.class.getDeclaredField("futureScanResult");

        fFinalized.setAccessible(true);
        fBgStarted.setAccessible(true);
        fPendingList.setAccessible(true);
        fPendingFiles.setAccessible(true);
        fFmlModList.setAccessible(true);
        fLmlInstance.setAccessible(true);
        fFutureScan.setAccessible(true);

        boolean origFinalized = fFinalized.getBoolean(null);
        boolean origBgStarted = fBgStarted.getBoolean(null);
        Object origPendingList = fPendingList.get(null);
        Object origPendingFiles = fPendingFiles.get(null);
        Object origFmlModList = fFmlModList.get(null);
        Object origLmlInstance = fLmlInstance.get(null);
        BackgroundScanHandler origBgHandler = FMLLoader.backgroundScanHandler;

        Path jarAPath = createEmptyJar(tempDir.resolve("t33_scan_a.jar"));
        Path jarBPath = createEmptyJar(tempDir.resolve("t33_scan_b.jar"));
        Path jarCPath = createEmptyJar(tempDir.resolve("t33_scan_c.jar"));
        ZipSecureJar sjA = ZipSecureJar.from(jarAPath, "t33_scan_a");
        ZipSecureJar sjB = ZipSecureJar.from(jarBPath, "t33_scan_b");
        ZipSecureJar sjC = ZipSecureJar.from(jarCPath, "t33_scan_c");

        ExecutorService joinPool = Executors.newSingleThreadExecutor();
        try {
            if (FMLLoader.versionInfo() == null) {
                Map<String, Object> versionArgs = Map.of(
                        "forgeVersion", "47.4.32",
                        "fmlVersion", "47.4.32",
                        "mcVersion", "1.20.1",
                        "mcpVersion", "20230612.114412",
                        "forgeGroup", "net.minecraftforge",
                        "launchTarget", "forgeserver"
                );
                FMLLoader.initForArtynis(Dist.DEDICATED_SERVER, tempDir, versionArgs, null, null);
            }
            fFinalized.setBoolean(null, false);
            fBgStarted.setBoolean(null, false);
            fPendingList.set(null, null);
            fPendingFiles.set(null, null);

            AtomicInteger callsA = new AtomicInteger();
            AtomicInteger callsB = new AtomicInteger();
            AtomicInteger callsC = new AtomicInteger();

            ModFile modA = createCountingModFile(sjA, "t33_threading_moda", callsA);
            ModFile modB = createCountingModFile(sjB, "t33_threading_modb", callsB);
            ModFile modC = createCountingModFile(sjC, "t33_threading_modc", callsC);

            ArtynisFmlBootstrap.finalizeWithModFiles(List.of(modA, modB, modC), List.of());

            // 1. LazyOnDemandScanFuture must honor join() and getNow() without hanging or returning fallback
            CompletableFuture<ModFileScanData> futureA =
                    (CompletableFuture<ModFileScanData>) fFutureScan.get(modA);
            assertNotNull(futureA, "ModFile futureScanResult must be attached by finalizeWithModFiles");

            Future<ModFileScanData> joinedA = joinPool.submit(futureA::join);
            ModFileScanData dataA;
            try {
                dataA = joinedA.get(1500, TimeUnit.MILLISECONDS);
            } catch (TimeoutException te) {
                joinedA.cancel(true);
                fail("LazyOnDemandScanFuture#join() hung instead of executing on-demand scan on caller thread");
                return;
            }
            assertNotNull(dataA, "LazyOnDemandScanFuture#join() must return non-null ModFileScanData");
            assertEquals(1, callsA.get(), "modA compileContent() must run once on join()");

            CompletableFuture<ModFileScanData> futureB =
                    (CompletableFuture<ModFileScanData>) fFutureScan.get(modB);
            assertNotNull(futureB);
            ModFileScanData sentinel = new ModFileScanData();
            ModFileScanData dataB = futureB.getNow(sentinel);
            assertNotNull(dataB);
            assertNotSame(sentinel, dataB, "LazyOnDemandScanFuture#getNow must trigger on-demand scan");
            assertEquals(1, callsB.get(), "modB compileContent() must run once on getNow()");

            // 2. startBackgroundScan() must NOT re-run compileContent() on already-scanned modA/modB,
            //    while still scanning untouched modC exactly once.
            ArtynisFmlBootstrap.startBackgroundScan();
            assertNotNull(FMLLoader.backgroundScanHandler, "FMLLoader.backgroundScanHandler must be installed");
            FMLLoader.backgroundScanHandler.waitForScanToComplete(() -> {});

            assertEquals(1, callsA.get(),
                    "startBackgroundScan() must not trigger duplicate compileContent() on already-scanned modA");
            assertEquals(1, callsB.get(),
                    "startBackgroundScan() must not trigger duplicate compileContent() on already-scanned modB");
            assertEquals(1, callsC.get(),
                    "startBackgroundScan() must scan previously unscanned modC exactly once");
            assertNotNull(modA.getScanResult());
            assertNotNull(modB.getScanResult());
            assertNotNull(modC.getScanResult());
        } finally {
            joinPool.shutdownNow();
            if (FMLLoader.backgroundScanHandler != null && FMLLoader.backgroundScanHandler != origBgHandler) {
                try {
                    FMLLoader.backgroundScanHandler.waitForScanToComplete(() -> {});
                } catch (Throwable ignored) {
                }
            }
            FMLLoader.backgroundScanHandler = origBgHandler;
            fFinalized.setBoolean(null, origFinalized);
            fBgStarted.setBoolean(null, origBgStarted);
            fPendingList.set(null, origPendingList);
            fPendingFiles.set(null, origPendingFiles);
            fFmlModList.set(null, origFmlModList);
            fLmlInstance.set(null, origLmlInstance);
            sjA.close();
            sjB.close();
            sjC.close();
        }
    }

    // =========================================================================
    // Defect D3: MixinAutoAdapter unsynchronized inBatchPass drops concurrent
    //            reactive fallback reconciliations leaving stale Forge @At
    // =========================================================================

    public static final class StubProcessorList {
        public final List<IMixinConfig> pendingConfigs = List.of();
        public final List<IMixinConfig> configs;

        StubProcessorList(List<IMixinConfig> configs) {
            this.configs = configs;
        }
    }

    public static final class StubTransformerWithConfigs implements IMixinTransformer {
        public final StubProcessorList processor;

        StubTransformerWithConfigs(List<IMixinConfig> configs) {
            this.processor = new StubProcessorList(configs);
        }

        @Override public void audit(MixinEnvironment environment) {}
        @Override public List<String> reload(String mixinClass, ClassNode classNode) { return List.of(); }
        @Override public boolean computeFramesForClass(MixinEnvironment env, String name, ClassNode cn) { return false; }
        @Override public byte[] transformClassBytes(String name, String transformedName, byte[] basicClass) { return basicClass; }
        @Override public byte[] transformClass(MixinEnvironment env, String name, byte[] bytes) { return bytes; }
        @Override public boolean transformClass(MixinEnvironment env, String name, ClassNode cn) { return false; }
        @Override public boolean couldTransformClass(MixinEnvironment env, String name) { return false; }
        @Override public byte[] generateClass(MixinEnvironment env, String name) { return new byte[0]; }
        @Override public boolean generateClass(MixinEnvironment env, String name, ClassNode cn) { return false; }
        @Override public IExtensionRegistry getExtensions() { return null; }
    }

    @Test
    void t33_threading_d3_mixinAutoAdapterConcurrentBatchPassDropsReactiveFallbackReconcile()
            throws Exception {
        String target = "net/minecraft/class_1472";
        String desc = "(Lnet/minecraft/class_1799;)Z";

        ClassNode vcn = makeClass(target);
        ClassNode fcn = makeClass(target);

        for (int i = 0; i < 5; i++) {
            String mName = "t33_m" + i;
            MethodNode vmn = new MethodNode(Opcodes.ACC_PUBLIC, mName, desc, null, null);
            if (i == 0) {
                vmn.instructions.add(new MethodInsnNode(
                        Opcodes.INVOKESTATIC, "net/minecraft/class_1799", "t33_vanishedVoidHook", "()V", false
                ));
            }
            vmn.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
            vmn.instructions.add(new FieldInsnNode(
                    Opcodes.GETSTATIC, "net/minecraft/class_1802", "field_8868", "Lnet/minecraft/class_1792;"
            ));
            vmn.instructions.add(new MethodInsnNode(
                    Opcodes.INVOKEVIRTUAL, "net/minecraft/class_1799", "method_31574", "(Lnet/minecraft/class_1792;)Z", false
            ));
            vmn.instructions.add(new InsnNode(Opcodes.IRETURN));
            vcn.methods.add(vmn);

            MethodNode fmn = new MethodNode(Opcodes.ACC_PUBLIC, mName, desc, null, null);
            fmn.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
            fmn.instructions.add(new FieldInsnNode(
                    Opcodes.GETSTATIC, "net/minecraftforge/common/ToolActions", "SHEARS_HARVEST",
                    "Lnet/minecraftforge/common/ToolAction;"
            ));
            fmn.instructions.add(new MethodInsnNode(
                    Opcodes.INVOKEVIRTUAL, "net/minecraft/class_1799", "canPerformAction",
                    "(Lnet/minecraftforge/common/ToolAction;)Z", false
            ));
            fmn.instructions.add(new InsnNode(Opcodes.IRETURN));
            fcn.methods.add(fmn);
        }

        Map<String, byte[]> resources = new ConcurrentHashMap<>();
        String cfgName = "t33_threading_d3.mixins.json";
        String pkg = "io.github.lijiahua1024.rotcennoc.kernel.t33.d3";
        String pkgInternal = pkg.replace('.', '/');

        List<String> mixinSimpleNames = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            String simple = "MixinAdaptM" + i;
            mixinSimpleNames.add(simple);
            ClassNode mcn = makeMixinClass(pkgInternal + "/" + simple, target);
            MethodNode h = new MethodNode(Opcodes.ACC_PRIVATE, "wrapCheck" + i, "(Z)Z", null, null);
            h.instructions.add(new VarInsnNode(Opcodes.ILOAD, 1));
            h.instructions.add(new InsnNode(Opcodes.IRETURN));
            AnnotationNode mev = new AnnotationNode(Opcodes.ASM9, AdaptModels.ME_MODIFY_EXPR_DESC);
            AdaptModels.setAnnValue(mev, "method", Collections.singletonList("t33_m" + i + desc));
            AdaptModels.setAnnValue(mev, "at", Collections.singletonList(
                    makeAt("INVOKE", "Lnet/minecraft/class_1799;method_31574(Lnet/minecraft/class_1792;)Z", null)
            ));
            h.visibleAnnotations = new ArrayList<>(List.of(mev));
            mcn.methods.add(h);
            resources.put(pkgInternal + "/" + simple + ".class", toBytesNoFrames(mcn));
        }

        // Unadaptable mixin on t33_m0 triggering PRE_MIXIN fallback on t33_m0 so reconcileAdaptedWithFallbacks enters
        String unadaptSimple = "MixinForceFallbackM0";
        mixinSimpleNames.add(unadaptSimple);
        ClassNode ucn = makeMixinClass(pkgInternal + "/" + unadaptSimple, target);
        MethodNode uh = new MethodNode(Opcodes.ACC_PRIVATE, "redirectVanished", "()V", null, null);
        uh.instructions.add(new InsnNode(Opcodes.RETURN));
        AnnotationNode red = new AnnotationNode(Opcodes.ASM9, AdaptModels.REDIRECT_DESC);
        AdaptModels.setAnnValue(red, "method", Collections.singletonList("t33_m0" + desc));
        AdaptModels.setAnnValue(red, "at", makeAt("INVOKE", "Lnet/minecraft/class_1799;t33_vanishedVoidHook()V", null));
        uh.visibleAnnotations = new ArrayList<>(List.of(red));
        ucn.methods.add(uh);
        resources.put(pkgInternal + "/" + unadaptSimple + ".class", toBytesNoFrames(ucn));

        StringBuilder mixinsJsonArr = new StringBuilder("[");
        for (int i = 0; i < mixinSimpleNames.size(); i++) {
            if (i > 0) mixinsJsonArr.append(',');
            mixinsJsonArr.append('"').append(mixinSimpleNames.get(i)).append('"');
        }
        mixinsJsonArr.append(']');
        String cfgJson = "{\"required\":true,\"package\":\"" + pkg + "\",\"mixins\":" + mixinsJsonArr + "}";
        resources.put(cfgName, cfgJson.getBytes(StandardCharsets.UTF_8));

        ClassLoader memLoader = new ClassLoader(T33ThreadingFreezeReviewTest.class.getClassLoader()) {
            @Override
            public InputStream getResourceAsStream(String name) {
                byte[] b = resources.get(name);
                return b != null ? new ByteArrayInputStream(b) : super.getResourceAsStream(name);
            }
        };

        IMixinConfig stubCfg = (IMixinConfig) Proxy.newProxyInstance(
                IMixinConfig.class.getClassLoader(),
                new Class<?>[]{IMixinConfig.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getName": return cfgName;
                        case "getMixinPackage": return pkg + ".";
                        case "hasDecoration": return Boolean.TRUE.equals("fabric-modId".equals(args[0]));
                        case "getDecoration": return "fabric-modId".equals(args[0]) ? "t33_threading_sample" : null;
                        case "equals": return proxy == args[0];
                        case "hashCode": return System.identityHashCode(proxy);
                        case "toString": return "StubMixinConfig[" + cfgName + "]";
                        default: return null;
                    }
                }
        );

        Map<String, byte[]> vMap = new ConcurrentHashMap<>(Map.of(target, toBytesNoFrames(vcn)));
        ExecutorService reactiveWorker = Executors.newSingleThreadExecutor();
        AtomicBoolean triggerArmed = new AtomicBoolean(true);
        MixinAutoAdapter[] adapterRef = new MixinAutoAdapter[1];

        Map<String, byte[]> patchedMap = new ConcurrentHashMap<>() {
            @Override
            public byte[] remove(Object key) {
                byte[] prev = super.remove(key);
                if (triggerArmed.get() && key instanceof String s && s.startsWith(pkg + ".MixinAdaptM")) {
                    int idx = Integer.parseInt(s.substring((pkg + ".MixinAdaptM").length()));
                    int nextIdx = idx + 1;
                    if (nextIdx < 5 && adapterRef[0] != null) {
                        Future<?> rf = reactiveWorker.submit(() -> adapterRef[0].fallbackManager().revertMethodToVanilla(
                                "REACTIVE",
                                "t33_threading_reactive",
                                pkg + ".ExternalReactiveMixin" + nextIdx,
                                target,
                                "t33_m" + nextIdx + desc,
                                "concurrent reactive fallback during batch reconciliation"
                        ));
                        try {
                            rf.get(2, TimeUnit.SECONDS);
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    }
                }
                return prev;
            }
        };
        patchedMap.put(target.replace('/', '.'), toBytesNoFrames(fcn));

        MixinEnvironment env = MixinEnvironment.getCurrentEnvironment();
        Object prevTransformer = env.getActiveTransformer();
        try {
            env.setActiveTransformer(new StubTransformerWithConfigs(List.of(stubCfg)));
            MixinAutoAdapter adapter = new MixinAutoAdapter(vMap, patchedMap, Map.of(), null, null, null, true);
            adapterRef[0] = adapter;

            adapter.adaptRegisteredConfigs(memLoader, EnvType.CLIENT);
            triggerArmed.set(false);

            for (int i = 0; i < 5; i++) {
                String methodKey = target + "#t33_m" + i + desc;
                assertTrue(adapter.fallbackManager().isMethodReverted(methodKey),
                        "Expected " + methodKey + " to be reverted to vanilla");
                String mixinDot = pkg + ".MixinAdaptM" + i;
                assertFalse(patchedMap.containsKey(mixinDot),
                        "Mixin " + mixinDot + " remained adapted to vanished Forge call site after "
                                + methodKey + " reverted to vanilla");
            }
        } finally {
            reactiveWorker.shutdownNow();
            if (prevTransformer instanceof IMixinTransformer prevMt) {
                env.setActiveTransformer(prevMt);
            } else {
                setFieldValue(env, "transformer", prevTransformer);
            }
        }
    }

    // =========================================================================
    // Defect D4: ArtynisMixinErrorHandler proxy & Sponge cache eviction/reload
    //            lack unified monitor synchronization with IMixinTransformer
    // =========================================================================

    public static final class T33KnotDelegate {
        public IMixinTransformer mixinTransformer;

        T33KnotDelegate(IMixinTransformer mixinTransformer) {
            this.mixinTransformer = mixinTransformer;
        }
    }

    public static final class T33KnotClassLoader extends ClassLoader {
        public final T33KnotDelegate delegate;

        T33KnotClassLoader(IMixinTransformer mixinTransformer) {
            super(T33ThreadingFreezeReviewTest.class.getClassLoader());
            this.delegate = new T33KnotDelegate(mixinTransformer);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void t33_threading_d4_mixinTransformerWrapperAndCacheEvictionLackUnifiedMonitor()
            throws Exception {
        Class<?> localsCls = Class.forName("org.spongepowered.asm.util.Locals");
        Field lvtField = localsCls.getDeclaredField("calculatedLocalVariables");
        lvtField.setAccessible(true);
        Map<String, Object> lvtCache = (Map<String, Object>) lvtField.get(null);

        Method evictMethod = ArtynisPatchInstaller.class.getDeclaredMethod("evictStaleClassInfo", Set.class, Map.class);
        evictMethod.setAccessible(true);

        String evictInternal = "io/github/lijiahua1024/rotcennoc/kernel/t33/d4/EvictTarget";
        String evictLvtKey = evictInternal + ".work()V";

        AtomicInteger activeInTransformer = new AtomicInteger(0);
        AtomicBoolean reloadOverlappedTransform = new AtomicBoolean(false);
        AtomicBoolean lvtMutatedDuringTransform = new AtomicBoolean(false);
        CountDownLatch transformEntered = new CountDownLatch(1);
        CountDownLatch companionsLaunched = new CountDownLatch(2);

        IMixinTransformer rawTransformer = new IMixinTransformer() {
            @Override
            public byte[] transformClassBytes(String name, String transformedName, byte[] basicClass) {
                activeInTransformer.incrementAndGet();
                try {
                    transformEntered.countDown();
                    awaitQuietly(companionsLaunched, 150);
                    try {
                        Thread.sleep(120);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    }
                    if (!lvtCache.containsKey(evictLvtKey)) {
                        lvtMutatedDuringTransform.set(true);
                    }
                    return basicClass;
                } finally {
                    activeInTransformer.decrementAndGet();
                }
            }

            @Override
            public List<String> reload(String mixinClass, ClassNode classNode) {
                int concurrent = activeInTransformer.incrementAndGet();
                try {
                    if (concurrent > 1) {
                        reloadOverlappedTransform.set(true);
                    }
                    return List.of();
                } finally {
                    activeInTransformer.decrementAndGet();
                }
            }

            @Override public void audit(MixinEnvironment environment) {}
            @Override public boolean computeFramesForClass(MixinEnvironment env, String name, ClassNode cn) { return false; }
            @Override public byte[] transformClass(MixinEnvironment env, String name, byte[] bytes) { return bytes; }
            @Override public boolean transformClass(MixinEnvironment env, String name, ClassNode cn) { return false; }
            @Override public boolean couldTransformClass(MixinEnvironment env, String name) { return false; }
            @Override public byte[] generateClass(MixinEnvironment env, String name) { return new byte[0]; }
            @Override public boolean generateClass(MixinEnvironment env, String name, ClassNode cn) { return false; }
            @Override public IExtensionRegistry getExtensions() { return null; }
        };

        T33KnotClassLoader knotLoader = new T33KnotClassLoader(rawTransformer);
        ArtynisMixinErrorHandler.installTransformerWrapper(knotLoader);
        IMixinTransformer wrapped = knotLoader.delegate.mixinTransformer;
        assertTrue(Proxy.isProxyClass(wrapped.getClass()), "Expected IMixinTransformer proxy wrapper");

        MixinEnvironment env = MixinEnvironment.getCurrentEnvironment();
        Object prevActive = env.getActiveTransformer();
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            env.setActiveTransformer(wrapped);
            lvtCache.put(evictLvtKey, List.of());

            byte[] sampleBytes = toBytesNoFrames(makeClass("io/github/lijiahua1024/rotcennoc/kernel/t33/d4/ActiveCls"));

            Future<byte[]> fTransform = pool.submit(() -> wrapped.transformClassBytes(
                    "io.github.lijiahua1024.rotcennoc.kernel.t33.d4.ActiveCls",
                    "io.github.lijiahua1024.rotcennoc.kernel.t33.d4.ActiveCls",
                    sampleBytes
            ));

            assertTrue(transformEntered.await(2, TimeUnit.SECONDS), "transformClassBytes did not start");

            Future<List<String>> fReload = pool.submit(() -> {
                companionsLaunched.countDown();
                return wrapped.reload("io.github.lijiahua1024.rotcennoc.kernel.t33.d4.SampleMixin", new ClassNode());
            });

            Future<Object> fEvict = pool.submit(() -> {
                companionsLaunched.countDown();
                return evictMethod.invoke(null, Set.of(evictInternal), Map.of());
            });

            fTransform.get(5, TimeUnit.SECONDS);
            fReload.get(5, TimeUnit.SECONDS);
            fEvict.get(5, TimeUnit.SECONDS);

            assertFalse(reloadOverlappedTransform.get(),
                    "IMixinTransformer#reload executed concurrently without holding original's monitor during transformClassBytes");
            assertFalse(lvtMutatedDuringTransform.get(),
                    "ArtynisPatchInstaller#evictStaleClassInfo mutated Locals.calculatedLocalVariables concurrently mid-transform");
            assertFalse(lvtCache.containsKey(evictLvtKey),
                    "evictStaleClassInfo must evict target LVT entry once transform completes");
        } finally {
            pool.shutdownNow();
            lvtCache.remove(evictLvtKey);
            if (prevActive instanceof IMixinTransformer prevMt) {
                env.setActiveTransformer(prevMt);
            } else {
                setFieldValue(env, "transformer", prevActive);
            }
        }
    }

    // =========================================================================
    // Defect D5: Fixed shared temp sibling paths in CompatManager, D28 jar writer,
    //            and PlayerCacheProvisioner collide under concurrent threads
    // =========================================================================

    @Test
    void t33_threading_d5_fixedTempSiblingCollisionsInCompatD28AndCacheDownload(@TempDir Path tempDir)
            throws Exception {
        String prevRemappedDir = System.getProperty("artynis.remapped.dir");
        Path remappedDir = tempDir.resolve("remapped");
        Files.createDirectories(remappedDir);
        System.setProperty("artynis.remapped.dir", remappedDir.toString());

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        byte[] payload = new byte[98_304];
        for (int i = 0; i < payload.length; i++) {
            payload[i] = (byte) ((i * 31 + 7) & 0xff);
        }
        server.createContext("/artifact.bin", exchange -> {
            exchange.sendResponseHeaders(200, payload.length);
            try (OutputStream os = exchange.getResponseBody()) {
                int half = payload.length / 2;
                os.write(payload, 0, half);
                os.flush();
                Thread.yield();
                os.write(payload, half, payload.length - half);
            }
        });
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();

        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            // Part A: CompatManager.materializeIsolatedCompatMixinJar concurrent temp-file race
            Path packJar = tempDir.resolve("t33_compat_pack.jar");
            String bigPadding = "x".repeat(65_536);
            try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(packJar))) {
                zos.putNextEntry(new ZipEntry("t33_compat.mixins.json"));
                zos.write(("{\"required\":true,\"package\":\"t33.compat.mixin\","
                        + "\"refmap\":\"t33_compat.refmap.json\",\"mixins\":[\"SampleMixin\"]}")
                        .getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
                zos.putNextEntry(new ZipEntry("t33_compat.refmap.json"));
                zos.write(("{\"mappings\":{\"t33/compat/mixin/SampleMixin\":{\"pad\":\"" + bigPadding + "\"}}}")
                        .getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }

            Method materializeM = CompatManager.class.getDeclaredMethod(
                    "materializeIsolatedCompatMixinJar",
                    String.class, String.class, Path.class, Consumer.class
            );
            materializeM.setAccessible(true);

            final int compatThreads = 8;
            final int compatRounds = 8;
            List<Path> producedJars = Collections.synchronizedList(new ArrayList<>());
            for (int r = 0; r < compatRounds; r++) {
                CyclicBarrier barrier = new CyclicBarrier(compatThreads);
                List<Future<String>> futures = new ArrayList<>();
                for (int t = 0; t < compatThreads; t++) {
                    futures.add(pool.submit(() -> {
                        barrier.await(5, TimeUnit.SECONDS);
                        Consumer<Path> sink = producedJars::add;
                        return (String) materializeM.invoke(
                                null, "t33_threading_adapter", "t33_compat.mixins.json", packJar, sink
                        );
                    }));
                }
                for (Future<String> f : futures) {
                    String isoCfg = f.get(10, TimeUnit.SECONDS);
                    assertNotNull(isoCfg,
                            "Concurrent materializeIsolatedCompatMixinJar returned null due to shared .tmp collision");
                    assertTrue(isoCfg.endsWith(".json"));
                }
            }
            assertFalse(producedJars.isEmpty());
            try (ZipFile zf = new ZipFile(producedJars.get(0).toFile())) {
                assertEquals(2, zf.size(), "Isolated compat mixin jar must contain both config and refmap entries");
            }

            // Part B: PlayerCacheProvisioner.downloadFile concurrent .part temp-file race
            Method downloadM = PlayerCacheProvisioner.class.getDeclaredMethod(
                    "downloadFile", String.class, Path.class
            );
            downloadM.setAccessible(true);
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/artifact.bin";
            Path dest = tempDir.resolve("downloads/t33_artifact.bin");

            final int dlThreads = 6;
            for (int r = 0; r < 3; r++) {
                CyclicBarrier barrier = new CyclicBarrier(dlThreads);
                List<Future<Long>> dlFutures = new ArrayList<>();
                for (int t = 0; t < dlThreads; t++) {
                    dlFutures.add(pool.submit(() -> {
                        barrier.await(5, TimeUnit.SECONDS);
                        try {
                            return (Long) downloadM.invoke(null, url, dest);
                        } catch (InvocationTargetException ite) {
                            Throwable cause = ite.getTargetException();
                            if (cause instanceof Exception ex) throw ex;
                            throw new RuntimeException(cause);
                        }
                    }));
                }
                for (Future<Long> f : dlFutures) {
                    long bytes = f.get(15, TimeUnit.SECONDS);
                    assertEquals(payload.length, bytes, "Concurrent downloadFile byte count mismatch");
                }
                assertArrayEquals(payload, Files.readAllBytes(dest), "Concurrent downloadFile corrupted output file");
            }
        } finally {
            pool.shutdownNow();
            server.stop(0);
            if (prevRemappedDir == null) {
                System.clearProperty("artynis.remapped.dir");
            } else {
                System.setProperty("artynis.remapped.dir", prevRemappedDir);
            }
        }
    }

    // =========================================================================
    // Audited Clean Path C1: ArtynisCollisionDispatch concurrent registration
    //                        and @MixinMerged StackWalker caller classification
    // =========================================================================

    @Test
    void t33_threading_clean_c1_collisionDispatchConcurrentRegistrationAndMixinMergedWalk(@TempDir Path tempDir)
            throws Exception {
        Path forgeJar = tempDir.resolve("t33_c1_forge.jar");
        Path fabricJar = tempDir.resolve("t33_c1_fabric.jar");
        Path mcJar = tempDir.resolve("t33_c1_mc.jar");

        String ownerInternal = "net/minecraftforge/t33c1/MergedTarget";
        String forgeCallerInternal = "t33/c1/forge/ForgeCaller";
        String fabricCallerInternal = "t33/c1/fabric/FabricCaller";
        String forgeMixinInternal = "t33/c1/forge/ForgeMcMixin";
        String fabricMixinInternal = "t33/c1/fabric/FabricMcMixin";
        String mcHostInternal = "net/minecraft/t33c1/McCallerHost";

        writeSingleClassJar(forgeJar, Map.of(
                ownerInternal, buildOwnerTargetBytes(ownerInternal),
                forgeCallerInternal, buildDispatchCallerBytes(forgeCallerInternal, ownerInternal),
                forgeMixinInternal, toBytesNoFrames(makeClass(forgeMixinInternal))
        ));
        writeSingleClassJar(fabricJar, Map.of(
                fabricCallerInternal, buildDispatchCallerBytes(fabricCallerInternal, ownerInternal),
                fabricMixinInternal, toBytesNoFrames(makeClass(fabricMixinInternal))
        ));
        writeSingleClassJar(mcJar, Map.of(
                mcHostInternal, buildMixinMergedMcCallerBytes(
                        mcHostInternal, ownerInternal,
                        forgeMixinInternal.replace('/', '.'),
                        fabricMixinInternal.replace('/', '.')
                )
        ));

        ArtynisCollisionDispatch.registerForgeCodeSource(forgeJar);
        ArtynisCollisionDispatch.registerMinecraftCodeSource(mcJar);
        ArtynisCollisionDispatch.registerMergedClass(ownerInternal.replace('/', '.'));

        try (URLClassLoader cl = new URLClassLoader(
                new URL[]{forgeJar.toUri().toURL(), fabricJar.toUri().toURL(), mcJar.toUri().toURL()},
                T33ThreadingFreezeReviewTest.class.getClassLoader()
        )) {
            Class<?> forgeCallerCls = Class.forName(forgeCallerInternal.replace('/', '.'), true, cl);
            Class<?> fabricCallerCls = Class.forName(fabricCallerInternal.replace('/', '.'), true, cl);
            Class<?> mcHostCls = Class.forName(mcHostInternal.replace('/', '.'), true, cl);

            Method callForge = forgeCallerCls.getMethod("call");
            Method callFabric = fabricCallerCls.getMethod("call");
            Method callMcForgeMixin = mcHostCls.getMethod("callFromForgeMixin");
            Method callMcFabricMixin = mcHostCls.getMethod("callFromFabricMixin");

            final int threads = 8;
            final int iters = 150;
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            try {
                CyclicBarrier barrier = new CyclicBarrier(threads);
                List<Future<?>> futures = new ArrayList<>();
                for (int t = 0; t < threads; t++) {
                    final int tid = t;
                    futures.add(pool.submit(() -> {
                        barrier.await(5, TimeUnit.SECONDS);
                        for (int i = 0; i < iters; i++) {
                            if ((i & 15) == 0) {
                                Path extraForge = tempDir.resolve("t33_c1_extra_" + tid + "_" + i + ".jar");
                                ArtynisCollisionDispatch.registerForgeCodeSource(extraForge);
                            }
                            assertFalse((Boolean) callForge.invoke(null), "Forge caller misclassified as Fabric");
                            assertTrue((Boolean) callFabric.invoke(null), "Fabric caller misclassified as Forge");
                            assertFalse((Boolean) callMcForgeMixin.invoke(null),
                                    "@MixinMerged Forge handler on MC class misclassified as Fabric");
                            assertTrue((Boolean) callMcFabricMixin.invoke(null),
                                    "@MixinMerged Fabric handler on MC class misclassified as Forge");
                        }
                        return null;
                    }));
                }
                for (Future<?> f : futures) {
                    f.get(15, TimeUnit.SECONDS);
                }
            } finally {
                pool.shutdownNow();
            }
        }
    }

    // =========================================================================
    // Audited Clean Path C2: ArtynisReflectionBridge concurrent remapping and
    //                        ArtynisD32Bridge nested ThreadLocal scope isolation
    // =========================================================================

    @Test
    void t33_threading_clean_c2_reflectionBridgeAndD32NestedScopeConcurrentStress(@TempDir Path tempDir)
            throws Exception {
        SrgToIntermediaryMapper mapper = createSyntheticMapper(tempDir);
        ArtynisReflectionBridge.init(mapper);

        final int threads = 10;
        final int iters = 250;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CyclicBarrier barrier = new CyclicBarrier(threads);
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                final int tid = t;
                futures.add(pool.submit(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    for (int i = 0; i < iters; i++) {
                        assertEquals("net.minecraft.class_1309",
                                ArtynisReflectionBridge.remapClassName("net.minecraft.world.entity.LivingEntity"));
                        assertEquals("[Lnet.minecraft.class_1799;",
                                ArtynisReflectionBridge.remapClassName("[Lnet.minecraft.world.item.ItemStack;"));
                        assertEquals("assets/t33/sample.json",
                                ArtynisReflectionBridge.normalizeClassLoaderResourcePath("///assets/t33/sample.json"));
                        assertEquals("field_6253",
                                ArtynisReflectionBridge.remapFieldNameSimple("f_20898_"));
                        assertEquals("method_5643",
                                ArtynisReflectionBridge.remapMethodNameSimple("m_6469_"));
                        assertEquals("m_unknown_",
                                ArtynisReflectionBridge.remapMethodNameForHandle(
                                        Object.class, "m_unknown_", MethodType.methodType(void.class)
                                ));

                        assertFalse(ArtynisD32Bridge.isInFabricDataScope(),
                                "D32 ThreadLocal leaked into clean worker iteration");
                        if (((tid + i) & 1) == 0) {
                            ArtynisD32Bridge.enterFabricDataScope();
                            try {
                                assertTrue(ArtynisD32Bridge.isInFabricDataScope());
                                ArtynisD32Bridge.enterFabricDataScope();
                                try {
                                    assertTrue(ArtynisD32Bridge.isInFabricDataScope());
                                } finally {
                                    ArtynisD32Bridge.exitFabricDataScope();
                                }
                                assertTrue(ArtynisD32Bridge.isInFabricDataScope());
                            } finally {
                                ArtynisD32Bridge.exitFabricDataScope();
                            }
                            assertFalse(ArtynisD32Bridge.isInFabricDataScope());
                        }
                        BufferedReader plain = new BufferedReader(new StringReader("{}"));
                        BufferedReader fab = new ArtynisD32Bridge.FabricOriginBufferedReader(plain);
                        assertFalse(ArtynisD32Bridge.isFabricModReader(plain));
                        assertTrue(ArtynisD32Bridge.isFabricModReader(fab));
                    }
                    return null;
                }));
            }
            for (Future<?> f : futures) {
                f.get(15, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // =========================================================================
    // Audited Clean Path C3: CacheStamp atomic file helpers and concurrent
    //                        FmlBytecodeTransforms + EventSubclassApplier + SafeClassWriter
    // =========================================================================

    @Test
    void t33_threading_clean_c3_cacheStampAndBytecodeTransformsConcurrentStress(@TempDir Path tempDir)
            throws Exception {
        final int threads = 8;
        final int iters = 30;
        FmlBytecodeTransforms sharedTransforms = new FmlBytecodeTransforms();
        Map<String, String> superMap = new ConcurrentHashMap<>();
        superMap.put("t33/c3/BaseEvent", EventSubclassApplier.EVENT_INTERNAL);
        Map<String, SafeClassWriter.Meta> metas = new ConcurrentHashMap<>();
        metas.put(EventSubclassApplier.EVENT_INTERNAL, new SafeClassWriter.Meta("java/lang/Object", false));
        metas.put("t33/c3/BaseEvent", new SafeClassWriter.Meta(EventSubclassApplier.EVENT_INTERNAL, false));

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CyclicBarrier barrier = new CyclicBarrier(threads);
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                final int tid = t;
                futures.add(pool.submit(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    String expectedFp = CacheStamp.kernelFingerprint("t33-schema-v1");
                    for (int i = 0; i < iters; i++) {
                        assertEquals(expectedFp, CacheStamp.kernelFingerprint("t33-schema-v1"));

                        Path outBin = tempDir.resolve("c3_out_" + tid + "_" + i + ".bin");
                        Path stamp = tempDir.resolve("c3_out_" + tid + "_" + i + ".stamp");
                        Files.writeString(outBin, "payload-" + tid + "-" + i, StandardCharsets.UTF_8);
                        String prefix = "t33|tid=" + tid + "|i=" + i;
                        CacheStamp.writeAtomically(stamp, CacheStamp.stampFor(prefix, outBin));
                        assertTrue(CacheStamp.matches(stamp, prefix, outBin));

                        String clsName = "t33/c3/SubEvent_" + tid + "_" + i;
                        superMap.put(clsName, "t33/c3/BaseEvent");
                        metas.put(clsName, new SafeClassWriter.Meta("t33/c3/BaseEvent", false));

                        ClassNode cn = new ClassNode(Opcodes.ASM9);
                        cn.version = Opcodes.V17;
                        cn.access = Opcodes.ACC_PUBLIC;
                        cn.name = clsName;
                        cn.superName = "t33/c3/BaseEvent";

                        AnnotationNode clsObjHolder = new AnnotationNode("Lnet/minecraftforge/registries/ObjectHolder;");
                        clsObjHolder.values = new ArrayList<>(List.of("value", "minecraft"));
                        cn.visibleAnnotations = new ArrayList<>(List.of(clsObjHolder));

                        FieldNode holderField = new FieldNode(
                                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                                "HOLDER", "Ljava/lang/Object;", null, null
                        );
                        AnnotationNode fldObjHolder = new AnnotationNode("Lnet/minecraftforge/registries/ObjectHolder;");
                        fldObjHolder.values = new ArrayList<>(List.of(
                                "registryName", "minecraft:block",
                                "value", "minecraft:stone"
                        ));
                        holderField.visibleAnnotations = new ArrayList<>(List.of(fldObjHolder));
                        cn.fields.add(holderField);

                        MethodNode clientOnly = new MethodNode(Opcodes.ACC_PUBLIC, "clientOnlyMethod", "()V", null, null);
                        AnnotationNode onlyIn = new AnnotationNode("Lnet/minecraftforge/api/distmarker/OnlyIn;");
                        onlyIn.values = new ArrayList<>(List.of(
                                "value", new String[]{"Lnet/minecraftforge/api/distmarker/Dist;", "CLIENT"}
                        ));
                        clientOnly.visibleAnnotations = new ArrayList<>(List.of(onlyIn));
                        clientOnly.instructions.add(new InsnNode(Opcodes.RETURN));
                        cn.methods.add(clientOnly);

                        assertTrue(sharedTransforms.applyObjectHolderDefinalize(cn, "net/minecraft/world/level/block/Blocks"));
                        assertTrue(sharedTransforms.applyRuntimeDistCleaner(cn, Dist.DEDICATED_SERVER));
                        assertTrue(EventSubclassApplier.transform(cn, superMap));

                        SafeClassWriter cw = new SafeClassWriter(
                                ClassWriter.COMPUTE_FRAMES,
                                SafeClassWriter.fromMetaMapAndClassLoader(metas, T33ThreadingFreezeReviewTest.class.getClassLoader())
                        );
                        cn.accept(cw);
                        byte[] bytes = cw.toByteArray();
                        assertTrue(bytes.length > 64);

                        ClassNode parsed = fromBytes(bytes);
                        assertEquals(0, parsed.fields.get(0).access & Opcodes.ACC_FINAL,
                                "@ObjectHolder final flag must be stripped");
                        assertNull(AdaptModels.findMethod(parsed, "clientOnlyMethod", "()V"),
                                "@OnlyIn(CLIENT) method must be stripped on DEDICATED_SERVER");
                        assertNotNull(AdaptModels.findMethod(
                                parsed, "getListenerList", "()Lnet/minecraftforge/eventbus/ListenerList;"
                        ));
                    }
                    return null;
                }));
            }
            for (Future<?> f : futures) {
                f.get(15, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    // =========================================================================
    // Audited Clean Path C4: Multi-subsystem concurrent stress across Round-1
    //                        repaired registries & lookups
    // =========================================================================

    @Test
    void t33_threading_clean_c4_roundOneFixesCombinedContentionStress(@TempDir Path tempDir)
            throws Exception {
        SrgToIntermediaryMapper mapper = createSyntheticMapper(tempDir);
        LanguageLoadingProvider langProvider = new LanguageLoadingProvider();
        ModStateManager stateManager = new ModStateManager();

        Path versionedJar = tempDir.resolve("t33_c4_versioned.jar");
        Manifest mf = new Manifest();
        mf.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        mf.getMainAttributes().put(Attributes.Name.IMPLEMENTATION_VERSION, "33.4.0");
        String verClsInternal = "t33/c4/ver/VersionProbe";
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(versionedJar))) {
            zos.putNextEntry(new ZipEntry(JarFile.MANIFEST_NAME));
            mf.write(zos);
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry(verClsInternal + ".class"));
            zos.write(toBytesNoFrames(makeClass(verClsInternal)));
            zos.closeEntry();
        }

        try (URLClassLoader cl = new URLClassLoader(
                new URL[]{versionedJar.toUri().toURL()},
                T33ThreadingFreezeReviewTest.class.getClassLoader()
        )) {
            Class<?> verProbeCls = Class.forName(verProbeClassName(verClsInternal), true, cl);
            final int threads = 10;
            final int iters = 120;
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            try {
                CyclicBarrier barrier = new CyclicBarrier(threads);
                List<Future<?>> futures = new ArrayList<>();
                for (int t = 0; t < threads; t++) {
                    final int tid = t;
                    futures.add(pool.submit(() -> {
                        barrier.await(5, TimeUnit.SECONDS);
                        String hookId = "artynis:t33/clean_hook_" + (tid % 3);
                        CompatHooks.register(hookId, BooleanSupplier.class, () -> true);
                        for (int i = 0; i < iters; i++) {
                            assertEquals("net/minecraft/class_1309",
                                    mapper.mapClass("net/minecraft/world/entity/LivingEntity"));
                            assertEquals("33.4.0",
                                    JarVersionLookupHandler.getImplementationVersion(verProbeCls).orElse(""));
                            assertTrue(CompatHooks.anyBoolean(hookId));
                            ArtynisAdaptRuntime.recordExecution("t33_trace_" + (i & 3));
                            assertNotNull(stateManager.getStates(ModLoadingPhase.GATHER));
                            if ((i & 31) == 0) {
                                langProvider.addAdditionalLanguages(List.of());
                            }
                            assertNotNull(langProvider.applyForEach(p -> p.name()).toList());
                        }
                        return null;
                    }));
                }
                for (Future<?> f : futures) {
                    f.get(15, TimeUnit.SECONDS);
                }
                long totalExecs = 0;
                for (int k = 0; k < 4; k++) {
                    totalExecs += ArtynisAdaptRuntime.getExecutionCount("t33_trace_" + k);
                }
                assertEquals((long) threads * iters, totalExecs);
            } finally {
                pool.shutdownNow();
            }
        }
    }

    // =========================================================================
    // Test helpers
    // =========================================================================

    private static String verProbeClassName(String internal) {
        return internal.replace('/', '.');
    }

    private static void awaitQuietly(CountDownLatch latch, long timeoutMs) {
        try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    private static void setFieldValue(Object target, String fieldName, Object value) throws Exception {
        Class<?> cur = target.getClass();
        while (cur != null) {
            try {
                Field f = cur.getDeclaredField(fieldName);
                f.setAccessible(true);
                f.set(target, value);
                return;
            } catch (NoSuchFieldException nsfe) {
                cur = cur.getSuperclass();
            }
        }
        throw new NoSuchFieldException(fieldName);
    }

    private static byte[] toBytesNoFrames(ClassNode cn) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static ClassNode fromBytes(byte[] bytes) {
        ClassNode cn = new ClassNode();
        new ClassReader(bytes).accept(cn, 0);
        return cn;
    }

    private static ClassNode makeClass(String internalName) {
        ClassNode cn = new ClassNode(Opcodes.ASM9);
        cn.version = Opcodes.V17;
        cn.access = Opcodes.ACC_PUBLIC;
        cn.name = internalName;
        cn.superName = "java/lang/Object";
        MethodNode init = new MethodNode(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        init.instructions.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
        init.instructions.add(new InsnNode(Opcodes.RETURN));
        cn.methods.add(init);
        return cn;
    }

    private static ClassNode makeMixinClass(String mixinInternal, String targetInternal) {
        ClassNode cn = makeClass(mixinInternal);
        AnnotationNode mAnn = new AnnotationNode(Opcodes.ASM9, AdaptModels.MIXIN_DESC);
        AdaptModels.setAnnValue(mAnn, "value", Collections.singletonList(Type.getObjectType(targetInternal)));
        cn.invisibleAnnotations = new ArrayList<>(List.of(mAnn));
        return cn;
    }

    private static AnnotationNode makeAt(String value, String target, Integer ordinal) {
        AnnotationNode at = new AnnotationNode(Opcodes.ASM9, AdaptModels.AT_DESC);
        AdaptModels.setAnnValue(at, "value", value);
        if (target != null) AdaptModels.setAnnValue(at, "target", target);
        if (ordinal != null) AdaptModels.setAnnValue(at, "ordinal", ordinal);
        return at;
    }

    private static Path createEmptyJar(Path path) throws IOException {
        Manifest mf = new Manifest();
        mf.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(path))) {
            zos.putNextEntry(new ZipEntry(JarFile.MANIFEST_NAME));
            mf.write(zos);
            zos.closeEntry();
        }
        return path;
    }

    private static void writeSingleClassJar(Path jarPath, Map<String, byte[]> classesByInternal) throws IOException {
        Manifest mf = new Manifest();
        mf.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(jarPath))) {
            zos.putNextEntry(new ZipEntry(JarFile.MANIFEST_NAME));
            mf.write(zos);
            zos.closeEntry();
            for (Map.Entry<String, byte[]> e : classesByInternal.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey() + ".class"));
                zos.write(e.getValue());
                zos.closeEntry();
            }
        }
    }

    private static byte[] buildOwnerTargetBytes(String ownerInternal) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, ownerInternal, null, "java/lang/Object", null);
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "probe", "()Z", null, null);
        mv.visitCode();
        mv.visitLdcInsn(Type.getObjectType(ownerInternal));
        mv.visitMethodInsn(
                Opcodes.INVOKESTATIC,
                "io/github/lijiahua1024/rotcennoc/kernel/bridge/ArtynisCollisionDispatch",
                "isFabricCaller",
                "(Ljava/lang/Class;)Z",
                false
        );
        mv.visitInsn(Opcodes.IRETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildDispatchCallerBytes(String callerInternal, String ownerInternal) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, callerInternal, null, "java/lang/Object", null);
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "call", "()Z", null, null);
        mv.visitCode();
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, ownerInternal, "probe", "()Z", false);
        mv.visitInsn(Opcodes.IRETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildMixinMergedMcCallerBytes(
            String mcInternal,
            String ownerInternal,
            String forgeMixinDot,
            String fabricMixinDot
    ) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, mcInternal, null, "java/lang/Object", null);

        addMixinMergedMethod(cw, "callFromForgeMixin", ownerInternal, forgeMixinDot);
        addMixinMergedMethod(cw, "callFromFabricMixin", ownerInternal, fabricMixinDot);

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void addMixinMergedMethod(
            ClassWriter cw, String methodName, String ownerInternal, String mixinDot
    ) {
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, methodName, "()Z", null, null);
        AnnotationVisitor av = mv.visitAnnotation(
                "Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;", true
        );
        av.visit("mixin", mixinDot);
        av.visit("priority", 1000);
        av.visit("sessionId", "t33-session");
        av.visitEnd();
        mv.visitCode();
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, ownerInternal, "probe", "()Z", false);
        mv.visitInsn(Opcodes.IRETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static ModFile createCountingModFile(SecureJar sj, String modId, AtomicInteger counter)
            throws Exception {
        IModProvider provider = new IModProvider() {
            @Override public String name() { return "t33_provider"; }
            @Override public void initArguments(Map<String, ?> arguments) {}
            @Override public boolean isValid(IModFile modFile) { return true; }
            @Override public void scanFile(IModFile modFile, Consumer<Path> pathConsumer) {}
        };

        ModFile mf = new ModFile(sj, provider, iModFile -> buildSyntheticModFileInfo((ModFile) iModFile, modId)) {
            @Override
            public ModFileScanData compileContent() {
                counter.incrementAndGet();
                return new ModFileScanData();
            }
        };
        assertTrue(mf.identifyMods(), "Failed to identify synthetic ModFile " + modId);
        return mf;
    }

    private static ModFileInfo buildSyntheticModFileInfo(ModFile mf, String modId) {
        Config root = Config.inMemory();
        root.set("modLoader", "javafml");
        root.set("loaderVersion", "[47,)");
        root.set("license", "LGPL-2.1-only");
        Config modEntry = Config.inMemory();
        modEntry.set("modId", modId);
        modEntry.set("version", "1.0.0");
        modEntry.set("displayName", modId);
        modEntry.set("description", "T33 synthetic mod");
        root.set("mods", List.of(modEntry));
        NightConfigWrapper wrapper = new NightConfigWrapper(root);
        try {
            Constructor<ModFileInfo> ctor = ModFileInfo.class.getDeclaredConstructor(
                    ModFile.class, IConfigurable.class, Consumer.class
            );
            ctor.setAccessible(true);
            Consumer<Object> noop = info -> {};
            return ctor.newInstance(mf, wrapper, noop);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException("Failed to build synthetic ModFileInfo for " + modId, e);
        }
    }

    private static SrgToIntermediaryMapper createSyntheticMapper(Path tempDir) throws IOException {
        Path mojMap = tempDir.resolve("t33_mojang.txt");
        Files.writeString(mojMap, """
                net.minecraft.world.entity.LivingEntity -> aab:
                net.minecraft.world.damagesource.DamageSource -> aac:
                net.minecraft.world.item.ItemStack -> aad:
                net.minecraft.world.level.block.Block -> aae:
                """, StandardCharsets.UTF_8);

        Path mcpZip = tempDir.resolve("t33_mcp.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(mcpZip))) {
            zos.putNextEntry(new ZipEntry("config/joined.tsrg"));
            zos.write("""
                    tsrg2 left right id
                    aab aab
                    \ta f_20898_ 0
                    \tb (Laac;F)V m_6475_ 0
                    \tc (I)V m_6469_ 0
                    \td ()V m_1001_ 0
                    \te ()V m_1002_ 0
                    \tf ()V m_1003_ 0
                    aad aad
                    \tx f_41589_ 0
                    """.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        Path interJar = tempDir.resolve("t33_intermediary.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(interJar))) {
            zos.putNextEntry(new ZipEntry("mappings/mappings.tiny"));
            zos.write("""
                    tiny\t2\t0\tofficial\tintermediary
                    c\taab\tnet/minecraft/class_1309
                    \tf\tF\ta\tfield_6253
                    \tm\t(Laac;F)V\tb\tmethod_6074
                    \tm\t(I)V\tc\tmethod_5643
                    \tm\t()V\td\tmethod_1001
                    \tm\t()V\te\tmethod_1002
                    \tm\t()V\tf\tmethod_1003
                    c\taac\tnet/minecraft/class_1282
                    c\taad\tnet/minecraft/class_1799
                    \tf\tI\tx\tfield_8031
                    c\taae\tnet/minecraft/class_2248
                    """.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        SrgToIntermediaryMapper mapper = new SrgToIntermediaryMapper();
        mapper.load(mojMap, mcpZip, interJar);
        return mapper;
    }
}
