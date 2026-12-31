import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Builds synthetic Forge, Fabric, and compat jars at CI test time for Task 33 interplay verification.
 * Zero prebuilt binary jars in repository, zero third-party mod IDs or class names.
 */
public final class Task33InterplayJarBuilder {
    public static void main(String[] args) throws Exception {
        Path outDir = Path.of(args[0]);
        Path forgeUniversalJar = Path.of(args[1]);
        Files.createDirectories(outDir);

        buildDefect1ConnectorJars(outDir);
        buildDefect2D28Jars(outDir, forgeUniversalJar);
        buildDefect4CompatJars(outDir);
        buildDefect5CoreModAndAtJars(outDir);
        buildCleanD32RecipeJars(outDir);
    }

    private static void buildDefect1ConnectorJars(Path outDir) throws Exception {
        Map<String, byte[]> fabShadow = new LinkedHashMap<>();
        fabShadow.put("fabric.mod.json",
                "{\"schemaVersion\":1,\"id\":\"t33_interplay_d1_fabshadow\",\"version\":\"1.0.0\",\"mixins\":[\"shared.mixins.json\"]}".getBytes(StandardCharsets.UTF_8));
        fabShadow.put("shared.mixins.json",
                "{\"required\":true,\"minVersion\":\"0.8\",\"package\":\"t33.interplay.d1fab.mixin\",\"mixins\":[]}".getBytes(StandardCharsets.UTF_8));
        writeJar(outDir.resolve("t33_interplay_d1_fabshadow.jar"), Map.of(), fabShadow);

        Map<String, byte[]> forgeConn = new LinkedHashMap<>();
        forgeConn.put("META-INF/mods.toml", modsToml("t33_interplay_d1_connmod", "1.0.0").getBytes(StandardCharsets.UTF_8));
        forgeConn.put("shared.mixins.json",
                "{\"required\":true,\"minVersion\":\"0.8\",\"package\":\"t33.interplay.d1conn.mixin\",\"refmap\":\"refmap.json\",\"mixins\":[\"ConnServerMixin\"]}".getBytes(StandardCharsets.UTF_8));
        forgeConn.put("refmap.json",
                "{\"mappings\":{\"t33/interplay/d1conn/mixin/ConnServerMixin\":{\"runServer\":\"Lnet/minecraft/server/MinecraftServer;m_130011_()V\"}}}".getBytes(StandardCharsets.UTF_8));
        forgeConn.put("t33/interplay/d1conn/ConnModInit.class",
                buildSimpleForgeModClass("t33/interplay/d1conn/ConnModInit", "t33_interplay_d1_connmod", "[T33Interplay-D1-ModInit] loaded=true"));
        forgeConn.put("t33/interplay/d1conn/ConnLoader.class",
                buildConnectorClass("t33/interplay/d1conn/ConnLoader", "shared.mixins.json"));
        forgeConn.put("t33/interplay/d1conn/mixin/ConnServerMixin.class",
                buildServerRunMixin("t33/interplay/d1conn/mixin/ConnServerMixin", "runServer", true, "[T33Interplay-D1-ConnMixin] hit=true"));
        writeJar(outDir.resolve("t33_interplay_d1_connmod.jar"),
                Map.of("MixinConnector", "t33.interplay.d1conn.ConnLoader"), forgeConn);
    }

    private static void buildDefect2D28Jars(Path outDir, Path forgeUniversalJar) throws Exception {
        String targetForgeInternal = "net/minecraftforge/common/ForgeI18n";
        byte[] origBytes;
        try (ZipFile zf = new ZipFile(forgeUniversalJar.toFile())) {
            ZipEntry ze = zf.getEntry(targetForgeInternal + ".class");
            if (ze == null) throw new IllegalStateException("Missing ForgeI18n in " + forgeUniversalJar);
            try (InputStream is = zf.getInputStream(ze)) {
                origBytes = is.readAllBytes();
            }
        }

        byte[] fabAClass = augmentForgeI18nVariantA(origBytes);
        byte[] fabBClass = augmentForgeI18nVariantB(origBytes);

        Map<String, byte[]> fabA = new LinkedHashMap<>();
        fabA.put("fabric.mod.json",
                "{\"schemaVersion\":1,\"id\":\"t33_interplay_d2_faba\",\"version\":\"1.0.0\",\"entrypoints\":{\"main\":[\"t33.interplay.d2a.FabAEntry\"]}}".getBytes(StandardCharsets.UTF_8));
        fabA.put(targetForgeInternal + ".class", fabAClass);
        fabA.put("t33/interplay/d2a/FabAEntry.class",
                buildD28Entry("t33/interplay/d2a/FabAEntry", targetForgeInternal, "t33InterplayFabARead", "[T33Interplay-D2-FabA] "));
        writeJar(outDir.resolve("t33_interplay_d2_faba.jar"), Map.of(), fabA);

        Map<String, byte[]> fabB = new LinkedHashMap<>();
        fabB.put("fabric.mod.json",
                "{\"schemaVersion\":1,\"id\":\"t33_interplay_d2_fabb\",\"version\":\"1.0.0\",\"entrypoints\":{\"main\":[\"t33.interplay.d2b.FabBEntry\"]}}".getBytes(StandardCharsets.UTF_8));
        fabB.put(targetForgeInternal + ".class", fabBClass);
        fabB.put("t33/interplay/d2b/FabBEntry.class",
                buildD28Entry("t33/interplay/d2b/FabBEntry", targetForgeInternal, "t33InterplayFabBRead", "[T33Interplay-D2-FabB] "));
        writeJar(outDir.resolve("t33_interplay_d2_fabb.jar"), Map.of(), fabB);
    }

    private static void buildDefect4CompatJars(Path outDir) throws Exception {
        Map<String, byte[]> fabShared = new LinkedHashMap<>();
        fabShared.put("fabric.mod.json",
                ("{\"schemaVersion\":1,\"id\":\"t33_interplay_sharedid\",\"version\":\"1.0.0\","
                        + "\"provides\":[\"t33_interplay_alias_api\"]}").getBytes(StandardCharsets.UTF_8));
        writeJar(outDir.resolve("t33_interplay_d4_fab_shared.jar"), Map.of(), fabShared);

        Map<String, byte[]> forgeShared = new LinkedHashMap<>();
        forgeShared.put("META-INF/mods.toml", modsToml("t33_interplay_sharedid", "2.3.0").getBytes(StandardCharsets.UTF_8));
        forgeShared.put("t33/interplay/d4forge/SharedForgeMod.class",
                buildSimpleForgeModClass("t33/interplay/d4forge/SharedForgeMod", "t33_interplay_sharedid", "[T33Interplay-D4-ForgeMod] v=2.3.0"));
        writeJar(outDir.resolve("t33_interplay_d4_forge_shared.jar"), Map.of(), forgeShared);

        writeCompatPackJar(
                outDir.resolve("t33_interplay_d4_cp_forge.jar"),
                "t33_interplay_cp_forge", "t33_interplay_sharedid", "forge", ">=2.0.0",
                "t33/interplay/d4cp1", "[T33Interplay-D4-ForgeCompat] active=true"
        );

        writeCompatPackJar(
                outDir.resolve("t33_interplay_d4_cp_provides.jar"),
                "t33_interplay_cp_provides", "t33_interplay_alias_api", "fabric", ">=1.0.0",
                "t33/interplay/d4cp2", "[T33Interplay-D4-ProvidesCompat] active=true"
        );
    }

    private static void buildDefect5CoreModAndAtJars(Path outDir) throws Exception {
        byte[] vaultClass = buildPreLibVaultClass("t33/interplay/d5lib/PreLibVault");

        Map<String, byte[]> fabPreLib = new LinkedHashMap<>();
        fabPreLib.put("fabric.mod.json",
                "{\"schemaVersion\":1,\"id\":\"t33_interplay_d5_fab_prelib\",\"version\":\"1.0.0\"}".getBytes(StandardCharsets.UTF_8));
        fabPreLib.put("t33/interplay/d5lib/PreLibVault.class", vaultClass);
        writeJar(outDir.resolve("t33_interplay_d5_fab_prelib.jar"), Map.of(), fabPreLib);

        Map<String, byte[]> forgePreLib = new LinkedHashMap<>();
        forgePreLib.put("t33/interplay/d5lib/PreLibVault.class", vaultClass);
        writeJar(outDir.resolve("t33_interplay_d5_forge_prelib.jar"),
                Map.of("FMLModType", "GAMELIBRARY", "Automatic-Module-Name", "t33.interplay.d5lib"), forgePreLib);

        String coremodsJson = "{\"t33_interplay_effect_cm\":\"coremods/t33_effect_cm.js\"}";
        String jsScript = """
                var Opcodes = Java.type('org.objectweb.asm.Opcodes');
                var InsnList = Java.type('org.objectweb.asm.tree.InsnList');
                var IntInsnNode = Java.type('org.objectweb.asm.tree.IntInsnNode');
                var Type = Java.type('org.objectweb.asm.Type');
                var InsnNode = Java.type('org.objectweb.asm.tree.InsnNode');
                var LdcInsnNode = Java.type('org.objectweb.asm.tree.LdcInsnNode');
                var VarInsnNode = Java.type('org.objectweb.asm.tree.VarInsnNode');
                var MethodInsnNode = Java.type('org.objectweb.asm.tree.MethodInsnNode');
                function initializeCoreMod() {
                  return {
                    't33_method_hash': {
                      'target': {
                        'type': 'METHOD',
                        'class': 'net.minecraft.world.effect.MobEffectInstance',
                        'methodName': 'hashCode',
                        'methodDesc': '()I'
                      },
                      'transformer': function(methodNode) {
                        var insns = methodNode.instructions;
                        for (var i = 0; i < insns.size(); i++) {
                          var n = insns.get(i);
                          if (n.getOpcode() === Opcodes.IRETURN) {
                            var add = new InsnList();
                            add.add(new LdcInsnNode(Type.getObjectType('java/io/Serializable')));
                            add.add(new VarInsnNode(Opcodes.ALOAD, 0));
                            add.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, 'java/lang/Class', 'isInstance', '(Ljava/lang/Object;)Z', false));
                            add.add(new IntInsnNode(Opcodes.BIPUSH, 17));
                            add.add(new InsnNode(Opcodes.IMUL));
                            add.add(new InsnNode(Opcodes.IADD));
                            insns.insertBefore(n, add);
                            break;
                          }
                        }
                        return methodNode;
                      }
                    },
                    't33_class_cloneable': {
                      'target': {
                        'type': 'CLASS',
                        'name': 'net.minecraft.world.effect.MobEffectInstance'
                      },
                      'transformer': function(classNode) {
                        if (!classNode.interfaces.contains('java/lang/Cloneable')) {
                          classNode.interfaces.add('java/lang/Cloneable');
                        }
                        return classNode;
                      }
                    }
                  };
                }
                """;
        String atCfg = "public-f t33.interplay.d5lib.PreLibVault VAULT_KEY\n"
                + "public-f t33.interplay.d5lib.PreLibVault openVault()Ljava/lang/String;\n";

        Map<String, byte[]> d5Mod = new LinkedHashMap<>();
        d5Mod.put("META-INF/mods.toml", modsToml("t33_interplay_d5_mod", "1.0.0").getBytes(StandardCharsets.UTF_8));
        d5Mod.put("META-INF/coremods.json", coremodsJson.getBytes(StandardCharsets.UTF_8));
        d5Mod.put("coremods/t33_effect_cm.js", jsScript.getBytes(StandardCharsets.UTF_8));
        d5Mod.put("META-INF/accesstransformer.cfg", atCfg.getBytes(StandardCharsets.UTF_8));
        d5Mod.put("t33/interplay/d5mod/SubEffectProbe.class", buildSubEffectProbeClass("t33/interplay/d5mod/SubEffectProbe", false));
        d5Mod.put("t33/interplay/d5mod/SubEffectSerProbe.class", buildSubEffectProbeClass("t33/interplay/d5mod/SubEffectSerProbe", true));
        d5Mod.put("t33/interplay/d5mod/D5ProbeMod.class", buildD5ProbeModClass("t33/interplay/d5mod/D5ProbeMod"));
        writeJar(outDir.resolve("t33_interplay_d5_mod.jar"), Map.of(), d5Mod);
    }

    private static void buildCleanD32RecipeJars(Path outDir) throws Exception {
        String falseCondRecipe = """
                {
                  "type": "minecraft:crafting_shapeless",
                  "conditions": [
                    { "type": "forge:false" }
                  ],
                  "ingredients": [
                    { "item": "minecraft:stone" }
                  ],
                  "result": {
                    "item": "minecraft:stick",
                    "count": 1
                  }
                }
                """;

        // Fabric mod bundling a recipe with Forge-only "conditions": [{"type":"forge:false"}]; D32 must ignore conditions and keep the recipe!
        Map<String, byte[]> fabD32 = new LinkedHashMap<>();
        fabD32.put("fabric.mod.json",
                "{\"schemaVersion\":1,\"id\":\"t33_interplay_clean_d32_fab\",\"version\":\"1.0.0\"}".getBytes(StandardCharsets.UTF_8));
        fabD32.put("data/t33_interplay_clean_d32_fab/recipes/fab_cond_recipe.json", falseCondRecipe.getBytes(StandardCharsets.UTF_8));
        writeJar(outDir.resolve("t33_interplay_clean_d32_fab.jar"), Map.of(), fabD32);

        // Forge mod bundling a recipe with "conditions": [{"type":"forge:false"}] + ServerStartingEvent probe checking both recipes!
        Map<String, byte[]> forgeD32 = new LinkedHashMap<>();
        forgeD32.put("META-INF/mods.toml", modsToml("t33_interplay_clean_d32_forge", "1.0.0").getBytes(StandardCharsets.UTF_8));
        forgeD32.put("data/t33_interplay_clean_d32_forge/recipes/forge_cond_recipe.json", falseCondRecipe.getBytes(StandardCharsets.UTF_8));
        forgeD32.put("t33/interplay/cleand32/CleanD32ProbeMod.class", buildCleanD32ProbeModClass("t33/interplay/cleand32/CleanD32ProbeMod"));
        writeJar(outDir.resolve("t33_interplay_clean_d32_forge.jar"), Map.of(), forgeD32);
    }

    private static byte[] buildCleanD32ProbeModClass(String internal) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, "java/lang/Object", null);
        AnnotationVisitor av = cw.visitAnnotation("Lnet/minecraftforge/fml/common/Mod;", true);
        av.visit("value", "t33_interplay_clean_d32_forge");
        av.visitEnd();

        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitFieldInsn(Opcodes.GETSTATIC, "net/minecraftforge/common/MinecraftForge", "EVENT_BUS",
                "Lnet/minecraftforge/eventbus/api/IEventBus;");
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKEINTERFACE, "net/minecraftforge/eventbus/api/IEventBus", "register",
                "(Ljava/lang/Object;)V", true);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(2, 1);
        ctor.visitEnd();

        MethodVisitor onStart = cw.visitMethod(Opcodes.ACC_PUBLIC, "onServerStarting",
                "(Lnet/minecraftforge/event/server/ServerStartingEvent;)V", null, null);
        onStart.visitAnnotation("Lnet/minecraftforge/eventbus/api/SubscribeEvent;", true).visitEnd();
        onStart.visitCode();
        onStart.visitVarInsn(Opcodes.ALOAD, 1);
        onStart.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "net/minecraftforge/event/server/ServerLifecycleEvent", "getServer",
                "()Lnet/minecraft/server/MinecraftServer;", false);
        onStart.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "net/minecraft/server/MinecraftServer", "m_129894_",
                "()Lnet/minecraft/world/item/crafting/RecipeManager;", false);
        onStart.visitVarInsn(Opcodes.ASTORE, 2);

        onStart.visitVarInsn(Opcodes.ALOAD, 2);
        onStart.visitTypeInsn(Opcodes.NEW, "net/minecraft/resources/ResourceLocation");
        onStart.visitInsn(Opcodes.DUP);
        onStart.visitLdcInsn("t33_interplay_clean_d32_fab");
        onStart.visitLdcInsn("fab_cond_recipe");
        onStart.visitMethodInsn(Opcodes.INVOKESPECIAL, "net/minecraft/resources/ResourceLocation", "<init>",
                "(Ljava/lang/String;Ljava/lang/String;)V", false);
        onStart.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "net/minecraft/world/item/crafting/RecipeManager", "m_44043_",
                "(Lnet/minecraft/resources/ResourceLocation;)Ljava/util/Optional;", false);
        onStart.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/util/Optional", "isPresent", "()Z", false);
        onStart.visitVarInsn(Opcodes.ISTORE, 3);

        onStart.visitVarInsn(Opcodes.ALOAD, 2);
        onStart.visitTypeInsn(Opcodes.NEW, "net/minecraft/resources/ResourceLocation");
        onStart.visitInsn(Opcodes.DUP);
        onStart.visitLdcInsn("t33_interplay_clean_d32_forge");
        onStart.visitLdcInsn("forge_cond_recipe");
        onStart.visitMethodInsn(Opcodes.INVOKESPECIAL, "net/minecraft/resources/ResourceLocation", "<init>",
                "(Ljava/lang/String;Ljava/lang/String;)V", false);
        onStart.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "net/minecraft/world/item/crafting/RecipeManager", "m_44043_",
                "(Lnet/minecraft/resources/ResourceLocation;)Ljava/util/Optional;", false);
        onStart.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/util/Optional", "isPresent", "()Z", false);
        onStart.visitVarInsn(Opcodes.ISTORE, 4);

        onStart.visitTypeInsn(Opcodes.NEW, "java/lang/StringBuilder");
        onStart.visitInsn(Opcodes.DUP);
        onStart.visitLdcInsn("[T33Interplay-Clean-D32] fab_present=");
        onStart.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/StringBuilder", "<init>", "(Ljava/lang/String;)V", false);
        onStart.visitVarInsn(Opcodes.ILOAD, 3);
        onStart.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append", "(Z)Ljava/lang/StringBuilder;", false);
        onStart.visitLdcInsn(" forge_present=");
        onStart.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append", "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
        onStart.visitVarInsn(Opcodes.ILOAD, 4);
        onStart.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append", "(Z)Ljava/lang/StringBuilder;", false);
        onStart.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "toString", "()Ljava/lang/String;", false);
        onStart.visitVarInsn(Opcodes.ASTORE, 5);

        onStart.visitFieldInsn(Opcodes.GETSTATIC, "java/lang/System", "out", "Ljava/io/PrintStream;");
        onStart.visitVarInsn(Opcodes.ALOAD, 5);
        onStart.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/PrintStream", "println", "(Ljava/lang/String;)V", false);
        onStart.visitInsn(Opcodes.RETURN);
        onStart.visitMaxs(6, 6);
        onStart.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static String modsToml(String modId, String version) {
        return "modLoader=\"javafml\"\n"
                + "loaderVersion=\"[47,)\"\n"
                + "license=\"LGPL-2.1-only\"\n"
                + "[[mods]]\n"
                + "modId=\"" + modId + "\"\n"
                + "version=\"" + version + "\"\n"
                + "displayName=\"" + modId + "\"\n";
    }

    private static byte[] buildSimpleForgeModClass(String internal, String modId, String logLine) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, "java/lang/Object", null);
        AnnotationVisitor av = cw.visitAnnotation("Lnet/minecraftforge/fml/common/Mod;", true);
        av.visit("value", modId);
        av.visitEnd();

        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        if (logLine != null) {
            ctor.visitFieldInsn(Opcodes.GETSTATIC, "java/lang/System", "out", "Ljava/io/PrintStream;");
            ctor.visitLdcInsn(logLine);
            ctor.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/PrintStream", "println", "(Ljava/lang/String;)V", false);
        }
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(3, 1);
        ctor.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildConnectorClass(String internal, String cfgName) {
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
        conn.visitLdcInsn(cfgName);
        conn.visitMethodInsn(Opcodes.INVOKESTATIC, "org/spongepowered/asm/mixin/Mixins",
                "addConfiguration", "(Ljava/lang/String;)V", false);
        conn.visitInsn(Opcodes.RETURN);
        conn.visitMaxs(2, 1);
        conn.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildServerRunMixin(String internal, String methodTarget, boolean remap, String logLine) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, "java/lang/Object", null);
        AnnotationVisitor mAnn = cw.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);
        AnnotationVisitor arr = mAnn.visitArray("value");
        arr.visit(null, Type.getObjectType("net/minecraft/server/MinecraftServer"));
        arr.visitEnd();
        if (!remap) mAnn.visit("remap", Boolean.FALSE);
        mAnn.visitEnd();

        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PRIVATE, "t33OnRun",
                "(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V", null, null);
        AnnotationVisitor inj = mv.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        AnnotationVisitor mArr = inj.visitArray("method");
        mArr.visit(null, methodTarget);
        mArr.visitEnd();
        if (!remap) inj.visit("remap", Boolean.FALSE);
        AnnotationVisitor atArr = inj.visitArray("at");
        AnnotationVisitor at = atArr.visitAnnotation(null, "Lorg/spongepowered/asm/mixin/injection/At;");
        at.visit("value", "HEAD");
        at.visitEnd();
        atArr.visitEnd();
        inj.visitEnd();

        mv.visitCode();
        mv.visitFieldInsn(Opcodes.GETSTATIC, "java/lang/System", "out", "Ljava/io/PrintStream;");
        mv.visitLdcInsn(logLine);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/PrintStream", "println", "(Ljava/lang/String;)V", false);
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(3, 2);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void writeCompatPackJar(
            Path outPath, String packId, String targetModId, String loader, String range, String pkgSlash, String logLine
    ) throws Exception {
        String desc = "{\"schema_version\":1,\"id\":\"" + packId + "\",\"version\":\"1.0.0\","
                + "\"targets\":[{\"mod_id\":\"" + targetModId + "\",\"loader\":\"" + loader + "\",\"version_range\":\"" + range + "\"}],"
                + "\"mixins\":[\"compat.mixins.json\"]}";
        String mcfg = "{\"required\":true,\"minVersion\":\"0.8\",\"package\":\"" + pkgSlash.replace('/', '.') + "\",\"mixins\":[\"CompatProbeMixin\"]}";
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("META-INF/artynis-compat.json", desc.getBytes(StandardCharsets.UTF_8));
        entries.put("compat.mixins.json", mcfg.getBytes(StandardCharsets.UTF_8));
        entries.put(pkgSlash + "/CompatProbeMixin.class",
                buildServerRunMixin(pkgSlash + "/CompatProbeMixin", "method_29741()V", false, logLine));
        writeJar(outPath, Map.of(), entries);
    }

    private static byte[] augmentForgeI18nVariantA(byte[] origBytes) {
        ClassNode cn = new ClassNode();
        new ClassReader(origBytes).accept(cn, 0);
        if (cn.interfaces == null) cn.interfaces = new ArrayList<>();
        if (!cn.interfaces.contains("java/util/function/Supplier")) {
            cn.interfaces.add("java/util/function/Supplier");
        }
        cn.fields.add(new FieldNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "t33PrivInitA", "Ljava/lang/String;", null, null));
        cn.fields.add(new FieldNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "t33SharedSlot", "Ljava/lang/String;", null, null));

        MethodNode clinit = null;
        for (MethodNode mn : cn.methods) {
            if ("<clinit>".equals(mn.name)) {
                clinit = mn;
                break;
            }
        }
        if (clinit == null) {
            clinit = new MethodNode(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
            clinit.instructions.add(new InsnNode(Opcodes.RETURN));
            cn.methods.add(clinit);
        }
        InsnList initPatch = new InsnList();
        initPatch.add(new LdcInsnNode("faba_clinit"));
        initPatch.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/String", "valueOf", "(Ljava/lang/Object;)Ljava/lang/String;", false));
        initPatch.add(new FieldInsnNode(Opcodes.PUTSTATIC, cn.name, "t33PrivInitA", "Ljava/lang/String;"));
        initPatch.add(new LdcInsnNode("slotA"));
        initPatch.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/String", "valueOf", "(Ljava/lang/Object;)Ljava/lang/String;", false));
        initPatch.add(new FieldInsnNode(Opcodes.PUTSTATIC, cn.name, "t33SharedSlot", "Ljava/lang/String;"));
        clinit.instructions.insert(initPatch);

        boolean hasPublicCtor = false;
        for (MethodNode mn : cn.methods) {
            if ("<init>".equals(mn.name) && "()V".equals(mn.desc)) {
                mn.access = (mn.access & ~(Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED)) | Opcodes.ACC_PUBLIC;
                hasPublicCtor = true;
            }
        }
        if (!hasPublicCtor) {
            MethodNode ctor = new MethodNode(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
            ctor.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
            ctor.instructions.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
            ctor.instructions.add(new InsnNode(Opcodes.RETURN));
            cn.methods.add(ctor);
        }

        MethodNode getStr = new MethodNode(Opcodes.ACC_PUBLIC, "get", "()Ljava/lang/String;", null, null);
        getStr.instructions.add(new FieldInsnNode(Opcodes.GETSTATIC, cn.name, "t33PrivInitA", "Ljava/lang/String;"));
        getStr.instructions.add(new LdcInsnNode(":"));
        getStr.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/String", "concat", "(Ljava/lang/String;)Ljava/lang/String;", false));
        getStr.instructions.add(new FieldInsnNode(Opcodes.GETSTATIC, cn.name, "t33SharedSlot", "Ljava/lang/String;"));
        getStr.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/String", "concat", "(Ljava/lang/String;)Ljava/lang/String;", false));
        getStr.instructions.add(new InsnNode(Opcodes.ARETURN));
        cn.methods.add(getStr);

        MethodNode bridge = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_BRIDGE | Opcodes.ACC_SYNTHETIC, "get", "()Ljava/lang/Object;", null, null);
        bridge.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        bridge.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, cn.name, "get", "()Ljava/lang/String;", false));
        bridge.instructions.add(new InsnNode(Opcodes.ARETURN));
        cn.methods.add(bridge);

        MethodNode readA = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "t33InterplayFabARead", "()Ljava/lang/String;", null, null);
        readA.instructions.add(new TypeInsnNode(Opcodes.NEW, cn.name));
        readA.instructions.add(new InsnNode(Opcodes.DUP));
        readA.instructions.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, cn.name, "<init>", "()V", false));
        readA.instructions.add(new MethodInsnNode(Opcodes.INVOKEINTERFACE, "java/util/function/Supplier", "get", "()Ljava/lang/Object;", true));
        readA.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/String", "valueOf", "(Ljava/lang/Object;)Ljava/lang/String;", false));
        readA.instructions.add(new InsnNode(Opcodes.ARETURN));
        cn.methods.add(readA);

        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static byte[] augmentForgeI18nVariantB(byte[] origBytes) {
        ClassNode cn = new ClassNode();
        new ClassReader(origBytes).accept(cn, 0);
        cn.fields.add(new FieldNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "t33SharedSlot", "I", null, null));

        MethodNode clinit = null;
        for (MethodNode mn : cn.methods) {
            if ("<clinit>".equals(mn.name)) {
                clinit = mn;
                break;
            }
        }
        if (clinit == null) {
            clinit = new MethodNode(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
            clinit.instructions.add(new InsnNode(Opcodes.RETURN));
            cn.methods.add(clinit);
        }
        InsnList initPatch = new InsnList();
        initPatch.add(new IntInsnNode(Opcodes.BIPUSH, 99));
        initPatch.add(new FieldInsnNode(Opcodes.PUTSTATIC, cn.name, "t33SharedSlot", "I"));
        clinit.instructions.insert(initPatch);

        MethodNode readB = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "t33InterplayFabBRead", "()Ljava/lang/String;", null, null);
        readB.instructions.add(new LdcInsnNode("val="));
        readB.instructions.add(new FieldInsnNode(Opcodes.GETSTATIC, cn.name, "t33SharedSlot", "I"));
        readB.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/String", "valueOf", "(I)Ljava/lang/String;", false));
        readB.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/String", "concat", "(Ljava/lang/String;)Ljava/lang/String;", false));
        readB.instructions.add(new InsnNode(Opcodes.ARETURN));
        cn.methods.add(readB);

        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static byte[] buildD28Entry(String internal, String targetInternal, String method, String prefix) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, "java/lang/Object",
                new String[]{"net/fabricmc/api/ModInitializer"});
        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(1, 1);
        ctor.visitEnd();

        MethodVisitor init = cw.visitMethod(Opcodes.ACC_PUBLIC, "onInitialize", "()V", null, null);
        init.visitCode();
        init.visitFieldInsn(Opcodes.GETSTATIC, "java/lang/System", "out", "Ljava/io/PrintStream;");
        init.visitLdcInsn(prefix);
        init.visitMethodInsn(Opcodes.INVOKESTATIC, targetInternal, method, "()Ljava/lang/String;", false);
        init.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "concat", "(Ljava/lang/String;)Ljava/lang/String;", false);
        init.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/PrintStream", "println", "(Ljava/lang/String;)V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(3, 1);
        init.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildPreLibVaultClass(String internal) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, "java/lang/Object", null);
        cw.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL, "VAULT_KEY", "Ljava/lang/String;", null, null).visitEnd();

        MethodVisitor clinit = cw.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
        clinit.visitCode();
        clinit.visitLdcInsn("vault_ok");
        clinit.visitFieldInsn(Opcodes.PUTSTATIC, internal, "VAULT_KEY", "Ljava/lang/String;");
        clinit.visitInsn(Opcodes.RETURN);
        clinit.visitMaxs(1, 0);
        clinit.visitEnd();

        MethodVisitor open = cw.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL, "openVault", "()Ljava/lang/String;", null, null);
        open.visitCode();
        open.visitFieldInsn(Opcodes.GETSTATIC, internal, "VAULT_KEY", "Ljava/lang/String;");
        open.visitInsn(Opcodes.ARETURN);
        open.visitMaxs(1, 0);
        open.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildSubEffectProbeClass(String internal, boolean serializable) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        String[] ifaces = serializable ? new String[]{"java/io/Serializable"} : null;
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, "net/minecraft/world/effect/MobEffectInstance", ifaces);
        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(Lnet/minecraft/world/effect/MobEffect;II)V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitVarInsn(Opcodes.ALOAD, 1);
        ctor.visitVarInsn(Opcodes.ILOAD, 2);
        ctor.visitVarInsn(Opcodes.ILOAD, 3);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "net/minecraft/world/effect/MobEffectInstance", "<init>",
                "(Lnet/minecraft/world/effect/MobEffect;II)V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(4, 4);
        ctor.visitEnd();

        MethodVisitor ge = cw.visitMethod(Opcodes.ACC_PUBLIC, "m_19544_", "()Lnet/minecraft/world/effect/MobEffect;", null, null);
        ge.visitCode();
        ge.visitFieldInsn(Opcodes.GETSTATIC, "net/minecraft/world/effect/MobEffects", "f_19605_", "Lnet/minecraft/world/effect/MobEffect;");
        ge.visitInsn(Opcodes.ARETURN);
        ge.visitMaxs(1, 1);
        ge.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildD5ProbeModClass(String internal) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, "java/lang/Object", null);
        AnnotationVisitor av = cw.visitAnnotation("Lnet/minecraftforge/fml/common/Mod;", true);
        av.visit("value", "t33_interplay_d5_mod");
        av.visitEnd();

        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);

        ctor.visitTypeInsn(Opcodes.NEW, "t33/interplay/d5mod/SubEffectProbe");
        ctor.visitInsn(Opcodes.DUP);
        ctor.visitFieldInsn(Opcodes.GETSTATIC, "net/minecraft/world/effect/MobEffects", "f_19596_", "Lnet/minecraft/world/effect/MobEffect;");
        ctor.visitIntInsn(Opcodes.BIPUSH, 40);
        ctor.visitInsn(Opcodes.ICONST_1);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "t33/interplay/d5mod/SubEffectProbe", "<init>",
                "(Lnet/minecraft/world/effect/MobEffect;II)V", false);
        ctor.visitVarInsn(Opcodes.ASTORE, 1);

        ctor.visitTypeInsn(Opcodes.NEW, "net/minecraft/world/effect/MobEffectInstance");
        ctor.visitInsn(Opcodes.DUP);
        ctor.visitFieldInsn(Opcodes.GETSTATIC, "net/minecraft/world/effect/MobEffects", "f_19605_", "Lnet/minecraft/world/effect/MobEffect;");
        ctor.visitIntInsn(Opcodes.BIPUSH, 40);
        ctor.visitInsn(Opcodes.ICONST_1);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "net/minecraft/world/effect/MobEffectInstance", "<init>",
            "(Lnet/minecraft/world/effect/MobEffect;II)V", false);
        ctor.visitVarInsn(Opcodes.ASTORE, 2);

        ctor.visitVarInsn(Opcodes.ALOAD, 1);
        ctor.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "net/minecraft/world/effect/MobEffectInstance", "hashCode", "()I", false);
        ctor.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Integer", "valueOf", "(I)Ljava/lang/Integer;", false);
        ctor.visitVarInsn(Opcodes.ALOAD, 2);
        ctor.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "net/minecraft/world/effect/MobEffectInstance", "hashCode", "()I", false);
        ctor.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Integer", "valueOf", "(I)Ljava/lang/Integer;", false);
        ctor.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Objects", "equals", "(Ljava/lang/Object;Ljava/lang/Object;)Z", false);
        ctor.visitVarInsn(Opcodes.ISTORE, 3);

        ctor.visitTypeInsn(Opcodes.NEW, "t33/interplay/d5mod/SubEffectSerProbe");
        ctor.visitInsn(Opcodes.DUP);
        ctor.visitFieldInsn(Opcodes.GETSTATIC, "net/minecraft/world/effect/MobEffects", "f_19596_", "Lnet/minecraft/world/effect/MobEffect;");
        ctor.visitIntInsn(Opcodes.BIPUSH, 40);
        ctor.visitInsn(Opcodes.ICONST_1);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "t33/interplay/d5mod/SubEffectSerProbe", "<init>",
            "(Lnet/minecraft/world/effect/MobEffect;II)V", false);
        ctor.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "net/minecraft/world/effect/MobEffectInstance", "hashCode", "()I", false);
        ctor.visitVarInsn(Opcodes.ALOAD, 2);
        ctor.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "net/minecraft/world/effect/MobEffectInstance", "hashCode", "()I", false);
        ctor.visitInsn(Opcodes.ISUB);
        ctor.visitVarInsn(Opcodes.ISTORE, 4);

        ctor.visitLdcInsn(Type.getObjectType("java/lang/Cloneable"));
        ctor.visitLdcInsn(Type.getObjectType("net/minecraft/world/effect/MobEffectInstance"));
        ctor.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Class", "isAssignableFrom", "(Ljava/lang/Class;)Z", false);
        ctor.visitVarInsn(Opcodes.ISTORE, 5);

        ctor.visitLdcInsn("vault_mutated_ok");
        ctor.visitFieldInsn(Opcodes.PUTSTATIC, "t33/interplay/d5lib/PreLibVault", "VAULT_KEY", "Ljava/lang/String;");
        ctor.visitMethodInsn(Opcodes.INVOKESTATIC, "t33/interplay/d5lib/PreLibVault", "openVault", "()Ljava/lang/String;", false);
        ctor.visitVarInsn(Opcodes.ASTORE, 6);

        ctor.visitTypeInsn(Opcodes.NEW, "java/lang/StringBuilder");
        ctor.visitInsn(Opcodes.DUP);
        ctor.visitLdcInsn("[T33Interplay-D5] f2m=");
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/StringBuilder", "<init>", "(Ljava/lang/String;)V", false);
        ctor.visitVarInsn(Opcodes.ILOAD, 3);
        ctor.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append", "(Z)Ljava/lang/StringBuilder;", false);
        ctor.visitLdcInsn(" delta=");
        ctor.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append", "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
        ctor.visitVarInsn(Opcodes.ILOAD, 4);
        ctor.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append", "(I)Ljava/lang/StringBuilder;", false);
        ctor.visitLdcInsn(" cloneable=");
        ctor.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append", "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
        ctor.visitVarInsn(Opcodes.ILOAD, 5);
        ctor.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append", "(Z)Ljava/lang/StringBuilder;", false);
        ctor.visitLdcInsn(" vault=");
        ctor.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append", "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
        ctor.visitVarInsn(Opcodes.ALOAD, 6);
        ctor.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append", "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
        ctor.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "toString", "()Ljava/lang/String;", false);
        ctor.visitVarInsn(Opcodes.ASTORE, 7);

        ctor.visitFieldInsn(Opcodes.GETSTATIC, "java/lang/System", "out", "Ljava/io/PrintStream;");
        ctor.visitVarInsn(Opcodes.ALOAD, 7);
        ctor.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/PrintStream", "println", "(Ljava/lang/String;)V", false);

        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(8, 8);
        ctor.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void writeJar(Path outPath, Map<String, String> manifestAttrs, Map<String, byte[]> entries) throws Exception {
        Manifest mf = new Manifest();
        mf.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        for (Map.Entry<String, String> e : manifestAttrs.entrySet()) {
            mf.getMainAttributes().putValue(e.getKey(), e.getValue());
        }
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(outPath), mf)) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                jos.putNextEntry(new JarEntry(e.getKey()));
                jos.write(e.getValue());
                jos.closeEntry();
            }
        }
    }
}
