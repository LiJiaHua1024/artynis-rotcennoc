package io.github.lijiahua1024.rotcennoc.verifier.mutator;

import io.github.lijiahua1024.rotcennoc.verifier.agent.BytecodeUtils;
import io.github.lijiahua1024.rotcennoc.verifier.setup.ForgeEnvSetup;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Independent classifier of all 1,938 Forge 47.4.32 patch hunks in userdev.jar (without reading
 * patches/manifest.json, preserving D15 module isolation).
 *
 * Classifies each hunk by side (server jar present vs client-only) and JVMTI redefine compatibility:
 *   - PURE_METHOD_BODY: inside a non-clinit method/constructor with no added/removed/changed members
 *   - MIXED_BODY_AND_MEMBER: touches both method body and member/clinit/header declarations
 *   - STRUCTURAL_OR_CLINIT: only changes class header, fields, method signatures, added methods/classes, or static init
 *   - SOURCE_ONLY: imports, comments, blank lines, annotations, or parameter renames only
 */
public final class HunkAnalyzer {
    private static final Pattern HUNK_HEADER = Pattern.compile("^@@ -(\\d+)(?:,(\\d+))? \\+(\\d+)(?:,(\\d+))? @@");
    private static final Pattern PARAM_RE = Pattern.compile("\\bp_\\d+_\\b");
    private static final Pattern STATIC_INIT_RE = Pattern.compile("^\\s*static\\s*\\{");
    private static final Pattern CLASS_HEADER_RE = Pattern.compile(
            "^\\s*(?:public|protected|private|abstract|final|static|sealed|non-sealed|\\s)*\\b(class|interface|enum|record)\\b");
    private static final Pattern METHOD_DECL_RE = Pattern.compile(
            "^\\s*(?:@[\\w.]+(?:\\([^)]*\\))?\\s*)*(?:(?:public|protected|private|static|final|abstract|synchronized|native|default|strictfp)\\s+)*(?:<[^>]+>\\s+)?(?:[\\w.$<>\\[\\], ?]+\\s+)?\\w+\\s*\\([^;]*\\)\\s*(?:throws\\s+[\\w.,\\s]+)?\\{\\s*$");
    private static final Pattern FIELD_DECL_RE = Pattern.compile(
            "^\\s*(?:(?:public|protected|private|static|final|transient|volatile)\\s+)+[\\w.$<>\\[\\], ?]+\\s+\\w+\\s*(?:=.*)?;\\s*$");

    private HunkAnalyzer() {
    }

    public enum Category {
        PURE_METHOD_BODY,
        MIXED_BODY_AND_MEMBER,
        STRUCTURAL_OR_CLINIT,
        SOURCE_ONLY
    }

    public record HunkEntry(
            String id,
            String className,
            int hunkIndex,
            boolean inServerJar,
            Category category,
            boolean redefinableDirect,
            String reason
    ) {
    }

    public record Summary(
            int patchFiles,
            int totalHunks,
            int serverHunks,
            int clientOnlyHunks,
            Map<String, Integer> byCategory,
            Map<String, Integer> serverByCategory,
            Map<String, Integer> clientByCategory,
            int directRedefinableTotal,
            int directRedefinableServer,
            int directRedefinableClient,
            int mustRestartTotal,
            int sourceOnlyTotal
    ) {
    }

    public static Summary analyzeAll(ForgeEnvSetup env) throws IOException {
        // Use vanillaSrgServerJar (dedicated server classes only) to separate server vs client-only patches.
        Set<String> serverClasses = new HashSet<>();
        try (ZipFile zf = new ZipFile(env.vanillaSrgServerJar().toFile())) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                String n = en.nextElement().getName();
                if (n.endsWith(".class")) {
                    serverClasses.add(n.substring(0, n.length() - 6));
                }
            }
        }

        int patchFiles = 0;
        List<HunkEntry> entries = new ArrayList<>(2000);
        try (ZipFile ud = new ZipFile(env.userdevJar().toFile());
             ZipFile patched = new ZipFile(env.patchedSourcesJar().toFile())) {
            List<String> patchNames = new ArrayList<>();
            Enumeration<? extends ZipEntry> en = ud.entries();
            while (en.hasMoreElements()) {
                String n = en.nextElement().getName();
                if (n.startsWith("patches/") && n.endsWith(".java.patch")) {
                    patchNames.add(n);
                }
            }
            patchNames.sort(String::compareTo);
            patchFiles = patchNames.size();

            for (String patchName : patchNames) {
                String className = patchName.substring("patches/".length(), patchName.length() - ".java.patch".length());
                boolean inServer = serverClasses.contains(className);
                String patchText = readText(ud, patchName);
                String patchedSource = readText(patched, className + ".java");
                List<String> sourceLines = patchedSource == null
                        ? List.of()
                        : Arrays.asList(patchedSource.replace("\r\n", "\n").split("\n", -1));
                int[] braceDepths = computeLineBraceDepths(sourceLines);
                boolean[] inStaticInit = computeStaticInitMask(sourceLines, braceDepths);

                List<String> plines = Arrays.asList(patchText.replace("\r\n", "\n").split("\n", -1));
                int idx = 0;
                int hunkNo = 0;
                while (idx < plines.size()) {
                    Matcher m = HUNK_HEADER.matcher(plines.get(idx));
                    if (!m.find()) {
                        idx++;
                        continue;
                    }
                    hunkNo++;
                    int newStart = Integer.parseInt(m.group(3));
                    idx++;
                    List<String> added = new ArrayList<>();
                    List<String> deleted = new ArrayList<>();
                    List<Integer> changedNewLines = new ArrayList<>();
                    int curNewLine = newStart;
                    while (idx < plines.size()
                            && !plines.get(idx).startsWith("@@ ")
                            && !plines.get(idx).startsWith("--- ")) {
                        String l = plines.get(idx);
                        if (l.startsWith("+")) {
                            added.add(l.substring(1));
                            changedNewLines.add(curNewLine);
                            curNewLine++;
                        } else if (l.startsWith("-")) {
                            deleted.add(l.substring(1));
                            changedNewLines.add(curNewLine);
                        } else if (l.startsWith(" ")) {
                            curNewLine++;
                        }
                        idx++;
                    }
                    HunkEntry entry = classifyHunk(
                            patchName + "#" + hunkNo, className, hunkNo, inServer,
                            deleted, added, changedNewLines, sourceLines, braceDepths, inStaticInit);
                    entries.add(entry);
                }
            }
        }

        Map<String, Integer> byCat = initCatMap();
        Map<String, Integer> srvCat = initCatMap();
        Map<String, Integer> cliCat = initCatMap();
        int srvCount = 0;
        int cliCount = 0;
        int redefTotal = 0;
        int redefSrv = 0;
        int redefCli = 0;
        int sourceOnly = 0;

        for (HunkEntry e : entries) {
            byCat.merge(e.category().name(), 1, Integer::sum);
            if (e.inServerJar()) {
                srvCount++;
                srvCat.merge(e.category().name(), 1, Integer::sum);
            } else {
                cliCount++;
                cliCat.merge(e.category().name(), 1, Integer::sum);
            }
            if (e.redefinableDirect()) {
                redefTotal++;
                if (e.inServerJar()) {
                    redefSrv++;
                } else {
                    redefCli++;
                }
            }
            if (e.category() == Category.SOURCE_ONLY) {
                sourceOnly++;
            }
        }
        int mustRestart = entries.size() - redefTotal - sourceOnly;
        return new Summary(patchFiles, entries.size(), srvCount, cliCount,
                byCat, srvCat, cliCat, redefTotal, redefSrv, redefCli, mustRestart, sourceOnly);
    }

    private static HunkEntry classifyHunk(
            String id, String className, int hunkNo, boolean inServer,
            List<String> deleted, List<String> added, List<Integer> changedNewLines,
            List<String> sourceLines, int[] braceDepths, boolean[] inStaticInit
    ) {
        if (isSourceOnly(deleted, added)) {
            return new HunkEntry(id, className, hunkNo, inServer, Category.SOURCE_ONLY, false, "source-only");
        }

        boolean touchesStructural = false;
        boolean touchesClinit = false;
        boolean touchesBody = false;

        for (String line : combine(deleted, added)) {
            String t = line.strip();
            if (t.isEmpty() || t.startsWith("//") || t.startsWith("/*") || t.startsWith("*") || t.startsWith("@")) {
                continue;
            }
            if (t.startsWith("import ") || t.startsWith("package ")) {
                continue;
            }
            if (CLASS_HEADER_RE.matcher(line).find()) {
                touchesStructural = true;
            }
            if (STATIC_INIT_RE.matcher(line).find()) {
                touchesClinit = true;
            }
            if (METHOD_DECL_RE.matcher(line).find()) {
                touchesStructural = true;
            }
            if (FIELD_DECL_RE.matcher(line).find()) {
                touchesStructural = true;
            }
            // Lambda or anonymous inner class creation can change synthetic methods/classes
            if (t.contains("->") || t.matches(".*\\bnew\\s+[\\w.$<>]+\\s*\\([^)]*\\)\\s*\\{\\s*$")) {
                touchesStructural = true;
            }
        }

        // Check lexical brace depth in patched source: depth <= 1 is class-body member scope,
        // depth >= 2 is inside a method/constructor/initializer body (unless inside static{}).
        for (int lineNo : changedNewLines) {
            int idx = Math.max(0, Math.min(lineNo - 1, sourceLines.size() - 1));
            if (idx < braceDepths.length) {
                int depth = braceDepths[idx];
                if (inStaticInit[idx]) {
                    touchesClinit = true;
                } else if (depth >= 2) {
                    touchesBody = true;
                } else {
                    String srcLine = sourceLines.get(idx).strip();
                    if (!srcLine.isEmpty() && !srcLine.startsWith("import ") && !srcLine.startsWith("//")
                            && !srcLine.startsWith("/*") && !srcLine.startsWith("*")) {
                        touchesStructural = true;
                    }
                }
            }
        }

        if (touchesBody && !touchesStructural && !touchesClinit) {
            return new HunkEntry(id, className, hunkNo, inServer, Category.PURE_METHOD_BODY, true,
                    "method body only");
        }
        if (touchesBody && (touchesStructural || touchesClinit)) {
            return new HunkEntry(id, className, hunkNo, inServer, Category.MIXED_BODY_AND_MEMBER, false,
                    touchesClinit ? "touches body + clinit" : "touches body + member/lambda");
        }
        return new HunkEntry(id, className, hunkNo, inServer, Category.STRUCTURAL_OR_CLINIT, false,
                touchesClinit ? "static initializer" : "structural member/header");
    }

    private static boolean isSourceOnly(List<String> deleted, List<String> added) {
        List<String> nonBlank = new ArrayList<>();
        for (String l : combine(deleted, added)) {
            String t = l.strip();
            if (!t.isEmpty()) {
                nonBlank.add(t);
            }
        }
        if (nonBlank.isEmpty()) {
            return true;
        }
        boolean allTrivial = true;
        for (String t : nonBlank) {
            if (!(t.startsWith("import ") || t.startsWith("package ") || t.startsWith("@")
                    || t.startsWith("//") || t.startsWith("/*") || t.startsWith("*")
                    || t.endsWith("*/") || "{".equals(t) || "}".equals(t))) {
                allTrivial = false;
                break;
            }
        }
        if (allTrivial) {
            return true;
        }
        if (!deleted.isEmpty() && deleted.size() == added.size()) {
            for (int i = 0; i < deleted.size(); i++) {
                String d = PARAM_RE.matcher(deleted.get(i)).replaceAll("PARAM").strip();
                String a = PARAM_RE.matcher(added.get(i)).replaceAll("PARAM").strip();
                if (!d.equals(a)) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    private static int[] computeLineBraceDepths(List<String> lines) {
        int[] depths = new int[lines.size()];
        int depth = 0;
        boolean inBlockComment = false;
        for (int i = 0; i < lines.size(); i++) {
            depths[i] = depth;
            String s = lines.get(i);
            boolean inStr = false;
            boolean inChar = false;
            for (int j = 0; j < s.length(); j++) {
                char c = s.charAt(j);
                char next = (j + 1 < s.length()) ? s.charAt(j + 1) : 0;
                if (inBlockComment) {
                    if (c == '*' && next == '/') {
                        inBlockComment = false;
                        j++;
                    }
                    continue;
                }
                if (inStr) {
                    if (c == '\\') {
                        j++;
                    } else if (c == '"') {
                        inStr = false;
                    }
                    continue;
                }
                if (inChar) {
                    if (c == '\\') {
                        j++;
                    } else if (c == '\'') {
                        inChar = false;
                    }
                    continue;
                }
                if (c == '/' && next == '/') {
                    break;
                }
                if (c == '/' && next == '*') {
                    inBlockComment = true;
                    j++;
                    continue;
                }
                if (c == '"') {
                    inStr = true;
                    continue;
                }
                if (c == '\'') {
                    inChar = true;
                    continue;
                }
                if (c == '{') {
                    depth++;
                } else if (c == '}') {
                    depth = Math.max(0, depth - 1);
                }
            }
        }
        return depths;
    }

    private static boolean[] computeStaticInitMask(List<String> lines, int[] depths) {
        boolean[] mask = new boolean[lines.size()];
        int staticStartDepth = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (staticStartDepth >= 0 && depths[i] <= staticStartDepth) {
                staticStartDepth = -1;
            }
            if (staticStartDepth < 0 && STATIC_INIT_RE.matcher(lines.get(i)).find()) {
                staticStartDepth = depths[i];
                mask[i] = true;
            } else if (staticStartDepth >= 0) {
                mask[i] = true;
            }
        }
        return mask;
    }

    private static List<String> combine(List<String> a, List<String> b) {
        List<String> out = new ArrayList<>(a.size() + b.size());
        out.addAll(a);
        out.addAll(b);
        return out;
    }

    private static Map<String, Integer> initCatMap() {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (Category c : Category.values()) {
            m.put(c.name(), 0);
        }
        return m;
    }

    private static String readText(ZipFile zf, String name) throws IOException {
        ZipEntry e = zf.getEntry(name);
        if (e == null) {
            return null;
        }
        try (InputStream is = zf.getInputStream(e)) {
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    // ==================== Bytecode-verified 1,938-hunk classification ====================

    public record BytecodeSideCounts(
            int totalHunks,
            int compiledClasses,
            int uncompiledClasses,
            int verifiedHunks,
            int hotSwappable,
            int mustRestart,
            int sourceOnly,
            int uncompiledStaticHotSwappable,
            int uncompiledStaticMustRestart,
            int uncompiledStaticSourceOnly
    ) {
    }

    public record BytecodeSummary(
            int patchFiles,
            int totalHunks,
            int serverHunks,
            int clientOnlyHunks,
            BytecodeSideCounts all,
            BytecodeSideCounts server,
            BytecodeSideCounts clientOnly,
            Map<String, Integer> mustRestartByReason,
            Map<String, Integer> serverMustRestartByReason,
            long elapsedMs
    ) {
    }

    private record PatchClassTask(
            String className,
            boolean inServer,
            String patchText,
            String patchedSource,
            int hunkCount,
            List<HunkEntry> staticFallbackEntries
    ) {
    }

    private record BytecodeHunkResult(
            boolean inServer,
            boolean bytecodeVerified,
            String bucket, // HOT_SWAPPABLE, MUST_RESTART, SOURCE_ONLY
            String reason
    ) {
    }

    /**
     * Classifies all 1,938 Forge 47.4.32 patch hunks by actually reversing each hunk against
     * patched.jar, compiling with JDK 17 in-memory, and checking {@link BytecodeUtils#analyzeAndSplice}
     * against the Forge server jar bytecode. Classes that fail clean compilation (e.g. client-only
     * classes referencing LWJGL/Blaze3D absent from the server classpath) fall back to the static
     * classifier and are counted separately so measured vs estimated counts stay explicit.
     */
    public static BytecodeSummary analyzeBytecodeAll(ForgeEnvSetup env, int requestedThreads) throws Exception {
        long t0 = System.nanoTime();
        Set<String> serverClasses = new HashSet<>();
        try (ZipFile zf = new ZipFile(env.vanillaSrgServerJar().toFile())) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                String n = en.nextElement().getName();
                if (n.endsWith(".class")) {
                    serverClasses.add(n.substring(0, n.length() - 6));
                }
            }
        }

        List<PatchClassTask> tasks = new ArrayList<>(700);
        Set<String> patchedTopLevels = new HashSet<>();
        try (ZipFile ud = new ZipFile(env.userdevJar().toFile());
             ZipFile patched = new ZipFile(env.patchedSourcesJar().toFile())) {
            List<String> patchNames = new ArrayList<>();
            Enumeration<? extends ZipEntry> en = ud.entries();
            while (en.hasMoreElements()) {
                String n = en.nextElement().getName();
                if (n.startsWith("patches/") && n.endsWith(".java.patch")) {
                    patchNames.add(n);
                }
            }
            patchNames.sort(String::compareTo);

            for (String patchName : patchNames) {
                String className = patchName.substring("patches/".length(), patchName.length() - ".java.patch".length());
                patchedTopLevels.add(className);
                boolean inServer = serverClasses.contains(className);
                String patchText = readText(ud, patchName);
                String patchedSource = readText(patched, className + ".java");
                String normPatch = patchText == null ? "" : patchText.replace("\r\n", "\n");
                String normSrc = patchedSource == null ? "" : patchedSource.replace("\r\n", "\n");

                List<String> sourceLines = normSrc.isEmpty() ? List.of() : Arrays.asList(normSrc.split("\n", -1));
                int[] braceDepths = computeLineBraceDepths(sourceLines);
                boolean[] inStaticInit = computeStaticInitMask(sourceLines, braceDepths);

                List<String> plines = Arrays.asList(normPatch.split("\n", -1));
                List<HunkEntry> staticEntries = new ArrayList<>();
                int idx = 0;
                int hunkNo = 0;
                while (idx < plines.size()) {
                    Matcher m = HUNK_HEADER.matcher(plines.get(idx));
                    if (!m.find()) {
                        idx++;
                        continue;
                    }
                    hunkNo++;
                    int newStart = Integer.parseInt(m.group(3));
                    idx++;
                    List<String> added = new ArrayList<>();
                    List<String> deleted = new ArrayList<>();
                    List<Integer> changedNewLines = new ArrayList<>();
                    int curNewLine = newStart;
                    while (idx < plines.size()
                            && !plines.get(idx).startsWith("@@ ")
                            && !plines.get(idx).startsWith("--- ")) {
                        String l = plines.get(idx);
                        if (l.startsWith("+")) {
                            added.add(l.substring(1));
                            changedNewLines.add(curNewLine);
                            curNewLine++;
                        } else if (l.startsWith("-")) {
                            deleted.add(l.substring(1));
                            changedNewLines.add(curNewLine);
                        } else if (l.startsWith(" ")) {
                            curNewLine++;
                        }
                        idx++;
                    }
                    staticEntries.add(classifyHunk(
                            patchName + "#" + hunkNo, className, hunkNo, inServer,
                            deleted, added, changedNewLines, sourceLines, braceDepths, inStaticInit));
                }
                tasks.add(new PatchClassTask(className, inServer, normPatch, normSrc, hunkNo, staticEntries));
            }
        }

        // Pre-load original compiled class bytes (main + inner classes) for all 662 patched top-levels
        Map<String, Map<String, byte[]>> origClassesByTopLevel = new HashMap<>();
        try (ZipFile srv = new ZipFile(env.forgeServerJar().toFile())) {
            Enumeration<? extends ZipEntry> en = srv.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                String n = ze.getName();
                if (!n.endsWith(".class")) {
                    continue;
                }
                String internal = n.substring(0, n.length() - 6);
                int dollar = internal.indexOf('$');
                String top = dollar >= 0 ? internal.substring(0, dollar) : internal;
                if (patchedTopLevels.contains(top)) {
                    try (InputStream is = srv.getInputStream(ze)) {
                        origClassesByTopLevel.computeIfAbsent(top, k -> new LinkedHashMap<>())
                                .put(internal, is.readAllBytes());
                    }
                }
            }
        }

        int threads = Math.max(1, Math.min(requestedThreads > 0 ? requestedThreads : Runtime.getRuntime().availableProcessors(), 4));
        ForgeMutator mutator = new ForgeMutator(env);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<ClassEvalOutcome>> futures = new ArrayList<>(tasks.size());
        for (PatchClassTask task : tasks) {
            Map<String, byte[]> origForClass = origClassesByTopLevel.getOrDefault(task.className(), Map.of());
            futures.add(pool.submit(() -> evaluateClassHunks(mutator, task, origForClass)));
        }

        List<ClassEvalOutcome> outcomes = new ArrayList<>(tasks.size());
        try {
            int done = 0;
            for (Future<ClassEvalOutcome> f : futures) {
                outcomes.add(f.get());
                done++;
                if (done % 100 == 0 || done == tasks.size()) {
                    System.out.printf(Locale.ROOT, "[HunkBytecode] Evaluated %d/%d patched classes (%.1fs)...%n",
                            done, tasks.size(), (System.nanoTime() - t0) / 1_000_000_000.0);
                }
            }
        } finally {
            pool.shutdownNow();
        }

        SideAccum allAcc = new SideAccum();
        SideAccum srvAcc = new SideAccum();
        SideAccum cliAcc = new SideAccum();
        Map<String, Integer> reasonsAll = new TreeMap<>();
        Map<String, Integer> reasonsSrv = new TreeMap<>();

        for (ClassEvalOutcome co : outcomes) {
            SideAccum sideAcc = co.inServer ? srvAcc : cliAcc;
            if (co.cleanCompiled) {
                allAcc.compiledClasses++;
                sideAcc.compiledClasses++;
            } else {
                allAcc.uncompiledClasses++;
                sideAcc.uncompiledClasses++;
            }
            for (BytecodeHunkResult hr : co.results) {
                allAcc.add(hr);
                sideAcc.add(hr);
                if (hr.bytecodeVerified && "MUST_RESTART".equals(hr.bucket)) {
                    reasonsAll.merge(hr.reason, 1, Integer::sum);
                    if (hr.inServer) {
                        reasonsSrv.merge(hr.reason, 1, Integer::sum);
                    }
                }
            }
        }
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;
        return new BytecodeSummary(
                tasks.size(),
                allAcc.totalHunks,
                srvAcc.totalHunks,
                cliAcc.totalHunks,
                allAcc.toRecord(),
                srvAcc.toRecord(),
                cliAcc.toRecord(),
                reasonsAll,
                reasonsSrv,
                elapsedMs
        );
    }

    private record ClassEvalOutcome(boolean inServer, boolean cleanCompiled, List<BytecodeHunkResult> results) {
    }

    private static final class SideAccum {
        int totalHunks;
        int compiledClasses;
        int uncompiledClasses;
        int verifiedHunks;
        int hotSwappable;
        int mustRestart;
        int sourceOnly;
        int uncompiledHot;
        int uncompiledRestart;
        int uncompiledSourceOnly;

        void add(BytecodeHunkResult r) {
            totalHunks++;
            if (r.bytecodeVerified) {
                verifiedHunks++;
                switch (r.bucket) {
                    case "HOT_SWAPPABLE" -> hotSwappable++;
                    case "MUST_RESTART" -> mustRestart++;
                    case "SOURCE_ONLY" -> sourceOnly++;
                    default -> mustRestart++;
                }
            } else {
                switch (r.bucket) {
                    case "HOT_SWAPPABLE" -> uncompiledHot++;
                    case "MUST_RESTART" -> uncompiledRestart++;
                    case "SOURCE_ONLY" -> uncompiledSourceOnly++;
                    default -> uncompiledRestart++;
                }
            }
        }

        BytecodeSideCounts toRecord() {
            return new BytecodeSideCounts(
                    totalHunks, compiledClasses, uncompiledClasses, verifiedHunks,
                    hotSwappable, mustRestart, sourceOnly,
                    uncompiledHot, uncompiledRestart, uncompiledSourceOnly
            );
        }
    }

    private static ClassEvalOutcome evaluateClassHunks(
            ForgeMutator mutator, PatchClassTask task, Map<String, byte[]> origClasses
    ) {
        Map<String, byte[]> cleanRaw;
        try {
            cleanRaw = mutator.compileSourceInMemory(task.className(), task.patchedSource());
        } catch (Throwable t) {
            List<BytecodeHunkResult> fb = new ArrayList<>(task.staticFallbackEntries().size());
            for (HunkEntry e : task.staticFallbackEntries()) {
                String bucket = switch (e.category()) {
                    case PURE_METHOD_BODY -> "HOT_SWAPPABLE";
                    case SOURCE_ONLY -> "SOURCE_ONLY";
                    default -> "MUST_RESTART";
                };
                fb.add(new BytecodeHunkResult(task.inServer(), false, bucket, "static_fallback:" + e.reason()));
            }
            return new ClassEvalOutcome(task.inServer(), false, fb);
        }

        Map<String, byte[]> cleanByInternal = toInternalMap(cleanRaw);
        Map<String, String> cleanDigests = new HashMap<>(cleanByInternal.size());
        for (Map.Entry<String, byte[]> e : cleanByInternal.entrySet()) {
            cleanDigests.put(e.getKey(), BytecodeUtils.classBehaviorDigest(e.getValue()));
        }

        List<BytecodeHunkResult> results = new ArrayList<>(task.hunkCount());
        for (int h = 1; h <= task.hunkCount(); h++) {
            String mutSrc;
            try {
                mutSrc = ForgeMutator.reverseUnifiedHunk(task.className() + "#" + h,
                        task.patchedSource(), task.patchText(), h);
            } catch (Throwable t) {
                results.add(new BytecodeHunkResult(task.inServer(), true, "MUST_RESTART", "hunk_reverse_failed"));
                continue;
            }
            Map<String, byte[]> mutRaw;
            try {
                mutRaw = mutator.compileSourceInMemory(task.className(), mutSrc);
            } catch (Throwable t) {
                results.add(new BytecodeHunkResult(task.inServer(), true, "MUST_RESTART", "compile_structural"));
                continue;
            }

            Map<String, byte[]> mutByInternal = toInternalMap(mutRaw);
            if (!cleanByInternal.keySet().equals(mutByInternal.keySet())) {
                results.add(new BytecodeHunkResult(task.inServer(), true, "MUST_RESTART", "inner_class_set_changed"));
                continue;
            }

            List<String> changedClasses = new ArrayList<>();
            for (String internal : cleanByInternal.keySet()) {
                String md = BytecodeUtils.classBehaviorDigest(mutByInternal.get(internal));
                if (!cleanDigests.get(internal).equals(md)) {
                    changedClasses.add(internal);
                }
            }
            if (changedClasses.isEmpty()) {
                results.add(new BytecodeHunkResult(task.inServer(), true, "SOURCE_ONLY", "no_bytecode_diff"));
                continue;
            }

            boolean allEligible = true;
            String failBucket = "";
            for (String internal : changedClasses) {
                byte[] origBytes = origClasses.get(internal);
                if (origBytes == null) {
                    allEligible = false;
                    failBucket = "missing_orig_class";
                    break;
                }
                BytecodeUtils.SpliceResult sr = BytecodeUtils.analyzeAndSplice(
                        origBytes, cleanByInternal.get(internal), mutByInternal.get(internal),
                        null, cleanByInternal, origClasses);
                if (!sr.eligible()) {
                    allEligible = false;
                    failBucket = normalizeSpliceFailReason(sr.reason());
                    break;
                }
            }
            if (allEligible) {
                results.add(new BytecodeHunkResult(task.inServer(), true, "HOT_SWAPPABLE", "splice_ok"));
            } else {
                results.add(new BytecodeHunkResult(task.inServer(), true, "MUST_RESTART", failBucket));
            }
        }
        return new ClassEvalOutcome(task.inServer(), true, results);
    }

    private static Map<String, byte[]> toInternalMap(Map<String, byte[]> relPathMap) {
        Map<String, byte[]> out = new LinkedHashMap<>(relPathMap.size());
        for (Map.Entry<String, byte[]> e : relPathMap.entrySet()) {
            String k = e.getKey();
            if (k.endsWith(".class")) {
                out.put(k.substring(0, k.length() - 6), e.getValue());
            }
        }
        return out;
    }

    private static String normalizeSpliceFailReason(String reason) {
        if (reason == null) return "other";
        if (reason.contains("<clinit>")) return "clinit_changed";
        if (reason.contains("field")) return "field_changed";
        if (reason.contains("method set changed")) return "method_set_changed";
        if (reason.contains("method access")) return "method_access_changed";
        if (reason.contains("superclass") || reason.contains("interface")) return "super_or_interface_changed";
        if (reason.contains("class access")) return "class_access_changed";
        if (reason.contains("switch map") || reason.contains("synthetic") || reason.contains("missing in loaded class")) {
            return "synthetic_or_ref_mismatch";
        }
        if (reason.contains("no executable method body difference")) return "no_bytecode_diff";
        return "other:" + reason;
    }

    // ==================== Full 535 client-only hunk analysis (Task 08) ====================

    public record ClientHunkDetail(
            String id,
            String className,
            String pkg,
            int hunkIndex,
            boolean compiledClean,
            String swapBucket,      // HOT_SWAPPABLE, MUST_RESTART, SOURCE_ONLY
            String swapReason,
            String checkMode,       // DATA_CHECKABLE, SCREENSHOT_REQUIRED, UNVERIFIABLE
            String checkRule,
            String addedPreview
    ) {
    }

    public record ClientHunkAnalysisReport(
            int totalForgeHunks,
            int serverHunks,
            int clientOnlyHunks,
            int clientPatchFiles,
            int compiledClientClasses,
            int uncompiledClientClasses,
            Map<String, Integer> swapCounts,
            Map<String, Integer> mustRestartByReason,
            Map<String, Integer> checkModeCounts,
            Map<String, Integer> checkRuleCounts,
            Map<String, Integer> byPackageCounts,
            long elapsedMs,
            List<ClientHunkDetail> hunks
    ) {
    }

    /**
     * Evaluates all 535 client-only Forge 47.4.32 patch hunks using the full client classpath
     * ({@link ForgeMutator#forClient}) and {@code forgeClientJar}, classifying each hunk by both:
     *   1. Real bytecode-verified JVMTI hot-swap eligibility ({@code HOT_SWAPPABLE}, {@code MUST_RESTART}, {@code SOURCE_ONLY})
     *   2. Client verifier checkability ({@code DATA_CHECKABLE}, {@code SCREENSHOT_REQUIRED}, {@code UNVERIFIABLE})
     *
     * Optionally writes a human-readable dump of all client patch texts to {@code patchDumpOut}.
     */
    public static ClientHunkAnalysisReport analyzeClientHunks(
            ForgeEnvSetup env, int requestedThreads, java.nio.file.Path patchDumpOut
    ) throws Exception {
        long t0 = System.nanoTime();
        Set<String> serverClasses = new HashSet<>();
        try (ZipFile zf = new ZipFile(env.vanillaSrgServerJar().toFile())) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                String n = en.nextElement().getName();
                if (n.endsWith(".class")) {
                    serverClasses.add(n.substring(0, n.length() - 6));
                }
            }
        }

        record ClientHunkRaw(int hunkIndex, List<String> deleted, List<String> added, String unifiedText) {
        }
        record ClientClassTask(String className, String patchText, String patchedSource,
                               List<ClientHunkRaw> rawHunks, List<HunkEntry> staticEntries) {
        }

        int totalForgeHunks = 0;
        int serverHunks = 0;
        List<ClientClassTask> clientTasks = new ArrayList<>(250);
        Set<String> clientTopLevels = new HashSet<>();
        StringBuilder dumpBuf = patchDumpOut != null ? new StringBuilder(1 << 20) : null;

        try (ZipFile ud = new ZipFile(env.userdevJar().toFile());
             ZipFile patched = new ZipFile(env.patchedSourcesJar().toFile())) {
            List<String> patchNames = new ArrayList<>();
            Enumeration<? extends ZipEntry> en = ud.entries();
            while (en.hasMoreElements()) {
                String n = en.nextElement().getName();
                if (n.startsWith("patches/") && n.endsWith(".java.patch")) {
                    patchNames.add(n);
                }
            }
            patchNames.sort(String::compareTo);

            for (String patchName : patchNames) {
                String className = patchName.substring("patches/".length(), patchName.length() - ".java.patch".length());
                boolean inServer = serverClasses.contains(className);
                String patchText = readText(ud, patchName);
                String normPatch = patchText == null ? "" : patchText.replace("\r\n", "\n");
                List<String> plines = Arrays.asList(normPatch.split("\n", -1));

                List<ClientHunkRaw> rawHunks = new ArrayList<>();
                int idx = 0;
                int hunkNo = 0;
                while (idx < plines.size()) {
                    Matcher m = HUNK_HEADER.matcher(plines.get(idx));
                    if (!m.find()) {
                        idx++;
                        continue;
                    }
                    hunkNo++;
                    StringBuilder hb = new StringBuilder(plines.get(idx)).append('\n');
                    idx++;
                    List<String> added = new ArrayList<>();
                    List<String> deleted = new ArrayList<>();
                    while (idx < plines.size()
                            && !plines.get(idx).startsWith("@@ ")
                            && !plines.get(idx).startsWith("--- ")) {
                        String l = plines.get(idx);
                        hb.append(l).append('\n');
                        if (l.startsWith("+")) {
                            added.add(l.substring(1));
                        } else if (l.startsWith("-")) {
                            deleted.add(l.substring(1));
                        }
                        idx++;
                    }
                    rawHunks.add(new ClientHunkRaw(hunkNo, deleted, added, hb.toString()));
                }
                totalForgeHunks += hunkNo;
                if (inServer) {
                    serverHunks += hunkNo;
                    continue;
                }

                clientTopLevels.add(className);
                String patchedSource = readText(patched, className + ".java");
                String normSrc = patchedSource == null ? "" : patchedSource.replace("\r\n", "\n");
                List<String> sourceLines = normSrc.isEmpty() ? List.of() : Arrays.asList(normSrc.split("\n", -1));
                int[] braceDepths = computeLineBraceDepths(sourceLines);
                boolean[] inStaticInit = computeStaticInitMask(sourceLines, braceDepths);

                // Compute static fallback entries for this client class
                List<HunkEntry> staticEntries = new ArrayList<>();
                idx = 0;
                int sno = 0;
                while (idx < plines.size()) {
                    Matcher m = HUNK_HEADER.matcher(plines.get(idx));
                    if (!m.find()) {
                        idx++;
                        continue;
                    }
                    sno++;
                    int newStart = Integer.parseInt(m.group(3));
                    idx++;
                    List<String> added = new ArrayList<>();
                    List<String> deleted = new ArrayList<>();
                    List<Integer> changedNewLines = new ArrayList<>();
                    int curNewLine = newStart;
                    while (idx < plines.size()
                            && !plines.get(idx).startsWith("@@ ")
                            && !plines.get(idx).startsWith("--- ")) {
                        String l = plines.get(idx);
                        if (l.startsWith("+")) {
                            added.add(l.substring(1));
                            changedNewLines.add(curNewLine++);
                        } else if (l.startsWith("-")) {
                            deleted.add(l.substring(1));
                            changedNewLines.add(curNewLine);
                        } else if (l.startsWith(" ")) {
                            curNewLine++;
                        }
                        idx++;
                    }
                    staticEntries.add(classifyHunk(
                            patchName + "#" + sno, className, sno, false,
                            deleted, added, changedNewLines, sourceLines, braceDepths, inStaticInit));
                }

                clientTasks.add(new ClientClassTask(className, normPatch, normSrc, rawHunks, staticEntries));
                if (dumpBuf != null) {
                    dumpBuf.append("=== ").append(className).append(" (").append(hunkNo).append(" hunks) ===\n");
                    dumpBuf.append(normPatch).append('\n');
                }
            }
        }

        if (patchDumpOut != null && dumpBuf != null) {
            if (patchDumpOut.getParent() != null) {
                java.nio.file.Files.createDirectories(patchDumpOut.getParent());
            }
            java.nio.file.Files.writeString(patchDumpOut, dumpBuf.toString(), StandardCharsets.UTF_8);
        }

        // Load original compiled bytecode from forgeClientJar
        Map<String, Map<String, byte[]>> origClassesByTopLevel = new HashMap<>();
        try (ZipFile cliJar = new ZipFile(env.forgeClientJar().toFile())) {
            Enumeration<? extends ZipEntry> en = cliJar.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                String n = ze.getName();
                if (!n.endsWith(".class")) continue;
                String internal = n.substring(0, n.length() - 6);
                int dollar = internal.indexOf('$');
                String top = dollar >= 0 ? internal.substring(0, dollar) : internal;
                if (clientTopLevels.contains(top)) {
                    try (InputStream is = cliJar.getInputStream(ze)) {
                        origClassesByTopLevel.computeIfAbsent(top, k -> new LinkedHashMap<>())
                                .put(internal, is.readAllBytes());
                    }
                }
            }
        }

        int threads = Math.max(1, Math.min(requestedThreads > 0 ? requestedThreads : Runtime.getRuntime().availableProcessors(), 4));
        ForgeMutator clientMutator = ForgeMutator.forClient(env);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<List<ClientHunkDetail>>> futures = new ArrayList<>(clientTasks.size());
        int[] compiledCounters = new int[2]; // [0]=compiled, [1]=uncompiled

        for (ClientClassTask task : clientTasks) {
            Map<String, byte[]> origForClass = origClassesByTopLevel.getOrDefault(task.className(), Map.of());
            futures.add(pool.submit(() -> {
                PatchClassTask pt = new PatchClassTask(
                        task.className(), false, task.patchText(), task.patchedSource(),
                        task.rawHunks().size(), task.staticEntries());
                ClassEvalOutcome eval = evaluateClassHunks(clientMutator, pt, origForClass);
                synchronized (compiledCounters) {
                    if (eval.cleanCompiled()) compiledCounters[0]++;
                    else compiledCounters[1]++;
                }
                String pkg = packageOf(task.className());
                List<ClientHunkDetail> list = new ArrayList<>(task.rawHunks().size());
                for (int i = 0; i < task.rawHunks().size(); i++) {
                    ClientHunkRaw raw = task.rawHunks().get(i);
                    BytecodeHunkResult bhr = eval.results().get(i);
                    String[] check = classifyClientCheckability(
                            task.className(), pkg, bhr.bucket(), raw.deleted(), raw.added());
                    String preview = summarizeLines(raw.added(), raw.deleted());
                    list.add(new ClientHunkDetail(
                            "patches/" + task.className() + ".java.patch#" + raw.hunkIndex(),
                            task.className(),
                            pkg,
                            raw.hunkIndex(),
                            eval.cleanCompiled(),
                            bhr.bucket(),
                            bhr.reason(),
                            check[0],
                            check[1],
                            preview
                    ));
                }
                return list;
            }));
        }

        List<ClientHunkDetail> allDetails = new ArrayList<>(600);
        try {
            for (Future<List<ClientHunkDetail>> f : futures) {
                allDetails.addAll(f.get());
            }
        } finally {
            pool.shutdownNow();
        }

        Map<String, Integer> swapCounts = new TreeMap<>();
        Map<String, Integer> mustRestartReasons = new TreeMap<>();
        Map<String, Integer> checkModeCounts = new TreeMap<>();
        Map<String, Integer> checkRuleCounts = new TreeMap<>();
        Map<String, Integer> byPkg = new TreeMap<>();
        for (ClientHunkDetail d : allDetails) {
            swapCounts.merge(d.swapBucket(), 1, Integer::sum);
            if ("MUST_RESTART".equals(d.swapBucket())) {
                mustRestartReasons.merge(d.swapReason(), 1, Integer::sum);
            }
            checkModeCounts.merge(d.checkMode(), 1, Integer::sum);
            checkRuleCounts.merge(d.checkMode() + ":" + d.checkRule(), 1, Integer::sum);
            byPkg.merge(d.pkg(), 1, Integer::sum);
        }

        long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;
        return new ClientHunkAnalysisReport(
                totalForgeHunks,
                serverHunks,
                allDetails.size(),
                clientTasks.size(),
                compiledCounters[0],
                compiledCounters[1],
                swapCounts,
                mustRestartReasons,
                checkModeCounts,
                checkRuleCounts,
                byPkg,
                elapsedMs,
                allDetails
        );
    }

    private static String packageOf(String internalClassName) {
        int slash = internalClassName.lastIndexOf('/');
        return slash < 0 ? "" : internalClassName.substring(0, slash).replace('/', '.');
    }

    private static String summarizeLines(List<String> added, List<String> deleted) {
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (String l : added) {
            String t = l.strip();
            if (t.isEmpty() || t.startsWith("//") || t.startsWith("*") || t.startsWith("import ")) continue;
            if (count > 0) sb.append(" | ");
            sb.append('+').append(t);
            if (++count >= 3 || sb.length() > 180) break;
        }
        if (count == 0) {
            for (String l : deleted) {
                String t = l.strip();
                if (t.isEmpty() || t.startsWith("//") || t.startsWith("*")) continue;
                if (count > 0) sb.append(" | ");
                sb.append('-').append(t);
                if (++count >= 2 || sb.length() > 140) break;
            }
        }
        String res = sb.toString();
        return res.length() > 220 ? res.substring(0, 217) + "..." : res;
    }

    /**
     * Classifies a single client-only Forge hunk into DATA_CHECKABLE, SCREENSHOT_REQUIRED, or UNVERIFIABLE
     * with an explicit rule tag so every count can be audited line-by-line.
     */
    private static String[] classifyClientCheckability(
            String className, String pkg, String swapBucket, List<String> deleted, List<String> added
    ) {
        if ("SOURCE_ONLY".equals(swapBucket)) {
            return new String[]{"UNVERIFIABLE", "source_only_no_bytecode_diff"};
        }
        String joined = String.join("\n", added) + "\n" + String.join("\n", deleted);

        // 1. Online services / OS-native peripherals / early splash / crash report / JVM entrypoint
        if (className.startsWith("com/mojang/realmsclient/")) {
            return new String[]{"UNVERIFIABLE", "realms_online_service"};
        }
        if (className.equals("net/minecraft/client/main/Main")
                || className.equals("net/minecraft/client/User")
                || className.equals("com/mojang/blaze3d/platform/Window")
                || className.equals("com/mojang/blaze3d/platform/NativeImage")
                || className.equals("com/mojang/blaze3d/platform/ScreenManager")
                || className.equals("com/mojang/blaze3d/platform/MacosUtil")
                || className.equals("com/mojang/blaze3d/platform/ClipboardManager")
                || className.contains("LanServer")
                || className.contains("Telemetry")
                || className.contains("SocialInteractions")) {
            return new String[]{"UNVERIFIABLE", "os_window_auth_or_external_service"};
        }
        if (joined.contains("ImmediateWindowHandler")
                || joined.contains("CrashReport")
                || joined.contains("ClientModLoader.completeModLoading")
                || joined.contains("ClientModLoader.begin")) {
            return new String[]{"UNVERIFIABLE", "early_bootstrap_or_crash_path"};
        }

        // 2. Explicit Forge event posting or client hook returning inspectable state / registry / input / network
        boolean hasEventOrDataHook =
                joined.contains("EVENT_BUS.post")
                || joined.contains("ForgeHooksClient.on")
                || joined.contains("ForgeHooksClient.fire")
                || joined.contains("ForgeHooksClient.gather")
                || joined.contains("ForgeHooksClient.handle")
                || joined.contains("ForgeHooksClient.should")
                || joined.contains("ForgeHooksClient.is")
                || joined.contains("ForgeHooksClient.get")
                || joined.contains("ForgeHooksClient.register")
                || joined.contains("ForgeHooksClient.load")
                || joined.contains("ForgeHooksClient.init")
                || joined.contains("ForgeHooksClient.create")
                || joined.contains("ClientHooks.")
                || joined.contains("NetworkHooks.")
                || joined.contains("ForgeEventFactory.")
                || joined.contains("KeyModifier")
                || joined.contains("KeyConflictContext")
                || joined.contains("IForgeKeyMapping")
                || joined.contains("IForgeBakedModel")
                || joined.contains("IClientItemExtensions")
                || joined.contains("IClientBlockExtensions")
                || joined.contains("IClientFluidTypeExtensions")
                || joined.contains("IClientMobEffectExtensions")
                || joined.contains("ForgeRegistries")
                || joined.contains("ModelData")
                || joined.contains("onDataPacket")
                || joined.contains("getArmorTexture")
                || joined.contains("getArmorModel");

        // Purely pixel / OpenGL / shader / vertex-color / blend / fog / light / screen-fill rendering changes
        boolean isRenderingClass =
                className.startsWith("com/mojang/blaze3d/")
                || className.startsWith("net/minecraft/client/renderer/")
                || className.equals("net/minecraft/client/gui/screens/inventory/tooltip/TooltipRenderUtil")
                || className.equals("net/minecraft/client/gui/Gui")
                || className.equals("net/minecraft/client/gui/Font")
                || className.equals("net/minecraft/client/gui/GuiGraphics")
                || className.equals("net/minecraft/client/particle/TerrainParticle")
                || className.equals("net/minecraft/client/particle/Particle");

        boolean hasVisualDrawOps =
                joined.contains("RenderSystem.")
                || joined.contains("GlStateManager.")
                || joined.contains("GL11.")
                || joined.contains("GL30.")
                || joined.contains("EXTFramebuffer")
                || joined.contains("stencilEnabled")
                || joined.contains("fillGradient")
                || joined.contains("renderTooltipBackground")
                || joined.contains("blit(")
                || joined.contains("vertex(")
                || joined.contains("putBulkData")
                || joined.contains("m_85995_") // putBulkData / vertex color
                || joined.contains("setShaderColor")
                || joined.contains("blendFunc")
                || joined.contains("RenderType")
                || joined.contains("ShaderInstance")
                || joined.contains("LightTexture")
                || joined.contains("FogRenderer")
                || joined.contains("getOverlayCoords")
                || joined.contains("color(")
                || joined.contains("lastBrightness");

        // Distinguish pixel-only rendering changes from data/event-observable hooks
        if (isRenderingClass && hasVisualDrawOps && !hasEventOrDataHook) {
            return new String[]{"SCREENSHOT_REQUIRED", "pixel_gl_color_or_shader_output"};
        }
        if (className.startsWith("com/mojang/blaze3d/pipeline/")
                || className.startsWith("com/mojang/blaze3d/vertex/")
                || className.equals("com/mojang/blaze3d/platform/GlStateManager")
                || className.equals("net/minecraft/client/gui/screens/inventory/tooltip/TooltipRenderUtil")
                || className.equals("net/minecraft/client/renderer/FogRenderer")
                || className.equals("net/minecraft/client/renderer/LightTexture")) {
            if (!hasEventOrDataHook) {
                return new String[]{"SCREENSHOT_REQUIRED", "render_pipeline_or_color_blend"};
            }
        }

        // Everything else in client UI/input/HUD/models/particles/sound/network/entity/extensions/colors/events
        if (hasEventOrDataHook) {
            return new String[]{"DATA_CHECKABLE", "forge_event_or_client_hook"};
        }
        if (className.startsWith("net/minecraft/client/gui/")
                || className.startsWith("net/minecraft/client/KeyMapping")
                || className.startsWith("net/minecraft/client/KeyboardHandler")
                || className.startsWith("net/minecraft/client/MouseHandler")
                || className.startsWith("net/minecraft/client/Options")) {
            return new String[]{"DATA_CHECKABLE", "gui_input_or_options_state"};
        }
        if (className.startsWith("net/minecraft/client/resources/")
                || className.startsWith("net/minecraft/client/color/")
                || className.startsWith("net/minecraft/client/sounds/")
                || className.startsWith("net/minecraft/client/particle/")
                || className.startsWith("net/minecraft/client/multiplayer/")
                || className.startsWith("net/minecraft/client/player/")
                || className.startsWith("net/minecraft/client/searchtree/")
                || className.startsWith("net/minecraft/client/Minecraft")) {
            return new String[]{"DATA_CHECKABLE", "client_state_registry_or_network"};
        }
        if (isRenderingClass) {
            // Remaining rendering-class changes (model baking / sprite / render-layer / entity render plumbing)
            if (className.contains("/model/") || className.contains("/texture/") || className.contains("Model")
                    || className.contains("Atlas") || className.contains("Sprite") || className.contains("BlockColors")
                    || className.contains("ItemProperties")) {
                return new String[]{"DATA_CHECKABLE", "model_texture_or_render_registry"};
            }
            return new String[]{"SCREENSHOT_REQUIRED", "renderer_visual_behavior"};
        }
        return new String[]{"DATA_CHECKABLE", "client_general_logic"};
    }
}
