package io.github.lijiahua1024.rotcennoc.kernel.bridge;

import cpw.mods.modlauncher.api.IEnvironment;
import net.minecraftforge.forgespi.Environment;
import io.github.lijiahua1024.rotcennoc.kernel.ArtynisMixinErrorHandler;
import io.github.lijiahua1024.rotcennoc.kernel.ArtynisPatchInstaller;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.AdaptModels;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.VanillaFallbackManager;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatHooks;
import io.github.lijiahua1024.rotcennoc.kernel.cache.CacheStamp;
import io.github.lijiahua1024.rotcennoc.kernel.compat.CompatDescriptor;
import io.github.lijiahua1024.rotcennoc.kernel.compat.CompatManager;
import io.github.lijiahua1024.rotcennoc.kernel.compat.CompatPackLoader;
import io.github.lijiahua1024.rotcennoc.kernel.fml.ArtynisFmlBootstrap;
import io.github.lijiahua1024.rotcennoc.kernel.fml.ZipSecureJar;
import io.github.lijiahua1024.rotcennoc.kernel.mod.ForgeModDiscoverer;
import io.github.lijiahua1024.rotcennoc.kernel.patch.AccessTransformerApplier;
import io.github.lijiahua1024.rotcennoc.kernel.patch.ForgeCoreModRunner;
import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchManifest;
import net.fabricmc.loader.impl.launch.FabricLauncher;
import net.fabricmc.loader.impl.launch.FabricLauncherBase;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.loading.EarlyLoadingException;
import net.minecraftforge.fml.loading.FMLLoader;
import net.minecraftforge.fml.loading.JarVersionLookupHandler;
import net.minecraftforge.fml.loading.LanguageLoadingProvider;
import net.minecraftforge.fml.loading.moddiscovery.ModFile;
import net.minecraftforge.fml.loading.moddiscovery.ModFileInfo;
import net.minecraftforge.fml.loading.moddiscovery.ModFileParser;
import net.minecraftforge.forgespi.locating.IModFile;
import net.minecraftforge.forgespi.locating.IModProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfig;
import org.spongepowered.asm.mixin.extensibility.IMixinErrorHandler;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.mixin.throwables.MixinApplyError;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;
import org.spongepowered.asm.mixin.transformer.throwables.InvalidMixinException;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Task 33 (direction: errors) second-round pre-freeze review reproduction and clean-path verification suite.
 */
public final class T33ErrorsKernelTest {

    @AfterEach
    void resetState() {
        CompatHooks.clearForTest();
        ArtynisMixinErrorHandler.clearRecorded();
        ArtynisMixinErrorHandler.setActiveConflictMethods(Set.of());
        VanillaFallbackManager.clearActiveForTest();
    }

    // ==================== Defect D1: ArtynisMixinErrorHandler ====================

    @Test
    void t33_errors_d1_mixinErrorHandlerMultiTokenReactiveResetAndSuppression() throws Exception {
        Set<String> conflicts = Set.of("net/minecraft/class_1297#method_5773()V");
        String msgWithAnnAndTarget = "Critical injection failure: Callback method onTick()V in t33_errors.mixins.json:SampleMixin "
                + "from mod t33_errors_mod failed injection check ->@Inject::onTick(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V "
                + "in net/minecraft/class_1297::method_5773()V";
        ArtynisMixinErrorHandler.FailureClassification cls1 =
                ArtynisMixinErrorHandler.classifyFailure("net.minecraft.class_1297", msgWithAnnAndTarget, conflicts);
        assertEquals(ArtynisMixinErrorHandler.CATEGORY_CONFLICT_METHOD, cls1.category(),
                "classifyFailure must inspect target Class::method past ->@Inject::handler tokens");
        assertEquals("net/minecraft/class_1297#method_5773()V", cls1.matchedConflict());
        assertEquals("net/minecraft/class_1297#method_5773()V", cls1.targetMethodHint());

        String msgWithAnnAndQuotedTarget = "InvalidInjectionException: ->@Inject::onMethod1()V could not find target method 'method_1()I'";
        ArtynisMixinErrorHandler.FailureClassification cls2 =
                ArtynisMixinErrorHandler.classifyFailure("net.minecraft.class_993301", msgWithAnnAndQuotedTarget, Set.of());
        assertEquals("net/minecraft/class_993301#method_1()I", cls2.targetMethodHint(),
                "classifyFailure must reach quoted target method hint instead of returning bogus Inject#onMethod1");

        IMixinConfig cfgStub = makeMixinConfigStub("t33_errors.mixins.json", "t33_errors_mod");
        IMixinInfo mixinStub = makeMixinInfoStub(cfgStub, "t33.errors.SampleMixin", List.of("net/minecraft/class_1297"));
        ArtynisMixinErrorHandler handler = new ArtynisMixinErrorHandler();
        handler.onPrepareError(
                cfgStub,
                new RuntimeException("Prepare failed ->@Inject::onTick()V"),
                mixinStub,
                IMixinErrorHandler.ErrorAction.WARN
        );
        assertEquals(1, ArtynisMixinErrorHandler.recordedFailures().size());
        assertEquals("net.minecraft.class_1297", ArtynisMixinErrorHandler.recordedFailures().get(0).targetClass(),
                "onPrepareError must not extract annotation name 'Inject' as targetClass");
        ArtynisMixinErrorHandler.clearRecorded();

        String targetInter = "net/minecraft/class_993301";
        String targetDot = "net.minecraft.class_993301";
        byte[] vanillaBytes = buildTwoMethodClass(targetInter, 10, 20, null);
        byte[] forgePatchedBytes = buildTwoMethodClass(targetInter, 91, 92, List.of(targetInter + "$ForgeNest"));

        Map<String, byte[]> vanillaMap = new HashMap<>();
        vanillaMap.put(targetInter, vanillaBytes);
        Map<String, byte[]> patchedMap = new HashMap<>();
        patchedMap.put(targetDot, forgePatchedBytes);
        VanillaFallbackManager vfm = new VanillaFallbackManager(
                vanillaMap, patchedMap, null, null, name -> patchedMap.get(name.replace('/', '.')), new AdaptModels.AdaptReport()
        );
        VanillaFallbackManager.installActive(vfm);

        AtomicInteger attempts = new AtomicInteger();
        IMixinInfo reactiveMixinStub = makeMixinInfoStub(cfgStub, "t33.errors.ReactiveMixin", List.of(targetInter));
        IMixinTransformer stubTransformer = (IMixinTransformer) Proxy.newProxyInstance(
                IMixinTransformer.class.getClassLoader(),
                new Class<?>[]{IMixinTransformer.class},
                (proxy, method, args) -> {
                    if ("transformClass".equals(method.getName())) {
                        int attempt = attempts.incrementAndGet();
                        ClassNode cn = (ClassNode) args[2];
                        if (attempt == 1) {
                            if (cn.visibleAnnotations == null) {
                                cn.visibleAnnotations = new ArrayList<>();
                            }
                            cn.visibleAnnotations.add(new AnnotationNode("Lorg/spongepowered/asm/mixin/Debug;"));
                            if (cn.nestMembers == null) {
                                cn.nestMembers = new ArrayList<>();
                            }
                            cn.nestMembers.add("corrupt/AbortedPassNest");
                            cn.sourceDebug = "corrupt-smap";

                            InvalidMixinException ime = new InvalidMixinException(
                                    reactiveMixinStub,
                                    "Injection failed in t33_errors.mixins.json:ReactiveMixin ->@Inject::onMethod1()V target method 'method_1()I'"
                            );
                            new ArtynisMixinErrorHandler().onApplyError(
                                    targetDot, ime, reactiveMixinStub, IMixinErrorHandler.ErrorAction.ERROR
                            );
                            throw new MixinApplyError("Mixin apply failed", ime);
                        }
                        return Boolean.TRUE;
                    }
                    return null;
                }
        );

        FakeKnotDelegate delegate = new FakeKnotDelegate(stubTransformer);
        FakeKnotLoader loader = new FakeKnotLoader(delegate);
        ArtynisMixinErrorHandler.installTransformerWrapper(loader);

        ClassNode workingCn = new ClassNode();
        new ClassReader(forgePatchedBytes).accept(workingCn, 0);
        boolean transformed = delegate.mixinTransformer.transformClass(null, targetDot, workingCn);
        assertTrue(transformed);
        assertEquals(2, attempts.get(), "Reactive fallback must retry transformClass once after reverting method_1()I");
        assertTrue(vfm.isMethodReverted(targetInter + "#method_1()I"),
                "Single failing method method_1()I must be reverted to vanilla");
        assertFalse(vfm.isMethodReverted(targetInter + "#method_2()I"),
                "Unaffected Forge method method_2()I must not be reverted due to @Inject:: regex pollution");
        assertTrue(workingCn.visibleAnnotations == null || workingCn.visibleAnnotations.isEmpty(),
                "Aborted pass-1 class annotations must be cleared when ClassNode is reset from revertedBytes");
        assertEquals(List.of(targetInter + "$ForgeNest"), workingCn.nestMembers,
                "ClassNode nestMembers must be reset to clean Forge nestMembers without aborted pass-1 entries");
        assertNull(workingCn.sourceDebug,
                "Aborted pass-1 sourceDebug must be reset from revertedBytes");
        assertTrue(ArtynisMixinErrorHandler.recordedFailures().isEmpty(),
                "Reactive-recovered onApplyError must not remain in recordedFailures after successful fallback retry");
    }

    // ==================== Defect D2: FrapiClientModelHelper ====================

    @Test
    void t33_errors_d2_frapiSingleRenderLayerReturnsNullWhenOptionalHandleAbsent() throws Exception {
        Field fInit = FrapiClientModelHelper.class.getDeclaredField("initialized");
        fInit.setAccessible(true);
        Field fGetLayers = FrapiClientModelHelper.class.getDeclaredField("mItemBlockRenderTypesGetLayers");
        fGetLayers.setAccessible(true);
        boolean prevInit = fInit.getBoolean(null);
        Object prevGetLayers = fGetLayers.get(null);
        try {
            fInit.setBoolean(null, true);
            fGetLayers.set(null, null);
            BlockState probeState = allocateBlockStateWithoutInit();
            Object layer = assertDoesNotThrow(
                    () -> ArtynisFrapiBridge.getSingleForgeRenderLayerOrNull(probeState),
                    "getSingleForgeRenderLayerOrNull must return null rather than throwing when optional getRenderLayers handle is absent"
            );
            assertNull(layer);
        } finally {
            fGetLayers.set(null, prevGetLayers);
            fInit.setBoolean(null, prevInit);
        }
    }

    // ==================== Defect D3: ForgeModDiscoverer ====================

    @Test
    void t33_errors_d3_forgeModDiscovererIsolatesCorruptJarsAndMalformedJarJarMetadata(@TempDir Path tempDir)
            throws Exception {
        LanguageLoadingProvider languageProvider = initFmlDiscoveryEnv(tempDir);
        ModFile[] sysFiles = createSystemModFiles(tempDir);
        ModFile mcModFile = sysFiles[0];
        ModFile forgeModFile = sysFiles[1];

        Path modsDir = tempDir.resolve("mods");
        Files.createDirectories(modsDir);

        Files.write(modsDir.resolve("00_t33_errors_corrupt.jar"), new byte[]{0x50, 0x4B, 0x03, 0x04, 0x00, 0x01});

        writeModJarWithRawJarJarMeta(
                modsDir.resolve("01_t33_errors_missing_jij_path.jar"),
                "t33_errors_jij_nopath",
                "{\"jars\": [{\"identifier\": {\"group\": \"com.t33\", \"artifact\": \"broken\"}}]}"
        );

        writeModJarWithRawJarJarMeta(
                modsDir.resolve("02_t33_errors_syntax_jij.jar"),
                "t33_errors_jij_syntax",
                "{\"jars\": [INVALID_JSON"
        );

        String prevRemapDir = System.getProperty("artynis.remapped.dir");
        System.setProperty("artynis.remapped.dir", tempDir.resolve("remapped").toString());
        try {
            ForgeModDiscoverer.DiscoveryResult result = assertDoesNotThrow(
                    () -> ForgeModDiscoverer.discoverWithLanguageInstaller(
                            tempDir,
                            Dist.DEDICATED_SERVER,
                            mcModFile,
                            forgeModFile,
                            languageProvider,
                            entry -> {}
                    ),
                    "ForgeModDiscoverer must isolate corrupt jars and malformed jarjar metadata into EarlyLoadingException data"
            );
            assertTrue(result.hasErrors(), "DiscoveryResult must report hasErrors=true when broken jars are encountered");
            List<EarlyLoadingException> errors = result.sortedOrErrorList().getErrors();
            assertFalse(errors.isEmpty(), "LoadingModList must carry EarlyLoadingException entries for broken files");
            int totalErrorItems = errors.stream().mapToInt(e -> e.getAllData().size()).sum();
            assertTrue(totalErrorItems >= 3,
                    "Expected at least 3 brokenfile error items (corrupt jar + 2 bad jarjar jars), got: " + totalErrorItems);
        } finally {
            if (prevRemapDir == null) {
                System.clearProperty("artynis.remapped.dir");
            } else {
                System.setProperty("artynis.remapped.dir", prevRemapDir);
            }
        }
    }

    // ==================== Defect D4: CompatDescriptor & CompatManager ====================

    @Test
    void t33_errors_d4_compatDescriptorValidatesInjectorEnumsAndIsolatesCollidingMixins(@TempDir Path tempDir)
            throws Exception {
        String badConvertJson = """
                {
                  "schema_version": 1,
                  "id": "t33_errors_bad_convert",
                  "version": "1.0.0",
                  "targets": [{ "mod_id": "t33_mod", "loader": "fabric", "version_range": "*" }],
                  "rules": [{
                    "type": "retarget_injection",
                    "mixin": "example/MyMixin",
                    "handler": "onTick",
                    "convert_to": "@NotAnInjector"
                  }]
                }
                """;
        assertThrows(IllegalArgumentException.class,
                () -> CompatDescriptor.parse(badConvertJson, "test:bad_convert"),
                "CompatDescriptor.parse must reject unknown convert_to injector annotation at parse time");

        String badShiftJson = """
                {
                  "schema_version": 1,
                  "id": "t33_errors_bad_shift",
                  "version": "1.0.0",
                  "targets": [{ "mod_id": "t33_mod", "loader": "fabric", "version_range": "*" }],
                  "rules": [{
                    "type": "retarget_injection",
                    "mixin": "example/MyMixin",
                    "handler": "onTick",
                    "at": { "value": "INVOKE", "target": "Lexample/Foo;bar()V", "shift": "INVALID_SHIFT" }
                  }]
                }
                """;
        assertThrows(IllegalArgumentException.class,
                () -> CompatDescriptor.parse(badShiftJson, "test:bad_shift"),
                "CompatDescriptor.parse must reject invalid At.Shift enum values at parse time");

        String badCondJson = """
                {
                  "schema_version": 1,
                  "id": "t33_errors_bad_cond",
                  "version": "1.0.0",
                  "targets": [{ "mod_id": "t33_mod", "loader": "fabric", "version_range": "*" }],
                  "rules": [{
                    "type": "retarget_injection",
                    "mixin": "example/MyMixin",
                    "handler": "onTick",
                    "constant": { "int_value": 0, "expand_zero_conditions": ["NOT_A_CONDITION"] }
                  }]
                }
                """;
        assertThrows(IllegalArgumentException.class,
                () -> CompatDescriptor.parse(badCondJson, "test:bad_cond"),
                "CompatDescriptor.parse must reject invalid Constant.Condition enum values at parse time");

        Path compatRoot = tempDir.resolve("compat_scan");
        Path badDir = compatRoot.resolve("bad_pack");
        Files.createDirectories(badDir.resolve("META-INF"));
        Files.writeString(badDir.resolve(CompatPackLoader.DESCRIPTOR_PATH), badConvertJson, StandardCharsets.UTF_8);

        Path goodDir = compatRoot.resolve("good_pack");
        Files.createDirectories(goodDir.resolve("META-INF"));
        Files.writeString(goodDir.resolve(CompatPackLoader.DESCRIPTOR_PATH), """
                {
                  "schema_version": 1,
                  "id": "t33_errors_good_pack",
                  "version": "1.0.0",
                  "targets": [{ "mod_id": "t33_mod", "loader": "fabric", "version_range": "*" }],
                  "rules": [{
                    "type": "keep_vanilla",
                    "target_class": "example/Target",
                    "method": "run()V"
                  }]
                }
                """, StandardCharsets.UTF_8);

        CompatPackLoader.DiscoveryOutcome outcome = CompatPackLoader.discoverAll(null, List.of(compatRoot), null);
        assertEquals(1, outcome.packs().size(), "Valid sibling pack must still load cleanly");
        assertEquals("t33_errors_good_pack", outcome.packs().get(0).descriptor().id());
        assertEquals(1, outcome.errors().size(), "Invalid convert_to pack must be isolated in DiscoveryOutcome.errors");

        Method materialize = CompatManager.class.getDeclaredMethod(
                "materializeIsolatedCompatMixinJar", String.class, String.class, Path.class, Consumer.class
        );
        materialize.setAccessible(true);

        String prevRemapDir = System.getProperty("artynis.remapped.dir");
        System.setProperty("artynis.remapped.dir", tempDir.resolve("remapped").toString());
        try {
            Path packMissingMixin = tempDir.resolve("pack_missing_mixin");
            Files.createDirectories(packMissingMixin);
            assertThrows(IllegalStateException.class,
                    () -> invokeStaticUnwrapped(materialize, "t33_missing_adapter", "missing.mixins.json",
                            packMissingMixin, (Consumer<Path>) p -> {}),
                    "materializeIsolatedCompatMixinJar must expose missing declared Mixin config instead of returning null");

            Path packMalformedMixin = tempDir.resolve("pack_malformed_mixin");
            Files.createDirectories(packMalformedMixin);
            Files.writeString(packMalformedMixin.resolve("broken.mixins.json"),
                    "{\"package\": \"t33.broken\", INVALID", StandardCharsets.UTF_8);
            assertThrows(IllegalStateException.class,
                    () -> invokeStaticUnwrapped(materialize, "t33_broken_adapter", "broken.mixins.json",
                            packMalformedMixin, (Consumer<Path>) p -> {}),
                    "materializeIsolatedCompatMixinJar must reject malformed Mixin JSON instead of writing corrupt bytes to classpath");
        } finally {
            if (prevRemapDir == null) {
                System.clearProperty("artynis.remapped.dir");
            } else {
                System.setProperty("artynis.remapped.dir", prevRemapDir);
            }
        }
    }

    // ==================== Defect D5: ArtynisPatchInstaller IMixinConnector ====================

    @Test
    void t33_errors_d5_externalMixinConnectorRejectsNonConnectorClass() throws Exception {
        Field fLauncher = FabricLauncherBase.class.getDeclaredField("launcher");
        fLauncher.setAccessible(true);
        Object prevLauncher = fLauncher.get(null);

        Field fRegistered = ArtynisPatchInstaller.class.getDeclaredField("externalMixinsRegistered");
        fRegistered.setAccessible(true);
        boolean prevRegistered = fRegistered.getBoolean(null);

        Field fConfigs = ArtynisPatchInstaller.class.getDeclaredField("pendingExternalMixinConfigs");
        fConfigs.setAccessible(true);
        Object prevConfigs = fConfigs.get(null);

        Field fConnectors = ArtynisPatchInstaller.class.getDeclaredField("pendingExternalMixinConnectors");
        fConnectors.setAccessible(true);
        Object prevConnectors = fConnectors.get(null);

        try {
            ClassLoader testCl = T33ErrorsKernelTest.class.getClassLoader();
            FabricLauncher stubLauncher = (FabricLauncher) Proxy.newProxyInstance(
                    FabricLauncher.class.getClassLoader(),
                    new Class<?>[]{FabricLauncher.class},
                    (p, m, a) -> "getTargetClassLoader".equals(m.getName()) ? testCl : defaultReturn(m.getReturnType())
            );
            fLauncher.set(null, stubLauncher);
            fRegistered.setBoolean(null, false);
            fConfigs.set(null, List.of());
            fConnectors.set(null, List.of(new ForgeModDiscoverer.MixinConfigDecl(
                    "t33_errors_mod", NonConnectorClass.class.getName(), "0".repeat(64)
            )));

            assertThrows(IllegalArgumentException.class,
                    ArtynisPatchInstaller::registerExternalModMixins,
                    "registerExternalModMixins must expose declared MixinConnector classes not implementing IMixinConnector");
        } finally {
            fConnectors.set(null, prevConnectors);
            fConfigs.set(null, prevConfigs);
            fRegistered.setBoolean(null, prevRegistered);
            fLauncher.set(null, prevLauncher);
        }
    }

    // ==================== Defect D6: ForgeCoreModRunner ====================

    @Test
    void t33_errors_d6_forgeCoreModRunnerIsolatesTransformerExceptionsAndAppliesReturnedNodes(@TempDir Path tempDir)
            throws Exception {
        initFmlDiscoveryEnv(tempDir);
        Path coremodJar = tempDir.resolve("t33_errors_coremods.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(coremodJar))) {
            zos.putNextEntry(new ZipEntry("META-INF/coremods.json"));
            zos.write("{\"t33_test_cm\": \"coremods/t33_test.js\"}".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();

            String js = """
                    var Opcodes = Java.type('org.objectweb.asm.Opcodes');
                    var MethodNode = Java.type('org.objectweb.asm.tree.MethodNode');
                    var FieldNode = Java.type('org.objectweb.asm.tree.FieldNode');
                    var InsnNode = Java.type('org.objectweb.asm.tree.InsnNode');
                    var IntInsnNode = Java.type('org.objectweb.asm.tree.IntInsnNode');
                    function initializeCoreMod() {
                      return {
                        '1_throwing_tx': {
                          'target': { 'type': 'METHOD', 'class': 'net.minecraft.t33.CoreModTarget', 'methodName': 'compute', 'methodDesc': '()I' },
                          'transformer': function(mn) {
                            throw new java.lang.IllegalStateException('t33_errors_coremod_boom');
                          }
                        },
                        '2_replacing_method_tx': {
                          'target': { 'type': 'METHOD', 'class': 'net.minecraft.t33.CoreModTarget', 'methodName': 'compute', 'methodDesc': '()I' },
                          'transformer': function(mn) {
                            var repl = new MethodNode(Opcodes.ACC_PUBLIC, mn.name, mn.desc, null, null);
                            repl.instructions.add(new IntInsnNode(Opcodes.BIPUSH, 77));
                            repl.instructions.add(new InsnNode(Opcodes.IRETURN));
                            return repl;
                          }
                        },
                        '3_replacing_field_tx': {
                          'target': { 'type': 'FIELD', 'class': 'net.minecraft.t33.CoreModTarget', 'fieldName': 'count' },
                          'transformer': function(fn) {
                            return new FieldNode(Opcodes.ACC_PUBLIC, fn.name, fn.desc, fn.signature, fn.value);
                          }
                        }
                      };
                    }
                    """;
            zos.putNextEntry(new ZipEntry("coremods/t33_test.js"));
            zos.write(js.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        ClassNode targetCn = new ClassNode();
        targetCn.version = Opcodes.V17;
        targetCn.access = Opcodes.ACC_PUBLIC;
        targetCn.name = "net/minecraft/t33/CoreModTarget";
        targetCn.superName = "java/lang/Object";
        targetCn.fields.add(new FieldNode(Opcodes.ACC_PRIVATE, "count", "I", null, null));
        MethodNode origMn = new MethodNode(Opcodes.ACC_PUBLIC, "compute", "()I", null, null);
        origMn.instructions.add(new InsnNode(Opcodes.ICONST_1));
        origMn.instructions.add(new InsnNode(Opcodes.IRETURN));
        targetCn.methods.add(origMn);

        try (ForgeCoreModRunner runner = new ForgeCoreModRunner(
                List.of(new ForgeCoreModRunner.CoreModSource("t33_errors_mod", coremodJar))
        )) {
            assertDoesNotThrow(
                    () -> runner.transformSrgClass(targetCn),
                    "ForgeCoreModRunner must catch and log Exception per transformer identically to CoreModBaseTransformer"
            );
        }

        assertEquals(77, readReturnedInt(targetCn, "compute", "()I"),
                "Subsequent coremod returning a replacement MethodNode must replace the method on srgClassNode");
        assertEquals(Opcodes.ACC_PUBLIC, targetCn.fields.get(0).access,
                "Coremod returning a replacement FieldNode must replace the field on srgClassNode");
    }

    // ==================== Audited Clean Paths (Programmatic Verification) ====================

    @Test
    void t33_errors_clean_cacheStampAndZipSecureJarRejectTamperingAndMissingEntries(@TempDir Path tempDir)
            throws Exception {
        Path payload = tempDir.resolve("sample.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(payload))) {
            zos.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zos.write("Manifest-Version: 1.0\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        Path stamp = tempDir.resolve("sample.jar.stamp");
        Files.writeString(stamp, CacheStamp.stampFor("v1", payload), StandardCharsets.UTF_8);
        assertTrue(CacheStamp.matches(stamp, "v1", payload));

        Files.write(payload, new byte[]{1, 2, 3});
        assertFalse(CacheStamp.matches(stamp, "v1", payload));
        assertFalse(CacheStamp.matches(tempDir.resolve("nonexistent.stamp"), "v1", payload));
        assertThrows(RuntimeException.class, () -> ZipSecureJar.from(payload, "corrupt_hint"));
    }

    @Test
    void t33_errors_clean_lootBridgeAndAccessTransformerExposeOrIsolateCleanly() {
        assertThrows(IllegalStateException.class, () -> ArtynisLootBridge.freezePool(null));
        assertThrows(IllegalStateException.class, () -> ArtynisLootBridge.getPoolName(null));

        ClassNode cn = new ClassNode();
        cn.version = Opcodes.V17;
        cn.access = Opcodes.ACC_PRIVATE;
        cn.name = "t33/errors/CleanAtProbe";
        cn.superName = "java/lang/Object";
        assertFalse(AccessTransformerApplier.apply(cn, List.of()));
        assertFalse(AccessTransformerApplier.apply(cn, List.of(
                new PatchManifest.AccessTransformerEntry(
                        "public t33.errors.CleanAtProbe nonExistentField",
                        "public", cn.name, cn.name, "field", "nonExistentField", "nonExistentField", "I", "apply"
                )
        )));
        assertEquals(Opcodes.ACC_PRIVATE, cn.access);
    }

    @Test
    void t33_errors_clean_jarVersionLookupAndD32ScopeRecoverWithoutLeakingState() {
        assertEquals(Optional.empty(), JarVersionLookupHandler.getImplementationVersion("no.such.t33.errors.pkg"));
        assertEquals(Optional.empty(), JarVersionLookupHandler.getSpecificationVersion("no.such.t33.errors.pkg"));

        assertFalse(ArtynisD32Bridge.isInFabricDataScope());
        ArtynisD32Bridge.enterFabricDataScope();
        try {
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

    // ==================== Fixtures & Helpers ====================

    public static final class NonConnectorClass {
        public NonConnectorClass() {}
    }

    private static final class FakeKnotDelegate {
        IMixinTransformer mixinTransformer;

        FakeKnotDelegate(IMixinTransformer mt) {
            this.mixinTransformer = mt;
        }
    }

    private static final class FakeKnotLoader extends ClassLoader {
        @SuppressWarnings("unused")
        final FakeKnotDelegate delegate;

        FakeKnotLoader(FakeKnotDelegate delegate) {
            super(T33ErrorsKernelTest.class.getClassLoader());
            this.delegate = delegate;
        }
    }

    private static IMixinConfig makeMixinConfigStub(String name, String modId) {
        return (IMixinConfig) Proxy.newProxyInstance(
                IMixinConfig.class.getClassLoader(),
                new Class<?>[]{IMixinConfig.class},
                (p, m, a) -> {
                    if ("getName".equals(m.getName())) return name;
                    if ("getMixinPackage".equals(m.getName())) return "t33.errors";
                    if ("getDecoration".equals(m.getName()) && a != null && a.length == 1) {
                        return modId;
                    }
                    if ("hasDecoration".equals(m.getName())) return Boolean.TRUE;
                    return defaultReturn(m.getReturnType());
                }
        );
    }

    private static IMixinInfo makeMixinInfoStub(IMixinConfig cfg, String className, List<String> targets) {
        return (IMixinInfo) Proxy.newProxyInstance(
                IMixinInfo.class.getClassLoader(),
                new Class<?>[]{IMixinInfo.class},
                (p, m, a) -> {
                    if ("getConfig".equals(m.getName())) return cfg;
                    if ("getClassName".equals(m.getName())) return className;
                    if ("getName".equals(m.getName())) return className.substring(className.lastIndexOf('.') + 1);
                    if ("getTargetClasses".equals(m.getName())) return targets;
                    return defaultReturn(m.getReturnType());
                }
        );
    }

    private static byte[] buildTwoMethodClass(String internalName, int v1, int v2, List<String> nestMembers) {
        ClassNode cn = new ClassNode(Opcodes.ASM9);
        cn.version = Opcodes.V17;
        cn.access = Opcodes.ACC_PUBLIC;
        cn.name = internalName;
        cn.superName = "java/lang/Object";
        if (nestMembers != null) {
            cn.nestMembers = new ArrayList<>(nestMembers);
        }
        MethodNode m1 = new MethodNode(Opcodes.ACC_PUBLIC, "method_1", "()I", null, null);
        m1.instructions.add(new IntInsnNode(Opcodes.BIPUSH, v1));
        m1.instructions.add(new InsnNode(Opcodes.IRETURN));
        m1.maxStack = 1;
        m1.maxLocals = 1;
        cn.methods.add(m1);

        MethodNode m2 = new MethodNode(Opcodes.ACC_PUBLIC, "method_2", "()I", null, null);
        m2.instructions.add(new IntInsnNode(Opcodes.BIPUSH, v2));
        m2.instructions.add(new InsnNode(Opcodes.IRETURN));
        m2.maxStack = 1;
        m2.maxLocals = 1;
        cn.methods.add(m2);

        ClassWriter cw = new ClassWriter(0);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static int readReturnedInt(ClassNode cn, String methodName, String methodDesc) {
        for (MethodNode mn : cn.methods) {
            if (methodName.equals(mn.name) && methodDesc.equals(mn.desc)) {
                for (AbstractInsnNode insn : mn.instructions) {
                    if (insn instanceof IntInsnNode iin && iin.getOpcode() == Opcodes.BIPUSH) {
                        return iin.operand;
                    }
                    int op = insn.getOpcode();
                    if (op >= Opcodes.ICONST_0 && op <= Opcodes.ICONST_5) {
                        return op - Opcodes.ICONST_0;
                    }
                }
            }
        }
        return -1;
    }

    private static BlockState allocateBlockStateWithoutInit() throws Exception {
        Class<?> unsafeCls = Class.forName("sun.misc.Unsafe");
        Field fUnsafe = unsafeCls.getDeclaredField("theUnsafe");
        fUnsafe.setAccessible(true);
        Object unsafe = fUnsafe.get(null);
        Method alloc = unsafeCls.getMethod("allocateInstance", Class.class);
        return (BlockState) alloc.invoke(unsafe, BlockState.class);
    }

    private static LanguageLoadingProvider initFmlDiscoveryEnv(Path tempDir) throws Exception {
        Map<String, Object> versionArgs = new LinkedHashMap<>();
        versionArgs.put("forgeVersion", "47.4.32");
        versionArgs.put("fmlVersion", "47.4.32");
        versionArgs.put("mcVersion", "1.20.1");
        versionArgs.put("mcpVersion", "20230612.114412");
        versionArgs.put("forgeGroup", "net.minecraftforge");
        versionArgs.put("launchTarget", "forgeserver");
        FMLLoader.initForArtynis(Dist.DEDICATED_SERVER, tempDir, versionArgs, null, null);
        if (Environment.get() == null) {
            Class<?> envCls = Class.forName(
                    "io.github.lijiahua1024.rotcennoc.kernel.fml.ArtynisFmlBootstrap$ArtynisEnvironment"
            );
            Constructor<?> envCtor = envCls.getDeclaredConstructor(Dist.class, Path.class);
            envCtor.setAccessible(true);
            Environment.build((IEnvironment) envCtor.newInstance(Dist.DEDICATED_SERVER, tempDir));
        }
        LanguageLoadingProvider languageProvider = new LanguageLoadingProvider();
        FMLLoader.setLanguageLoadingProviderForArtynis(languageProvider);
        return languageProvider;
    }

    private static ModFile[] createSystemModFiles(Path tempDir) throws Exception {
        Class<?> provCls = Class.forName(
                "io.github.lijiahua1024.rotcennoc.kernel.fml.ArtynisFmlBootstrap$ArtynisModProvider"
        );
        Constructor<?> provCtor = provCls.getDeclaredConstructor(String.class, boolean.class);
        provCtor.setAccessible(true);
        IModProvider mcProv = (IModProvider) provCtor.newInstance("minecraft", false);
        IModProvider forgeProv = (IModProvider) provCtor.newInstance("forge", false);

        Method buildMcInfo = ArtynisFmlBootstrap.class.getDeclaredMethod("buildMinecraftModFileInfo", IModFile.class);
        buildMcInfo.setAccessible(true);

        Path dummyMcJar = tempDir.resolve("dummy-mc.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(dummyMcJar))) {
            zos.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zos.write("Manifest-Version: 1.0\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        Path dummyForgeJar = tempDir.resolve("dummy-forge.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(dummyForgeJar))) {
            zos.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zos.write("Manifest-Version: 1.0\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("META-INF/mods.toml"));
            zos.write("""
                    modLoader="javafml"
                    loaderVersion="[47,)"
                    license="LGPL-2.1-only"
                    [[mods]]
                    modId="forge"
                    version="47.4.32"
                    displayName="Forge"
                    """.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        ZipSecureJar mcSj = ZipSecureJar.from(dummyMcJar, "minecraft");
        ZipSecureJar forgeSj = ZipSecureJar.from(dummyForgeJar, "forge");
        ModFile mcModFile = new ModFile(mcSj, mcProv, mf -> {
            try {
                return (ModFileInfo) buildMcInfo.invoke(null, mf);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        ModFile forgeModFile = new ModFile(forgeSj, forgeProv, ModFileParser::modsTomlParser);
        assertTrue(mcModFile.identifyMods());
        assertTrue(forgeModFile.identifyMods());
        mcModFile.identifyLanguage();
        forgeModFile.identifyLanguage();
        return new ModFile[]{mcModFile, forgeModFile};
    }

    private static void writeModJarWithRawJarJarMeta(Path jarPath, String modId, String rawMetaJson) throws IOException {
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(jarPath))) {
            zos.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zos.write("Manifest-Version: 1.0\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("META-INF/mods.toml"));
            zos.write("""
                    modLoader="javafml"
                    loaderVersion="[47,)"
                    license="LGPL-2.1-only"
                    [[mods]]
                    modId="%s"
                    version="1.0.0"
                    displayName="%s"
                    """.formatted(modId, modId).getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("META-INF/jarjar/metadata.json"));
            zos.write(rawMetaJson.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
    }

    private static Object invokeStaticUnwrapped(Method m, Object... args) throws Exception {
        try {
            return m.invoke(null, args);
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getTargetException();
            if (cause instanceof Error err) throw err;
            if (cause instanceof Exception ex) throw ex;
            throw new RuntimeException(cause);
        }
    }

    private static Object defaultReturn(Class<?> rt) {
        if (rt == boolean.class) return Boolean.FALSE;
        if (rt == byte.class) return (byte) 0;
        if (rt == short.class) return (short) 0;
        if (rt == int.class) return 0;
        if (rt == long.class) return 0L;
        if (rt == float.class) return 0.0F;
        if (rt == double.class) return 0.0D;
        if (rt == char.class) return '\0';
        return null;
    }
}
