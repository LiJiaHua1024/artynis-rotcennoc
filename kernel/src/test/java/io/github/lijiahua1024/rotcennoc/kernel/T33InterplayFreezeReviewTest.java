package io.github.lijiahua1024.rotcennoc.kernel;

import io.github.lijiahua1024.rotcennoc.kernel.adapt.AdaptModels;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.MixinAutoAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.VanillaFallbackManager;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatClassTransformer;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatContext;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatModView;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatTransformContext;
import io.github.lijiahua1024.rotcennoc.kernel.compat.CompatManager;
import io.github.lijiahua1024.rotcennoc.kernel.compat.CompatPackLoader;
import io.github.lijiahua1024.rotcennoc.kernel.mod.ForgeModDiscoverer;
import io.github.lijiahua1024.rotcennoc.kernel.patch.FmlBytecodeTransforms;
import io.github.lijiahua1024.rotcennoc.kernel.patch.ForgePackageCollisionMerger;
import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchManifest;
import io.github.lijiahua1024.rotcennoc.kernel.patch.SafeClassWriter;
import io.github.lijiahua1024.rotcennoc.kernel.remap.ForgeModRemapper;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.metadata.ModMetadata;
import net.fabricmc.loader.impl.FabricLoaderImpl;
import net.fabricmc.loader.impl.launch.FabricLauncher;
import net.fabricmc.loader.impl.launch.FabricLauncherBase;
import net.minecraftforge.api.distmarker.Dist;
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
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.launch.GlobalProperties;
import org.spongepowered.asm.launch.MixinBootstrap;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.connect.IMixinConnector;
import org.spongepowered.asm.mixin.extensibility.IMixinConfig;
import org.spongepowered.asm.mixin.transformer.Config;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;

import java.io.InputStream;
import java.lang.reflect.Constructor;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Task 33 round-2 freeze review reproducer and clean-path dynamic verification suite (direction: interplay).
 */
public final class T33InterplayFreezeReviewTest {

    @BeforeAll
    static void ensureFabricGlobalProperties() throws Exception {
        Field propsField = FabricLauncherBase.class.getDeclaredField("properties");
        propsField.setAccessible(true);
        if (propsField.get(null) == null) {
            propsField.set(null, new HashMap<String, Object>());
        }
        if (GlobalProperties.get(GlobalProperties.Keys.INIT) == null) {
            GlobalProperties.put(GlobalProperties.Keys.INIT, MixinBootstrap.VERSION);
        }
    }

    @AfterEach
    void cleanupProperties() {
        System.clearProperty("artynis.remapped.dir");
        System.clearProperty("artynis.adapt.enabled");
        System.clearProperty("artynis.adapt.fallback.enabled");
        VanillaFallbackManager.clearActiveForTest();
        ArtynisMixinErrorHandler.clearRecorded();
    }

    @Test
    @SuppressWarnings("unchecked")
    void t33InterplayD1MixinConnectorFlatClasspathCollision(@TempDir Path tmp) throws Exception {
        Path remappedDir = tmp.resolve("remapped");
        System.setProperty("artynis.remapped.dir", remappedDir.toString());

        Path fabShadowJar = tmp.resolve("t33-interplay-fab-shadow.jar");
        writeJar(fabShadowJar, Map.of(
                "t33_d1_shared.mixins.json",
                "{\"required\":true,\"minVersion\":\"0.8\",\"package\":\"t33.interplay.fabshadow.mixin\",\"mixins\":[]}".getBytes(StandardCharsets.UTF_8),
                "t33_d1_batch.mixins.json",
                "{\"required\":true,\"minVersion\":\"0.8\",\"package\":\"t33.interplay.fabshadow.batch\",\"mixins\":[]}".getBytes(StandardCharsets.UTF_8)
        ));

        Path forgeConnJar = tmp.resolve("t33-interplay-forge-conn.jar");
        writeJar(forgeConnJar, Map.of(
                "t33_d1_shared.mixins.json",
                "{\"required\":true,\"minVersion\":\"0.8\",\"package\":\"t33.interplay.d1conn.mixin\",\"refmap\":\"refmap.json\",\"mixins\":[\"ConnMixinA\"]}".getBytes(StandardCharsets.UTF_8),
                "t33_d1_batch.mixins.json",
                "{\"required\":true,\"minVersion\":\"0.8\",\"package\":\"t33.interplay.d1conn.batch\",\"refmap\":\"refmap.json\",\"mixins\":[\"ConnMixinB\"]}".getBytes(StandardCharsets.UTF_8),
                "refmap.json",
                "{\"mappings\":{\"t33/interplay/d1conn/mixin/ConnMixinA\":{\"run\":\"Lnet/minecraft/server/MinecraftServer;m_130011_()V\"}}}".getBytes(StandardCharsets.UTF_8),
                "t33/interplay/d1conn/mixin/ConnMixinA.class",
                buildSimpleMixinClass("t33/interplay/d1conn/mixin/ConnMixinA", "net/minecraft/server/MinecraftServer"),
                "t33/interplay/d1conn/mixin/ConnMixinB.class",
                buildSimpleMixinClass("t33/interplay/d1conn/mixin/ConnMixinB", "net/minecraft/server/MinecraftServer"),
                "t33/interplay/d1conn/D1Connector.class",
                buildConnectorCallingAddConfigurations("t33/interplay/d1conn/D1Connector", "t33_d1_shared.mixins.json", "t33_d1_batch.mixins.json")
        ));

        SrgToIntermediaryMapper mapper = new SrgToIntermediaryMapper();
        Remapper remapper = mapper.createRemapper();
        FmlBytecodeTransforms fml = new FmlBytecodeTransforms();
        String jarSha = ForgeModDiscoverer.sha256File(forgeConnJar);

        ForgeModRemapper.RemapSummary sum = ForgeModRemapper.remapJar(
                forgeConnJar, jarSha, List.of(), "t33_interplay_d1_ctx",
                mapper, remapper, fml, new HashMap<>(), new HashMap<>(), Map.of(),
                getClass().getClassLoader(), null, Dist.DEDICATED_SERVER
        );

        Field launcherField = FabricLauncherBase.class.getDeclaredField("launcher");
        launcherField.setAccessible(true);
        Object prevLauncher = launcherField.get(null);

        try (URLClassLoader flatCl = new URLClassLoader(
                new URL[]{fabShadowJar.toUri().toURL(), sum.remappedJarPath().toUri().toURL()},
                getClass().getClassLoader())) {
            FabricLauncher testLauncher = (FabricLauncher) Proxy.newProxyInstance(
                    FabricLauncher.class.getClassLoader(),
                    new Class<?>[]{FabricLauncher.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "getEnvironmentType" -> EnvType.SERVER;
                        case "getTargetClassLoader" -> flatCl;
                        case "getResourceAsStream" -> flatCl.getResourceAsStream((String) args[0]);
                        case "getClassByteArray" -> {
                            String res = ((String) args[0]).replace('.', '/') + ".class";
                            try (InputStream is = flatCl.getResourceAsStream(res)) {
                                yield is != null ? is.readAllBytes() : null;
                            }
                        }
                        case "isDevelopment" -> Boolean.FALSE;
                        case "getClassPath" -> List.of();
                        default -> method.getReturnType() == boolean.class ? Boolean.FALSE
                                : (method.getReturnType() == int.class ? 0 : null);
                    }
            );
            launcherField.set(null, testLauncher);
            MixinBootstrap.init();

            Mixins.addConfiguration("t33_d1_shared.mixins.json");

            Class<?> connCls = Class.forName("t33.interplay.d1conn.D1Connector", true, flatCl);
            IMixinConnector connector = (IMixinConnector) connCls.getDeclaredConstructor().newInstance();
            connector.connect();

            Set<String> packages = new HashSet<>();
            for (Config cfg : Mixins.getConfigs()) {
                if (cfg != null && cfg.getConfig() != null && cfg.getConfig().getMixinPackage() != null) {
                    String pkg = cfg.getConfig().getMixinPackage();
                    if (pkg.endsWith(".")) pkg = pkg.substring(0, pkg.length() - 1);
                    packages.add(pkg);
                }
            }
            assertTrue(packages.contains("t33.interplay.d1conn.mixin"),
                    "Connector addConfiguration('t33_d1_shared.mixins.json') was swallowed by colliding Fabric config; registered=" + packages);
            assertTrue(packages.contains("t33.interplay.d1conn.batch"),
                    "Connector addConfigurations(['t33_d1_batch.mixins.json']) loaded shadowed Fabric config instead of Forge jar config; registered=" + packages);
        } finally {
            cleanupTestSpongeConfigs("t33_d1_");
            launcherField.set(null, prevLauncher);
        }
    }

    @Test
    void t33InterplayD2AdditiveAndMultiVariantPrivateStaticBridgeMerge(@TempDir Path tmp) throws Exception {
        String apiInternal = "net/minecraftforge/t33interplay/D28SharedApi";
        String apiDot = apiInternal.replace('/', '.');

        byte[] forgeBytes = buildD28ForgeApiClass(apiInternal);
        byte[] fabVar1 = buildD28FabricVariant1WithPrivateStaticAndBridge(apiInternal);
        byte[] fabVar2 = buildD28FabricVariant2WithCollidingPrivateStaticField(apiInternal);

        Path forgeJar = tmp.resolve("forge-d28.jar");
        writeJar(forgeJar, Map.of(apiInternal + ".class", forgeBytes));

        Map<String, byte[]> merged = ForgePackageCollisionMerger.mergeMulti(
                Map.of(apiInternal, List.of(fabVar1, fabVar2)),
                List.of(forgeJar),
                getClass().getClassLoader()
        );
        assertTrue(merged.containsKey(apiDot));

        ClassLoader memCl = new ClassLoader(getClass().getClassLoader()) {
            @Override
            protected Class<?> findClass(String name) throws ClassNotFoundException {
                byte[] b = merged.get(name);
                if (b != null) return defineClass(name, b, 0, b.length);
                return super.findClass(name);
            }
        };

        Class<?> cls = memCl.loadClass(apiDot);
        assertEquals("forge_clinit_ok", cls.getMethod("forgeOnly").invoke(null),
                "Forge static initializer and method must remain intact");
        assertEquals("v1_clinit:v1_priv", cls.getMethod("t33Fab1Read").invoke(null),
                "Fabric variant 1 private static fields and <clinit> must survive mergeAdditive");
        assertEquals("v2:77", cls.getMethod("t33Fab2Read").invoke(null),
                "Fabric variant 2 colliding private static field and <clinit> must survive combineFabricVariants + mergeAdditive");

        Object inst = cls.getConstructor().newInstance();
        assertInstanceOf(Supplier.class, inst);
        assertEquals("v1_clinit:bridge", ((Supplier<?>) inst).get(),
                "Synthetic generic bridge method Object get() must be preserved across combineFabricVariants + mergeAdditive");
    }

    @Test
    void t33InterplayD3FallbackReconcilePreservesCommittedCompatEdits(@TempDir Path tmp) throws Exception {
        String targetInter = "net/minecraft/class_1309";
        String targetDot = targetInter.replace('/', '.');
        String healSig = "method_6025(F)V";
        String shearsSig = "method_5992(Lnet/minecraft/class_1799;)Z";

        byte[] vanillaTarget = buildTwoMethodTargetClass(targetInter, false);
        byte[] forgeTarget = buildTwoMethodTargetClass(targetInter, true);

        String mixinInternal = "t33/interplay/d3/SharedCompatAndAdaptMixin";
        String mixinDot = mixinInternal.replace('/', '.');
        byte[] mixinBytes = buildCompatPlusAdaptMixin(mixinInternal, targetInter, healSig, shearsSig);
        String cfgName = "t33_interplay_d3.mixins.json";
        String cfgJson = "{\"package\":\"t33.interplay.d3\",\"mixins\":[\"SharedCompatAndAdaptMixin\"]}";

        Path modJar = tmp.resolve("t33-interplay-d3-mod.jar");
        writeJar(modJar, Map.of(
                cfgName, cfgJson.getBytes(StandardCharsets.UTF_8),
                mixinInternal + ".class", mixinBytes
        ));

        Path packDir = tmp.resolve("compat/t33_interplay_d3_pack");
        Files.createDirectories(packDir.resolve("META-INF"));
        Files.writeString(packDir.resolve(CompatPackLoader.DESCRIPTOR_PATH), """
                {
                  "schema_version": 1,
                  "id": "t33_interplay_d3_pack",
                  "version": "1.0.0",
                  "targets": [
                    { "mod_id": "t33_interplay_faba", "loader": "fabric", "version_range": "*" }
                  ],
                  "rules": [
                    {
                      "type": "retarget_injection",
                      "mixin": "t33/interplay/d3/SharedCompatAndAdaptMixin",
                      "handler": "compatHealHook",
                      "annotation": "@Inject",
                      "at": [
                        { "value": "INVOKE", "target": "Lnet/minecraftforge/event/ForgeEventFactory;onLivingHeal(Lnet/minecraft/class_1309;F)F", "ordinal": 0 }
                      ]
                    }
                  ],
                  "entrypoints": [
                    "io.github.lijiahua1024.rotcennoc.kernel.T33InterplayFreezeReviewTest$D3MixinMarkerAdapter"
                  ]
                }
                """, StandardCharsets.UTF_8);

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

        IMixinConfig mockCfg = simpleMockMixinConfig(cfgName, "t33_interplay_faba");
        MixinEnvironment env = MixinEnvironment.getCurrentEnvironment();
        Object prevTransformer = env.getActiveTransformer();
        try (URLClassLoader cl = new URLClassLoader(new URL[]{modJar.toUri().toURL()}, getClass().getClassLoader())) {
            env.setActiveTransformer(buildMockTransformerWithPendingConfigs(List.of(mockCfg)));
            SafeClassWriter.ClassByteSource byteSource = SafeClassWriter.fromMapAndClassLoader(fMap, cl);

            MixinAutoAdapter adapter = new MixinAutoAdapter(vMap, fMap, Map.of(), manifest, null, byteSource, true);
            CompatPackLoader.DiscoveredPack pack = CompatPackLoader.loadFromPath(packDir, true).orElseThrow();
            CompatManager compat = CompatManager.createForTest(
                    "server",
                    new CompatManager.SimpleModView(Map.of("t33_interplay_faba", "1.0.0"), Map.of()),
                    vMap, fMap, byteSource, adapter.fallbackManager(), null, true
            );
            Set<String> modified = new HashSet<>();

            compat.activateAndRunPhase1(List.of(pack), p -> {}, cl, modified);
            adapter.adaptRegisteredConfigs(cl, EnvType.SERVER);
            compat.applyPostAutoAdapt(modified);

            assertEquals(1, adapter.report().adapted().size(), "shears handler must auto-adapt initially");

            RuntimeException mixErr = new RuntimeException(
                    "Critical injection failure: Callback method otherHook in t33_interplay_fabb.mixins.json:OtherMixin "
                            + "from mod t33_interplay_fabb failed injection check in net/minecraft/class_1309::method_5992(Lnet/minecraft/class_1799;)Z"
            );
            assertNotNull(adapter.fallbackManager().tryReactiveFallback(targetDot, mixErr, cl));

            byte[] postFallbackMixin = fMap.get(mixinDot);
            assertNotNull(postFallbackMixin, "Fallback reconciliation must not drop Mixin carrying committed D30 compat edits");
            ClassNode postCn = readClassNode(postFallbackMixin);

            MethodNode compatMn = AdaptModels.findMethod(postCn, "compatHealHook", "(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V");
            assertNotNull(compatMn);
            AnnotationNode inj = AdaptModels.findAnnotation(compatMn.visibleAnnotations, compatMn.invisibleAnnotations, AdaptModels.INJECT_DESC);
            assertNotNull(inj, "Fallback reconciliation overwrote Mixin with Phase-1 detached bytes, erasing committed D30 retarget_injection");
            List<AdaptModels.AtSpec> ats = AdaptModels.parseAts(inj, AdaptModels.Refmap.empty(), postCn.name, false);
            assertEquals(1, ats.size());
            assertEquals("Lnet/minecraftforge/event/ForgeEventFactory;onLivingHeal(Lnet/minecraft/class_1309;F)F", ats.get(0).target);

            boolean hasMarkerField = false;
            for (FieldNode fn : postCn.fields) {
                if ("T33_COMPAT_TRANSFORMED".equals(fn.name)) {
                    hasMarkerField = true;
                    break;
                }
            }
            assertTrue(hasMarkerField, "Fallback reconciliation wiped CompatClassTransformer edits applied in Phase 2");
        } finally {
            if (prevTransformer instanceof IMixinTransformer imt) {
                env.setActiveTransformer(imt);
            }
        }
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void t33InterplayD4CompatLoaderSpecificVersionAndFabricProvides(@TempDir Path tmp) throws Exception {
        CompatModView sharedView = new CompatManager.SimpleModView(
                Map.of("t33_interplay_shared_id", "1.0.0"),
                Map.of("t33_interplay_shared_id", "2.4.0")
        );

        Path forgePackDir = tmp.resolve("compat/t33_forge_pack");
        Files.createDirectories(forgePackDir.resolve("META-INF"));
        Files.writeString(forgePackDir.resolve(CompatPackLoader.DESCRIPTOR_PATH), """
                {
                  "schema_version": 1,
                  "id": "t33_interplay_forge_pack",
                  "version": "1.0.0",
                  "targets": [
                    { "mod_id": "t33_interplay_shared_id", "loader": "forge", "version_range": ">=2.0.0" }
                  ]
                }
                """, StandardCharsets.UTF_8);

        Path fabricPackDir = tmp.resolve("compat/t33_fabric_pack");
        Files.createDirectories(fabricPackDir.resolve("META-INF"));
        Files.writeString(fabricPackDir.resolve(CompatPackLoader.DESCRIPTOR_PATH), """
                {
                  "schema_version": 1,
                  "id": "t33_interplay_fabric_pack",
                  "version": "1.0.0",
                  "targets": [
                    { "mod_id": "t33_interplay_shared_id", "loader": "fabric", "version_range": ">=2.0.0" }
                  ]
                }
                """, StandardCharsets.UTF_8);

        CompatPackLoader.DiscoveredPack forgePack = CompatPackLoader.loadFromPath(forgePackDir, true).orElseThrow();
        CompatPackLoader.DiscoveredPack fabricPack = CompatPackLoader.loadFromPath(fabricPackDir, true).orElseThrow();

        CompatManager mgrA = CompatManager.createForTest(
                "server", sharedView, Map.of(), new HashMap<>(), name -> null, null, null, true
        );
        mgrA.activateAndRunPhase1(List.of(forgePack, fabricPack), p -> {}, getClass().getClassLoader(), new HashSet<>());
        assertEquals(2, mgrA.decisions().size());
        assertEquals(CompatManager.PackStatus.ACTIVE, mgrA.decisions().get(0).status(),
                "Forge-targeted compat pack evaluated against colliding Fabric mod version instead of Forge mod version");
        assertEquals(CompatManager.PackStatus.SKIPPED_VERSION_MISMATCH, mgrA.decisions().get(1).status(),
                "Fabric-targeted compat pack must evaluate against Fabric mod version 1.0.0");

        Field modsField = FabricLoaderImpl.class.getDeclaredField("mods");
        modsField.setAccessible(true);
        List rawMods = (List) modsField.get(FabricLoaderImpl.INSTANCE);
        ModContainer mockProvidedContainer = buildMockFabricContainer(
                "t33_interplay_provider_host", "3.2.0", List.of("t33_interplay_provided_api")
        );
        rawMods.add(mockProvidedContainer);
        try {
            Method buildView = CompatManager.class.getDeclaredMethod("buildRuntimeModView", ForgeModDiscoverer.DiscoveryResult.class);
            buildView.setAccessible(true);
            CompatModView runtimeView = (CompatModView) buildView.invoke(null, new Object[]{null});

            Path aliasPackDir = tmp.resolve("compat/t33_alias_pack");
            Files.createDirectories(aliasPackDir.resolve("META-INF"));
            Files.writeString(aliasPackDir.resolve(CompatPackLoader.DESCRIPTOR_PATH), """
                    {
                      "schema_version": 1,
                      "id": "t33_interplay_alias_pack",
                      "version": "1.0.0",
                      "targets": [
                        { "mod_id": "t33_interplay_provided_api", "loader": "fabric", "version_range": ">=3.0.0" }
                      ]
                    }
                    """, StandardCharsets.UTF_8);
            CompatPackLoader.DiscoveredPack aliasPack = CompatPackLoader.loadFromPath(aliasPackDir, true).orElseThrow();
            CompatManager mgrB = CompatManager.createForTest(
                    "server", runtimeView, Map.of(), new HashMap<>(), name -> null, null, null, true
            );
            mgrB.activateAndRunPhase1(List.of(aliasPack), p -> {}, getClass().getClassLoader(), new HashSet<>());
            assertEquals(CompatManager.PackStatus.ACTIVE, mgrB.decisions().get(0).status(),
                    "buildRuntimeModView must index Fabric ModMetadata.getProvides() aliases");
        } finally {
            rawMods.remove(mockProvidedContainer);
        }
    }

    @Test
    void t33InterplayCleanIntraBatchLayerAFallbackReconcilesEarlierMixin(@TempDir Path tmp) throws Exception {
        String targetInter = "net/minecraft/class_1309";
        String targetDot = targetInter.replace('/', '.');
        String shearsSig = "method_5992(Lnet/minecraft/class_1799;)Z";
        byte[] vanillaTarget = buildTwoMethodTargetClass(targetInter, false);
        byte[] forgeTarget = buildTwoMethodTargetClass(targetInter, true);

        String mixinAInternal = "t33/interplay/cleana/EarlyAdaptedMixin";
        String mixinBInternal = "t33/interplay/cleanb/LateBrokenMixin";
        byte[] mixinABytes = buildSingleRule1ShearsMixin(mixinAInternal, targetInter, shearsSig);
        byte[] mixinBBytes = buildBrokenInvokeMixin(mixinBInternal, targetInter, shearsSig);

        Path jar = tmp.resolve("t33-clean-batch.jar");
        writeJar(jar, Map.of(
                "t33_clean_a.mixins.json", "{\"package\":\"t33.interplay.cleana\",\"mixins\":[\"EarlyAdaptedMixin\"]}".getBytes(StandardCharsets.UTF_8),
                "t33_clean_b.mixins.json", "{\"package\":\"t33.interplay.cleanb\",\"mixins\":[\"LateBrokenMixin\"]}".getBytes(StandardCharsets.UTF_8),
                mixinAInternal + ".class", mixinABytes,
                mixinBInternal + ".class", mixinBBytes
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

        MixinEnvironment env = MixinEnvironment.getCurrentEnvironment();
        Object prevTransformer = env.getActiveTransformer();
        try (URLClassLoader cl = new URLClassLoader(new URL[]{jar.toUri().toURL()}, getClass().getClassLoader())) {
            env.setActiveTransformer(buildMockTransformerWithPendingConfigs(List.of(
                    simpleMockMixinConfig("t33_clean_a.mixins.json", "t33_clean_a"),
                    simpleMockMixinConfig("t33_clean_b.mixins.json", "t33_clean_b")
            )));
            MixinAutoAdapter adapter = new MixinAutoAdapter(vMap, fMap, Map.of(), manifest, null, null, true);
            adapter.adaptRegisteredConfigs(cl, EnvType.SERVER);

            assertTrue(adapter.fallbackManager().isMethodReverted(targetInter + "#" + shearsSig));
            assertFalse(fMap.containsKey(mixinAInternal.replace('/', '.')),
                    "Intra-batch Layer A fallback must cleanly revert earlier Mixin's stale adaptation on reverted method");
        } finally {
            if (prevTransformer instanceof IMixinTransformer imt) {
                env.setActiveTransformer(imt);
            }
        }
    }

    @Test
    void t33InterplayCleanForgeMixinFailureNeverTriggersVanillaFallback(@TempDir Path tmp) throws Exception {
        String targetInter = "net/minecraft/class_1309";
        String targetDot = targetInter.replace('/', '.');
        byte[] vanillaTarget = buildTwoMethodTargetClass(targetInter, false);
        byte[] forgeTarget = buildTwoMethodTargetClass(targetInter, true);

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
                        {"srg":"m_5634_","inter":"method_6025","desc_moj":"(F)V","desc_inter":"(F)V","kind":"modified","action":"replace"}
                      ]
                    }
                  ],
                  "access_transformers": []
                }
                """, StandardCharsets.UTF_8);
        Files.writeString(conflictsFile, "{\"conflicts\":[]}", StandardCharsets.UTF_8);
        PatchManifest manifest = PatchManifest.load(manifestFile.toString(), conflictsFile.toString());

        ArtynisMixinErrorHandler.registerForgeModId("t33_interplay_forgemod");
        ArtynisMixinErrorHandler.registerForgeMixinConfig("t33_forge.mixins.json", "t33_interplay_forgemod");

        MixinAutoAdapter adapter = new MixinAutoAdapter(
                new HashMap<>(Map.of(targetInter, vanillaTarget)),
                new HashMap<>(Map.of(targetDot, forgeTarget)),
                Map.of(), manifest, null, null, true
        );
        RuntimeException forgeErr = new RuntimeException(
                "Critical injection failure: Callback method badHook in t33_forge.mixins.json:BadForgeMixin "
                        + "from mod t33_interplay_forgemod failed injection check in net/minecraft/class_1309::method_6025(F)V"
        );
        assertNull(adapter.fallbackManager().tryReactiveFallback(targetDot, forgeErr, getClass().getClassLoader()),
                "Forge mod Mixin failure must never trigger D31 Fabric-only vanilla fallback");
        assertFalse(adapter.fallbackManager().isMethodReverted(targetInter + "#method_6025(F)V"));
    }

    @Test
    void t33InterplayCleanD28DualFacetInstanceIsolation(@TempDir Path tmp) throws Exception {
        String entityInternal = "net/minecraftforge/t33interplay/DualEntity";
        String entityDot = entityInternal.replace('/', '.');
        byte[] forgeCls = buildDualFacetTestEntity(entityInternal, true);
        byte[] fabricCls = buildDualFacetTestEntity(entityInternal, false);

        Path forgeJar = tmp.resolve("forge-dual.jar");
        writeJar(forgeJar, Map.of(entityInternal + ".class", forgeCls));

        Map<String, byte[]> merged = ForgePackageCollisionMerger.merge(
                Map.of(entityInternal, fabricCls), List.of(forgeJar), getClass().getClassLoader()
        );
        ClassLoader memCl = new ClassLoader(getClass().getClassLoader()) {
            @Override
            protected Class<?> findClass(String name) throws ClassNotFoundException {
                byte[] b = merged.get(name);
                if (b != null) return defineClass(name, b, 0, b.length);
                return super.findClass(name);
            }
        };
        Class<?> cls = memCl.loadClass(entityDot);
        Constructor<?> forgeCtor = cls.getConstructor(Integer.class);
        Constructor<?> fabCtor = cls.getConstructor(String.class);
        assertEquals("forge:9", cls.getMethod("describe").invoke(forgeCtor.newInstance(9)));
        assertEquals("fabric:hi", cls.getMethod("describe").invoke(fabCtor.newInstance("hi")));
    }

    public static final class D3MixinMarkerAdapter implements CompatAdapter {
        @Override
        public void register(CompatContext context) {
            context.registerClassTransformer(
                    Set.of("t33/interplay/d3/SharedCompatAndAdaptMixin"),
                    new CompatClassTransformer() {
                        @Override
                        public boolean transform(String internalName, ClassNode classNode, CompatTransformContext ctx) {
                            for (FieldNode fn : classNode.fields) {
                                if ("T33_COMPAT_TRANSFORMED".equals(fn.name)) return false;
                            }
                            classNode.fields.add(new FieldNode(
                                    Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                                    "T33_COMPAT_TRANSFORMED", "I", null, 1
                            ));
                            return true;
                        }
                    }
            );
        }
    }

    @SuppressWarnings("unchecked")
    private static void cleanupTestSpongeConfigs(String substring) {
        try {
            Set<Config> configs = Mixins.getConfigs();
            if (configs != null) {
                Iterator<Config> it = configs.iterator();
                while (it.hasNext()) {
                    Config c = it.next();
                    if (c != null && c.getName() != null && c.getName().contains(substring)) {
                        it.remove();
                    }
                }
            }
            Field allField = Config.class.getDeclaredField("allConfigs");
            allField.setAccessible(true);
            Map<String, Config> allMap = (Map<String, Config>) allField.get(null);
            if (allMap != null) {
                allMap.keySet().removeIf(k -> k != null && k.contains(substring));
            }
        } catch (Exception ignored) {
        }
    }

    private static ModContainer buildMockFabricContainer(String id, String verStr, List<String> provides) {
        Version ver = (Version) Proxy.newProxyInstance(
                Version.class.getClassLoader(),
                new Class<?>[]{Version.class},
                (p, m, a) -> "getFriendlyString".equals(m.getName()) || "toString".equals(m.getName()) ? verStr : 0
        );
        ModMetadata meta = (ModMetadata) Proxy.newProxyInstance(
                ModMetadata.class.getClassLoader(),
                new Class<?>[]{ModMetadata.class},
                (p, m, a) -> switch (m.getName()) {
                    case "getId" -> id;
                    case "getVersion" -> ver;
                    case "getProvides" -> provides;
                    default -> null;
                }
        );
        return (ModContainer) Proxy.newProxyInstance(
                ModContainer.class.getClassLoader(),
                new Class<?>[]{ModContainer.class},
                (p, m, a) -> switch (m.getName()) {
                    case "getMetadata" -> meta;
                    case "equals" -> p == a[0];
                    case "hashCode" -> System.identityHashCode(p);
                    default -> null;
                }
        );
    }

    private static byte[] buildConnectorCallingAddConfigurations(String internal, String singleCfg, String batchCfg) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, "java/lang/Object",
                new String[]{"org/spongepowered/asm/mixin/connect/IMixinConnector"});
        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(1, 1);
        ctor.visitEnd();

        MethodVisitor conn = cw.visitMethod(Opcodes.ACC_PUBLIC, "connect", "()V", null, null);
        conn.visitCode();
        conn.visitLdcInsn(singleCfg);
        conn.visitMethodInsn(Opcodes.INVOKESTATIC, "org/spongepowered/asm/mixin/Mixins",
                "addConfiguration", "(Ljava/lang/String;)V", false);
        conn.visitInsn(Opcodes.ICONST_1);
        conn.visitTypeInsn(Opcodes.ANEWARRAY, "java/lang/String");
        conn.visitInsn(Opcodes.DUP);
        conn.visitInsn(Opcodes.ICONST_0);
        conn.visitLdcInsn(batchCfg);
        conn.visitInsn(Opcodes.AASTORE);
        conn.visitMethodInsn(Opcodes.INVOKESTATIC, "org/spongepowered/asm/mixin/Mixins",
                "addConfigurations", "([Ljava/lang/String;)V", false);
        conn.visitInsn(Opcodes.RETURN);
        conn.visitMaxs(4, 1);
        conn.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildSimpleMixinClass(String internal, String targetInternal) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, "java/lang/Object", null);
        AnnotationVisitor av = cw.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);
        AnnotationVisitor arr = av.visitArray("value");
        arr.visit(null, Type.getObjectType(targetInternal));
        arr.visitEnd();
        av.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildD28ForgeApiClass(String internal) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, "java/lang/Object", null);
        cw.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL, "FORGE_TAG", "Ljava/lang/String;", null, null).visitEnd();

        MethodVisitor clinit = cw.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
        clinit.visitCode();
        clinit.visitLdcInsn("forge_clinit_ok");
        clinit.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/String", "valueOf", "(Ljava/lang/Object;)Ljava/lang/String;", false);
        clinit.visitFieldInsn(Opcodes.PUTSTATIC, internal, "FORGE_TAG", "Ljava/lang/String;");
        clinit.visitInsn(Opcodes.RETURN);
        clinit.visitMaxs(0, 0);
        clinit.visitEnd();

        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();

        MethodVisitor m = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "forgeOnly", "()Ljava/lang/String;", null, null);
        m.visitCode();
        m.visitFieldInsn(Opcodes.GETSTATIC, internal, "FORGE_TAG", "Ljava/lang/String;");
        m.visitInsn(Opcodes.ARETURN);
        m.visitMaxs(0, 0);
        m.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildD28FabricVariant1WithPrivateStaticAndBridge(String internal) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, "Ljava/lang/Object;Ljava/util/function/Supplier<Ljava/lang/String;>;",
                "java/lang/Object", new String[]{"java/util/function/Supplier"});
        cw.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL, "PRIVATE_V1", "Ljava/lang/String;", null, null).visitEnd();
        cw.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "sharedPriv", "Ljava/lang/String;", null, null).visitEnd();

        MethodVisitor clinit = cw.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
        clinit.visitCode();
        clinit.visitLdcInsn("v1_clinit");
        clinit.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/String", "valueOf", "(Ljava/lang/Object;)Ljava/lang/String;", false);
        clinit.visitFieldInsn(Opcodes.PUTSTATIC, internal, "PRIVATE_V1", "Ljava/lang/String;");
        clinit.visitLdcInsn("v1_priv");
        clinit.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/String", "valueOf", "(Ljava/lang/Object;)Ljava/lang/String;", false);
        clinit.visitFieldInsn(Opcodes.PUTSTATIC, internal, "sharedPriv", "Ljava/lang/String;");
        clinit.visitInsn(Opcodes.RETURN);
        clinit.visitMaxs(0, 0);
        clinit.visitEnd();

        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();

        MethodVisitor read = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "t33Fab1Read", "()Ljava/lang/String;", null, null);
        read.visitCode();
        read.visitFieldInsn(Opcodes.GETSTATIC, internal, "PRIVATE_V1", "Ljava/lang/String;");
        read.visitLdcInsn(":");
        read.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "concat", "(Ljava/lang/String;)Ljava/lang/String;", false);
        read.visitFieldInsn(Opcodes.GETSTATIC, internal, "sharedPriv", "Ljava/lang/String;");
        read.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "concat", "(Ljava/lang/String;)Ljava/lang/String;", false);
        read.visitInsn(Opcodes.ARETURN);
        read.visitMaxs(0, 0);
        read.visitEnd();

        MethodVisitor getStr = cw.visitMethod(Opcodes.ACC_PUBLIC, "get", "()Ljava/lang/String;", null, null);
        getStr.visitCode();
        getStr.visitFieldInsn(Opcodes.GETSTATIC, internal, "PRIVATE_V1", "Ljava/lang/String;");
        getStr.visitLdcInsn(":bridge");
        getStr.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "concat", "(Ljava/lang/String;)Ljava/lang/String;", false);
        getStr.visitInsn(Opcodes.ARETURN);
        getStr.visitMaxs(0, 0);
        getStr.visitEnd();

        MethodVisitor bridge = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_BRIDGE | Opcodes.ACC_SYNTHETIC, "get", "()Ljava/lang/Object;", null, null);
        bridge.visitCode();
        bridge.visitVarInsn(Opcodes.ALOAD, 0);
        bridge.visitMethodInsn(Opcodes.INVOKEVIRTUAL, internal, "get", "()Ljava/lang/String;", false);
        bridge.visitInsn(Opcodes.ARETURN);
        bridge.visitMaxs(0, 0);
        bridge.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildD28FabricVariant2WithCollidingPrivateStaticField(String internal) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, "java/lang/Object", null);
        cw.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "sharedPriv", "I", null, null).visitEnd();

        MethodVisitor clinit = cw.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
        clinit.visitCode();
        clinit.visitIntInsn(Opcodes.BIPUSH, 77);
        clinit.visitFieldInsn(Opcodes.PUTSTATIC, internal, "sharedPriv", "I");
        clinit.visitInsn(Opcodes.RETURN);
        clinit.visitMaxs(0, 0);
        clinit.visitEnd();

        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();

        MethodVisitor privFmt = cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "fmt", "(I)Ljava/lang/String;", null, null);
        privFmt.visitCode();
        privFmt.visitLdcInsn("v2:");
        privFmt.visitVarInsn(Opcodes.ILOAD, 0);
        privFmt.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/String", "valueOf", "(I)Ljava/lang/String;", false);
        privFmt.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "concat", "(Ljava/lang/String;)Ljava/lang/String;", false);
        privFmt.visitInsn(Opcodes.ARETURN);
        privFmt.visitMaxs(0, 0);
        privFmt.visitEnd();

        MethodVisitor read = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "t33Fab2Read", "()Ljava/lang/String;", null, null);
        read.visitCode();
        read.visitFieldInsn(Opcodes.GETSTATIC, internal, "sharedPriv", "I");
        read.visitMethodInsn(Opcodes.INVOKESTATIC, internal, "fmt", "(I)Ljava/lang/String;", false);
        read.visitInsn(Opcodes.ARETURN);
        read.visitMaxs(0, 0);
        read.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildDualFacetTestEntity(String internal, boolean isForge) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, "java/lang/Object", null);
        if (isForge) {
            cw.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL, "v", "Ljava/lang/Integer;", null, null).visitEnd();
            MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(Ljava/lang/Integer;)V", null, null);
            ctor.visitCode();
            ctor.visitVarInsn(Opcodes.ALOAD, 0);
            ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
            ctor.visitVarInsn(Opcodes.ALOAD, 0);
            ctor.visitVarInsn(Opcodes.ALOAD, 1);
            ctor.visitFieldInsn(Opcodes.PUTFIELD, internal, "v", "Ljava/lang/Integer;");
            ctor.visitInsn(Opcodes.RETURN);
            ctor.visitMaxs(0, 0);
            ctor.visitEnd();

            MethodVisitor d = cw.visitMethod(Opcodes.ACC_PUBLIC, "describe", "()Ljava/lang/String;", null, null);
            d.visitCode();
            d.visitLdcInsn("forge:");
            d.visitVarInsn(Opcodes.ALOAD, 0);
            d.visitFieldInsn(Opcodes.GETFIELD, internal, "v", "Ljava/lang/Integer;");
            d.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/String", "valueOf", "(Ljava/lang/Object;)Ljava/lang/String;", false);
            d.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "concat", "(Ljava/lang/String;)Ljava/lang/String;", false);
            d.visitInsn(Opcodes.ARETURN);
            d.visitMaxs(0, 0);
            d.visitEnd();
        } else {
            cw.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL, "s", "Ljava/lang/String;", null, null).visitEnd();
            MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(Ljava/lang/String;)V", null, null);
            ctor.visitCode();
            ctor.visitVarInsn(Opcodes.ALOAD, 0);
            ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
            ctor.visitVarInsn(Opcodes.ALOAD, 0);
            ctor.visitVarInsn(Opcodes.ALOAD, 1);
            ctor.visitFieldInsn(Opcodes.PUTFIELD, internal, "s", "Ljava/lang/String;");
            ctor.visitInsn(Opcodes.RETURN);
            ctor.visitMaxs(0, 0);
            ctor.visitEnd();

            MethodVisitor d = cw.visitMethod(Opcodes.ACC_PUBLIC, "describe", "()Ljava/lang/String;", null, null);
            d.visitCode();
            d.visitLdcInsn("fabric:");
            d.visitVarInsn(Opcodes.ALOAD, 0);
            d.visitFieldInsn(Opcodes.GETFIELD, internal, "s", "Ljava/lang/String;");
            d.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "concat", "(Ljava/lang/String;)Ljava/lang/String;", false);
            d.visitInsn(Opcodes.ARETURN);
            d.visitMaxs(0, 0);
            d.visitEnd();
        }
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildTwoMethodTargetClass(String internal, boolean forgePatched) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, "java/lang/Object", null);

        MethodVisitor heal = cw.visitMethod(Opcodes.ACC_PUBLIC, "method_6025", "(F)V", null, null);
        heal.visitCode();
        if (forgePatched) {
            heal.visitVarInsn(Opcodes.ALOAD, 0);
            heal.visitVarInsn(Opcodes.FLOAD, 1);
            heal.visitMethodInsn(Opcodes.INVOKESTATIC, "net/minecraftforge/event/ForgeEventFactory",
                    "onLivingHeal", "(Lnet/minecraft/class_1309;F)F", false);
            heal.visitVarInsn(Opcodes.FSTORE, 1);
        } else {
            heal.visitMethodInsn(Opcodes.INVOKESTATIC, "example/OldVanillaHealHook", "beforeHeal", "()V", false);
        }
        heal.visitInsn(Opcodes.RETURN);
        heal.visitMaxs(3, 2);
        heal.visitEnd();

        MethodVisitor shears = cw.visitMethod(Opcodes.ACC_PUBLIC, "method_5992", "(Lnet/minecraft/class_1799;)Z", null, null);
        shears.visitCode();
        if (forgePatched) {
            shears.visitVarInsn(Opcodes.ALOAD, 1);
            shears.visitFieldInsn(Opcodes.GETSTATIC, "net/minecraftforge/common/ToolActions",
                    "SHEARS_HARVEST", "Lnet/minecraftforge/common/ToolAction;");
            shears.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "net/minecraft/class_1799",
                    "canPerformAction", "(Lnet/minecraftforge/common/ToolAction;)Z", false);
        } else {
            shears.visitMethodInsn(Opcodes.INVOKESTATIC, "example/VanishedInForge", "call", "()V", false);
            shears.visitVarInsn(Opcodes.ALOAD, 1);
            shears.visitFieldInsn(Opcodes.GETSTATIC, "net/minecraft/class_1802", "field_8868", "Lnet/minecraft/class_1792;");
            shears.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "net/minecraft/class_1799",
                    "method_31574", "(Lnet/minecraft/class_1792;)Z", false);
        }
        shears.visitInsn(Opcodes.IRETURN);
        shears.visitMaxs(3, 2);
        shears.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildCompatPlusAdaptMixin(String internal, String targetInter, String healSig, String shearsSig) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, "java/lang/Object", null);
        AnnotationVisitor mAnn = cw.visitAnnotation(AdaptModels.MIXIN_DESC, false);
        AnnotationVisitor tArr = mAnn.visitArray("value");
        tArr.visit(null, Type.getObjectType(targetInter));
        tArr.visitEnd();
        mAnn.visit("remap", Boolean.FALSE);
        mAnn.visitEnd();

        MethodVisitor ch = cw.visitMethod(Opcodes.ACC_PRIVATE, "compatHealHook",
                "(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V", null, null);
        AnnotationVisitor cinj = ch.visitAnnotation(AdaptModels.INJECT_DESC, true);
        AnnotationVisitor cmArr = cinj.visitArray("method");
        cmArr.visit(null, healSig);
        cmArr.visitEnd();
        cinj.visit("remap", Boolean.FALSE);
        AnnotationVisitor catArr = cinj.visitArray("at");
        AnnotationVisitor cat = catArr.visitAnnotation(null, "Lorg/spongepowered/asm/mixin/injection/At;");
        cat.visit("value", "INVOKE");
        cat.visit("target", "Lexample/OldVanillaHealHook;beforeHeal()V");
        cat.visitEnd();
        catArr.visitEnd();
        cinj.visitEnd();
        ch.visitCode();
        ch.visitInsn(Opcodes.RETURN);
        ch.visitMaxs(1, 2);
        ch.visitEnd();

        MethodVisitor ah = cw.visitMethod(Opcodes.ACC_PRIVATE, "autoAdaptShears", "(Z)Z", null, null);
        AnnotationVisitor mev = ah.visitAnnotation(AdaptModels.ME_MODIFY_EXPR_DESC, true);
        AnnotationVisitor amArr = mev.visitArray("method");
        amArr.visit(null, shearsSig);
        amArr.visitEnd();
        mev.visit("remap", Boolean.FALSE);
        AnnotationVisitor aatArr = mev.visitArray("at");
        AnnotationVisitor aat = aatArr.visitAnnotation(null, "Lorg/spongepowered/asm/mixin/injection/At;");
        aat.visit("value", "INVOKE");
        aat.visit("target", "Lnet/minecraft/class_1799;method_31574(Lnet/minecraft/class_1792;)Z");
        aat.visitEnd();
        aatArr.visitEnd();
        mev.visitEnd();
        ah.visitCode();
        ah.visitVarInsn(Opcodes.ILOAD, 1);
        ah.visitInsn(Opcodes.IRETURN);
        ah.visitMaxs(1, 2);
        ah.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildSingleRule1ShearsMixin(String internal, String targetInter, String shearsSig) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, "java/lang/Object", null);
        AnnotationVisitor mAnn = cw.visitAnnotation(AdaptModels.MIXIN_DESC, false);
        AnnotationVisitor tArr = mAnn.visitArray("value");
        tArr.visit(null, Type.getObjectType(targetInter));
        tArr.visitEnd();
        mAnn.visit("remap", Boolean.FALSE);
        mAnn.visitEnd();

        MethodVisitor ah = cw.visitMethod(Opcodes.ACC_PRIVATE, "autoAdaptShears", "(Z)Z", null, null);
        AnnotationVisitor mev = ah.visitAnnotation(AdaptModels.ME_MODIFY_EXPR_DESC, true);
        AnnotationVisitor amArr = mev.visitArray("method");
        amArr.visit(null, shearsSig);
        amArr.visitEnd();
        mev.visit("remap", Boolean.FALSE);
        AnnotationVisitor aatArr = mev.visitArray("at");
        AnnotationVisitor aat = aatArr.visitAnnotation(null, "Lorg/spongepowered/asm/mixin/injection/At;");
        aat.visit("value", "INVOKE");
        aat.visit("target", "Lnet/minecraft/class_1799;method_31574(Lnet/minecraft/class_1792;)Z");
        aat.visitEnd();
        aatArr.visitEnd();
        mev.visitEnd();
        ah.visitCode();
        ah.visitVarInsn(Opcodes.ILOAD, 1);
        ah.visitInsn(Opcodes.IRETURN);
        ah.visitMaxs(1, 2);
        ah.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildBrokenInvokeMixin(String internal, String targetInter, String methodSig) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, "java/lang/Object", null);
        AnnotationVisitor mAnn = cw.visitAnnotation(AdaptModels.MIXIN_DESC, false);
        AnnotationVisitor tArr = mAnn.visitArray("value");
        tArr.visit(null, Type.getObjectType(targetInter));
        tArr.visitEnd();
        mAnn.visit("remap", Boolean.FALSE);
        mAnn.visitEnd();

        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PRIVATE, "brokenHook",
                "(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V", null, null);
        AnnotationVisitor inj = mv.visitAnnotation(AdaptModels.INJECT_DESC, true);
        AnnotationVisitor mArr = inj.visitArray("method");
        mArr.visit(null, methodSig);
        mArr.visitEnd();
        inj.visit("remap", Boolean.FALSE);
        AnnotationVisitor atArr = inj.visitArray("at");
        AnnotationVisitor at = atArr.visitAnnotation(null, "Lorg/spongepowered/asm/mixin/injection/At;");
        at.visit("value", "INVOKE");
        at.visit("target", "Lexample/VanishedInForge;call()V");
        at.visitEnd();
        atArr.visitEnd();
        inj.visitEnd();
        mv.visitCode();
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(1, 2);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static ClassNode readClassNode(byte[] bytes) {
        ClassNode cn = new ClassNode();
        new ClassReader(bytes).accept(cn, 0);
        return cn;
    }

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
        String implInternal = "t33/interplay/mock/MockMixinTransformerImpl";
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
        Class<?> cls = ((Class<?>) cl.getClass().getDeclaredMethod("define").invoke(cl));
        return (IMixinTransformer) cls.getConstructor(Object.class).newInstance(holder);
    }

    private static void writeJar(Path jar, Map<String, byte[]> entries) throws Exception {
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(jar))) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey()));
                zos.write(e.getValue());
                zos.closeEntry();
            }
        }
    }
}
