package io.github.lijiahua1024.rotcennoc.kernel;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.AdaptModels;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.MixinAutoAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.VanillaFallbackManager;
import io.github.lijiahua1024.rotcennoc.kernel.bridge.ArtynisCollisionDispatch;
import io.github.lijiahua1024.rotcennoc.kernel.compat.CompatDescriptor;
import io.github.lijiahua1024.rotcennoc.kernel.compat.CompatRuleEngine;
import io.github.lijiahua1024.rotcennoc.kernel.mod.ForgeModDiscoverer;
import io.github.lijiahua1024.rotcennoc.kernel.patch.AccessTransformerApplier;
import io.github.lijiahua1024.rotcennoc.kernel.patch.AccessTransformerParser;
import io.github.lijiahua1024.rotcennoc.kernel.patch.FmlBytecodeTransforms;
import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchManifest;
import io.github.lijiahua1024.rotcennoc.kernel.patch.SafeClassWriter;
import io.github.lijiahua1024.rotcennoc.kernel.remap.ForgeModRemapper;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import net.fabricmc.api.EnvType;
import net.minecraftforge.api.distmarker.Dist;
import net.fabricmc.loader.impl.launch.FabricLauncher;
import net.fabricmc.loader.impl.launch.FabricLauncherBase;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.spongepowered.asm.launch.GlobalProperties;
import org.spongepowered.asm.launch.MixinBootstrap;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.extensibility.IMixinConfig;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Task 26 freeze-review reproducer and dynamic verification suite for direction: interplay.
 */
final class InterplayFreezeReviewTest {

    private static boolean installedStubLauncher;

    @BeforeAll
    static void initFabricGlobalPropertiesForUnitTests() throws Exception {
        Field propsField = FabricLauncherBase.class.getDeclaredField("properties");
        propsField.setAccessible(true);
        if (propsField.get(null) == null) {
            propsField.set(null, new HashMap<String, Object>());
        }
        if (FabricLauncherBase.getLauncher() == null) {
            FabricLauncher stubLauncher = (FabricLauncher) Proxy.newProxyInstance(
                    FabricLauncher.class.getClassLoader(),
                    new Class<?>[]{FabricLauncher.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "getEnvironmentType" -> EnvType.CLIENT;
                        case "getTargetClassLoader" -> InterplayFreezeReviewTest.class.getClassLoader();
                        case "isDevelopment" -> Boolean.FALSE;
                        case "getClassPath" -> List.of();
                        default -> null;
                    }
            );
            FabricLauncherBase.setLauncher(stubLauncher);
            installedStubLauncher = true;
        }
        if (GlobalProperties.get(GlobalProperties.Keys.INIT) == null) {
            GlobalProperties.put(GlobalProperties.Keys.INIT, MixinBootstrap.VERSION);
        }
    }

    @AfterAll
    static void restoreFabricLauncherForUnitTests() throws Exception {
        if (installedStubLauncher) {
            Field launcherField = FabricLauncherBase.class.getDeclaredField("launcher");
            launcherField.setAccessible(true);
            launcherField.set(null, null);
            installedStubLauncher = false;
        }
    }

    @AfterEach
    void cleanupSystemProperties() {
        System.clearProperty("artynis.remapped.dir");
        System.clearProperty("artynis.adapt.enabled");
        System.clearProperty("artynis.adapt.fallback.enabled");
        VanillaFallbackManager.clearActiveForTest();
    }

    @Test
    void t26InterplayDefect1SharedMixinConfigAndRefmapIsolationOnFlatClasspath(@TempDir Path tmp) throws Exception {
        Path remappedDir = tmp.resolve("remapped");
        System.setProperty("artynis.remapped.dir", remappedDir.toString());

        Path modAJar = tmp.resolve("t26-interplay-moda.jar");
        Path modBJar = tmp.resolve("t26-interplay-modb.jar");

        String cfgA = "{\"required\":true,\"package\":\"t26.interplay.moda.mixin\",\"refmap\":\"refmap.json\",\"mixins\":[\"MixinModA\"]}";
        String rmA = "{\"mappings\":{\"t26/interplay/moda/mixin/MixinModA\":{\"hookA\":\"Lnet/minecraft/server/MinecraftServer;method_a()V\"}}}";
        writeJar(modAJar, Map.of(
                "mixins.json", cfgA.getBytes(StandardCharsets.UTF_8),
                "refmap.json", rmA.getBytes(StandardCharsets.UTF_8),
                "t26/interplay/moda/mixin/MixinModA.class", buildSimpleMixinClass("t26/interplay/moda/mixin/MixinModA", "net/minecraft/server/MinecraftServer")
        ));

        String cfgB = "{\"required\":true,\"package\":\"t26.interplay.modb.mixin\",\"refmap\":\"refmap.json\",\"mixins\":[\"MixinModB\"]}";
        String rmB = "{\"mappings\":{\"t26/interplay/modb/mixin/MixinModB\":{\"hookB\":\"Lnet/minecraft/server/MinecraftServer;method_b()V\"}}}";
        writeJar(modBJar, Map.of(
                "mixins.json", cfgB.getBytes(StandardCharsets.UTF_8),
                "refmap.json", rmB.getBytes(StandardCharsets.UTF_8),
                "t26/interplay/modb/mixin/MixinModB.class", buildSimpleMixinClass("t26/interplay/modb/mixin/MixinModB", "net/minecraft/server/MinecraftServer")
        ));

        SrgToIntermediaryMapper mapper = new SrgToIntermediaryMapper();
        Remapper remapper = mapper.createRemapper();
        FmlBytecodeTransforms fml = new FmlBytecodeTransforms();

        ForgeModRemapper.RemapSummary sumA = ForgeModRemapper.remapJar(
                modAJar, ForgeModDiscoverer.sha256File(modAJar), List.of("mixins.json"), "t26_interplay_ctx",
                mapper, remapper, fml, new HashMap<>(), new HashMap<>(), Map.of(),
                getClass().getClassLoader(), null, Dist.DEDICATED_SERVER
        );
        ForgeModRemapper.RemapSummary sumB = ForgeModRemapper.remapJar(
                modBJar, ForgeModDiscoverer.sha256File(modBJar), List.of("mixins.json"), "t26_interplay_ctx",
                mapper, remapper, fml, new HashMap<>(), new HashMap<>(), Map.of(),
                getClass().getClassLoader(), null, Dist.DEDICATED_SERVER
        );

        String cfgBRemappedText;
        try (ZipFile zfB = new ZipFile(sumB.remappedJarPath().toFile())) {
            ZipEntry ze = zfB.getEntry("mixins.json");
            assertNotNull(ze);
            try (InputStream is = zfB.getInputStream(ze)) {
                cfgBRemappedText = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
        JsonObject cfgBObj = JsonParser.parseString(cfgBRemappedText).getAsJsonObject();
        String rmPathB = cfgBObj.get("refmap").getAsString();

        // Put both remapped jars onto a single flat ClassLoader matching KnotClassLoader.
        try (URLClassLoader flatCl = new URLClassLoader(
                new URL[]{sumA.remappedJarPath().toUri().toURL(), sumB.remappedJarPath().toUri().toURL()},
                getClass().getClassLoader())) {
            try (InputStream rmStream = flatCl.getResourceAsStream(rmPathB)) {
                assertNotNull(rmStream, "Mod B refmap resource must resolve on flat classpath");
                String resolvedRefmapB = new String(rmStream.readAllBytes(), StandardCharsets.UTF_8);
                assertTrue(resolvedRefmapB.contains("MixinModB"),
                        "Mod B refmap on flat ClassLoader was shadowed by Mod A refmap: " + resolvedRefmapB);
            }
        }
    }

    @Test
    void t26InterplayDefect2VanillaAndMixinMergedCallerOriginDispatch(@TempDir Path tmp) throws Exception {
        String apiInternal = "net/minecraftforge/t26interplay/DispatchedApi";
        String forgeCallerInternal = "t26/interplay/forgemod/ForgeCaller";
        String fabricCallerInternal = "t26/interplay/fabmod/FabricCaller";
        String fabricMixinRes = "t26/interplay/fabmod/FabricCallerMixin.class";
        String patchesHelperInternal = "io/github/lijiahua1024/rotcennoc/patches/bridge/T26InterplayPatchesCaller";
        String vanillaClassInternal = "net/minecraft/t26interplay/PatchedVanillaCaller";

        Path forgeJar = tmp.resolve("forge-api-and-mod.jar");
        writeJar(forgeJar, Map.of(
                apiInternal + ".class", buildDispatchedApiClass(apiInternal),
                forgeCallerInternal + ".class", buildSimpleCallerClass(forgeCallerInternal, apiInternal, "call", null)
        ));
        ArtynisCollisionDispatch.registerForgeCodeSource(forgeJar);

        Path fabricJar = tmp.resolve("fabric-mod.jar");
        writeJar(fabricJar, Map.of(
                fabricCallerInternal + ".class", buildSimpleCallerClass(fabricCallerInternal, apiInternal, "call", null),
                fabricMixinRes, buildEmptyObjectClass("t26/interplay/fabmod/FabricCallerMixin")
        ));

        // Simulate server-intermediary.jar and artynis-rotcennoc-patches.jar (neither registered via registerForgeCodeSource in 7ea71ff)
        Path mcJar = tmp.resolve("minecraft-intermediary.jar");
        writeJar(mcJar, Map.of(
                vanillaClassInternal + ".class", buildVanillaMultiOriginCallerClass(
                        vanillaClassInternal,
                        apiInternal,
                        "t26.interplay.fabmod.FabricCallerMixin",
                        "io.github.lijiahua1024.rotcennoc.patches.mixin.T26InterplayConflictMixin"
                )
        ));
        Path patchesJar = tmp.resolve("artynis-patches.jar");
        writeJar(patchesJar, Map.of(
                patchesHelperInternal + ".class", buildSimpleCallerClass(patchesHelperInternal, apiInternal, "call", null),
                "io/github/lijiahua1024/rotcennoc/patches/mixin/T26InterplayConflictMixin.class",
                buildEmptyObjectClass("io/github/lijiahua1024/rotcennoc/patches/mixin/T26InterplayConflictMixin")
        ));

        try (URLClassLoader cl = new URLClassLoader(
                new URL[]{
                        forgeJar.toUri().toURL(),
                        fabricJar.toUri().toURL(),
                        mcJar.toUri().toURL(),
                        patchesJar.toUri().toURL()
                },
                getClass().getClassLoader())) {
            Class<?> forgeCaller = Class.forName(forgeCallerInternal.replace('/', '.'), true, cl);
            Class<?> fabricCaller = Class.forName(fabricCallerInternal.replace('/', '.'), true, cl);
            Class<?> vanillaCaller = Class.forName(vanillaClassInternal.replace('/', '.'), true, cl);
            Class<?> patchesCaller = Class.forName(patchesHelperInternal.replace('/', '.'), true, cl);

            assertEquals(Boolean.FALSE, forgeCaller.getMethod("call").invoke(null),
                    "Registered Forge jar caller must be classified as non-Fabric");
            assertEquals(Boolean.TRUE, fabricCaller.getMethod("call").invoke(null),
                    "Third-party Fabric jar caller must be classified as Fabric");
            assertEquals(Boolean.FALSE, vanillaCaller.getMethod("callFromForgePatchedVanilla").invoke(null),
                    "Forge-patched vanilla method without Fabric @MixinMerged must NOT be misclassified as Fabric caller");
            assertEquals(Boolean.TRUE, vanillaCaller.getMethod("callFromFabricMixinMerged").invoke(null),
                    "Third-party Fabric @MixinMerged handler on vanilla class must be classified as Fabric caller");
            assertEquals(Boolean.FALSE, vanillaCaller.getMethod("callFromArtynisPatchesMixinMerged").invoke(null),
                    "Artynis patches @MixinMerged handler on vanilla class must NOT be classified as Fabric caller");
            assertEquals(Boolean.FALSE, patchesCaller.getMethod("call").invoke(null),
                    "Artynis patches bridge helper must NOT be classified as Fabric caller");
        }
    }

    @Test
    void t26InterplayDefect3ReactiveFallbackPreservesSurvivingMixinAdaptations(@TempDir Path tmp) throws Exception {
        String targetInter = "net/minecraft/class_1309";
        String targetDot = targetInter.replace('/', '.');
        String healName = "method_6025";
        String healDesc = "(F)V";
        String shearsName = "method_5992";
        String shearsDesc = "(Lnet/minecraft/class_1799;)Z";

        byte[] vanillaTarget = buildTwoMethodTargetClass(targetInter, false);
        byte[] forgeTarget = buildTwoMethodTargetClass(targetInter, true);

        String mixinInternal = "t26/interplay/moda/MultiMethodAdaptMixin";
        String mixinDot = mixinInternal.replace('/', '.');
        byte[] mixinBytes = buildMultiMethodAdaptMixin(mixinInternal, targetInter, healName + healDesc, shearsName + shearsDesc);
        String cfgName = "t26_interplay_adapt_a.mixins.json";
        String cfgJson = "{\"package\":\"t26.interplay.moda\",\"mixins\":[\"MultiMethodAdaptMixin\"]}";

        Path modAJar = tmp.resolve("t26-interplay-faba.jar");
        writeJar(modAJar, Map.of(
                cfgName, cfgJson.getBytes(StandardCharsets.UTF_8),
                mixinInternal + ".class", mixinBytes
        ));

        Path manifestFile = tmp.resolve("manifest.json");
        Path conflictsFile = tmp.resolve("conflicts.json");
        Files.writeString(manifestFile, """
                {
                  "added_classes": [],
                  "classes": [
                    {
                      "moj": "net/minecraft/world/entity/LivingEntity",
                      "inter": "net/minecraft/class_1309",
                      "methods": [
                        {"srg":"m_5634_","inter":"method_6025","desc_moj":"(F)V","desc_inter":"(F)V","kind":"modified","action":"replace"},
                        {"srg":"m_29855_","inter":"method_5992","desc_moj":"(Lnet/minecraft/world/item/ItemStack;)Z","desc_inter":"(Lnet/minecraft/class_1799;)Z","kind":"modified","action":"replace"}
                      ]
                    }
                  ],
                  "access_transformers": []
                }
                """, StandardCharsets.UTF_8);
        Files.writeString(conflictsFile, "{\"conflicts\":[]}", StandardCharsets.UTF_8);
        PatchManifest manifest = PatchManifest.load(manifestFile.toString(), conflictsFile.toString());

        Map<String, byte[]> vMap = new HashMap<>(Map.of(targetInter, vanillaTarget));
        Map<String, byte[]> fMap = new HashMap<>(Map.of(targetDot, forgeTarget));

        IMixinConfig mockCfg = simpleMockMixinConfig(cfgName, "t26_interplay_faba");

        MixinEnvironment env = MixinEnvironment.getCurrentEnvironment();
        Object prevTransformer = env.getActiveTransformer();
        IMixinTransformer mockTransformer = buildMockTransformerWithPendingConfigs(List.of(mockCfg));
        try (URLClassLoader cl = new URLClassLoader(new URL[]{modAJar.toUri().toURL()}, getClass().getClassLoader())) {
            env.setActiveTransformer(mockTransformer);
            MixinAutoAdapter adapter = new MixinAutoAdapter(vMap, fMap, Map.of(), manifest, null, null, true);
            adapter.adaptRegisteredConfigs(cl, EnvType.SERVER);

            assertEquals(2, adapter.report().adapted().size(), "Both methods on MultiMethodAdaptMixin must adapt initially");
            assertTrue(fMap.containsKey(mixinDot), "Adapted Mixin bytes must be installed before reactive fallback");

            // Second Fabric mod triggers Layer B REACTIVE fallback ONLY on method_6025(F)V.
            RuntimeException mixErr = new RuntimeException(
                    "Critical injection failure: Callback method brokenHealHook in t26_interplay_fabb.mixins.json:BrokenHealMixin "
                            + "from mod t26_interplay_fabb failed injection check in net/minecraft/class_1309::method_6025(F)V"
            );
            byte[] revertedTarget = adapter.fallbackManager().tryReactiveFallback(targetDot, mixErr, cl);
            assertNotNull(revertedTarget, "Layer B reactive fallback must revert method_6025(F)V");
            assertTrue(adapter.fallbackManager().isMethodReverted(targetInter + "#" + healName + healDesc));
            assertFalse(adapter.fallbackManager().isMethodReverted(targetInter + "#" + shearsName + shearsDesc),
                    "Sibling method_5992 must remain Forge-patched");

            byte[] survivingMixinBytes = fMap.get(mixinDot);
            assertNotNull(survivingMixinBytes,
                    "Reactive fallback on method_6025 wiped MultiMethodAdaptMixin completely, losing surviving Rule 1 adaptation on method_5992");
            assertEquals(1, adapter.report().adapted().size(),
                    "Surviving Rule 1 adaptation on method_5992 must remain recorded in AdaptReport");

            ClassNode survivingCn = readClassNode(survivingMixinBytes);
            MethodNode shearsHandler = AdaptModels.findMethod(survivingCn, "checkShears", "(Z)Z");
            assertNotNull(shearsHandler);
            AnnotationNode mev = AdaptModels.findAnnotation(
                    shearsHandler.visibleAnnotations, shearsHandler.invisibleAnnotations, AdaptModels.ME_MODIFY_EXPR_DESC
            );
            List<AdaptModels.AtSpec> shearsAts = AdaptModels.parseAts(mev, AdaptModels.Refmap.empty(), survivingCn.name, false);
            assertEquals(1, shearsAts.size());
            assertTrue(shearsAts.get(0).target.contains("canPerformAction"),
                    "Surviving method_5992 handler must keep Forge canPerformAction retarget, got: " + shearsAts.get(0).target);
        } finally {
            if (prevTransformer instanceof IMixinTransformer imt) {
                env.setActiveTransformer(imt);
            }
        }
    }

    @Test
    void t26InterplayDefect4CompatRetargetResolvesColocatedAndDeferredForgeRefmaps(@TempDir Path tmp) throws Exception {
        // Part A: Two Fabric jars on classpath share refmap filename "shared.refmap.json";
        // Jar 1 (first on classpath) maps unrelated Mixin1, Jar 2 owns Fab2Mixin.
        String fab1Mixin = "t26/interplay/fab1/Fab1Mixin";
        String fab2Mixin = "t26/interplay/fab2/Fab2Mixin";
        String forgeMixin = "t26/interplay/forgemod/ForgeDeferredMixin";

        Path jar1 = tmp.resolve("fab1.jar");
        writeJar(jar1, Map.of(
                "t26_fab1.mixins.json", "{\"package\":\"t26.interplay.fab1\",\"refmap\":\"shared.refmap.json\",\"mixins\":[\"Fab1Mixin\"]}".getBytes(StandardCharsets.UTF_8),
                "shared.refmap.json", "{\"mappings\":{\"t26/interplay/fab1/Fab1Mixin\":{\"alias\":\"wrongMethod()V\"}}}".getBytes(StandardCharsets.UTF_8),
                fab1Mixin + ".class", buildRefmapInjectMixin(fab1Mixin, "example/Target", "alias", "Lexample/Hooks;oldA()V")
        ));

        Path jar2 = tmp.resolve("fab2.jar");
        writeJar(jar2, Map.of(
                "t26_fab2.mixins.json", "{\"package\":\"t26.interplay.fab2\",\"refmap\":\"shared.refmap.json\",\"mixins\":[\"Fab2Mixin\"]}".getBytes(StandardCharsets.UTF_8),
                "shared.refmap.json", "{\"mappings\":{\"t26/interplay/fab2/Fab2Mixin\":{\"alias\":\"correctFab2Method()V\"}}}".getBytes(StandardCharsets.UTF_8),
                fab2Mixin + ".class", buildRefmapInjectMixin(fab2Mixin, "example/Target", "alias", "Lexample/Hooks;oldB()V")
        ));

        // Part B: External Forge mod jar added AFTER Phase 1 indexRegisteredRefmaps (simulating Step 7 / Phase 3).
        Path forgeRemappedJar = tmp.resolve("forge-remapped.jar");
        writeJar(forgeRemappedJar, Map.of(
                "t26_forge.mixins.json", "{\"package\":\"t26.interplay.forgemod\",\"refmap\":\"forge.refmap.json\",\"mixins\":[\"ForgeDeferredMixin\"]}".getBytes(StandardCharsets.UTF_8),
                "forge.refmap.json", "{\"mappings\":{\"t26/interplay/forgemod/ForgeDeferredMixin\":{\"forgeAlias\":\"resolvedForgeTarget()V\"}}}".getBytes(StandardCharsets.UTF_8),
                forgeMixin + ".class", buildRefmapInjectMixin(forgeMixin, "example/Target", "forgeAlias", "Lexample/Hooks;oldForge()V")
        ));

        IMixinConfig cfg1 = simpleMockMixinConfig("t26_fab1.mixins.json", "t26_fab1");
        IMixinConfig cfg2 = simpleMockMixinConfig("t26_fab2.mixins.json", "t26_fab2");
        MixinEnvironment env = MixinEnvironment.getCurrentEnvironment();
        Object prevTransformer = env.getActiveTransformer();
        try (URLClassLoader phase1Cl = new URLClassLoader(
                new URL[]{jar1.toUri().toURL(), jar2.toUri().toURL()}, getClass().getClassLoader())) {
            env.setActiveTransformer(buildMockTransformerWithPendingConfigs(List.of(cfg1, cfg2)));

            Map<String, byte[]> patched = new HashMap<>();
            try (URLClassLoader phase3Cl = new URLClassLoader(
                    new URL[]{jar1.toUri().toURL(), jar2.toUri().toURL(), forgeRemappedJar.toUri().toURL()},
                    getClass().getClassLoader())) {
                SafeClassWriter.ClassByteSource byteSource = SafeClassWriter.fromMapAndClassLoader(null, phase3Cl);
                CompatRuleEngine engine = new CompatRuleEngine(patched, byteSource, null, null);
                engine.indexRegisteredRefmaps(phase1Cl);

                Set<String> modified = new HashSet<>();
                CompatDescriptor.RetargetInjectionRule fab2Rule = new CompatDescriptor.RetargetInjectionRule(
                        fab2Mixin, "onHook", null, "@Inject", null,
                        List.of(new CompatDescriptor.AtData("INVOKE", "Lexample/Hooks;newB()V", 0, null, null, null, null, List.of())),
                        null, null, null, null, null, null, null, 1
                );
                assertTrue(engine.applyRetargetInjectionDirect("t26_interplay_compat", fab2Rule, modified));
                ClassNode fab2Out = readClassNode(patched.get(fab2Mixin.replace('/', '.')));
                AnnotationNode fab2Inj = AdaptModels.findAnnotation(
                        AdaptModels.findMethod(fab2Out, "onHook", "()V").visibleAnnotations, null, AdaptModels.INJECT_DESC
                );
                assertEquals(List.of("correctFab2Method()V"), AdaptModels.getAnnValue(fab2Inj, "method"),
                        "Fab2Mixin refmap was shadowed by Fab1Mixin shared.refmap.json");

                CompatDescriptor.RetargetInjectionRule forgeRule = new CompatDescriptor.RetargetInjectionRule(
                        forgeMixin, "onHook", null, "@Inject", null,
                        List.of(new CompatDescriptor.AtData("INVOKE", "Lexample/Hooks;newForge()V", 0, null, null, null, null, List.of())),
                        null, null, null, null, null, null, null, 1
                );
                assertTrue(engine.applyRetargetInjectionDirect("t26_interplay_compat_forge", forgeRule, modified));
                ClassNode forgeOut = readClassNode(patched.get(forgeMixin.replace('/', '.')));
                AnnotationNode forgeInj = AdaptModels.findAnnotation(
                        AdaptModels.findMethod(forgeOut, "onHook", "()V").visibleAnnotations, null, AdaptModels.INJECT_DESC
                );
                assertEquals(List.of("resolvedForgeTarget()V"), AdaptModels.getAnnValue(forgeInj, "method"),
                        "Phase 3 deferred Forge Mixin lost its refmap method binding when remap=false was set");
            }
        } finally {
            if (prevTransformer instanceof IMixinTransformer imt) {
                env.setActiveTransformer(imt);
            }
        }
    }

    @Test
    void t26InterplayCleanPathCrossModAtAndMultiJarEventHierarchy(@TempDir Path tmp) throws Exception {
        // Clean path dynamic verification: Mod B AT widens Mod A private final field + method,
        // and Mod B custom Event extends Mod A abstract Event across separate jars.
        String modAHolderInternal = "t26/interplay/clean/moda/ModAHolder";
        String modABaseEventInternal = "t26/interplay/clean/moda/ModABaseEvent";
        String modBChildEventInternal = "t26/interplay/clean/modb/ModBChildEvent";

        Path modAJar = tmp.resolve("clean-moda.jar");
        byte[] holderOrig = buildPrivateFinalHolderClass(modAHolderInternal);
        byte[] baseEventOrig = buildEventSubclass(modABaseEventInternal, "net/minecraftforge/eventbus/api/Event", true);
        writeJar(modAJar, Map.of(
                modAHolderInternal + ".class", holderOrig,
                modABaseEventInternal + ".class", baseEventOrig
        ));

        Path modBJar = tmp.resolve("clean-modb.jar");
        byte[] childEventOrig = buildEventSubclass(modBChildEventInternal, modABaseEventInternal, false);
        writeJar(modBJar, Map.of(modBChildEventInternal + ".class", childEventOrig));

        SrgToIntermediaryMapper mapper = new SrgToIntermediaryMapper();
        Remapper remapper = mapper.createRemapper();
        List<PatchManifest.AccessTransformerEntry> ats = AccessTransformerParser.parse(
                "public-f t26.interplay.clean.moda.ModAHolder secretValue\n"
                        + "public-f t26.interplay.clean.moda.ModAHolder secretCompute()I\n",
                "t26_interplay_modb:accesstransformer.cfg", mapper, remapper
        );
        Map<String, List<PatchManifest.AccessTransformerEntry>> groupedAts = AccessTransformerParser.groupByInterClass(ats);

        ClassNode holderNode = readClassNode(holderOrig);
        AccessTransformerApplier.apply(holderNode, groupedAts.get(modAHolderInternal));
        byte[] holderTransformed = writeClassNode(holderNode, ClassWriter.COMPUTE_MAXS);

        Map<String, String> sharedSuperMap = new HashMap<>();
        Map<String, SafeClassWriter.Meta> sharedMetas = new HashMap<>();
        ForgeModRemapper.collectSuperMapFromJar(modAJar, mapper, sharedSuperMap, sharedMetas);
        ForgeModRemapper.collectSuperMapFromJar(modBJar, mapper, sharedSuperMap, sharedMetas);

        FmlBytecodeTransforms fml = new FmlBytecodeTransforms();
        ClassNode baseEventNode = readClassNode(baseEventOrig);
        assertTrue(fml.applyEventSubclassTransform(baseEventNode, sharedSuperMap, getClass().getClassLoader()));
        ClassNode childEventNode = readClassNode(childEventOrig);
        assertTrue(fml.applyEventSubclassTransform(childEventNode, sharedSuperMap, getClass().getClassLoader()));

        SafeClassWriter.MetaSource metaSource = SafeClassWriter.fromMetaMapAndClassLoader(sharedMetas, getClass().getClassLoader());
        SafeClassWriter cwBase = new SafeClassWriter(ClassWriter.COMPUTE_FRAMES, metaSource);
        baseEventNode.accept(cwBase);
        SafeClassWriter cwChild = new SafeClassWriter(ClassWriter.COMPUTE_FRAMES, metaSource);
        childEventNode.accept(cwChild);

        Map<String, byte[]> memClasses = Map.of(
                modAHolderInternal.replace('/', '.'), holderTransformed,
                modABaseEventInternal.replace('/', '.'), cwBase.toByteArray(),
                modBChildEventInternal.replace('/', '.'), cwChild.toByteArray()
        );
        ClassLoader cl = new ClassLoader(getClass().getClassLoader()) {
            @Override
            protected Class<?> findClass(String name) throws ClassNotFoundException {
                byte[] b = memClasses.get(name);
                if (b != null) return defineClass(name, b, 0, b.length);
                return super.findClass(name);
            }
        };

        Class<?> holderCls = cl.loadClass(modAHolderInternal.replace('/', '.'));
        Field f = holderCls.getField("secretValue");
        assertTrue(Modifier.isPublic(f.getModifiers()) && !Modifier.isFinal(f.getModifiers()));
        Method m = holderCls.getMethod("secretCompute");
        assertTrue(Modifier.isPublic(m.getModifiers()) && !Modifier.isFinal(m.getModifiers()));

        Class<?> childEventCls = cl.loadClass(modBChildEventInternal.replace('/', '.'));
        Object ev = childEventCls.getConstructor().newInstance();
        Object listenerList = childEventCls.getMethod("getListenerList").invoke(ev);
        assertNotNull(listenerList, "Cross-jar custom Event subclass must synthesize working ListenerList");
    }

    // ---- Bytecode & test helpers ----

    private static IMixinConfig simpleMockMixinConfig(String cfgName, String modId) {
        return (IMixinConfig) Proxy.newProxyInstance(
                IMixinConfig.class.getClassLoader(),
                new Class<?>[]{IMixinConfig.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> cfgName;
                    case "hasDecoration" -> "fabric-modId".equals(args[0]);
                    case "getDecoration" -> "fabric-modId".equals(args[0]) ? modId : null;
                    case "isRequired", "select" -> Boolean.TRUE;
                    case "getPriority", "getDefaultMixinPriority", "getDefaultRequiredInjections", "getMaxShiftByValue" -> 0;
                    default -> null;
                }
        );
    }

    private static IMixinTransformer buildMockTransformerWithPendingConfigs(List<IMixinConfig> inputConfigs) throws Exception {
        Object holder = new Object() {
            @SuppressWarnings("unused")
            public final List<IMixinConfig> pendingConfigs = new ArrayList<>(inputConfigs);
            @SuppressWarnings("unused")
            public final List<IMixinConfig> configs = List.of();
        };
        String implInternal = "t26/interplay/mock/MockMixinTransformerImpl";
        String ifaceInternal = Type.getInternalName(IMixinTransformer.class);
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, implInternal, null, "java/lang/Object", new String[]{ifaceInternal});
        cw.visitField(Opcodes.ACC_PUBLIC, "processor", "Ljava/lang/Object;", null, null).visitEnd();

        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(Ljava/lang/Object;)V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitVarInsn(Opcodes.ALOAD, 1);
        ctor.visitFieldInsn(Opcodes.PUTFIELD, implInternal, "processor", "Ljava/lang/Object;");
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();

        for (Method m : IMixinTransformer.class.getMethods()) {
            if (m.getDeclaringClass() == Object.class || m.isDefault() || Modifier.isStatic(m.getModifiers())) continue;
            String desc = Type.getMethodDescriptor(m);
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, m.getName(), desc, null, null);
            mv.visitCode();
            Type ret = Type.getReturnType(m);
            switch (ret.getSort()) {
                case Type.VOID -> mv.visitInsn(Opcodes.RETURN);
                case Type.BOOLEAN, Type.BYTE, Type.CHAR, Type.SHORT, Type.INT -> {
                    mv.visitInsn(Opcodes.ICONST_0);
                    mv.visitInsn(Opcodes.IRETURN);
                }
                case Type.LONG -> {
                    mv.visitInsn(Opcodes.LCONST_0);
                    mv.visitInsn(Opcodes.LRETURN);
                }
                case Type.FLOAT -> {
                    mv.visitInsn(Opcodes.FCONST_0);
                    mv.visitInsn(Opcodes.FRETURN);
                }
                case Type.DOUBLE -> {
                    mv.visitInsn(Opcodes.DCONST_0);
                    mv.visitInsn(Opcodes.DRETURN);
                }
                default -> {
                    mv.visitInsn(Opcodes.ACONST_NULL);
                    mv.visitInsn(Opcodes.ARETURN);
                }
            }
            mv.visitMaxs(0, 0);
            mv.visitEnd();
        }
        cw.visitEnd();
        byte[] bytes = cw.toByteArray();
        ClassLoader cl = new ClassLoader(IMixinTransformer.class.getClassLoader()) {
            Class<?> define() {
                return defineClass(implInternal.replace('/', '.'), bytes, 0, bytes.length);
            }
        };
        Class<?> cls = (Class<?>) cl.getClass().getDeclaredMethod("define").invoke(cl);
        return (IMixinTransformer) cls.getConstructor(Object.class).newInstance(holder);
    }

    private static byte[] buildSimpleMixinClass(String mixinInternal, String targetInternal) {
        ClassNode cn = new ClassNode(Opcodes.ASM9);
        cn.version = Opcodes.V17;
        cn.access = Opcodes.ACC_PUBLIC;
        cn.name = mixinInternal;
        cn.superName = "java/lang/Object";
        AnnotationNode mAnn = new AnnotationNode(Opcodes.ASM9, AdaptModels.MIXIN_DESC);
        AdaptModels.setAnnValue(mAnn, "value", List.of(Type.getObjectType(targetInternal)));
        cn.invisibleAnnotations = new ArrayList<>(List.of(mAnn));
        return writeClassNode(cn, ClassWriter.COMPUTE_MAXS);
    }

    private static byte[] buildRefmapInjectMixin(String mixinInternal, String targetInternal, String methodAlias, String invokeTarget) {
        ClassNode cn = new ClassNode(Opcodes.ASM9);
        cn.version = Opcodes.V17;
        cn.access = Opcodes.ACC_PUBLIC;
        cn.name = mixinInternal;
        cn.superName = "java/lang/Object";
        AnnotationNode mAnn = new AnnotationNode(Opcodes.ASM9, AdaptModels.MIXIN_DESC);
        AdaptModels.setAnnValue(mAnn, "value", List.of(Type.getObjectType(targetInternal)));
        cn.invisibleAnnotations = new ArrayList<>(List.of(mAnn));

        MethodNode mn = new MethodNode(Opcodes.ACC_PRIVATE, "onHook", "()V", null, null);
        mn.instructions.add(new InsnNode(Opcodes.RETURN));
        AnnotationNode inj = new AnnotationNode(Opcodes.ASM9, AdaptModels.INJECT_DESC);
        AdaptModels.setAnnValue(inj, "method", List.of(methodAlias));
        AnnotationNode at = new AnnotationNode(Opcodes.ASM9, AdaptModels.AT_DESC);
        AdaptModels.setAnnValue(at, "value", "INVOKE");
        AdaptModels.setAnnValue(at, "target", invokeTarget);
        AdaptModels.setAnnValue(inj, "at", List.of(at));
        mn.visibleAnnotations = new ArrayList<>(List.of(inj));
        cn.methods.add(mn);
        return writeClassNode(cn, ClassWriter.COMPUTE_MAXS);
    }

    private static byte[] buildTwoMethodTargetClass(String targetInter, boolean forgeVersion) {
        ClassNode cn = new ClassNode(Opcodes.ASM9);
        cn.version = Opcodes.V17;
        cn.access = Opcodes.ACC_PUBLIC;
        cn.name = targetInter;
        cn.superName = "java/lang/Object";

        // Method 1: method_6025(F)V (1 return in vanilla, 2 returns in Forge)
        MethodNode heal = new MethodNode(Opcodes.ACC_PUBLIC, "method_6025", "(F)V", null, null);
        if (forgeVersion) {
            LabelNode cont = new LabelNode();
            heal.instructions.add(new VarInsnNode(Opcodes.FLOAD, 1));
            heal.instructions.add(new InsnNode(Opcodes.FCONST_0));
            heal.instructions.add(new InsnNode(Opcodes.FCMPL));
            heal.instructions.add(new JumpInsnNode(Opcodes.IFGT, cont));
            heal.instructions.add(new InsnNode(Opcodes.RETURN));
            heal.instructions.add(cont);
        }
        heal.instructions.add(new InsnNode(Opcodes.RETURN));
        cn.methods.add(heal);

        // Method 2: method_5992(Lnet/minecraft/class_1799;)Z (stack.is vs stack.canPerformAction)
        MethodNode shears = new MethodNode(Opcodes.ACC_PUBLIC, "method_5992", "(Lnet/minecraft/class_1799;)Z", null, null);
        shears.instructions.add(new VarInsnNode(Opcodes.ALOAD, 1));
        if (forgeVersion) {
            shears.instructions.add(new FieldInsnNode(Opcodes.GETSTATIC, "net/minecraftforge/common/ToolActions", "SHEARS_HARVEST", "Lnet/minecraftforge/common/ToolAction;"));
            shears.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "net/minecraft/class_1799", "canPerformAction", "(Lnet/minecraftforge/common/ToolAction;)Z", false));
        } else {
            shears.instructions.add(new FieldInsnNode(Opcodes.GETSTATIC, "net/minecraft/class_1802", "field_8868", "Lnet/minecraft/class_1792;"));
            shears.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "net/minecraft/class_1799", "method_31574", "(Lnet/minecraft/class_1792;)Z", false));
        }
        shears.instructions.add(new InsnNode(Opcodes.IRETURN));
        cn.methods.add(shears);

        return writeClassNode(cn, ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES);
    }

    private static byte[] buildMultiMethodAdaptMixin(String mixinInternal, String targetInter, String healSig, String shearsSig) {
        ClassNode cn = new ClassNode(Opcodes.ASM9);
        cn.version = Opcodes.V17;
        cn.access = Opcodes.ACC_PUBLIC;
        cn.name = mixinInternal;
        cn.superName = "java/lang/Object";
        AnnotationNode mAnn = new AnnotationNode(Opcodes.ASM9, AdaptModels.MIXIN_DESC);
        AdaptModels.setAnnValue(mAnn, "value", Collections.singletonList(Type.getObjectType(targetInter)));
        cn.invisibleAnnotations = new ArrayList<>(List.of(mAnn));

        MethodNode h1 = new MethodNode(Opcodes.ACC_PRIVATE, "onHealReturn", "(FLorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V", null, null);
        h1.instructions.add(new InsnNode(Opcodes.RETURN));
        AnnotationNode inj = new AnnotationNode(Opcodes.ASM9, AdaptModels.INJECT_DESC);
        AdaptModels.setAnnValue(inj, "method", Collections.singletonList(healSig));
        AnnotationNode atRet = new AnnotationNode(Opcodes.ASM9, AdaptModels.AT_DESC);
        AdaptModels.setAnnValue(atRet, "value", "RETURN");
        AdaptModels.setAnnValue(inj, "at", Collections.singletonList(atRet));
        h1.visibleAnnotations = new ArrayList<>(List.of(inj));
        cn.methods.add(h1);

        MethodNode h2 = new MethodNode(Opcodes.ACC_PRIVATE, "checkShears", "(Z)Z", null, null);
        h2.instructions.add(new VarInsnNode(Opcodes.ILOAD, 1));
        h2.instructions.add(new InsnNode(Opcodes.IRETURN));
        AnnotationNode mev = new AnnotationNode(Opcodes.ASM9, AdaptModels.ME_MODIFY_EXPR_DESC);
        AdaptModels.setAnnValue(mev, "method", Collections.singletonList(shearsSig));
        AnnotationNode atInv = new AnnotationNode(Opcodes.ASM9, AdaptModels.AT_DESC);
        AdaptModels.setAnnValue(atInv, "value", "INVOKE");
        AdaptModels.setAnnValue(atInv, "target", "Lnet/minecraft/class_1799;method_31574(Lnet/minecraft/class_1792;)Z");
        AdaptModels.setAnnValue(mev, "at", Collections.singletonList(atInv));
        h2.visibleAnnotations = new ArrayList<>(List.of(mev));
        cn.methods.add(h2);

        return writeClassNode(cn, ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES);
    }

    private static byte[] buildDispatchedApiClass(String apiInternal) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, apiInternal, null, "java/lang/Object", null);
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "isFabric", "()Z", null, null);
        mv.visitCode();
        mv.visitLdcInsn(Type.getObjectType(apiInternal));
        mv.visitMethodInsn(Opcodes.INVOKESTATIC,
                "io/github/lijiahua1024/rotcennoc/kernel/bridge/ArtynisCollisionDispatch",
                "isFabricCaller", "(Ljava/lang/Class;)Z", false);
        mv.visitInsn(Opcodes.IRETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildSimpleCallerClass(String internal, String apiInternal, String methodName, String mixinMergedFrom) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, "java/lang/Object", null);
        emitCallToApi(cw, apiInternal, methodName, mixinMergedFrom);
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildVanillaMultiOriginCallerClass(
            String internal, String apiInternal, String fabricMixinDot, String patchesMixinDot
    ) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, "java/lang/Object", null);
        emitCallToApi(cw, apiInternal, "callFromForgePatchedVanilla", null);
        emitCallToApi(cw, apiInternal, "callFromFabricMixinMerged", fabricMixinDot);
        emitCallToApi(cw, apiInternal, "callFromArtynisPatchesMixinMerged", patchesMixinDot);
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void emitCallToApi(ClassWriter cw, String apiInternal, String methodName, String mixinMergedFrom) {
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, methodName, "()Z", null, null);
        if (mixinMergedFrom != null) {
            AnnotationVisitor av = mv.visitAnnotation("Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;", true);
            av.visit("mixin", mixinMergedFrom);
            av.visit("priority", 1000);
            av.visitEnd();
        }
        mv.visitCode();
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, apiInternal, "isFabric", "()Z", false);
        mv.visitInsn(Opcodes.IRETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static byte[] buildEmptyObjectClass(String internal) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, "java/lang/Object", null);
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildPrivateFinalHolderClass(String internal) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, "java/lang/Object", null);
        cw.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL, "secretValue", "I", null, null).visitEnd();
        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitIntInsn(Opcodes.BIPUSH, 7);
        ctor.visitFieldInsn(Opcodes.PUTFIELD, internal, "secretValue", "I");
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();

        MethodVisitor sec = cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL, "secretCompute", "()I", null, null);
        sec.visitCode();
        sec.visitIntInsn(Opcodes.BIPUSH, 42);
        sec.visitInsn(Opcodes.IRETURN);
        sec.visitMaxs(0, 0);
        sec.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildEventSubclass(String internal, String superInternal, boolean isAbstract) {
        int acc = Opcodes.ACC_PUBLIC | (isAbstract ? Opcodes.ACC_ABSTRACT : 0);
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, acc, internal, null, superInternal, null);
        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, superInternal, "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(2, 1);
        ctor.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static ClassNode readClassNode(byte[] bytes) {
        ClassNode cn = new ClassNode();
        new ClassReader(bytes).accept(cn, 0);
        return cn;
    }

    private static byte[] writeClassNode(ClassNode cn, int flags) {
        ClassWriter cw = new ClassWriter(flags);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static void writeJar(Path path, Map<String, byte[]> entries) throws Exception {
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(path))) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey()));
                zos.write(e.getValue());
                zos.closeEntry();
            }
        }
    }
}
