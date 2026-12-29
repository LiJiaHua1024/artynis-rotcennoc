package artynis.exec;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.File;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.ProtectionDomain;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.jar.JarFile;

/**
 * Lightweight post-Mixin {@link ClassFileTransformer} for Task 15 Item 4 (77 non-Fabric-API conflict methods).
 *
 * Runs at {@code defineClass} time (after {@code PatchEngine}, {@code MixinAutoAdapter}, and Sponge Mixin
 * have produced the final target class bytecode) on classes containing any of the 77 queried methods:
 *   1. Records exact runtime invocation counts for each of the 77 target methods.
 *   2. Records exact runtime invocation counts for every {@code @MixinMerged} handler on those target classes.
 *   3. Maps call edges from each watched target method (including through synthetic MixinExtras wrapper bridges)
 *      to the {@code @MixinMerged} handlers wired into that specific target method.
 */
public final class Task15MethodExecAgent {
    private static final String MIXIN_MERGED_DESC = "Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;";
    private static final String COUNTER_INTERNAL = "artynis/exec/Task15ExecCounter";

    private static final Map<String, Set<String>> WATCHED_BY_CLASS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Integer> KEY_TO_SLOT = new ConcurrentHashMap<>();
    private static final AtomicInteger NEXT_SLOT = new AtomicInteger(0);
    private static final Set<String> TRANSFORMED_CLASSES = ConcurrentHashMap.newKeySet();
    private static final Set<String> PRESENT_TARGET_METHODS = ConcurrentHashMap.newKeySet();
    private static final ConcurrentHashMap<String, Set<String>> TARGET_TO_HANDLERS = new ConcurrentHashMap<>();
    private static final List<String> TRANSFORM_ERRORS = new CopyOnWriteArrayList<>();
    private static volatile Path outJsonPath;

    private Task15MethodExecAgent() {}

    public static void premain(String agentArgs, Instrumentation inst) throws Exception {
        String cfgPathStr = (agentArgs != null && !agentArgs.isBlank())
                ? agentArgs.trim()
                : System.getProperty("artynis.t15.execConfig", "").trim();
        if (cfgPathStr.isEmpty()) {
            throw new IllegalArgumentException("Task15MethodExecAgent requires config JSON path in agentArgs");
        }
        Path cfgPath = Path.of(cfgPathStr);
        JsonObject cfg = JsonParser.parseString(Files.readString(cfgPath, StandardCharsets.UTF_8)).getAsJsonObject();

        String bootJar = cfg.get("boot_jar").getAsString();
        inst.appendToBootstrapClassLoaderSearch(new JarFile(new File(bootJar)));

        outJsonPath = Path.of(cfg.get("out_json").getAsString()).toAbsolutePath();

        JsonArray arr = cfg.getAsJsonArray("target_methods");
        for (JsonElement el : arr) {
            String mk = el.getAsString();
            int hash = mk.indexOf('#');
            if (hash <= 0) continue;
            String cls = mk.substring(0, hash);
            String sig = mk.substring(hash + 1);
            WATCHED_BY_CLASS.computeIfAbsent(cls, k -> ConcurrentHashMap.newKeySet()).add(sig);
            allocateSlot("METHOD|" + mk);
        }

        Runtime.getRuntime().addShutdownHook(new Thread(Task15MethodExecAgent::flushReport, "artynis-t15-exec-flush"));

        inst.addTransformer(new ClassFileTransformer() {
            @Override
            public byte[] transform(
                    ClassLoader loader,
                    String className,
                    Class<?> classBeingRedefined,
                    ProtectionDomain protectionDomain,
                    byte[] classfileBuffer
            ) {
                if (className == null || classfileBuffer == null) {
                    return null;
                }
                Set<String> watchedSigs = WATCHED_BY_CLASS.get(className);
                if (watchedSigs == null || watchedSigs.isEmpty()) {
                    return null;
                }
                try {
                    return instrumentClass(className, watchedSigs, classfileBuffer);
                } catch (Throwable t) {
                    String err = className + ": " + t.getClass().getName() + ": " + t.getMessage();
                    TRANSFORM_ERRORS.add(err);
                    System.err.println("[Task15MethodExecAgent] Transform error on " + err);
                    return null;
                }
            }
        }, false);
    }

    private static int allocateSlot(String key) {
        return KEY_TO_SLOT.computeIfAbsent(key, k -> {
            int s = NEXT_SLOT.getAndIncrement();
            if (s >= Task15ExecCounter.MAX_SLOTS) {
                throw new IllegalStateException("Exceeded Task15ExecCounter.MAX_SLOTS (" + Task15ExecCounter.MAX_SLOTS + ")");
            }
            return s;
        });
    }

    private static byte[] instrumentClass(String className, Set<String> watchedSigs, byte[] bytes) {
        ClassReader cr = new ClassReader(bytes);
        ClassNode cn = new ClassNode();
        cr.accept(cn, 0);
        if (cn.methods == null || cn.methods.isEmpty()) {
            return null;
        }

        Map<String, MethodNode> methodBySig = new LinkedHashMap<>();
        Map<String, String> mergedMixinBySig = new LinkedHashMap<>();
        for (MethodNode mn : cn.methods) {
            String sig = mn.name + mn.desc;
            methodBySig.put(sig, mn);
            String mixinOwner = extractMixinMergedOwner(mn);
            if (mixinOwner != null) {
                mergedMixinBySig.put(sig, mixinOwner);
            }
        }

        // Build intra-class call graph before instrumentation to map watched methods -> @MixinMerged handlers
        Map<String, List<String>> callsBySig = new HashMap<>();
        for (MethodNode mn : cn.methods) {
            String sig = mn.name + mn.desc;
            List<String> callees = new ArrayList<>();
            if (mn.instructions != null) {
                for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                    if (insn instanceof MethodInsnNode min && className.equals(min.owner)) {
                        callees.add(min.name + min.desc);
                    } else if (insn instanceof InvokeDynamicInsnNode indy && indy.bsmArgs != null) {
                        for (Object arg : indy.bsmArgs) {
                            if (arg instanceof Handle h && className.equals(h.getOwner())) {
                                callees.add(h.getName() + h.getDesc());
                            }
                        }
                    }
                }
            }
            callsBySig.put(sig, callees);
        }

        for (String wSig : watchedSigs) {
            MethodNode wMn = methodBySig.get(wSig);
            if (wMn == null) continue;
            String methodKey = className + "#" + wSig;
            PRESENT_TARGET_METHODS.add(methodKey);

            Set<String> linkedHandlers = TARGET_TO_HANDLERS.computeIfAbsent(methodKey, k -> ConcurrentHashMap.newKeySet());
            // Direct @Overwrite on watched target method
            if (mergedMixinBySig.containsKey(wSig)) {
                linkedHandlers.add(className + "#" + wSig + "|mixin=" + mergedMixinBySig.get(wSig));
            }
            Deque<String> queue = new ArrayDeque<>();
            Set<String> visited = new HashSet<>();
            visited.add(wSig);
            for (String c : callsBySig.getOrDefault(wSig, List.of())) {
                queue.add(c);
            }
            while (!queue.isEmpty()) {
                String cur = queue.poll();
                if (!visited.add(cur)) continue;
                String ownerMixin = mergedMixinBySig.get(cur);
                if (ownerMixin != null) {
                    linkedHandlers.add(className + "#" + cur + "|mixin=" + ownerMixin);
                    // Also follow synthetic MixinExtras bridges called from inside merged wrappers
                }
                MethodNode curMn = methodBySig.get(cur);
                if (curMn != null && isSyntheticMixinBridge(curMn, ownerMixin != null)) {
                    for (String nxt : callsBySig.getOrDefault(cur, List.of())) {
                        if (!visited.contains(nxt)) {
                            queue.add(nxt);
                        }
                    }
                }
            }
        }

        boolean modified = false;
        for (MethodNode mn : cn.methods) {
            if ((mn.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0) continue;
            if (mn.instructions == null || mn.instructions.size() == 0) continue;

            String sig = mn.name + mn.desc;
            List<Integer> slotsToHit = new ArrayList<>(2);
            if (watchedSigs.contains(sig)) {
                slotsToHit.add(allocateSlot("METHOD|" + className + "#" + sig));
            }
            String mixinOwner = mergedMixinBySig.get(sig);
            if (mixinOwner != null) {
                slotsToHit.add(allocateSlot("HANDLER|" + className + "#" + sig + "|mixin=" + mixinOwner));
            }
            if (!slotsToHit.isEmpty()) {
                InsnList prefix = new InsnList();
                for (int slot : slotsToHit) {
                    prefix.add(new LdcInsnNode(slot));
                    prefix.add(new MethodInsnNode(
                            Opcodes.INVOKESTATIC,
                            COUNTER_INTERNAL,
                            "hit",
                            "(I)V",
                            false
                    ));
                }
                mn.instructions.insert(prefix);
                modified = true;
            }
        }

        if (!modified) {
            return null;
        }
        TRANSFORMED_CLASSES.add(className);
        ClassWriter cw = new ClassWriter(cr, ClassWriter.COMPUTE_MAXS);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static boolean isSyntheticMixinBridge(MethodNode mn, boolean isMergedHandler) {
        if (isMergedHandler) {
            return mn.name.contains("mixinextras$") || mn.name.startsWith("wrapOperation$");
        }
        if ((mn.access & Opcodes.ACC_SYNTHETIC) != 0) {
            return mn.name.contains("$");
        }
        return mn.name.contains("mixinextras$") || mn.name.contains("$artynis$");
    }

    private static String extractMixinMergedOwner(MethodNode mn) {
        List<AnnotationNode> all = new ArrayList<>();
        if (mn.visibleAnnotations != null) all.addAll(mn.visibleAnnotations);
        if (mn.invisibleAnnotations != null) all.addAll(mn.invisibleAnnotations);
        for (AnnotationNode an : all) {
            if (MIXIN_MERGED_DESC.equals(an.desc) && an.values != null) {
                for (int i = 0; i + 1 < an.values.size(); i += 2) {
                    if ("mixin".equals(an.values.get(i)) && an.values.get(i + 1) instanceof String s) {
                        return s;
                    }
                }
            }
        }
        return null;
    }

    public static void flushReport() {
        Path out = outJsonPath;
        if (out == null) return;
        try {
            JsonObject root = new JsonObject();
            JsonObject methodCounts = new JsonObject();
            JsonObject handlerCounts = new JsonObject();

            List<String> keys = new ArrayList<>(KEY_TO_SLOT.keySet());
            Collections.sort(keys);
            for (String k : keys) {
                int slot = KEY_TO_SLOT.get(k);
                long cnt = Task15ExecCounter.get(slot);
                if (k.startsWith("METHOD|")) {
                    methodCounts.addProperty(k.substring("METHOD|".length()), cnt);
                } else if (k.startsWith("HANDLER|")) {
                    handlerCounts.addProperty(k.substring("HANDLER|".length()), cnt);
                }
            }

            JsonArray transformedArr = new JsonArray();
            List<String> sortedTransformed = new ArrayList<>(TRANSFORMED_CLASSES);
            Collections.sort(sortedTransformed);
            for (String c : sortedTransformed) transformedArr.add(c);

            JsonArray presentArr = new JsonArray();
            List<String> sortedPresent = new ArrayList<>(PRESENT_TARGET_METHODS);
            Collections.sort(sortedPresent);
            for (String m : sortedPresent) presentArr.add(m);

            JsonObject edgesObj = new JsonObject();
            List<String> edgeTargets = new ArrayList<>(TARGET_TO_HANDLERS.keySet());
            Collections.sort(edgeTargets);
            for (String t : edgeTargets) {
                JsonArray hArr = new JsonArray();
                List<String> hs = new ArrayList<>(TARGET_TO_HANDLERS.getOrDefault(t, Set.of()));
                Collections.sort(hs);
                for (String h : hs) hArr.add(h);
                edgesObj.add(t, hArr);
            }

            JsonArray errArr = new JsonArray();
            for (String err : TRANSFORM_ERRORS) errArr.add(err);

            root.addProperty("transformed_class_count", sortedTransformed.size());
            root.addProperty("present_target_method_count", sortedPresent.size());
            root.add("transformed_classes", transformedArr);
            root.add("present_target_methods", presentArr);
            root.add("method_counts", methodCounts);
            root.add("handler_counts", handlerCounts);
            root.add("target_to_handlers", edgesObj);
            root.add("transform_errors", errArr);

            if (out.getParent() != null) {
                Files.createDirectories(out.getParent());
            }
            Files.writeString(
                    out,
                    new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root),
                    StandardCharsets.UTF_8
            );
        } catch (Throwable t) {
            System.err.println("[Task15MethodExecAgent] Failed to flush execution report: " + t);
        }
    }
}
