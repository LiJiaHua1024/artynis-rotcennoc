import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Builds synthetic Forge and Fabric mod jars at CI test time for Task 26 interplay verification.
 * Zero prebuilt binary jars in repository, zero third-party mod IDs or names.
 */
public final class Task26InterplayJarBuilder {
    public static void main(String[] args) throws Exception {
        Path outDir = Path.of(args[0]);
        Path forgeUniversalJar = Path.of(args[1]);
        Files.createDirectories(outDir);

        buildDefect1Jars(outDir);
        buildDefect2Jars(outDir, forgeUniversalJar);
        buildCleanPathJars(outDir);
    }

    private static void buildDefect1Jars(Path outDir) throws Exception {
        // Mod A declares shared.mixins.json (colliding with Fabric mod fab_shadow's shared.mixins.json on KnotClassLoader)
        Map<String, byte[]> modA = new LinkedHashMap<>();
        modA.put("META-INF/mods.toml", modsToml("t26_interplay_mixmod_a", "1.0.0", null).getBytes(StandardCharsets.UTF_8));
        modA.put("shared.mixins.json", "{\"required\":true,\"minVersion\":\"0.8\",\"package\":\"t26.interplay.d1a.mixin\",\"refmap\":\"moda.refmap.json\",\"mixins\":[\"ServerMixinA\"]}".getBytes(StandardCharsets.UTF_8));
        modA.put("moda.refmap.json", "{\"mappings\":{\"t26/interplay/d1a/mixin/ServerMixinA\":{\"runServer\":\"Lnet/minecraft/server/MinecraftServer;m_130011_()V\"}}}".getBytes(StandardCharsets.UTF_8));
        modA.put("t26/interplay/d1a/ModAInit.class", buildSimpleForgeModClass("t26/interplay/d1a/ModAInit", "t26_interplay_mixmod_a", null));
        modA.put("t26/interplay/d1a/mixin/ServerMixinA.class", buildServerHeadInjectMixin(
                "t26/interplay/d1a/mixin/ServerMixinA", "runServer", "(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V", "t26.interplay.d1.mixa"
        ));
        writeJar(outDir.resolve("t26_interplay_mixmod_a.jar"), Map.of("MixinConfigs", "shared.mixins.json"), modA);

        // Mod B declares t26_modb.mixins.json with generic refmap.json (colliding with Fabric mod fab_shadow's refmap.json on KnotClassLoader)
        Map<String, byte[]> modB = new LinkedHashMap<>();
        modB.put("META-INF/mods.toml", modsToml("t26_interplay_mixmod_b", "1.0.0", "t26_interplay_mixmod_a").getBytes(StandardCharsets.UTF_8));
        modB.put("t26_modb.mixins.json", "{\"required\":true,\"minVersion\":\"0.8\",\"package\":\"t26.interplay.d1b.mixin\",\"refmap\":\"refmap.json\",\"mixins\":[\"ServerMixinB\"]}".getBytes(StandardCharsets.UTF_8));
        modB.put("refmap.json", "{\"mappings\":{\"t26/interplay/d1b/mixin/ServerMixinB\":{\"createLevels\":\"Lnet/minecraft/server/MinecraftServer;m_129815_(Lnet/minecraft/server/level/progress/ChunkProgressListener;)V\"}}}".getBytes(StandardCharsets.UTF_8));
        modB.put("t26/interplay/d1b/ModBInit.class", buildSimpleForgeModClass("t26/interplay/d1b/ModBInit", "t26_interplay_mixmod_b", null));
        modB.put("t26/interplay/d1b/mixin/ServerMixinB.class", buildServerCreateLevelsProbeMixin(
                "t26/interplay/d1b/mixin/ServerMixinB", "createLevels"
        ));
        writeJar(outDir.resolve("t26_interplay_mixmod_b.jar"), Map.of("MixinConfigs", "t26_modb.mixins.json"), modB);

        // Overlapping Fabric mod bundling shared.mixins.json + refmap.json + SharedLibConnector class
        byte[] connectorBytes = buildMixinConnectorClass("t26/interplay/d1conn/SharedLibConnector", "t26.interplay.d1.conn");
        Map<String, byte[]> fabShadow = new LinkedHashMap<>();
        fabShadow.put("fabric.mod.json", "{\"schemaVersion\":1,\"id\":\"t26_interplay_fab_shadow\",\"version\":\"1.0.0\",\"mixins\":[\"shared.mixins.json\"]}".getBytes(StandardCharsets.UTF_8));
        fabShadow.put("shared.mixins.json", "{\"required\":true,\"minVersion\":\"0.8\",\"package\":\"t26.interplay.fabshadow.mixin\",\"refmap\":\"refmap.json\",\"mixins\":[]}".getBytes(StandardCharsets.UTF_8));
        fabShadow.put("refmap.json", "{\"mappings\":{\"t26/interplay/fabshadow/mixin/Dummy\":{\"noop\":\"Lnet/minecraft/server/MinecraftServer;method_29741()V\"}},\"data\":{\"named:intermediary\":{\"t26/interplay/fabshadow/mixin/Dummy\":{\"noop\":\"Lnet/minecraft/server/MinecraftServer;method_29741()V\"}}}}".getBytes(StandardCharsets.UTF_8));
        fabShadow.put("t26/interplay/d1conn/SharedLibConnector.class", connectorBytes);
        writeJar(outDir.resolve("t26_interplay_fab_shadow.jar"), Map.of(), fabShadow);

        Map<String, byte[]> forgeConnLib = new LinkedHashMap<>();
        forgeConnLib.put("t26/interplay/d1conn/SharedLibConnector.class", connectorBytes);
        writeJar(outDir.resolve("t26_interplay_forge_connlib.jar"),
                Map.of("FMLModType", "GAMELIBRARY", "MixinConnector", "t26.interplay.d1conn.SharedLibConnector"),
                forgeConnLib);

        // Two D30 compat packs sharing "compat.mixins.json"
        writeCompatMixinPack(outDir.resolve("t26_interplay_compat_1.jar"), "t26_interplay_cp1", "t26/interplay/cp1", "t26.interplay.d1.cp1");
        writeCompatMixinPack(outDir.resolve("t26_interplay_compat_2.jar"), "t26_interplay_cp2", "t26/interplay/cp2", "t26.interplay.d1.cp2");
    }

    private static void writeCompatMixinPack(Path jarPath, String id, String pkgSlash, String propKey) throws Exception {
        String desc = "{\"schema_version\":1,\"id\":\"" + id + "\",\"version\":\"1.0.0\","
                + "\"targets\":[{\"mod_id\":\"t26_interplay_mixmod_a\",\"loader\":\"forge\",\"version_range\":\"*\"}],"
                + "\"mixins\":[\"compat.mixins.json\"]}";
        String mcfg = "{\"required\":true,\"minVersion\":\"0.8\",\"package\":\"" + pkgSlash.replace('/', '.') + "\",\"mixins\":[\"CompatServerMixin\"]}";
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("META-INF/artynis-compat.json", desc.getBytes(StandardCharsets.UTF_8));
        entries.put("compat.mixins.json", mcfg.getBytes(StandardCharsets.UTF_8));
        entries.put(pkgSlash + "/CompatServerMixin.class", buildIntermediaryServerMixin(pkgSlash + "/CompatServerMixin", propKey));
        writeJar(jarPath, Map.of(), entries);
    }

    private static void buildDefect2Jars(Path outDir, Path forgeUniversalJar) throws Exception {
        String targetForgeInternal = "net/minecraftforge/common/ForgeI18n";
        byte[] origBytes;
        try (ZipFile zf = new ZipFile(forgeUniversalJar.toFile())) {
            ZipEntry ze = zf.getEntry(targetForgeInternal + ".class");
            if (ze == null) throw new IllegalStateException("Missing ForgeI18n in " + forgeUniversalJar);
            try (InputStream is = zf.getInputStream(ze)) {
                origBytes = is.readAllBytes();
            }
        }
        byte[] fabAForgeClass = appendStaticStringHelper(origBytes, "t26InterplayFabAMarker", "fabA_ok");
        byte[] fabBForgeClass = appendStaticStringHelper(origBytes, "t26InterplayFabBMarker", "fabB_ok");

        Map<String, byte[]> fabA = new LinkedHashMap<>();
        fabA.put("fabric.mod.json", "{\"schemaVersion\":1,\"id\":\"t26_interplay_d28_faba\",\"version\":\"1.0.0\",\"entrypoints\":{\"main\":[\"t26.interplay.d28a.FabAEntry\"]}}".getBytes(StandardCharsets.UTF_8));
        fabA.put(targetForgeInternal + ".class", fabAForgeClass);
        fabA.put("t26/interplay/d28a/FabAEntry.class", buildD28FabricEntry("t26/interplay/d28a/FabAEntry", targetForgeInternal, "t26InterplayFabAMarker", "D28-FabA"));
        writeJar(outDir.resolve("t26_interplay_d28_faba.jar"), Map.of(), fabA);

        Map<String, byte[]> fabB = new LinkedHashMap<>();
        fabB.put("fabric.mod.json", "{\"schemaVersion\":1,\"id\":\"t26_interplay_d28_fabb\",\"version\":\"1.0.0\",\"entrypoints\":{\"main\":[\"t26.interplay.d28b.FabBEntry\"]}}".getBytes(StandardCharsets.UTF_8));
        fabB.put(targetForgeInternal + ".class", fabBForgeClass);
        fabB.put("t26/interplay/d28b/FabBEntry.class", buildD28FabricEntry("t26/interplay/d28b/FabBEntry", targetForgeInternal, "t26InterplayFabBMarker", "D28-FabB"));
        writeJar(outDir.resolve("t26_interplay_d28_fabb.jar"), Map.of(), fabB);
    }

    private static void buildCleanPathJars(Path outDir) throws Exception {
        // JiJ v1.1.0 vs v1.4.0 library jars
        byte[] jij110 = buildJijLibraryJar("1.1.0");
        byte[] jij140 = buildJijLibraryJar("1.4.0");

        Map<String, byte[]> cleanBase = new LinkedHashMap<>();
        cleanBase.put("META-INF/mods.toml", modsToml("t26_interplay_clean_base", "1.0.0", null).getBytes(StandardCharsets.UTF_8));
        cleanBase.put("META-INF/jarjar/metadata.json", jarJarMeta("1.1.0", "[1.0.0,2.0.0)", "META-INF/jarjar/shared-1.1.0.jar").getBytes(StandardCharsets.UTF_8));
        cleanBase.put("META-INF/jarjar/shared-1.1.0.jar", jij110);
        cleanBase.put("t26/interplay/cleanbase/BaseSecret.class", buildCleanSecretClass());
        cleanBase.put("t26/interplay/cleanbase/BaseCustomEvent.class", buildCleanEventClass("t26/interplay/cleanbase/BaseCustomEvent", "net/minecraftforge/eventbus/api/Event", true));
        cleanBase.put("t26/interplay/cleanbase/CleanBaseMod.class", buildSimpleForgeModClass("t26/interplay/cleanbase/CleanBaseMod", "t26_interplay_clean_base", "[T26Interplay-Order] base_init"));
        writeJar(outDir.resolve("t26_interplay_clean_base.jar"), Map.of(), cleanBase);

        Map<String, byte[]> cleanAddon = new LinkedHashMap<>();
        cleanAddon.put("META-INF/mods.toml", modsToml("t26_interplay_clean_addon", "1.0.0", "t26_interplay_clean_base").getBytes(StandardCharsets.UTF_8));
        cleanAddon.put("META-INF/accesstransformer.cfg", "public-f t26.interplay.cleanbase.BaseSecret lockedValue\n".getBytes(StandardCharsets.UTF_8));
        cleanAddon.put("META-INF/jarjar/metadata.json", jarJarMeta("1.4.0", "[1.2.0,2.0.0)", "META-INF/jarjar/shared-1.4.0.jar").getBytes(StandardCharsets.UTF_8));
        cleanAddon.put("META-INF/jarjar/shared-1.4.0.jar", jij140);
        cleanAddon.put("t26/interplay/cleanaddon/ChildCustomEvent.class", buildCleanEventClass("t26/interplay/cleanaddon/ChildCustomEvent", "t26/interplay/cleanbase/BaseCustomEvent", false));
        cleanAddon.put("t26/interplay/cleanaddon/CleanAddonMod.class", buildCleanAddonModClass());
        writeJar(outDir.resolve("t26_interplay_clean_addon.jar"), Map.of(), cleanAddon);
    }

    private static byte[] buildJijLibraryJar(String ver) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        Manifest mf = new Manifest();
        mf.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        mf.getMainAttributes().putValue("FMLModType", "GAMELIBRARY");
        try (JarOutputStream jos = new JarOutputStream(baos, mf)) {
            jos.putNextEntry(new JarEntry("t26/interplay/sharedjij/SharedJijVersion.class"));
            ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
            cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "t26/interplay/sharedjij/SharedJijVersion", null, "java/lang/Object", null);
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "version", "()Ljava/lang/String;", null, null);
            mv.visitCode();
            mv.visitLdcInsn(ver);
            mv.visitInsn(Opcodes.ARETURN);
            mv.visitMaxs(1, 0);
            mv.visitEnd();
            cw.visitEnd();
            jos.write(cw.toByteArray());
            jos.closeEntry();
        }
        return baos.toByteArray();
    }

    private static String jarJarMeta(String ver, String range, String path) {
        return "{\"jars\":[{\"identifier\":{\"group\":\"t26.interplay\",\"artifact\":\"sharedjij\"},"
                + "\"version\":{\"range\":\"" + range + "\",\"artifactVersion\":\"" + ver + "\"},"
                + "\"path\":\"" + path + "\",\"isObfuscated\":false}]}";
    }

    private static String modsToml(String modId, String version, String requiredDep) {
        StringBuilder sb = new StringBuilder();
        sb.append("modLoader=\"javafml\"\nloaderVersion=\"[47,)\"\nlicense=\"LGPL-2.1-only\"\n");
        sb.append("[[mods]]\nmodId=\"").append(modId).append("\"\nversion=\"").append(version)
          .append("\"\ndisplayName=\"").append(modId).append("\"\n");
        if (requiredDep != null) {
            sb.append("[[dependencies.").append(modId).append("]]\nmodId=\"").append(requiredDep)
              .append("\"\nmandatory=true\nversionRange=\"[1.0.0,)\"\nordering=\"AFTER\"\nside=\"BOTH\"\n");
        }
        return sb.toString();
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

    private static byte[] buildCleanSecretClass() {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "t26/interplay/cleanbase/BaseSecret", null, "java/lang/Object", null);
        cw.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL, "lockedValue", "Ljava/lang/String;", null, null).visitEnd();
        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitLdcInsn("locked");
        ctor.visitFieldInsn(Opcodes.PUTFIELD, "t26/interplay/cleanbase/BaseSecret", "lockedValue", "Ljava/lang/String;");
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(3, 1);
        ctor.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildCleanEventClass(String internal, String superInternal, boolean isAbstract) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | (isAbstract ? Opcodes.ACC_ABSTRACT : 0), internal, null, superInternal, null);
        if (!isAbstract) {
            cw.visitField(Opcodes.ACC_PUBLIC, "handledCount", "I", null, null).visitEnd();
        }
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

    private static byte[] buildCleanAddonModClass() {
        String internal = "t26/interplay/cleanaddon/CleanAddonMod";
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, "java/lang/Object", null);
        AnnotationVisitor av = cw.visitAnnotation("Lnet/minecraftforge/fml/common/Mod;", true);
        av.visit("value", "t26_interplay_clean_addon");
        av.visitEnd();

        MethodVisitor onEv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "onChildEvent", "(Lt26/interplay/cleanaddon/ChildCustomEvent;)V", null, null);
        onEv.visitAnnotation("Lnet/minecraftforge/eventbus/api/SubscribeEvent;", true).visitEnd();
        onEv.visitCode();
        onEv.visitVarInsn(Opcodes.ALOAD, 0);
        onEv.visitInsn(Opcodes.DUP);
        onEv.visitFieldInsn(Opcodes.GETFIELD, "t26/interplay/cleanaddon/ChildCustomEvent", "handledCount", "I");
        onEv.visitInsn(Opcodes.ICONST_1);
        onEv.visitInsn(Opcodes.IADD);
        onEv.visitFieldInsn(Opcodes.PUTFIELD, "t26/interplay/cleanaddon/ChildCustomEvent", "handledCount", "I");
        onEv.visitInsn(Opcodes.RETURN);
        onEv.visitMaxs(0, 0);
        onEv.visitEnd();

        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);

        ctor.visitFieldInsn(Opcodes.GETSTATIC, "java/lang/System", "out", "Ljava/io/PrintStream;");
        ctor.visitLdcInsn("[T26Interplay-Order] addon_init");
        ctor.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/PrintStream", "println", "(Ljava/lang/String;)V", false);

        ctor.visitFieldInsn(Opcodes.GETSTATIC, "net/minecraftforge/common/MinecraftForge", "EVENT_BUS", "Lnet/minecraftforge/eventbus/api/IEventBus;");
        ctor.visitLdcInsn(Type.getObjectType(internal));
        ctor.visitMethodInsn(Opcodes.INVOKEINTERFACE, "net/minecraftforge/eventbus/api/IEventBus", "register", "(Ljava/lang/Object;)V", true);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();

        MethodVisitor onStart = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "onServerStarting",
                "(Lnet/minecraftforge/event/server/ServerStartingEvent;)V", null, null);
        onStart.visitAnnotation("Lnet/minecraftforge/eventbus/api/SubscribeEvent;", true).visitEnd();
        onStart.visitCode();

        // 1. Cross-mod AT write + read
        onStart.visitTypeInsn(Opcodes.NEW, "t26/interplay/cleanbase/BaseSecret");
        onStart.visitInsn(Opcodes.DUP);
        onStart.visitMethodInsn(Opcodes.INVOKESPECIAL, "t26/interplay/cleanbase/BaseSecret", "<init>", "()V", false);
        onStart.visitVarInsn(Opcodes.ASTORE, 1);
        onStart.visitVarInsn(Opcodes.ALOAD, 1);
        onStart.visitLdcInsn("at_widened_ok");
        onStart.visitFieldInsn(Opcodes.PUTFIELD, "t26/interplay/cleanbase/BaseSecret", "lockedValue", "Ljava/lang/String;");

        // 2. Cross-jar custom Event post on active MinecraftForge.EVENT_BUS
        onStart.visitTypeInsn(Opcodes.NEW, "t26/interplay/cleanaddon/ChildCustomEvent");
        onStart.visitInsn(Opcodes.DUP);
        onStart.visitMethodInsn(Opcodes.INVOKESPECIAL, "t26/interplay/cleanaddon/ChildCustomEvent", "<init>", "()V", false);
        onStart.visitVarInsn(Opcodes.ASTORE, 2);
        onStart.visitFieldInsn(Opcodes.GETSTATIC, "net/minecraftforge/common/MinecraftForge", "EVENT_BUS", "Lnet/minecraftforge/eventbus/api/IEventBus;");
        onStart.visitVarInsn(Opcodes.ALOAD, 2);
        onStart.visitMethodInsn(Opcodes.INVOKEINTERFACE, "net/minecraftforge/eventbus/api/IEventBus", "post", "(Lnet/minecraftforge/eventbus/api/Event;)Z", true);
        onStart.visitInsn(Opcodes.POP);

        // 3. Print summary line with AT value, Event count, and selected JiJ version
        onStart.visitFieldInsn(Opcodes.GETSTATIC, "java/lang/System", "out", "Ljava/io/PrintStream;");
        onStart.visitTypeInsn(Opcodes.NEW, "java/lang/StringBuilder");
        onStart.visitInsn(Opcodes.DUP);
        onStart.visitLdcInsn("[T26Interplay-Clean] at=");
        onStart.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/StringBuilder", "<init>", "(Ljava/lang/String;)V", false);
        onStart.visitVarInsn(Opcodes.ALOAD, 1);
        onStart.visitFieldInsn(Opcodes.GETFIELD, "t26/interplay/cleanbase/BaseSecret", "lockedValue", "Ljava/lang/String;");
        onStart.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append", "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
        onStart.visitLdcInsn(" event=");
        onStart.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append", "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
        onStart.visitVarInsn(Opcodes.ALOAD, 2);
        onStart.visitFieldInsn(Opcodes.GETFIELD, "t26/interplay/cleanaddon/ChildCustomEvent", "handledCount", "I");
        onStart.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append", "(I)Ljava/lang/StringBuilder;", false);
        onStart.visitLdcInsn(" jij=");
        onStart.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append", "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
        onStart.visitMethodInsn(Opcodes.INVOKESTATIC, "t26/interplay/sharedjij/SharedJijVersion", "version", "()Ljava/lang/String;", false);
        onStart.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append", "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
        onStart.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "toString", "()Ljava/lang/String;", false);
        onStart.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/PrintStream", "println", "(Ljava/lang/String;)V", false);

        onStart.visitInsn(Opcodes.RETURN);
        onStart.visitMaxs(0, 0);
        onStart.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildServerHeadInjectMixin(String internal, String methodAlias, String handlerDesc, String propKey) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, "java/lang/Object", null);
        AnnotationVisitor mAnn = cw.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);
        AnnotationVisitor valArr = mAnn.visitArray("value");
        valArr.visit(null, Type.getObjectType("net/minecraft/server/MinecraftServer"));
        valArr.visitEnd();
        mAnn.visitEnd();

        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PRIVATE, "t26Hook", handlerDesc, null, null);
        AnnotationVisitor inj = mv.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        AnnotationVisitor mArr = inj.visitArray("method");
        mArr.visit(null, methodAlias);
        mArr.visitEnd();
        AnnotationVisitor atArr = inj.visitArray("at");
        AnnotationVisitor at = atArr.visitAnnotation(null, "Lorg/spongepowered/asm/mixin/injection/At;");
        at.visit("value", "HEAD");
        at.visitEnd();
        atArr.visitEnd();
        inj.visitEnd();

        mv.visitCode();
        mv.visitLdcInsn(propKey);
        mv.visitLdcInsn("hit");
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/System", "setProperty", "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;", false);
        mv.visitInsn(Opcodes.POP);
        mv.visitFieldInsn(Opcodes.GETSTATIC, "java/lang/System", "out", "Ljava/io/PrintStream;");
        mv.visitLdcInsn("[T26Interplay-D1-ModA] mixa=hit");
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/PrintStream", "println", "(Ljava/lang/String;)V", false);
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(4, 3);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildServerCreateLevelsProbeMixin(String internal, String methodAlias) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, "java/lang/Object", null);
        AnnotationVisitor mAnn = cw.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);
        AnnotationVisitor valArr = mAnn.visitArray("value");
        valArr.visit(null, Type.getObjectType("net/minecraft/server/MinecraftServer"));
        valArr.visitEnd();
        mAnn.visitEnd();

        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PRIVATE, "t26ProbeCreateLevels",
                "(Lnet/minecraft/server/level/progress/ChunkProgressListener;Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V", null, null);
        AnnotationVisitor inj = mv.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        AnnotationVisitor mArr = inj.visitArray("method");
        mArr.visit(null, methodAlias);
        mArr.visitEnd();
        AnnotationVisitor atArr = inj.visitArray("at");
        AnnotationVisitor at = atArr.visitAnnotation(null, "Lorg/spongepowered/asm/mixin/injection/At;");
        at.visit("value", "HEAD");
        at.visitEnd();
        atArr.visitEnd();
        inj.visitEnd();

        mv.visitCode();
        mv.visitLdcInsn("t26.interplay.d1.mixb");
        mv.visitLdcInsn("hit");
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/System", "setProperty", "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;", false);
        mv.visitInsn(Opcodes.POP);
        mv.visitFieldInsn(Opcodes.GETSTATIC, "java/lang/System", "out", "Ljava/io/PrintStream;");
        mv.visitLdcInsn("[T26Interplay-D1-ModB] mixb=hit");
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/PrintStream", "println", "(Ljava/lang/String;)V", false);
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(4, 4);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildIntermediaryServerMixin(String internal, String propKey) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internal, null, "java/lang/Object", null);
        AnnotationVisitor mAnn = cw.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);
        AnnotationVisitor valArr = mAnn.visitArray("value");
        valArr.visit(null, Type.getObjectType("net/minecraft/server/MinecraftServer"));
        valArr.visitEnd();
        mAnn.visit("remap", Boolean.FALSE);
        mAnn.visitEnd();

        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PRIVATE, "t26CompatHook",
                "(Lnet/minecraft/class_3949;Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V", null, null);
        AnnotationVisitor inj = mv.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        AnnotationVisitor mArr = inj.visitArray("method");
        mArr.visit(null, "method_3786(Lnet/minecraft/class_3949;)V");
        mArr.visitEnd();
        inj.visit("remap", Boolean.FALSE);
        AnnotationVisitor atArr = inj.visitArray("at");
        AnnotationVisitor at = atArr.visitAnnotation(null, "Lorg/spongepowered/asm/mixin/injection/At;");
        at.visit("value", "HEAD");
        at.visitEnd();
        atArr.visitEnd();
        inj.visitEnd();

        mv.visitCode();
        mv.visitLdcInsn(propKey);
        mv.visitLdcInsn("hit");
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/System", "setProperty", "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;", false);
        mv.visitInsn(Opcodes.POP);
        mv.visitFieldInsn(Opcodes.GETSTATIC, "java/lang/System", "out", "Ljava/io/PrintStream;");
        mv.visitLdcInsn("[T26Interplay-Compat] " + propKey + "=hit");
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/PrintStream", "println", "(Ljava/lang/String;)V", false);
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(3, 4);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildMixinConnectorClass(String internal, String propKey) {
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
        conn.visitLdcInsn(propKey);
        conn.visitLdcInsn("hit");
        conn.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/System", "setProperty", "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;", false);
        conn.visitInsn(Opcodes.POP);
        conn.visitFieldInsn(Opcodes.GETSTATIC, "java/lang/System", "out", "Ljava/io/PrintStream;");
        conn.visitLdcInsn("[T26Interplay-Connector] " + propKey + "=hit");
        conn.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/PrintStream", "println", "(Ljava/lang/String;)V", false);
        conn.visitInsn(Opcodes.RETURN);
        conn.visitMaxs(3, 1);
        conn.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] appendStaticStringHelper(byte[] origClassBytes, String methodName, String returnVal) {
        ClassNode cn = new ClassNode();
        new ClassReader(origClassBytes).accept(cn, 0);
        MethodNode mn = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, methodName, "()Ljava/lang/String;", null, null);
        mn.instructions.add(new LdcInsnNode(returnVal));
        mn.instructions.add(new InsnNode(Opcodes.ARETURN));
        cn.methods.add(mn);
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static byte[] buildD28FabricEntry(String internal, String forgeTargetInternal, String helperMethod, String label) {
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
        init.visitLdcInsn("[T26Interplay-" + label + "] ");
        init.visitMethodInsn(Opcodes.INVOKESTATIC, forgeTargetInternal, helperMethod, "()Ljava/lang/String;", false);
        init.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "concat", "(Ljava/lang/String;)Ljava/lang/String;", false);
        init.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/PrintStream", "println", "(Ljava/lang/String;)V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(3, 1);
        init.visitEnd();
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
