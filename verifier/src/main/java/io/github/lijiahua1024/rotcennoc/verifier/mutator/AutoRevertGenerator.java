package io.github.lijiahua1024.rotcennoc.verifier.mutator;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.lijiahua1024.rotcennoc.verifier.agent.BytecodeUtils;
import io.github.lijiahua1024.rotcennoc.verifier.setup.ForgeEnvSetup;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Automatic single-change Forge revert generator driven by {@code verifier/split/questions.json} (D35).
 *
 * <p>For each atomic change ID in the split manifest, reverses strictly that {@code (hunk_index, edit_index)}
 * block inside {@code userdev.jar}'s unified diff against ForgeGradle's {@code patched.jar}, compiles
 * in-memory with JDK 17, verifies bytecode changed relative to clean compilation, and reports
 * compilation failures explicitly without counting them as caught.
 */
public final class AutoRevertGenerator {
    private static final Gson PRETTY_GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private AutoRevertGenerator() {
    }

    public record TargetRequest(
            String changeId,
            String questionId,
            String scenario
    ) {
    }

    public record SplitChangeInfo(
            String id,
            String splitQuestionId,
            String kind,
            String patchFile,
            int hunkIndex,
            int editIndex,
            int newStart,
            String targetMethod,
            boolean clientOnlyQuestion
    ) {
        public String className() {
            if (patchFile == null) {
                return "";
            }
            String s = patchFile;
            if (s.startsWith("patches/")) {
                s = s.substring("patches/".length());
            }
            if (s.endsWith(".java.patch")) {
                s = s.substring(0, s.length() - ".java.patch".length());
            }
            return s;
        }
    }

    public record GeneratedItem(
            String changeId,
            String questionId,
            String splitQuestionId,
            String scenario,
            String className,
            String targetMethod,
            String kind,
            int hunkIndex,
            int editIndex,
            int newStart,
            boolean inServerJar,
            boolean clientOnlyQuestion,
            String compilerClasspath, // "server", "client", "none"
            String status,            // READY, COMPILE_ERROR, NON_PATCH_EDIT, NO_BYTECODE_DIFF, CLIENT_ONLY_SKIPPED, CLEAN_COMPILE_ERROR, REVERSE_ERROR
            boolean compiles,
            boolean bytecodeChanged,
            String errorCategory,
            List<String> compileErrors,
            List<String> removedForgeLines,
            List<String> restoredVanillaLines,
            ForgeMutator.MutationSpec mutationSpec
    ) {
    }

    public record Summary(
            int totalRequested,
            int patchEdits,
            int nonPatchEdits,
            int compiledTotal,
            int readyTotal,
            int noBytecodeDiffTotal,
            int compileErrorTotal,
            int reverseErrorTotal,
            int cleanCompileErrorTotal,
            int clientSkippedTotal,
            int serverTotal,
            int serverCompiled,
            int serverReady,
            int clientTotal,
            int clientCompiled,
            int clientReady,
            Map<String, Integer> byStatus,
            Map<String, Integer> compileErrorCategories,
            long elapsedMs
    ) {
    }

    public record PlanReport(
            Summary summary,
            List<GeneratedItem> items
    ) {
        public List<ForgeMutator.MutationSpec> readySpecs() {
            List<ForgeMutator.MutationSpec> out = new ArrayList<>();
            for (GeneratedItem it : items) {
                if ("READY".equals(it.status()) && it.mutationSpec() != null) {
                    out.add(it.mutationSpec());
                }
            }
            return out;
        }
    }

    public record ControlItem(
            String questionId,
            String targetMethod,
            String status,          // READY or ERROR
            String error,
            ForgeMutator.MutationSpec mutationSpec
    ) {
    }

    public record ControlReport(
            List<ControlItem> items,
            long elapsedMs
    ) {
    }

    /**
     * Builds behavior-preserving "control" mutations (Task 35 rework #2): one per target method of each
     * requested question. A control inserts a single empty line inside the target method body (or, as a
     * fallback, right after the class declaration) so the compiled class bytes differ from the clean Forge
     * build while behavior is unchanged. Executed through the same fast-catalog path as real reverts, its
     * recorded trace must equal the real-Forge baseline; a scenario whose trace changes is detecting the
     * rewrite (line numbers, stack text, class bytes, environment) instead of behavior.
     */
    public static ControlReport generateControls(
            ForgeEnvSetup env, Path splitJsonPath, List<String> questionIds
    ) throws Exception {
        long t0 = System.nanoTime();
        JsonObject root = JsonParser.parseString(Files.readString(splitJsonPath, StandardCharsets.UTF_8)).getAsJsonObject();
        Map<String, JsonObject> byQid = new HashMap<>();
        for (JsonElement qEl : root.getAsJsonArray("questions")) {
            JsonObject q = qEl.getAsJsonObject();
            byQid.put(q.get("id").getAsString(), q);
        }
        Path serverJar = Files.isRegularFile(env.forgeServerJar())
                ? env.forgeServerJar()
                : env.vanillaSrgServerJar();
        Set<String> serverClasses = loadServerClassSet(serverJar);
        ForgeMutator mutator = new ForgeMutator(env, false);
        List<ControlItem> items = new ArrayList<>();
        Set<String> seenControlIds = new HashSet<>();
        for (String qid : questionIds) {
            JsonObject q = byQid.get(qid);
            if (q == null) {
                items.add(new ControlItem(qid, "", "ERROR", "unknown question id in split manifest", null));
                continue;
            }
            JsonArray methodsArr = q.getAsJsonArray("methods");
            if (methodsArr == null || methodsArr.size() == 0) {
                items.add(new ControlItem(qid, "", "ERROR", "question has no target methods in split manifest", null));
                continue;
            }
            for (JsonElement mEl : methodsArr) {
                JsonObject m = mEl.getAsJsonObject();
                String cls = m.get("moj_class").getAsString();
                String srg = m.get("srg_method").getAsString();
                String desc = m.has("desc_moj") ? m.get("desc_moj").getAsString() : "";
                String superseded = (m.has("superseded_by_forge_sig") && !m.get("superseded_by_forge_sig").isJsonNull())
                        ? m.get("superseded_by_forge_sig").getAsString().trim()
                        : "";
                String targetMethod = cls + "#" + (!superseded.isEmpty() ? superseded : (srg + desc));
                String methodNameForEdit = srg;
                if (!superseded.isEmpty()) {
                    int paren = superseded.indexOf('(');
                    methodNameForEdit = paren > 0 ? superseded.substring(0, paren) : superseded;
                }
                String targetClassName = cls.replace('.', '/');
                int dollar = targetClassName.indexOf('$');
                String sourceClassName = dollar >= 0 ? targetClassName.substring(0, dollar) : targetClassName;
                String innerTypePath = dollar >= 0 ? targetClassName.substring(dollar + 1) : null;
                String baseSpecId = "control:" + qid + ":" + srg;
                String specId = baseSpecId;
                int dup = 2;
                while (!seenControlIds.add(specId)) {
                    specId = baseSpecId + ":" + (dup++);
                }
                try {
                    if (!serverClasses.contains(targetClassName)) {
                        throw new IllegalStateException("class " + targetClassName + " is not in the server jar");
                    }
                    ForgeMutator.MutationSpec spec = new ForgeMutator.MutationSpec(
                            specId,
                            qid,
                            "control_noop",
                            "server",
                            sourceClassName,
                            "Behavior-preserving line-number control for " + targetMethod,
                            false,
                            "control_noop",
                            List.of(new ForgeMutator.Edit("blankLineInMethod", methodNameForEdit, innerTypePath, null, null, null))
                    );
                    try {
                        validateControlCompile(mutator, spec, sourceClassName, targetClassName);
                    } catch (Exception primary) {
                        // Fallback: blank line after the enclosing top-level class declaration shifts every
                        // method's line numbers across the top-level class and all inner classes.
                        ForgeMutator.MutationSpec fallback = new ForgeMutator.MutationSpec(
                                specId + ":type",
                                qid,
                                "control_noop",
                                "server",
                                sourceClassName,
                                "Behavior-preserving class-level line-number control for " + targetMethod,
                                false,
                                "control_noop",
                                List.of(new ForgeMutator.Edit("blankLineAfterClassDecl", null, null, null, null, null))
                        );
                        try {
                            validateControlCompile(mutator, fallback, sourceClassName, targetClassName);
                            spec = fallback;
                        } catch (Exception ignoredFallback) {
                            throw new IllegalStateException(
                                    "in-method rewrite failed (" + primary.getMessage() + "); class-level rewrite failed ("
                                            + ignoredFallback.getMessage() + ")");
                        }
                    }
                    items.add(new ControlItem(qid, targetMethod, "READY", null, spec));
                } catch (Throwable t) {
                    items.add(new ControlItem(qid, targetMethod, "ERROR",
                            t.getMessage() != null ? t.getMessage() : t.toString(), null));
                }
            }
        }
        return new ControlReport(items, (System.nanoTime() - t0) / 1_000_000L);
    }

    /**
     * Compiles a control spec and proves it is a real rewrite that preserves behavior: the compiled
     * bytes of {@code targetClassName} (which may be an inner class inside {@code sourceClassName})
     * must differ from the clean compile (line numbers moved), while the debug-stripped behavior
     * digest of every compiled class must equal the clean compile.
     */
    private static void validateControlCompile(
            ForgeMutator mutator, ForgeMutator.MutationSpec spec, String sourceClassName, String targetClassName
    ) throws Exception {
        Map<String, byte[]> clean = mutator.getOrCompileCleanClasses(sourceClassName, "server");
        ForgeMutator.CompiledClasses mutated = mutator.compileMutatedClasses(spec, null);
        String targetEntry = targetClassName + ".class";
        byte[] cleanTarget = clean.get(targetEntry);
        byte[] mutatedTarget = mutated.classes().get(targetEntry);
        if (cleanTarget == null || mutatedTarget == null) {
            throw new IllegalStateException("control compile missing " + targetEntry);
        }
        if (java.util.Arrays.equals(cleanTarget, mutatedTarget)) {
            throw new IllegalStateException("control rewrite produced identical class bytes for " + targetEntry);
        }
        for (Map.Entry<String, byte[]> e : mutated.classes().entrySet()) {
            byte[] cleanBytes = clean.get(e.getKey());
            if (cleanBytes == null) {
                continue;
            }
            if (!BytecodeUtils.classBehaviorDigest(cleanBytes).equals(BytecodeUtils.classBehaviorDigest(e.getValue()))) {
                throw new IllegalStateException("control rewrite changed the behavior digest of " + e.getKey());
            }
        }
    }

    public static Map<String, SplitChangeInfo> indexSplitManifest(Path splitJsonPath) throws IOException {
        JsonObject root = JsonParser.parseString(Files.readString(splitJsonPath, StandardCharsets.UTF_8)).getAsJsonObject();
        Map<String, SplitChangeInfo> byId = new LinkedHashMap<>();
        for (JsonElement qEl : root.getAsJsonArray("questions")) {
            JsonObject q = qEl.getAsJsonObject();
            String qid = q.get("id").getAsString();
            boolean clientOnly = q.has("client_only") && q.get("client_only").getAsBoolean();
            JsonArray changes = q.getAsJsonArray("changes");
            if (changes == null) {
                continue;
            }
            for (JsonElement cEl : changes) {
                JsonObject c = cEl.getAsJsonObject();
                String cid = c.get("id").getAsString();
                SplitChangeInfo info = new SplitChangeInfo(
                        cid,
                        qid,
                        c.has("kind") ? c.get("kind").getAsString() : "",
                        c.has("patch_file") ? c.get("patch_file").getAsString() : "",
                        c.has("hunk_index") ? c.get("hunk_index").getAsInt() : 0,
                        c.has("edit_index") ? c.get("edit_index").getAsInt() : 0,
                        c.has("new_start") ? c.get("new_start").getAsInt() : 0,
                        c.has("target_method") ? c.get("target_method").getAsString() : "",
                        clientOnly
                );
                byId.put(cid, info);
            }
        }
        return byId;
    }

    public static List<TargetRequest> requestsForAll(Path splitJsonPath) throws IOException {
        Map<String, SplitChangeInfo> index = indexSplitManifest(splitJsonPath);
        List<TargetRequest> out = new ArrayList<>(index.size());
        for (SplitChangeInfo info : index.values()) {
            out.add(new TargetRequest(info.id(), info.splitQuestionId(), info.splitQuestionId()));
        }
        return out;
    }

    public static List<TargetRequest> requestsForQuestions(Path splitJsonPath, List<String> questionIds) throws IOException {
        JsonObject root = JsonParser.parseString(Files.readString(splitJsonPath, StandardCharsets.UTF_8)).getAsJsonObject();
        Map<String, JsonObject> byQid = new HashMap<>();
        for (JsonElement qEl : root.getAsJsonArray("questions")) {
            JsonObject q = qEl.getAsJsonObject();
            byQid.put(q.get("id").getAsString(), q);
        }
        List<TargetRequest> out = new ArrayList<>();
        for (String qid : questionIds) {
            JsonObject q = byQid.get(qid);
            if (q == null) {
                throw new IllegalArgumentException("Unknown split question id: " + qid);
            }
            for (JsonElement cEl : q.getAsJsonArray("changes")) {
                String cid = cEl.getAsJsonObject().get("id").getAsString();
                out.add(new TargetRequest(cid, qid, qid));
            }
        }
        return out;
    }

    public static List<TargetRequest> loadRequestsFile(Path specFile) throws IOException {
        TargetRequest[] arr = PRETTY_GSON.fromJson(Files.readString(specFile, StandardCharsets.UTF_8), TargetRequest[].class);
        if (arr == null) {
            return List.of();
        }
        return List.of(arr);
    }

    public static PlanReport generate(
            ForgeEnvSetup env,
            Path splitJsonPath,
            List<TargetRequest> requests,
            boolean includeClient,
            int requestedThreads
    ) throws Exception {
        long t0 = System.nanoTime();
        Map<String, SplitChangeInfo> splitIndex = indexSplitManifest(splitJsonPath);

        Set<String> serverClasses = loadServerClassSet(env.vanillaSrgServerJar());
        ForgeMutator serverMutator = new ForgeMutator(env, false);
        ForgeMutator clientMutator = includeClient ? ForgeMutator.forClient(env) : null;

        record CleanCacheEntry(boolean ok, String compilerClasspath, Map<String, String> digests, List<String> errors) {
        }
        ConcurrentHashMap<String, CleanCacheEntry> cleanCache = new ConcurrentHashMap<>();

        // Group by className so clean source & clean compilation are computed once per class without contention
        Map<String, List<Integer>> byClass = new LinkedHashMap<>();
        List<Integer> ungrouped = new ArrayList<>();
        for (int i = 0; i < requests.size(); i++) {
            TargetRequest req = requests.get(i);
            SplitChangeInfo info = splitIndex.get(req.changeId());
            if (info == null || !"patch_edit".equals(info.kind()) || info.hunkIndex() <= 0 || info.editIndex() <= 0) {
                ungrouped.add(i);
            } else {
                byClass.computeIfAbsent(info.className(), k -> new ArrayList<>()).add(i);
            }
        }

        GeneratedItem[] results = new GeneratedItem[requests.size()];
        for (int i : ungrouped) {
            TargetRequest req = requests.get(i);
            SplitChangeInfo info = splitIndex.get(req.changeId());
            if (info == null) {
                results[i] = new GeneratedItem(
                        req.changeId(), req.questionId(), "", req.scenario(), "", "",
                        "unknown", 0, 0, 0, false, false, "none",
                        "NON_PATCH_EDIT", false, false, "unknown_change_id",
                        List.of("Change id not found in split manifest: " + req.changeId()),
                        List.of(), List.of(), null
                );
            } else {
                String cls = info.className();
                boolean inSrv = serverClasses.contains(cls);
                results[i] = new GeneratedItem(
                        req.changeId(), req.questionId(), info.splitQuestionId(), req.scenario(),
                        cls, info.targetMethod(), info.kind(), info.hunkIndex(), info.editIndex(), info.newStart(),
                        inSrv, info.clientOnlyQuestion(), "none",
                        "NON_PATCH_EDIT", false, false, "non_patch_edit:" + info.kind(),
                        List.of("Non-patch_edit change (" + info.kind() + ") has no single source hunk to auto-revert"),
                        List.of(), List.of(), null
                );
            }
        }

        int threads = Math.max(1, Math.min(requestedThreads > 0 ? requestedThreads : Runtime.getRuntime().availableProcessors(), 4));
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<Void>> futures = new ArrayList<>(byClass.size());
        List<String> classOrder = new ArrayList<>(byClass.keySet());
        int totalClasses = classOrder.size();
        java.util.concurrent.atomic.AtomicInteger doneClasses = new java.util.concurrent.atomic.AtomicInteger();

        for (String cls : classOrder) {
            List<Integer> indices = byClass.get(cls);
            futures.add(pool.submit(() -> {
                boolean inSrv = serverClasses.contains(cls);
                ForgeMutator chosenMutator = null;
                String chosenSide = "none";

                CleanCacheEntry cleanEntry = cleanCache.computeIfAbsent(cls, k -> {
                    try {
                        String cleanSrc = serverMutator.loadPatchedSource(cls, false);
                        if (inSrv) {
                            ForgeMutator.CompileResult srvRes = serverMutator.compileSourceInMemoryDetailed(cls, cleanSrc);
                            if (srvRes.ok()) {
                                return new CleanCacheEntry(true, "server", behaviorDigests(srvRes.classes()), List.of());
                            }
                            if (clientMutator != null) {
                                ForgeMutator.CompileResult cliRes = clientMutator.compileSourceInMemoryDetailed(cls, cleanSrc);
                                if (cliRes.ok()) {
                                    return new CleanCacheEntry(true, "client", behaviorDigests(cliRes.classes()), List.of());
                                }
                                return new CleanCacheEntry(false, "client", Map.of(), cliRes.errors());
                            }
                            return new CleanCacheEntry(false, "server", Map.of(), srvRes.errors());
                        } else if (clientMutator != null) {
                            ForgeMutator.CompileResult cliRes = clientMutator.compileSourceInMemoryDetailed(cls, cleanSrc);
                            if (cliRes.ok()) {
                                return new CleanCacheEntry(true, "client", behaviorDigests(cliRes.classes()), List.of());
                            }
                            return new CleanCacheEntry(false, "client", Map.of(), cliRes.errors());
                        } else {
                            return new CleanCacheEntry(false, "skipped", Map.of(), List.of("client-only class skipped (--include-client not set)"));
                        }
                    } catch (Throwable t) {
                        return new CleanCacheEntry(false, inSrv ? "server" : "client", Map.of(), List.of(t.toString()));
                    }
                });

                if ("server".equals(cleanEntry.compilerClasspath())) {
                    chosenMutator = serverMutator;
                    chosenSide = "server";
                } else if ("client".equals(cleanEntry.compilerClasspath())) {
                    chosenMutator = clientMutator;
                    chosenSide = "client";
                }

                String cleanSrc = null;
                String patchText = null;
                if (cleanEntry.ok() && chosenMutator != null) {
                    cleanSrc = chosenMutator.loadPatchedSource(cls, false);
                    patchText = chosenMutator.loadUserdevPatch(cls);
                }

                for (int idx : indices) {
                    TargetRequest req = requests.get(idx);
                    SplitChangeInfo info = splitIndex.get(req.changeId());
                    if ("skipped".equals(cleanEntry.compilerClasspath())) {
                        results[idx] = new GeneratedItem(
                                req.changeId(), req.questionId(), info.splitQuestionId(), req.scenario(),
                                cls, info.targetMethod(), info.kind(), info.hunkIndex(), info.editIndex(), info.newStart(),
                                inSrv, info.clientOnlyQuestion(), "none",
                                "CLIENT_ONLY_SKIPPED", false, false, "client_only_skipped",
                                cleanEntry.errors(), List.of(), List.of(), null
                        );
                        continue;
                    }
                    if (!cleanEntry.ok() || chosenMutator == null) {
                        results[idx] = new GeneratedItem(
                                req.changeId(), req.questionId(), info.splitQuestionId(), req.scenario(),
                                cls, info.targetMethod(), info.kind(), info.hunkIndex(), info.editIndex(), info.newStart(),
                                inSrv, info.clientOnlyQuestion(), cleanEntry.compilerClasspath(),
                                "CLEAN_COMPILE_ERROR", false, false, categorizeCompileErrors(cleanEntry.errors()),
                                cleanEntry.errors(), List.of(), List.of(), null
                        );
                        continue;
                    }
                    if (patchText == null) {
                        results[idx] = new GeneratedItem(
                                req.changeId(), req.questionId(), info.splitQuestionId(), req.scenario(),
                                cls, info.targetMethod(), info.kind(), info.hunkIndex(), info.editIndex(), info.newStart(),
                                inSrv, info.clientOnlyQuestion(), chosenSide,
                                "REVERSE_ERROR", false, false, "missing_patch",
                                List.of("Missing userdev patch for " + cls), List.of(), List.of(), null
                        );
                        continue;
                    }

                    ForgeMutator.ReverseEditResult rev;
                    try {
                        rev = ForgeMutator.reverseUnifiedEditDetailed(
                                req.changeId(), cleanSrc, patchText,
                                info.hunkIndex(), info.editIndex(), info.newStart() > 0 ? info.newStart() : null);
                    } catch (Throwable t) {
                        results[idx] = new GeneratedItem(
                                req.changeId(), req.questionId(), info.splitQuestionId(), req.scenario(),
                                cls, info.targetMethod(), info.kind(), info.hunkIndex(), info.editIndex(), info.newStart(),
                                inSrv, info.clientOnlyQuestion(), chosenSide,
                                "REVERSE_ERROR", false, false, "reverse_failed",
                                List.of(t.toString()), List.of(), List.of(), null
                        );
                        continue;
                    }

                    if (rev.mutatedSource().equals(cleanSrc)) {
                        results[idx] = new GeneratedItem(
                                req.changeId(), req.questionId(), info.splitQuestionId(), req.scenario(),
                                cls, info.targetMethod(), info.kind(), info.hunkIndex(), info.editIndex(), info.newStart(),
                                inSrv, info.clientOnlyQuestion(), chosenSide,
                                "NO_BYTECODE_DIFF", true, false, "no_source_change",
                                List.of(), rev.removedForgeLines(), rev.restoredVanillaLines(), null
                        );
                        continue;
                    }

                    ForgeMutator.CompileResult comp = chosenMutator.compileSourceInMemoryDetailed(cls, rev.mutatedSource());
                    if (!comp.ok()) {
                        results[idx] = new GeneratedItem(
                                req.changeId(), req.questionId(), info.splitQuestionId(), req.scenario(),
                                cls, info.targetMethod(), info.kind(), info.hunkIndex(), info.editIndex(), info.newStart(),
                                inSrv, info.clientOnlyQuestion(), chosenSide,
                                "COMPILE_ERROR", false, false, categorizeCompileErrors(comp.errors()),
                                comp.errors(), rev.removedForgeLines(), rev.restoredVanillaLines(), null
                        );
                        continue;
                    }

                    Map<String, String> mutDigests = behaviorDigests(comp.classes());
                    boolean changed = !cleanEntry.digests().equals(mutDigests);
                    if (!changed) {
                        results[idx] = new GeneratedItem(
                                req.changeId(), req.questionId(), info.splitQuestionId(), req.scenario(),
                                cls, info.targetMethod(), info.kind(), info.hunkIndex(), info.editIndex(), info.newStart(),
                                inSrv, info.clientOnlyQuestion(), chosenSide,
                                "NO_BYTECODE_DIFF", true, false, "no_bytecode_diff",
                                List.of(), rev.removedForgeLines(), rev.restoredVanillaLines(), null
                        );
                        continue;
                    }

                    ForgeMutator.MutationSpec spec = new ForgeMutator.MutationSpec(
                            req.changeId(),
                            req.scenario(),
                            "auto_revert",
                            inSrv ? "server" : "client",
                            cls,
                            "Auto-revert " + req.changeId() + " (" + info.targetMethod() + ")",
                            true,
                            null,
                            List.of(new ForgeMutator.Edit(
                                    "revertPatchEdit", null, null,
                                    info.hunkIndex(), info.editIndex(),
                                    info.newStart() > 0 ? info.newStart() : null
                            ))
                    );
                    results[idx] = new GeneratedItem(
                            req.changeId(), req.questionId(), info.splitQuestionId(), req.scenario(),
                            cls, info.targetMethod(), info.kind(), info.hunkIndex(), info.editIndex(), info.newStart(),
                            inSrv, info.clientOnlyQuestion(), chosenSide,
                            "READY", true, true, "",
                            List.of(), rev.removedForgeLines(), rev.restoredVanillaLines(), spec
                    );
                }

                int d = doneClasses.incrementAndGet();
                if (totalClasses >= 50 && (d % 100 == 0 || d == totalClasses)) {
                    System.out.printf(Locale.ROOT, "[AutoRevert] Compiled %d/%d patched classes (%.1fs)...%n",
                            d, totalClasses, (System.nanoTime() - t0) / 1_000_000_000.0);
                }
                return null;
            }));
        }

        try {
            for (Future<Void> f : futures) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }

        List<GeneratedItem> items = List.of(results);
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;
        Summary summary = summarize(items, elapsedMs);
        return new PlanReport(summary, items);
    }

    static Summary summarize(List<GeneratedItem> items, long elapsedMs) {
        int patchEdits = 0, nonPatchEdits = 0, compiled = 0, ready = 0, noDiff = 0;
        int compErr = 0, revErr = 0, cleanErr = 0, cliSkip = 0;
        int srvTotal = 0, srvComp = 0, srvReady = 0;
        int cliTotal = 0, cliComp = 0, cliReady = 0;
        Map<String, Integer> byStatus = new TreeMap<>();
        Map<String, Integer> errCats = new TreeMap<>();

        for (GeneratedItem it : items) {
            byStatus.merge(it.status(), 1, Integer::sum);
            if ("patch_edit".equals(it.kind())) patchEdits++;
            else nonPatchEdits++;
            if (it.compiles()) compiled++;
            switch (it.status()) {
                case "READY" -> ready++;
                case "NO_BYTECODE_DIFF" -> noDiff++;
                case "COMPILE_ERROR" -> {
                    compErr++;
                    errCats.merge(it.errorCategory(), 1, Integer::sum);
                }
                case "REVERSE_ERROR" -> revErr++;
                case "CLEAN_COMPILE_ERROR" -> cleanErr++;
                case "CLIENT_ONLY_SKIPPED" -> cliSkip++;
                default -> { }
            }
            if (it.clientOnlyQuestion()) {
                cliTotal++;
                if (it.compiles()) cliComp++;
                if ("READY".equals(it.status())) cliReady++;
            } else {
                srvTotal++;
                if (it.compiles()) srvComp++;
                if ("READY".equals(it.status())) srvReady++;
            }
        }
        return new Summary(
                items.size(), patchEdits, nonPatchEdits, compiled, ready, noDiff,
                compErr, revErr, cleanErr, cliSkip,
                srvTotal, srvComp, srvReady, cliTotal, cliComp, cliReady,
                byStatus, errCats, elapsedMs
        );
    }

    public static String categorizeCompileErrors(List<String> errors) {
        if (errors == null || errors.isEmpty()) {
            return "unknown";
        }
        String joined = String.join("\n", errors).toLowerCase(Locale.ROOT);
        if (joined.contains("reached end of file while parsing")
                || joined.contains("';' expected")
                || joined.contains("illegal start of")
                || joined.contains("'else' without 'if'")
                || joined.contains("class, interface, enum, or record expected")
                || joined.contains("')' expected")) {
            return "syntax_or_brace_mismatch";
        }
        if (joined.contains("cannot find symbol")) {
            if (joined.contains("symbol:   variable") || joined.contains("symbol: variable")) {
                return "missing_symbol_variable";
            }
            if (joined.contains("symbol:   method") || joined.contains("symbol: method")) {
                return "missing_symbol_method";
            }
            if (joined.contains("symbol:   class") || joined.contains("symbol: class")) {
                return "missing_symbol_class";
            }
            return "missing_symbol_other";
        }
        if (joined.contains("incompatible types") || joined.contains("cannot be applied to given types")
                || joined.contains("no suitable method found") || joined.contains("no suitable constructor found")) {
            return "type_or_signature_mismatch";
        }
        if (joined.contains("might not have been initialized") || joined.contains("already defined")
                || joined.contains("unreachable statement") || joined.contains("missing return statement")) {
            return "control_flow_or_local_scope";
        }
        if (joined.contains("cannot assign a value to final variable") || joined.contains("has private access")
                || joined.contains("attempting to assign weaker access")) {
            return "access_or_final_modifier";
        }
        return "other";
    }

    private static Map<String, String> behaviorDigests(Map<String, byte[]> compiledClasses) {
        Map<String, String> out = new TreeMap<>();
        for (Map.Entry<String, byte[]> e : compiledClasses.entrySet()) {
            if (e.getKey().endsWith(".class")) {
                out.put(e.getKey(), BytecodeUtils.classBehaviorDigest(e.getValue()));
            }
        }
        return out;
    }

    private static Set<String> loadServerClassSet(Path vanillaSrgServerJar) throws IOException {
        Set<String> out = new HashSet<>();
        try (ZipFile zf = new ZipFile(vanillaSrgServerJar.toFile())) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                String n = en.nextElement().getName();
                if (n.endsWith(".class")) {
                    out.add(n.substring(0, n.length() - 6));
                }
            }
        }
        return out;
    }
}
