package io.github.lijiahua1024.rotcennoc.compatjudge;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.IincInsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.MultiANewArrayInsnNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Evaluates every Forge atomic change on every Minecraft method touched by a compat adapter
 * (D33, task 30 items 4 & 5).
 *
 * <p>Compares three bytecode versions of every touched method (vanilla, Forge-patched without
 * adapter, and adapter-patched with adapter), cross-references {@code verifier/split/questions.json},
 * {@code patches/manifest.json}, and Forge's {@code .java.patch} hunks, and classifies each atomic
 * Forge change as {@code DISABLED} or {@code PRESERVED} with a concrete reason.
 *
 * <p>Usage: ForgeCostAnalyzer questions.json manifest.json forge-userdev.jar with.zip without.zip
 * vanilla.jar adapter.jar out.json
 */
public final class ForgeCostAnalyzer {
    private static final Pattern IDENT_RE = Pattern.compile("\\b([A-Za-z_][A-Za-z0-9_]*)\\b");
    private static final Pattern HUNK_HEADER_RE = Pattern.compile("^@@ -(\\d+)(?:,(\\d+))? \\+(\\d+)(?:,(\\d+))? @@");
    private static final Set<String> MIXIN_INJECTOR_DESCS = Set.of(
            "Lorg/spongepowered/asm/mixin/injection/Inject;",
            "Lorg/spongepowered/asm/mixin/injection/Redirect;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyArg;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyArgs;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyConstant;",
            "Lorg/spongepowered/asm/mixin/Overwrite;",
            "Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;",
            "Lcom/llamalad7/mixinextras/injector/v2/WrapWithCondition;",
            "Lcom/llamalad7/mixinextras/injector/WrapWithCondition;",
            "Lcom/llamalad7/mixinextras/injector/ModifyExpressionValue;",
            "Lcom/llamalad7/mixinextras/injector/ModifyReturnValue;",
            "Lcom/llamalad7/mixinextras/injector/ModifyReceiver;",
            "Lcom/llamalad7/mixinextras/injector/wrapmethod/WrapMethod;"
    );

    private record MethodMeta(
            String methodKey,
            String questionId,
            String mojClass,
            String interClass,
            String mojMethod,
            String srgMethod,
            String interMethod,
            String descMoj,
            String descInter
    ) {}

    private record AtomicChange(
            String changeId,
            String questionId,
            String patchFile,
            int hunkIndex,
            int editIndex,
            String methodKey
    ) {}

    private record ConditionalMixinTouch(
            String mixinClass,
            String handlerName,
            String annDesc,
            boolean cancellable,
            String atValue
    ) {}

    public static void main(String[] args) throws IOException {
        if (args.length != 8) {
            System.err.println("Usage: ForgeCostAnalyzer questions.json manifest.json forge-userdev.jar "
                    + "with.zip without.zip vanilla.jar adapter.jar out.json");
            System.exit(2);
        }
        Path questionsPath = Path.of(args[0]);
        Path manifestPath = Path.of(args[1]);
        Path userdevJar = Path.of(args[2]);
        Map<String, byte[]> withBytes = Classes.read(Path.of(args[3]));
        Map<String, byte[]> withoutBytes = Classes.read(Path.of(args[4]));
        Map<String, byte[]> vanillaBytes = Classes.read(Path.of(args[5]));
        Map<String, byte[]> adapterBytes = Classes.read(Path.of(args[6]));
        Path outPath = Path.of(args[7]);

        Map<String, MethodMeta> metaByKey = new HashMap<>();
        Map<String, List<AtomicChange>> changesByMethod = new LinkedHashMap<>();
        Map<String, String> interToMojClass = new HashMap<>();
        Map<String, String> mojToInterClass = new HashMap<>();
        loadQuestionsAndManifest(questionsPath, manifestPath, metaByKey, changesByMethod, interToMojClass, mojToInterClass);

        // 1. Discover every Minecraft method touched in premixin.zip
        Map<String, Set<String>> touchedSources = new TreeMap<>();
        Map<String, ClassNode> withNodes = new HashMap<>();
        Map<String, ClassNode> withoutNodes = new HashMap<>();
        Map<String, ClassNode> vanillaNodes = new HashMap<>();

        for (Map.Entry<String, byte[]> e : withBytes.entrySet()) {
            String interCls = e.getKey();
            byte[] before = withoutBytes.get(interCls);
            if (before != null && Arrays.equals(before, e.getValue())) {
                continue;
            }
            ClassNode wcn = parseClass(e.getValue());
            ClassNode bcn = before != null ? parseClass(before) : null;
            withNodes.put(interCls, wcn);
            if (bcn != null) {
                withoutNodes.put(interCls, bcn);
            }
            byte[] vb = vanillaBytes.get(interCls);
            if (vb != null) {
                vanillaNodes.put(interCls, parseClass(vb));
            }
            Map<String, MethodNode> wMethods = indexMethods(wcn);
            Map<String, MethodNode> bMethods = bcn != null ? indexMethods(bcn) : Map.of();
            Set<String> allSigs = new TreeSet<>(wMethods.keySet());
            allSigs.addAll(bMethods.keySet());
            for (String sig : allSigs) {
                MethodNode wm = wMethods.get(sig);
                MethodNode bm = bMethods.get(sig);
                if (wm == null || bm == null || !insnsEqual(wm, bm)) {
                    touchedSources.computeIfAbsent(interCls + "#" + sig, k -> new LinkedHashSet<>())
                            .add("premixin_bytecode");
                }
            }
        }

        // 2. Also discover methods touched by conditional mixins inside adapter.jar
        Map<String, List<ConditionalMixinTouch>> mixinTouches = scanConditionalMixins(adapterBytes, withoutBytes, mojToInterClass);
        for (Map.Entry<String, List<ConditionalMixinTouch>> e : mixinTouches.entrySet()) {
            String methodKey = e.getKey();
            touchedSources.computeIfAbsent(methodKey, k -> new LinkedHashSet<>()).add("conditional_mixin");
            String interCls = methodKey.substring(0, methodKey.indexOf('#'));
            if (!withNodes.containsKey(interCls) && withBytes.containsKey(interCls)) {
                withNodes.put(interCls, parseClass(withBytes.get(interCls)));
            }
            if (!withoutNodes.containsKey(interCls) && withoutBytes.containsKey(interCls)) {
                withoutNodes.put(interCls, parseClass(withoutBytes.get(interCls)));
            }
            if (!vanillaNodes.containsKey(interCls) && vanillaBytes.containsKey(interCls)) {
                vanillaNodes.put(interCls, parseClass(vanillaBytes.get(interCls)));
            }
        }

        // 3. Evaluate every Forge atomic change on every touched method
        List<Map<String, Object>> touchedOut = new ArrayList<>();
        List<Map<String, Object>> changesOut = new ArrayList<>();
        TreeSet<String> disabledIds = new TreeSet<>();
        TreeSet<String> preservedIds = new TreeSet<>();

        try (ZipFile userdevZip = Files.isRegularFile(userdevJar) ? new ZipFile(userdevJar.toFile()) : null) {
            for (Map.Entry<String, Set<String>> e : touchedSources.entrySet()) {
                String methodKey = e.getKey();
                int hash = methodKey.indexOf('#');
                String interCls = methodKey.substring(0, hash);
                String sig = methodKey.substring(hash + 1);

                MethodNode vm = findMethod(vanillaNodes.get(interCls), sig);
                MethodNode fm = findMethod(withoutNodes.get(interCls), sig);
                MethodNode am = findMethod(withNodes.get(interCls), sig);

                boolean revertedToVanilla = vm != null && am != null && insnsEqual(vm, am);
                MethodMeta meta = metaByKey.get(methodKey);
                String mojMethod = meta != null
                        ? meta.mojClass() + "#" + meta.mojMethod() + meta.descMoj()
                        : interToMojClass.getOrDefault(interCls, interCls) + "#" + sig;
                String srgMethod = meta != null
                        ? meta.mojClass() + "#" + meta.srgMethod() + meta.descMoj()
                        : mojMethod;

                Map<String, Object> tRow = new LinkedHashMap<>();
                tRow.put("methodKey", methodKey);
                tRow.put("mojMethod", mojMethod);
                tRow.put("srgMethod", srgMethod);
                tRow.put("questionId", meta != null ? meta.questionId() : null);
                tRow.put("touchSources", new ArrayList<>(e.getValue()));
                tRow.put("revertedToVanilla", revertedToVanilla);
                touchedOut.add(tRow);

                List<AtomicChange> changes = changesByMethod.getOrDefault(methodKey, List.of());
                if (changes.isEmpty()) {
                    continue;
                }

                Map<String, Integer> forgeAddedCounts = forgeAddedRefCounts(fm, vm);
                List<ConditionalMixinTouch> cmTouches = mixinTouches.getOrDefault(methodKey, List.of());

                for (AtomicChange c : changes) {
                    Map<String, Integer> changeRefs = selectRefsForChange(c, changes.size(), forgeAddedCounts, userdevZip);
                    List<String> hookLabels = new ArrayList<>();
                    for (String ref : new TreeSet<>(changeRefs.keySet())) {
                        hookLabels.add(prettyRef(ref, interToMojClass));
                    }
                    String[] verdict = judgeChange(vm, fm, am, changeRefs, cmTouches, interToMojClass);
                    String status = verdict[0];
                    String reason = verdict[1];
                    if ("DISABLED".equals(status)) {
                        disabledIds.add(c.changeId());
                    } else {
                        preservedIds.add(c.changeId());
                    }
                    Map<String, Object> cRow = new LinkedHashMap<>();
                    cRow.put("changeId", c.changeId());
                    cRow.put("questionId", c.questionId());
                    cRow.put("methodKey", methodKey);
                    cRow.put("mojMethod", mojMethod);
                    cRow.put("srgMethod", srgMethod);
                    cRow.put("forgeHooks", hookLabels);
                    cRow.put("status", status);
                    cRow.put("reason", reason);
                    changesOut.add(cRow);
                }
            }
        }

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("format", 1);
        report.put("touchedMethods", touchedOut);
        report.put("changes", changesOut);
        report.put("disabledChanges", new ArrayList<>(disabledIds));
        report.put("preservedChanges", new ArrayList<>(preservedIds));

        if (outPath.getParent() != null) {
            Files.createDirectories(outPath.getParent());
        }
        Files.writeString(outPath, new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(report) + "\n",
                StandardCharsets.UTF_8);
    }

    private static String[] judgeChange(
            MethodNode vm,
            MethodNode fm,
            MethodNode am,
            Map<String, Integer> changeRefs,
            List<ConditionalMixinTouch> cmTouches,
            Map<String, String> interToMoj
    ) {
        if (am == null) {
            return new String[]{"DISABLED", "method_removed"};
        }
        if (vm != null && insnsEqual(vm, am)) {
            return new String[]{"DISABLED", "reverted_to_vanilla"};
        }
        for (ConditionalMixinTouch cm : cmTouches) {
            if ("Lorg/spongepowered/asm/mixin/Overwrite;".equals(cm.annDesc())
                    || "Lorg/spongepowered/asm/mixin/injection/Redirect;".equals(cm.annDesc())) {
                return new String[]{"DISABLED", "conditional_mixin_replaces_method:" + cm.mixinClass() + "#" + cm.handlerName()};
            }
            if ("Lorg/spongepowered/asm/mixin/injection/Inject;".equals(cm.annDesc())
                    && cm.cancellable() && "HEAD".equalsIgnoreCase(cm.atValue())) {
                return new String[]{"DISABLED", "conditional_mixin_cancels_head:" + cm.mixinClass() + "#" + cm.handlerName()};
            }
        }
        if (fm != null && insnsEqual(fm, am)) {
            return new String[]{"PRESERVED", "unchanged_from_forge"};
        }

        Set<AbstractInsnNode> reachable = reachableInsns(am);
        Map<String, Integer> actualCounts = countForgeRefs(am, null);
        Map<String, Integer> reachableCounts = countForgeRefs(am, reachable);
        Map<String, Integer> vanillaCounts = countForgeRefs(vm, null);

        for (Map.Entry<String, Integer> re : changeRefs.entrySet()) {
            String ref = re.getKey();
            int needed = re.getValue();
            int baseCount = vanillaCounts.getOrDefault(ref, 0);
            int presentAdded = actualCounts.getOrDefault(ref, 0) - baseCount;
            if (presentAdded < needed) {
                return new String[]{"DISABLED", "forge_hook_removed:" + prettyRef(ref, interToMoj)};
            }
            int reachAdded = reachableCounts.getOrDefault(ref, 0) - baseCount;
            if (reachAdded < needed) {
                return new String[]{"DISABLED", "forge_hook_unreachable:" + prettyRef(ref, interToMoj)};
            }
            if (ref.startsWith("M:") && allCallsDiscardReturn(am, reachable, ref) && !allCallsDiscardReturn(fm, null, ref)) {
                return new String[]{"DISABLED", "forge_return_discarded:" + prettyRef(ref, interToMoj)};
            }
        }

        if (changeRefs.isEmpty() && fm != null && vm != null) {
            // Pure control-flow/constant Forge change with no Forge call/field: verify Forge-only tokens remain.
            Set<String> fTokens = new HashSet<>(insnTokens(fm));
            fTokens.removeAll(insnTokens(vm));
            Set<String> aTokens = new HashSet<>(insnTokens(am));
            if (!fTokens.isEmpty() && !aTokens.containsAll(fTokens)) {
                return new String[]{"DISABLED", "forge_patch_altered"};
            }
        }
        return new String[]{"PRESERVED", "forge_hooks_preserved"};
    }

    private static boolean allCallsDiscardReturn(MethodNode mn, Set<AbstractInsnNode> reachable, String ref) {
        if (mn == null || mn.instructions == null) {
            return false;
        }
        int matched = 0;
        int discarded = 0;
        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (reachable != null && !reachable.contains(insn)) {
                continue;
            }
            if (insn instanceof MethodInsnNode call && ("M:" + call.owner + "#" + call.name).equals(ref)) {
                if (Type.getReturnType(call.desc).getSort() == Type.VOID) {
                    return false;
                }
                matched++;
                AbstractInsnNode next = nextReal(insn);
                if (next != null && (next.getOpcode() == Opcodes.POP || next.getOpcode() == Opcodes.POP2)) {
                    discarded++;
                }
            }
        }
        return matched > 0 && matched == discarded;
    }

    private static AbstractInsnNode nextReal(AbstractInsnNode insn) {
        AbstractInsnNode cur = insn.getNext();
        while (cur != null && cur.getOpcode() < 0) {
            cur = cur.getNext();
        }
        return cur;
    }

    private static Set<AbstractInsnNode> reachableInsns(MethodNode mn) {
        Set<AbstractInsnNode> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        if (mn == null || mn.instructions == null || mn.instructions.size() == 0) {
            return visited;
        }
        Deque<AbstractInsnNode> queue = new ArrayDeque<>();
        queue.add(mn.instructions.getFirst());
        if (mn.tryCatchBlocks != null) {
            for (TryCatchBlockNode tcb : mn.tryCatchBlocks) {
                if (tcb.handler != null) {
                    queue.add(tcb.handler);
                }
            }
        }
        while (!queue.isEmpty()) {
            AbstractInsnNode cur = queue.poll();
            if (cur == null || !visited.add(cur)) {
                continue;
            }
            int op = cur.getOpcode();
            if (cur instanceof JumpInsnNode jump) {
                if (op == Opcodes.GOTO) {
                    queue.add(jump.label);
                    continue;
                }
                if (op == Opcodes.IFEQ && prevConstZero(cur)) {
                    // Dead constant-false guard: always jumps to label.
                    queue.add(jump.label);
                    continue;
                }
                if (op == Opcodes.IFEQ && prevConstOne(cur)) {
                    if (cur.getNext() != null) {
                        queue.add(cur.getNext());
                    }
                    continue;
                }
                if (op == Opcodes.IFNE && prevConstOne(cur)) {
                    queue.add(jump.label);
                    continue;
                }
                if (op == Opcodes.IFNE && prevConstZero(cur)) {
                    if (cur.getNext() != null) {
                        queue.add(cur.getNext());
                    }
                    continue;
                }
                queue.add(jump.label);
                if (cur.getNext() != null) {
                    queue.add(cur.getNext());
                }
            } else if (cur instanceof TableSwitchInsnNode ts) {
                queue.add(ts.dflt);
                queue.addAll(ts.labels);
            } else if (cur instanceof LookupSwitchInsnNode ls) {
                queue.add(ls.dflt);
                queue.addAll(ls.labels);
            } else if ((op >= Opcodes.IRETURN && op <= Opcodes.RETURN) || op == Opcodes.ATHROW) {
                // Terminal instruction
            } else if (cur.getNext() != null) {
                queue.add(cur.getNext());
            }
        }
        return visited;
    }

    private static boolean prevConstZero(AbstractInsnNode insn) {
        AbstractInsnNode p = insn.getPrevious();
        while (p != null && p.getOpcode() < 0) {
            p = p.getPrevious();
        }
        return p != null && p.getOpcode() == Opcodes.ICONST_0;
    }

    private static boolean prevConstOne(AbstractInsnNode insn) {
        AbstractInsnNode p = insn.getPrevious();
        while (p != null && p.getOpcode() < 0) {
            p = p.getPrevious();
        }
        return p != null && p.getOpcode() == Opcodes.ICONST_1;
    }

    private static Map<String, Integer> forgeAddedRefCounts(MethodNode fm, MethodNode vm) {
        Map<String, Integer> f = countForgeRefs(fm, null);
        Map<String, Integer> v = countForgeRefs(vm, null);
        Map<String, Integer> added = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> e : f.entrySet()) {
            int diff = e.getValue() - v.getOrDefault(e.getKey(), 0);
            if (diff > 0) {
                added.put(e.getKey(), diff);
            }
        }
        return added;
    }

    private static Map<String, Integer> countForgeRefs(MethodNode mn, Set<AbstractInsnNode> filter) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        if (mn == null || mn.instructions == null) {
            return counts;
        }
        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (filter != null && !filter.contains(insn)) {
                continue;
            }
            if (insn instanceof MethodInsnNode m) {
                if (m.owner.startsWith("net/minecraftforge/")
                        || (m.owner.startsWith("net/minecraft/") && !m.name.startsWith("method_") && !m.name.startsWith("<"))) {
                    counts.merge("M:" + m.owner + "#" + m.name, 1, Integer::sum);
                }
            } else if (insn instanceof FieldInsnNode f) {
                if (f.owner.startsWith("net/minecraftforge/")
                        || (f.owner.startsWith("net/minecraft/") && !f.name.startsWith("field_"))) {
                    counts.merge("F:" + f.owner + "." + f.name, 1, Integer::sum);
                }
            } else if (insn instanceof TypeInsnNode t && t.getOpcode() == Opcodes.NEW
                    && t.desc.startsWith("net/minecraftforge/")) {
                counts.merge("N:" + t.desc, 1, Integer::sum);
            }
        }
        return counts;
    }

    private static Map<String, Integer> selectRefsForChange(
            AtomicChange change,
            int totalChangesOnMethod,
            Map<String, Integer> allForgeRefs,
            ZipFile userdevZip
    ) {
        if (totalChangesOnMethod <= 1 || allForgeRefs.isEmpty() || userdevZip == null || change.patchFile() == null) {
            return allForgeRefs;
        }
        Set<String> idents = extractPatchChangeIdentifiers(userdevZip, change.patchFile(),
                change.hunkIndex(), change.editIndex());
        if (idents.isEmpty()) {
            return allForgeRefs;
        }
        Map<String, Integer> matched = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> e : allForgeRefs.entrySet()) {
            String ref = e.getKey();
            String member = ref.contains("#") ? ref.substring(ref.indexOf('#') + 1)
                    : (ref.contains(".") ? ref.substring(ref.indexOf('.') + 1)
                    : ref.substring(ref.lastIndexOf('/') + 1));
            String ownerSimple = ownerSimpleName(ref);
            if (idents.contains(member) || idents.contains(ownerSimple)) {
                matched.put(ref, e.getValue());
            }
        }
        return matched.isEmpty() ? allForgeRefs : matched;
    }

    private static String ownerSimpleName(String ref) {
        String body = ref.substring(2);
        int sep = Math.max(body.indexOf('#'), body.indexOf('.'));
        String owner = sep > 0 ? body.substring(0, sep) : body;
        int slash = owner.lastIndexOf('/');
        return slash >= 0 ? owner.substring(slash + 1) : owner;
    }

    private static Set<String> extractPatchChangeIdentifiers(ZipFile userdevZip, String patchFile,
                                                             int targetHunk, int targetEdit) {
        Set<String> idents = new HashSet<>();
        ZipEntry ze = userdevZip.getEntry(patchFile);
        if (ze == null) {
            return idents;
        }
        try (InputStream is = userdevZip.getInputStream(ze)) {
            String text = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            int curHunk = 0;
            int curEdit = 0;
            boolean inEdit = false;
            for (String line : text.split("\\r?\\n")) {
                if (HUNK_HEADER_RE.matcher(line).find()) {
                    curHunk++;
                    curEdit = 0;
                    inEdit = false;
                    continue;
                }
                if (curHunk != targetHunk) {
                    continue;
                }
                if (line.startsWith("+") || line.startsWith("-")) {
                    if (!inEdit) {
                        curEdit++;
                        inEdit = true;
                    }
                    if (line.startsWith("+") && (targetEdit <= 0 || curEdit == targetEdit)) {
                        Matcher m = IDENT_RE.matcher(line.substring(1));
                        while (m.find()) {
                            idents.add(m.group(1));
                        }
                    }
                } else {
                    inEdit = false;
                }
            }
        } catch (IOException ignored) {
        }
        return idents;
    }

    private static String prettyRef(String ref, Map<String, String> interToMoj) {
        char kind = ref.charAt(0);
        String body = ref.substring(2);
        if (kind == 'M') {
            int h = body.indexOf('#');
            String owner = interToMoj.getOrDefault(body.substring(0, h), body.substring(0, h));
            String simple = owner.substring(owner.lastIndexOf('/') + 1);
            return simple + "#" + body.substring(h + 1);
        }
        if (kind == 'F') {
            int d = body.indexOf('.');
            String owner = interToMoj.getOrDefault(body.substring(0, d), body.substring(0, d));
            String simple = owner.substring(owner.lastIndexOf('/') + 1);
            return simple + "." + body.substring(d + 1);
        }
        return body.substring(body.lastIndexOf('/') + 1);
    }

    private static void loadQuestionsAndManifest(
            Path questionsPath,
            Path manifestPath,
            Map<String, MethodMeta> metaByKey,
            Map<String, List<AtomicChange>> changesByMethod,
            Map<String, String> interToMojClass,
            Map<String, String> mojToInterClass
    ) throws IOException {
        JsonObject manifest = JsonParser.parseString(Files.readString(manifestPath, StandardCharsets.UTF_8))
                .getAsJsonObject();
        Map<String, List<String>> manifestHunksByMethod = new HashMap<>();
        if (manifest.has("classes") && manifest.get("classes").isJsonArray()) {
            for (JsonElement el : manifest.getAsJsonArray("classes")) {
                JsonObject co = el.getAsJsonObject();
                String mojCls = co.get("moj").getAsString();
                String interCls = co.get("inter").getAsString();
                interToMojClass.put(interCls, mojCls);
                mojToInterClass.put(mojCls, interCls);
                if (co.has("methods") && co.get("methods").isJsonArray()) {
                    for (JsonElement mel : co.getAsJsonArray("methods")) {
                        JsonObject mo = mel.getAsJsonObject();
                        String action = mo.has("action") ? mo.get("action").getAsString() : "";
                        if (!"replace".equals(action) && !"conflict".equals(action)) {
                            continue;
                        }
                        String key = interCls + "#" + mo.get("inter").getAsString() + mo.get("desc_inter").getAsString();
                        List<String> hunks = new ArrayList<>();
                        if (mo.has("hunk_ids") && mo.get("hunk_ids").isJsonArray()) {
                            for (JsonElement h : mo.getAsJsonArray("hunk_ids")) {
                                hunks.add(h.getAsString());
                            }
                        }
                        manifestHunksByMethod.put(key, hunks);
                    }
                }
            }
        }

        if (Files.isRegularFile(questionsPath)) {
            JsonObject qRoot = JsonParser.parseString(Files.readString(questionsPath, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            JsonArray qArr = qRoot.has("questions") ? qRoot.getAsJsonArray("questions") : new JsonArray();
            for (JsonElement qEl : qArr) {
                JsonObject qo = qEl.getAsJsonObject();
                String qid = qo.get("id").getAsString();
                Map<String, String> targetMojToKey = new HashMap<>();
                if (qo.has("methods") && qo.get("methods").isJsonArray()) {
                    for (JsonElement mEl : qo.getAsJsonArray("methods")) {
                        JsonObject mo = mEl.getAsJsonObject();
                        String mojCls = mo.get("moj_class").getAsString();
                        String interCls = mo.get("inter_class").getAsString();
                        String srg = mo.get("srg_method").getAsString();
                        String moj = mo.get("moj_method").getAsString();
                        String inter = mo.get("inter_method").getAsString();
                        String descMoj = mo.get("desc_moj").getAsString();
                        String descInter = mo.get("desc_inter").getAsString();
                        String key = interCls + "#" + inter + descInter;
                        interToMojClass.putIfAbsent(interCls, mojCls);
                        mojToInterClass.putIfAbsent(mojCls, interCls);
                        metaByKey.putIfAbsent(key, new MethodMeta(key, qid, mojCls, interCls, moj, srg, inter, descMoj, descInter));
                        targetMojToKey.put(mojCls + "#" + srg + descMoj, key);
                    }
                }
                if (qo.has("changes") && qo.get("changes").isJsonArray()) {
                    for (JsonElement cEl : qo.getAsJsonArray("changes")) {
                        JsonObject co = cEl.getAsJsonObject();
                        String cid = co.get("id").getAsString();
                        String tm = co.has("target_method") && !co.get("target_method").isJsonNull()
                                ? co.get("target_method").getAsString() : "";
                        String key = targetMojToKey.get(tm);
                        if (key == null) {
                            continue;
                        }
                        String pf = co.has("patch_file") && co.get("patch_file").isJsonPrimitive()
                                ? co.get("patch_file").getAsString() : null;
                        int hi = co.has("hunk_index") && co.get("hunk_index").isJsonPrimitive()
                                ? co.get("hunk_index").getAsInt() : 0;
                        int ei = co.has("edit_index") && co.get("edit_index").isJsonPrimitive()
                                ? co.get("edit_index").getAsInt() : 0;
                        changesByMethod.computeIfAbsent(key, k -> new ArrayList<>())
                                .add(new AtomicChange(cid, qid, pf, hi, ei, key));
                    }
                }
            }
        }

        // Fallback for any Forge-modified method in manifest.json not covered by questions.json
        for (Map.Entry<String, List<String>> e : manifestHunksByMethod.entrySet()) {
            if (!changesByMethod.containsKey(e.getKey())) {
                List<AtomicChange> list = new ArrayList<>();
                for (String hunkId : e.getValue()) {
                    int hash = hunkId.lastIndexOf('#');
                    String pf = hash > 0 ? hunkId.substring(0, hash) : null;
                    int hi = 0;
                    if (hash > 0) {
                        try {
                            hi = Integer.parseInt(hunkId.substring(hash + 1));
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    list.add(new AtomicChange(hunkId, null, pf, hi, 0, e.getKey()));
                }
                if (list.isEmpty()) {
                    list.add(new AtomicChange("manifest:" + e.getKey(), null, null, 0, 0, e.getKey()));
                }
                changesByMethod.put(e.getKey(), list);
            }
        }
    }

    private static Map<String, List<ConditionalMixinTouch>> scanConditionalMixins(
            Map<String, byte[]> adapterBytes,
            Map<String, byte[]> mcBytes,
            Map<String, String> mojToInterClass
    ) {
        Map<String, List<ConditionalMixinTouch>> out = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> e : adapterBytes.entrySet()) {
            ClassNode cn = parseClass(e.getValue());
            AnnotationNode mixinAnn = findAnn(cn.visibleAnnotations, cn.invisibleAnnotations,
                    "Lorg/spongepowered/asm/mixin/Mixin;");
            if (mixinAnn == null || cn.methods == null) {
                continue;
            }
            List<String> targets = new ArrayList<>();
            Object valObj = annVal(mixinAnn, "value");
            if (valObj instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof Type t) {
                        targets.add(t.getInternalName());
                    }
                }
            }
            Object tgtObj = annVal(mixinAnn, "targets");
            if (tgtObj instanceof List<?> list) {
                for (Object item : list) {
                    String s = String.valueOf(item).replace('.', '/');
                    if (s.startsWith("L") && s.endsWith(";")) {
                        s = s.substring(1, s.length() - 1);
                    }
                    targets.add(s);
                }
            }
            for (MethodNode mn : cn.methods) {
                List<AnnotationNode> anns = new ArrayList<>();
                if (mn.visibleAnnotations != null) {
                    anns.addAll(mn.visibleAnnotations);
                }
                if (mn.invisibleAnnotations != null) {
                    anns.addAll(mn.invisibleAnnotations);
                }
                for (AnnotationNode an : anns) {
                    if (!MIXIN_INJECTOR_DESCS.contains(an.desc)) {
                        continue;
                    }
                    boolean cancellable = Boolean.TRUE.equals(annVal(an, "cancellable"));
                    String atValue = extractFirstAtValue(an);
                    List<String> sels = new ArrayList<>();
                    Object mObj = annVal(an, "method");
                    if (mObj instanceof List<?> list) {
                        for (Object o : list) {
                            sels.add(String.valueOf(o));
                        }
                    } else if (mObj instanceof String s) {
                        sels.add(s);
                    } else if ("Lorg/spongepowered/asm/mixin/Overwrite;".equals(an.desc)) {
                        sels.add(mn.name + mn.desc);
                    }
                    for (String targetCls : targets) {
                        String interTarget = mcBytes.containsKey(targetCls)
                                ? targetCls
                                : mojToInterClass.getOrDefault(targetCls, targetCls);
                        byte[] tb = mcBytes.get(interTarget);
                        if (tb == null) {
                            continue;
                        }
                        ClassNode tcn = parseClass(tb);
                        for (String sel : sels) {
                            String clean = sel.startsWith("L") && sel.contains(";")
                                    ? sel.substring(sel.indexOf(';') + 1) : sel;
                            for (MethodNode tmn : tcn.methods) {
                                String sig = tmn.name + tmn.desc;
                                if (sig.equals(clean) || tmn.name.equals(clean)) {
                                    out.computeIfAbsent(interTarget + "#" + sig, k -> new ArrayList<>())
                                            .add(new ConditionalMixinTouch(cn.name.replace('/', '.'), mn.name,
                                                    an.desc, cancellable, atValue));
                                }
                            }
                        }
                    }
                }
            }
        }
        return out;
    }

    private static String extractFirstAtValue(AnnotationNode an) {
        Object at = annVal(an, "at");
        AnnotationNode first = null;
        if (at instanceof AnnotationNode single) {
            first = single;
        } else if (at instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof AnnotationNode a) {
            first = a;
        }
        Object v = first != null ? annVal(first, "value") : null;
        return v instanceof String s ? s : "";
    }

    private static AnnotationNode findAnn(List<AnnotationNode> vis, List<AnnotationNode> invis, String desc) {
        if (vis != null) {
            for (AnnotationNode an : vis) {
                if (desc.equals(an.desc)) {
                    return an;
                }
            }
        }
        if (invis != null) {
            for (AnnotationNode an : invis) {
                if (desc.equals(an.desc)) {
                    return an;
                }
            }
        }
        return null;
    }

    private static Object annVal(AnnotationNode an, String key) {
        if (an == null || an.values == null) {
            return null;
        }
        for (int i = 0; i + 1 < an.values.size(); i += 2) {
            if (key.equals(an.values.get(i))) {
                return an.values.get(i + 1);
            }
        }
        return null;
    }

    private static ClassNode parseClass(byte[] bytes) {
        ClassNode cn = new ClassNode();
        new ClassReader(bytes).accept(cn, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return cn;
    }

    private static Map<String, MethodNode> indexMethods(ClassNode cn) {
        Map<String, MethodNode> out = new LinkedHashMap<>();
        if (cn != null && cn.methods != null) {
            for (MethodNode mn : cn.methods) {
                out.put(mn.name + mn.desc, mn);
            }
        }
        return out;
    }

    private static MethodNode findMethod(ClassNode cn, String sig) {
        if (cn == null || cn.methods == null) {
            return null;
        }
        for (MethodNode mn : cn.methods) {
            if ((mn.name + mn.desc).equals(sig)) {
                return mn;
            }
        }
        return null;
    }

    private static List<String> insnTokens(MethodNode mn) {
        List<String> out = new ArrayList<>();
        if (mn == null || mn.instructions == null) {
            return out;
        }
        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            int op = insn.getOpcode();
            if (op < 0) {
                continue;
            }
            if (insn instanceof MethodInsnNode m) {
                out.add(op + ":M:" + m.owner + "#" + m.name + m.desc);
            } else if (insn instanceof FieldInsnNode f) {
                out.add(op + ":F:" + f.owner + "." + f.name + ":" + f.desc);
            } else if (insn instanceof TypeInsnNode t) {
                out.add(op + ":T:" + t.desc);
            } else if (insn instanceof LdcInsnNode l) {
                out.add(op + ":L:" + l.cst);
            } else if (insn instanceof IntInsnNode i) {
                out.add(op + ":I:" + i.operand);
            } else if (insn instanceof VarInsnNode v) {
                out.add(op + ":V:" + v.var);
            } else if (insn instanceof IincInsnNode ii) {
                out.add(op + ":II:" + ii.var + ":" + ii.incr);
            } else if (insn instanceof MultiANewArrayInsnNode ma) {
                out.add(op + ":MA:" + ma.desc + ":" + ma.dims);
            } else if (insn instanceof InvokeDynamicInsnNode indy) {
                out.add(op + ":ID:" + indy.name + indy.desc);
            } else {
                out.add(Integer.toString(op));
            }
        }
        return out;
    }

    private static boolean insnsEqual(MethodNode a, MethodNode b) {
        return insnTokens(a).equals(insnTokens(b));
    }
}
