package io.github.lijiahua1024.rotcennoc.kernel;

import cpw.mods.jarhandling.SecureJar;
import cpw.mods.modlauncher.api.IEnvironment;
import io.github.lijiahua1024.rotcennoc.kernel.fml.ArtynisFmlBootstrap;
import io.github.lijiahua1024.rotcennoc.kernel.fml.ZipSecureJar;
import io.github.lijiahua1024.rotcennoc.kernel.mod.ForgeModDiscoverer;
import io.github.lijiahua1024.rotcennoc.kernel.patch.FmlBytecodeTransforms;
import io.github.lijiahua1024.rotcennoc.kernel.patch.ForgePackageCollisionMerger;
import io.github.lijiahua1024.rotcennoc.kernel.patch.SafeClassWriter;
import io.github.lijiahua1024.rotcennoc.kernel.remap.ForgeModRemapper;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.loading.FMLLoader;
import net.minecraftforge.fml.loading.LanguageLoadingProvider;
import net.minecraftforge.fml.loading.moddiscovery.ModFile;
import net.minecraftforge.fml.loading.moddiscovery.ModFileInfo;
import net.minecraftforge.fml.loading.moddiscovery.ModFileParser;
import net.minecraftforge.forgespi.Environment;
import net.minecraftforge.forgespi.language.IModLanguageProvider;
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

    @Test
    void testLoadingOrderL6DiscovererInstallsCompanionLibraryAndParentLangProviderBeforeReload(@TempDir Path tempDir) throws Exception {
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

        Path modsDir = tempDir.resolve("mods");
        Files.createDirectories(modsDir);

        Path companionStdlibFile = tempDir.resolve("l6_companion_stdlib-1.0.0.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(companionStdlibFile))) {
            zos.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zos.write("Manifest-Version: 1.0\r\nFMLModType: LIBRARY\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("com/t26loading/l6unit/CompanionStdlib.class"));
            zos.write(buildSimpleClass("com/t26loading/l6unit/CompanionStdlib", "java/lang/Object", null, false));
            zos.closeEntry();
        }
        byte[] companionBytes = Files.readAllBytes(companionStdlibFile);

        Path childLangBundle = modsDir.resolve("a_child_lang_bundle.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(childLangBundle))) {
            zos.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zos.write("Manifest-Version: 1.0\r\nFMLModType: LANGPROVIDER\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("META-INF/jarjar/metadata.json"));
            zos.write("""
                    {
                      "jars": [
                        {
                          "identifier": { "group": "com.t26loading", "artifact": "l6-companion-stdlib" },
                          "version": { "range": "[1.0.0,)", "artifactVersion": "1.0.0" },
                          "path": "META-INF/jarjar/l6_companion_stdlib-1.0.0.jar",
                          "isObfuscated": true
                        }
                      ]
                    }
                    """.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("META-INF/jarjar/l6_companion_stdlib-1.0.0.jar"));
            zos.write(companionBytes);
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("com/t26loading/l6unit/ChildLangProvider.class"));
            zos.write(buildSimpleClass(
                    "com/t26loading/l6unit/ChildLangProvider",
                    "com/t26loading/l6unit/ParentLangBase",
                    null,
                    false
            ));
            zos.closeEntry();
        }

        Path parentLangJar = modsDir.resolve("z_parent_langprovider.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(parentLangJar))) {
            zos.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zos.write("Manifest-Version: 1.0\r\nFMLModType: LANGPROVIDER\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("com/t26loading/l6unit/ParentLangBase.class"));
            zos.write(buildSimpleClass("com/t26loading/l6unit/ParentLangBase", "java/lang/Object", null, false));
            zos.closeEntry();
        }

        String prevRemapDir = System.getProperty("artynis.remapped.dir");
        System.setProperty("artynis.remapped.dir", tempDir.resolve("remapped").toString());
        try (ZipSecureJar mcSj = ZipSecureJar.from(dummyMcJar, "minecraft");
             ZipSecureJar forgeSj = ZipSecureJar.from(dummyForgeJar, "forge")) {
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

            List<String> installedOrder = new ArrayList<>();
            ForgeModDiscoverer.discoverWithLanguageInstaller(
                    tempDir,
                    Dist.DEDICATED_SERVER,
                    mcModFile,
                    forgeModFile,
                    languageProvider,
                    entry -> installedOrder.add(entry.originalJarPath().getFileName().toString())
            );

            int stdlibIdx = -1;
            int parentIdx = -1;
            int childIdx = -1;
            for (int i = 0; i < installedOrder.size(); i++) {
                String fn = installedOrder.get(i);
                if (fn.endsWith("l6_companion_stdlib-1.0.0.jar")) stdlibIdx = i;
                else if ("z_parent_langprovider.jar".equals(fn)) parentIdx = i;
                else if ("a_child_lang_bundle.jar".equals(fn)) childIdx = i;
            }

            assertTrue(stdlibIdx >= 0,
                    "Companion LIBRARY/GAMELIBRARY jars must be installed before LanguageLoadingProvider reloads ServiceLoader: " + installedOrder);
            assertTrue(parentIdx >= 0 && childIdx >= 0,
                    "All LANGPROVIDER jars must be installed: " + installedOrder);
            assertTrue(stdlibIdx < childIdx,
                    "Companion library must load before child LANGPROVIDER: " + installedOrder);
            assertTrue(parentIdx < childIdx,
                    "Parent LANGPROVIDER must load before child LANGPROVIDER regardless of filename order: " + installedOrder);
        } finally {
            if (prevRemapDir == null) System.clearProperty("artynis.remapped.dir");
            else System.setProperty("artynis.remapped.dir", prevRemapDir);
        }
    }

    @Test
    void testLoadingOrderL7IsLibraryAlreadyFullyProvidedChecksMultiReleaseClasses(@TempDir Path tempDir) throws Exception {
        Method isProvided = ArtynisPatchInstaller.class.getDeclaredMethod(
                "isLibraryAlreadyFullyProvided", Path.class, ClassLoader.class
        );
        isProvided.setAccessible(true);

        Path preExistingBaseJar = tempDir.resolve("pre-existing-base.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(preExistingBaseJar))) {
            zos.putNextEntry(new ZipEntry("com/t26loading/l7/SharedBase.class"));
            zos.write(buildSimpleClass("com/t26loading/l7/SharedBase", "java/lang/Object", null, false));
            zos.closeEntry();
        }

        Path mrMissingV17Jar = tempDir.resolve("mr-missing-v17.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(mrMissingV17Jar))) {
            zos.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zos.write("Manifest-Version: 1.0\r\nMulti-Release: true\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("com/t26loading/l7/SharedBase.class"));
            zos.write(buildSimpleClass("com/t26loading/l7/SharedBase", "java/lang/Object", null, false));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("META-INF/versions/17/com/t26loading/l7/Jdk17OnlyExtension.class"));
            zos.write(buildSimpleClass("com/t26loading/l7/Jdk17OnlyExtension", "java/lang/Object", null, false));
            zos.closeEntry();
        }

        Path mrAllActiveProvidedJar = tempDir.resolve("mr-all-active-provided.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(mrAllActiveProvidedJar))) {
            zos.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zos.write("Manifest-Version: 1.0\r\nMulti-Release: true\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("META-INF/versions/17/com/t26loading/l7/SharedBase.class"));
            zos.write(buildSimpleClass("com/t26loading/l7/SharedBase", "java/lang/Object", null, false));
            zos.closeEntry();
            byte[] jdk25Bytes = buildSimpleClass("com/t26loading/l7/FutureJdk25Only", "java/lang/Object", null, false);
            jdk25Bytes[6] = 0;
            jdk25Bytes[7] = 69;
            zos.putNextEntry(new ZipEntry("META-INF/versions/25/com/t26loading/l7/FutureJdk25Only.class"));
            zos.write(jdk25Bytes);
            zos.closeEntry();
        }

        try (URLClassLoader cl = new URLClassLoader(new URL[]{preExistingBaseJar.toUri().toURL()}, null)) {
            assertFalse((Boolean) isProvided.invoke(null, mrMissingV17Jar, cl),
                    "Multi-Release library jar with unprovided META-INF/versions/17 class must not be skipped");
            assertTrue((Boolean) isProvided.invoke(null, mrAllActiveProvidedJar, cl),
                    "Multi-Release library jar whose active <=17 classes are all on classpath (ignoring versions/25+) must be detected as provided");
        }
    }

    @Test
    void testLoadingOrderL8D28CollisionMergerResolvesMultiReleaseJars(@TempDir Path tempDir) throws Exception {
        Path mrForgeJar = tempDir.resolve("mr-forge-original.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(mrForgeJar))) {
            zos.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zos.write("Manifest-Version: 1.0\r\nMulti-Release: true\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();

            zos.putNextEntry(new ZipEntry("net/minecraftforge/t26loading/MrCollidingSpec.class"));
            zos.write(buildInterfaceWithDefaultMethods(
                    "net/minecraftforge/t26loading/MrCollidingSpec",
                    List.of("forgeBase")
            ));
            zos.closeEntry();

            zos.putNextEntry(new ZipEntry("META-INF/versions/17/net/minecraftforge/t26loading/MrCollidingSpec.class"));
            zos.write(buildInterfaceWithDefaultMethods(
                    "net/minecraftforge/t26loading/MrCollidingSpec",
                    List.of("forgeBase", "forgeJdk17")
            ));
            zos.closeEntry();

            byte[] v25 = buildInterfaceWithDefaultMethods(
                    "net/minecraftforge/t26loading/MrCollidingSpec",
                    List.of("forgeBase", "forgeJdk25")
            );
            v25[6] = 0;
            v25[7] = 69;
            zos.putNextEntry(new ZipEntry("META-INF/versions/25/net/minecraftforge/t26loading/MrCollidingSpec.class"));
            zos.write(v25);
            zos.closeEntry();

            zos.putNextEntry(new ZipEntry("META-INF/versions/17/net/minecraftforge/t26loading/MrJdk17OnlySpec.class"));
            zos.write(buildInterfaceWithDefaultMethods(
                    "net/minecraftforge/t26loading/MrJdk17OnlySpec",
                    List.of("forgeOnlyJdk17")
            ));
            zos.closeEntry();
        }

        Map<String, byte[]> fabricClasses = new LinkedHashMap<>();
        fabricClasses.put(
                "net/minecraftforge/t26loading/MrCollidingSpec",
                buildInterfaceWithDefaultMethods("net/minecraftforge/t26loading/MrCollidingSpec", List.of("fabricFacet"))
        );
        fabricClasses.put(
                "net/minecraftforge/t26loading/MrJdk17OnlySpec",
                buildInterfaceWithDefaultMethods("net/minecraftforge/t26loading/MrJdk17OnlySpec", List.of("fabricJdk17Facet"))
        );

        Map<String, byte[]> merged = ForgePackageCollisionMerger.merge(
                fabricClasses,
                List.of(mrForgeJar),
                KernelLoadingOrderTest.class.getClassLoader()
        );

        byte[] mergedColliding = merged.get("net.minecraftforge.t26loading.MrCollidingSpec");
        assertNotNull(mergedColliding, "MrCollidingSpec must be merged");
        ClassNode cn1 = new ClassNode();
        new ClassReader(mergedColliding).accept(cn1, 0);
        List<String> m1 = cn1.methods.stream().map(m -> m.name).toList();
        assertTrue(m1.contains("forgeBase") && m1.contains("forgeJdk17") && m1.contains("fabricFacet"),
                "Merged Multi-Release class must combine active Java 17 Forge methods and Fabric methods: " + m1);
        assertFalse(m1.contains("forgeJdk25"),
                "Inactive Java 25+ Multi-Release entry must not be selected on JDK 17: " + m1);

        byte[] mergedV17Only = merged.get("net.minecraftforge.t26loading.MrJdk17OnlySpec");
        assertNotNull(mergedV17Only, "Java-17-only Multi-Release Forge class must be indexed and merged");
        ClassNode cn2 = new ClassNode();
        new ClassReader(mergedV17Only).accept(cn2, 0);
        List<String> m2 = cn2.methods.stream().map(m -> m.name).toList();
        assertTrue(m2.contains("forgeOnlyJdk17") && m2.contains("fabricJdk17Facet"),
                "Merged Java-17-only Multi-Release class must preserve both Forge and Fabric methods: " + m2);
    }

    @Test
    void testLoadingOrderVerifiedCleanSortEntriesByClassHierarchyTopologicalAndCycleSafe(@TempDir Path tempDir) throws Exception {
        SrgToIntermediaryMapper mapper = createSyntheticMapper(tempDir);

        Path leafJar = tempDir.resolve("0_leaf.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(leafJar))) {
            zos.putNextEntry(new ZipEntry("com/t26loading/clean2/LeafImpl.class"));
            zos.write(buildSimpleClass(
                    "com/t26loading/clean2/LeafImpl",
                    "java/lang/Object",
                    new String[]{"com/t26loading/clean2/MidItf"},
                    false
            ));
            zos.closeEntry();
        }
        Path midJar = tempDir.resolve("1_mid.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(midJar))) {
            zos.putNextEntry(new ZipEntry("com/t26loading/clean2/MidItf.class"));
            zos.write(buildSimpleClass(
                    "com/t26loading/clean2/MidItf",
                    "java/lang/Object",
                    new String[]{"com/t26loading/clean2/RootItf"},
                    true
            ));
            zos.closeEntry();
        }
        Path rootJar = tempDir.resolve("2_root.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(rootJar))) {
            zos.putNextEntry(new ZipEntry("com/t26loading/clean2/RootItf.class"));
            zos.write(buildSimpleClass("com/t26loading/clean2/RootItf", "java/lang/Object", null, true));
            zos.closeEntry();
        }
        Path cycAJar = tempDir.resolve("3_cyc_a.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(cycAJar))) {
            zos.putNextEntry(new ZipEntry("com/t26loading/clean2/CycA.class"));
            zos.write(buildSimpleClass("com/t26loading/clean2/CycA", "com/t26loading/clean2/CycB", null, false));
            zos.closeEntry();
        }
        Path cycBJar = tempDir.resolve("4_cyc_b.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(cycBJar))) {
            zos.putNextEntry(new ZipEntry("com/t26loading/clean2/CycB.class"));
            zos.write(buildSimpleClass("com/t26loading/clean2/CycB", "com/t26loading/clean2/CycA", null, false));
            zos.closeEntry();
        }

        List<ForgeModDiscoverer.ExternalModEntry> input = List.of(
                dummyLibEntry("leaf", leafJar),
                dummyLibEntry("mid", midJar),
                dummyLibEntry("root", rootJar),
                dummyLibEntry("cyc_a", cycAJar),
                dummyLibEntry("cyc_b", cycBJar)
        );

        List<ForgeModDiscoverer.ExternalModEntry> sorted =
                ArtynisPatchInstaller.sortEntriesByClassHierarchy(input, mapper);
        List<String> ids = sorted.stream().map(ForgeModDiscoverer.ExternalModEntry::primaryModId).toList();
        assertEquals(5, ids.size(), "Topological sort must retain all entries even when a cycle exists: " + ids);
        assertTrue(ids.indexOf("root") < ids.indexOf("mid") && ids.indexOf("mid") < ids.indexOf("leaf"),
                "Parent interfaces/superclasses must precede implementing child jars: " + ids);
    }

    @Test
    void testLoadingOrderVerifiedCleanLanguageLoadingProviderIgnoresMismatchedWorkerTccl() throws Exception {
        List<String> loadedProviders = new ArrayList<>();
        Throwable[] failure = new Throwable[1];
        Thread worker = new Thread(() -> {
            try (URLClassLoader emptyTccl = new URLClassLoader(new URL[0], null)) {
                Thread.currentThread().setContextClassLoader(emptyTccl);
                LanguageLoadingProvider provider = new LanguageLoadingProvider();
                loadedProviders.addAll(provider.applyForEach(IModLanguageProvider::name).toList());
            } catch (Throwable t) {
                failure[0] = t;
            }
        }, "t26-loading-tccl-probe");
        worker.start();
        worker.join(10_000L);
        assertNull(failure[0], () -> "LanguageLoadingProvider failed under isolated worker TCCL: " + failure[0]);
        assertTrue(loadedProviders.contains("javafml") && loadedProviders.contains("minecraft"),
                "LanguageLoadingProvider must discover providers via its defining classloader rather than worker TCCL: " + loadedProviders);
    }

    private static ForgeModDiscoverer.ExternalModEntry dummyLibEntry(String id, Path jar) throws IOException {
        return new ForgeModDiscoverer.ExternalModEntry(
                jar,
                ForgeModDiscoverer.sha256File(jar),
                id,
                List.of(),
                IModFile.Type.GAMELIBRARY,
                false,
                List.of(),
                false,
                List.of(),
                List.of()
        );
    }

    private static byte[] buildInterfaceWithDefaultMethods(String internalName, List<String> methodNames) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(
                Opcodes.V17,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_INTERFACE,
                internalName,
                null,
                "java/lang/Object",
                null
        );
        for (String mName : methodNames) {
            MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, mName, "()Ljava/lang/String;", null, null);
            mv.visitCode();
            mv.visitLdcInsn(mName);
            mv.visitInsn(Opcodes.ARETURN);
            mv.visitMaxs(1, 1);
            mv.visitEnd();
        }
        cw.visitEnd();
        return cw.toByteArray();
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