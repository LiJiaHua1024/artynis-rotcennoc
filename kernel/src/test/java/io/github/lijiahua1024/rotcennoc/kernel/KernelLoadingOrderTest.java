package io.github.lijiahua1024.rotcennoc.kernel;

import cpw.mods.jarhandling.SecureJar;
import io.github.lijiahua1024.rotcennoc.kernel.fml.ZipSecureJar;
import io.github.lijiahua1024.rotcennoc.kernel.patch.FmlBytecodeTransforms;
import io.github.lijiahua1024.rotcennoc.kernel.patch.SafeClassWriter;
import io.github.lijiahua1024.rotcennoc.kernel.remap.ForgeModRemapper;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.forgespi.locating.IModFile;
import net.minecraftforge.forgespi.locating.IModProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.ModuleVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.transformer.ClassInfo;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class KernelLoadingOrderTest {

    private static SrgToIntermediaryMapper createSyntheticMapper(Path tempDir) throws IOException {
        Path mojMap = tempDir.resolve("mojang.txt");
        Files.writeString(mojMap, """
                net.minecraft.world.entity.LivingEntity -> aab:
                net.minecraft.world.damagesource.DamageSource -> aac:
                net.minecraft.world.item.ItemStack -> aad:
                """, StandardCharsets.UTF_8);

        Path mcpZip = tempDir.resolve("mcp.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(mcpZip))) {
            zos.putNextEntry(new ZipEntry("config/joined.tsrg"));
            zos.write("""
                    tsrg2 left right id
                    aab aab
                    \ta f_20898_ 0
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
                    c\taac\tnet/minecraft/class_1282
                    c\taad\tnet/minecraft/class_1799
                    \tf\tI\tx\tfield_8031
                    """.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        SrgToIntermediaryMapper mapper = new SrgToIntermediaryMapper();
        mapper.load(mojMap, mcpZip, interJar);
        return mapper;
    }

    private static void ensureFabricLauncherPropertiesForUnitTest() throws Exception {
        Class<?> flb = Class.forName("net.fabricmc.loader.impl.launch.FabricLauncherBase");
        Method getProps = flb.getDeclaredMethod("getProperties");
        if (getProps.invoke(null) == null) {
            Method setProps = flb.getDeclaredMethod("setProperties", Map.class);
            setProps.setAccessible(true);
            setProps.invoke(null, new HashMap<String, Object>());
        }
        Method getLauncher = flb.getDeclaredMethod("getLauncher");
        if (getLauncher.invoke(null) == null) {
            Class<?> flItf = Class.forName("net.fabricmc.loader.impl.launch.FabricLauncher");
            ClassLoader cl = KernelLoadingOrderTest.class.getClassLoader();
            Object proxyLauncher = Proxy.newProxyInstance(cl, new Class<?>[]{flItf}, (proxy, method, args) -> {
                String mname = method.getName();
                if ("getEnvironmentType".equals(mname)) {
                    return net.fabricmc.api.EnvType.CLIENT;
                }
                if ("getTargetClassLoader".equals(mname)) {
                    return cl;
                }
                if ("getClassByteArray".equals(mname) && args != null && args.length >= 1 && args[0] instanceof String cname) {
                    String res = cname.replace('.', '/') + ".class";
                    try (InputStream is = cl.getResourceAsStream(res)) {
                        return is != null ? is.readAllBytes() : null;
                    }
                }
                if ("getClassPath".equals(mname)) {
                    return List.of();
                }
                if (method.getReturnType() == boolean.class) {
                    return false;
                }
                if (method.getReturnType() == int.class) {
                    return 0;
                }
                return null;
            });
            Method setLauncher = flb.getDeclaredMethod("setLauncher", flItf);
            setLauncher.setAccessible(true);
            setLauncher.invoke(null, proxyLauncher);
        }
        org.spongepowered.asm.launch.MixinBootstrap.init();
    }

    @Test
    @SuppressWarnings("unchecked")
    void testLoadingOrderL2EvictStaleClassInfoClearsCachedSubclassHierarchy() throws Exception {
        ensureFabricLauncherPropertiesForUnitTest();
        Field cacheField = ClassInfo.class.getDeclaredField("cache");
        cacheField.setAccessible(true);
        Map<String, ClassInfo> cache = (Map<String, ClassInfo>) cacheField.get(null);
        assertNotNull(cache);

        Constructor<ClassInfo> ciCtor = ClassInfo.class.getDeclaredConstructor(ClassNode.class);
        ciCtor.setAccessible(true);

        Method evictMethod = ArtynisPatchInstaller.class.getDeclaredMethod("evictStaleClassInfo", Set.class);
        evictMethod.setAccessible(true);

        String patchedSuper = "com/t26loading/l2/PatchedCapabilitySuper";
        String targetBase = "com/t26loading/l2/TargetEntityBase";
        String unpatchedChild = "com/t26loading/l2/UnpatchedChildEntity";
        String unpatchedGrandChild = "com/t26loading/l2/UnpatchedGrandChildEntity";

        ClassNode superNode = emptyClassNode(patchedSuper, "java/lang/Object", null);
        ClassNode prePatchBaseNode = emptyClassNode(targetBase, "java/lang/Object", null);
        ClassNode childNode = emptyClassNode(unpatchedChild, targetBase, null);
        ClassNode grandChildNode = emptyClassNode(unpatchedGrandChild, unpatchedChild, null);
        ClassNode postPatchBaseNode = emptyClassNode(targetBase, patchedSuper, null);

        try {
            cache.put(patchedSuper, ciCtor.newInstance(superNode));
            cache.put(targetBase, ciCtor.newInstance(prePatchBaseNode));
            ClassInfo childInfo = ciCtor.newInstance(childNode);
            ClassInfo grandChildInfo = ciCtor.newInstance(grandChildNode);
            cache.put(unpatchedChild, childInfo);
            cache.put(unpatchedGrandChild, grandChildInfo);

            // Populate cached ClassInfo.superClass pointers before TargetEntityBase is transformed
            assertFalse(grandChildInfo.hasSuperClass(patchedSuper));

            evictMethod.invoke(null, Set.of(targetBase));

            // Simulate subsequent ClassInfo.forName reloads after GameTransformer.patchedClasses is updated
            cache.put(targetBase, ciCtor.newInstance(postPatchBaseNode));
            if (!cache.containsKey(unpatchedChild)) {
                cache.put(unpatchedChild, ciCtor.newInstance(childNode));
            }
            if (!cache.containsKey(unpatchedGrandChild)) {
                cache.put(unpatchedGrandChild, ciCtor.newInstance(grandChildNode));
            }

            assertTrue(cache.get(unpatchedChild).hasSuperClass(patchedSuper),
                    "Cached subclass ClassInfo must not retain stale pre-patch superClass reference");
            assertTrue(cache.get(unpatchedGrandChild).hasSuperClass(patchedSuper),
                    "Cached transitive descendant ClassInfo must resolve patched ancestor hierarchy");
        } finally {
            cache.remove(unpatchedGrandChild);
            cache.remove(unpatchedChild);
            cache.remove(targetBase);
            cache.remove(patchedSuper);
        }
    }

    @Test
    void testLoadingOrderL3CrossJarBakedModelSynthesizesFrapiBridge(@TempDir Path tempDir) throws Exception {
        SrgToIntermediaryMapper mapper = createSyntheticMapper(tempDir);
        Remapper remapper = mapper.createRemapper();

        Path parentLibJar = tempDir.resolve("parent-model-lib.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(parentLibJar))) {
            zos.putNextEntry(new ZipEntry("com/t26loading/l3/AbstractLibDynamicModel.class"));
            zos.write(buildSimpleClass(
                    "com/t26loading/l3/AbstractLibDynamicModel",
                    "java/lang/Object",
                    new String[]{"net/minecraftforge/client/model/IDynamicBakedModel"},
                    false
            ));
            zos.closeEntry();
        }

        Path frapiStubJar = tempDir.resolve("frapi-marker.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(frapiStubJar))) {
            zos.putNextEntry(new ZipEntry("net/fabricmc/fabric/api/renderer/v1/model/FabricBakedModel.class"));
            zos.write(buildSimpleClass(
                    "net/fabricmc/fabric/api/renderer/v1/model/FabricBakedModel",
                    "java/lang/Object",
                    null,
                    true
            ));
            zos.closeEntry();
        }

        Path childModJar = tempDir.resolve("child-model-mod.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(childModJar))) {
            ClassWriter cw = new ClassWriter(0);
            cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "com/t26loading/l3/ChildCrossJarBakedModel",
                    null, "com/t26loading/l3/AbstractLibDynamicModel", null);
            MethodVisitor mv = cw.visitMethod(
                    Opcodes.ACC_PUBLIC,
                    "getQuads",
                    "(Lnet/minecraft/class_2680;Lnet/minecraft/class_2350;Lnet/minecraft/class_5819;Lnet/minecraftforge/client/model/data/ModelData;Lnet/minecraft/class_1921;)Ljava/util/List;",
                    null,
                    null
            );
            mv.visitCode();
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Collections", "emptyList", "()Ljava/util/List;", false);
            mv.visitInsn(Opcodes.ARETURN);
            mv.visitMaxs(1, 6);
            mv.visitEnd();
            cw.visitEnd();

            zos.putNextEntry(new ZipEntry("com/t26loading/l3/ChildCrossJarBakedModel.class"));
            zos.write(cw.toByteArray());
            zos.closeEntry();
        }

        Map<String, String> sharedSuperMap = new HashMap<>();
        Map<String, SafeClassWriter.Meta> sharedMetas = new HashMap<>();
        ForgeModRemapper.collectSuperMapFromJar(parentLibJar, null, sharedSuperMap, sharedMetas);

        String prevRemapDir = System.getProperty("artynis.remapped.dir");
        System.setProperty("artynis.remapped.dir", tempDir.resolve("remapped").toString());
        try (URLClassLoader hierarchyLoader = new URLClassLoader(
                new URL[]{parentLibJar.toUri().toURL(), frapiStubJar.toUri().toURL()},
                KernelLoadingOrderTest.class.getClassLoader()
        )) {
            ForgeModRemapper.RemapSummary sum = ForgeModRemapper.remapJar(
                    childModJar,
                    "11112222333344445555666677778888",
                    List.of(),
                    "t26-loading-l3",
                    mapper,
                    remapper,
                    new FmlBytecodeTransforms(),
                    sharedSuperMap,
                    sharedMetas,
                    Map.of(),
                    hierarchyLoader,
                    null,
                    Dist.CLIENT
            );

            try (ZipFile zf = new ZipFile(sum.remappedJarPath().toFile())) {
                ZipEntry ze = zf.getEntry("com/t26loading/l3/ChildCrossJarBakedModel.class");
                assertNotNull(ze);
                ClassNode cn = new ClassNode();
                try (InputStream is = zf.getInputStream(ze)) {
                    new ClassReader(is).accept(cn, 0);
                }
                assertTrue(cn.interfaces != null
                                && cn.interfaces.contains("net/fabricmc/fabric/api/renderer/v1/model/FabricBakedModel"),
                        "Cross-jar BakedModel subclass must receive FabricBakedModel interface");
                assertTrue(cn.methods.stream().anyMatch(m -> "isVanillaAdapter".equals(m.name)));
                assertTrue(cn.methods.stream().anyMatch(m -> "emitBlockQuads".equals(m.name)));
                assertTrue(cn.methods.stream().anyMatch(m -> "emitItemQuads".equals(m.name)));
            }
        } finally {
            if (prevRemapDir == null) System.clearProperty("artynis.remapped.dir");
            else System.setProperty("artynis.remapped.dir", prevRemapDir);
        }
    }

    @Test
    void testLoadingOrderL5MultiReleaseJarScanAndRemapPrecedence(@TempDir Path tempDir) throws Exception {
        SrgToIntermediaryMapper mapper = createSyntheticMapper(tempDir);
        Remapper remapper = mapper.createRemapper();

        Path mrJar = tempDir.resolve("multirelease-loading.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(mrJar))) {
            zos.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zos.write("Manifest-Version: 1.0\r\nMulti-Release: true\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();

            zos.putNextEntry(new ZipEntry("com/t26loading/l5/Jdk17Super.class"));
            zos.write(buildSimpleClass("com/t26loading/l5/Jdk17Super", "java/lang/Object", null, false));
            zos.closeEntry();

            zos.putNextEntry(new ZipEntry("com/t26loading/l5/VersionedTarget.class"));
            zos.write(buildSimpleClass("com/t26loading/l5/VersionedTarget", "java/lang/Object", null, false));
            zos.closeEntry();

            zos.putNextEntry(new ZipEntry("META-INF/versions/17/com/t26loading/l5/VersionedTarget.class"));
            zos.write(buildSimpleClass(
                    "com/t26loading/l5/VersionedTarget",
                    "com/t26loading/l5/Jdk17Super",
                    new String[]{"net/minecraftforge/client/model/IDynamicBakedModel"},
                    false
            ));
            zos.closeEntry();

            ClassWriter modCw = new ClassWriter(0);
            modCw.visit(Opcodes.V9, Opcodes.ACC_MODULE, "module-info", null, null, null);
            ModuleVisitor modVis = modCw.visitModule("com.t26loading.l5", 0, null);
            modVis.visitEnd();
            modCw.visitEnd();
            zos.putNextEntry(new ZipEntry("META-INF/versions/9/module-info.class"));
            zos.write(modCw.toByteArray());
            zos.closeEntry();

            byte[] jdk25Bytes = buildSimpleClass("com/t26loading/l5/FutureJdk25Helper", "java/lang/Object", null, false);
            jdk25Bytes[6] = 0;
            jdk25Bytes[7] = 69;
            zos.putNextEntry(new ZipEntry("META-INF/versions/25/com/t26loading/l5/FutureJdk25Helper.class"));
            zos.write(jdk25Bytes);
            zos.closeEntry();
        }

        Map<String, String> superMap = new HashMap<>();
        Map<String, SafeClassWriter.Meta> metas = new HashMap<>();
        ForgeModRemapper.collectSuperMapFromJar(mrJar, null, superMap, metas);
        assertEquals("com/t26loading/l5/Jdk17Super", superMap.get("com/t26loading/l5/VersionedTarget"),
                "Multi-Release jar superMap collection must reflect the active Java 17 runtime class");

        String prevRemapDir = System.getProperty("artynis.remapped.dir");
        System.setProperty("artynis.remapped.dir", tempDir.resolve("remapped").toString());
        try {
            ForgeModRemapper.RemapSummary sum = ForgeModRemapper.remapJar(
                    mrJar,
                    "9999aaaabbbbccccddddeeeeffff0000",
                    List.of(),
                    "t26-loading-l5",
                    mapper,
                    remapper,
                    new FmlBytecodeTransforms(),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    KernelLoadingOrderTest.class.getClassLoader(),
                    null,
                    Dist.DEDICATED_SERVER
            );

            try (ZipSecureJar secureJar = ZipSecureJar.from(sum.remappedJarPath(), "t26_loading_mr_unit")) {
                try (InputStream is = secureJar.moduleDataProvider()
                        .open("com/t26loading/l5/VersionedTarget.class")
                        .orElseThrow()) {
                    ClassReader cr = new ClassReader(is);
                    assertEquals("com/t26loading/l5/Jdk17Super", cr.getSuperName(),
                            "ZipSecureJar must expose active runtime versioned class for Multi-Release jars");
                }

                Class<?> provCls = Class.forName(
                        "io.github.lijiahua1024.rotcennoc.kernel.fml.ArtynisFmlBootstrap$ArtynisModProvider");
                Constructor<?> provCtor = provCls.getDeclaredConstructor(String.class, boolean.class);
                provCtor.setAccessible(true);
                IModProvider provider = (IModProvider) provCtor.newInstance("artynis-remapped-mod", true);

                IModFile proxyModFile = (IModFile) Proxy.newProxyInstance(
                        IModFile.class.getClassLoader(),
                        new Class<?>[]{IModFile.class},
                        (proxy, method, args) -> {
                            if ("getSecureJar".equals(method.getName())) return (SecureJar) secureJar;
                            if ("getFilePath".equals(method.getName())) return sum.remappedJarPath();
                            return null;
                        }
                );

                Map<String, String> scannedSupers = new LinkedHashMap<>();
                List<String> visitedEntries = new ArrayList<>();
                provider.scanFile(proxyModFile, path -> {
                    visitedEntries.add(path.toString());
                    try (InputStream is = Files.newInputStream(path)) {
                        ClassReader cr = new ClassReader(is);
                        scannedSupers.put(cr.getClassName(), cr.getSuperName());
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                });

                assertEquals("com/t26loading/l5/Jdk17Super", scannedSupers.get("com/t26loading/l5/VersionedTarget"),
                        "FML scanFile must scan the Java 17 versioned class matching KnotClassLoader");
                assertFalse(scannedSupers.containsKey("module-info"),
                        "FML scanFile must not visit module-info.class");
                assertFalse(scannedSupers.containsKey("com/t26loading/l5/FutureJdk25Helper"),
                        "FML scanFile must not visit META-INF/versions/25+ classes");
                assertEquals(2, visitedEntries.size(),
                        "FML scanFile must visit each active runtime package class once: " + visitedEntries);
            }
        } finally {
            if (prevRemapDir == null) System.clearProperty("artynis.remapped.dir");
            else System.setProperty("artynis.remapped.dir", prevRemapDir);
        }
    }

    @Test
    void testLoadingOrderVerifiedCleanSafeClassWriterNeverLoadsClasses(@TempDir Path tempDir) throws Exception {
        Path hierarchyJar = tempDir.resolve("unloaded-hierarchy.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(hierarchyJar))) {
            zos.putNextEntry(new ZipEntry("com/t26loading/clean/CommonUnloadedParent.class"));
            zos.write(buildSimpleClass("com/t26loading/clean/CommonUnloadedParent", "java/lang/Object", null, false));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("com/t26loading/clean/LeftUnloadedChild.class"));
            zos.write(buildSimpleClass("com/t26loading/clean/LeftUnloadedChild", "com/t26loading/clean/CommonUnloadedParent", null, false));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("com/t26loading/clean/RightUnloadedChild.class"));
            zos.write(buildSimpleClass("com/t26loading/clean/RightUnloadedChild", "com/t26loading/clean/CommonUnloadedParent", null, false));
            zos.closeEntry();
        }

        final class TrackingUrlClassLoader extends URLClassLoader {
            final List<String> loadedClasses = new ArrayList<>();

            TrackingUrlClassLoader(URL[] urls) {
                super(urls, null);
            }

            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (!name.startsWith("java.")) {
                    loadedClasses.add(name);
                }
                return super.loadClass(name, resolve);
            }

            @Override
            protected Class<?> findClass(String name) throws ClassNotFoundException {
                loadedClasses.add(name);
                return super.findClass(name);
            }
        }

        try (TrackingUrlClassLoader isolatedLoader = new TrackingUrlClassLoader(new URL[]{hierarchyJar.toUri().toURL()})) {
            SafeClassWriter cw = new SafeClassWriter(
                    ClassWriter.COMPUTE_FRAMES,
                    SafeClassWriter.fromMetaMapAndClassLoader(Map.of(), isolatedLoader)
            );
            cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "com/t26loading/clean/FrameMergeProbe", null, "java/lang/Object", null);
            MethodVisitor mv = cw.visitMethod(
                    Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                    "pick",
                    "(ZLcom/t26loading/clean/LeftUnloadedChild;Lcom/t26loading/clean/RightUnloadedChild;)Lcom/t26loading/clean/CommonUnloadedParent;",
                    null,
                    null
            );
            mv.visitCode();
            Label elseLbl = new Label();
            Label joinLbl = new Label();
            mv.visitVarInsn(Opcodes.ILOAD, 0);
            mv.visitJumpInsn(Opcodes.IFEQ, elseLbl);
            mv.visitVarInsn(Opcodes.ALOAD, 1);
            mv.visitJumpInsn(Opcodes.GOTO, joinLbl);
            mv.visitLabel(elseLbl);
            mv.visitVarInsn(Opcodes.ALOAD, 2);
            mv.visitLabel(joinLbl);
            mv.visitInsn(Opcodes.ARETURN);
            mv.visitMaxs(0, 0);
            mv.visitEnd();
            cw.visitEnd();

            byte[] out = cw.toByteArray();
            assertEquals(List.of(), isolatedLoader.loadedClasses,
                    "SafeClassWriter frame computation must not load target hierarchy classes into the JVM");

            ClassNode parsed = new ClassNode();
            new ClassReader(out).accept(parsed, 0);
            MethodNode pick = parsed.methods.get(0);
            boolean sawMergedParentFrame = false;
            for (AbstractInsnNode insn = pick.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof FrameNode fn && fn.stack != null
                        && fn.stack.contains("com/t26loading/clean/CommonUnloadedParent")) {
                    sawMergedParentFrame = true;
                }
            }
            assertTrue(sawMergedParentFrame, "SafeClassWriter must compute common supertype frame from bytecode alone");
        }
    }

    private static ClassNode emptyClassNode(String name, String superName, List<String> interfaces) {
        ClassNode cn = new ClassNode();
        cn.version = Opcodes.V17;
        cn.access = Opcodes.ACC_PUBLIC;
        cn.name = name;
        cn.superName = superName;
        if (interfaces != null) {
            cn.interfaces.addAll(interfaces);
        }
        return cn;
    }

    private static byte[] buildSimpleClass(String internalName, String superName, String[] interfaces, boolean isInterface) {
        ClassWriter cw = new ClassWriter(0);
        int access = isInterface
                ? (Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_INTERFACE)
                : Opcodes.ACC_PUBLIC;
        cw.visit(Opcodes.V17, access, internalName, null, superName, interfaces);
        if (!isInterface) {
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
            mv.visitCode();
            mv.visitVarInsn(Opcodes.ALOAD, 0);
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, superName, "<init>", "()V", false);
            mv.visitInsn(Opcodes.RETURN);
            mv.visitMaxs(1, 1);
            mv.visitEnd();
        }
        cw.visitEnd();
        return cw.toByteArray();
    }
}
