package io.github.lijiahua1024.rotcennoc.kernel;

import com.google.gson.JsonObject;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.ArtynisAdaptRuntime;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.MixinAutoAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.VanillaFallbackManager;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatClassTransformer;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatContext;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatHooks;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatModView;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisCollisionDispatch;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisD32Bridge;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisFrapiBridge;
import io.github.lijiahua1024.rotcennoc.kernel.compat.CompatDescriptor;
import io.github.lijiahua1024.rotcennoc.kernel.compat.CompatManager;
import io.github.lijiahua1024.rotcennoc.kernel.compat.CompatPackLoader;
import io.github.lijiahua1024.rotcennoc.kernel.fml.ZipSecureJar;
import io.github.lijiahua1024.rotcennoc.kernel.patch.EventSubclassApplier;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import net.fabricmc.fabric.api.renderer.v1.model.FabricBakedModel;
import net.fabricmc.loader.impl.game.patch.GameTransformer;
import net.minecraftforge.fml.ModLoadingPhase;
import net.minecraftforge.fml.ModStateManager;
import net.minecraftforge.fml.loading.JarVersionLookupHandler;
import net.minecraftforge.fml.loading.LanguageLoadingProvider;
import net.minecraftforge.fml.loading.moddiscovery.ModFile;
import net.minecraftforge.forgespi.language.IModLanguageProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.SimpleRemapper;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.LocalVariableNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;
import org.spongepowered.asm.mixin.transformer.ext.IExtensionRegistry;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Task 26 freeze-review concurrency suite for the {@code threading} direction.
 * Covers reproducing multi-threaded tests for kernel concurrency defects (D1-D6)
 * and active multi-threaded stress verification for audited clean kernel paths (C1-C6).
 * Contains zero third-party mod identifiers.
 */
final class KernelThreadingReviewTest {

    private static final int D1_DYNAMIC_COUNT = 512;

    @AfterEach
    void resetGlobalTestState() {
        CompatHooks.clearForTest();
        ArtynisAdaptRuntime.resetTraceForTest();
        ArtynisMixinErrorHandler.clearRecorded();
        ArtynisMixinErrorHandler.clearForgeRegistrationsForTest();
        VanillaFallbackManager.installActive(null);
    }

    // =========================================================================
    // Defect 1: GameTransformer.patchedClasses concurrent read vs mutation race
    // =========================================================================

    public static final class D1BulkCompatAdapter implements CompatAdapter {
        @Override
        public void register(CompatContext context) {
            Set<String> targets = new LinkedHashSet<>();
            for (int i = 0; i < D1_DYNAMIC_COUNT; i++) {
                targets.add("io/github/lijiahua1024/rotcennoc/kernel/t26/DynTarget" + i);
            }
            context.registerClassTransformer(targets, new CompatClassTransformer() {
                @Override
                public boolean transform(String internalClassName, ClassNode classNode, io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatTransformContext ctx) {
                    classNode.fields.add(new FieldNode(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                        "T26_MARKER", "I", null, 1
                    ));
                    return true;
                }

                @Override
                public boolean requiresComputeFrames() {
                    return false;
                }
            });
        }
    }

    private static final CompatModView EMPTY_MOD_VIEW = new CompatModView() {
        @Override public boolean isModLoaded(String modId) { return false; }
        @Override public boolean isFabricModLoaded(String modId) { return false; }
        @Override public boolean isForgeModLoaded(String modId) { return false; }
        @Override public Optional<String> getModVersion(String modId) { return Optional.empty(); }
    };

    @Test
    @SuppressWarnings("unchecked")
    void t26_threading_d1_patchedClassesMapConcurrentLookupDuringMutation(@TempDir Path tempDir) throws Exception {
        Set<String> mapInternalTypes = extractInstalledPatchedClassesMapTypes();
        assertFalse(mapInternalTypes.isEmpty(), "Must locate patchedClasses Map allocations in ArtynisPatchInstaller.installOnce");

        int stableCount = 12;
        String[] stableDots = new String[stableCount];
        byte[][] stableBytes = new byte[stableCount][];
        Map<String, byte[]> seedMap = new LinkedHashMap<>();
        for (int i = 0; i < stableCount; i++) {
            String internal = "io/github/lijiahua1024/rotcennoc/kernel/t26/StablePatched" + i;
            stableDots[i] = internal.replace('/', '.');
            stableBytes[i] = buildSimpleClassBytes(internal, 100 + i);
            seedMap.put(stableDots[i], stableBytes[i]);
        }

        Map<String, byte[]> dynamicSourceByInternal = new HashMap<>();
        for (int j = 0; j < D1_DYNAMIC_COUNT; j++) {
            String internal = "io/github/lijiahua1024/rotcennoc/kernel/t26/DynTarget" + j;
            dynamicSourceByInternal.put(internal, buildSimpleClassBytes(internal, j));
        }

        CompatDescriptor desc = new CompatDescriptor(
            1, "t26_bulk_adapter", "1.0.0", "synthetic concurrency test adapter", "*",
            List.of(), List.of(), List.of(), List.of(D1BulkCompatAdapter.class.getName())
        );
        CompatPackLoader.DiscoveredPack pack = new CompatPackLoader.DiscoveredPack(
            tempDir, true, true, "test:t26_bulk_adapter", desc
        );

        Field patchedField = GameTransformer.class.getDeclaredField("patchedClasses");
        patchedField.setAccessible(true);

        for (String mapInternal : mapInternalTypes) {
            Class<?> mapCls = Class.forName(mapInternal.replace('/', '.'));
            Constructor<?> copyCtor = mapCls.getConstructor(Map.class);
            AtomicReference<String> failure = new AtomicReference<>();

            for (int round = 0; round < 20 && failure.get() == null; round++) {
                Map<String, byte[]> installedMap = (Map<String, byte[]>) copyCtor.newInstance(seedMap);
                GameTransformer transformer = new GameTransformer();
                patchedField.set(transformer, installedMap);

                AtomicBoolean writerDone = new AtomicBoolean(false);
                int readerThreads = 4;
                CyclicBarrier startBarrier = new CyclicBarrier(readerThreads + 1);
                ExecutorService pool = Executors.newFixedThreadPool(readerThreads + 1);
                try {
                    List<Future<?>> futures = new ArrayList<>();
                    for (int r = 0; r < readerThreads; r++) {
                        final int readerSeed = r;
                        futures.add(pool.submit(() -> {
                            try {
                                startBarrier.await(10, TimeUnit.SECONDS);
                                int idx = readerSeed;
                                while (!writerDone.get() && failure.get() == null) {
                                    int slot = (idx++) % stableCount;
                                    byte[] got = transformer.transform(stableDots[slot]);
                                    if (got == null || !Arrays.equals(stableBytes[slot], got)) {
                                        failure.compareAndSet(null,
                                            "GameTransformer.transform returned "
                                                + (got == null ? "null" : "mismatched bytes")
                                                + " for untouched class " + stableDots[slot]
                                                + " while mutating " + mapCls.getName());
                                        break;
                                    }
                                }
                            } catch (Throwable t) {
                                failure.compareAndSet(null,
                                    "Concurrent GameTransformer.transform threw " + t + " on " + mapCls.getName());
                            }
                        }));
                    }

                    futures.add(pool.submit(() -> {
                        try {
                            startBarrier.await(10, TimeUnit.SECONDS);
                            CompatManager mgr = CompatManager.createForTest(
                                "client", EMPTY_MOD_VIEW, Map.of(), installedMap,
                                dynamicSourceByInternal::get, null, null, true
                            );
                            mgr.activateAndRunPhase1(
                                List.of(pack), null, KernelThreadingReviewTest.class.getClassLoader(), new HashSet<>()
                            );
                            mgr.applyPostAutoAdapt(new HashSet<>());
                        } catch (Throwable t) {
                            failure.compareAndSet(null, "Concurrent CompatManager transform threw " + t);
                        } finally {
                            writerDone.set(true);
                        }
                    }));

                    for (Future<?> f : futures) {
                        f.get(15, TimeUnit.SECONDS);
                    }
                } finally {
                    pool.shutdownNow();
                }
            }

            assertNull(failure.get(), () -> "Defect D1 reproduced on " + mapCls.getName() + ": " + failure.get());
        }
    }

    private static Set<String> extractInstalledPatchedClassesMapTypes() throws IOException, ClassNotFoundException {
        ClassNode cn = new ClassNode();
        try (InputStream is = ArtynisPatchInstaller.class.getResourceAsStream(
            "/io/github/lijiahua1024/rotcennoc/kernel/ArtynisPatchInstaller.class"
        )) {
            assertNotNull(is, "ArtynisPatchInstaller.class resource must exist");
            new ClassReader(is).accept(cn, 0);
        }
        MethodNode installMn = null;
        for (MethodNode mn : cn.methods) {
            if ("installOnce".equals(mn.name)) {
                installMn = mn;
                break;
            }
        }
        assertNotNull(installMn, "ArtynisPatchInstaller.installOnce must exist");

        Set<String> mapTypes = new LinkedHashSet<>();
        for (AbstractInsnNode insn = installMn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode mi
                && "java/lang/reflect/Field".equals(mi.owner)
                && "set".equals(mi.name)
                && "(Ljava/lang/Object;Ljava/lang/Object;)V".equals(mi.desc)) {
                AbstractInsnNode prev = previousRealInsn(insn);
                if (prev instanceof VarInsnNode vi && vi.getOpcode() == Opcodes.ALOAD) {
                    collectMapAllocations(insn, vi.var, mapTypes);
                }
            }
        }

        return mapTypes;
    }

    private static void collectMapAllocations(AbstractInsnNode use, int slot, Set<String> mapTypes)
            throws ClassNotFoundException {
        AbstractInsnNode cur = previousRealInsn(use);
        while (cur != null && !(cur instanceof VarInsnNode def && def.getOpcode() == Opcodes.ASTORE && def.var == slot)) {
            cur = previousRealInsn(cur);
        }
        if (cur == null) return;
        for (cur = previousRealInsn(cur); cur != null && cur.getOpcode() != Opcodes.ASTORE; cur = previousRealInsn(cur)) {
            if (cur instanceof TypeInsnNode ti && ti.getOpcode() == Opcodes.NEW) {
                Class<?> cand = Class.forName(ti.desc.replace('/', '.'));
                if (Map.class.isAssignableFrom(cand)) {
                    mapTypes.add(ti.desc);
                }
            }
        }
    }

    private static AbstractInsnNode previousRealInsn(AbstractInsnNode node) {
        AbstractInsnNode cur = node.getPrevious();
        while (cur != null && cur.getOpcode() < 0) {
            cur = cur.getPrevious();
        }
        return cur;
    }

    // =========================================================================
    // Defect 2: IMixinTransformer wrapper monitor drop during reactive fallback
    // =========================================================================

    public static final class StubKnotDelegate {
        public IMixinTransformer mixinTransformer;
        StubKnotDelegate(IMixinTransformer mt) {
            this.mixinTransformer = mt;
        }
    }

    public static final class StubKnotClassLoader extends ClassLoader {
        public final StubKnotDelegate delegate;
        StubKnotClassLoader(IMixinTransformer mt) {
            super(KernelThreadingReviewTest.class.getClassLoader());
            this.delegate = new StubKnotDelegate(mt);
        }
    }

    public static final class StubSpongeMixinTransformer implements IMixinTransformer {
        private final Map<String, Object> lvtCache;
        private volatile String activeTargetDot;
        private volatile String activeTargetInter;
        private final AtomicInteger targetAttempts = new AtomicInteger();
        private volatile CountDownLatch firstFailureSignaled;
        private final AtomicBoolean staleLvtObservedOnRetry = new AtomicBoolean(false);

        StubSpongeMixinTransformer(Map<String, Object> lvtCache) {
            this.lvtCache = lvtCache;
        }

        void resetForRound(String targetDot, String targetInter, CountDownLatch latch) {
            this.activeTargetDot = targetDot;
            this.activeTargetInter = targetInter;
            this.targetAttempts.set(0);
            this.firstFailureSignaled = latch;
        }

        boolean sawStaleLvtOnRetry() {
            return staleLvtObservedOnRetry.get();
        }

        @Override
        public synchronized byte[] transformClassBytes(String name, String transformedName, byte[] basicClass) {
            if (name != null && name.equals(activeTargetDot)) {
                int attempt = targetAttempts.incrementAndGet();
                if (attempt == 1) {
                    CountDownLatch latch = firstFailureSignaled;
                    if (latch != null) {
                        latch.countDown();
                    }
                    throw new RuntimeException(
                        "InjectionError: Critical injection failure in t26_sample.mixins.json:SampleMixin"
                            + " from mod t26_sample -> " + activeTargetInter + "::work(I)I"
                    );
                }
                String prefix = activeTargetInter + ".";
                for (String key : lvtCache.keySet()) {
                    if (key != null && key.startsWith(prefix)) {
                        staleLvtObservedOnRetry.set(true);
                        break;
                    }
                }
                return basicClass;
            }
            String transientKey = "io/github/lijiahua1024/rotcennoc/kernel/t26/Other."
                + name + "#" + System.nanoTime();
            lvtCache.put(transientKey, new LocalVariableNode[0]);
            lvtCache.remove(transientKey);
            return basicClass;
        }

        @Override public void audit(MixinEnvironment environment) {}
        @Override public List<String> reload(String mixinClass, ClassNode classNode) { return List.of(); }
        @Override public boolean computeFramesForClass(MixinEnvironment env, String name, ClassNode cn) { return false; }
        @Override public byte[] transformClass(MixinEnvironment env, String name, byte[] bytes) { return bytes; }
        @Override public boolean transformClass(MixinEnvironment env, String name, ClassNode cn) { return false; }
        @Override public boolean couldTransformClass(MixinEnvironment env, String name) { return false; }
        @Override public byte[] generateClass(MixinEnvironment env, String name) { return new byte[0]; }
        @Override public boolean generateClass(MixinEnvironment env, String name, ClassNode cn) { return false; }
        @Override public IExtensionRegistry getExtensions() { return null; }
    }

    private static void ensureFabricLauncherPropertiesForUnitTest() throws Exception {
        Class<?> flb = Class.forName("net.fabricmc.loader.impl.launch.FabricLauncherBase");
        Method getProps = flb.getDeclaredMethod("getProperties");
        if (getProps.invoke(null) == null) {
            Method setProps = flb.getDeclaredMethod("setProperties", Map.class);
            setProps.setAccessible(true);
            setProps.invoke(null, new HashMap<String, Object>());
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void t26_threading_d2_mixinTransformerProxyMonitorDropCorruptsReactiveFallback() throws Exception {
        // The wrapper now asks Mixin for unvisited configs, which reads Fabric's launcher properties.
        ensureFabricLauncherPropertiesForUnitTest();
        Class<?> localsCls = Class.forName("org.spongepowered.asm.util.Locals");
        Field lvtField = localsCls.getDeclaredField("calculatedLocalVariables");
        lvtField.setAccessible(true);
        Map<String, Object> lvtCache = (Map<String, Object>) lvtField.get(null);
        Map<String, Object> originalSnapshot;
        synchronized (lvtCache) {
            originalSnapshot = new HashMap<>(lvtCache);
        }

        try {
            try {
                Field tw = ArtynisMixinErrorHandler.class.getDeclaredField("transformerWrapped");
                tw.setAccessible(true);
                tw.setBoolean(null, false);
            } catch (NoSuchFieldException ignored) {
                // Per-delegate tracking does not rely on a single global boolean
            }

            StubSpongeMixinTransformer spongeMt = new StubSpongeMixinTransformer(lvtCache);
            StubKnotClassLoader knotLoader = new StubKnotClassLoader(spongeMt);
            ArtynisMixinErrorHandler.installTransformerWrapper(knotLoader);
            IMixinTransformer wrapped = knotLoader.delegate.mixinTransformer;
            assertNotSame(spongeMt, wrapped, "installTransformerWrapper must wrap concrete IMixinTransformer");
            assertTrue(Proxy.isProxyClass(wrapped.getClass()), "Wrapped transformer must be a dynamic Proxy");

            byte[] dummyOtherBytes = buildSimpleClassBytes("io/github/lijiahua1024/rotcennoc/kernel/t26/OtherLoad", 7);
            AtomicReference<Throwable> unexpectedError = new AtomicReference<>();

            for (int round = 0; round < 15 && !spongeMt.sawStaleLvtOnRetry() && unexpectedError.get() == null; round++) {
                String targetInter = "io/github/lijiahua1024/rotcennoc/kernel/t26/ReactiveTarget" + round;
                String targetDot = targetInter.replace('/', '.');
                byte[] vanillaBytes = buildSimpleClassBytes(targetInter, 1);
                byte[] forgeBytes = buildSimpleClassBytes(targetInter, 99);

                Map<String, byte[]> vanillaMap = new ConcurrentHashMap<>();
                vanillaMap.put(targetInter, vanillaBytes);
                Map<String, byte[]> patchedMap = new ConcurrentHashMap<>();
                patchedMap.put(targetDot, forgeBytes);

                MixinAutoAdapter autoAdapter = new MixinAutoAdapter(
                    vanillaMap, patchedMap, Map.of(), null, null, null, false
                );
                VanillaFallbackManager.installActive(autoAdapter.fallbackManager());

                lvtCache.clear();
                LocalVariableNode[] emptyLvt = new LocalVariableNode[0];
                for (int p = 0; p < 4000; p++) {
                    lvtCache.put("io/github/lijiahua1024/rotcennoc/kernel/t26/PadClass" + p + ".pad()V", emptyLvt);
                }
                for (int s = 0; s < 64; s++) {
                    lvtCache.put(targetInter + ".work(I)I#staleForgeSlot" + s, emptyLvt);
                }

                CountDownLatch firstFailLatch = new CountDownLatch(1);
                spongeMt.resetForRound(targetDot, targetInter, firstFailLatch);
                AtomicBoolean targetFinished = new AtomicBoolean(false);

                ExecutorService pool = Executors.newFixedThreadPool(4);
                try {
                    Future<byte[]> fTarget = pool.submit(() -> {
                        try {
                            return wrapped.transformClassBytes(targetDot, targetDot, forgeBytes);
                        } finally {
                            targetFinished.set(true);
                        }
                    });

                    List<Future<?>> bgFutures = new ArrayList<>();
                    for (int w = 0; w < 3; w++) {
                        final int workerId = w;
                        bgFutures.add(pool.submit(() -> {
                            try {
                                firstFailLatch.await(15, TimeUnit.MILLISECONDS);
                                int seq = 0;
                                while (!targetFinished.get()) {
                                    String otherDot = "io.github.lijiahua1024.rotcennoc.kernel.t26.Other" + workerId + "_" + (seq++);
                                    wrapped.transformClassBytes(otherDot, otherDot, dummyOtherBytes);
                                }
                            } catch (Throwable t) {
                                unexpectedError.compareAndSet(null, t);
                            }
                        }));
                    }

                    byte[] out = fTarget.get(15, TimeUnit.SECONDS);
                    assertNotNull(out);
                    for (Future<?> bf : bgFutures) {
                        bf.get(15, TimeUnit.SECONDS);
                    }
                } finally {
                    pool.shutdownNow();
                }
            }

            if (unexpectedError.get() != null) {
                fail("Concurrent IMixinTransformer execution threw unexpected error", unexpectedError.get());
            }
            assertFalse(
                spongeMt.sawStaleLvtOnRetry(),
                "Stale Forge LVT entries survived reactive fallback eviction due to unsynchronized Locals.calculatedLocalVariables race"
            );
        } finally {
            VanillaFallbackManager.installActive(null);
            lvtCache.clear();
            lvtCache.putAll(originalSnapshot);
        }
    }

    // =========================================================================
    // Defect 3: FrapiClientModelHelper.refreshModelDataOnMainThread TOCTOU loss
    // =========================================================================

    public static final class FrapiStub_BlockPos {
        private final int x;
        private final int y;
        private final int z;

        public FrapiStub_BlockPos(int x, int y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        public int getX() { return x; }
        public int getY() { return y; }
        public int getZ() { return z; }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof FrapiStub_BlockPos that)) return false;
            return x == that.x && y == that.y && z == that.z;
        }

        @Override
        public int hashCode() {
            return Objects.hash(x, y, z);
        }
    }

    public static final class FrapiStub_ChunkPos {
        public final int x;
        public final int z;

        public FrapiStub_ChunkPos(FrapiStub_BlockPos pos) {
            this.x = pos.getX() >> 4;
            this.z = pos.getZ() >> 4;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof FrapiStub_ChunkPos that)) return false;
            return x == that.x && z == that.z;
        }

        @Override
        public int hashCode() {
            return 31 * x + z;
        }
    }

    public static final class FrapiStub_ModelData {
        public static final FrapiStub_ModelData EMPTY = new FrapiStub_ModelData();
    }

    public static final class FrapiStub_ModelDataManager {
        private final Map<FrapiStub_ChunkPos, Set<FrapiStub_BlockPos>> needModelDataRefresh = new ConcurrentHashMap<>();
        private final Map<FrapiStub_ChunkPos, Map<FrapiStub_BlockPos, FrapiStub_ModelData>> modelDataCache = new ConcurrentHashMap<>();

        public void requestModelDataUpdate(FrapiStub_BlockPos pos) {
            FrapiStub_ChunkPos cp = new FrapiStub_ChunkPos(pos);
            while (true) {
                Set<FrapiStub_BlockPos> set = needModelDataRefresh.computeIfAbsent(
                    cp, k -> Collections.synchronizedSet(new HashSet<>())
                );
                synchronized (set) {
                    if (needModelDataRefresh.get(cp) == set) {
                        set.add(pos);
                        return;
                    }
                }
            }
        }

        public Map<FrapiStub_BlockPos, FrapiStub_ModelData> getAt(FrapiStub_ChunkPos cp) {
            Thread.yield();
            needModelDataRefresh.remove(cp);
            return Collections.emptyMap();
        }

        public FrapiStub_ModelData getAt(FrapiStub_BlockPos pos) {
            return FrapiStub_ModelData.EMPTY;
        }

        public boolean isEmpty() {
            return needModelDataRefresh.isEmpty();
        }
    }

    public static final class FrapiStub_LevelRenderer {
        public final Set<String> dirtyMarked = ConcurrentHashMap.newKeySet();

        public void setBlocksDirty(int x1, int y1, int z1, int x2, int y2, int z2) {
            dirtyMarked.add(x1 + "," + y1 + "," + z1);
        }
    }

    public static final class FrapiStub_ClientLevel {
        private final FrapiStub_ModelDataManager mdm;

        public FrapiStub_ClientLevel(FrapiStub_ModelDataManager mdm) {
            this.mdm = mdm;
        }

        public FrapiStub_ModelDataManager getModelDataManager() {
            return mdm;
        }
    }

    public static final class FrapiStub_Minecraft {
        public static volatile FrapiStub_Minecraft INSTANCE;
        public FrapiStub_LevelRenderer levelRenderer;
        public FrapiStub_ClientLevel level;

        public static FrapiStub_Minecraft getInstance() {
            return INSTANCE;
        }

        public boolean isSameThread() {
            return true;
        }
    }

    public interface FrapiStub_BlockAndTintGetter {}
    public static final class FrapiStub_BlockState {}
    public static final class FrapiStub_Direction {}
    public interface FrapiStub_RandomSource {}
    public static final class FrapiStub_RenderType {}
    public static final class FrapiStub_ItemStack {}
    public static final class FrapiStub_ItemBlockRenderTypes {}

    public static final class FrapiStub_BakedQuad {
        public boolean hasAmbientOcclusion() { return true; }
    }

    public interface FrapiStub_BakedModel {
        List<FrapiStub_BakedQuad> getQuads(FrapiStub_BlockState s, FrapiStub_Direction d, FrapiStub_RandomSource r);
        default FrapiStub_ModelData getModelData(FrapiStub_BlockAndTintGetter g, FrapiStub_BlockPos p, FrapiStub_BlockState s, FrapiStub_ModelData d) { return d; }
        default Object getRenderTypes(FrapiStub_BlockState s, FrapiStub_RandomSource r, FrapiStub_ModelData d) { return List.of(); }
        default List<FrapiStub_BakedQuad> getQuads(FrapiStub_BlockState s, FrapiStub_Direction d, FrapiStub_RandomSource r, FrapiStub_ModelData md, FrapiStub_RenderType rt) { return List.of(); }
        default boolean useAmbientOcclusion(FrapiStub_BlockState s, FrapiStub_RenderType rt) { return true; }
        default List<FrapiStub_BakedModel> getRenderPasses(FrapiStub_ItemStack st, boolean f) { return List.of(); }
        default List<FrapiStub_RenderType> getRenderTypes(FrapiStub_ItemStack st, boolean f) { return List.of(); }
    }

    private static final class FrapiStubRemappingClassLoader extends ClassLoader {
        private static final String HELPER_DOT = "io.github.lijiahua1024.rotcennoc.kernel.bridge.FrapiClientModelHelper";
        private final Map<String, String> stubInternalToTarget;
        private final Map<String, String> targetDotToStubInternal;

        FrapiStubRemappingClassLoader(ClassLoader parent) {
            super(parent);
            Map<String, String> forward = new LinkedHashMap<>();
            register(forward, FrapiStub_BlockPos.class, "net/minecraft/core/BlockPos");
            register(forward, FrapiStub_ChunkPos.class, "net/minecraft/world/level/ChunkPos");
            register(forward, FrapiStub_ModelData.class, "net/minecraftforge/client/model/data/ModelData");
            register(forward, FrapiStub_ModelDataManager.class, "net/minecraftforge/client/model/data/ModelDataManager");
            register(forward, FrapiStub_LevelRenderer.class, "net/minecraft/client/renderer/LevelRenderer");
            register(forward, FrapiStub_ClientLevel.class, "net/minecraft/client/multiplayer/ClientLevel");
            register(forward, FrapiStub_Minecraft.class, "net/minecraft/client/Minecraft");
            register(forward, FrapiStub_BlockAndTintGetter.class, "net/minecraft/world/level/BlockAndTintGetter");
            register(forward, FrapiStub_BlockState.class, "net/minecraft/world/level/block/state/BlockState");
            register(forward, FrapiStub_Direction.class, "net/minecraft/core/Direction");
            register(forward, FrapiStub_RandomSource.class, "net/minecraft/util/RandomSource");
            register(forward, FrapiStub_RenderType.class, "net/minecraft/client/renderer/RenderType");
            register(forward, FrapiStub_ItemStack.class, "net/minecraft/world/item/ItemStack");
            register(forward, FrapiStub_ItemBlockRenderTypes.class, "net/minecraft/client/renderer/ItemBlockRenderTypes");
            register(forward, FrapiStub_BakedQuad.class, "net/minecraft/client/renderer/block/model/BakedQuad");
            register(forward, FrapiStub_BakedModel.class, "net/minecraft/client/resources/model/BakedModel");
            this.stubInternalToTarget = Collections.unmodifiableMap(forward);
            Map<String, String> reverse = new LinkedHashMap<>();
            for (Map.Entry<String, String> e : forward.entrySet()) {
                reverse.put(e.getValue().replace('/', '.'), e.getKey());
            }
            this.targetDotToStubInternal = Collections.unmodifiableMap(reverse);
        }

        private static void register(Map<String, String> map, Class<?> stubCls, String targetInternal) {
            map.put(stubCls.getName().replace('.', '/'), targetInternal);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded == null) {
                    if (HELPER_DOT.equals(name)) {
                        byte[] raw = readResourceBytes(HELPER_DOT.replace('.', '/') + ".class");
                        loaded = defineClass(name, raw, 0, raw.length);
                    } else if (targetDotToStubInternal.containsKey(name)) {
                        String stubInternal = targetDotToStubInternal.get(name);
                        byte[] stubBytes = readResourceBytes(stubInternal + ".class");
                        ClassWriter cw = new ClassWriter(0);
                        ClassVisitor stripNest = new ClassVisitor(Opcodes.ASM9, cw) {
                            @Override public void visitNestHost(String nestHost) {}
                            @Override public void visitNestMember(String nestMember) {}
                            @Override public void visitOuterClass(String owner, String mName, String mDesc) {}
                            @Override public void visitInnerClass(String n, String outer, String inner, int access) {}
                        };
                        new ClassReader(stubBytes).accept(
                            new ClassRemapper(stripNest, new SimpleRemapper(stubInternalToTarget)), 0
                        );
                        byte[] remapped = cw.toByteArray();
                        loaded = defineClass(name, remapped, 0, remapped.length);
                    } else {
                        return super.loadClass(name, resolve);
                    }
                }
                if (resolve) {
                    resolveClass(loaded);
                }
                return loaded;
            }
        }

        private byte[] readResourceBytes(String path) throws ClassNotFoundException {
            try (InputStream is = getParent().getResourceAsStream(path)) {
                if (is == null) {
                    throw new ClassNotFoundException("Missing class resource: " + path);
                }
                return is.readAllBytes();
            } catch (IOException e) {
                throw new ClassNotFoundException("Failed reading resource: " + path, e);
            }
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void t26_threading_d3_frapiModelDataRefreshLosesConcurrentOffThreadUpdates() throws Exception {
        FrapiStubRemappingClassLoader cl = new FrapiStubRemappingClassLoader(KernelThreadingReviewTest.class.getClassLoader());
        Class<?> cBlockPos = Class.forName("net.minecraft.core.BlockPos", true, cl);
        Class<?> cMdm = Class.forName("net.minecraftforge.client.model.data.ModelDataManager", true, cl);
        Class<?> cLevelRenderer = Class.forName("net.minecraft.client.renderer.LevelRenderer", true, cl);
        Class<?> cClientLevel = Class.forName("net.minecraft.client.multiplayer.ClientLevel", true, cl);
        Class<?> cMinecraft = Class.forName("net.minecraft.client.Minecraft", true, cl);
        Class<?> cHelper = Class.forName("io.github.lijiahua1024.rotcennoc.kernel.bridge.FrapiClientModelHelper", true, cl);

        Constructor<?> bpCtor = cBlockPos.getConstructor(int.class, int.class, int.class);
        Object mdm = cMdm.getConstructor().newInstance();
        Method mRequestUpdate = cMdm.getMethod("requestModelDataUpdate", cBlockPos);
        Method mIsEmpty = cMdm.getMethod("isEmpty");

        Object levelRenderer = cLevelRenderer.getConstructor().newInstance();
        Set<String> dirtyMarked = (Set<String>) cLevelRenderer.getField("dirtyMarked").get(levelRenderer);
        Object clientLevel = cClientLevel.getConstructor(cMdm).newInstance(mdm);

        Object mc = cMinecraft.getConstructor().newInstance();
        cMinecraft.getField("levelRenderer").set(mc, levelRenderer);
        cMinecraft.getField("level").set(mc, clientLevel);
        cMinecraft.getField("INSTANCE").set(null, mc);

        Method mRefresh = cHelper.getDeclaredMethod("refreshModelDataOnMainThread", Object.class);
        mRefresh.setAccessible(true);

        int workers = 4;
        int perWorker = 800;
        int totalExpected = workers * perWorker;
        CyclicBarrier startBarrier = new CyclicBarrier(workers + 1);
        AtomicBoolean workersDone = new AtomicBoolean(false);
        ExecutorService pool = Executors.newFixedThreadPool(workers);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int w = 0; w < workers; w++) {
                final int workerId = w;
                futures.add(pool.submit(() -> {
                    startBarrier.await(10, TimeUnit.SECONDS);
                    for (int i = 0; i < perWorker; i++) {
                        int chunkX = (i & 3) << 4;
                        Object bp = bpCtor.newInstance(chunkX + workerId, i, 0);
                        mRequestUpdate.invoke(mdm, bp);
                    }
                    return null;
                }));
            }

            startBarrier.await(10, TimeUnit.SECONDS);
            while (!workersDone.get()) {
                mRefresh.invoke(null, clientLevel);
                boolean allDone = true;
                for (Future<?> f : futures) {
                    if (!f.isDone()) {
                        allDone = false;
                        break;
                    }
                }
                if (allDone) {
                    workersDone.set(true);
                }
            }
            for (Future<?> f : futures) {
                f.get(15, TimeUnit.SECONDS);
            }
            // Final drain on simulated client main thread after all off-thread updates completed
            mRefresh.invoke(null, clientLevel);
        } finally {
            pool.shutdownNow();
        }

        assertTrue((Boolean) mIsEmpty.invoke(mdm), "needModelDataRefresh must be completely drained");
        assertEquals(
            totalExpected,
            dirtyMarked.size(),
            "Every off-thread BlockPos drained from needModelDataRefresh must be marked dirty via LevelRenderer.setBlocksDirty"
        );
    }

    // =========================================================================
    // Defect 4: ModStateManager constructor unsafe this-escape
    // =========================================================================

    @Test
    void t26_threading_d4_modStateManagerConstructorUnsafeThisEscape() throws Exception {
        Field instField = ModStateManager.class.getDeclaredField("INSTANCE");
        instField.setAccessible(true);
        Object savedInstance = instField.get(null);
        try {
            AtomicReference<Throwable> readerError = new AtomicReference<>();
            for (int round = 0; round < 16 && readerError.get() == null; round++) {
                instField.set(null, null);
                CyclicBarrier barrier = new CyclicBarrier(2);
                AtomicBoolean ctorDone = new AtomicBoolean(false);
                ExecutorService pool = Executors.newFixedThreadPool(2);
                try {
                    Future<?> reader = pool.submit(() -> {
                        try {
                            barrier.await(10, TimeUnit.SECONDS);
                            ModStateManager observed = null;
                            while (observed == null && !ctorDone.get()) {
                                observed = (ModStateManager) instField.get(null);
                            }
                            if (observed != null) {
                                List<?> states = observed.getStates(ModLoadingPhase.GATHER);
                                assertNotNull(states);
                            }
                        } catch (Throwable t) {
                            readerError.compareAndSet(null, t);
                        }
                    });
                    Future<?> writer = pool.submit(() -> {
                        try {
                            barrier.await(10, TimeUnit.SECONDS);
                            new ModStateManager();
                        } catch (Throwable t) {
                            readerError.compareAndSet(null, t);
                        } finally {
                            ctorDone.set(true);
                        }
                    });
                    writer.get(15, TimeUnit.SECONDS);
                    reader.get(15, TimeUnit.SECONDS);
                } finally {
                    pool.shutdownNow();
                }
            }
            if (readerError.get() != null) {
                fail("ModStateManager published partially constructed INSTANCE before stateMap initialization", readerError.get());
            }
        } finally {
            instField.set(null, savedInstance);
        }
    }

    // =========================================================================
    // Defect 5: LanguageLoadingProvider concurrent reload vs query race
    // =========================================================================

    @Test
    void t26_threading_d5_languageLoadingProviderConcurrentReloadRace() throws Exception {
        LanguageLoadingProvider provider = new LanguageLoadingProvider();
        List<String> baselineNames = provider.applyForEach(IModLanguageProvider::name).toList();
        assertFalse(baselineNames.isEmpty(), "LanguageLoadingProvider must discover baseline providers on test classpath");

        List<ModFile> nonEmptyTrigger = Collections.singletonList((ModFile) null);
        AtomicBoolean reloadDone = new AtomicBoolean(false);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        int readers = 4;
        CyclicBarrier barrier = new CyclicBarrier(readers + 1);
        ExecutorService pool = Executors.newFixedThreadPool(readers + 1);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int r = 0; r < readers; r++) {
                futures.add(pool.submit(() -> {
                    try {
                        barrier.await(10, TimeUnit.SECONDS);
                        while (!reloadDone.get() && failure.get() == null) {
                            List<String> viaApply = provider.applyForEach(lp -> lp != null ? lp.name() : null).toList();
                            if (viaApply.isEmpty() || viaApply.contains(null)) {
                                throw new AssertionError("Observed transient empty/null languageProviders snapshot: " + viaApply);
                            }
                            List<String> viaForEach = new ArrayList<>();
                            provider.forEach(lp -> viaForEach.add(lp.name()));
                            if (viaForEach.isEmpty() || viaForEach.contains(null)) {
                                throw new AssertionError("Observed transient empty/null forEach iteration: " + viaForEach);
                            }
                        }
                    } catch (Throwable t) {
                        failure.compareAndSet(null, t);
                    }
                }));
            }

            futures.add(pool.submit(() -> {
                try {
                    barrier.await(10, TimeUnit.SECONDS);
                    for (int i = 0; i < 150 && failure.get() == null; i++) {
                        provider.addAdditionalLanguages(nonEmptyTrigger);
                    }
                } catch (Throwable t) {
                    failure.compareAndSet(null, t);
                } finally {
                    reloadDone.set(true);
                }
            }));

            for (Future<?> f : futures) {
                f.get(20, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        if (failure.get() != null) {
            fail("LanguageLoadingProvider threw or exposed empty state during concurrent reload", failure.get());
        }
    }

    // =========================================================================
    // Defect 6: SrgToIntermediaryMapper concurrent loadHierarchy vs lookup race
    // =========================================================================

    @Test
    void t26_threading_d6_srgMapperConcurrentHierarchyLoadAndLookupRace(@TempDir Path tempDir) throws Exception {
        Path jarA = tempDir.resolve("hier-a.jar");
        Path jarB = tempDir.resolve("hier-b.jar");
        String pkg = "io/github/lijiahua1024/rotcennoc/kernel/t26/hier/";
        int classCount = 96;

        String[] earlyItfs = new String[6];
        for (int i = 0; i < earlyItfs.length; i++) {
            earlyItfs[i] = pkg + "ItfEarly" + i;
        }
        String[] lateItfs = new String[12];
        for (int i = 0; i < lateItfs.length; i++) {
            lateItfs[i] = pkg + "ItfLate" + i;
        }

        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(jarA))) {
            for (int c = 0; c < classCount; c++) {
                String name = pkg + "Sub" + c;
                String sup = (c == 0) ? "java/lang/Object" : (pkg + "Sub" + (c - 1));
                writeZipClass(zos, name, buildEmptyClassWithHierarchy(name, sup, earlyItfs));
            }
        }
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(jarB))) {
            for (int c = 0; c < classCount; c++) {
                String name = pkg + "Sub" + c;
                String sup = (c == 0) ? "java/lang/Object" : (pkg + "Sub" + (c - 1));
                writeZipClass(zos, name, buildEmptyClassWithHierarchy(name, sup, lateItfs));
            }
            for (int e = 0; e < classCount; e++) {
                String extra = pkg + "Extra" + e;
                writeZipClass(zos, extra, buildEmptyClassWithHierarchy(extra, pkg + "Sub" + e, lateItfs));
            }
        }

        AtomicReference<Throwable> failure = new AtomicReference<>();
        for (int round = 0; round < 15 && failure.get() == null; round++) {
            SrgToIntermediaryMapper mapper = new SrgToIntermediaryMapper();
            mapper.loadHierarchy(jarA);

            AtomicBoolean writerDone = new AtomicBoolean(false);
            int readers = 4;
            CyclicBarrier barrier = new CyclicBarrier(readers + 1);
            ExecutorService pool = Executors.newFixedThreadPool(readers + 1);
            try {
                List<Future<?>> futures = new ArrayList<>();
                for (int r = 0; r < readers; r++) {
                    final int readerId = r;
                    futures.add(pool.submit(() -> {
                        try {
                            barrier.await(10, TimeUnit.SECONDS);
                            int step = readerId;
                            while (!writerDone.get() && failure.get() == null) {
                                String owner = pkg + "Sub" + ((step++) % classCount);
                                assertEquals("m_90001_", mapper.mapMethodName(owner, "m_90001_", "()V"));
                                assertEquals("m_90002_", mapper.mapMethodNameBySrgOnly(owner, "m_90002_"));
                                assertEquals("f_80001_", mapper.mapFieldName(owner, "f_80001_"));
                                if ((step & 7) == 0) {
                                    Map<String, List<String>> snapshot = mapper.buildInterHierarchy();
                                    assertFalse(snapshot.isEmpty());
                                }
                            }
                        } catch (Throwable t) {
                            failure.compareAndSet(null, t);
                        }
                    }));
                }
                futures.add(pool.submit(() -> {
                    try {
                        barrier.await(10, TimeUnit.SECONDS);
                        mapper.loadHierarchy(jarB);
                    } catch (Throwable t) {
                        failure.compareAndSet(null, t);
                    } finally {
                        writerDone.set(true);
                    }
                }));

                for (Future<?> f : futures) {
                    f.get(15, TimeUnit.SECONDS);
                }
            } finally {
                pool.shutdownNow();
            }
        }

        if (failure.get() != null) {
            fail("SrgToIntermediaryMapper failed under concurrent loadHierarchy and lookup", failure.get());
        }
    }

    // =========================================================================
    // Audited Clean Paths C1-C6: Active Multi-Threaded Verification
    // =========================================================================

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void t26_threading_clean1_eventSubclassApplierAndBusConcurrentDispatch() throws Exception {
        Map<String, String> superMap = new HashMap<>();
        String baseEvent = EventSubclassApplier.EVENT_INTERNAL;
        Map<String, byte[]> syntheticClasses = new LinkedHashMap<>();

        ClassNode baseEventCn = new ClassNode();
        try (InputStream is = KernelThreadingReviewTest.class.getClassLoader().getResourceAsStream(baseEvent + ".class")) {
            assertNotNull(is);
            new ClassReader(is).accept(baseEventCn, 0);
        }
        assertTrue(EventSubclassApplier.transform(baseEventCn, superMap));
        ClassWriter baseCw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        baseEventCn.accept(baseCw);
        syntheticClasses.put(baseEvent.replace('/', '.'), baseCw.toByteArray());

        int subCount = 8;
        String[] subDots = new String[subCount];
        for (int i = 0; i < subCount; i++) {
            String internal = "io/github/lijiahua1024/rotcennoc/kernel/t26/ev/SynEvent" + i;
            String parent = (i == 0) ? baseEvent : "io/github/lijiahua1024/rotcennoc/kernel/t26/ev/SynEvent0";
            superMap.put(internal, parent);
            byte[] raw = buildEventSubclassBytes(internal, parent);
            ClassNode cn = new ClassNode();
            new ClassReader(raw).accept(cn, 0);
            assertTrue(EventSubclassApplier.transform(cn, superMap));
            ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
            cn.accept(cw);
            subDots[i] = internal.replace('/', '.');
            syntheticClasses.put(subDots[i], cw.toByteArray());
        }

        ClassLoader isolatedEventBusLoader = new ClassLoader(KernelThreadingReviewTest.class.getClassLoader()) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                synchronized (getClassLoadingLock(name)) {
                    Class<?> c = findLoadedClass(name);
                    if (c == null) {
                        if (syntheticClasses.containsKey(name)) {
                            byte[] b = syntheticClasses.get(name);
                            c = defineClass(name, b, 0, b.length);
                        } else if (name.startsWith("net.minecraftforge.eventbus.")) {
                            try (InputStream is = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                                if (is == null) throw new ClassNotFoundException(name);
                                byte[] b = is.readAllBytes();
                                c = defineClass(name, b, 0, b.length);
                            } catch (IOException e) {
                                throw new ClassNotFoundException(name, e);
                            }
                        } else {
                            return super.loadClass(name, resolve);
                        }
                    }
                    if (resolve) resolveClass(c);
                    return c;
                }
            }
        };

        Class<?> busBuilderCls = Class.forName("net.minecraftforge.eventbus.api.BusBuilder", true, isolatedEventBusLoader);
        Object builder = busBuilderCls.getMethod("builder").invoke(null);
        Object bus = builder.getClass().getMethod("build").invoke(builder);
        Class<?> iEventBusCls = Class.forName("net.minecraftforge.eventbus.api.IEventBus", true, isolatedEventBusLoader);
        Class<?> eventCls = Class.forName("net.minecraftforge.eventbus.api.Event", true, isolatedEventBusLoader);
        Class<?> priorityCls = Class.forName("net.minecraftforge.eventbus.api.EventPriority", true, isolatedEventBusLoader);
        Object normalPriority = Enum.valueOf((Class) priorityCls, "NORMAL");
        Method addListener = iEventBusCls.getMethod("addListener", priorityCls, boolean.class, Class.class, Consumer.class);
        Method post = iEventBusCls.getMethod("post", eventCls);

        AtomicInteger received = new AtomicInteger();
        int threads = 8;
        int postsPerThread = 150;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                final int tid = t;
                futures.add(pool.submit((Callable<Void>) () -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    Class subCls = Class.forName(subDots[tid], true, isolatedEventBusLoader);
                    Consumer listener = ev -> received.incrementAndGet();
                    addListener.invoke(bus, normalPriority, Boolean.FALSE, subCls, listener);
                    Constructor<?> ctor = subCls.getConstructor();
                    for (int k = 0; k < postsPerThread; k++) {
                        Object ev = ctor.newInstance();
                        post.invoke(bus, ev);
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
        assertTrue(received.get() >= threads * postsPerThread, "All concurrent EventBus posts must be delivered");
    }

    public static final class BridgedSampleModel implements FabricBakedModel {
        @Override
        public boolean isVanillaAdapter() {
            return ArtynisFrapiBridge.isVanillaAdapter(this);
        }
    }

    @Test
    void t26_threading_clean2_frapiBridgeThreadLocalItemBypassIsolation() throws Exception {
        assertTrue(ArtynisFrapiBridge.isFrapiAvailable(), "FRAPI must be available on kernel test classpath");
        BridgedSampleModel sharedOther = new BridgedSampleModel();
        int threads = 8;
        int iterations = 2500;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit((Callable<Void>) () -> {
                    BridgedSampleModel ownModel = new BridgedSampleModel();
                    barrier.await(10, TimeUnit.SECONDS);
                    for (int i = 0; i < iterations; i++) {
                        assertFalse(ArtynisFrapiBridge.isVanillaAdapter(ownModel));
                        assertTrue(ArtynisFrapiBridge.isBridgedModel(ownModel));
                        ArtynisFrapiBridge.beginItemRenderVanillaBypass(ownModel);
                        try {
                            assertTrue(ArtynisFrapiBridge.isVanillaAdapter(ownModel));
                            assertFalse(ArtynisFrapiBridge.isVanillaAdapter(sharedOther));
                        } finally {
                            ArtynisFrapiBridge.endItemRenderVanillaBypass(ownModel);
                        }
                        assertFalse(ArtynisFrapiBridge.isVanillaAdapter(ownModel));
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

    @Test
    @SuppressWarnings("unchecked")
    void t26_threading_clean3_compatHooksAndAdaptRuntimeConcurrentDispatch() throws Exception {
        String hookId = "artynis:t26/threading_flag";
        Operation<String> forgeOp = args -> args[0] + "|" + args[1] + "|" + args[2];
        Operation<String> bound = (Operation<String>) ArtynisAdaptRuntime.bindOperation(
            forgeOp,
            new Object[]{"init0", "forgeExtra", "init2"},
            new int[]{0, -1, 1}
        );
        String traceId = "t26:threading_trace";
        ArtynisAdaptRuntime.registerAdapted(traceId);

        int threads = 8;
        int callsPerThread = 2500;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                final int tid = t;
                futures.add(pool.submit((Callable<Void>) () -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    CompatHooks.register(hookId, java.util.function.BooleanSupplier.class, () -> tid == 3);
                    for (int i = 0; i < callsPerThread; i++) {
                        String a0 = "t" + tid + "_" + i;
                        String a1 = "v" + i;
                        String out = bound.call(a0, a1);
                        assertEquals(a0 + "|forgeExtra|" + a1, out);
                        ArtynisAdaptRuntime.recordExecution(traceId);
                        if ((i & 31) == 0) {
                            CompatHooks.getAll(hookId, java.util.function.BooleanSupplier.class);
                        }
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
        assertTrue(CompatHooks.anyBoolean(hookId));
        assertEquals((long) threads * callsPerThread, ArtynisAdaptRuntime.getExecutionCount(traceId));
    }

    @Test
    void t26_threading_clean4_zipSecureJarAndJarVersionLookupConcurrentReads(@TempDir Path tempDir) throws Exception {
        Path jarPath = tempDir.resolve("t26-secure-sample.jar");
        Manifest mf = new Manifest();
        mf.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        mf.getMainAttributes().put(Attributes.Name.IMPLEMENTATION_VERSION, "26.4.0");
        mf.getMainAttributes().put(Attributes.Name.SPECIFICATION_VERSION, "1.0");

        String sampleInternal = "io/github/lijiahua1024/rotcennoc/kernel/t26/jar/SampleEntry";
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(jarPath))) {
            zos.putNextEntry(new ZipEntry(JarFile.MANIFEST_NAME));
            mf.write(zos);
            zos.closeEntry();

            writeZipClass(zos, sampleInternal, buildSimpleClassBytes(sampleInternal, 42));
            writeZipClass(zos, "io/github/lijiahua1024/rotcennoc/kernel/t26/jar/sub/SecondEntry",
                buildSimpleClassBytes("io/github/lijiahua1024/rotcennoc/kernel/t26/jar/sub/SecondEntry", 43));

            zos.putNextEntry(new ZipEntry("META-INF/services/java.lang.Runnable"));
            zos.write((sampleInternal.replace('/', '.') + "\n").getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        try (ZipSecureJar secureJar = ZipSecureJar.from(jarPath, "t26.secure.sample");
             URLClassLoader urlCl = new URLClassLoader(new URL[]{jarPath.toUri().toURL()}, null)) {
            Class<?> loadedEntry = Class.forName(sampleInternal.replace('/', '.'), true, urlCl);
            int threads = 8;
            int loops = 400;
            CyclicBarrier barrier = new CyclicBarrier(threads);
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            try {
                List<Future<?>> futures = new ArrayList<>();
                for (int t = 0; t < threads; t++) {
                    futures.add(pool.submit((Callable<Void>) () -> {
                        barrier.await(10, TimeUnit.SECONDS);
                        for (int i = 0; i < loops; i++) {
                            Set<String> pkgs = secureJar.getPackages();
                            assertEquals(2, pkgs.size());
                            assertEquals("t26.secure.sample", secureJar.moduleDataProvider().descriptor().name());
                            assertFalse(secureJar.getProviders().isEmpty());
                            assertTrue(secureJar.moduleDataProvider().findFile(sampleInternal + ".class").isPresent());
                            assertEquals(Optional.of("26.4.0"), JarVersionLookupHandler.getImplementationVersion(loadedEntry));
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

    @Test
    void t26_threading_clean5_d32BridgeThreadLocalScopeAndOriginReaderIsolation() throws Exception {
        JsonObject plainIngredient = new JsonObject();
        plainIngredient.addProperty("item", "minecraft:stone");

        int threads = 8;
        int iterations = 3000;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                final boolean fabricThread = (t % 2 == 0);
                futures.add(pool.submit((Callable<Void>) () -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    for (int i = 0; i < iterations; i++) {
                        assertFalse(ArtynisD32Bridge.isInFabricDataScope());
                        if (fabricThread) {
                            ArtynisD32Bridge.enterFabricDataScope();
                            ArtynisD32Bridge.enterFabricDataScope();
                            try {
                                assertTrue(ArtynisD32Bridge.isInFabricDataScope());
                                assertTrue(ArtynisD32Bridge.shouldUseVanillaIngredientParsing(plainIngredient));
                            } finally {
                                ArtynisD32Bridge.exitFabricDataScope();
                                assertTrue(ArtynisD32Bridge.isInFabricDataScope());
                                ArtynisD32Bridge.exitFabricDataScope();
                            }
                            assertFalse(ArtynisD32Bridge.isInFabricDataScope());
                        } else {
                            assertFalse(ArtynisD32Bridge.isInFabricDataScope());
                            assertFalse(ArtynisD32Bridge.shouldUseVanillaIngredientParsing(plainIngredient));
                        }

                        ArtynisD32Bridge.setCurrentRegistryEntryFabric(fabricThread);
                        assertEquals(fabricThread, ArtynisD32Bridge.consumeCurrentRegistryEntryFabric());
                        assertFalse(ArtynisD32Bridge.consumeCurrentRegistryEntryFabric());

                        BufferedReader baseReader = new BufferedReader(new StringReader("{}"));
                        if (fabricThread) {
                            BufferedReader wrapped = new ArtynisD32Bridge.FabricOriginBufferedReader(baseReader);
                            assertTrue(ArtynisD32Bridge.isFabricModReader(wrapped));
                        } else {
                            assertFalse(ArtynisD32Bridge.isFabricModReader(baseReader));
                        }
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

    @Test
    void t26_threading_clean6_collisionDispatchConcurrentCallerClassification(@TempDir Path tempDir) throws Exception {
        int threads = 8;
        Path[] jars = new Path[threads];
        URLClassLoader[] loaders = new URLClassLoader[threads];
        Class<?>[] callerClasses = new Class<?>[threads];
        Method[] callerMethods = new Method[threads];

        try {
            for (int t = 0; t < threads; t++) {
                jars[t] = tempDir.resolve("dispatch-caller-" + t + ".jar");
                String callerInternal = "t26ext/disp/Caller" + t;
                try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(jars[t]))) {
                    writeZipClass(zos, callerInternal, buildCollisionCallerBytes(callerInternal));
                }
                if (t % 2 == 0) {
                    ArtynisCollisionDispatch.registerForgeCodeSource(jars[t]);
                }
                loaders[t] = new URLClassLoader(
                    new URL[]{jars[t].toUri().toURL()},
                    KernelThreadingReviewTest.class.getClassLoader()
                );
                callerClasses[t] = Class.forName(callerInternal.replace('/', '.'), true, loaders[t]);
                callerMethods[t] = callerClasses[t].getMethod("queryIsFabric", Class.class);
            }

            CyclicBarrier barrier = new CyclicBarrier(threads);
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            try {
                List<Future<?>> futures = new ArrayList<>();
                for (int t = 0; t < threads; t++) {
                    final int tid = t;
                    final boolean expectForge = (tid % 2 == 0);
                    futures.add(pool.submit((Callable<Void>) () -> {
                        barrier.await(10, TimeUnit.SECONDS);
                        for (int i = 0; i < 2000; i++) {
                            if ((i & 255) == 0) {
                                ArtynisCollisionDispatch.registerForgeCodeSource(tempDir.resolve("extra-forge-" + tid + "-" + i + ".jar"));
                            }
                            boolean isFab = (Boolean) callerMethods[tid].invoke(null, KernelThreadingReviewTest.class);
                            assertEquals(!expectForge, isFab);
                            assertEquals(expectForge, ArtynisCollisionDispatch.isForgeClass(callerClasses[tid]));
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
        } finally {
            for (URLClassLoader cl : loaders) {
                if (cl != null) cl.close();
            }
        }
    }

    // =========================================================================
    // Bytecode helpers
    // =========================================================================

    private static void writeZipClass(ZipOutputStream zos, String internalName, byte[] bytes) throws IOException {
        zos.putNextEntry(new ZipEntry(internalName + ".class"));
        zos.write(bytes);
        zos.closeEntry();
    }

    private static byte[] buildSimpleClassBytes(String internalName, int addConst) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        MethodVisitor init = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();

        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "work", "(I)I", null, null);
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ILOAD, 1);
        mv.visitLdcInsn(addConst);
        mv.visitInsn(Opcodes.IADD);
        mv.visitInsn(Opcodes.IRETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildEmptyClassWithHierarchy(String internalName, String superInternal, String[] interfaces) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, superInternal, interfaces);
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildEventSubclassBytes(String internalName, String superInternal) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, superInternal, null);
        MethodVisitor init = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, superInternal, "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(1, 1);
        init.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildCollisionCallerBytes(String internalName) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        MethodVisitor mv = cw.visitMethod(
            Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
            "queryIsFabric",
            "(Ljava/lang/Class;)Z",
            null,
            null
        );
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0);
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
}
