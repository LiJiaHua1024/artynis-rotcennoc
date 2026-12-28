import org.objectweb.asm.Handle;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.extensibility.IMixinConfig;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.mixin.transformer.ext.IExtension;
import org.spongepowered.asm.mixin.transformer.ext.ITargetClassContext;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sponge Mixin IExtension observing every target class pre-apply and post-apply identically on
 * pure Fabric baseline and Fabric + Artynis. Captures per-injector applied call-site counts and
 * target method signatures so even require=0 silent misses and injection-count changes are detected.
 */
public final class Task10AuditExtension implements IExtension {

    private static final String MIXIN_MERGED_DESC = "Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;";
    private static final String SUGAR_WRAPPER_DESC = "Lcom/llamalad7/mixinextras/sugar/impl/SugarWrapper;";
    private static final Pattern UNIQUE_RENAMED_RE = Pattern.compile("^[a-zA-Z0-9_]+\\$[a-zA-Z0-9]{6}\\$(.+)$");

    private static final Map<String, String> INJECTOR_ANNS = Map.ofEntries(
            Map.entry("Lorg/spongepowered/asm/mixin/injection/Inject;", "@Inject"),
            Map.entry("Lorg/spongepowered/asm/mixin/injection/Redirect;", "@Redirect"),
            Map.entry("Lorg/spongepowered/asm/mixin/injection/ModifyArg;", "@ModifyArg"),
            Map.entry("Lorg/spongepowered/asm/mixin/injection/ModifyArgs;", "@ModifyArgs"),
            Map.entry("Lorg/spongepowered/asm/mixin/injection/ModifyVariable;", "@ModifyVariable"),
            Map.entry("Lorg/spongepowered/asm/mixin/injection/ModifyConstant;", "@ModifyConstant"),
            Map.entry("Lorg/spongepowered/asm/mixin/Overwrite;", "@Overwrite"),
            Map.entry("Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;", "@WrapOperation"),
            Map.entry("Lcom/llamalad7/mixinextras/injector/v2/WrapWithCondition;", "@WrapWithCondition"),
            Map.entry("Lcom/llamalad7/mixinextras/injector/WrapWithCondition;", "@WrapWithCondition"),
            Map.entry("Lcom/llamalad7/mixinextras/injector/ModifyExpressionValue;", "@ModifyExpressionValue"),
            Map.entry("Lcom/llamalad7/mixinextras/injector/ModifyReturnValue;", "@ModifyReturnValue"),
            Map.entry("Lcom/llamalad7/mixinextras/injector/ModifyReceiver;", "@ModifyReceiver"),
            Map.entry("Lcom/llamalad7/mixinextras/injector/wrapmethod/WrapMethod;", "@WrapMethod")
    );

    public record ObservedInjection(
            String modId,
            String config,
            String mixinClass,
            String handlerName,
            String handlerDesc,
            String annotation,
            int requireValue,
            String targetClass,
            List<String> declaredMethods,
            boolean mergedHandlerPresent,
            int appliedTotalSites,
            Map<String, Integer> appliedTargetMethods
    ) {}

    private record DeclaredInjector(
            String modId,
            String config,
            String mixinClass,
            String handlerName,
            String handlerDesc,
            String annotation,
            int requireValue,
            List<String> declaredMethods
    ) {}

    private final Map<String, Set<String>> preMethodsByTarget = new ConcurrentHashMap<>();
    private final Set<String> postAppliedTargets = ConcurrentHashMap.newKeySet();
    private final List<ObservedInjection> observed = new CopyOnWriteArrayList<>();

    public List<ObservedInjection> observedInjections() {
        return List.copyOf(observed);
    }

    public Set<String> postAppliedTargets() {
        return Set.copyOf(postAppliedTargets);
    }

    @Override
    public boolean checkActive(MixinEnvironment environment) {
        return true;
    }

    @Override
    public void preApply(ITargetClassContext context) {
        if (context == null || context.getClassNode() == null) return;
        ClassNode cn = context.getClassNode();
        Set<String> sigs = new HashSet<>();
        if (cn.methods != null) {
            for (MethodNode mn : cn.methods) {
                sigs.add(mn.name + mn.desc);
            }
        }
        preMethodsByTarget.put(cn.name, sigs);
    }

    @Override
    public void postApply(ITargetClassContext context) {
        if (context == null || context.getClassNode() == null) return;
        ClassNode cn = context.getClassNode();
        String targetDot = cn.name.replace('/', '.');
        postAppliedTargets.add(targetDot);
        Set<String> preMethods = preMethodsByTarget.getOrDefault(cn.name, Collections.emptySet());

        List<IMixinInfo> appliedMixins = extractTargetMixins(context);
        // 1. Collect all declared injectors from every MixinInfo applied to this target class
        Map<String, List<DeclaredInjector>> declaredByMixinClass = new LinkedHashMap<>();
        for (IMixinInfo info : appliedMixins) {
            String mixinCls = info.getClassName();
            IMixinConfig cfg = info.getConfig();
            String cfgName = cfg != null ? cfg.getName() : "<unknown>";
            String modId = Task10AuditErrorHandler.resolveModId(cfg);
            ClassNode mixinCn = readMixinClassNode(info);
            if (mixinCn == null || mixinCn.methods == null) continue;

            List<DeclaredInjector> list = declaredByMixinClass.computeIfAbsent(mixinCls, k -> new ArrayList<>());
            for (MethodNode mmn : mixinCn.methods) {
                for (AnnotationNode rawAn : allAnnotations(mmn)) {
                    AnnotationNode an = rawAn;
                    if (SUGAR_WRAPPER_DESC.equals(rawAn.desc)) {
                        AnnotationNode unwrapped = getAnnAttr(rawAn, "original");
                        if (unwrapped == null) continue;
                        an = unwrapped;
                    }
                    String annType = INJECTOR_ANNS.get(an.desc);
                    if (annType == null) continue;
                    int req = getIntAttr(an, "require", -1);
                    List<String> declMethods = extractDeclaredMethods(an, annType, mmn);
                    list.add(new DeclaredInjector(
                            modId, cfgName, mixinCls, mmn.name, mmn.desc, annType, req, declMethods
                    ));
                }
            }
        }

        // 2. Identify every @MixinMerged method in the post-apply ClassNode
        Map<String, MethodNode> methodsBySig = new LinkedHashMap<>();
        Map<String, String> mergedSigToMixinCls = new HashMap<>();
        if (cn.methods != null) {
            for (MethodNode mn : cn.methods) {
                String sig = mn.name + mn.desc;
                methodsBySig.put(sig, mn);
                String mergedOwner = extractMixinMergedOwner(mn);
                if (mergedOwner != null) {
                    mergedSigToMixinCls.put(sig, mergedOwner);
                }
            }
        }

        // 3. Map each merged handler method to its DeclaredInjector (for non-@Overwrite injectors)
        //    and track @Overwrite merged methods directly.
        Map<String, DeclaredInjector> mergedSigToDecl = new HashMap<>();
        Map<DeclaredInjector, Boolean> declHasMergedHandler = new IdentityHashMap<>();
        Map<DeclaredInjector, Map<String, Integer>> declTargetSiteCounts = new IdentityHashMap<>();

        for (Map.Entry<String, String> e : mergedSigToMixinCls.entrySet()) {
            String mergedSig = e.getKey();
            String ownerMixinCls = e.getValue();
            MethodNode mergedMn = methodsBySig.get(mergedSig);
            if (mergedMn == null) continue;
            List<DeclaredInjector> candidates = declaredByMixinClass.get(ownerMixinCls);
            if (candidates == null || candidates.isEmpty()) continue;

            // Check if this merged method is an @Overwrite replacing a pre-existing target method
            if (preMethods.contains(mergedSig)) {
                DeclaredInjector ow = matchOverwrite(candidates, mergedMn);
                if (ow != null) {
                    declHasMergedHandler.put(ow, true);
                    declTargetSiteCounts
                            .computeIfAbsent(ow, k -> new LinkedHashMap<>())
                            .merge(mergedSig, 1, Integer::sum);
                    continue;
                }
            }

            DeclaredInjector matched = matchHandler(candidates, mergedMn);
            if (matched != null) {
                mergedSigToDecl.put(mergedSig, matched);
                declHasMergedHandler.put(matched, true);
            }
        }

        // 4. Build call graph from newly-generated Mixin/MixinExtras synthetic helpers (not in preMethods
        //    and not a matched injector handler) so nested @WrapOperation / lambda bridges attribute cleanly.
        Map<String, List<String>> callsByMethod = new HashMap<>();
        if (cn.methods != null) {
            for (MethodNode mn : cn.methods) {
                String sig = mn.name + mn.desc;
                List<String> called = new ArrayList<>();
                if (mn.instructions != null) {
                    for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                        if (insn instanceof MethodInsnNode min && cn.name.equals(min.owner)) {
                            called.add(min.name + min.desc);
                        } else if (insn instanceof InvokeDynamicInsnNode indy && indy.bsmArgs != null) {
                            for (Object arg : indy.bsmArgs) {
                                if (arg instanceof Handle h && cn.name.equals(h.getOwner())) {
                                    called.add(h.getName() + h.getDesc());
                                }
                            }
                        }
                    }
                }
                callsByMethod.put(sig, called);
            }
        }

        // Attribute direct and MixinExtras-wrapper-transitive calls from every pre-existing target method
        for (String targetSig : preMethods) {
            if (!methodsBySig.containsKey(targetSig)) continue;
            // BFS through newly-generated non-handler synthetic bridge methods (e.g. MixinExtras lambdas)
            Deque<String> queue = new ArrayDeque<>();
            Set<String> visitedHelpers = new HashSet<>();
            queue.add(targetSig);
            while (!queue.isEmpty()) {
                String cur = queue.poll();
                List<String> callees = callsByMethod.getOrDefault(cur, Collections.emptyList());
                for (String callee : callees) {
                    DeclaredInjector decl = mergedSigToDecl.get(callee);
                    if (decl != null) {
                        declTargetSiteCounts
                                .computeIfAbsent(decl, k -> new LinkedHashMap<>())
                                .merge(targetSig, 1, Integer::sum);
                    } else if (!preMethods.contains(callee)
                            && !mergedSigToMixinCls.containsKey(callee)
                            && methodsBySig.containsKey(callee)
                            && visitedHelpers.add(callee)) {
                        // Synthetic bridge/lambda generated during Mixin apply
                        queue.add(callee);
                    }
                }
            }
        }

        // 5. Record one ObservedInjection per DeclaredInjector on this target class
        for (List<DeclaredInjector> list : declaredByMixinClass.values()) {
            for (DeclaredInjector decl : list) {
                Map<String, Integer> sites = declTargetSiteCounts.getOrDefault(decl, Collections.emptyMap());
                int total = 0;
                for (int c : sites.values()) total += c;
                observed.add(new ObservedInjection(
                        decl.modId(),
                        decl.config(),
                        decl.mixinClass(),
                        decl.handlerName(),
                        decl.handlerDesc(),
                        decl.annotation(),
                        decl.requireValue(),
                        targetDot,
                        decl.declaredMethods(),
                        declHasMergedHandler.getOrDefault(decl, false),
                        total,
                        new LinkedHashMap<>(sites)
                ));
            }
        }
    }

    @Override
    public void export(MixinEnvironment env, String name, boolean force, ClassNode classNode) {}

    @SuppressWarnings("unchecked")
    private static List<IMixinInfo> extractTargetMixins(ITargetClassContext context) {
        List<IMixinInfo> out = new ArrayList<>();
        try {
            Field f = context.getClass().getDeclaredField("mixins");
            f.setAccessible(true);
            Object val = f.get(context);
            if (val instanceof Collection<?> col) {
                for (Object item : col) {
                    if (item instanceof IMixinInfo info) {
                        out.add(info);
                    }
                }
            }
        } catch (Throwable t) {
            System.err.println("[Task10AuditExtension] Failed to read TargetClassContext.mixins: " + t);
        }
        return out;
    }

    private static ClassNode readMixinClassNode(IMixinInfo info) {
        try {
            Method m = info.getClass().getDeclaredMethod("getClassNode", int.class);
            m.setAccessible(true);
            Object res = m.invoke(info, 0);
            if (res instanceof ClassNode cn) return cn;
        } catch (Throwable t) {
            System.err.println("[Task10AuditExtension] Failed to read MixinInfo.getClassNode for " + info.getClassName() + ": " + t);
        }
        return null;
    }

    private static String extractMixinMergedOwner(MethodNode mn) {
        for (AnnotationNode an : allAnnotations(mn)) {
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

    private static DeclaredInjector matchOverwrite(List<DeclaredInjector> candidates, MethodNode mergedMn) {
        DeclaredInjector fallback = null;
        for (DeclaredInjector d : candidates) {
            if (!"@Overwrite".equals(d.annotation())) continue;
            if (d.handlerName().equals(mergedMn.name) && d.handlerDesc().equals(mergedMn.desc)) {
                return d;
            }
            if (d.handlerDesc().equals(mergedMn.desc)) {
                fallback = d;
            }
        }
        return fallback;
    }

    private static DeclaredInjector matchHandler(List<DeclaredInjector> candidates, MethodNode mergedMn) {
        String mergedName = mergedMn.name;
        String suffix = null;
        Matcher m = UNIQUE_RENAMED_RE.matcher(mergedName);
        if (m.matches()) {
            suffix = m.group(1);
        }
        DeclaredInjector best = null;
        int bestLen = -1;
        for (DeclaredInjector d : candidates) {
            if ("@Overwrite".equals(d.annotation())) continue;
            String orig = d.handlerName();
            boolean nameMatches = mergedName.equals(orig)
                    || (suffix != null && (suffix.equals(orig) || suffix.endsWith("$" + orig)));
            if (!nameMatches) continue;
            int score = orig.length() * 10 + (d.handlerDesc().equals(mergedMn.desc) ? 5 : 0);
            if (score > bestLen) {
                bestLen = score;
                best = d;
            }
        }
        return best;
    }

    private static List<AnnotationNode> allAnnotations(MethodNode mn) {
        if (mn.visibleAnnotations == null && mn.invisibleAnnotations == null) return List.of();
        List<AnnotationNode> out = new ArrayList<>();
        if (mn.visibleAnnotations != null) out.addAll(mn.visibleAnnotations);
        if (mn.invisibleAnnotations != null) out.addAll(mn.invisibleAnnotations);
        return out;
    }

    private static AnnotationNode getAnnAttr(AnnotationNode an, String key) {
        if (an.values == null) return null;
        for (int i = 0; i + 1 < an.values.size(); i += 2) {
            if (key.equals(an.values.get(i)) && an.values.get(i + 1) instanceof AnnotationNode nested) {
                return nested;
            }
        }
        return null;
    }

    private static int getIntAttr(AnnotationNode an, String key, int defVal) {
        if (an.values == null) return defVal;
        for (int i = 0; i + 1 < an.values.size(); i += 2) {
            if (key.equals(an.values.get(i)) && an.values.get(i + 1) instanceof Integer iv) {
                return iv;
            }
        }
        return defVal;
    }

    private static List<String> extractDeclaredMethods(AnnotationNode an, String annType, MethodNode mmn) {
        List<String> out = new ArrayList<>();
        if ("@Overwrite".equals(annType)) {
            out.add(mmn.name + mmn.desc);
            return out;
        }
        if (an.values == null) return out;
        for (int i = 0; i + 1 < an.values.size(); i += 2) {
            if ("method".equals(an.values.get(i))) {
                Object val = an.values.get(i + 1);
                if (val instanceof String s) {
                    out.add(s);
                } else if (val instanceof List<?> list) {
                    for (Object o : list) {
                        if (o != null) out.add(String.valueOf(o));
                    }
                }
            }
        }
        return out;
    }
}
