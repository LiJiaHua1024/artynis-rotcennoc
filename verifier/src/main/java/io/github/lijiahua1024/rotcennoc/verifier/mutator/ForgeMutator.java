package io.github.lijiahua1024.rotcennoc.verifier.mutator;

import com.google.gson.Gson;
import io.github.lijiahua1024.rotcennoc.verifier.setup.ForgeEnvSetup;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.FileObject;
import javax.tools.ForwardingJavaFileManager;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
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
 * applies the exact edit, compiles with JDK 17 (in-process JavaCompiler with fallback to javac),
 * verifies bytecode changed, and either returns compiled classes in memory (for fast hot-swap)
 * or builds an isolated mutated Forge server or universal jar (for restart mode).
 */
public final class ForgeMutator {
    private final ForgeEnvSetup env;
    private final boolean clientSide;
    private final List<String> compileClasspath;
    private final List<File> compileClasspathFiles;
    private final JavaCompiler inProcessCompiler;
    private final Map<String, String> sourceCache = new ConcurrentHashMap<>();
    private final Map<String, Map<String, byte[]>> cleanClassCache = new ConcurrentHashMap<>();
    private final Map<String, byte[]> baseMainClassCache = new ConcurrentHashMap<>();

    public ForgeMutator(ForgeEnvSetup env) throws IOException {
        this(env, false);
    }

    public ForgeMutator(ForgeEnvSetup env, boolean clientSide) throws IOException {
        this.env = env;
        this.clientSide = clientSide;
        this.compileClasspath = clientSide ? buildClientCompileClasspath(env) : buildCompileClasspath(env);
        this.compileClasspathFiles = this.compileClasspath.stream().map(File::new).toList();
        JavaCompiler sys = ToolProvider.getSystemJavaCompiler();
        this.inProcessCompiler = (sys != null && Runtime.version().feature() == 17) ? sys : null;
    }

    public static ForgeMutator forClient(ForgeEnvSetup env) throws IOException {
        return new ForgeMutator(env, true);
    }

    public record Edit(
            String type,          // "replace", "revertPatchHunk", or "revertPatchEdit"
            String find,          // for "replace": exact snippet to find in SRG source
            String replaceWith,   // for "replace": replacement snippet
            Integer hunkIndex,    // for "revertPatchHunk" / "revertPatchEdit": 1-based hunk index in userdev patch
            Integer editIndex,    // for "revertPatchEdit": 1-based contiguous edit block inside hunk
            Integer expectedNewStart // optional 1-based patched line number for disambiguating duplicate hunk matches
    ) {
        public Edit(String type, String find, String replaceWith, Integer hunkIndex) {
            this(type, find, replaceWith, hunkIndex, null, null);
        }
    }

    public record CompileResult(
            boolean ok,
            Map<String, byte[]> classes,
            List<String> errors
    ) {
    }

    public record ReverseEditResult(
            String mutatedSource,
            List<String> removedForgeLines,
            List<String> restoredVanillaLines,
            int matchedLine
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
        return buildTimed(spec, outDir, false);
    }

    public TimedMutatedBuild buildTimed(MutationSpec spec, Path outDir, boolean stripDebug) throws IOException, InterruptedException {
        long tStart = System.nanoTime();
        CompiledClasses compiled = compileMutatedClasses(spec, outDir);
        if (stripDebug) {
            compiled = stripCompiledDebug(compiled);
        }
        String target = spec.resolvedTargetJar();
        boolean isUniversal = "universal".equals(target);
        boolean isClient = "client".equals(target) || (clientSide && !isUniversal);
        Path baseJar = isUniversal
                ? (clientSide ? env.forgeClientUniversalJar() : env.forgeUniversalJar())
                : (isClient ? env.forgeClientJar() : env.forgeServerJar());

        long tRepack0 = System.nanoTime();
        String outName = isUniversal ? "mutated-universal.jar" : (isClient ? "mutated-client.jar" : "mutated-server.jar");
        Path outJar = outDir.resolve(outName);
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
        long t0 = System.nanoTime();
        boolean isUniversal = "universal".equals(spec.resolvedTargetJar());
        String originalNormalized = loadCleanSource(spec.className(), isUniversal);

        String mutated = originalNormalized;
        for (Edit edit : spec.edits()) {
            mutated = applyEdit(spec, mutated, edit);
        }
        if (mutated.equals(originalNormalized)) {
            throw new IllegalStateException("Mutation " + spec.id() + " produced no source change");
        }
        double extractEditMs = (System.nanoTime() - t0) / 1_000_000.0;

        long tCompile0 = System.nanoTime();
        Map<String, byte[]> compiled = compileSource(spec.className(), mutated, outDir);
        double javacMs = (System.nanoTime() - tCompile0) / 1_000_000.0;

        String mainClassEntry = spec.className() + ".class";
        if (!compiled.containsKey(mainClassEntry)) {
            throw new IllegalStateException("Compiled output missing " + mainClassEntry + " for " + spec.id());
        }

        if (!anyCompiledClassDiffersFromBase(spec.resolvedTargetJar(), compiled)) {
            throw new IllegalStateException("Mutation " + spec.id() + " compiled to identical bytecode for all classes of " + spec.className());
        }
        return new CompiledClasses(spec.className(), spec.resolvedTargetJar(), compiled, extractEditMs, javacMs);
    }

    /**
     * Removes debug attributes (SourceFile, LineNumberTable, LocalVariableTable, ...) from a compiled class.
     * Real reverts and behavior-preserving controls in the question pipeline both run debug-stripped, so stack
     * traces and line numbers cannot tell a reverted build from the control or exploit their shift direction.
     */
    public static byte[] stripDebugInfo(byte[] classBytes) {
        org.objectweb.asm.ClassReader cr = new org.objectweb.asm.ClassReader(classBytes);
        org.objectweb.asm.ClassWriter cw = new org.objectweb.asm.ClassWriter(0);
        cr.accept(cw, org.objectweb.asm.ClassReader.SKIP_DEBUG);
        return cw.toByteArray();
    }

    public static CompiledClasses stripCompiledDebug(CompiledClasses compiled) {
        Map<String, byte[]> stripped = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> e : compiled.classes().entrySet()) {
            stripped.put(e.getKey(), stripDebugInfo(e.getValue()));
        }
        return new CompiledClasses(compiled.className(), compiled.targetJar(), stripped,
                compiled.extractEditMs(), compiled.javacMs());
    }

    private boolean anyCompiledClassDiffersFromBase(String targetJar, Map<String, byte[]> compiled) throws IOException {
        boolean isUniversal = "universal".equals(targetJar);
        boolean isClient = "client".equals(targetJar) || (clientSide && !isUniversal);
        Path baseJar = isUniversal
                ? (clientSide ? env.forgeClientUniversalJar() : env.forgeUniversalJar())
                : (isClient ? env.forgeClientJar() : env.forgeServerJar());
        try (ZipFile zf = new ZipFile(baseJar.toFile())) {
            for (Map.Entry<String, byte[]> e : compiled.entrySet()) {
                ZipEntry ze = zf.getEntry(e.getKey());
                if (ze == null) {
                    return true;
                }
                try (InputStream is = zf.getInputStream(ze)) {
                    byte[] orig = is.readAllBytes();
                    if (!Arrays.equals(orig, e.getValue())) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Compiles (or returns cached, in-memory + disk-persisted) unmodified Forge-patched bytecode
     * for {@code className}, used as the diff baseline for ASM method-body splicing.
     */
    public Map<String, byte[]> getOrCompileCleanClasses(String className, String targetJar)
            throws IOException, InterruptedException {
        boolean isUniversal = "universal".equals(targetJar);
        String cacheKey = (clientSide ? "C:" : "S:") + (isUniversal ? "U:" : "M:") + className;
        Map<String, byte[]> cached = cleanClassCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        Path diskCache = cleanClassDiskCacheFile(className, isUniversal);
        if (Files.exists(diskCache)) {
            Map<String, byte[]> loaded = readClassZipCache(diskCache);
            if (!loaded.isEmpty()) {
                cleanClassCache.put(cacheKey, loaded);
                return loaded;
            }
        }
        String src = loadCleanSource(className, isUniversal);
        Map<String, byte[]> compiled = compileSource(className, src, null);
        writeClassZipCache(diskCache, compiled);
        cleanClassCache.put(cacheKey, compiled);
        return compiled;
    }

    private Path cleanClassDiskCacheFile(String className, boolean isUniversal) throws IOException {
        Path sourceZip = isUniversal ? env.forgeApiSourcesJar() : env.patchedSourcesJar();
        long size = Files.exists(sourceZip) ? Files.size(sourceZip) : 0L;
        String sideTag = clientSide ? "c" : "s";
        String bucket = ForgeEnvSetup.FORGE_FULL + "-" + sideTag + (isUniversal ? "u" : "m") + "-" + size;
        return env.cacheDir().resolve("clean-classes").resolve(bucket).resolve(className + ".zip");
    }

    private static Map<String, byte[]> readClassZipCache(Path zipPath) {
        Map<String, byte[]> out = new LinkedHashMap<>();
        try (ZipFile zf = new ZipFile(zipPath.toFile())) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (!ze.isDirectory() && ze.getName().endsWith(".class")) {
                    try (InputStream is = zf.getInputStream(ze)) {
                        out.put(ze.getName(), is.readAllBytes());
                    }
                }
            }
        } catch (IOException e) {
            System.err.println("[ForgeMutator] Warning: corrupt clean-class cache " + zipPath + ": " + e);
            return Map.of();
        }
        return out;
    }

    private static void writeClassZipCache(Path zipPath, Map<String, byte[]> classes) {
        try {
            if (zipPath.getParent() != null) {
                Files.createDirectories(zipPath.getParent());
            }
            Path tmp = zipPath.resolveSibling(zipPath.getFileName() + ".tmp");
            try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(Files.newOutputStream(tmp))) {
                for (Map.Entry<String, byte[]> e : classes.entrySet()) {
                    zos.putNextEntry(new ZipEntry(e.getKey()));
                    zos.write(e.getValue());
                    zos.closeEntry();
                }
            }
            Files.move(tmp, zipPath, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            System.err.println("[ForgeMutator] Warning: failed to write clean-class cache " + zipPath + ": " + e);
        }
    }

    public CompiledClasses compileCleanClasses(String className, String targetJar, Path outDir)
            throws IOException, InterruptedException {
        long t0 = System.nanoTime();
        boolean isUniversal = "universal".equals(targetJar);
        String source = loadCleanSource(className, isUniversal);
        double extractMs = (System.nanoTime() - t0) / 1_000_000.0;

        long tCompile0 = System.nanoTime();
        Map<String, byte[]> compiled = compileSource(className, source, outDir);
        double javacMs = (System.nanoTime() - tCompile0) / 1_000_000.0;
        return new CompiledClasses(className, isUniversal ? "universal" : "server", compiled, extractMs, javacMs);
    }

    private String loadCleanSource(String className, boolean isUniversal) throws IOException {
        String key = (isUniversal ? "U:" : "S:") + className;
        String cached = sourceCache.get(key);
        if (cached != null) {
            return cached;
        }
        Path sourceZip = isUniversal ? env.forgeApiSourcesJar() : env.patchedSourcesJar();
        String javaEntry = className + ".java";
        String source = readZipText(sourceZip, javaEntry);
        if (source == null) {
            throw new IllegalArgumentException("Source entry not found in " + sourceZip + ": " + javaEntry);
        }
        String norm = normalizeLf(source);
        sourceCache.put(key, norm);
        return norm;
    }

    private byte[] loadBaseMainClassBytes(String className, String targetJar) throws IOException {
        boolean isUniversal = "universal".equals(targetJar);
        boolean isClient = "client".equals(targetJar) || (clientSide && !isUniversal);
        String key = (isClient ? "C:" : "S:") + (isUniversal ? "U:" : "M:") + className;
        if (baseMainClassCache.containsKey(key)) {
            return baseMainClassCache.get(key);
        }
        Path baseJar = isUniversal
                ? (clientSide ? env.forgeClientUniversalJar() : env.forgeUniversalJar())
                : (isClient ? env.forgeClientJar() : env.forgeServerJar());
        byte[] bytes = readZipBytes(baseJar, className + ".class");
        if (bytes != null) {
            baseMainClassCache.put(key, bytes);
        }
        return bytes;
    }

    public String loadPatchedSource(String className, boolean isUniversal) throws IOException {
        return loadCleanSource(className, isUniversal);
    }

    public String loadUserdevPatch(String className) throws IOException {
        String patchEntry = "patches/" + className + ".java.patch";
        String patchText = readZipText(env.userdevJar(), patchEntry);
        return patchText == null ? null : normalizeLf(patchText);
    }

    /** Compiles an in-memory Java source string using the configured JDK 17 Forge classpath. */
    public Map<String, byte[]> compileSourceInMemory(String className, String sourceCode)
            throws IOException, InterruptedException {
        return compileSource(className, sourceCode, null);
    }

    /**
     * Compiles an in-memory Java source string and returns structured compiler diagnostics instead
     * of throwing when javac reports compilation errors (used by auto-revert classification).
     */
    public CompileResult compileSourceInMemoryDetailed(String className, String sourceCode)
            throws IOException, InterruptedException {
        if (inProcessCompiler != null) {
            return compileInMemoryDetailed(className, sourceCode);
        }
        try {
            return new CompileResult(true, compileSource(className, sourceCode, null), List.of());
        } catch (IllegalStateException e) {
            List<String> errs = Arrays.stream(e.getMessage().split("\n"))
                    .map(String::strip)
                    .filter(s -> !s.isEmpty())
                    .toList();
            return new CompileResult(false, Map.of(), errs);
        }
    }

    private Map<String, byte[]> compileSource(String className, String sourceCode, Path optionalDiskOutDir)
            throws IOException, InterruptedException {
        if (inProcessCompiler != null) {
            return compileInMemory(className, sourceCode);
        }
        Path outDir = optionalDiskOutDir != null
                ? optionalDiskOutDir
                : Files.createTempDirectory("rotcennoc-javac-");
        Files.createDirectories(outDir);
        Path srcRoot = outDir.resolve("src");
        Path clsRoot = outDir.resolve("classes");
        Path javaFile = srcRoot.resolve(className + ".java");
        Files.createDirectories(javaFile.getParent());
        Files.createDirectories(clsRoot);
        Files.writeString(javaFile, sourceCode, StandardCharsets.UTF_8);
        compile(javaFile, clsRoot, outDir.resolve("javac.log"));
        return readCompiledClasses(clsRoot);
    }

    private Map<String, byte[]> compileInMemory(String className, String sourceCode) throws IOException {
        CompileResult res = compileInMemoryDetailed(className, sourceCode);
        if (!res.ok()) {
            StringBuilder err = new StringBuilder("In-process javac failed compiling " + className + ":\n");
            for (String line : res.errors()) {
                err.append("  ").append(line).append('\n');
            }
            throw new IllegalStateException(err.toString());
        }
        return res.classes();
    }

    private CompileResult compileInMemoryDetailed(String className, String sourceCode) throws IOException {
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        Map<String, ByteArrayOutputStream> outputs = new LinkedHashMap<>();
        try (StandardJavaFileManager stdFm = inProcessCompiler.getStandardFileManager(
                diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
            stdFm.setLocation(StandardLocation.CLASS_PATH, compileClasspathFiles);
            ForwardingJavaFileManager<StandardJavaFileManager> memFm =
                    new ForwardingJavaFileManager<>(stdFm) {
                        @Override
                        public JavaFileObject getJavaFileForOutput(Location location, String name,
                                                                   JavaFileObject.Kind kind, FileObject sibling) {
                            String relPath = name.replace('.', '/') + kind.extension;
                            ByteArrayOutputStream baos = new ByteArrayOutputStream(4096);
                            outputs.put(relPath, baos);
                            return new SimpleJavaFileObject(URI.create("mem:///" + relPath), kind) {
                                @Override
                                public OutputStream openOutputStream() {
                                    return baos;
                                }
                            };
                        }
                    };
            JavaFileObject srcObj = new SimpleJavaFileObject(
                    URI.create("string:///" + className + ".java"), JavaFileObject.Kind.SOURCE) {
                @Override
                public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                    return sourceCode;
                }
            };
            List<String> opts = List.of("-encoding", "UTF-8", "--release", "17", "-proc:none");
            JavaCompiler.CompilationTask task = inProcessCompiler.getTask(
                    null, memFm, diagnostics, opts, null, Collections.singletonList(srcObj));
            boolean ok = Boolean.TRUE.equals(task.call());
            if (!ok) {
                List<String> errs = new ArrayList<>();
                for (Diagnostic<? extends JavaFileObject> d : diagnostics.getDiagnostics()) {
                    if (d.getKind() == Diagnostic.Kind.ERROR) {
                        errs.add("line " + d.getLineNumber() + ": " + d.getMessage(Locale.ROOT));
                    }
                }
                return new CompileResult(false, Map.of(), List.copyOf(errs));
            }
        }
        Map<String, byte[]> compiled = new LinkedHashMap<>(outputs.size());
        for (Map.Entry<String, ByteArrayOutputStream> e : outputs.entrySet()) {
            compiled.put(e.getKey(), e.getValue().toByteArray());
        }
        return new CompileResult(true, compiled, List.of());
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
        if ("blankLineInMethod".equals(edit.type())) {
            String methodName = edit.find();
            if (methodName == null || methodName.isBlank()) {
                throw new IllegalArgumentException("Mutation " + spec.id() + " requires a method name in find");
            }
            String innerTypePath = edit.replaceWith();
            String edited = insertBlankLineInMethod(source, methodName, innerTypePath);
            if (edited == null) {
                String scope = (innerTypePath != null && !innerTypePath.isBlank())
                        ? spec.className() + "$" + innerTypePath
                        : spec.className();
                throw new IllegalStateException("Mutation " + spec.id() + " found no method header for " + methodName
                        + " in " + scope);
            }
            return edited;
        }
        if ("blankLineAfterClassDecl".equals(edit.type())) {
            String edited = insertBlankLineAfterTypeDeclaration(source);
            if (edited == null) {
                throw new IllegalStateException("Mutation " + spec.id() + " found no class declaration in " + spec.className());
            }
            return edited;
        }
        if ("revertPatchEdit".equals(edit.type())) {
            if (edit.hunkIndex() == null || edit.hunkIndex() < 1
                    || edit.editIndex() == null || edit.editIndex() < 1) {
                throw new IllegalArgumentException("Mutation " + spec.id() + " requires positive hunkIndex and editIndex");
            }
            String patchEntry = "patches/" + spec.className() + ".java.patch";
            String patchText = readZipText(env.userdevJar(), patchEntry);
            if (patchText == null) {
                throw new IllegalStateException("Patch not found in userdev jar: " + patchEntry);
            }
            return reverseUnifiedEditDetailed(
                    spec.id(), source, normalizeLf(patchText),
                    edit.hunkIndex(), edit.editIndex(), edit.expectedNewStart()
            ).mutatedSource();
        }
        throw new IllegalArgumentException("Unsupported edit type: " + edit.type());
    }

    /**
     * Inserts one empty line inside a method body (right after the line holding its opening brace),
     * leaving semantics untouched while shifting that method's LineNumberTable. Used to build
     * behavior-preserving control mutations: any scenario whose recorded trace changes under such a
     * rewrite is detecting the rewrite (line numbers, stack text, class bytes) instead of behavior.
     */
    public static String insertBlankLineInMethod(String source, String methodName) {
        return insertBlankLineInMethod(source, methodName, null);
    }

    /**
     * Overload scoping the method search to a named inner class path (e.g. {@code "EntityCallbacks"}
     * or {@code "Mid$Inner"}) inside the enclosing top-level source file.
     */
    public static String insertBlankLineInMethod(String source, String methodName, String innerTypePath) {
        String[] lines = source.split("\n", -1);
        int startLine = 0;
        int endLine = lines.length;
        if (innerTypePath != null && !innerTypePath.isBlank()) {
            String[] segments = innerTypePath.split("\\$");
            for (String seg : segments) {
                if (seg.isEmpty() || seg.chars().allMatch(Character::isDigit)) {
                    // Anonymous/local numeric inner class: let fallback handle if not uniquely locatable.
                    return null;
                }
                int[] span = findTypeBodySpan(lines, seg, startLine, endLine);
                if (span == null) {
                    return null;
                }
                startLine = span[0];
                endLine = span[1];
            }
        }
        java.util.regex.Pattern decl = java.util.regex.Pattern.compile(
                "^\\s*(?:(?:public|protected|private|static|final|synchronized|native|abstract|strictfp|default)\\s+)+"
                        + "(?:<[^>]+>\\s+)?[\\w$.\\[\\]<>, ?]+\\s+"
                        + java.util.regex.Pattern.quote(methodName) + "\\s*\\(");
        for (int i = startLine; i < endLine; i++) {
            if (!decl.matcher(lines[i]).find()) {
                continue;
            }
            int braceLine = i;
            while (braceLine < endLine && braceLine <= i + 6 && !lines[braceLine].contains("{")) {
                braceLine++;
            }
            if (braceLine >= endLine || !lines[braceLine].contains("{")) {
                continue;
            }
            String rest = lines[braceLine].substring(lines[braceLine].indexOf('{') + 1).trim();
            if (!rest.isEmpty() && !rest.startsWith("//")) {
                continue;
            }
            return insertBlankAfterLine(lines, braceLine);
        }
        return null;
    }

    private static int[] findTypeBodySpan(String[] lines, String typeSimpleName, int fromLine, int toLine) {
        java.util.regex.Pattern typeDecl = java.util.regex.Pattern.compile(
                "^\\s*(?:(?:public|protected|private|static|final|abstract|sealed|non-sealed|strictfp)\\s+)*"
                        + "(?:class|interface|enum|record)\\s+"
                        + java.util.regex.Pattern.quote(typeSimpleName) + "\\b");
        for (int i = fromLine; i < toLine; i++) {
            if (!typeDecl.matcher(lines[i]).find()) {
                continue;
            }
            int braceLine = i;
            while (braceLine < toLine && braceLine <= i + 10 && !lines[braceLine].contains("{")) {
                braceLine++;
            }
            if (braceLine >= toLine || !lines[braceLine].contains("{")) {
                continue;
            }
            int depth = 0;
            for (int j = braceLine; j < toLine; j++) {
                depth += countBraceDelta(lines[j]);
                if (depth <= 0) {
                    return new int[]{braceLine + 1, j + 1};
                }
            }
            return new int[]{braceLine + 1, toLine};
        }
        return null;
    }

    private static int countBraceDelta(String line) {
        int delta = 0;
        boolean inStr = false;
        boolean inChar = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (!inStr && !inChar && c == '/' && i + 1 < line.length() && line.charAt(i + 1) == '/') {
                break;
            }
            if (c == '\\' && (inStr || inChar)) {
                i++;
                continue;
            }
            if (c == '"' && !inChar) {
                inStr = !inStr;
            } else if (c == '\'' && !inStr) {
                inChar = !inChar;
            } else if (!inStr && !inChar) {
                if (c == '{') delta++;
                else if (c == '}') delta--;
            }
        }
        return delta;
    }

    /** Fallback behavior-preserving rewrite: one empty line right after the class/interface/enum declaration. */
    public static String insertBlankLineAfterTypeDeclaration(String source) {
        String[] lines = source.split("\n", -1);
        java.util.regex.Pattern typeDecl = java.util.regex.Pattern.compile(
                "^\\s*(?:(?:public|protected|private|static|final|abstract|sealed|non-sealed|strictfp)\\s+)*"
                        + "(?:class|interface|enum|record)\\s+\\w+");
        for (int i = 0; i < lines.length; i++) {
            if (!typeDecl.matcher(lines[i]).find()) {
                continue;
            }
            int braceLine = i;
            while (braceLine < lines.length && braceLine <= i + 10 && !lines[braceLine].contains("{")) {
                braceLine++;
            }
            if (braceLine < lines.length && lines[braceLine].contains("{")) {
                return insertBlankAfterLine(lines, braceLine);
            }
        }
        return null;
    }

    private static String insertBlankAfterLine(String[] lines, int index) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                sb.append('\n');
            }
            sb.append(lines[i]);
            if (i == index) {
                sb.append('\n');
            }
        }
        return sb.toString();
    }

    private static final java.util.regex.Pattern HUNK_HEADER_PATTERN =
            java.util.regex.Pattern.compile("^@@ -(\\d+)(?:,(\\d+))? \\+(\\d+)(?:,(\\d+))? @@.*");

    /**
     * Reverses a single 1-based contiguous {@code +/-} edit block ({@code editIndex}) inside a
     * single 1-based unified diff hunk ({@code hunkIndex}), keeping all other edit blocks in the
     * same hunk in their Forge-patched form. Indexing matches {@code QuestionSplitter.java} 1:1.
     */
    public static String reverseUnifiedEdit(
            String id, String patchedSource, String patchText,
            int hunkIndex, int editIndex, Integer expectedNewStart
    ) {
        return reverseUnifiedEditDetailed(id, patchedSource, patchText, hunkIndex, editIndex, expectedNewStart)
                .mutatedSource();
    }

    public static ReverseEditResult reverseUnifiedEditDetailed(
            String id, String patchedSource, String patchText,
            int hunkIndex, int editIndex, Integer expectedNewStart
    ) {
        if (hunkIndex < 1 || editIndex < 1) {
            throw new IllegalArgumentException("Mutation " + id + " requires positive hunkIndex and editIndex");
        }
        String normPatch = normalizeLf(patchText);
        String normSource = normalizeLf(patchedSource);
        String[] patchLines = normPatch.split("\n", -1);

        int delta = 0;
        int idx = 0;
        int hunkNo = 0;
        int matchedHunkNewStart = -1;
        List<String> patchedHunkLines = null;
        List<String> revertedHunkLines = null;
        List<String> targetAddLines = List.of();
        List<String> targetDelLines = List.of();
        int targetEditOffsetInHunk = 0;
        int foundEditsInTargetHunk = 0;

        while (idx < patchLines.length) {
            java.util.regex.Matcher hm = HUNK_HEADER_PATTERN.matcher(patchLines[idx]);
            if (!hm.matches()) {
                idx++;
                continue;
            }
            hunkNo++;
            int oldStart = Integer.parseInt(hm.group(1));
            int oldCount = hm.group(2) != null ? Integer.parseInt(hm.group(2)) : 1;
            int newStartHeader = Integer.parseInt(hm.group(3));
            int newCount = hm.group(4) != null ? Integer.parseInt(hm.group(4)) : 1;
            int computedNewStart = oldStart + delta;
            idx++;

            boolean isTargetHunk = (hunkNo == hunkIndex);
            List<String> pLines = isTargetHunk ? new ArrayList<>() : null;
            List<String> rLines = isTargetHunk ? new ArrayList<>() : null;
            int curEditIdx = 0;

            while (idx < patchLines.length
                    && !patchLines[idx].startsWith("@@ ")
                    && !patchLines[idx].startsWith("--- ")) {
                String l = patchLines[idx];
                if (l.startsWith("\\") || (l.isEmpty() && idx == patchLines.length - 1)) {
                    idx++;
                    continue;
                }
                if (!l.startsWith("+") && !l.startsWith("-")) {
                    if (isTargetHunk) {
                        String body = l.startsWith(" ") ? l.substring(1) : l;
                        pLines.add(body);
                        rLines.add(body);
                    }
                    idx++;
                    continue;
                }
                curEditIdx++;
                List<String> delBlock = new ArrayList<>();
                List<String> addBlock = new ArrayList<>();
                while (idx < patchLines.length
                        && !patchLines[idx].startsWith("@@ ")
                        && !patchLines[idx].startsWith("--- ")) {
                    String el = patchLines[idx];
                    if (el.startsWith("\\")) {
                        idx++;
                        continue;
                    }
                    if (el.startsWith("+")) {
                        addBlock.add(el.substring(1));
                        idx++;
                    } else if (el.startsWith("-")) {
                        delBlock.add(el.substring(1));
                        idx++;
                    } else {
                        break;
                    }
                }
                if (isTargetHunk) {
                    if (curEditIdx == editIndex) {
                        targetEditOffsetInHunk = pLines.size();
                        targetAddLines = List.copyOf(addBlock);
                        targetDelLines = List.copyOf(delBlock);
                        pLines.addAll(addBlock);
                        rLines.addAll(delBlock);
                    } else {
                        pLines.addAll(addBlock);
                        rLines.addAll(addBlock);
                    }
                }
            }
            if (isTargetHunk) {
                matchedHunkNewStart = newStartHeader > 0 ? newStartHeader : computedNewStart;
                patchedHunkLines = pLines;
                revertedHunkLines = rLines;
                foundEditsInTargetHunk = curEditIdx;
                break;
            }
            delta += (newCount - oldCount);
        }

        if (patchedHunkLines == null) {
            throw new IllegalArgumentException("Mutation " + id + " requested hunk #" + hunkIndex
                    + " but patch only has " + hunkNo + " hunks");
        }
        if (editIndex > foundEditsInTargetHunk) {
            throw new IllegalArgumentException("Mutation " + id + " requested edit #" + hunkIndex + "." + editIndex
                    + " but hunk #" + hunkIndex + " only has " + foundEditsInTargetHunk + " edits");
        }
        if (patchedHunkLines.isEmpty()) {
            throw new IllegalStateException("Mutation " + id + " hunk #" + hunkIndex + " has empty patched context");
        }

        List<String> srcLines = new ArrayList<>(Arrays.asList(normSource.split("\n", -1)));
        int m = patchedHunkLines.size();
        List<Integer> matches = new ArrayList<>();
        for (int i = 0; i <= srcLines.size() - m; i++) {
            boolean ok = true;
            for (int j = 0; j < m; j++) {
                if (!srcLines.get(i + j).equals(patchedHunkLines.get(j))) {
                    ok = false;
                    break;
                }
            }
            if (ok) {
                matches.add(i);
            }
        }
        if (matches.isEmpty()) {
            String preview = String.join("\n", patchedHunkLines.subList(0, Math.min(8, m)));
            throw new IllegalStateException("Mutation " + id + " hunk #" + hunkIndex + "." + editIndex
                    + " not found in patched source (first lines):\n" + preview);
        }

        int chosenIdx;
        if (matches.size() == 1) {
            chosenIdx = matches.get(0);
        } else {
            int expectedLine = (expectedNewStart != null && expectedNewStart > 0)
                    ? expectedNewStart
                    : (matchedHunkNewStart + targetEditOffsetInHunk);
            int bestIdx = -1;
            int bestDist = Integer.MAX_VALUE;
            boolean tie = false;
            for (int cand : matches) {
                int candEditLine = cand + 1 + targetEditOffsetInHunk;
                int dist = Math.abs(candEditLine - expectedLine);
                if (dist < bestDist) {
                    bestDist = dist;
                    bestIdx = cand;
                    tie = false;
                } else if (dist == bestDist) {
                    tie = true;
                }
            }
            if (tie || bestIdx < 0) {
                throw new IllegalStateException("Mutation " + id + " hunk #" + hunkIndex + "." + editIndex
                        + " matched " + matches.size() + " locations ambiguously near line " + expectedLine);
            }
            chosenIdx = bestIdx;
        }

        List<String> outLines = new ArrayList<>(srcLines.size() - m + revertedHunkLines.size());
        outLines.addAll(srcLines.subList(0, chosenIdx));
        outLines.addAll(revertedHunkLines);
        outLines.addAll(srcLines.subList(chosenIdx + m, srcLines.size()));
        String mutatedSource = String.join("\n", outLines);
        return new ReverseEditResult(
                mutatedSource,
                targetAddLines,
                targetDelLines,
                chosenIdx + 1 + targetEditOffsetInHunk
        );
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
        if (outJar.getParent() != null) {
            Files.createDirectories(outJar.getParent());
        }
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
        Path atOverlay = ForgeAtOverlay.ensureOverlayJar(env, false);
        if (atOverlay != null) {
            cp.add(atOverlay.toString());
        }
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

    private static List<String> buildClientCompileClasspath(ForgeEnvSetup env) throws IOException {
        List<String> cp = new ArrayList<>();
        java.util.Set<Path> seen = new java.util.LinkedHashSet<>();
        addIfPresent(cp, seen, ForgeAtOverlay.ensureOverlayJar(env, true));
        addIfPresent(cp, seen, env.forgeClientJar());
        addIfPresent(cp, seen, env.forgeClientUniversalJar());
        addIfPresent(cp, seen, env.vanillaSrgClientJar());
        try {
            var codeSource = org.jetbrains.annotations.Nullable.class.getProtectionDomain().getCodeSource();
            if (codeSource != null) {
                addIfPresent(cp, seen, Path.of(codeSource.getLocation().toURI()));
            }
        } catch (Exception e) {
            throw new IOException("Cannot locate org.jetbrains.annotations jar", e);
        }
        for (Path dir : List.of(env.forgeClientDir().resolve("libraries"), env.mcClientLibsDir())) {
            if (!Files.exists(dir)) continue;
            try (Stream<Path> s = Files.walk(dir)) {
                s.filter(p -> p.toString().endsWith(".jar"))
                        .filter(p -> !p.getFileName().toString().contains("-slim.jar"))
                        .filter(p -> !p.getFileName().toString().contains("-extra.jar"))
                        .filter(p -> !p.getFileName().toString().contains("-natives-"))
                        .sorted()
                        .forEach(p -> addIfPresent(cp, seen, p));
            }
        }
        return cp;
    }

    private static void addIfPresent(List<String> cp, java.util.Set<Path> seen, Path p) {
        if (p == null) return;
        Path norm = p.toAbsolutePath().normalize();
        if (Files.exists(norm) && seen.add(norm)) {
            cp.add(norm.toString());
        }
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
