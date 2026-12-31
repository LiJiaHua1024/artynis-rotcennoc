package io.github.lijiahua1024.rotcennoc.kernel;

import cpw.mods.modlauncher.api.IEnvironment;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.AdaptModels;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.ArtynisAdaptRuntime;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.MixinAutoAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.VanillaFallbackManager;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatContext;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatModView;
import io.github.lijiahua1024.rotcennoc.kernel.compat.CompatDescriptor;
import io.github.lijiahua1024.rotcennoc.kernel.compat.CompatManager;
import io.github.lijiahua1024.rotcennoc.kernel.compat.CompatPackLoader;
import io.github.lijiahua1024.rotcennoc.kernel.compat.CompatRuleEngine;
import io.github.lijiahua1024.rotcennoc.kernel.fml.ArtynisFmlBootstrap;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLLoader;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.fml.loading.LanguageLoadingProvider;
import net.minecraftforge.fml.loading.moddiscovery.ModFile;
import net.minecraftforge.forgespi.Environment;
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
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Task 33 Round 2 (init direction) JUnit reproduction and clean-path verification suite.
 * Every test method and synthetic fixture includes t33 and init (t33Init / t33_init_*).
 */
public final class Task33InitTimingTest {

    public static final List<String> T33_INIT_PHASE2_ACCEPTED_CALLS = new ArrayList<>();
    public static final List<String> T33_INIT_PHASE2_UNEXPECTED_ERRORS = new ArrayList<>();
    public static volatile CompatContext T33_INIT_STASHED_CTX = null;

    @AfterEach
    void resetStatics() throws Exception {
        T33_INIT_PHASE2_ACCEPTED_CALLS.clear();
        T33_INIT_PHASE2_UNEXPECTED_ERRORS.clear();
        T33_INIT_STASHED_CTX = null;
        ArtynisAdaptRuntime.resetTraceForTest();
        VanillaFallbackManager.clearActiveForTest();
        setStaticField(ArtynisFmlBootstrap.class, "finalized", false);
        setStaticField(ArtynisFmlBootstrap.class, "backgroundScanStarted", false);
        setStaticField(ArtynisFmlBootstrap.class, "pendingScanModList", null);
        setStaticField(ArtynisFmlBootstrap.class, "pendingScanModFiles", null);
        setStaticField(ModList.class, "INSTANCE", null);
    }

    /**
     * INIT-R2-2: CompatContext.keepMethodVanilla, keepFieldVanilla, and registerClassTransformer
     * must only be accepted during CompatAdapter.register(ctx). Calling them after Phase 1a
     * (e.g. from a Phase 2 CompatClassTransformer callback before postForgeRemapCompleted=true)
     * previously silently dropped keep*Vanilla into dead extraKeepVanillas and mutated
     * registeredTransformers mid-iteration.
     */
    @Test
    void t33InitDefect2CompatPostRegisterPhaseBoundaryEnforced(@TempDir Path tmp) throws Exception {
        String targetInternal = "t33/init/CompatPhaseTarget";
        byte[] forgeTargetBytes = buildSimpleComputeClass(targetInternal, 42);
        Map<String, byte[]> patched = new HashMap<>();
        patched.put(targetInternal.replace('/', '.'), forgeTargetBytes);

        String descriptorJson = """
                {
                  "schema_version": 1,
                  "id": "t33_init_phase_boundary_compat",
                  "version": "1.0.0",
                  "targets": [
                    { "mod_id": "t33_init_demo_mod", "loader": "fabric", "version_range": ">=0.1.0" }
                  ],
                  "entrypoints": [
                    "io.github.lijiahua1024.rotcennoc.kernel.Task33InitTimingTest$T33InitPhase2MutatingAdapter"
                  ]
                }
                """;
        Path dirPack = tmp.resolve("compat/t33_init_phase_boundary_compat");
        Files.createDirectories(dirPack.resolve("META-INF"));
        Files.writeString(dirPack.resolve(CompatPackLoader.DESCRIPTOR_PATH), descriptorJson, StandardCharsets.UTF_8);

        CompatPackLoader.DiscoveredPack pack = CompatPackLoader.loadFromPath(dirPack, true).orElseThrow();
        CompatModView modView = new CompatManager.SimpleModView(Map.of("t33_init_demo_mod", "0.1.0"), Map.of());
        CompatManager mgr = CompatManager.createForTest(
                "server", modView, Map.of(), patched,
                name -> patched.get(name.replace('/', '.')), null, null, true
        );

        Set<String> modified = new HashSet<>();
        mgr.activateAndRunPhase1(List.of(pack), p -> {}, getClass().getClassLoader(), modified);

        assertNotNull(T33_INIT_STASHED_CTX, "Adapter register(ctx) must have executed");

        // Between Phase 1 and Phase 2 (before postForgeRemapCompleted is true), keepMethodVanilla must already be rejected
        assertThrows(IllegalStateException.class,
                () -> T33_INIT_STASHED_CTX.keepMethodVanilla(targetInternal, "compute()I", "between phase1 and phase2"),
                "INIT-R2-2: keepMethodVanilla after register(ctx) exit must throw IllegalStateException instead of silently appending to drained extraKeepVanillas");

        // Phase 2 (applyPostAutoAdapt) invokes registered CompatClassTransformer while postForgeRemapCompleted is still false
        mgr.applyPostAutoAdapt(modified);

        assertTrue(T33_INIT_PHASE2_UNEXPECTED_ERRORS.isEmpty(),
                "INIT-R2-2: Unexpected non-IllegalStateException error during Phase 2: " + T33_INIT_PHASE2_UNEXPECTED_ERRORS);
        assertTrue(T33_INIT_PHASE2_ACCEPTED_CALLS.isEmpty(),
                "INIT-R2-2: Post-register keepMethodVanilla/keepFieldVanilla/registerClassTransformer during Phase 2 must throw IllegalStateException, but accepted: "
                        + T33_INIT_PHASE2_ACCEPTED_CALLS);
    }

    public static final class T33InitPhase2MutatingAdapter implements CompatAdapter {
        @Override
        public void register(CompatContext context) {
            T33_INIT_STASHED_CTX = context;
            context.registerClassTransformer(Set.of("t33/init/CompatPhaseTarget"), (internalName, cn, tctx) -> {
                try {
                    context.keepMethodVanilla("t33/init/CompatPhaseTarget", "compute()I", "phase2 late keepMethodVanilla");
                    T33_INIT_PHASE2_ACCEPTED_CALLS.add("keepMethodVanilla");
                } catch (IllegalStateException expected) {
                } catch (Throwable other) {
                    T33_INIT_PHASE2_UNEXPECTED_ERRORS.add("keepMethodVanilla:" + other);
                }

                try {
                    context.keepFieldVanilla("t33/init/CompatPhaseTarget", "val", "phase2 late keepFieldVanilla");
                    T33_INIT_PHASE2_ACCEPTED_CALLS.add("keepFieldVanilla");
                } catch (IllegalStateException expected) {
                } catch (Throwable other) {
                    T33_INIT_PHASE2_UNEXPECTED_ERRORS.add("keepFieldVanilla:" + other);
                }

                try {
                    context.registerClassTransformer(Set.of("t33/init/CompatPhaseTarget"), (n2, cn2, c2) -> false);
                    T33_INIT_PHASE2_ACCEPTED_CALLS.add("registerClassTransformer");
                } catch (IllegalStateException expected) {
                } catch (Throwable other) {
                    T33_INIT_PHASE2_UNEXPECTED_ERRORS.add("registerClassTransformer:" + other);
                }
                return false;
            });
            // Register a second transformer so mid-iteration mutation of registeredTransformers exposes ConcurrentModificationException on unfixed code
            context.registerClassTransformer(Set.of("t33/init/CompatPhaseTarget"), (internalName, cn, tctx) -> false);
        }
    }

    /**
     * INIT-R2-3: ModList.get() must already be populated as soon as ArtynisFmlBootstrap.finalizeWithModFiles
     * completes so early Forge APIs invoked during Fabric ModInitializer (ModLoadedCondition.test,
     * CraftingHelper.processConditions, ForgeVersion.getStatus/getTarget) do not crash with NPE
     * before ModLoader.gatherAndInitializeMods runs.
     */
    @Test
    void t33InitDefect3EarlyModListAvailableAfterFinalizeWithModFiles(@TempDir Path tmp) throws Exception {
        ensureHeadlessFmlEnvironment(tmp);

        ModFile mcFile = buildSyntheticModFile(tmp, "minecraft", "1.20.1", false);
        ModFile forgeFile = buildSyntheticModFile(tmp, "forge", "47.4.32", false);
        ModFile extFile = buildSyntheticModFile(tmp, "t33_init_early_mod", "0.1.0", true);

        ArtynisFmlBootstrap.finalizeWithModFiles(List.of(mcFile, forgeFile, extFile), List.of());

        ModList earlyModList = ModList.get();
        assertNotNull(earlyModList,
                "INIT-R2-3: ModList.get() returned null after finalizeWithModFiles (causes NPE in ModLoadedCondition.test and ForgeVersion during Fabric ModInitializer)");
        assertTrue(earlyModList.isLoaded("minecraft"), "Early ModList must report minecraft loaded");
        assertTrue(earlyModList.isLoaded("forge"), "Early ModList must report forge loaded");
        assertTrue(earlyModList.isLoaded("t33_init_early_mod"), "Early ModList must report discovered Forge mod loaded");
        assertFalse(earlyModList.isLoaded("t33_init_nonexistent_mod"), "Early ModList must report absent mod as not loaded");
        assertNotNull(earlyModList.getModFileById("forge"), "Early ModList.getModFileById('forge') must be non-null for ForgeVersion");
        assertNotNull(earlyModList.getModFileById("t33_init_early_mod"), "Early ModList.getModFileById('t33_init_early_mod') must be non-null");
        assertEquals(3, earlyModList.size(), "Early ModList.size() must match discovered system + external mods");
    }

    /**
     * INIT-R2-4: When D30 CompatRuleEngine commits a retarget_injection rule onto a Fabric Mixin
     * handler in Phase 2 (Step 5.6), a subsequent late MixinAutoAdapter pass (for a Mixin class
     * discovered later via IMixinConfigPlugin.getMixins() or PreLaunch Mixins.addConfiguration)
     * must NOT re-diagnose the already Forge-retargeted handler against vanilla bytecode and
     * revert the target method via Layer A fallback.
     */
    @Test
    void t33InitDefect4LateAutoAdaptPreservesCommittedCompatRetarget() {
        String targetInternal = "t33/init/RetargetVictim";
        String mixinInternal = "t33/init/mixin/T33InitLateRetargetMixin";

        // Vanilla compute(I)I has 1 IRETURN; Forge compute(I)I has 2 IRETURNs
        byte[] vanillaTarget = buildTargetWithReturnCount(targetInternal, false);
        byte[] forgeTarget = buildTargetWithReturnCount(targetInternal, true);
        byte[] origMixin = buildMixinTargetingRemovedCall(mixinInternal, targetInternal);

        Map<String, byte[]> vanillaMap = new HashMap<>(Map.of(targetInternal, vanillaTarget));
        Map<String, byte[]> patchedMap = new HashMap<>();
        patchedMap.put(targetInternal.replace('/', '.'), forgeTarget);
        patchedMap.put(mixinInternal.replace('/', '.'), origMixin);

        MixinAutoAdapter autoAdapter = new MixinAutoAdapter(vanillaMap, patchedMap, Map.of(), null, null, null, true);
        VanillaFallbackManager fallbackMgr = autoAdapter.fallbackManager();
        CompatRuleEngine ruleEngine = new CompatRuleEngine(
                patchedMap, name -> patchedMap.get(name.replace('/', '.')), fallbackMgr, null
        );

        // Phase 1b: stash retarget_injection targeting Forge's newly inserted early-cancel IRETURN (ordinal = 0)
        Set<String> modified = new HashSet<>();
        CompatDescriptor.RetargetInjectionRule rtRule = new CompatDescriptor.RetargetInjectionRule(
                mixinInternal,
                "t33Init$onComputeReturn",
                null,
                "@Inject",
                null,
                List.of(new CompatDescriptor.AtData("RETURN", null, 0, null, null, null, null, List.of())),
                null, null, null, null, null, null, null, 1
        );
        assertTrue(ruleEngine.stashRetargetInjection("t33_init_compat_adapter", rtRule, modified));

        // Step 5.5 happens here, but T33InitLateRetargetMixin is supplied dynamically by IMixinConfigPlugin.getMixins()
        // so Step 5.5 does not scan it yet. Step 5.6 commits the stashed retarget into patchedMap:
        ruleEngine.commitStashedRetargets(modified);

        // PreLaunch: adaptLateFabricMixins() now scans T33InitLateRetargetMixin from patchedMap for the first time
        byte[] postCommitMixinBytes = patchedMap.get(mixinInternal.replace('/', '.'));
        assertNotNull(postCommitMixinBytes);
        byte[] lateRewritten = autoAdapter.adaptMixinClassBytes(
                "t33_init_dyn_mod", "t33_init_dyn.mixins.json", postCommitMixinBytes, AdaptModels.Refmap.empty()
        );

        assertFalse(fallbackMgr.isMethodReverted(targetInternal + "#compute(I)I"),
                "INIT-R2-4: Late MixinAutoAdapter pass must NOT fallback target method compute(I)I after D30 CompatRuleEngine already retargeted the handler for Forge");
        assertNull(lateRewritten,
                "INIT-R2-4: Mixin handler already committed by D30 retarget_injection must not be rewritten again by MixinAutoAdapter");
    }

    /**
     * Clean path C1: ArtynisBootstrapLanguageAdapter.FrontingMixinConfigSet keeps
     * artynis_rotcennoc.mixins.json at iteration index 0 regardless of insertion order.
     */
    @Test
    void t33InitCleanC1BootstrapLanguageAdapterFrontsConfigQueue() {
        ArtynisBootstrapLanguageAdapter.FrontingMixinConfigSet set =
                new ArtynisBootstrapLanguageAdapter.FrontingMixinConfigSet("artynis_rotcennoc.mixins.json");
        set.add("a_first_mod.mixins.json");
        set.add("m_middle_mod.mixins.json");
        set.add("artynis_rotcennoc.mixins.json");
        set.add("z_last_mod.mixins.json");

        List<Object> ordered = new ArrayList<>(set);
        assertEquals(
                List.of(
                        "artynis_rotcennoc.mixins.json",
                        "a_first_mod.mixins.json",
                        "m_middle_mod.mixins.json",
                        "z_last_mod.mixins.json"
                ),
                ordered
        );
    }

    // ---- Helpers ----

    private static ModFile buildSyntheticModFile(Path tmp, String modId, String version, boolean withModClass) throws Exception {
        Path jar = tmp.resolve(modId + "_t33_init.jar");
        Manifest mf = new Manifest();
        mf.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        String modsToml = """
                modLoader="javafml"
                loaderVersion="[47,)"
                license="LGPL-2.1-only"
                [[mods]]
                modId="%s"
                version="%s"
                displayName="T33 Init %s"
                """.formatted(modId, version, modId);
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(jar), mf)) {
            writeJarEntry(jos, "META-INF/mods.toml", modsToml.getBytes(StandardCharsets.UTF_8));
            if (withModClass) {
                writeJarEntry(jos, "t33/init/mod/" + modId + "Main.class",
                        buildSimpleComputeClass("t33/init/mod/" + modId + "Main", 1));
            }
        }
        return ArtynisFmlBootstrap.createRemappedExternalModFile(jar, modId, false);
    }

    private static void ensureHeadlessFmlEnvironment(Path tmp) throws Exception {
        Map<String, Object> versionArgs = new LinkedHashMap<>();
        versionArgs.put("forgeVersion", "47.4.32");
        versionArgs.put("fmlVersion", "47.4.32");
        versionArgs.put("mcVersion", "1.20.1");
        versionArgs.put("mcpVersion", "20230612.114412");
        versionArgs.put("forgeGroup", "net.minecraftforge");
        versionArgs.put("launchTarget", "forgeserver");

        FMLLoader.initForArtynis(Dist.DEDICATED_SERVER, tmp, versionArgs, null, null);
        if (Environment.get() == null) {
            Class<?> envCls = Class.forName("io.github.lijiahua1024.rotcennoc.kernel.fml.ArtynisFmlBootstrap$ArtynisEnvironment");
            Constructor<?> ctor = envCls.getDeclaredConstructor(Dist.class, Path.class);
            ctor.setAccessible(true);
            IEnvironment env = (IEnvironment) ctor.newInstance(Dist.DEDICATED_SERVER, tmp);
            Environment.build(env);
        }
        FMLPaths.loadAbsolutePaths(tmp);
        FMLLoader.setLanguageLoadingProviderForArtynis(new LanguageLoadingProvider());
    }

    private static byte[] buildSimpleComputeClass(String internalName, int retVal) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        cw.visitField(Opcodes.ACC_PUBLIC, "val", "I", null, null).visitEnd();
        MethodVisitor init = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(1, 1);
        init.visitEnd();

        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "compute", "()I", null, null);
        mv.visitCode();
        mv.visitIntInsn(Opcodes.BIPUSH, retVal);
        mv.visitInsn(Opcodes.IRETURN);
        mv.visitMaxs(1, 1);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildTargetWithReturnCount(String internalName, boolean twoReturns) {
        ClassNode cn = new ClassNode(Opcodes.ASM9);
        cn.version = Opcodes.V17;
        cn.access = Opcodes.ACC_PUBLIC;
        cn.name = internalName;
        cn.superName = "java/lang/Object";

        MethodNode mn = new MethodNode(Opcodes.ACC_PUBLIC, "compute", "(I)I", null, null);
        if (twoReturns) {
            LabelNode elseLbl = new LabelNode();
            mn.instructions.add(new VarInsnNode(Opcodes.ILOAD, 1));
            mn.instructions.add(new JumpInsnNode(Opcodes.IFLE, elseLbl));
            mn.instructions.add(new InsnNode(Opcodes.ICONST_1));
            mn.instructions.add(new InsnNode(Opcodes.IRETURN));
            mn.instructions.add(elseLbl);
        }
        mn.instructions.add(new InsnNode(Opcodes.ICONST_2));
        mn.instructions.add(new InsnNode(Opcodes.IRETURN));
        cn.methods.add(mn);

        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static byte[] buildMixinTargetingRemovedCall(String mixinInternal, String targetInternal) {
        ClassNode cn = new ClassNode(Opcodes.ASM9);
        cn.version = Opcodes.V17;
        cn.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT;
        cn.name = mixinInternal;
        cn.superName = "java/lang/Object";

        AnnotationNode mixinAnn = new AnnotationNode(Opcodes.ASM9, AdaptModels.MIXIN_DESC);
        AdaptModels.setAnnValue(mixinAnn, "value", Collections.singletonList(Type.getObjectType(targetInternal)));
        AdaptModels.setAnnValue(mixinAnn, "remap", Boolean.FALSE);
        cn.invisibleAnnotations = new ArrayList<>(List.of(mixinAnn));

        MethodNode handler = new MethodNode(
                Opcodes.ACC_PRIVATE,
                "t33Init$onComputeReturn",
                "(ILorg/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable;)V",
                null,
                null
        );
        handler.instructions.add(new InsnNode(Opcodes.RETURN));

        AnnotationNode at = new AnnotationNode(Opcodes.ASM9, AdaptModels.AT_DESC);
        AdaptModels.setAnnValue(at, "value", "INVOKE");
        AdaptModels.setAnnValue(at, "target", "Lt33/init/OldHelper;removedCall()V");

        AnnotationNode inject = new AnnotationNode(Opcodes.ASM9, AdaptModels.INJECT_DESC);
        AdaptModels.setAnnValue(inject, "method", Collections.singletonList("compute(I)I"));
        AdaptModels.setAnnValue(inject, "at", Collections.singletonList(at));
        AdaptModels.setAnnValue(inject, "remap", Boolean.FALSE);
        handler.visibleAnnotations = new ArrayList<>(List.of(inject));
        cn.methods.add(handler);

        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static void writeJarEntry(JarOutputStream jos, String name, byte[] data) throws Exception {
        JarEntry je = new JarEntry(name);
        jos.putNextEntry(je);
        jos.write(data);
        jos.closeEntry();
    }

    private static void setStaticField(Class<?> cls, String name, Object val) throws Exception {
        Field f = cls.getDeclaredField(name);
        f.setAccessible(true);
        f.set(null, val);
    }
}
