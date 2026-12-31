package io.github.lijiahua1024.rotcennoc.kernel.bridge;

import io.github.lijiahua1024.rotcennoc.kernel.ArtynisMixinErrorHandler;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.ArtynisAdaptRuntime;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatContext;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatHooks;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatModView;
import io.github.lijiahua1024.rotcennoc.kernel.cache.PlayerCacheProvisioner;
import io.github.lijiahua1024.rotcennoc.kernel.compat.CompatManager;
import io.github.lijiahua1024.rotcennoc.kernel.compat.CompatPackLoader;
import io.github.lijiahua1024.rotcennoc.kernel.mod.ForgeModDiscoverer;
import io.github.lijiahua1024.rotcennoc.kernel.patch.EventSubclassApplier;
import io.github.lijiahua1024.rotcennoc.kernel.patch.FmlBytecodeTransforms;
import io.github.lijiahua1024.rotcennoc.kernel.patch.SafeClassWriter;
import io.github.lijiahua1024.rotcennoc.kernel.remap.ArtynisReflectionBridge;
import io.github.lijiahua1024.rotcennoc.kernel.remap.ForgeModRemapper;
import io.github.lijiahua1024.rotcennoc.kernel.remap.ForgeModelFrapiSynthesizer;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import net.fabricmc.fabric.api.renderer.v1.Renderer;
import net.fabricmc.fabric.api.renderer.v1.RendererAccess;
import net.fabricmc.fabric.api.renderer.v1.material.BlendMode;
import net.fabricmc.fabric.api.renderer.v1.material.MaterialFinder;
import net.fabricmc.fabric.api.renderer.v1.material.RenderMaterial;
import net.fabricmc.fabric.api.renderer.v1.mesh.MeshBuilder;
import net.fabricmc.fabric.api.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.api.renderer.v1.model.FabricBakedModel;
import net.fabricmc.fabric.api.renderer.v1.render.RenderContext;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.block.model.ItemTransforms;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.fml.loading.ImmediateWindowHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Task 26 (direction: errors) reproduction and clean-path verification suite.
 */
public final class T26ErrorsKernelTest {

    private static final String FORGE_GET_QUADS_5_DESC =
            "(Lnet/minecraft/class_2680;Lnet/minecraft/class_2350;Lnet/minecraft/class_5819;"
                    + "Lnet/minecraftforge/client/model/data/ModelData;Lnet/minecraft/class_1921;)Ljava/util/List;";

    @AfterEach
    void cleanup() {
        CompatHooks.clearForTest();
        ArtynisMixinErrorHandler.clearRecorded();
    }

    // ==================== Defect E1: FrapiClientModelHelper ====================

    @Test
    void t26_errors_e1_frapiHelperEnsureInitFailsFastWithoutLatching() throws Exception {
        Field fInit = FrapiClientModelHelper.class.getDeclaredField("initialized");
        fInit.setAccessible(true);
        boolean prevInit = fInit.getBoolean(null);
        fInit.setBoolean(null, false);
        try {
            // In :kernel:test, Forge universal (ModelData / ModelDataManager) is absent.
            // ensureInit() must fail fast instead of swallowing Throwable and latching initialized=true.
            assertThrows(RuntimeException.class, FrapiClientModelHelper::ensureInit,
                    "FrapiClientModelHelper.ensureInit() must not swallow reflection init failures");
            assertFalse(fInit.getBoolean(null),
                    "Failed FrapiClientModelHelper.ensureInit() must not latch initialized=true");
        } finally {
            fInit.setBoolean(null, prevInit);
        }
    }

    // ==================== Defect E2: FrapiEmitterImpl ====================

    @Test
    void t26_errors_e2_frapiEmitterPropagatesBlockAndQuadExceptionsWithoutSwallowing() throws Exception {
        ensureDummyFrapiRendererRegistered();

        Field fInit = FrapiClientModelHelper.class.getDeclaredField("initialized");
        fInit.setAccessible(true);
        boolean prevInit = fInit.getBoolean(null);
        Method prevGetRenderTypes = FrapiClientModelHelper.mModelGetRenderTypes;
        Method prevGetQuads5 = FrapiClientModelHelper.mModelGetQuads5;
        Method prevBakedQuadHasAo = FrapiClientModelHelper.mBakedQuadHasAo;

        try {
            fInit.setBoolean(null, true);
            FrapiClientModelHelper.mModelGetRenderTypes = StubThrowingForgeModel.class.getMethod(
                    "forgeGetRenderTypes", BlockState.class, RandomSource.class, Object.class
            );
            FrapiClientModelHelper.mModelGetQuads5 = StubThrowingForgeModel.class.getMethod(
                    "forgeGetQuads5", BlockState.class, Direction.class, RandomSource.class, Object.class, RenderType.class
            );
            FrapiClientModelHelper.mBakedQuadHasAo = ThrowingAoQuad.class.getMethod("forgeHasAo");

            // 1) emitBlockQuads must propagate unwrapped target exception without falling back to 3-arg vanilla quads
            StubThrowingForgeModel throwingModel = new StubThrowingForgeModel();
            RenderContext ctx = makeDummyRenderContext();
            IllegalStateException blockEx = assertThrowsExactly(
                    IllegalStateException.class,
                    () -> FrapiEmitterImpl.emitBlockQuads(
                            throwingModel, null, null, null, () -> RandomSource.create(1L), ctx
                    ),
                    "emitBlockQuads must propagate unwrapped IllegalStateException instead of emitFallbackVanillaQuads"
            );
            assertEquals("t26_errors_block_rt_boom", blockEx.getMessage());
            assertEquals(0, throwingModel.vanilla3ArgQuadsCalls,
                    "emitBlockQuads must never silently fall back to 3-arg getQuads on exception");

            // 2) emitQuadList must propagate unwrapped target exception from BakedQuad#hasAmbientOcclusion()
            Method emitQuadList = FrapiEmitterImpl.class.getDeclaredMethod(
                    "emitQuadList",
                    QuadEmitter.class,
                    MaterialFinder.class,
                    BlendMode.class,
                    boolean.class,
                    List.class,
                    Direction.class,
                    RenderMaterial.class,
                    RenderMaterial.class
            );
            emitQuadList.setAccessible(true);
            RenderMaterial dummyMat = makeDummyMaterial();
            IllegalStateException aoEx = assertThrowsExactly(
                    IllegalStateException.class,
                    () -> invokeUnwrapped(
                            emitQuadList,
                            null,
                            makeDummyQuadEmitter(),
                            makeDummyMaterialFinder(dummyMat),
                            null,
                            true,
                            List.of(new ThrowingAoQuad()),
                            Direction.UP,
                            dummyMat,
                            dummyMat
                    ),
                    "emitQuadList must propagate unwrapped IllegalStateException from BakedQuad#hasAmbientOcclusion"
            );
            assertEquals("t26_errors_quad_ao_boom", aoEx.getMessage());
        } finally {
            FrapiClientModelHelper.mModelGetRenderTypes = prevGetRenderTypes;
            FrapiClientModelHelper.mModelGetQuads5 = prevGetQuads5;
            FrapiClientModelHelper.mBakedQuadHasAo = prevBakedQuadHasAo;
            fInit.setBoolean(null, prevInit);
        }
    }

    // ==================== Defect E3: Bytecode Hierarchy & Frame Readers ====================

    @Test
    void t26_errors_e3_bytecodeHierarchyAndFrameReadersExposeCorruptAndUnreadableStreams() {
        ClassNode modelChild = makeModelCandidate("t26/errors/ChildModel", "t26/errors/CorruptModelParent");

        ClassLoader corruptParentLoader = new ClassLoader(null) {
            @Override
            public InputStream getResourceAsStream(String name) {
                if ("t26/errors/CorruptModelParent.class".equals(name)) {
                    return new ByteArrayInputStream(new byte[]{(byte) 0xCA, (byte) 0xFE, 0x01, 0x02});
                }
                return null;
            }
        };

        assertThrows(
                RuntimeException.class,
                () -> ForgeModelFrapiSynthesizer.injectIfForgeBakedModel(
                        modelChild, Map.of(), Map.of(), corruptParentLoader
                ),
                "readHeaderParents must not swallow ClassReader exceptions on corrupt parent .class bytes"
        );

        ClassLoader ioErrorLoader = new ClassLoader(null) {
            @Override
            public InputStream getResourceAsStream(String name) {
                if (name.startsWith("t26/errors/IoFail")) {
                    return new InputStream() {
                        @Override
                        public int read() throws IOException {
                            throw new IOException("t26_errors_simulated_io_failure: " + name);
                        }
                    };
                }
                return null;
            }
        };

        ClassNode ioModelChild = makeModelCandidate("t26/errors/ChildModelIo", "t26/errors/IoFailParent");
        assertThrows(
                UncheckedIOException.class,
                () -> ForgeModelFrapiSynthesizer.injectIfForgeBakedModel(
                        ioModelChild, Map.of(), Map.of(), ioErrorLoader
                ),
                "readHeaderParents must throw UncheckedIOException when reading an existing .class stream fails"
        );

        assertThrows(
                UncheckedIOException.class,
                () -> EventSubclassApplier.isSubclassOfEvent("t26/errors/IoFailEventParent", Map.of(), ioErrorLoader),
                "EventSubclassApplier.readSuperNameFromLoader must throw UncheckedIOException on stream I/O failure"
        );

        assertThrows(
                UncheckedIOException.class,
                () -> SafeClassWriter.fromMapAndClassLoader(null, ioErrorLoader).findClassBytes("t26/errors/IoFailFrame"),
                "SafeClassWriter.readFromClassLoader must throw UncheckedIOException on stream I/O failure"
        );

        // Genuinely absent optional parent resource (is == null) must continue to return false / null cleanly
        ClassNode absentChild = makeModelCandidate("t26/errors/AbsentChild", "t26/errors/MissingOptionalParent");
        assertFalse(ForgeModelFrapiSynthesizer.injectIfForgeBakedModel(
                absentChild, Map.of(), Map.of(), new ClassLoader(null) {}
        ));
    }

    // ==================== Defect E4: ForgeModRemapper & ArtynisForgeBootstrap ====================

    @Test
    void t26_errors_e4_remapJarRejectsMalformedDeclaredMixinConfigAndRegistryQueryExposesErrors(@TempDir Path tempDir)
            throws Exception {
        SrgToIntermediaryMapper mapper = createSyntheticMapper(tempDir);
        Path brokenJar = tempDir.resolve("t26-broken-mixin-mod.jar");
        byte[] dummyClassBytes = buildMinimalClass("t26/errors/DummyMod");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(brokenJar))) {
            zos.putNextEntry(new ZipEntry("t26/errors/DummyMod.class"));
            zos.write(dummyClassBytes);
            zos.closeEntry();

            zos.putNextEntry(new ZipEntry("t26_errors.mixins.json"));
            zos.write("{\"package\": \"t26.errors\", \"refmap\": \"t26_errors.refmap.json\", INVALID_JSON"
                    .getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();

            zos.putNextEntry(new ZipEntry("t26_errors.refmap.json"));
            zos.write("{\"mappings\": {}}".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        String sha = ForgeModDiscoverer.sha256File(brokenJar);

        Path remapDir = tempDir.resolve("remapped");
        String prevRemapProp = System.getProperty("artynis.remapped.dir");
        System.setProperty("artynis.remapped.dir", remapDir.toString());
        try {
            assertThrows(
                    IOException.class,
                    () -> ForgeModRemapper.remapJar(
                            brokenJar,
                            sha,
                            List.of("t26_errors.mixins.json"),
                            "t26_ctx",
                            mapper,
                            mapper.createRemapper(),
                            new FmlBytecodeTransforms(),
                            Map.of(),
                            Map.of(),
                            Map.of(),
                            getClass().getClassLoader()
                    ),
                    "ForgeModRemapper.remapJar must fail fast on malformed declared Mixin config JSON"
            );

            Path modsOut = remapDir.resolve("mods");
            if (Files.isDirectory(modsOut)) {
                try (Stream<Path> files = Files.list(modsOut)) {
                    assertTrue(files.noneMatch(p -> p.getFileName().toString().endsWith(".stamp")),
                            "Malformed declared Mixin config must never produce a valid .stamp cache entry");
                }
            }

            // Undeclared non-Mixin JSON files inside a valid mod jar must still be ignored cleanly
            Path validJar = tempDir.resolve("t26-valid-extra-json-mod.jar");
            try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(validJar))) {
                zos.putNextEntry(new ZipEntry("t26/errors/DummyMod.class"));
                zos.write(dummyClassBytes);
                zos.closeEntry();
                zos.putNextEntry(new ZipEntry("custom_metadata.json"));
                zos.write("not-a-json-object-at-all-just-custom-payload-bytes-over-twenty-chars"
                        .getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
            String validSha = ForgeModDiscoverer.sha256File(validJar);
            ForgeModRemapper.RemapSummary sum = ForgeModRemapper.remapJar(
                    validJar,
                    validSha,
                    List.of(),
                    "t26_ctx",
                    mapper,
                    mapper.createRemapper(),
                    new FmlBytecodeTransforms(),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    getClass().getClassLoader()
            );
            assertTrue(Files.isRegularFile(sum.remappedJarPath()));
        } finally {
            if (prevRemapProp != null) {
                System.setProperty("artynis.remapped.dir", prevRemapProp);
            } else {
                System.clearProperty("artynis.remapped.dir");
            }
        }

        // ArtynisForgeBootstrap#isCustomForgeRegistry must expose failure rather than swallowing Throwable -> false
        Method mIsCustom = ArtynisForgeBootstrap.class.getDeclaredMethod("isCustomForgeRegistry", ResourceLocation.class);
        mIsCustom.setAccessible(true);
        assertThrows(
                RuntimeException.class,
                () -> invokeUnwrapped(mIsCustom, null, new ResourceLocation("t26_errors", "custom_reg")),
                "isCustomForgeRegistry must propagate reflection/invocation errors instead of returning false"
        );
    }

    // ==================== Defect E5: Reflective Error & Target Exception Unwrapping ====================

    @Test
    void t26_errors_e5_reflectiveEntrypointsUnwrapTargetExceptionsAndPreserveErrorSeverity(@TempDir Path tempDir)
            throws Exception {
        // 1) CompatManager#instantiateAdapter must unwrap InvocationTargetException (preserving Error & RuntimeException)
        CompatPackLoader.DiscoveredPack errPack = writeCompatPack(
                tempDir.resolve("compat_err"),
                "t26_errors_err_adapter",
                ThrowingErrorCompatAdapter.class.getName()
        );
        CompatModView modView = new CompatManager.SimpleModView(Map.of("t26_demo_mod", "1.0.0"), Map.of());
        CompatManager mgrErr = CompatManager.createForTest(
                "server", modView, Map.of(), new HashMap<>(), name -> null, null, null, true
        );
        AssertionError adapterErr = assertThrowsExactly(
                AssertionError.class,
                () -> mgrErr.activateAndRunPhase1(
                        List.of(errPack), p -> {}, getClass().getClassLoader(), new HashSet<>()
                ),
                "CompatManager.instantiateAdapter must not downgrade Error to RuntimeException"
        );
        assertEquals("t26_errors_adapter_ctor_error", adapterErr.getMessage());

        CompatPackLoader.DiscoveredPack rePack = writeCompatPack(
                tempDir.resolve("compat_re"),
                "t26_errors_re_adapter",
                ThrowingRuntimeCompatAdapter.class.getName()
        );
        CompatManager mgrRe = CompatManager.createForTest(
                "server", modView, Map.of(), new HashMap<>(), name -> null, null, null, true
        );
        IllegalStateException adapterRe = assertThrowsExactly(
                IllegalStateException.class,
                () -> mgrRe.activateAndRunPhase1(
                        List.of(rePack), p -> {}, getClass().getClassLoader(), new HashSet<>()
                ),
                "CompatManager.instantiateAdapter must unwrap constructor RuntimeException from InvocationTargetException"
        );
        assertEquals("t26_errors_adapter_ctor_re", adapterRe.getMessage());

        // 2) ImmediateWindowHandler#setupMinecraftWindow must preserve Error severity without wrapping in RuntimeException
        AssertionError windowErr = assertThrowsExactly(
                AssertionError.class,
                () -> ImmediateWindowHandler.setupMinecraftWindow(
                        () -> {
                            throw new AssertionError("t26_errors_window_error");
                        },
                        () -> 360,
                        () -> "t26",
                        () -> 0L
                ),
                "ImmediateWindowHandler.setupMinecraftWindow must not wrap Error inside RuntimeException"
        );
        assertEquals("t26_errors_window_error", windowErr.getMessage());
    }

    // ==================== Defect E6: PlayerCacheProvisioner Manifest Field Corruption ====================

    @Test
    void t26_errors_e6_playerCacheProvisionerHandlesMalformedManifestFieldsWithoutNpe(@TempDir Path tempDir)
            throws Exception {
        Method verifyManifest = PlayerCacheProvisioner.class.getDeclaredMethod("verifyManifest", Path.class, Path.class);
        verifyManifest.setAccessible(true);

        List<String> malformedJsonPayloads = List.of(
                "{\"schema\": \"not_an_int\", \"mc_version\": \"1.20.1\", \"forge_version\": \"47.4.32\", \"files\": []}",
                "{\"schema\": 1, \"mc_version\": null, \"forge_version\": \"47.4.32\", \"files\": []}",
                "{\"schema\": 1, \"mc_version\": \"1.20.1\", \"forge_version\": \"47.4.32\", \"files\": [{}]}"
        );

        int idx = 0;
        for (String payload : malformedJsonPayloads) {
            Path manifest = tempDir.resolve("bad-manifest-" + (idx++) + ".json");
            Files.writeString(manifest, payload, StandardCharsets.UTF_8);
            Object verification = assertDoesNotThrow(
                    () -> invokeUnwrapped(verifyManifest, null, tempDir, manifest),
                    "verifyManifest must return invalid Verification rather than crashing with NPE/RuntimeException on: "
                            + payload
            );
            Method mValid = verification.getClass().getDeclaredMethod("valid");
            mValid.setAccessible(true);
            Method mReason = verification.getClass().getDeclaredMethod("reason");
            mReason.setAccessible(true);
            assertFalse((Boolean) mValid.invoke(verification), "Malformed manifest must report valid=false");
            String reason = (String) mReason.invoke(verification);
            assertNotNull(reason);
            assertFalse(reason.isBlank());
        }
    }

    // ==================== Audited Clean Paths (Programmatic Verification) ====================

    @Test
    void t26_errors_clean_adaptRuntimeAndReflectionBridgePropagateTargetExceptions() throws Exception {
        Class<?> opIface = Class.forName("com.llamalad7.mixinextras.injector.wrapoperation.Operation");
        Method callMethod = opIface.getMethod("call", Object[].class);

        IllegalArgumentException targetRe = new IllegalArgumentException("t26_clean_op_re");
        Object throwingReOp = Proxy.newProxyInstance(
                opIface.getClassLoader(),
                new Class<?>[]{opIface},
                (p, m, a) -> {
                    throw targetRe;
                }
        );
        Object wrappedRe = ArtynisAdaptRuntime.bindOperation(
                throwingReOp, new Object[]{"a"}, new int[]{0}
        );
        IllegalArgumentException caughtRe = assertThrowsExactly(
                IllegalArgumentException.class,
                () -> invokeUnwrapped(callMethod, wrappedRe, (Object) new Object[]{"x"})
        );
        assertSame(targetRe, caughtRe);

        AssertionError targetErr = new AssertionError("t26_clean_op_err");
        Object throwingErrOp = Proxy.newProxyInstance(
                opIface.getClassLoader(),
                new Class<?>[]{opIface},
                (p, m, a) -> {
                    throw targetErr;
                }
        );
        Object wrappedErr = ArtynisAdaptRuntime.bindOperation(
                throwingErrOp, new Object[]{"a"}, new int[]{0}
        );
        AssertionError caughtErr = assertThrowsExactly(
                AssertionError.class,
                () -> invokeUnwrapped(callMethod, wrappedErr, (Object) new Object[]{"x"})
        );
        assertSame(targetErr, caughtErr);

        assertThrows(
                ClassNotFoundException.class,
                () -> ArtynisReflectionBridge.forName(
                        "io.github.lijiahua1024.rotcennoc.t26.NonExistentTargetClass",
                        false,
                        getClass().getClassLoader()
                )
        );
    }

    @Test
    void t26_errors_clean_threadLocalScopesRestoreCleanlyOnException() throws Exception {
        FabricBakedModel healthyBridged = new FabricBakedModel() {
            @Override
            public boolean isVanillaAdapter() {
                return ArtynisFrapiBridge.isVanillaAdapter(this);
            }
        };
        FabricBakedModel throwingModel = new FabricBakedModel() {
            @Override
            public boolean isVanillaAdapter() {
                throw new IllegalStateException("t26_clean_probe_boom");
            }
        };

        assertThrowsExactly(IllegalStateException.class, () -> ArtynisFrapiBridge.isBridgedModel(throwingModel));
        assertFalse(healthyBridged.isVanillaAdapter(), "ITEM_BYPASS must restore after exception in isBridgedModel");

        assertThrowsExactly(IllegalStateException.class, () -> ArtynisFrapiBridge.beginItemRenderVanillaBypass(throwingModel));
        assertFalse(healthyBridged.isVanillaAdapter(), "ITEM_BYPASS must restore after exception in beginItemRenderVanillaBypass");

        Field lootTlField = ArtynisForgeBootstrap.class.getDeclaredField("CURRENT_LOOT_RESOURCE_MANAGER");
        lootTlField.setAccessible(true);
        ThreadLocal<?> lootTl = (ThreadLocal<?>) lootTlField.get(null);
        ResourceManager dummyRm = (ResourceManager) Proxy.newProxyInstance(
                ResourceManager.class.getClassLoader(),
                new Class<?>[]{ResourceManager.class},
                (p, m, a) -> null
        );
        assertThrowsExactly(
                IllegalStateException.class,
                () -> ArtynisForgeBootstrap.runWithLootResourceManager(dummyRm, () -> {
                    assertSame(dummyRm, lootTl.get());
                    throw new IllegalStateException("t26_clean_loot_boom");
                })
        );
        assertNull(lootTl.get(), "CURRENT_LOOT_RESOURCE_MANAGER must be cleared after exception");

        assertFalse(ArtynisD32Bridge.isInFabricDataScope());
        ArtynisD32Bridge.enterFabricDataScope();
        try {
            assertTrue(ArtynisD32Bridge.isInFabricDataScope());
        } finally {
            ArtynisD32Bridge.exitFabricDataScope();
        }
        assertFalse(ArtynisD32Bridge.isInFabricDataScope());
    }

    @Test
    void t26_errors_clean_mixinErrorHandlerAndCompatHooksPreserveFailures(@TempDir Path tempDir) throws Exception {
        // Verify IMixinTransformer proxy pattern in ArtynisMixinErrorHandler rethrows exact target Throwable
        Field wrappedFlag = ArtynisMixinErrorHandler.class.getDeclaredField("transformerWrapped");
        wrappedFlag.setAccessible(true);
        boolean prevWrapped = wrappedFlag.getBoolean(null);
        wrappedFlag.setBoolean(null, false);
        try {
            AssertionError expectedErr = new AssertionError("t26_clean_mixin_transform_boom");
            IMixinTransformer failingTransformer = createConcreteStub(
                    IMixinTransformer.class,
                    mName -> {
                        if ("transformClassBytes".equals(mName)) {
                            throw expectedErr;
                        }
                        return null;
                    }
            );
            FakeKnotDelegate delegate = new FakeKnotDelegate(failingTransformer);
            FakeKnotLoader fakeLoader = new FakeKnotLoader(delegate);
            ArtynisMixinErrorHandler.installTransformerWrapper(fakeLoader);
            assertNotSame(failingTransformer, delegate.mixinTransformer, "Diagnostic proxy must wrap mixinTransformer");
            AssertionError actualErr = assertThrowsExactly(
                    AssertionError.class,
                    () -> delegate.mixinTransformer.transformClassBytes("net.minecraft.class_1297", "net.minecraft.class_1297", new byte[]{1})
            );
            assertSame(expectedErr, actualErr, "Wrapped IMixinTransformer must rethrow exact original Throwable");
        } finally {
            wrappedFlag.setBoolean(null, prevWrapped);
        }

        // Verify CompatHooks argument validation
        assertThrows(IllegalArgumentException.class, () -> CompatHooks.register("   ", Runnable.class, () -> {}));
        assertThrows(NullPointerException.class, () -> CompatHooks.register(null, Runnable.class, () -> {}));

        // Verify PlayerCacheProvisioner detects tampered file bytes & size mismatch
        Path sampleFile = tempDir.resolve("downloads/sample.bin");
        Files.createDirectories(sampleFile.getParent());
        Files.writeString(sampleFile, "hello-t26", StandardCharsets.UTF_8);
        String wrongHash = "0".repeat(64);
        Path manifest = tempDir.resolve(".artynis-cache-manifest.json");
        Files.writeString(manifest, """
                {
                  "schema": 1,
                  "mc_version": "1.20.1",
                  "forge_version": "47.4.32",
                  "files": [
                    { "path": "downloads/sample.bin", "size": 9, "sha256": "%s" }
                  ]
                }
                """.formatted(wrongHash), StandardCharsets.UTF_8);
        Method verifyManifest = PlayerCacheProvisioner.class.getDeclaredMethod("verifyManifest", Path.class, Path.class);
        verifyManifest.setAccessible(true);
        Object res = invokeUnwrapped(verifyManifest, null, tempDir, manifest);
        Method mValid = res.getClass().getDeclaredMethod("valid");
        mValid.setAccessible(true);
        Method mReason = res.getClass().getDeclaredMethod("reason");
        mReason.setAccessible(true);
        assertFalse((Boolean) mValid.invoke(res));
        assertTrue(((String) mReason.invoke(res)).contains("sha256 mismatch"));
    }

    // ==================== Test Fixtures & Helpers ====================

    public interface SampleOp<R> {
        R call(Object... args);
    }

    private static final class FakeKnotDelegate {
        IMixinTransformer mixinTransformer;

        FakeKnotDelegate(IMixinTransformer mt) {
            this.mixinTransformer = mt;
        }
    }

    private static final class FakeKnotLoader extends ClassLoader {
        final FakeKnotDelegate delegate;

        FakeKnotLoader(FakeKnotDelegate delegate) {
            super(T26ErrorsKernelTest.class.getClassLoader());
            this.delegate = delegate;
        }
    }

    public static final class ThrowingErrorCompatAdapter implements CompatAdapter {
        public ThrowingErrorCompatAdapter() {
            throw new AssertionError("t26_errors_adapter_ctor_error");
        }

        @Override
        public void register(CompatContext context) {}
    }

    public static final class ThrowingRuntimeCompatAdapter implements CompatAdapter {
        public ThrowingRuntimeCompatAdapter() {
            throw new IllegalStateException("t26_errors_adapter_ctor_re");
        }

        @Override
        public void register(CompatContext context) {}
    }

    public static final class StubThrowingForgeModel implements BakedModel {
        int vanilla3ArgQuadsCalls = 0;

        public Iterable<RenderType> forgeGetRenderTypes(BlockState state, RandomSource rand, Object modelData) {
            throw new IllegalStateException("t26_errors_block_rt_boom");
        }

        public List<BakedQuad> forgeGetQuads5(
                BlockState state, Direction side, RandomSource rand, Object modelData, RenderType rt
        ) {
            return Collections.emptyList();
        }

        @Override
        public List<BakedQuad> getQuads(BlockState state, Direction direction, RandomSource random) {
            vanilla3ArgQuadsCalls++;
            return Collections.emptyList();
        }

        @Override public boolean useAmbientOcclusion() { return true; }
        @Override public boolean isGui3d() { return true; }
        @Override public boolean usesBlockLight() { return true; }
        @Override public boolean isCustomRenderer() { return false; }
        @Override public TextureAtlasSprite getParticleIcon() { return null; }
        @Override public ItemTransforms getTransforms() { return ItemTransforms.NO_TRANSFORMS; }
        @Override public ItemOverrides getOverrides() { return ItemOverrides.EMPTY; }
    }

    public static final class ThrowingAoQuad extends BakedQuad {
        public ThrowingAoQuad() {
            super(new int[32], 0, Direction.UP, null, true);
        }

        public boolean forgeHasAo() {
            throw new IllegalStateException("t26_errors_quad_ao_boom");
        }
    }

    private static Object invokeUnwrapped(Method m, Object target, Object... args) throws Exception {
        try {
            return m.invoke(target, args);
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getTargetException();
            if (cause instanceof Error err) {
                throw err;
            }
            if (cause instanceof Exception ex) {
                throw ex;
            }
            throw new RuntimeException(cause);
        }
    }

    private static ClassNode makeModelCandidate(String internalName, String superInternal) {
        ClassNode cn = new ClassNode(Opcodes.ASM9);
        cn.version = Opcodes.V17;
        cn.access = Opcodes.ACC_PUBLIC;
        cn.name = internalName;
        cn.superName = superInternal;
        cn.interfaces = new ArrayList<>();
        MethodNode getQuads5 = new MethodNode(Opcodes.ACC_PUBLIC, "getQuads", FORGE_GET_QUADS_5_DESC, null, null);
        getQuads5.instructions.add(new InsnNode(Opcodes.ACONST_NULL));
        getQuads5.instructions.add(new InsnNode(Opcodes.ARETURN));
        cn.methods.add(getQuads5);
        return cn;
    }

    private static byte[] buildMinimalClass(String internalName) {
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
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static CompatPackLoader.DiscoveredPack writeCompatPack(Path dirPack, String id, String entrypointClass)
            throws IOException {
        Files.createDirectories(dirPack.resolve("META-INF"));
        String json = """
                {
                  "schema_version": 1,
                  "id": "%s",
                  "version": "1.0.0",
                  "targets": [
                    { "mod_id": "t26_demo_mod", "loader": "fabric", "version_range": ">=1.0.0" }
                  ],
                  "entrypoints": ["%s"]
                }
                """.formatted(id, entrypointClass);
        Files.writeString(dirPack.resolve(CompatPackLoader.DESCRIPTOR_PATH), json, StandardCharsets.UTF_8);
        return CompatPackLoader.loadFromPath(dirPack, true).orElseThrow();
    }

    private static SrgToIntermediaryMapper createSyntheticMapper(Path tempDir) throws IOException {
        Path mojMap = tempDir.resolve("mojang.txt");
        Files.writeString(mojMap, """
                net.minecraft.world.entity.LivingEntity -> aab:
                net.minecraft.world.damagesource.DamageSource -> aac:
                """, StandardCharsets.UTF_8);

        Path mcpZip = tempDir.resolve("mcp.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(mcpZip))) {
            zos.putNextEntry(new ZipEntry("config/joined.tsrg"));
            zos.write("""
                    tsrg2 left right id
                    aab aab
                    \ta f_20898_ 0
                    """.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        Path interJar = tempDir.resolve("intermediary.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(interJar))) {
            zos.putNextEntry(new ZipEntry("mappings/mappings.tiny"));
            zos.write("""
                    tiny\t2\t0\tofficial\tintermediary
                    c\taab\tnet/minecraft/class_1309
                    \tf\tF\ta\tfield_6253
                    c\taac\tnet/minecraft/class_1282
                    """.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        SrgToIntermediaryMapper mapper = new SrgToIntermediaryMapper();
        mapper.load(mojMap, mcpZip, interJar);
        return mapper;
    }

    private static synchronized void ensureDummyFrapiRendererRegistered() {
        if (RendererAccess.INSTANCE.getRenderer() != null) {
            return;
        }
        RenderMaterial mat = makeDummyMaterial();
        MaterialFinder finder = makeDummyMaterialFinder(mat);
        QuadEmitter emitter = makeDummyQuadEmitter();
        MeshBuilder mb = (MeshBuilder) Proxy.newProxyInstance(
                MeshBuilder.class.getClassLoader(),
                new Class<?>[]{MeshBuilder.class},
                (p, m, a) -> "getEmitter".equals(m.getName()) ? emitter : null
        );
        Renderer renderer = (Renderer) Proxy.newProxyInstance(
                Renderer.class.getClassLoader(),
                new Class<?>[]{Renderer.class},
                (p, m, a) -> {
                    if ("materialFinder".equals(m.getName())) return finder;
                    if ("meshBuilder".equals(m.getName())) return mb;
                    if ("registerMaterial".equals(m.getName())) return Boolean.TRUE;
                    return null;
                }
        );
        RendererAccess.INSTANCE.registerRenderer(renderer);
    }

    private static RenderMaterial makeDummyMaterial() {
        return (RenderMaterial) Proxy.newProxyInstance(
                RenderMaterial.class.getClassLoader(),
                new Class<?>[]{RenderMaterial.class},
                (p, m, a) -> null
        );
    }

    @FunctionalInterface
    public interface StubDispatcher {
        Object dispatch(String methodName);
    }

    private static final java.util.concurrent.atomic.AtomicInteger STUB_SEQ = new java.util.concurrent.atomic.AtomicInteger();

    private static <T> T createConcreteStub(Class<T> iface, StubDispatcher dispatcher) {
        try {
            String internalName = "io/github/lijiahua1024/rotcennoc/kernel/bridge/T26ConcreteStub$" + STUB_SEQ.incrementAndGet();
            String ifaceInternal = org.objectweb.asm.Type.getInternalName(iface);
            String dispDesc = org.objectweb.asm.Type.getDescriptor(StubDispatcher.class);
            String dispInternal = org.objectweb.asm.Type.getInternalName(StubDispatcher.class);

            ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES);
            cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, internalName, null, "java/lang/Object", new String[]{ifaceInternal});
            cw.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, "dispatcher", dispDesc, null, null).visitEnd();

            org.objectweb.asm.MethodVisitor init = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(" + dispDesc + ")V", null, null);
            init.visitCode();
            init.visitVarInsn(Opcodes.ALOAD, 0);
            init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
            init.visitVarInsn(Opcodes.ALOAD, 0);
            init.visitVarInsn(Opcodes.ALOAD, 1);
            init.visitFieldInsn(Opcodes.PUTFIELD, internalName, "dispatcher", dispDesc);
            init.visitInsn(Opcodes.RETURN);
            init.visitMaxs(0, 0);
            init.visitEnd();

            java.util.Set<String> emitted = new java.util.HashSet<>();
            for (Method m : iface.getMethods()) {
                if (!java.lang.reflect.Modifier.isAbstract(m.getModifiers())) {
                    continue;
                }
                String mDesc = org.objectweb.asm.Type.getMethodDescriptor(m);
                if (!emitted.add(m.getName() + mDesc)) {
                    continue;
                }
                org.objectweb.asm.MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, m.getName(), mDesc, null, null);
                mv.visitCode();
                Class<?> rt = m.getReturnType();
                if (rt == iface) {
                    mv.visitVarInsn(Opcodes.ALOAD, 0);
                    mv.visitInsn(Opcodes.ARETURN);
                } else {
                    mv.visitVarInsn(Opcodes.ALOAD, 0);
                    mv.visitFieldInsn(Opcodes.GETFIELD, internalName, "dispatcher", dispDesc);
                    mv.visitLdcInsn(m.getName());
                    mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, dispInternal, "dispatch", "(Ljava/lang/String;)Ljava/lang/Object;", true);
                    if (rt == void.class) {
                        mv.visitInsn(Opcodes.POP);
                        mv.visitInsn(Opcodes.RETURN);
                    } else if (rt == boolean.class) {
                        mv.visitInsn(Opcodes.POP);
                        mv.visitInsn(Opcodes.ICONST_0);
                        mv.visitInsn(Opcodes.IRETURN);
                    } else if (rt == int.class || rt == byte.class || rt == short.class || rt == char.class) {
                        mv.visitInsn(Opcodes.POP);
                        mv.visitInsn(Opcodes.ICONST_0);
                        mv.visitInsn(Opcodes.IRETURN);
                    } else if (rt == long.class) {
                        mv.visitInsn(Opcodes.POP);
                        mv.visitInsn(Opcodes.LCONST_0);
                        mv.visitInsn(Opcodes.LRETURN);
                    } else if (rt == float.class) {
                        mv.visitInsn(Opcodes.POP);
                        mv.visitInsn(Opcodes.FCONST_0);
                        mv.visitInsn(Opcodes.FRETURN);
                    } else if (rt == double.class) {
                        mv.visitInsn(Opcodes.POP);
                        mv.visitInsn(Opcodes.DCONST_0);
                        mv.visitInsn(Opcodes.DRETURN);
                    } else {
                        if (rt != Object.class) {
                            mv.visitTypeInsn(Opcodes.CHECKCAST, org.objectweb.asm.Type.getInternalName(rt));
                        }
                        mv.visitInsn(Opcodes.ARETURN);
                    }
                }
                mv.visitMaxs(0, 0);
                mv.visitEnd();
            }
            cw.visitEnd();
            byte[] bytes = cw.toByteArray();
            ClassLoader cl = new ClassLoader(T26ErrorsKernelTest.class.getClassLoader()) {
                Class<?> define(String dotName, byte[] b) {
                    return defineClass(dotName, b, 0, b.length);
                }
            };
            Method mDef = cl.getClass().getDeclaredMethod("define", String.class, byte[].class);
            mDef.setAccessible(true);
            Class<?> cls = (Class<?>) mDef.invoke(cl, internalName.replace('/', '.'), bytes);
            return iface.cast(cls.getConstructor(StubDispatcher.class).newInstance(dispatcher));
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    private static MaterialFinder makeDummyMaterialFinder(RenderMaterial mat) {
        return createConcreteStub(MaterialFinder.class, mName -> "find".equals(mName) ? mat : null);
    }

    private static QuadEmitter makeDummyQuadEmitter() {
        return (QuadEmitter) Proxy.newProxyInstance(
                QuadEmitter.class.getClassLoader(),
                new Class<?>[]{QuadEmitter.class},
                (p, m, a) -> {
                    Class<?> rt = m.getReturnType();
                    if (rt.isInstance(p)) return p;
                    if (rt == boolean.class) return Boolean.FALSE;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0.0F;
                    return null;
                }
        );
    }

    private static RenderContext makeDummyRenderContext() {
        QuadEmitter emitter = makeDummyQuadEmitter();
        return (RenderContext) Proxy.newProxyInstance(
                RenderContext.class.getClassLoader(),
                new Class<?>[]{RenderContext.class},
                (p, m, a) -> {
                    if ("getEmitter".equals(m.getName())) return emitter;
                    if ("isFaceCulled".equals(m.getName())) return Boolean.FALSE;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return Boolean.FALSE;
                    if (rt == int.class) return 0;
                    return null;
                }
        );
    }
}
