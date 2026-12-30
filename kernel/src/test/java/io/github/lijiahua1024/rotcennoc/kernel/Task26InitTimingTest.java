package io.github.lijiahua1024.rotcennoc.kernel;

import cpw.mods.modlauncher.api.IEnvironment;
import cpw.mods.modlauncher.api.INameMappingService;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatAdapter;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatContext;
import io.github.lijiahua1024.rotcennoc.kernel.api.compat.CompatModView;
import io.github.lijiahua1024.rotcennoc.kernel.compat.CompatManager;
import io.github.lijiahua1024.rotcennoc.kernel.compat.CompatPackLoader;
import io.github.lijiahua1024.rotcennoc.kernel.fml.ArtynisFmlBootstrap;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.loading.FMLLoader;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.fml.loading.JarVersionLookupHandler;
import net.minecraftforge.fml.loading.LanguageLoadingProvider;
import net.minecraftforge.fml.loading.moddiscovery.ModFile;
import net.minecraftforge.forgespi.Environment;
import net.minecraftforge.forgespi.language.ModFileScanData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Task 26 (init direction) JUnit reproduction and clean-path verification suite.
 * Every test method includes the direction identifier (t26Init).
 */
public final class Task26InitTimingTest {

    public static final List<String> PRELAUNCH_ACCEPTED_MUTATIONS = new ArrayList<>();

    @AfterEach
    void resetFmlBootstrapStatics() throws Exception {
        PRELAUNCH_ACCEPTED_MUTATIONS.clear();
        setStaticField(ArtynisFmlBootstrap.class, "finalized", false);
        setStaticField(ArtynisFmlBootstrap.class, "backgroundScanStarted", false);
        setStaticField(ArtynisFmlBootstrap.class, "pendingScanModList", null);
        setStaticField(ArtynisFmlBootstrap.class, "pendingScanModFiles", null);
    }

    @Test
    void t26InitCleanC2FmlSrgMappingSwitchOrder(@TempDir Path tmp) {
        Map<String, Object> versionArgs = new LinkedHashMap<>();
        versionArgs.put("forgeVersion", "47.4.32");
        versionArgs.put("fmlVersion", "47.4.32");
        versionArgs.put("mcVersion", "1.20.1");
        versionArgs.put("mcpVersion", "20230612.114412");
        versionArgs.put("forgeGroup", "net.minecraftforge");
        versionArgs.put("launchTarget", "forgeserver");

        FMLLoader.initForArtynis(Dist.DEDICATED_SERVER, tmp, versionArgs, null, null);
        assertTrue(FMLLoader.getNameFunction("srg").isEmpty(),
                "SRG name function must stay empty during early coremod phase so ASMAPI keeps SRG identifiers");

        BiFunction<INameMappingService.Domain, String, String> runtimeFn = (domain, srg) -> switch (domain) {
            case METHOD -> "m_135889_".equals(srg) ? "method_12851" : srg;
            case FIELD -> "f_135867_".equals(srg) ? "field_13358" : srg;
            case CLASS -> "net.minecraft.server.Bootstrap".equals(srg) ? "net.minecraft.class_2966" : srg;
        };
        FMLLoader.setSrgNameFunctionForArtynis(runtimeFn);

        Optional<BiFunction<INameMappingService.Domain, String, String>> resolved = FMLLoader.getNameFunction("srg");
        assertTrue(resolved.isPresent(), "Runtime SRG->Intermediary mapping must activate immediately after PatchEngine");
        assertEquals("method_12851", resolved.get().apply(INameMappingService.Domain.METHOD, "m_135889_"));
        assertEquals("field_13358", resolved.get().apply(INameMappingService.Domain.FIELD, "f_135867_"));
    }

    @Test
    void t26InitCleanC4JarVersionLookupPrefersPackageSectionOverMainAttributes(@TempDir Path tmp) throws Exception {
        Manifest mf = new Manifest();
        mf.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        mf.getMainAttributes().put(Attributes.Name.IMPLEMENTATION_VERSION, "47.4.32");

        Attributes javaFmlSection = new Attributes();
        javaFmlSection.put(Attributes.Name.IMPLEMENTATION_VERSION, "47.4");
        mf.getEntries().put("t26/init/pkg47/", javaFmlSection);

        Attributes mcLangSection = new Attributes();
        mcLangSection.put(Attributes.Name.IMPLEMENTATION_VERSION, "1");
        mf.getEntries().put("t26/init/pkgmc/", mcLangSection);

        Path jarPath = tmp.resolve("t26_init_manifest_probe.jar");
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(jarPath), mf)) {
            writeJarEntry(jos, "t26/init/pkg47/JavaFmlProbe.class", buildEmptyClass("t26/init/pkg47/JavaFmlProbe", null));
            writeJarEntry(jos, "t26/init/pkgmc/McLangProbe.class", buildEmptyClass("t26/init/pkgmc/McLangProbe", null));
            writeJarEntry(jos, "t26/init/pkgmain/MainFallbackProbe.class", buildEmptyClass("t26/init/pkgmain/MainFallbackProbe", null));
        }

        try (URLClassLoader ucl = new URLClassLoader(new URL[]{jarPath.toUri().toURL()}, null)) {
            Class<?> javaFmlCls = Class.forName("t26.init.pkg47.JavaFmlProbe", false, ucl);
            Class<?> mcLangCls = Class.forName("t26.init.pkgmc.McLangProbe", false, ucl);
            Class<?> mainCls = Class.forName("t26.init.pkgmain.MainFallbackProbe", false, ucl);

            assertEquals(Optional.of("47.4"), JarVersionLookupHandler.getImplementationVersion(javaFmlCls));
            assertEquals(Optional.of("1"), JarVersionLookupHandler.getImplementationVersion(mcLangCls));
            assertEquals(Optional.of("47.4.32"), JarVersionLookupHandler.getImplementationVersion(mainCls));
        }
    }

    @Test
    void t26InitDefect4ModFileGetScanResultAvailableBeforeStartBackgroundScan(@TempDir Path tmp) throws Exception {
        ensureHeadlessFmlEnvironment(tmp);

        Path modJar = tmp.resolve("t26_init_scan_mod.jar");
        Manifest mf = new Manifest();
        mf.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        String modsToml = """
                modLoader="javafml"
                loaderVersion="[47,)"
                license="LGPL-2.1-only"
                [[mods]]
                modId="t26_init_scan_mod"
                version="0.1.0"
                displayName="T26 Init Scan Mod"
                """;
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(modJar), mf)) {
            writeJarEntry(jos, "META-INF/mods.toml", modsToml.getBytes(StandardCharsets.UTF_8));
            writeJarEntry(jos, "t26/init/scan/T26InitScanMod.class",
                    buildEmptyClass("t26/init/scan/T26InitScanMod", "t26_init_scan_mod"));
        }

        ModFile modFile = ArtynisFmlBootstrap.createRemappedExternalModFile(modJar, "t26_init_scan_mod", false);
        ArtynisFmlBootstrap.finalizeWithModFiles(List.of(modFile), List.of());

        ModFileScanData scanData = modFile.getScanResult();
        assertNotNull(scanData,
                "INIT-4: ModFile.getScanResult() returned null before startBackgroundScan() (causes NPE in IMixinConnector.connect())");
        boolean foundModAnn = scanData.getAnnotations().stream()
                .anyMatch(a -> "t26.init.scan.T26InitScanMod".equals(a.clazz().getClassName()));
        assertTrue(foundModAnn, "INIT-4: On-demand ModFileScanData must contain @Mod annotation for t26_init_scan_mod");
    }

    @Test
    void t26InitDefect5CompatLateKeepVanillaAndTransformerRejectedInPreLaunch(@TempDir Path tmp) throws Exception {
        Map<String, byte[]> patched = new HashMap<>();
        patched.put("example.LateTarget", buildEmptyClass("example/LateTarget", null));

        String descriptorJson = """
                {
                  "schema_version": 1,
                  "id": "t26_init_late_compat",
                  "version": "1.0.0",
                  "targets": [
                    { "mod_id": "t26_init_demo", "loader": "fabric", "version_range": ">=0.1.0" }
                  ],
                  "entrypoints": [
                    "io.github.lijiahua1024.rotcennoc.kernel.Task26InitTimingTest$LateMutatingCompatAdapter"
                  ]
                }
                """;
        Path dirPack = tmp.resolve("compat/t26_init_late_compat");
        Files.createDirectories(dirPack.resolve("META-INF"));
        Files.writeString(dirPack.resolve(CompatPackLoader.DESCRIPTOR_PATH), descriptorJson, StandardCharsets.UTF_8);

        CompatPackLoader.DiscoveredPack pack = CompatPackLoader.loadFromPath(dirPack, true).orElseThrow();
        CompatModView modView = new CompatManager.SimpleModView(Map.of("t26_init_demo", "0.1.0"), Map.of());
        CompatManager mgr = CompatManager.createForTest(
                "server", modView, Map.of(), patched,
                name -> patched.get(name.replace('/', '.')), null, null, true
        );
        Set<String> modified = new HashSet<>();
        mgr.activateAndRunPhase1(List.of(pack), p -> {}, getClass().getClassLoader(), modified);
        mgr.applyPostAutoAdapt(modified);
        mgr.applyPostForgeRemap();
        mgr.registerMixinsAndPreLaunch();

        assertTrue(PRELAUNCH_ACCEPTED_MUTATIONS.isEmpty(),
                "INIT-5: Post-commit keepMethodVanilla/keepFieldVanilla/registerClassTransformer inside onPreLaunch must throw IllegalStateException, but silently accepted: "
                        + PRELAUNCH_ACCEPTED_MUTATIONS);
    }

    public static final class LateMutatingCompatAdapter implements CompatAdapter {
        @Override
        public void register(CompatContext context) {
        }

        @Override
        public void onPreLaunch(CompatContext context) {
            try {
                context.keepMethodVanilla("example/LateTarget", "<init>()V", "late keepMethodVanilla");
                PRELAUNCH_ACCEPTED_MUTATIONS.add("keepMethodVanilla");
            } catch (IllegalStateException expected) {
            }
            try {
                context.keepFieldVanilla("example/LateTarget", "lateField", "late keepFieldVanilla");
                PRELAUNCH_ACCEPTED_MUTATIONS.add("keepFieldVanilla");
            } catch (IllegalStateException expected) {
            }
            try {
                context.registerClassTransformer(Set.of("example/LateTarget"), (internalName, cn, ctx) -> false);
                PRELAUNCH_ACCEPTED_MUTATIONS.add("registerClassTransformer");
            } catch (IllegalStateException expected) {
            }
        }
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

    private static byte[] buildEmptyClass(String internalName, String forgeModId) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        if (forgeModId != null) {
            AnnotationVisitor av = cw.visitAnnotation("Lnet/minecraftforge/fml/common/Mod;", true);
            av.visit("value", forgeModId);
            av.visitEnd();
        }
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(1, 1);
        mv.visitEnd();
        cw.visitEnd();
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
