import io.github.lijiahua1024.rotcennoc.kernel.patch.FmlBytecodeTransforms;
import io.github.lijiahua1024.rotcennoc.kernel.remap.ForgeModRemapper;
import io.github.lijiahua1024.rotcennoc.kernel.remap.MixinRemapper;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SyntheticLambdaResolver;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Standalone runner for Task 09 Item 4 minimal repros (4a MRJAR, 4b no-refmap parent-interface SRG,
 * 4c target descriptor whitespace, 4d Forge synthetic lambda resolution including real MC
 * MinecraftServer#lambda$reloadResources$25). Used by tools/verify_task09_repros.py against both
 * the normal kernel jar and single-fix bytecode-reverted kernel jars.
 */
public final class Item4ReproVerifier {
    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("Usage: Item4ReproVerifier <4a|4b|4c|4d|all> [cacheDir]");
            System.exit(2);
        }
        String mode = args[0];
        Path cacheDir = args.length >= 2 ? Path.of(args[1]) : null;
        Path tmp = Files.createTempDirectory("artynis-item4-repro-");
        try {
            switch (mode) {
                case "4a" -> verify4aMultiRelease(tmp);
                case "4b" -> verify4bNoRefmapParentInterface(tmp);
                case "4c" -> verify4cTargetWhitespace(tmp);
                case "4d" -> verify4dForgeLambda(tmp, cacheDir);
                case "all" -> {
                    verify4aMultiRelease(tmp);
                    verify4bNoRefmapParentInterface(tmp);
                    verify4cTargetWhitespace(tmp);
                    verify4dForgeLambda(tmp, cacheDir);
                }
                default -> throw new IllegalArgumentException("Unknown mode: " + mode);
            }
            System.out.println("PASS: " + mode);
        } finally {
            deleteRecursively(tmp);
        }
    }

    private static SrgToIntermediaryMapper createBaseMapper(Path dir) throws IOException {
        Path mojMap = dir.resolve("mojang.txt");
        Files.writeString(mojMap, """
                net.minecraft.world.entity.LivingEntity -> aab:
                net.minecraft.world.damagesource.DamageSource -> aac:
                net.minecraft.world.item.ItemStack -> aad:
                net.minecraft.world.level.block.Block -> aae:
                """, StandardCharsets.UTF_8);

        Path mcpZip = dir.resolve("mcp.zip");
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

        Path interJar = dir.resolve("inter.jar");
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

    private static void verify4aMultiRelease(Path tmp) throws IOException {
        Path d = Files.createDirectories(tmp.resolve("c4a"));
        SrgToIntermediaryMapper mapper = createBaseMapper(d);
        Remapper remapper = mapper.createRemapper();

        Path srcJar = d.resolve("mr-sample.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(srcJar))) {
            zos.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zos.write("Manifest-Version: 1.0\nMulti-Release: true\n".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("com/example/MrHelper.class"));
            zos.write(buildDummyClass("com/example/MrHelper", "net/minecraft/world/entity/LivingEntity"));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("META-INF/versions/17/com/example/MrHelper.class"));
            zos.write(buildDummyClass("com/example/MrHelper", "net/minecraft/world/item/ItemStack"));
            zos.closeEntry();
        }

        System.setProperty("artynis.remapped.dir", d.resolve("remapped").toString());
        ForgeModRemapper.RemapSummary sum = ForgeModRemapper.remapJar(
                srcJar, "0123456789abcdef0123456789abcdef", List.of(), "c4a-repro",
                mapper, remapper, new FmlBytecodeTransforms(),
                Map.of(), Map.of(), Map.of(), Item4ReproVerifier.class.getClassLoader()
        );
        try (ZipFile zf = new ZipFile(sum.remappedJarPath().toFile())) {
            if (zf.getEntry("com/example/MrHelper.class") == null) {
                throw new AssertionError("Missing base MRJAR class");
            }
            if (zf.getEntry("META-INF/versions/17/com/example/MrHelper.class") == null) {
                throw new AssertionError("Missing META-INF/versions/17/ MRJAR class");
            }
        }
        System.out.println("  [4a] Multi-Release JAR remapped cleanly with both base and META-INF/versions/17 entries");
    }

    private static void verify4bNoRefmapParentInterface(Path tmp) throws IOException {
        Path d = Files.createDirectories(tmp.resolve("c4b"));
        Path mojMap = d.resolve("mojang.txt");
        Files.writeString(mojMap, """
                net.minecraft.client.renderer.MultiBufferSource -> fjx:
                net.minecraft.client.renderer.MultiBufferSource$BufferSource -> fjx$a:
                net.minecraft.client.renderer.RenderType -> fkf:
                com.mojang.blaze3d.vertex.VertexConsumer -> ein:
                net.minecraft.util.FormattedCharSink -> aon:
                net.minecraft.network.chat.Style -> ts:
                net.minecraft.client.gui.Font$StringRenderOutput -> eov$b:
                """, StandardCharsets.UTF_8);

        Path mcpZip = d.resolve("mcp.zip");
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

        Path interJar = d.resolve("inter.jar");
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

        Path hierarchyJar = d.resolve("hierarchy.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(hierarchyJar))) {
            zos.putNextEntry(new ZipEntry("net/minecraft/client/renderer/MultiBufferSource$BufferSource.class"));
            zos.write(buildClassWithIfaces(
                    "net/minecraft/client/renderer/MultiBufferSource$BufferSource",
                    new String[]{"net/minecraft/client/renderer/MultiBufferSource"}));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("net/minecraft/client/gui/Font$StringRenderOutput.class"));
            zos.write(buildClassWithIfaces(
                    "net/minecraft/client/gui/Font$StringRenderOutput",
                    new String[]{"net/minecraft/util/FormattedCharSink"}));
            zos.closeEntry();
        }

        SrgToIntermediaryMapper mapper = new SrgToIntermediaryMapper();
        mapper.load(mojMap, mcpZip, interJar, hierarchyJar);
        MixinRemapper mr = new MixinRemapper(mapper, mapper.createRemapper());

        String r1 = mr.remapTargetString("m_6299_", List.of("net/minecraft/client/renderer/MultiBufferSource$BufferSource"));
        String r2 = mr.remapTargetString("m_6411_", List.of("net/minecraft/client/gui/Font$StringRenderOutput"));
        if (!"getBuffer".equals(r1)) {
            throw new AssertionError("Expected m_6299_ -> getBuffer, got: " + r1);
        }
        if (!"accept".equals(r2)) {
            throw new AssertionError("Expected m_6411_ -> accept, got: " + r2);
        }
        System.out.println("  [4b] No-refmap parent-interface SRG resolved: m_6299_->" + r1 + ", m_6411_->" + r2);
    }

    private static void verify4cTargetWhitespace(Path tmp) throws IOException {
        Path d = Files.createDirectories(tmp.resolve("c4c"));
        SrgToIntermediaryMapper mapper = createBaseMapper(d);
        MixinRemapper mr = new MixinRemapper(mapper, mapper.createRemapper());

        String r1 = mr.remapTargetString(
                "Lnet/minecraft/world/item/ItemStack;f_41589_: Lnet/minecraft/world/level/block/Block;",
                List.of()
        );
        String expected1 = "Lnet/minecraft/class_1799;field_8031:Lnet/minecraft/class_2248;";
        if (!expected1.equals(r1)) {
            throw new AssertionError("Expected " + expected1 + ", got: " + r1);
        }
        String r2 = mr.remapTargetString(
                "Lnet/minecraft/world/entity/LivingEntity; m_6475_ ( Lnet/minecraft/world/damagesource/DamageSource; F ) V",
                List.of()
        );
        String expected2 = "Lnet/minecraft/class_1309;method_6074(Lnet/minecraft/class_1282;F)V";
        if (!expected2.equals(r2)) {
            throw new AssertionError("Expected " + expected2 + ", got: " + r2);
        }

        // Also verify refmap-key whitespace normalization preserves refmapped Mojang @At(target)
        String refmapJson = "{\n"
                + "  \"mappings\": {\n"
                + "    \"com/example/WrapOpMixin\": {\n"
                + "      \"net/minecraft/world/entity/LivingEntity.actuallyHurt(Lnet/minecraft/world/damagesource/DamageSource;F)V\": "
                + "\"Lnet/minecraft/world/entity/LivingEntity;m_6475_(Lnet/minecraft/world/damagesource/DamageSource;F)V\"\n"
                + "    }\n"
                + "  }\n"
                + "}\n";
        MixinRemapper.RemappedRefmap rr = mr.remapRefmapJson(
                refmapJson,
                Map.of("com/example/WrapOpMixin", List.of("net/minecraft/world/entity/LivingEntity"))
        );
        ClassNode wrapCn = new ClassNode();
        wrapCn.version = Opcodes.V17;
        wrapCn.name = "com/example/WrapOpMixin";
        wrapCn.superName = "java/lang/Object";
        org.objectweb.asm.tree.AnnotationNode mixinAnn = new org.objectweb.asm.tree.AnnotationNode("Lorg/spongepowered/asm/mixin/Mixin;");
        mixinAnn.values = new ArrayList<>(List.of("value", new ArrayList<>(List.of(Type.getObjectType("net/minecraft/class_1309")))));
        wrapCn.invisibleAnnotations = new ArrayList<>(List.of(mixinAnn));
        MethodNode wm = new MethodNode(Opcodes.ACC_PRIVATE, "onHurt", "()V", null, null);
        org.objectweb.asm.tree.AnnotationNode atAnn = new org.objectweb.asm.tree.AnnotationNode("Lorg/spongepowered/asm/mixin/injection/At;");
        String spacedTarget = "net/minecraft/world/entity/LivingEntity.actuallyHurt (Lnet/minecraft/world/damagesource/DamageSource;F)V";
        atAnn.values = new ArrayList<>(List.of("value", "INVOKE", "target", spacedTarget));
        org.objectweb.asm.tree.AnnotationNode wrapAnn = new org.objectweb.asm.tree.AnnotationNode("Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;");
        wrapAnn.values = new ArrayList<>(List.of("method", new ArrayList<>(List.of("customMethod")), "at", new ArrayList<>(List.of(atAnn))));
        wm.visibleAnnotations = new ArrayList<>(List.of(wrapAnn));
        wrapCn.methods.add(wm);
        mr.remapMixinClass(
                wrapCn,
                List.of("net/minecraft/world/entity/LivingEntity"),
                Map.of(),
                rr.keysByMixinInternal().get("com/example/WrapOpMixin"),
                true
        );
        String expectedRefKey = "net/minecraft/world/entity/LivingEntity.actuallyHurt(Lnet/minecraft/world/damagesource/DamageSource;F)V";
        if (!expectedRefKey.equals(atAnn.values.get(3))) {
            throw new AssertionError("Expected refmapped spaced @At(target) canonicalized to " + expectedRefKey + ", got: " + atAnn.values.get(3));
        }
        System.out.println("  [4c] Whitespace targets and refmap key lookup verified cleanly: " + r1);
    }

    private static void verify4dForgeLambda(Path tmp, Path cacheDir) throws IOException {
        Path d = Files.createDirectories(tmp.resolve("c4d"));
        SrgToIntermediaryMapper mapper = createBaseMapper(d);
        Remapper remapper = mapper.createRemapper();

        Handle lmf = new Handle(
                Opcodes.H_INVOKESTATIC,
                "java/lang/invoke/LambdaMetafactory",
                "metafactory",
                "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;",
                false
        );

        ClassNode forgeCn = new ClassNode();
        forgeCn.version = Opcodes.V17;
        forgeCn.name = "net/minecraft/world/entity/LivingEntity";
        forgeCn.superName = "java/lang/Object";
        MethodNode srgEnclosing = new MethodNode(
                Opcodes.ACC_PUBLIC, "m_6469_", "(Lnet/minecraft/world/damagesource/DamageSource;F)Z", null, null
        );
        srgEnclosing.instructions.add(new InvokeDynamicInsnNode(
                "accept",
                "(Lnet/minecraft/world/entity/LivingEntity;)Ljava/util/function/Consumer;",
                lmf,
                Type.getMethodType("(Ljava/lang/Object;)V"),
                new Handle(Opcodes.H_INVOKESPECIAL, "net/minecraft/world/entity/LivingEntity",
                        "lambda$hurt$25", "(Lnet/minecraft/world/item/ItemStack;)V", false),
                Type.getMethodType("(Lnet/minecraft/world/item/ItemStack;)V")
        ));
        srgEnclosing.instructions.add(new InsnNode(Opcodes.ICONST_1));
        srgEnclosing.instructions.add(new InsnNode(Opcodes.IRETURN));
        forgeCn.methods.add(srgEnclosing);
        forgeCn.methods.add(new MethodNode(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC, "lambda$hurt$25",
                "(Lnet/minecraft/world/item/ItemStack;)V", null, null
        ));

        ClassNode interCn = new ClassNode();
        interCn.version = Opcodes.V17;
        interCn.name = "net/minecraft/class_1309";
        interCn.superName = "java/lang/Object";
        interCn.methods.add(new MethodNode(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC, "artynis$forge$lambda$actuallyHurt$0",
                "(Lnet/minecraft/class_1282;)V", null, null
        ));
        MethodNode interEnclosing = new MethodNode(
                Opcodes.ACC_PUBLIC, "method_5643", "(Lnet/minecraft/class_1282;F)Z", null, null
        );
        interEnclosing.instructions.add(new InvokeDynamicInsnNode(
                "accept",
                "(Lnet/minecraft/class_1309;)Ljava/util/function/Consumer;",
                lmf,
                Type.getMethodType("(Ljava/lang/Object;)V"),
                new Handle(Opcodes.H_INVOKESPECIAL, "net/minecraft/class_1309",
                        "method_99901", "(Lnet/minecraft/class_1799;)V", false),
                Type.getMethodType("(Lnet/minecraft/class_1799;)V")
        ));
        interEnclosing.instructions.add(new InsnNode(Opcodes.ICONST_1));
        interEnclosing.instructions.add(new InsnNode(Opcodes.IRETURN));
        interCn.methods.add(interEnclosing);
        interCn.methods.add(new MethodNode(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC, "method_99901",
                "(Lnet/minecraft/class_1799;)V", null, null
        ));

        SyntheticLambdaResolver resolver = new SyntheticLambdaResolver(
                mapper, remapper,
                moj -> "net/minecraft/world/entity/LivingEntity".equals(moj) ? forgeCn : null,
                inter -> "net/minecraft/class_1309".equals(inter) ? interCn : null
        );
        MixinRemapper mr = new MixinRemapper(mapper, remapper, resolver);

        String p1 = mr.remapTargetString(
                "lambda$actuallyHurt$0(Lnet/minecraft/world/damagesource/DamageSource;)V",
                List.of("net/minecraft/world/entity/LivingEntity")
        );
        if (!"artynis$forge$lambda$actuallyHurt$0(Lnet/minecraft/class_1282;)V".equals(p1)) {
            throw new AssertionError("Expected PatchEngine-prefixed lambda, got: " + p1);
        }
        String p2 = mr.remapTargetString("lambda$hurt$25", List.of("net/minecraft/world/entity/LivingEntity"));
        if (!"method_99901".equals(p2)) {
            throw new AssertionError("Expected vanilla Intermediary lambda method_99901, got: " + p2);
        }
        System.out.println("  [4d] Synthetic lambdas resolved: prefixed=" + p1 + ", vanilla=" + p2);

        // Also verify real MinecraftServer#lambda$reloadResources$25 when cacheDir is present
        if (cacheDir != null) {
            Path moj = cacheDir.resolve("forge-client/libraries/net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-mappings.txt");
            Path mcp = cacheDir.resolve("downloads/mcp_config-1.20.1-20230612.114412.zip");
            Path inter = cacheDir.resolve("downloads/intermediary-1.20.1-v2.jar");
            Path forgeCli = cacheDir.resolve("forge-client/libraries/net/minecraftforge/forge/1.20.1-47.4.32/forge-1.20.1-47.4.32-client.jar");
            Path vanillaSrg = cacheDir.resolve("forge-client/libraries/net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-srg.jar");
            if (Files.isRegularFile(moj) && Files.isRegularFile(mcp) && Files.isRegularFile(inter)
                    && Files.isRegularFile(forgeCli) && Files.isRegularFile(vanillaSrg)) {
                SrgToIntermediaryMapper realMapper = new SrgToIntermediaryMapper();
                realMapper.load(moj, mcp, inter, vanillaSrg);
                Remapper realRemapper = realMapper.createRemapper();
                // Remap vanilla SRG MinecraftServer -> Intermediary to emulate post-patch unpatched reloadResources
                byte[] vanillaMsSrg = readZipEntry(vanillaSrg, "net/minecraft/server/MinecraftServer.class");
                ClassNode realInterMs = realMapper.remapClassToNode(vanillaMsSrg, realRemapper);
                SyntheticLambdaResolver realResolver = SyntheticLambdaResolver.forRuntime(
                        realMapper, realRemapper, forgeCli, Map.of(),
                        dot -> {
                            if ("net.minecraft.server.MinecraftServer".equals(dot)) {
                                ClassWriter cw = new ClassWriter(0);
                                realInterMs.accept(cw);
                                return cw.toByteArray();
                            }
                            return null;
                        }
                );
                MixinRemapper realMr = new MixinRemapper(realMapper, realRemapper, realResolver);
                String resolvedReal = realMr.remapTargetString(
                        "lambda$reloadResources$25", List.of("net/minecraft/server/MinecraftServer")
                );
                if (!resolvedReal.startsWith("method_")) {
                    throw new AssertionError("Expected real MinecraftServer#lambda$reloadResources$25 -> method_*, got: " + resolvedReal);
                }
                System.out.println("  [4d-real] MinecraftServer#lambda$reloadResources$25 -> " + resolvedReal);
            }
        }
    }

    private static byte[] readZipEntry(Path jar, String entryName) throws IOException {
        try (ZipFile zf = new ZipFile(jar.toFile())) {
            ZipEntry ze = zf.getEntry(entryName);
            if (ze == null) throw new IOException("Missing entry " + entryName + " in " + jar);
            try (InputStream is = zf.getInputStream(ze)) {
                return is.readAllBytes();
            }
        }
    }

    private static byte[] buildDummyClass(String internalName, String fieldTypeInternal) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        cw.visitField(Opcodes.ACC_PUBLIC, "ref", "L" + fieldTypeInternal + ";", null, null).visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildClassWithIfaces(String internalName, String[] ifaces) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", ifaces);
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (var stream = Files.walk(root)) {
            stream.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                }
            });
        }
    }
}
