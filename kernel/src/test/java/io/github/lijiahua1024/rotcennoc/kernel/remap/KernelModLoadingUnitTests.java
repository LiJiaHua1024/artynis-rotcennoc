package io.github.lijiahua1024.rotcennoc.kernel.remap;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.lijiahua1024.rotcennoc.kernel.ArtynisMixinErrorHandler;
import io.github.lijiahua1024.rotcennoc.kernel.patch.AccessTransformerApplier;
import io.github.lijiahua1024.rotcennoc.kernel.patch.AccessTransformerParser;
import io.github.lijiahua1024.rotcennoc.kernel.patch.EventSubclassApplier;
import io.github.lijiahua1024.rotcennoc.kernel.patch.FmlBytecodeTransforms;
import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchManifest;
import net.minecraftforge.api.distmarker.Dist;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class KernelModLoadingUnitTests {

    private static SrgToIntermediaryMapper createSyntheticMapper(Path tempDir) throws IOException {
        Path mojMap = tempDir.resolve("mojang.txt");
        Files.writeString(mojMap, """
                net.minecraft.world.entity.LivingEntity -> aab:
                net.minecraft.world.damagesource.DamageSource -> aac:
                net.minecraft.world.item.ItemStack -> aad:
                net.minecraft.world.level.block.Block -> aae:
                """, StandardCharsets.UTF_8);

        Path mcpZip = tempDir.resolve("mcp.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(mcpZip))) {
            zos.putNextEntry(new ZipEntry("config/joined.tsrg"));
            zos.write("""
                    tsrg2 left right id
                    aab aab
                    \ta f_20898_ 0
                    \tb (Laac;F)V m_6475_ 0
                    \tc (Laac;F)Z m_6469_ 0
                    aad aad
                    \tx f_41589_ 0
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
                    \tm\t(Laac;F)V\tb\tmethod_6074
                    \tm\t(Laac;F)Z\tc\tmethod_5643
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

    @Test
    void testAccessTransformerParserAndWildcards(@TempDir Path tempDir) throws IOException {
        SrgToIntermediaryMapper mapper = createSyntheticMapper(tempDir);
        Remapper remapper = mapper.createRemapper();

        String cfg = """
                # sample mod AT
                public-f net.minecraft.world.entity.LivingEntity f_20898_ # lastHurt
                public net.minecraft.world.entity.LivingEntity m_6475_(Lnet/minecraft/world/damagesource/DamageSource;F)V
                public net.minecraft.world.item.ItemStack *
                protected net.minecraft.world.level.block.Block *()
                """;
        List<PatchManifest.AccessTransformerEntry> entries =
                AccessTransformerParser.parse(cfg, "testmod", mapper, remapper);
        assertEquals(4, entries.size());

        assertEquals("net/minecraft/class_1309", entries.get(0).interClass());
        assertEquals("field", entries.get(0).memberKind());
        assertEquals("field_6253", entries.get(0).interMember());
        assertEquals("public-f", entries.get(0).modifier());

        assertEquals("method", entries.get(1).memberKind());
        assertEquals("method_6074", entries.get(1).interMember());
        assertEquals("(Lnet/minecraft/class_1282;F)V", entries.get(1).descInter());

        assertEquals("field", entries.get(2).memberKind());
        assertEquals("*", entries.get(2).interMember());

        assertEquals("method", entries.get(3).memberKind());
        assertEquals("*", entries.get(3).interMember());

        // Apply wildcard field AT to synthetic ClassNode
        ClassNode cn = new ClassNode();
        cn.name = "net/minecraft/class_1799";
        cn.access = Opcodes.ACC_PUBLIC;
        cn.fields.add(new FieldNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL, "field_8031", "I", null, null));
        cn.fields.add(new FieldNode(Opcodes.ACC_PRIVATE, "other", "Z", null, null));
        assertTrue(AccessTransformerApplier.apply(cn, List.of(entries.get(2))));
        for (FieldNode fn : cn.fields) {
            assertTrue((fn.access & Opcodes.ACC_PUBLIC) != 0);
        }
    }

    @Test
    void testMixinRefmapAndAnnotationRemapping(@TempDir Path tempDir) throws IOException {
        SrgToIntermediaryMapper mapper = createSyntheticMapper(tempDir);
        Remapper remapper = mapper.createRemapper();
        MixinRemapper mr = new MixinRemapper(mapper, remapper);

        String rawRefmap = """
                {
                  "mappings": {
                    "com/example/MyMixin": {
                      "actuallyHurt": "Lnet/minecraft/world/entity/LivingEntity;m_6475_(Lnet/minecraft/world/damagesource/DamageSource;F)V",
                      "lastHurt": "f_20898_:F"
                    }
                  },
                  "data": {
                    "searge": {
                      "com/example/MyMixin": {
                        "actuallyHurt": "Lnet/minecraft/world/entity/LivingEntity;m_6475_(Lnet/minecraft/world/damagesource/DamageSource;F)V",
                        "lastHurt": "f_20898_:F",
                        "hurtCall": "Lnet/minecraft/world/entity/LivingEntity;m_6469_(Lnet/minecraft/world/damagesource/DamageSource;F)Z"
                      }
                    }
                  }
                }
                """;
        MixinRemapper.RemappedRefmap out = mr.remapRefmapJson(
                rawRefmap,
                Map.of("com/example/MyMixin", List.of("net/minecraft/world/entity/LivingEntity"))
        );
        JsonObject parsed = JsonParser.parseString(out.jsonText()).getAsJsonObject();
        JsonObject namedInter = parsed.getAsJsonObject("data")
                .getAsJsonObject("named:intermediary")
                .getAsJsonObject("com/example/MyMixin");
        assertEquals("Lnet/minecraft/class_1309;method_6074(Lnet/minecraft/class_1282;F)V",
                namedInter.get("actuallyHurt").getAsString());
        assertEquals("field_6253:F", namedInter.get("lastHurt").getAsString());
        assertEquals("Lnet/minecraft/class_1309;method_5643(Lnet/minecraft/class_1282;F)Z",
                namedInter.get("hurtCall").getAsString());

        // Cross-mod method target with remap=false and MC parameter type descriptor
        assertEquals("computeScore(Lnet/minecraft/class_1799;)I",
                mr.remapTargetString("computeScore(Lnet/minecraft/world/item/ItemStack;)I", List.of("com/other/Target")));
        // NEW constructor target
        assertEquals("(Lnet/minecraft/class_2248;)Lnet/minecraft/class_1799;",
                mr.remapTargetString("(Lnet/minecraft/world/level/block/Block;)Lnet/minecraft/world/item/ItemStack;", List.of()));
        // Bare SRG method & field
        assertEquals("method_6074", mr.remapTargetString("m_6475_", List.of("net/minecraft/world/entity/LivingEntity")));
        assertEquals("field_6253", mr.remapTargetString("f_20898_", List.of("net/minecraft/world/entity/LivingEntity")));

        // Build synthetic Mixin class with un-refmapped @Shadow f_20898_ and remap=false @Inject
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "com/example/UnrefmappedMixin", null, "java/lang/Object", null);
        AnnotationVisitor ma = cw.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);
        AnnotationVisitor valArr = ma.visitArray("value");
        valArr.visit(null, Type.getType("Lnet/minecraft/world/entity/LivingEntity;"));
        valArr.visitEnd();
        ma.visitEnd();

        FieldVisitor fv = cw.visitField(Opcodes.ACC_PRIVATE, "f_20898_", "F", null, null);
        fv.visitAnnotation("Lorg/spongepowered/asm/mixin/Shadow;", false).visitEnd();
        fv.visitEnd();

        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PRIVATE, "onHurt", "(Lnet/minecraft/world/damagesource/DamageSource;F)V", null, null);
        AnnotationVisitor inj = mv.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", false);
        AnnotationVisitor mArr = inj.visitArray("method");
        mArr.visit(null, "m_6475_(Lnet/minecraft/world/damagesource/DamageSource;F)V");
        mArr.visitEnd();
        inj.visit("remap", Boolean.FALSE);
        inj.visitEnd();
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitFieldInsn(Opcodes.GETFIELD, "com/example/UnrefmappedMixin", "f_20898_", "F");
        mv.visitInsn(Opcodes.POP);
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(1, 3);
        mv.visitEnd();
        cw.visitEnd();

        ClassNode rawNode = new ClassNode();
        new ClassReader(cw.toByteArray()).accept(rawNode, 0);
        List<String> origTargets = MixinRemapper.extractOriginalMixinTargets(rawNode);
        assertEquals(List.of("net/minecraft/world/entity/LivingEntity"), origTargets);

        ClassNode remapped = mapper.remapClassToNode(cw.toByteArray(), remapper);
        assertTrue(mr.remapMixinClass(remapped, origTargets, Map.of(), Set.of(), false));

        assertEquals("field_6253", remapped.fields.get(0).name);
        FieldInsnNode fin = null;
        for (var insn = remapped.methods.get(0).instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof FieldInsnNode f) fin = f;
        }
        assertNotNull(fin);
        assertEquals("field_6253", fin.name);
        @SuppressWarnings("unchecked")
        List<Object> injVals = remapped.methods.get(0).invisibleAnnotations.get(0).values;
        @SuppressWarnings("unchecked")
        List<String> remappedMethods = (List<String>) injVals.get(1);
        assertEquals(List.of("method_6074(Lnet/minecraft/class_1282;F)V"), remappedMethods);
    }

    @Test
    void testStringAndReflectionRewriting(@TempDir Path tempDir) throws IOException {
        SrgToIntermediaryMapper mapper = createSyntheticMapper(tempDir);
        Remapper remapper = mapper.createRemapper();
        ArtynisReflectionBridge.init(mapper);

        assertEquals("net.minecraft.class_1309", ArtynisReflectionBridge.remapClassName("net.minecraft.world.entity.LivingEntity"));
        assertEquals("net.minecraft.class_1309", ArtynisReflectionBridge.remapClassName("net.minecraft.class_1309"));
        assertEquals("field_6253", ArtynisReflectionBridge.remapFieldName(null, "f_20898_"));
        assertEquals("method_6074", ArtynisReflectionBridge.remapMethodNameSimple("m_6475_"));

        ClassNode cn = new ClassNode();
        cn.version = Opcodes.V17;
        cn.name = "com/example/Reflector";
        cn.superName = "java/lang/Object";
        MethodNode mn = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "probe", "()V", null, null);
        mn.instructions.add(new LdcInsnNode("net.minecraft.world.entity.LivingEntity"));
        mn.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Class", "forName", "(Ljava/lang/String;)Ljava/lang/Class;", false));
        mn.instructions.add(new LdcInsnNode("f_20898_"));
        mn.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/Class", "getDeclaredField", "(Ljava/lang/String;)Ljava/lang/reflect/Field;", false));
        mn.instructions.add(new org.objectweb.asm.tree.InsnNode(Opcodes.POP));
        mn.instructions.add(new org.objectweb.asm.tree.InsnNode(Opcodes.RETURN));
        cn.methods.add(mn);

        int strs = ForgeModRemapper.remapLdcStrings(cn, mapper, remapper, false);
        int refls = ForgeModRemapper.rewriteReflectionCalls(cn);
        assertEquals(2, strs);
        assertEquals(2, refls);

        List<String> ldcStrings = new ArrayList<>();
        List<String> bridgeCalls = new ArrayList<>();
        for (var insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof LdcInsnNode l && l.cst instanceof String s) ldcStrings.add(s);
            if (insn instanceof MethodInsnNode m && m.owner.endsWith("ArtynisReflectionBridge")) bridgeCalls.add(m.name);
        }
        assertEquals(List.of("net.minecraft.class_1309", "field_6253"), ldcStrings);
        assertEquals(List.of("remapClassName", "remapFieldName"), bridgeCalls);
    }

    @Test
    void testClassLoaderLeadingSlashResourceNormalizationAndRewriting() {
        assertEquals("assets/mod/shaders/opaque.vsh",
                ArtynisReflectionBridge.normalizeClassLoaderResourcePath("/assets/mod/shaders/opaque.vsh"));
        assertEquals("assets/mod/shaders/opaque.vsh",
                ArtynisReflectionBridge.normalizeClassLoaderResourcePath("///assets/mod/shaders/opaque.vsh"));
        assertEquals("assets/mod/shaders/opaque.vsh",
                ArtynisReflectionBridge.normalizeClassLoaderResourcePath("assets/mod/shaders/opaque.vsh"));
        assertEquals("", ArtynisReflectionBridge.normalizeClassLoaderResourcePath("/"));
        assertNull(ArtynisReflectionBridge.normalizeClassLoaderResourcePath(null));

        ClassNode cn = new ClassNode();
        cn.version = Opcodes.V17;
        cn.name = "com/example/ShaderLoader";
        cn.superName = "java/lang/Object";
        MethodNode mn = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "load", "(Ljava/lang/ClassLoader;Ljava/lang/String;)V", null, null);
        // 1. ClassLoader.getResourceAsStream
        mn.instructions.add(new org.objectweb.asm.tree.VarInsnNode(Opcodes.ALOAD, 0));
        mn.instructions.add(new org.objectweb.asm.tree.VarInsnNode(Opcodes.ALOAD, 1));
        mn.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/ClassLoader", "getResourceAsStream", "(Ljava/lang/String;)Ljava/io/InputStream;", false));
        mn.instructions.add(new org.objectweb.asm.tree.InsnNode(Opcodes.POP));
        // 2. ClassLoader.getResource
        mn.instructions.add(new org.objectweb.asm.tree.VarInsnNode(Opcodes.ALOAD, 0));
        mn.instructions.add(new org.objectweb.asm.tree.VarInsnNode(Opcodes.ALOAD, 1));
        mn.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/ClassLoader", "getResource", "(Ljava/lang/String;)Ljava/net/URL;", false));
        mn.instructions.add(new org.objectweb.asm.tree.InsnNode(Opcodes.POP));
        // 3. ClassLoader.getResources
        mn.instructions.add(new org.objectweb.asm.tree.VarInsnNode(Opcodes.ALOAD, 0));
        mn.instructions.add(new org.objectweb.asm.tree.VarInsnNode(Opcodes.ALOAD, 1));
        mn.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/ClassLoader", "getResources", "(Ljava/lang/String;)Ljava/util/Enumeration;", false));
        mn.instructions.add(new org.objectweb.asm.tree.InsnNode(Opcodes.POP));
        // 4. ClassLoader.resources
        mn.instructions.add(new org.objectweb.asm.tree.VarInsnNode(Opcodes.ALOAD, 0));
        mn.instructions.add(new org.objectweb.asm.tree.VarInsnNode(Opcodes.ALOAD, 1));
        mn.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/ClassLoader", "resources", "(Ljava/lang/String;)Ljava/util/stream/Stream;", false));
        mn.instructions.add(new org.objectweb.asm.tree.InsnNode(Opcodes.POP));
        // 5. ClassLoader.getSystemResourceAsStream
        mn.instructions.add(new org.objectweb.asm.tree.VarInsnNode(Opcodes.ALOAD, 1));
        mn.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/ClassLoader", "getSystemResourceAsStream", "(Ljava/lang/String;)Ljava/io/InputStream;", false));
        mn.instructions.add(new org.objectweb.asm.tree.InsnNode(Opcodes.POP));
        // 6. Control: Class.getResourceAsStream must NOT be rewritten
        mn.instructions.add(new LdcInsnNode(Type.getObjectType("com/example/ShaderLoader")));
        mn.instructions.add(new org.objectweb.asm.tree.VarInsnNode(Opcodes.ALOAD, 1));
        mn.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/Class", "getResourceAsStream", "(Ljava/lang/String;)Ljava/io/InputStream;", false));
        mn.instructions.add(new org.objectweb.asm.tree.InsnNode(Opcodes.POP));
        mn.instructions.add(new org.objectweb.asm.tree.InsnNode(Opcodes.RETURN));
        cn.methods.add(mn);

        int count = ForgeModRemapper.rewriteClassLoaderResourceCalls(cn);
        assertEquals(5, count, "Exactly 5 ClassLoader.getResource*/resources calls must be rewritten (excluding Class.getResourceAsStream)");

        int bridgeCallsFound = 0;
        for (var insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode m
                    && m.owner.endsWith("ArtynisReflectionBridge")
                    && "normalizeClassLoaderResourcePath".equals(m.name)) {
                bridgeCallsFound++;
            }
        }
        assertEquals(5, bridgeCallsFound);
    }

    @Test
    void testMixinErrorClassificationConflictVsOther() {
        Set<String> activeConflicts = Set.of(
                "net/minecraft/class_3225#method_14266(Lnet/minecraft/class_2338;)Z"
        );

        var conflictCls = ArtynisMixinErrorHandler.classifyFailure(
                "net.minecraft.class_3225",
                "@Inject target INVOKE not found in net/minecraft/class_3225::method_14266(Lnet/minecraft/class_2338;)Z",
                activeConflicts
        );
        assertEquals(ArtynisMixinErrorHandler.CATEGORY_CONFLICT_METHOD, conflictCls.category());
        assertEquals("net/minecraft/class_3225#method_14266(Lnet/minecraft/class_2338;)Z", conflictCls.matchedConflict());

        var otherCls = ArtynisMixinErrorHandler.classifyFailure(
                "net.minecraft.class_1309",
                "Could not locate target method 'nonExistentMethod()V' in net/minecraft/class_1309",
                activeConflicts
        );
        assertEquals(ArtynisMixinErrorHandler.CATEGORY_OTHER, otherCls.category());
        assertEquals("", otherCls.matchedConflict());

        var missingTargetClass = ArtynisMixinErrorHandler.classifyFailure(
                "net.minecraft.DoesNotExist",
                "Target class 'net.minecraft.DoesNotExist' could not be found",
                activeConflicts
        );
        assertEquals(ArtynisMixinErrorHandler.CATEGORY_OTHER, missingTargetClass.category());
    }

    @Test
    void testEventSubclassApplierHandlesGenericEventHierarchy() {
        ClassNode attachCap = new ClassNode();
        attachCap.version = Opcodes.V17;
        attachCap.access = Opcodes.ACC_PUBLIC;
        attachCap.name = "net/minecraftforge/event/AttachCapabilitiesEvent";
        attachCap.superName = EventSubclassApplier.GENERIC_EVENT_INTERNAL;
        attachCap.methods.add(new MethodNode(
                Opcodes.ACC_PUBLIC, "<init>", "(Ljava/lang/Class;Ljava/lang/Object;)V", null, null
        ));

        assertTrue(EventSubclassApplier.transform(attachCap, Map.of()));
        boolean hasNoArgCtor = attachCap.methods.stream()
                .anyMatch(m -> "<init>".equals(m.name) && "()V".equals(m.desc) && (m.access & Opcodes.ACC_PUBLIC) != 0);
        boolean hasGetListenerList = attachCap.methods.stream()
                .anyMatch(m -> "getListenerList".equals(m.name) && "()Lnet/minecraftforge/eventbus/ListenerList;".equals(m.desc));
        assertTrue(hasNoArgCtor, "Expected public no-arg constructor on GenericEvent subclass");
        assertTrue(hasGetListenerList, "Expected getListenerList() on GenericEvent subclass");
    }

    @Test
    void testMixinErrorHandlerBytecodeFallbackForInjectionError() {
        ClassNode mixinCn = new ClassNode();
        mixinCn.version = Opcodes.V17;
        mixinCn.name = "com/example/ConflictMixin";
        MethodNode cb = new MethodNode(
                Opcodes.ACC_PRIVATE, "artynis$conflictTarget",
                "(Lnet/minecraft/class_2338;Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable;)V",
                null, null
        );
        org.objectweb.asm.tree.AnnotationNode inj = new org.objectweb.asm.tree.AnnotationNode("Lorg/spongepowered/asm/mixin/injection/Inject;");
        inj.values = List.of("method", List.of("method_14266(Lnet/minecraft/class_2338;)Z"));
        cb.invisibleAnnotations = List.of(inj);
        mixinCn.methods.add(cb);

        Set<String> conflicts = Set.of("net/minecraft/class_3225#method_14266(Lnet/minecraft/class_2338;)Z");

        // Ensure Sponge Mixin InjectionError callback name is NOT misidentified as a target method
        var textOnly = ArtynisMixinErrorHandler.classifyFailure(
                "net.minecraft.class_3225",
                "Critical injection failure: Callback method artynis$conflictTarget(Lnet/minecraft/class_2338;Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable;)V in err_conflict_mixin.mixins.json:ConflictMethodTargetMixin from mod artynis_err_conflict_mixin failed injection check, (0/1) succeeded.",
                conflicts
        );
        assertEquals(ArtynisMixinErrorHandler.CATEGORY_OTHER, textOnly.category());
        assertEquals("", textOnly.targetMethodHint());

        var cls = ArtynisMixinErrorHandler.classifyFromMixinClassNode(
                "net.minecraft.class_3225", mixinCn,
                "artynis$conflictTarget",
                "(Lnet/minecraft/class_2338;Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable;)V",
                Map.of(), conflicts
        );
        assertNotNull(cls);
        assertEquals(ArtynisMixinErrorHandler.CATEGORY_CONFLICT_METHOD, cls.category());
        assertEquals("net/minecraft/class_3225#method_14266(Lnet/minecraft/class_2338;)Z", cls.matchedConflict());
    }

    @Test
    void testMultiReleaseJarPreservesVersionedClassPaths(@TempDir Path tempDir) throws IOException {
        SrgToIntermediaryMapper mapper = createSyntheticMapper(tempDir);
        Remapper remapper = mapper.createRemapper();

        Path srcJar = tempDir.resolve("mr-sample.jar");
        byte[] baseCls = buildDummyClassReferencing("com/example/MrHelper", "net/minecraft/world/entity/LivingEntity");
        byte[] v17Cls = buildDummyClassReferencing("com/example/MrHelper", "net/minecraft/world/item/ItemStack");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(srcJar))) {
            zos.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zos.write("Manifest-Version: 1.0\nMulti-Release: true\n".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("com/example/MrHelper.class"));
            zos.write(baseCls);
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("META-INF/versions/17/com/example/MrHelper.class"));
            zos.write(v17Cls);
            zos.closeEntry();
        }

        String prevRemappedDir = System.getProperty("artynis.remapped.dir");
        System.setProperty("artynis.remapped.dir", tempDir.resolve("remapped").toString());
        try {
            ForgeModRemapper.RemapSummary sum = ForgeModRemapper.remapJar(
                    srcJar,
                    "0123456789abcdef0123456789abcdef",
                    List.of(),
                    "mr-repro",
                    mapper,
                    remapper,
                    new FmlBytecodeTransforms(),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    KernelModLoadingUnitTests.class.getClassLoader()
            );
            try (ZipFile zf = new ZipFile(sum.remappedJarPath().toFile())) {
                assertNotNull(zf.getEntry("com/example/MrHelper.class"), "Base MRJAR class missing");
                assertNotNull(zf.getEntry("META-INF/versions/17/com/example/MrHelper.class"),
                        "Versioned MRJAR class missing");
            }
        } finally {
            if (prevRemappedDir == null) System.clearProperty("artynis.remapped.dir");
            else System.setProperty("artynis.remapped.dir", prevRemappedDir);
        }
    }

    @Test
    void testNoRefmapMixinResolvesParentInterfaceSrgMethods(@TempDir Path tempDir) throws IOException {
        Path mojMap = tempDir.resolve("mojang-iface.txt");
        Files.writeString(mojMap, """
                net.minecraft.client.renderer.MultiBufferSource -> fjx:
                net.minecraft.client.renderer.MultiBufferSource$BufferSource -> fjx$a:
                net.minecraft.client.renderer.RenderType -> fkf:
                com.mojang.blaze3d.vertex.VertexConsumer -> ein:
                net.minecraft.util.FormattedCharSink -> aon:
                net.minecraft.network.chat.Style -> ts:
                net.minecraft.client.gui.Font$StringRenderOutput -> eov$b:
                """, StandardCharsets.UTF_8);

        Path mcpZip = tempDir.resolve("mcp-iface.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(mcpZip))) {
            zos.putNextEntry(new ZipEntry("config/joined.tsrg"));
            zos.write("""
                    tsrg2 left right id
                    fjx fjx
                    \tgetBuffer (Lfkf;)Lein; m_6299_ 6299
                    aon aon
                    \taccept (ILts;I)Z m_6411_ 6411
                    """.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        // Neither getBuffer nor accept appears in mappings.tiny (both are unobfuscated in Intermediary)
        Path interJar = tempDir.resolve("inter-iface.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(interJar))) {
            zos.putNextEntry(new ZipEntry("mappings/mappings.tiny"));
            zos.write("""
                    tiny\t2\t0\tofficial\tintermediary
                    c\tfjx\tnet/minecraft/class_4597
                    c\tfjx$a\tnet/minecraft/class_4597$class_4598
                    c\tfkf\tnet/minecraft/class_1921
                    c\tein\tnet/minecraft/class_4588
                    c\taon\tnet/minecraft/class_5224
                    c\tts\tnet/minecraft/class_2583
                    c\teov$b\tnet/minecraft/class_327$class_5232
                    """.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        Path hierarchyJar = tempDir.resolve("hierarchy.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(hierarchyJar))) {
            zos.putNextEntry(new ZipEntry("net/minecraft/client/renderer/MultiBufferSource$BufferSource.class"));
            zos.write(buildClassWithInterfaces(
                    "net/minecraft/client/renderer/MultiBufferSource$BufferSource",
                    "java/lang/Object",
                    new String[]{"net/minecraft/client/renderer/MultiBufferSource"}
            ));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("net/minecraft/client/gui/Font$StringRenderOutput.class"));
            zos.write(buildClassWithInterfaces(
                    "net/minecraft/client/gui/Font$StringRenderOutput",
                    "java/lang/Object",
                    new String[]{"net/minecraft/util/FormattedCharSink"}
            ));
            zos.closeEntry();
        }

        SrgToIntermediaryMapper mapper = new SrgToIntermediaryMapper();
        mapper.load(mojMap, mcpZip, interJar, hierarchyJar);
        Remapper remapper = mapper.createRemapper();
        MixinRemapper mr = new MixinRemapper(mapper, remapper);

        assertEquals("getBuffer", mr.remapTargetString(
                "m_6299_", List.of("net/minecraft/client/renderer/MultiBufferSource$BufferSource")));
        assertEquals("accept", mr.remapTargetString(
                "m_6411_", List.of("net/minecraft/client/gui/Font$StringRenderOutput")));
    }

    @Test
    void testMixinTargetDescriptorWithWhitespace(@TempDir Path tempDir) throws IOException {
        SrgToIntermediaryMapper mapper = createSyntheticMapper(tempDir);
        Remapper remapper = mapper.createRemapper();
        MixinRemapper mr = new MixinRemapper(mapper, remapper);

        assertEquals(
                "Lnet/minecraft/class_1799;field_8031:Lnet/minecraft/class_2248;",
                mr.remapTargetString("Lnet/minecraft/world/item/ItemStack;f_41589_: Lnet/minecraft/world/level/block/Block;", List.of())
        );
        assertEquals(
                "Lnet/minecraft/class_1309;method_6074(Lnet/minecraft/class_1282;F)V",
                mr.remapTargetString("Lnet/minecraft/world/entity/LivingEntity; m_6475_ ( Lnet/minecraft/world/damagesource/DamageSource; F ) V", List.of())
        );
        assertEquals(
                "field_8031:Lnet/minecraft/class_2248;",
                mr.remapTargetString("f_41589_ : Lnet/minecraft/world/level/block/Block;", List.of("net/minecraft/world/item/ItemStack"))
        );

        // Whitespace in a refmapped @At(target) must still match the whitespace-stripped refmap key
        // instead of falling through and corrupting a Mojang method name.
        String refmapJson = """
                {
                  "mappings": {
                    "com/example/WrapOpMixin": {
                      "net/minecraft/world/entity/LivingEntity.actuallyHurt(Lnet/minecraft/world/damagesource/DamageSource;F)V": "Lnet/minecraft/world/entity/LivingEntity;m_6475_(Lnet/minecraft/world/damagesource/DamageSource;F)V"
                    }
                  }
                }
                """;
        MixinRemapper.RemappedRefmap remappedRefmap = mr.remapRefmapJson(
                refmapJson,
                Map.of("com/example/WrapOpMixin", List.of("net/minecraft/world/entity/LivingEntity"))
        );
        assertTrue(remappedRefmap.jsonText().contains("Lnet/minecraft/class_1309;method_6074(Lnet/minecraft/class_1282;F)V"));

        ClassNode wrapCn = new ClassNode();
        wrapCn.version = Opcodes.V17;
        wrapCn.name = "com/example/WrapOpMixin";
        wrapCn.superName = "java/lang/Object";
        org.objectweb.asm.tree.AnnotationNode mixinAnn = new org.objectweb.asm.tree.AnnotationNode("Lorg/spongepowered/asm/mixin/Mixin;");
        mixinAnn.values = new ArrayList<>(List.of("value", new ArrayList<>(List.of(Type.getObjectType("net/minecraft/class_1309")))));
        wrapCn.invisibleAnnotations = new ArrayList<>(List.of(mixinAnn));
        MethodNode wrapMethod = new MethodNode(Opcodes.ACC_PRIVATE, "onHurt", "()V", null, null);
        org.objectweb.asm.tree.AnnotationNode atAnn = new org.objectweb.asm.tree.AnnotationNode("Lorg/spongepowered/asm/mixin/injection/At;");
        String spacedMojangTarget = "net/minecraft/world/entity/LivingEntity.actuallyHurt (Lnet/minecraft/world/damagesource/DamageSource;F)V";
        atAnn.values = new ArrayList<>(List.of("value", "INVOKE", "target", spacedMojangTarget));
        org.objectweb.asm.tree.AnnotationNode wrapAnn = new org.objectweb.asm.tree.AnnotationNode("Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;");
        wrapAnn.values = new ArrayList<>(List.of("method", new ArrayList<>(List.of("customMethod")), "at", new ArrayList<>(List.of(atAnn))));
        wrapMethod.visibleAnnotations = new ArrayList<>(List.of(wrapAnn));
        wrapCn.methods.add(wrapMethod);

        mr.remapMixinClass(
                wrapCn,
                List.of("net/minecraft/world/entity/LivingEntity"),
                Map.of(),
                remappedRefmap.keysByMixinInternal().get("com/example/WrapOpMixin"),
                true
        );
        String expectedRefKey = "net/minecraft/world/entity/LivingEntity.actuallyHurt(Lnet/minecraft/world/damagesource/DamageSource;F)V";
        assertEquals(expectedRefKey, atAnn.values.get(3),
                "Refmapped @At(target) with whitespace must be canonicalized to the exact refmap key");
        JsonObject wrapRefmap = JsonParser.parseString(remappedRefmap.jsonText()).getAsJsonObject()
                .getAsJsonObject("data").getAsJsonObject("named:intermediary")
                .getAsJsonObject("com/example/WrapOpMixin");
        assertEquals("Lnet/minecraft/class_1309;method_6074(Lnet/minecraft/class_1282;F)V",
                wrapRefmap.get(expectedRefKey).getAsString());
    }

    @Test
    void testForgeSyntheticLambdaTargetResolution(@TempDir Path tempDir) throws IOException {
        SrgToIntermediaryMapper mapper = createSyntheticMapper(tempDir);
        Remapper remapper = mapper.createRemapper();

        // Case A: PatchEngine-replaced method copied lambda under artynis$forge$lambda$...
        ClassNode livingInter = new ClassNode();
        livingInter.version = Opcodes.V17;
        livingInter.name = "net/minecraft/class_1309";
        livingInter.superName = "java/lang/Object";
        livingInter.methods.add(new MethodNode(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC,
                "artynis$forge$lambda$actuallyHurt$0",
                "(Lnet/minecraft/class_1282;)V",
                null, null
        ));

        // Case B: Unpatched vanilla method stays Intermediary (method_6074 -> method_99901),
        // while Forge SRG compiled the same lambda as lambda$reloadLike$25.
        Handle lmf = new Handle(
                Opcodes.H_INVOKESTATIC,
                "java/lang/invoke/LambdaMetafactory",
                "metafactory",
                "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;",
                false
        );

        ClassNode itemForgeSrg = new ClassNode();
        itemForgeSrg.version = Opcodes.V17;
        itemForgeSrg.name = "net/minecraft/world/entity/LivingEntity";
        itemForgeSrg.superName = "java/lang/Object";
        MethodNode srgEnclosing = new MethodNode(
                Opcodes.ACC_PUBLIC, "m_6469_", "(Lnet/minecraft/world/damagesource/DamageSource;F)Z", null, null
        );
        srgEnclosing.instructions.add(new org.objectweb.asm.tree.InvokeDynamicInsnNode(
                "accept",
                "(Lnet/minecraft/world/entity/LivingEntity;)Ljava/util/function/Consumer;",
                lmf,
                Type.getMethodType("(Ljava/lang/Object;)V"),
                new Handle(Opcodes.H_INVOKESPECIAL, "net/minecraft/world/entity/LivingEntity",
                        "lambda$hurt$25", "(Lnet/minecraft/world/item/ItemStack;)V", false),
                Type.getMethodType("(Lnet/minecraft/world/item/ItemStack;)V")
        ));
        srgEnclosing.instructions.add(new org.objectweb.asm.tree.InsnNode(Opcodes.ICONST_1));
        srgEnclosing.instructions.add(new org.objectweb.asm.tree.InsnNode(Opcodes.IRETURN));
        itemForgeSrg.methods.add(srgEnclosing);
        itemForgeSrg.methods.add(new MethodNode(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC,
                "lambda$hurt$25", "(Lnet/minecraft/world/item/ItemStack;)V", null, null
        ));

        MethodNode interEnclosing = new MethodNode(
                Opcodes.ACC_PUBLIC, "method_5643", "(Lnet/minecraft/class_1282;F)Z", null, null
        );
        interEnclosing.instructions.add(new org.objectweb.asm.tree.InvokeDynamicInsnNode(
                "accept",
                "(Lnet/minecraft/class_1309;)Ljava/util/function/Consumer;",
                lmf,
                Type.getMethodType("(Ljava/lang/Object;)V"),
                new Handle(Opcodes.H_INVOKESPECIAL, "net/minecraft/class_1309",
                        "method_99901", "(Lnet/minecraft/class_1799;)V", false),
                Type.getMethodType("(Lnet/minecraft/class_1799;)V")
        ));
        interEnclosing.instructions.add(new org.objectweb.asm.tree.InsnNode(Opcodes.ICONST_1));
        interEnclosing.instructions.add(new org.objectweb.asm.tree.InsnNode(Opcodes.IRETURN));
        livingInter.methods.add(interEnclosing);
        livingInter.methods.add(new MethodNode(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC,
                "method_99901", "(Lnet/minecraft/class_1799;)V", null, null
        ));

        SyntheticLambdaResolver resolver = new SyntheticLambdaResolver(
                mapper,
                remapper,
                moj -> "net/minecraft/world/entity/LivingEntity".equals(moj) ? itemForgeSrg : null,
                inter -> "net/minecraft/class_1309".equals(inter) ? livingInter : null
        );
        MixinRemapper mr = new MixinRemapper(mapper, remapper, resolver);

        assertEquals(
                "artynis$forge$lambda$actuallyHurt$0(Lnet/minecraft/class_1282;)V",
                mr.remapTargetString(
                        "lambda$actuallyHurt$0(Lnet/minecraft/world/damagesource/DamageSource;)V",
                        List.of("net/minecraft/world/entity/LivingEntity")
                )
        );
        assertEquals(
                "method_99901",
                mr.remapTargetString(
                        "lambda$hurt$25",
                        List.of("net/minecraft/world/entity/LivingEntity")
                )
        );
        assertEquals(
                "Lnet/minecraft/class_1309;method_99901(Lnet/minecraft/class_1799;)V",
                mr.remapTargetString(
                        "Lnet/minecraft/world/entity/LivingEntity;lambda$hurt$25(Lnet/minecraft/world/item/ItemStack;)V",
                        List.of()
                )
        );
    }

    @Test
    void testRuntimeDistCleanerStripsClientOnlyMethodsOnDedicatedServer(@TempDir Path tempDir) throws IOException {
        SrgToIntermediaryMapper mapper = createSyntheticMapper(tempDir);
        Remapper remapper = mapper.createRemapper();

        // Common packet class with an @OnlyIn(Dist.CLIENT) handler method
        ClassWriter pktCw = new ClassWriter(0);
        pktCw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "com/example/CommonPacket", null, "java/lang/Object", null);
        MethodVisitor h = pktCw.visitMethod(Opcodes.ACC_PUBLIC, "handle", "()V", null, null);
        h.visitCode();
        h.visitMethodInsn(Opcodes.INVOKESTATIC, "com/example/CommonPacket", "handleClient", "()V", false);
        h.visitInsn(Opcodes.RETURN);
        h.visitMaxs(0, 1);
        h.visitEnd();
        MethodVisitor hc = pktCw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "handleClient", "()V", null, null);
        AnnotationVisitor onlyInClient = hc.visitAnnotation("Lnet/minecraftforge/api/distmarker/OnlyIn;", true);
        onlyInClient.visitEnum("value", "Lnet/minecraftforge/api/distmarker/Dist;", "CLIENT");
        onlyInClient.visitEnd();
        hc.visitCode();
        hc.visitInsn(Opcodes.RETURN);
        hc.visitMaxs(0, 0);
        hc.visitEnd();
        pktCw.visitEnd();

        // Class-level @OnlyIn(Dist.CLIENT) helper class must not abort jar remapping on DEDICATED_SERVER
        ClassWriter cliCw = new ClassWriter(0);
        cliCw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "com/example/ClientOnlyScreen", null, "java/lang/Object", null);
        AnnotationVisitor clsOnlyIn = cliCw.visitAnnotation("Lnet/minecraftforge/api/distmarker/OnlyIn;", true);
        clsOnlyIn.visitEnum("value", "Lnet/minecraftforge/api/distmarker/Dist;", "CLIENT");
        clsOnlyIn.visitEnd();
        cliCw.visitEnd();

        Path srcJar = tempDir.resolve("dist-sample.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(srcJar))) {
            zos.putNextEntry(new ZipEntry("com/example/CommonPacket.class"));
            zos.write(pktCw.toByteArray());
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("com/example/ClientOnlyScreen.class"));
            zos.write(cliCw.toByteArray());
            zos.closeEntry();
        }

        String prevRemappedDir = System.getProperty("artynis.remapped.dir");
        System.setProperty("artynis.remapped.dir", tempDir.resolve("remapped").toString());
        try {
            ForgeModRemapper.RemapSummary srvSum = ForgeModRemapper.remapJar(
                    srcJar, "abcdef0123456789abcdef0123456789", List.of(), "dist-repro",
                    mapper, remapper, new FmlBytecodeTransforms(),
                    Map.of(), Map.of(), Map.of(),
                    KernelModLoadingUnitTests.class.getClassLoader(), null, Dist.DEDICATED_SERVER
            );
            try (ZipFile zf = new ZipFile(srvSum.remappedJarPath().toFile())) {
                assertNotNull(zf.getEntry("com/example/ClientOnlyScreen.class"));
                ClassNode srvPkt = new ClassNode();
                new ClassReader(zf.getInputStream(zf.getEntry("com/example/CommonPacket.class"))).accept(srvPkt, 0);
                assertTrue(srvPkt.methods.stream().anyMatch(m -> "handle".equals(m.name)));
                assertFalse(srvPkt.methods.stream().anyMatch(m -> "handleClient".equals(m.name)),
                        "@OnlyIn(Dist.CLIENT) method must be stripped on DEDICATED_SERVER");
            }

            ForgeModRemapper.RemapSummary cliSum = ForgeModRemapper.remapJar(
                    srcJar, "abcdef0123456789abcdef0123456789", List.of(), "dist-repro",
                    mapper, remapper, new FmlBytecodeTransforms(),
                    Map.of(), Map.of(), Map.of(),
                    KernelModLoadingUnitTests.class.getClassLoader(), null, Dist.CLIENT
            );
            try (ZipFile zf = new ZipFile(cliSum.remappedJarPath().toFile())) {
                ClassNode cliPkt = new ClassNode();
                new ClassReader(zf.getInputStream(zf.getEntry("com/example/CommonPacket.class"))).accept(cliPkt, 0);
                assertTrue(cliPkt.methods.stream().anyMatch(m -> "handleClient".equals(m.name)),
                        "@OnlyIn(Dist.CLIENT) method must be preserved on CLIENT");
            }
        } finally {
            if (prevRemappedDir == null) System.clearProperty("artynis.remapped.dir");
            else System.setProperty("artynis.remapped.dir", prevRemappedDir);
        }
    }

    private static byte[] buildDummyClassReferencing(String internalName, String fieldTypeInternal) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        cw.visitField(Opcodes.ACC_PUBLIC, "ref", "L" + fieldTypeInternal + ";", null, null).visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildClassWithInterfaces(String internalName, String superName, String[] interfaces) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, superName, interfaces);
        cw.visitEnd();
        return cw.toByteArray();
    }
}
