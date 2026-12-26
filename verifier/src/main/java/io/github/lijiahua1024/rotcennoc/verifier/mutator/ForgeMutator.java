package io.github.lijiahua1024.rotcennoc.verifier.mutator;

import com.google.gson.Gson;
import io.github.lijiahua1024.rotcennoc.verifier.setup.ForgeEnvSetup;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Source-level Forge mutator (改坏工具).
 *
 * Given a mutation spec (single Forge patch hunk reversal or targeted sabotage edit),
 * extracts the official SRG-named source from ForgeGradle's patched.jar (or Forge API sources),
 * applies the exact edit, compiles with JDK 17 javac, verifies bytecode changed,
 * and builds an isolated mutated Forge server or universal jar.
 */
public final class ForgeMutator {
    private final ForgeEnvSetup env;
    private final List<String> compileClasspath;

    public ForgeMutator(ForgeEnvSetup env) throws IOException {
        this.env = env;
        this.compileClasspath = buildCompileClasspath(env);
    }

    public record Edit(
            String type,          // "replace" or "revertPatchHunk"
            String find,          // for "replace": exact snippet to find in SRG source
            String replaceWith,   // for "replace": replacement snippet
            Integer hunkIndex     // for "revertPatchHunk": 1-based hunk index in userdev patches/<class>.java.patch
    ) {
    }

    public record MutationSpec(
            String id,
            String scenario,
            String category,      // e.g. "patch_revert", "adversarial", "unobservable"
            String targetJar,     // "server" (default, MC classes) or "universal" (Forge API classes)
            String className,     // internal path without .java, e.g. "net/minecraft/world/entity/LivingEntity"
            String description,
            boolean expectedCatchable,
            String unobservableReason,
            List<Edit> edits
    ) {
        public String resolvedTargetJar() {
            return (targetJar == null || targetJar.isBlank()) ? "server" : targetJar;
        }
    }

    public record MutatedBuild(
            String id,
            Path mutatedServerJar,
            Path mutatedUniversalJar,
            int replacedClassCount
    ) {
    }

    public record BuildTimings(
            double extractEditMs,
            double javacMs,
            double repackageJarMs,
            double totalBuildMs
    ) {
    }

    public record TimedMutatedBuild(
            MutatedBuild build,
            BuildTimings timings,
            Map<String, byte[]> compiledClasses
    ) {
    }

    public record CompiledClasses(
            String className,
            String targetJar,
            Map<String, byte[]> classes,
            double extractEditMs,
            double javacMs
    ) {
    }

    public static List<MutationSpec> loadCatalog(Path file) throws IOException {
        MutationSpec[] specs = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8), MutationSpec[].class);
        if (specs == null) {
            throw new IllegalArgumentException("Empty mutation catalog: " + file);
        }
        return List.of(specs);
    }

    public MutatedBuild build(MutationSpec spec, Path outDir) throws IOException, InterruptedException {
        return buildTimed(spec, outDir).build();
    }

    public TimedMutatedBuild buildTimed(MutationSpec spec, Path outDir) throws IOException, InterruptedException {
        long tStart = System.nanoTime();
        CompiledClasses compiled = compileMutatedClasses(spec, outDir);
        boolean isUniversal = "universal".equals(spec.resolvedTargetJar());
        Path baseJar = isUniversal ? env.forgeUniversalJar() : env.forgeServerJar();

        long tRepack0 = System.nanoTime();
        Path outJar = outDir.resolve(isUniversal ? "mutated-universal.jar" : "mutated-server.jar");
        repackageJar(baseJar, outJar, spec.className(), compiled.classes());
        double repackMs = (System.nanoTime() - tRepack0) / 1_000_000.0;
        double totalMs = (System.nanoTime() - tStart) / 1_000_000.0;

        MutatedBuild mb = new MutatedBuild(spec.id(), isUniversal ? null : outJar, isUniversal ? outJar : null,
                compiled.classes().size());
        return new TimedMutatedBuild(mb,
                new BuildTimings(compiled.extractEditMs(), compiled.javacMs(), repackMs, totalMs),
                compiled.classes());
    }

    public CompiledClasses compileMutatedClasses(MutationSpec spec, Path outDir) throws IOException, InterruptedException {
        Files.createDirectories(outDir);
        long t0 = System.nanoTime();
        boolean isUniversal = "universal".equals(spec.resolvedTargetJar());
        Path sourceZip = isUniversal ? env.forgeApiSourcesJar() : env.patchedSourcesJar();
        String javaEntry = spec.className() + ".java";
        String source = readZipText(sourceZip, javaEntry);
        if (source == null) {
            throw new IllegalArgumentException("Source entry not found in " + sourceZip + ": " + javaEntry);
        }

        String originalNormalized = normalizeLf(source);
        String mutated = originalNormalized;
        for (Edit edit : spec.edits()) {
            mutated = applyEdit(spec, mutated, edit);
        }
        if (mutated.equals(originalNormalized)) {
            throw new IllegalStateException("Mutation " + spec.id() + " produced no source change");
        }

        Path srcRoot = outDir.resolve("src");
        Path clsRoot = outDir.resolve("classes");
        Path javaFile = srcRoot.resolve(javaEntry);
        Files.createDirectories(javaFile.getParent());
        Files.createDirectories(clsRoot);
        Files.writeString(javaFile, mutated, StandardCharsets.UTF_8);
        double extractEditMs = (System.nanoTime() - t0) / 1_000_000.0;

        long tCompile0 = System.nanoTime();
        compile(javaFile, clsRoot, outDir.resolve("javac.log"));
        Map<String, byte[]> compiled = readCompiledClasses(clsRoot);
        double javacMs = (System.nanoTime() - tCompile0) / 1_000_000.0;

        String mainClassEntry = spec.className() + ".class";
        if (!compiled.containsKey(mainClassEntry)) {
            throw new IllegalStateException("Compiled output missing " + mainClassEntry + " for " + spec.id());
        }

        Path baseJar = isUniversal ? env.forgeUniversalJar() : env.forgeServerJar();
        byte[] originalMainBytes = readZipBytes(baseJar, mainClassEntry);
        if (originalMainBytes != null && Arrays.equals(originalMainBytes, compiled.get(mainClassEntry))) {
            throw new IllegalStateException("Mutation " + spec.id() + " compiled to identical bytecode for " + mainClassEntry);
        }
        return new CompiledClasses(spec.className(), spec.resolvedTargetJar(), compiled, extractEditMs, javacMs);
    }

    public CompiledClasses compileCleanClasses(String className, String targetJar, Path outDir)
            throws IOException, InterruptedException {
        Files.createDirectories(outDir);
        long t0 = System.nanoTime();
        boolean isUniversal = "universal".equals(targetJar);
        Path sourceZip = isUniversal ? env.forgeApiSourcesJar() : env.patchedSourcesJar();
        String javaEntry = className + ".java";
        String source = readZipText(sourceZip, javaEntry);
        if (source == null) {
            throw new IllegalArgumentException("Source entry not found in " + sourceZip + ": " + javaEntry);
        }
        Path srcRoot = outDir.resolve("src");
        Path clsRoot = outDir.resolve("classes");
        Path javaFile = srcRoot.resolve(javaEntry);
        Files.createDirectories(javaFile.getParent());
        Files.createDirectories(clsRoot);
        Files.writeString(javaFile, normalizeLf(source), StandardCharsets.UTF_8);
        double extractMs = (System.nanoTime() - t0) / 1_000_000.0;

        long tCompile0 = System.nanoTime();
        compile(javaFile, clsRoot, outDir.resolve("javac.log"));
        Map<String, byte[]> compiled = readCompiledClasses(clsRoot);
        double javacMs = (System.nanoTime() - tCompile0) / 1_000_000.0;
        return new CompiledClasses(className, isUniversal ? "universal" : "server", compiled, extractMs, javacMs);
    }

    private static Map<String, byte[]> readCompiledClasses(Path clsRoot) throws IOException {
        Map<String, byte[]> compiled = new HashMap<>();
        try (Stream<Path> stream = Files.walk(clsRoot)) {
            for (Path p : stream.filter(f -> f.toString().endsWith(".class")).toList()) {
                String rel = clsRoot.relativize(p).toString().replace('\\', '/');
                compiled.put(rel, Files.readAllBytes(p));
            }
        }
        return compiled;
    }

    private String applyEdit(MutationSpec spec, String source, Edit edit) throws IOException {
        if ("replace".equals(edit.type())) {
            String needle = normalizeLf(edit.find());
            String replacement = normalizeLf(edit.replaceWith());
            int first = source.indexOf(needle);
            if (first < 0) {
                throw new IllegalStateException("Mutation " + spec.id() + " find snippet not found in " + spec.className()
                        + ":\n" + needle);
            }
            if (source.indexOf(needle, first + 1) >= 0) {
                throw new IllegalStateException("Mutation " + spec.id() + " find snippet is ambiguous (>1 match) in "
                        + spec.className() + ":\n" + needle);
            }
            return source.substring(0, first) + replacement + source.substring(first + needle.length());
        }
        if ("revertPatchHunk".equals(edit.type())) {
            if (edit.hunkIndex() == null || edit.hunkIndex() < 1) {
                throw new IllegalArgumentException("Mutation " + spec.id() + " requires positive hunkIndex");
            }
            String patchEntry = "patches/" + spec.className() + ".java.patch";
            String patchText = readZipText(env.userdevJar(), patchEntry);
            if (patchText == null) {
                throw new IllegalStateException("Patch not found in userdev jar: " + patchEntry);
            }
            return reverseUnifiedHunk(spec.id(), source, normalizeLf(patchText), edit.hunkIndex());
        }
        throw new IllegalArgumentException("Unsupported edit type: " + edit.type());
    }

    /**
     * Parses a unified diff patch and reverses a single 1-based hunk against patched source.
     * In the patched source, context (' ') and added ('+') lines exist; reverting replaces them
     * with context (' ') and removed ('-') lines.
     */
    static String reverseUnifiedHunk(String id, String patchedSource, String patchText, int hunkIndex) {
        List<String> patchLines = Arrays.asList(patchText.split("\n", -1));
        List<List<String>> hunks = new ArrayList<>();
        List<String> current = null;
        for (String line : patchLines) {
            if (line.startsWith("@@ ")) {
                current = new ArrayList<>();
                hunks.add(current);
            } else if (current != null) {
                if (line.startsWith("--- ") || line.startsWith("+++ ")) {
                    continue;
                }
                if (line.startsWith(" ") || line.startsWith("+") || line.startsWith("-")) {
                    current.add(line);
                }
            }
        }
        if (hunkIndex > hunks.size()) {
            throw new IllegalArgumentException("Mutation " + id + " requested hunk #" + hunkIndex
                    + " but patch only has " + hunks.size() + " hunks");
        }
        List<String> hunk = hunks.get(hunkIndex - 1);
        StringBuilder patchedBlock = new StringBuilder();
        StringBuilder vanillaBlock = new StringBuilder();
        for (String hl : hunk) {
            char prefix = hl.charAt(0);
            String body = hl.substring(1);
            if (prefix == ' ') {
                patchedBlock.append(body).append('\n');
                vanillaBlock.append(body).append('\n');
            } else if (prefix == '+') {
                patchedBlock.append(body).append('\n');
            } else if (prefix == '-') {
                vanillaBlock.append(body).append('\n');
            }
        }
        String find = patchedBlock.toString();
        String replace = vanillaBlock.toString();
        int idx = patchedSource.indexOf(find);
        if (idx < 0) {
            // Trim trailing newline mismatch at EOF if needed
            String findTrim = find.endsWith("\n") ? find.substring(0, find.length() - 1) : find;
            String repTrim = replace.endsWith("\n") ? replace.substring(0, replace.length() - 1) : replace;
            idx = patchedSource.indexOf(findTrim);
            if (idx < 0) {
                throw new IllegalStateException("Mutation " + id + " hunk #" + hunkIndex + " not found in patched source:\n" + find);
            }
            if (patchedSource.indexOf(findTrim, idx + 1) >= 0) {
                throw new IllegalStateException("Mutation " + id + " hunk #" + hunkIndex + " matched multiple locations");
            }
            return patchedSource.substring(0, idx) + repTrim + patchedSource.substring(idx + findTrim.length());
        }
        if (patchedSource.indexOf(find, idx + 1) >= 0) {
            throw new IllegalStateException("Mutation " + id + " hunk #" + hunkIndex + " matched multiple locations");
        }
        return patchedSource.substring(0, idx) + replace + patchedSource.substring(idx + find.length());
    }

    private void compile(Path javaFile, Path outDir, Path logFile) throws IOException, InterruptedException {
        List<String> cmd = new ArrayList<>();
        cmd.add(env.javac17Exe().toString());
        cmd.add("-encoding");
        cmd.add("UTF-8");
        cmd.add("--release");
        cmd.add("17");
        cmd.add("-proc:none");
        cmd.add("-cp");
        cmd.add(String.join(File.pathSeparator, compileClasspath));
        cmd.add("-d");
        cmd.add(outDir.toString());
        cmd.add(javaFile.toString());

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        pb.redirectOutput(logFile.toFile());
        int rc = pb.start().waitFor();
        if (rc != 0) {
            String log = Files.readString(logFile, StandardCharsets.UTF_8);
            throw new IllegalStateException("javac failed (exit " + rc + ") compiling " + javaFile + ":\n" + log);
        }
    }

    private static void repackageJar(Path baseJar, Path outJar, String internalClassName,
                                     Map<String, byte[]> replacementClasses) throws IOException {
        String mainEntry = internalClassName + ".class";
        String innerPrefix = internalClassName + "$";
        try (JarFile in = new JarFile(baseJar.toFile());
             JarOutputStream out = new JarOutputStream(Files.newOutputStream(outJar))) {
            Enumeration<JarEntry> entries = in.entries();
            while (entries.hasMoreElements()) {
                JarEntry je = entries.nextElement();
                String name = je.getName();
                if (name.equals(mainEntry) || (name.startsWith(innerPrefix) && name.endsWith(".class"))) {
                    continue;
                }
                JarEntry copy = new JarEntry(name);
                out.putNextEntry(copy);
                if (!je.isDirectory()) {
                    try (InputStream is = in.getInputStream(je)) {
                        is.transferTo(out);
                    }
                }
                out.closeEntry();
            }
            for (Map.Entry<String, byte[]> rep : replacementClasses.entrySet()) {
                out.putNextEntry(new JarEntry(rep.getKey()));
                out.write(rep.getValue());
                out.closeEntry();
            }
        }
    }

    private static List<String> buildCompileClasspath(ForgeEnvSetup env) throws IOException {
        List<String> cp = new ArrayList<>();
        cp.add(env.forgeServerJar().toString());
        cp.add(env.forgeUniversalJar().toString());
        cp.add(env.vanillaSrgServerJar().toString());
        try {
            var codeSource = org.jetbrains.annotations.Nullable.class.getProtectionDomain().getCodeSource();
            if (codeSource != null) {
                cp.add(Path.of(codeSource.getLocation().toURI()).toString());
            }
        } catch (Exception e) {
            throw new IOException("Cannot locate org.jetbrains.annotations jar", e);
        }
        Path libsDir = env.forgeServerDir().resolve("libraries");
        try (Stream<Path> s = Files.walk(libsDir)) {
            s.filter(p -> p.toString().endsWith(".jar"))
                    .filter(p -> !p.equals(env.forgeServerJar()))
                    .filter(p -> !p.equals(env.forgeUniversalJar()))
                    .filter(p -> !p.equals(env.vanillaSrgServerJar()))
                    .filter(p -> !p.getFileName().toString().contains("-slim.jar"))
                    .sorted()
                    .forEach(p -> cp.add(p.toString()));
        }
        return cp;
    }

    private static String readZipText(Path zipPath, String entryName) throws IOException {
        byte[] bytes = readZipBytes(zipPath, entryName);
        return bytes == null ? null : new String(bytes, StandardCharsets.UTF_8);
    }

    private static byte[] readZipBytes(Path zipPath, String entryName) throws IOException {
        try (ZipFile zf = new ZipFile(zipPath.toFile())) {
            ZipEntry entry = zf.getEntry(entryName);
            if (entry == null) {
                return null;
            }
            try (InputStream is = zf.getInputStream(entry)) {
                return is.readAllBytes();
            }
        }
    }

    private static String normalizeLf(String s) {
        return s.replace("\r\n", "\n");
    }
}
