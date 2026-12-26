package io.github.lijiahua1024.rotcennoc.kernel.remap;

import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchManifest;
import org.objectweb.asm.commons.Remapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Remaps the real Forge 47.4.32 universal jar and Forge-added Minecraft inner classes
 * from SRG to Fabric Intermediary, caching outputs under .cache/remapped/, and collects
 * Forge's non-conflicting runtime dependency jars for KnotClassLoader classpath injection.
 */
public final class ForgeApiRemapper {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-forge-remap");
    private static final String STAMP_VERSION = "v4-srg-intermediary-47.4.32-sam-fallback";

    // Forge runtime dependency jars (excluding ASM, Sponge Mixin, and bootstraplauncher which Fabric provides)
    private static final List<String> FORGE_RUNTIME_LIB_REL_PATHS = List.of(
            "cpw/mods/securejarhandler/2.1.10/securejarhandler-2.1.10.jar",
            "cpw/mods/modlauncher/10.0.9/modlauncher-10.0.9.jar",
            "net/minecraftforge/eventbus/6.2.33/eventbus-6.2.33.jar",
            "net/minecraftforge/forgespi/7.0.1/forgespi-7.0.1.jar",
            "net/minecraftforge/fmlcore/1.20.1-47.4.32/fmlcore-1.20.1-47.4.32.jar",
            "net/minecraftforge/fmlloader/1.20.1-47.4.32/fmlloader-1.20.1-47.4.32.jar",
            "net/minecraftforge/fmlearlydisplay/1.20.1-47.4.32/fmlearlydisplay-1.20.1-47.4.32.jar",
            "net/minecraftforge/javafmllanguage/1.20.1-47.4.32/javafmllanguage-1.20.1-47.4.32.jar",
            "net/minecraftforge/lowcodelanguage/1.20.1-47.4.32/lowcodelanguage-1.20.1-47.4.32.jar",
            "net/minecraftforge/mclanguage/1.20.1-47.4.32/mclanguage-1.20.1-47.4.32.jar",
            "net/minecraftforge/mergetool/1.1.5/mergetool-1.1.5-api.jar",
            "net/minecraftforge/accesstransformers/8.0.4/accesstransformers-8.0.4.jar",
            "net/minecraftforge/coremods/5.2.4/coremods-5.2.4.jar",
            "net/minecraftforge/unsafe/0.2.0/unsafe-0.2.0.jar",
            "net/minecraftforge/JarJarFileSystems/0.3.19/JarJarFileSystems-0.3.19.jar",
            "net/minecraftforge/JarJarMetadata/0.3.19/JarJarMetadata-0.3.19.jar",
            "net/minecraftforge/JarJarSelector/0.3.19/JarJarSelector-0.3.19.jar",
            "com/electronwill/night-config/core/3.6.4/core-3.6.4.jar",
            "com/electronwill/night-config/toml/3.6.4/toml-3.6.4.jar",
            "org/apache/maven/maven-artifact/3.8.5/maven-artifact-3.8.5.jar",
            "net/jodah/typetools/0.6.3/typetools-0.6.3.jar",
            "org/antlr/antlr4-runtime/4.9.1/antlr4-runtime-4.9.1.jar",
            "net/minecrell/terminalconsoleappender/1.2.0/terminalconsoleappender-1.2.0.jar",
            "org/jline/jline-reader/3.12.1/jline-reader-3.12.1.jar",
            "org/jline/jline-terminal/3.12.1/jline-terminal-3.12.1.jar",
            "org/openjdk/nashorn/nashorn-core/15.4/nashorn-core-15.4.jar"
    );

    public record PreparedClasspath(Path remappedForgeUniversal, Path remappedAddedMcClasses, List<Path> runtimeLibs) {}

    public static PreparedClasspath prepare(SrgToIntermediaryMapper mapper, Remapper remapper, PatchManifest manifest) throws IOException {
        Path outDir = KernelConfig.remappedCacheDir();
        Files.createDirectories(outDir);

        Path universalOut = outDir.resolve("forge-1.20.1-47.4.32-universal-intermediary.jar");
        Path addedMcOut = outDir.resolve("forge-1.20.1-47.4.32-added-mc-intermediary.jar");
        Path stampFile = outDir.resolve("remap.stamp");

        Path universalSrc = KernelConfig.forgeUniversalJar();
        Path forgeClientSrc = KernelConfig.forgeClientJar();
        String expectedStamp = STAMP_VERSION + "|" + Files.size(universalSrc) + "|" + Files.size(forgeClientSrc) + "|" + manifest.addedClasses().size();

        boolean upToDate = Files.exists(universalOut) && Files.exists(addedMcOut) && Files.exists(stampFile)
                && expectedStamp.equals(Files.readString(stampFile, StandardCharsets.UTF_8).trim());

        if (!upToDate) {
            long t0 = System.currentTimeMillis();
            int uClasses = remapWholeJar(universalSrc, universalOut, mapper, remapper);
            int aClasses = remapSelectedClasses(forgeClientSrc, addedMcOut, manifest.addedClasses(), mapper, remapper);
            Files.writeString(stampFile, expectedStamp, StandardCharsets.UTF_8);
            LOGGER.info("Remapped Forge universal ({} classes) and Forge-added MC classes ({} classes) in {}ms",
                    uClasses, aClasses, System.currentTimeMillis() - t0);
        }

        List<Path> libs = new ArrayList<>();
        Path libsRoot = KernelConfig.forgeLibrariesDir();
        for (String rel : FORGE_RUNTIME_LIB_REL_PATHS) {
            Path p = libsRoot.resolve(rel);
            if (Files.exists(p)) {
                libs.add(p);
            } else {
                LOGGER.warn("Optional Forge runtime library not found at {}", p);
            }
        }
        return new PreparedClasspath(universalOut, addedMcOut, libs);
    }

    private static int remapWholeJar(Path srcJar, Path dstJar, SrgToIntermediaryMapper mapper, Remapper remapper) throws IOException {
        Path tmp = dstJar.resolveSibling(dstJar.getFileName() + ".tmp");
        int count = 0;
        try (ZipFile zf = new ZipFile(srcJar.toFile());
             JarOutputStream jos = new JarOutputStream(Files.newOutputStream(tmp))) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            Set<String> written = new HashSet<>();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (ze.isDirectory()) continue;
                String name = ze.getName();
                // Skip signature files since bytecode is remapped
                if (name.startsWith("META-INF/") && (name.endsWith(".SF") || name.endsWith(".DSA") || name.endsWith(".RSA") || name.equals("META-INF/MANIFEST.MF"))) {
                    continue;
                }
                byte[] raw;
                try (InputStream is = zf.getInputStream(ze)) {
                    raw = is.readAllBytes();
                }
                if (name.endsWith(".class")) {
                    String internal = name.substring(0, name.length() - 6);
                    String mappedInternal = mapper.mapClass(internal);
                    String outName = mappedInternal + ".class";
                    if (!written.add(outName)) continue;
                    byte[] remapped = mapper.remapClassToBytes(raw, remapper);
                    jos.putNextEntry(new JarEntry(outName));
                    jos.write(remapped);
                    jos.closeEntry();
                    count++;
                } else {
                    if (!written.add(name)) continue;
                    jos.putNextEntry(new JarEntry(name));
                    jos.write(raw);
                    jos.closeEntry();
                }
            }
        }
        Files.move(tmp, dstJar, StandardCopyOption.REPLACE_EXISTING);
        return count;
    }

    private static int remapSelectedClasses(
            Path forgeClientJar, Path dstJar, List<PatchManifest.AddedClassEntry> addedClasses,
            SrgToIntermediaryMapper mapper, Remapper remapper
    ) throws IOException {
        Path tmp = dstJar.resolveSibling(dstJar.getFileName() + ".tmp");
        int count = 0;
        try (ZipFile zf = new ZipFile(forgeClientJar.toFile());
             JarOutputStream jos = new JarOutputStream(Files.newOutputStream(tmp))) {
            for (PatchManifest.AddedClassEntry ac : addedClasses) {
                ZipEntry ze = zf.getEntry(ac.moj() + ".class");
                if (ze == null) {
                    throw new IllegalStateException("Missing Forge-added class in forge-client jar: " + ac.moj());
                }
                byte[] raw;
                try (InputStream is = zf.getInputStream(ze)) {
                    raw = is.readAllBytes();
                }
                byte[] remapped = mapper.remapClassToBytes(raw, remapper);
                jos.putNextEntry(new JarEntry(ac.inter() + ".class"));
                jos.write(remapped);
                jos.closeEntry();
                count++;
            }
        }
        Files.move(tmp, dstJar, StandardCopyOption.REPLACE_EXISTING);
        return count;
    }
}
