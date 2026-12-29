package io.github.lijiahua1024.rotcennoc.kernel.compat;

import io.github.lijiahua1024.rotcennoc.kernel.adapt.AdaptModels;
import io.github.lijiahua1024.rotcennoc.kernel.adapt.VanillaFallbackManager;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatClassTransformer;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatContext;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatHooks;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatModView;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatTransformContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for D30 compatibility adapter discovery (dir + jar parity), version-range matching,
 * all four declarative rules (retarget_injection, skip_injection, keep_vanilla, rename), and the
 * public CompatAdapter / CompatClassTransformer / CompatHooks SPI.
 */
final class CompatFrameworkTest {

    @AfterEach
    void cleanupHooks() {
        CompatHooks.clearForTest();
    }

    @Test
    void versionMatcherSupportsSemverAndMavenRanges() {
        assertTrue(CompatVersionMatcher.matches("0.1.0", ">=0.1.0 <0.2.0").matched());
        assertFalse(CompatVersionMatcher.matches("0.2.0", ">=0.1.0 <0.2.0").matched());
        assertTrue(CompatVersionMatcher.matches("1.5.3", "^1.2.0").matched());
        assertFalse(CompatVersionMatcher.matches("2.0.0", "^1.2.0").matched());
        assertTrue(CompatVersionMatcher.matches("1.4.2", "[1.0,2.0)").matched());
        assertFalse(CompatVersionMatcher.matches("2.0.0", "[1.0,2.0)").matched());
        assertTrue(CompatVersionMatcher.matches("47.4.32", "*").matched());
        assertFalse(CompatVersionMatcher.matches("1.0.0", "[bad-range").validSpec());
        assertFalse(CompatVersionMatcher.matches("1.0.0", "[2.0,1.0]").validSpec());
    }

    @Test
    void directoryAndStandaloneJarUseExactSameLoadingPath(@TempDir Path tmp) throws Exception {
        String descriptorJson = """
                {
                  "schema_version": 1,
                  "id": "demo_compat",
                  "version": "1.0.0",
                  "targets": [
                    { "mod_id": "demo_mod", "loader": "fabric", "version_range": ">=1.0.0 <2.0.0" }
                  ],
                  "rules": [
                    {
                      "type": "keep_vanilla",
                      "target_class": "example/Target",
                      "method": "compute()I",
                      "reason": "preserve vanilla path"
                    }
                  ],
                  "mixins": ["demo_compat.mixins.json"]
                }
                """;

        Path dirPack = tmp.resolve("compat/demo");
        Files.createDirectories(dirPack.resolve("META-INF"));
        Files.writeString(dirPack.resolve(CompatPackLoader.DESCRIPTOR_PATH), descriptorJson, StandardCharsets.UTF_8);

        Path jarPack = tmp.resolve("mods/demo-compat-1.0.0.jar");
        Files.createDirectories(jarPack.getParent());
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(jarPack))) {
            zos.putNextEntry(new ZipEntry(CompatPackLoader.DESCRIPTOR_PATH));
            zos.write(descriptorJson.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        Optional<CompatPackLoader.DiscoveredPack> fromDir = CompatPackLoader.loadFromPath(dirPack, false);
        Optional<CompatPackLoader.DiscoveredPack> fromJar = CompatPackLoader.loadFromPath(jarPack, false);
        assertTrue(fromDir.isPresent());
        assertTrue(fromJar.isPresent());
        assertTrue(fromDir.get().directory());
        assertFalse(fromJar.get().directory());
        assertEquals(fromDir.get().descriptor(), fromJar.get().descriptor());
    }

    @Test
    void versionMismatchSkipsWithoutClasspathOrActivation(@TempDir Path tmp) throws Exception {
        String descriptorJson = """
                {
                  "schema_version": 1,
                  "id": "ver_mismatch_adapter",
                  "version": "1.0.0",
                  "targets": [
                    { "mod_id": "demo_mod", "loader": "fabric", "version_range": ">=9.0.0" }
                  ],
                  "mixins": ["never_loaded.mixins.json"],
                  "entrypoints": ["io.github.lijiahua1024.rotcennoc.kernel.compat.CompatFrameworkTest$ThrowingAdapter"]
                }
                """;
        Path dirPack = tmp.resolve("compat/mismatch");
        Files.createDirectories(dirPack.resolve("META-INF"));
        Files.writeString(dirPack.resolve(CompatPackLoader.DESCRIPTOR_PATH), descriptorJson, StandardCharsets.UTF_8);

        CompatPackLoader.DiscoveredPack pack = CompatPackLoader.loadFromPath(dirPack, false).orElseThrow();
        CompatModView modView = new CompatManager.SimpleModView(Map.of("demo_mod", "0.1.0"), Map.of());
        Map<String, byte[]> patched = new HashMap<>();
        CompatManager mgr = CompatManager.createForTest(
                "server", modView, Map.of(), patched, name -> null, null, null, true
        );
        AtomicBoolean addedToClasspath = new AtomicBoolean(false);
        mgr.activateAndRunPhase1(List.of(pack), p -> addedToClasspath.set(true), getClass().getClassLoader(), new HashSet<>());

        assertFalse(addedToClasspath.get(), "Inactive pack must never be added to classpath");
        assertTrue(mgr.registeredMixins().isEmpty(), "Inactive pack mixins must not register");
        assertEquals(1, mgr.decisions().size());
        assertEquals(CompatManager.PackStatus.SKIPPED_VERSION_MISMATCH, mgr.decisions().get(0).status());
    }

    @Test
    void allFourDataRulesWorkEndToEndOnSyntheticClasses() throws Exception {
        // 1. Vanilla vs Forge target class for keep_vanilla
        String targetInternal = "example/TargetEntity";
        byte[] vanillaBytes = buildSimpleIntClass(targetInternal, "compute", "()I", 10);
        byte[] forgeBytes = buildSimpleIntClass(targetInternal, "compute", "()I", 99);

        // 2. Mixin class with:
        //    - onRetarget: @Inject(method="origMethod", at=@At(value="INVOKE", target="oldCall"))
        //    - onSkip: @Redirect(method="compute()I", at=@At(value="HEAD"))
        //    - collidingHelper()Z called by onCallHelper()V (for rename)
        String mixinInternal = "example/mixin/DemoMixin";
        byte[] mixinBytes = buildSyntheticMixin(mixinInternal, targetInternal);

        Map<String, byte[]> vanillaMap = new HashMap<>();
        vanillaMap.put(targetInternal, vanillaBytes);
        Map<String, byte[]> patchedMap = new HashMap<>();
        patchedMap.put(targetInternal.replace('/', '.'), forgeBytes);
        patchedMap.put(mixinInternal.replace('/', '.'), mixinBytes);

        AdaptModels.AdaptReport adaptReport = new AdaptModels.AdaptReport();
        VanillaFallbackManager fallbackMgr = new VanillaFallbackManager(
                vanillaMap, patchedMap, null, null, name -> patchedMap.get(name.replace('/', '.')), adaptReport
        );

        CompatRuleEngine engine = new CompatRuleEngine(
                patchedMap, name -> patchedMap.get(name.replace('/', '.')), fallbackMgr, null
        );
        AdaptModels.Refmap refmap = AdaptModels.Refmap.empty();
        refmap.putForTest(mixinInternal, "origMethod", "compute()I");
        engine.registerRefmapForTest(mixinInternal, refmap, true);

        Set<String> modified = new HashSet<>();

        // Rule 1: keep_vanilla
        assertTrue(engine.applyKeepVanilla(
                "unit_adapter",
                new CompatDescriptor.KeepVanillaRule(targetInternal, "compute()I", null, "keep vanilla"),
                modified
        ));
        assertTrue(fallbackMgr.isMethodReverted(targetInternal + "#compute()I"));
        assertEquals(10, readIntReturnConstant(patchedMap.get(targetInternal.replace('/', '.')), "compute", "()I"));

        // Rule 2: skip_injection
        assertTrue(engine.applySkipInjection(
                "unit_adapter",
                new CompatDescriptor.SkipInjectionRule(mixinInternal, "onSkip", null, "@Redirect", "skip broken redirect"),
                modified
        ));

        // Rule 3: retarget_injection (2-phase stash + commit)
        CompatDescriptor.RetargetInjectionRule rtRule = new CompatDescriptor.RetargetInjectionRule(
                mixinInternal, "onRetarget", null, "@Inject",
                null,
                List.of(new CompatDescriptor.AtData("INVOKE", "Lexample/Hooks;newCall()Z", 0, null, "BEFORE", null, null, List.of())),
                null, null, null, null, null, null, null, 1
        );
        assertTrue(engine.stashRetargetInjection("unit_adapter", rtRule, modified));

        // Verify stashed annotation is absent during MixinAutoAdapter phase
        ClassNode duringAutoAdapt = readClassNode(patchedMap.get(mixinInternal.replace('/', '.')));
        MethodNode stashedMn = AdaptModels.findMethod(duringAutoAdapt, "onRetarget", "()V");
        assertNotNull(stashedMn);
        assertNull(AdaptModels.findAnnotation(stashedMn.visibleAnnotations, stashedMn.invisibleAnnotations, AdaptModels.INJECT_DESC));

        // Rule 4: rename
        List<String> unresolved = engine.applyRename(
                "unit_adapter",
                new CompatDescriptor.RenameRule(
                        List.of(mixinInternal), "method", mixinInternal, "collidingHelper", "()Z", "compat$collidingHelper"
                ),
                List.of(mixinInternal),
                modified
        );
        assertTrue(unresolved.isEmpty());

        // Phase 2 commit retarget
        engine.commitStashedRetargets(modified);

        ClassNode finalMixin = readClassNode(patchedMap.get(mixinInternal.replace('/', '.')));

        // Assert skip_injection stripped @Redirect and added @Unique + ACC_PRIVATE
        MethodNode skippedMn = AdaptModels.findMethod(finalMixin, "onSkip", "()V");
        assertNotNull(skippedMn);
        assertNull(AdaptModels.findAnnotation(skippedMn.visibleAnnotations, skippedMn.invisibleAnnotations, AdaptModels.REDIRECT_DESC));
        assertNotNull(AdaptModels.findAnnotation(skippedMn.visibleAnnotations, skippedMn.invisibleAnnotations, AdaptModels.UNIQUE_DESC));
        assertTrue((skippedMn.access & Opcodes.ACC_PRIVATE) != 0);

        // Assert retarget_injection preserved refmap-resolved method ("compute()I") and replaced @At
        MethodNode retargetedMn = AdaptModels.findMethod(finalMixin, "onRetarget", "()V");
        assertNotNull(retargetedMn);
        AnnotationNode injectAnn = AdaptModels.findAnnotation(
                retargetedMn.visibleAnnotations, retargetedMn.invisibleAnnotations, AdaptModels.INJECT_DESC
        );
        assertNotNull(injectAnn);
        assertEquals(Boolean.FALSE, AdaptModels.getAnnValue(injectAnn, "remap"));
        assertEquals(List.of("compute()I"), AdaptModels.getAnnValue(injectAnn, "method"));
        Object atObj = AdaptModels.getAnnValue(injectAnn, "at");
        assertInstanceOf(List.class, atObj);
        AnnotationNode firstAt = (AnnotationNode) ((List<?>) atObj).get(0);
        assertEquals("Lexample/Hooks;newCall()Z", AdaptModels.getAnnValue(firstAt, "target"));
        assertEquals(0, AdaptModels.getAnnValue(firstAt, "ordinal"));
        assertEquals(Boolean.FALSE, AdaptModels.getAnnValue(firstAt, "remap"));

        // Assert rename updated both declaration and INVOKESPECIAL call site
        assertNull(AdaptModels.findMethod(finalMixin, "collidingHelper", "()Z"));
        assertNotNull(AdaptModels.findMethod(finalMixin, "compat$collidingHelper", "()Z"));
        MethodNode caller = AdaptModels.findMethod(finalMixin, "onCallHelper", "()V");
        assertNotNull(caller);
        boolean calledRenamed = false;
        for (AbstractInsnNode insn : caller.instructions) {
            if (insn instanceof MethodInsnNode min && min.name.equals("compat$collidingHelper")) {
                calledRenamed = true;
            }
        }
        assertTrue(calledRenamed, "Call site inside Mixin must invoke renamed helper");
    }

    @Test
    void codeSpiAdapterTransformsClassAndRegistersHooks(@TempDir Path tmp) throws Exception {
        String targetInternal = "example/SpiTarget";
        byte[] origBytes = buildSimpleIntClass(targetInternal, "flag", "()I", 0);
        Map<String, byte[]> patched = new HashMap<>();
        patched.put(targetInternal.replace('/', '.'), origBytes);

        String descriptorJson = """
                {
                  "schema_version": 1,
                  "id": "spi_demo",
                  "version": "1.0.0",
                  "targets": [
                    { "mod_id": "demo_mod", "loader": "fabric", "version_range": ">=0.1.0" }
                  ],
                  "entrypoints": [
                    "io.github.lijiahua1024.rotcennoc.kernel.compat.CompatFrameworkTest$SampleSpiAdapter"
                  ]
                }
                """;
        Path dirPack = tmp.resolve("compat/spi_demo");
        Files.createDirectories(dirPack.resolve("META-INF"));
        Files.writeString(dirPack.resolve(CompatPackLoader.DESCRIPTOR_PATH), descriptorJson, StandardCharsets.UTF_8);

        CompatPackLoader.DiscoveredPack pack = CompatPackLoader.loadFromPath(dirPack, true).orElseThrow();
        CompatModView modView = new CompatManager.SimpleModView(Map.of("demo_mod", "0.1.0"), Map.of());
        CompatManager mgr = CompatManager.createForTest(
                "server", modView, Map.of(), patched, name -> patched.get(name.replace('/', '.')), null, null, true
        );
        Set<String> modified = new HashSet<>();
        mgr.activateAndRunPhase1(List.of(pack), p -> {}, getClass().getClassLoader(), modified);
        mgr.applyPostAutoAdapt(modified);

        assertTrue(CompatHooks.anyBoolean("unit:spi_hook"));
        assertEquals(1, readIntReturnConstant(patched.get(targetInternal.replace('/', '.')), "flag", "()I"));
        assertEquals(1, mgr.registeredMixins().size());
        assertEquals("spi_extra.mixins.json", mgr.registeredMixins().get(0).configPath());
    }

    public static final class ThrowingAdapter implements CompatAdapter {
        @Override
        public void register(CompatContext context) {
            throw new AssertionError("Should never be instantiated on version mismatch");
        }
    }

    public static final class SampleSpiAdapter implements CompatAdapter {
        @Override
        public void register(CompatContext context) {
            context.registerHook("unit:spi_hook", BooleanSupplier.class, () -> true);
            context.registerMixinConfig("spi_extra.mixins.json");
            context.registerClassTransformer(Set.of("example/SpiTarget"), new CompatClassTransformer() {
                @Override
                public boolean transform(String internalClassName, ClassNode classNode, CompatTransformContext ctx) {
                    MethodNode mn = AdaptModels.findMethod(classNode, "flag", "()I");
                    if (mn == null) return false;
                    for (AbstractInsnNode insn : mn.instructions) {
                        if (insn.getOpcode() == Opcodes.ICONST_0) {
                            mn.instructions.set(insn, new InsnNode(Opcodes.ICONST_1));
                            return true;
                        }
                    }
                    return false;
                }

                @Override
                public boolean requiresComputeFrames() {
                    return false;
                }
            });
        }
    }

    private static byte[] buildSimpleIntClass(String internalName, String methodName, String desc, int retConst) {
        ClassNode cn = new ClassNode();
        cn.version = Opcodes.V17;
        cn.access = Opcodes.ACC_PUBLIC;
        cn.name = internalName;
        cn.superName = "java/lang/Object";
        MethodNode mn = new MethodNode(Opcodes.ACC_PUBLIC, methodName, desc, null, null);
        mn.instructions.add(new org.objectweb.asm.tree.IntInsnNode(Opcodes.BIPUSH, retConst));
        if (retConst >= 0 && retConst <= 5) {
            mn.instructions.clear();
            mn.instructions.add(new InsnNode(Opcodes.ICONST_0 + retConst));
        }
        mn.instructions.add(new InsnNode(Opcodes.IRETURN));
        mn.maxStack = 1;
        mn.maxLocals = 1;
        cn.methods.add(mn);
        ClassWriter cw = new ClassWriter(0);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static byte[] buildSyntheticMixin(String mixinInternal, String targetInternal) {
        ClassNode cn = new ClassNode();
        cn.version = Opcodes.V17;
        cn.access = Opcodes.ACC_PUBLIC;
        cn.name = mixinInternal;
        cn.superName = "java/lang/Object";
        AnnotationNode mixinAnn = new AnnotationNode(Opcodes.ASM9, AdaptModels.MIXIN_DESC);
        AdaptModels.setAnnValue(mixinAnn, "value", List.of(Type.getObjectType(targetInternal)));
        cn.visibleAnnotations = new java.util.ArrayList<>(List.of(mixinAnn));

        MethodNode mRetarget = new MethodNode(Opcodes.ACC_PRIVATE, "onRetarget", "()V", null, null);
        AnnotationNode inj = new AnnotationNode(Opcodes.ASM9, AdaptModels.INJECT_DESC);
        AdaptModels.setAnnValue(inj, "method", List.of("origMethod"));
        AnnotationNode oldAt = new AnnotationNode(Opcodes.ASM9, AdaptModels.AT_DESC);
        AdaptModels.setAnnValue(oldAt, "value", "INVOKE");
        AdaptModels.setAnnValue(oldAt, "target", "Lexample/Old;call()V");
        AdaptModels.setAnnValue(inj, "at", new java.util.ArrayList<>(List.of(oldAt)));
        AdaptModels.addAnnotation(mRetarget, inj, true);
        mRetarget.instructions.add(new InsnNode(Opcodes.RETURN));
        mRetarget.maxStack = 0;
        mRetarget.maxLocals = 1;
        cn.methods.add(mRetarget);

        MethodNode mSkip = new MethodNode(Opcodes.ACC_PRIVATE, "onSkip", "()V", null, null);
        AnnotationNode red = new AnnotationNode(Opcodes.ASM9, AdaptModels.REDIRECT_DESC);
        AdaptModels.setAnnValue(red, "method", List.of("compute()I"));
        AnnotationNode redAt = new AnnotationNode(Opcodes.ASM9, AdaptModels.AT_DESC);
        AdaptModels.setAnnValue(redAt, "value", "HEAD");
        AdaptModels.setAnnValue(red, "at", redAt);
        AdaptModels.addAnnotation(mSkip, red, true);
        mSkip.instructions.add(new InsnNode(Opcodes.RETURN));
        mSkip.maxStack = 0;
        mSkip.maxLocals = 1;
        cn.methods.add(mSkip);

        MethodNode helper = new MethodNode(Opcodes.ACC_PRIVATE, "collidingHelper", "()Z", null, null);
        helper.instructions.add(new InsnNode(Opcodes.ICONST_1));
        helper.instructions.add(new InsnNode(Opcodes.IRETURN));
        helper.maxStack = 1;
        helper.maxLocals = 1;
        cn.methods.add(helper);

        MethodNode caller = new MethodNode(Opcodes.ACC_PRIVATE, "onCallHelper", "()V", null, null);
        caller.instructions.add(new org.objectweb.asm.tree.VarInsnNode(Opcodes.ALOAD, 0));
        caller.instructions.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, mixinInternal, "collidingHelper", "()Z", false));
        caller.instructions.add(new InsnNode(Opcodes.POP));
        caller.instructions.add(new InsnNode(Opcodes.RETURN));
        caller.maxStack = 1;
        caller.maxLocals = 1;
        cn.methods.add(caller);

        ClassWriter cw = new ClassWriter(0);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static ClassNode readClassNode(byte[] bytes) {
        ClassNode cn = new ClassNode();
        new ClassReader(bytes).accept(cn, 0);
        return cn;
    }

    private static int readIntReturnConstant(byte[] bytes, String name, String desc) {
        ClassNode cn = readClassNode(bytes);
        MethodNode mn = AdaptModels.findMethod(cn, name, desc);
        assertNotNull(mn);
        for (AbstractInsnNode insn : mn.instructions) {
            int op = insn.getOpcode();
            if (op >= Opcodes.ICONST_0 && op <= Opcodes.ICONST_5) return op - Opcodes.ICONST_0;
            if (insn instanceof org.objectweb.asm.tree.IntInsnNode ii && op == Opcodes.BIPUSH) return ii.operand;
        }
        fail("No int return constant found");
        return -1;
    }
}
