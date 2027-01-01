package io.github.lijiahua1024.rotcennoc.kernel.adapt;

import io.github.lijiahua1024.rotcennoc.kernel.ArtynisMixinErrorHandler;
import io.github.lijiahua1024.rotcennoc.kernel.ArtynisPatchInstaller;
import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchManifest;
import io.github.lijiahua1024.rotcennoc.kernel.patch.SafeClassWriter;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.transformer.ClassInfo;

import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Two-layer vanilla fallback manager (Task 10 Step 3, D24, D31):
 * - Layer A (PRE_MIXIN): Proactively reverts only the conflicting method (or coupled changed-field
 *   methods) back to vanilla before Mixin prepares target classes when no adaptation rule applies.
 * - Layer B (REACTIVE): Safety net invoked from ArtynisMixinErrorHandler's IMixinTransformer proxy
 *   if an uncaught Mixin error still occurs while transforming a Forge-patched class.
 *
 * Every fallback logs exact method (Mojang/SRG + Intermediary), mod, mixin, reason, reverted
 * methods, and missing Forge functionality extracted structurally from the Forge-vs-vanilla diff.
 */
public final class VanillaFallbackManager {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-adapt");

    private static final Pattern CLASS_COLON_METHOD_RE =
            Pattern.compile("([a-zA-Z0-9_/$\\.]+)::([a-zA-Z0-9_$<>]+)(\\([^)]*\\)\\[*(?:L[^\\s\\],;'\"]+;|[ZBCSIJFDV]))?");
    private static final Pattern ACCESSOR_FIELD_RE =
            Pattern.compile("matching\\s+([a-zA-Z0-9_$]+):([^\\s]+)");
    private static final Pattern IN_CONFIG_MIXIN_RE =
            Pattern.compile("(?:\\bin\\s+|callback\\s+|Mixin\\s+\\[|->\\s*)([^\\s:\\]\\[]+\\.json):([A-Za-z0-9_$.]+)(?:\\s+from\\s+mod\\s+\\[?([A-Za-z0-9_.-]+?)\\]?(?=->|\\s|\\]|$))?");

    private static volatile VanillaFallbackManager activeInstance;

    private final Map<String, byte[]> vanillaBytesByInter;
    private final Map<String, byte[]> patchedClassesByDot;
    private final PatchManifest manifest;
    private final SrgToIntermediaryMapper mapper;
    private final SafeClassWriter.ClassByteSource byteSource;
    private final AdaptModels.AdaptReport report;

    private final Set<String> revertedMethods = ConcurrentHashMap.newKeySet();
    private final Set<String> revertedFields = ConcurrentHashMap.newKeySet();
    private final Map<String, Integer> reactiveClassRetries = new ConcurrentHashMap<>();
    @FunctionalInterface
    public interface PostAutoAdaptMixinReplayer {
        byte[] replay(String mixinInternal, byte[] mixinBytes);
    }

    private volatile Consumer<Set<String>> onMethodsRevertedListener;
    private final List<PostAutoAdaptMixinReplayer> postAutoAdaptMixinReplayers = new java.util.concurrent.CopyOnWriteArrayList<>();

    public VanillaFallbackManager(
            Map<String, byte[]> vanillaBytesByInter,
            Map<String, byte[]> patchedClassesByDot,
            PatchManifest manifest,
            SrgToIntermediaryMapper mapper,
            SafeClassWriter.ClassByteSource byteSource,
            AdaptModels.AdaptReport report
    ) {
        this.vanillaBytesByInter = vanillaBytesByInter;
        this.patchedClassesByDot = patchedClassesByDot;
        this.manifest = manifest;
        this.mapper = mapper;
        this.byteSource = byteSource;
        this.report = report;
    }

    public static void installActive(VanillaFallbackManager instance) {
        activeInstance = instance;
    }

    public static VanillaFallbackManager active() {
        return activeInstance;
    }

    public static void clearActiveForTest() {
        activeInstance = null;
    }

    public AdaptModels.AdaptReport report() {
        return report;
    }

    public boolean isMethodReverted(String methodKey) {
        return methodKey != null && revertedMethods.contains(methodKey);
    }

    public Set<String> revertedMethods() {
        return Collections.unmodifiableSet(revertedMethods);
    }

    public Set<String> revertedFields() {
        return Collections.unmodifiableSet(revertedFields);
    }

    public void setOnMethodsRevertedListener(Consumer<Set<String>> listener) {
        this.onMethodsRevertedListener = listener;
    }

    public void addPostAutoAdaptMixinReplayer(PostAutoAdaptMixinReplayer replayer) {
        if (replayer != null) {
            this.postAutoAdaptMixinReplayers.add(replayer);
        }
    }

    public byte[] applyPostAutoAdaptMixinReplays(String mixinInternal, byte[] mixinBytes) {
        if (mixinInternal == null || mixinBytes == null || postAutoAdaptMixinReplayers.isEmpty()) {
            return mixinBytes;
        }
        byte[] cur = mixinBytes;
        for (PostAutoAdaptMixinReplayer replayer : postAutoAdaptMixinReplayers) {
            byte[] next = replayer.replay(mixinInternal, cur);
            if (next != null) {
                cur = next;
            }
        }
        return cur;
    }

    private void notifyReverted(Collection<String> keys) {
        Consumer<Set<String>> l = this.onMethodsRevertedListener;
        if (l != null && keys != null && !keys.isEmpty()) {
            l.accept(Set.copyOf(keys));
        }
    }

    /**
     * Reverts a single Forge-modified method back to vanilla (or escalates to coupled changed-field
     * reversion if the vanilla method references a Forge changed_field). Returns updated class bytes
     * or null if the target class/method cannot be reverted.
     */
    public byte[] revertMethodToVanilla(
            String layer,
            String modId,
            String mixinClass,
            String targetInter,
            String methodSig,
            String reason
    ) {
        synchronized (ArtynisMixinErrorHandler.resolveMixinMonitor()) {
            synchronized (this) {
                return revertMethodToVanillaLocked(layer, modId, mixinClass, targetInter, methodSig, reason);
            }
        }
    }

    private byte[] revertMethodToVanillaLocked(
            String layer,
            String modId,
            String mixinClass,
            String targetInter,
            String methodSig,
            String reason
    ) {
        byte[] vanillaBytes = vanillaBytesByInter.get(targetInter);
        String targetDot = targetInter.replace('/', '.');
        byte[] currentBytes = patchedClassesByDot.get(targetDot);
        if (vanillaBytes == null || currentBytes == null) return null;

        int paren = methodSig.indexOf('(');
        if (paren <= 0) return null;
        String mName = methodSig.substring(0, paren);
        String mDesc = methodSig.substring(paren);

        ClassNode vanillaCn = new ClassNode();
        new ClassReader(vanillaBytes).accept(vanillaCn, 0);
        MethodNode vanillaMn = AdaptModels.findMethod(vanillaCn, mName, mDesc);
        if (vanillaMn == null) return null;

        PatchManifest.ClassPatch cp = manifest != null ? manifest.classesByInter().get(targetInter) : null;

        // Coupling check: if vanillaMn references any Forge changed_field on this class, revert that field + coupled methods!
        if (cp != null && !cp.changedFields().isEmpty()) {
            Set<String> activeChangedFieldNames = new HashSet<>();
            for (PatchManifest.FieldEntry fe : cp.changedFields()) {
                if ("replace".equals(fe.action())) activeChangedFieldNames.add(fe.inter());
            }
            for (String fName : referencedOwnFields(vanillaMn, targetInter)) {
                if (activeChangedFieldNames.contains(fName)) {
                    return revertChangedFieldAndCoupledMethods(
                            layer, modId, mixinClass, targetInter, fName,
                            reason + " (coupled via changed field " + fName + ")"
                    );
                }
            }
        }

        ClassNode currentCn = new ClassNode();
        new ClassReader(currentBytes).accept(currentCn, 0);
        if ("<init>".equals(mName) && !Objects.equals(currentCn.superName, vanillaCn.superName)) {
            return null;
        }
        MethodNode forgeMn = AdaptModels.findMethod(currentCn, mName, mDesc);
        if (forgeMn == null) return null;

        String methodKey = targetInter + "#" + methodSig;
        List<String> missingFeatures = extractMissingForgeFeatures(vanillaMn, forgeMn, targetInter, methodSig, cp, mapper);

        List<String> revertedList = new ArrayList<>();
        if (revertedMethods.add(methodKey)) {
            replaceWithVanillaMethod(currentCn, vanillaCn, vanillaMn, revertedList);
            byte[] updatedBytes = writeClassBytes(currentCn, false);
            patchedClassesByDot.put(targetDot, updatedBytes);
            evictClassInfo(targetInter, "REACTIVE".equals(layer));
            currentBytes = updatedBytes;
        } else if ("REACTIVE".equals(layer)) {
            // Method was already reverted to vanilla on a prior attempt; return null so
            // tryReactiveFallback escalates cleanly instead of retrying identical bytes.
            return null;
        } else {
            revertedList.add(methodKey);
        }

        String methodMoj = formatMojangMethod(targetInter, methodSig, cp, mapper);
        logAndRecordFallback(layer, modId, mixinClass, methodKey, methodMoj, reason, revertedList, missingFeatures);
        notifyReverted(revertedList);
        return currentBytes;
    }

    /**
     * Reverts a Forge changed-descriptor field back to its vanilla field descriptor along with
     * every method in that class referencing that field, keeping unrelated Forge additions intact.
     */
    public byte[] revertChangedFieldAndCoupledMethods(
            String layer,
            String modId,
            String mixinClass,
            String targetInter,
            String fieldName,
            String reason
    ) {
        synchronized (ArtynisMixinErrorHandler.resolveMixinMonitor()) {
            synchronized (this) {
                return revertChangedFieldAndCoupledMethodsLocked(
                        layer, modId, mixinClass, targetInter, fieldName, reason
                );
            }
        }
    }

    private byte[] revertChangedFieldAndCoupledMethodsLocked(
            String layer,
            String modId,
            String mixinClass,
            String targetInter,
            String fieldName,
            String reason
    ) {
        byte[] vanillaBytes = vanillaBytesByInter.get(targetInter);
        String targetDot = targetInter.replace('/', '.');
        byte[] currentBytes = patchedClassesByDot.get(targetDot);
        if (vanillaBytes == null || currentBytes == null) return null;

        ClassNode vanillaCn = new ClassNode();
        new ClassReader(vanillaBytes).accept(vanillaCn, 0);
        FieldNode vanillaFn = AdaptModels.findField(vanillaCn, fieldName, null);
        if (vanillaFn == null) return null;

        ClassNode currentCn = new ClassNode();
        new ClassReader(currentBytes).accept(currentCn, 0);
        PatchManifest.ClassPatch cp = manifest != null ? manifest.classesByInter().get(targetInter) : null;

        String fieldKey = targetInter + "#" + fieldName + ":" + vanillaFn.desc;
        Set<String> coupledSigs = new LinkedHashSet<>();
        for (MethodNode mn : currentCn.methods) {
            if (referencedOwnFields(mn, targetInter).contains(fieldName)) {
                coupledSigs.add(mn.name + mn.desc);
            }
        }
        for (MethodNode mn : vanillaCn.methods) {
            if (referencedOwnFields(mn, targetInter).contains(fieldName)) {
                coupledSigs.add(mn.name + mn.desc);
            }
        }

        List<String> revertedList = new ArrayList<>();
        Set<String> missingFeatures = new LinkedHashSet<>();
        String mojClass = mapper != null ? mapper.interToMoj(targetInter) : targetInter;
        missingFeatures.add("changed_field " + mojClass + "." + fieldName + " (reverted to vanilla " + vanillaFn.desc + ")");

        if (revertedFields.add(fieldKey)) {
            // Restore vanilla field
            currentCn.fields.removeIf(f -> f.name.equals(fieldName));
            currentCn.fields.add(cloneField(vanillaFn));

            // Revert all coupled methods (restoring vanilla bodies or removing Forge-only methods that reference the old field)
            boolean superChanged = !Objects.equals(currentCn.superName, vanillaCn.superName);
            for (String sig : coupledSigs) {
                int p = sig.indexOf('(');
                String n = sig.substring(0, p);
                if (superChanged && "<init>".equals(n)) {
                    continue;
                }
                String d = sig.substring(p);
                MethodNode vmn = AdaptModels.findMethod(vanillaCn, n, d);
                MethodNode fmn = AdaptModels.findMethod(currentCn, n, d);
                if (vmn != null && fmn != null) {
                    missingFeatures.addAll(extractMissingForgeFeatures(vmn, fmn, targetInter, sig, cp, mapper));
                    replaceWithVanillaMethod(currentCn, vanillaCn, vmn, revertedList);
                    revertedMethods.add(targetInter + "#" + sig);
                } else if (vmn != null) {
                    // Superseded vanilla method restored
                    replaceWithVanillaMethod(currentCn, vanillaCn, vmn, revertedList);
                    revertedMethods.add(targetInter + "#" + sig);
                } else if (fmn != null) {
                    // Forge-added method that reads the now-reverted changed_field (keep only if it does not cause VerifyError,
                    // otherwise leave Forge-added method out of vanilla methods; remove only Forge-added helper referencing fieldName)
                    missingFeatures.add("forge_method " + mojClass + "#" + fmn.name + fmn.desc);
                }
            }

            // Also remove Forge-only methods that still directly reference the reverted Forge field descriptor
            String forgeFieldDesc = null;
            if (cp != null) {
                for (PatchManifest.FieldEntry fe : cp.changedFields()) {
                    if (fe.inter().equals(fieldName)) forgeFieldDesc = fe.forgeDescInter();
                }
            }
            if (forgeFieldDesc != null && !forgeFieldDesc.equals(vanillaFn.desc)) {
                final String oldForgeDesc = forgeFieldDesc;
                currentCn.methods.removeIf(mn -> referencesExactField(mn, targetInter, fieldName, oldForgeDesc));
            }

            if (!revertedList.contains(fieldKey)) {
                revertedList.add(fieldKey);
            }
            byte[] updatedBytes = writeClassBytes(currentCn, true);
            patchedClassesByDot.put(targetDot, updatedBytes);
            evictClassInfo(targetInter, "REACTIVE".equals(layer));
            currentBytes = updatedBytes;
        } else {
            revertedList.add(fieldKey);
        }

        logAndRecordFallback(
                layer, modId, mixinClass, fieldKey,
                mojClass + "#" + fieldName,
                reason, revertedList, new ArrayList<>(missingFeatures)
        );
        notifyReverted(revertedList);
        return currentBytes;
    }

    /**
     * Returns true when an uncaught Mixin transformation failure originated from a Forge mod's
     * Mixin configuration or mod ID. Layer B REACTIVE fallback is strictly for Fabric mods (D24,
     * D31); reverting a Forge-patched class to vanilla because a Forge mod's Mixin failed strips
     * Forge-added methods/fields and causes cascading crashes in other Forge mods (Task 14 §4).
     */
    public static boolean isForgeMixinFailure(Throwable ex, String msg) {
        if (ex != null) {
            Deque<Throwable> queue = new ArrayDeque<>();
            Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
            queue.add(ex);
            int steps = 0;
            while (!queue.isEmpty() && steps++ < 24) {
                Throwable cur = queue.poll();
                if (cur == null || !visited.add(cur)) continue;
                String cfgName = extractMixinConfigFromThrowable(cur);
                if (cfgName != null && ArtynisMixinErrorHandler.isForgeMixinConfig(cfgName)) {
                    return true;
                }
                if (cur.getCause() != null) queue.add(cur.getCause());
                for (Throwable sup : cur.getSuppressed()) {
                    if (sup != null) queue.add(sup);
                }
            }
        }
        if (msg != null && !msg.isEmpty()) {
            Matcher cm = IN_CONFIG_MIXIN_RE.matcher(msg);
            while (cm.find()) {
                String cfgName = cm.group(1);
                String modId = cm.group(3);
                if (ArtynisMixinErrorHandler.isForgeMixinConfig(cfgName)
                        || ArtynisMixinErrorHandler.isForgeModId(modId)) {
                    return true;
                }
            }
            for (String forgeCfg : ArtynisMixinErrorHandler.registeredForgeMixinConfigs()) {
                if (forgeCfg != null && !forgeCfg.isEmpty()
                        && (msg.contains(forgeCfg + ":") || msg.contains("[" + forgeCfg + "]")
                        || msg.contains(" " + forgeCfg + " "))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String extractMixinConfigFromThrowable(Throwable th) {
        Object info = invokeZeroArgIfPresent(th, "getMixin");
        String fromInfo = extractConfigNameFromMixinInfo(info);
        if (fromInfo != null) return fromInfo;

        Object ctx = invokeZeroArgIfPresent(th, "getContext");
        if (ctx != null) {
            String fromCtx = extractConfigNameFromMixinInfo(invokeZeroArgIfPresent(ctx, "getMixin"));
            if (fromCtx != null) return fromCtx;
        }

        Object cfg = invokeZeroArgIfPresent(th, "getConfig");
        if (cfg != null) {
            Object name = invokeZeroArgIfPresent(cfg, "getName");
            if (name instanceof String s && !s.isEmpty()) return s;
        }
        return null;
    }

    private static String extractConfigNameFromMixinInfo(Object mixinInfo) {
        if (mixinInfo == null) return null;
        Object cfg = invokeZeroArgIfPresent(mixinInfo, "getConfig");
        if (cfg == null) return null;
        Object name = invokeZeroArgIfPresent(cfg, "getName");
        return (name instanceof String s && !s.isEmpty()) ? s : null;
    }

    private static Object invokeZeroArgIfPresent(Object target, String methodName) {
        if (target == null) return null;
        for (java.lang.reflect.Method m : target.getClass().getMethods()) {
            if (m.getParameterCount() == 0 && methodName.equals(m.getName())) {
                try {
                    return m.invoke(target);
                } catch (Throwable t) {
                    LOGGER.debug("Failed inspecting {}() on {}: {}", methodName, target.getClass().getName(), t.toString());
                    return null;
                }
            }
        }
        return null;
    }

    /**
     * Layer B reactive fallback called from ArtynisMixinErrorHandler's IMixinTransformer proxy
     * when Mixin transformation of a Forge-patched class throws an uncaught error.
     */
    public byte[] tryReactiveFallback(String targetDot, Throwable ex, ClassLoader cl) {
        synchronized (ArtynisMixinErrorHandler.resolveMixinMonitor()) {
            synchronized (this) {
                return tryReactiveFallbackLocked(targetDot, ex, cl);
            }
        }
    }

    private byte[] tryReactiveFallbackLocked(String targetDot, Throwable ex, ClassLoader cl) {
        if (!MixinAdaptationConfig.isFallbackEnabled() || targetDot == null || ex == null) {
            return null;
        }
        String targetInter = targetDot.replace('.', '/');
        if (!vanillaBytesByInter.containsKey(targetInter)) {
            return null;
        }
        String msg = fullMessage(ex);
        if (isForgeMixinFailure(ex, msg)) {
            LOGGER.warn(
                    "[ArtynisAdapt] Skipping REACTIVE fallback for Forge mod mixin failure on {}: {}",
                    targetDot, truncate(msg, 240)
            );
            return null;
        }
        int retries = reactiveClassRetries.getOrDefault(targetInter, 0);
        if (retries >= 4) {
            return null;
        }
        reactiveClassRetries.put(targetInter, retries + 1);

        String modId = "<unknown-mod>";
        String mixinClass = "<unknown-mixin>";
        Matcher cm = IN_CONFIG_MIXIN_RE.matcher(msg);
        if (cm.find()) {
            mixinClass = cm.group(2);
            if (cm.group(3) != null && !cm.group(3).isEmpty()) modId = cm.group(3);
            else modId = cm.group(1);
        }

        // 1. Check if this is an @Accessor/@Shadow failure on a Forge changed_field
        PatchManifest.ClassPatch cp = manifest != null ? manifest.classesByInter().get(targetInter) : null;
        if (cp != null && !cp.changedFields().isEmpty()) {
            Matcher fm = ACCESSOR_FIELD_RE.matcher(msg);
            if (fm.find()) {
                String fname = fm.group(1);
                for (PatchManifest.FieldEntry fe : cp.changedFields()) {
                    if (fe.inter().equals(fname) && "replace".equals(fe.action())) {
                        return revertChangedFieldAndCoupledMethods(
                                "REACTIVE", modId, mixinClass, targetInter, fname,
                                "uncaught Mixin field/accessor error: " + truncate(msg, 180)
                        );
                    }
                }
            }
        }

        // 2. Try to identify the exact failing target method from the exception message or Mixin bytecode
        String methodSig = extractTargetMethodSig(targetInter, msg);
        if (methodSig == null) {
            ArtynisMixinErrorHandler.FailureClassification fc =
                    ArtynisMixinErrorHandler.classifyFailure(targetDot, msg, Collections.emptySet());
            if (fc != null && fc.targetMethodHint() != null && fc.targetMethodHint().contains("#")) {
                String hint = fc.targetMethodHint();
                String hintOwner = hint.substring(0, hint.indexOf('#'));
                String hintMeth = hint.substring(hint.indexOf('#') + 1);
                if (targetInter.equals(hintOwner) && hintMeth.contains("(")) {
                    methodSig = hintMeth;
                }
            }
        }
        if (methodSig == null && cl != null) {
            String inspectedHint = ArtynisMixinErrorHandler.resolveTargetMethodFromError(targetDot, msg, cl);
            if (inspectedHint != null && inspectedHint.contains("#")) {
                String hintOwner = inspectedHint.substring(0, inspectedHint.indexOf('#'));
                String hintMeth = inspectedHint.substring(inspectedHint.indexOf('#') + 1);
                if (targetInter.equals(hintOwner)) {
                    if (hintMeth.contains("(")) {
                        methodSig = hintMeth;
                    } else {
                        // Resolve unique method by name on vanilla target class
                        byte[] vb = vanillaBytesByInter.get(targetInter);
                        if (vb != null) {
                            ClassNode vcn = new ClassNode();
                            new ClassReader(vb).accept(vcn, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                            List<MethodNode> matches = AdaptModels.resolveTargetMethods(vcn, hintMeth, null);
                            if (matches.size() == 1) {
                                methodSig = matches.get(0).name + matches.get(0).desc;
                            }
                        }
                    }
                }
            }
        }

        if (methodSig != null) {
            byte[] reverted = revertMethodToVanilla(
                    "REACTIVE", modId, mixinClass, targetInter, methodSig,
                    "uncaught Mixin transform error: " + truncate(msg, 180)
            );
            if (reverted != null) return reverted;
        }

        // 3. Escalate on a Forge-patched class: revert all Forge-replaced methods in this class
        //    while preserving Forge-added fields, methods, interfaces, and ATs
        byte[] allMethodsReverted = revertAllReplacedMethodsInClass(
                "REACTIVE", modId, mixinClass, targetInter,
                "uncaught Mixin error (escalated to class methods): " + truncate(msg, 180)
        );
        if (allMethodsReverted != null) return allMethodsReverted;

        // 4. Final safety net: if even reverting all modified vanilla methods did not resolve an
        //    uncaught transform error on a Forge-patched class, restore untouched vanilla class bytes.
        return revertEntireClassToVanilla(
                "REACTIVE", modId, mixinClass, targetInter,
                "uncaught Mixin error (escalated to full vanilla class): " + truncate(msg, 180)
        );
    }

    private byte[] revertEntireClassToVanilla(
            String layer,
            String modId,
            String mixinClass,
            String targetInter,
            String reason
    ) {
        byte[] vanillaBytes = vanillaBytesByInter.get(targetInter);
        String targetDot = targetInter.replace('/', '.');
        byte[] currentBytes = patchedClassesByDot.get(targetDot);
        if (vanillaBytes == null || currentBytes == null || Arrays.equals(currentBytes, vanillaBytes)) {
            return null;
        }
        ClassNode vanillaCn = new ClassNode();
        new ClassReader(vanillaBytes).accept(vanillaCn, 0);
        // Other patched classes call Forge's added members, so dropping them only moves the crash to a
        // later thread where the game can hang. Let the Mixin error surface instead.
        List<String> addedMembers = forgeAddedVisibleMembers(currentBytes, vanillaCn);
        if (!addedMembers.isEmpty()) {
            LOGGER.error("[ArtynisAdapt] mod={} mixin={}: {} cannot be restored to vanilla, Forge code uses "
                            + "members added to it (for example {}). Reason: {}",
                    modId, mixinClass, targetInter, addedMembers.get(0), reason);
            return null;
        }
        ClassNode currentCn = new ClassNode();
        new ClassReader(currentBytes).accept(currentCn, 0);
        preserveWidenedAccessOnClassNode(vanillaCn, currentCn);
        if (!hasNonAccessDifferences(vanillaCn, currentCn)) {
            return null;
        }
        String wholeKey = targetInter + "#<class>";
        if (!revertedMethods.add(wholeKey)) {
            return null;
        }
        byte[] revertedBytes = writeClassBytes(vanillaCn, false);
        List<String> revertedList = new ArrayList<>();
        revertedList.add(wholeKey);
        for (MethodNode vmn : vanillaCn.methods) {
            String mk = targetInter + "#" + vmn.name + vmn.desc;
            revertedMethods.add(mk);
            revertedList.add(mk);
        }
        patchedClassesByDot.put(targetDot, revertedBytes);
        evictClassInfo(targetInter, "REACTIVE".equals(layer));
        String mojClass = mapper != null ? mapper.interToMoj(targetInter) : targetInter;
        logAndRecordFallback(
                layer, modId, mixinClass, wholeKey, mojClass + "#<class>",
                reason, revertedList,
                Collections.singletonList("All Forge patches on " + mojClass)
        );
        notifyReverted(revertedList);
        return revertedBytes;
    }

    private static void preserveWidenedAccessOnClassNode(ClassNode targetVanillaCn, ClassNode currentCn) {
        targetVanillaCn.access = mergeWidenedAccess(targetVanillaCn.access, currentCn.access);
        if (targetVanillaCn.fields != null && currentCn.fields != null) {
            Map<String, FieldNode> curFields = new HashMap<>(currentCn.fields.size() * 2);
            for (FieldNode fn : currentCn.fields) {
                curFields.put(fn.name + ":" + fn.desc, fn);
            }
            for (FieldNode vfn : targetVanillaCn.fields) {
                FieldNode cfn = curFields.get(vfn.name + ":" + vfn.desc);
                if (cfn != null) {
                    vfn.access = mergeWidenedAccess(vfn.access, cfn.access);
                }
            }
        }
        if (targetVanillaCn.methods != null && currentCn.methods != null) {
            Map<String, MethodNode> curMethods = new HashMap<>(currentCn.methods.size() * 2);
            for (MethodNode mn : currentCn.methods) {
                curMethods.put(mn.name + mn.desc, mn);
            }
            for (MethodNode vmn : targetVanillaCn.methods) {
                MethodNode cmn = curMethods.get(vmn.name + vmn.desc);
                if (cmn != null) {
                    vmn.access = mergeWidenedAccess(vmn.access, cmn.access);
                }
            }
        }
        if (targetVanillaCn.innerClasses != null && currentCn.innerClasses != null) {
            Map<String, InnerClassNode> curInners = new HashMap<>(currentCn.innerClasses.size() * 2);
            for (InnerClassNode icn : currentCn.innerClasses) {
                curInners.put(icn.name, icn);
            }
            for (InnerClassNode vicn : targetVanillaCn.innerClasses) {
                InnerClassNode cicn = curInners.get(vicn.name);
                if (cicn != null) {
                    vicn.access = mergeWidenedAccess(vicn.access, cicn.access);
                }
            }
        }
        targetVanillaCn.nestMembers = union(targetVanillaCn.nestMembers, currentCn.nestMembers);
        targetVanillaCn.permittedSubclasses = union(targetVanillaCn.permittedSubclasses, currentCn.permittedSubclasses);
    }

    private static List<String> union(List<String> base, List<String> extra) {
        if (extra == null || extra.isEmpty()) return base;
        Set<String> out = new LinkedHashSet<>(base != null ? base : List.of());
        out.addAll(extra);
        return new ArrayList<>(out);
    }

    private static boolean hasNonAccessDifferences(ClassNode widenedVanillaCn, ClassNode currentCn) {
        if (!Objects.equals(widenedVanillaCn.superName, currentCn.superName)) {
            return true;
        }
        List<String> vItfs = widenedVanillaCn.interfaces != null ? widenedVanillaCn.interfaces : List.of();
        List<String> cItfs = currentCn.interfaces != null ? currentCn.interfaces : List.of();
        if (!vItfs.equals(cItfs)) {
            return true;
        }
        List<FieldNode> vFields = widenedVanillaCn.fields != null ? widenedVanillaCn.fields : List.of();
        List<FieldNode> cFields = currentCn.fields != null ? currentCn.fields : List.of();
        if (vFields.size() != cFields.size()) {
            return true;
        }
        Map<String, FieldNode> vFieldMap = new HashMap<>(vFields.size() * 2);
        for (FieldNode fn : vFields) {
            vFieldMap.put(fn.name + ":" + fn.desc, fn);
        }
        for (FieldNode cfn : cFields) {
            FieldNode vfn = vFieldMap.get(cfn.name + ":" + cfn.desc);
            if (vfn == null || vfn.access != cfn.access || !Objects.equals(vfn.value, cfn.value)) {
                return true;
            }
        }
        List<MethodNode> vMethods = widenedVanillaCn.methods != null ? widenedVanillaCn.methods : List.of();
        List<MethodNode> cMethods = currentCn.methods != null ? currentCn.methods : List.of();
        if (vMethods.size() != cMethods.size()) {
            return true;
        }
        Map<String, MethodNode> vMethodMap = new HashMap<>(vMethods.size() * 2);
        for (MethodNode mn : vMethods) {
            vMethodMap.put(mn.name + mn.desc, mn);
        }
        for (MethodNode cmn : cMethods) {
            MethodNode vmn = vMethodMap.get(cmn.name + cmn.desc);
            if (vmn == null || vmn.access != cmn.access || !AdaptModels.sameInsnList(vmn, cmn)) {
                return true;
            }
        }
        return false;
    }

    private static List<String> forgeAddedVisibleMembers(byte[] currentBytes, ClassNode vanillaCn) {
        ClassNode current = new ClassNode();
        new ClassReader(currentBytes).accept(current, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG);
        Set<String> vanilla = new HashSet<>(vanillaCn.interfaces != null ? vanillaCn.interfaces : List.of());
        for (MethodNode mn : vanillaCn.methods) vanilla.add(mn.name + mn.desc);
        for (var fn : vanillaCn.fields) vanilla.add(fn.name + ":" + fn.desc);
        List<String> added = new ArrayList<>();
        if (!Objects.equals(current.superName, vanillaCn.superName)) {
            added.add("super " + current.superName);
        }
        for (MethodNode mn : current.methods) {
            if ((mn.access & (Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC)) == 0 && !"<clinit>".equals(mn.name)
                    && !vanilla.contains(mn.name + mn.desc)) {
                added.add(mn.name + mn.desc);
            }
        }
        for (var fn : current.fields) {
            if ((fn.access & (Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC)) == 0
                    && !vanilla.contains(fn.name + ":" + fn.desc)) {
                added.add(fn.name + ":" + fn.desc);
            }
        }
        if (current.interfaces != null) {
            for (String itf : current.interfaces) {
                if (!vanilla.contains(itf)) added.add("interface " + itf);
            }
        }
        return added;
    }

    private byte[] revertAllReplacedMethodsInClass(
            String layer,
            String modId,
            String mixinClass,
            String targetInter,
            String reason
    ) {
        byte[] vanillaBytes = vanillaBytesByInter.get(targetInter);
        String targetDot = targetInter.replace('/', '.');
        byte[] currentBytes = patchedClassesByDot.get(targetDot);
        if (vanillaBytes == null || currentBytes == null) return null;

        ClassNode vanillaCn = new ClassNode();
        new ClassReader(vanillaBytes).accept(vanillaCn, 0);
        ClassNode currentCn = new ClassNode();
        new ClassReader(currentBytes).accept(currentCn, 0);
        PatchManifest.ClassPatch cp = manifest != null ? manifest.classesByInter().get(targetInter) : null;

        // If any changed_field is active on this class, revert it first so vanilla methods match field descriptors
        if (cp != null) {
            for (PatchManifest.FieldEntry fe : cp.changedFields()) {
                if ("replace".equals(fe.action())) {
                    byte[] fb = revertChangedFieldAndCoupledMethods(layer, modId, mixinClass, targetInter, fe.inter(), reason);
                    if (fb != null) {
                        currentBytes = fb;
                        currentCn = new ClassNode();
                        new ClassReader(currentBytes).accept(currentCn, 0);
                    }
                }
            }
        }

        List<String> revertedList = new ArrayList<>();
        Set<String> missingFeatures = new LinkedHashSet<>();
        boolean superChanged = !Objects.equals(currentCn.superName, vanillaCn.superName);
        for (MethodNode vmn : vanillaCn.methods) {
            if (superChanged && "<init>".equals(vmn.name)) {
                continue;
            }
            String sig = vmn.name + vmn.desc;
            MethodNode fmn = AdaptModels.findMethod(currentCn, vmn.name, vmn.desc);
            if (fmn != null && !AdaptModels.sameInsnList(vmn, fmn)) {
                String mKey = targetInter + "#" + sig;
                missingFeatures.addAll(extractMissingForgeFeatures(vmn, fmn, targetInter, sig, cp, mapper));
                replaceWithVanillaMethod(currentCn, vanillaCn, vmn, revertedList);
                revertedMethods.add(mKey);
            }
        }
        if (revertedList.isEmpty()) return null;

        byte[] updatedBytes = writeClassBytes(currentCn, false);
        patchedClassesByDot.put(targetDot, updatedBytes);
        evictClassInfo(targetInter, "REACTIVE".equals(layer));

        String mojClass = mapper != null ? mapper.interToMoj(targetInter) : targetInter;
        logAndRecordFallback(
                layer, modId, mixinClass, targetInter + "#*",
                mojClass + "#*",
                reason, revertedList, new ArrayList<>(missingFeatures)
        );
        notifyReverted(revertedList);
        return updatedBytes;
    }

    /**
     * Structurally extracts the Forge hooks, events, and Forge-added method calls present in
     * {@code forgeMn} that are absent from {@code vanillaMn}.
     */
    public static List<String> extractMissingForgeFeatures(
            MethodNode vanillaMn,
            MethodNode forgeMn,
            String targetInter,
            String methodSig,
            PatchManifest.ClassPatch cp,
            SrgToIntermediaryMapper mapper
    ) {
        Set<String> vanillaRefs = collectCallAndEventRefs(vanillaMn);
        Set<String> forgeRefs = collectCallAndEventRefs(forgeMn);
        forgeRefs.removeAll(vanillaRefs);

        Set<String> features = new LinkedHashSet<>();
        for (String ref : forgeRefs) {
            if (ref.startsWith("M:net/minecraftforge/") || ref.startsWith("N:net/minecraftforge/")
                    || ref.startsWith("F:net/minecraftforge/")) {
                features.add(prettifyForgeRef(ref));
            }
        }
        // Also report Forge-added non-obfuscated methods invoked on MC classes (e.g. canPerformAction, getBlockReach, canCatchFire)
        for (String ref : forgeRefs) {
            if (ref.startsWith("M:net/minecraft/") && !ref.contains("#method_") && !ref.contains("#<")) {
                features.add(prettifyMcForgeHook(ref, mapper));
            }
        }
        if (features.isEmpty()) {
            String moj = formatMojangMethod(targetInter, methodSig, cp, mapper);
            features.add("Forge bytecode patch on " + moj);
        }
        return new ArrayList<>(features);
    }

    private static Set<String> collectCallAndEventRefs(MethodNode mn) {
        Set<String> refs = new LinkedHashSet<>();
        if (mn == null || mn.instructions == null) return refs;
        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode m) {
                refs.add("M:" + m.owner + "#" + m.name);
            } else if (insn instanceof FieldInsnNode f) {
                refs.add("F:" + f.owner + "." + f.name);
            } else if (insn instanceof TypeInsnNode t && t.getOpcode() == Opcodes.NEW) {
                refs.add("N:" + t.desc);
            }
        }
        return refs;
    }

    private static String prettifyForgeRef(String ref) {
        String body = ref.substring(2);
        int slash = body.lastIndexOf('/');
        return slash >= 0 ? body.substring(slash + 1) : body;
    }

    private static String prettifyMcForgeHook(String ref, SrgToIntermediaryMapper mapper) {
        String body = ref.substring(2);
        int hash = body.indexOf('#');
        if (hash < 0) return body;
        String owner = body.substring(0, hash);
        String name = body.substring(hash + 1);
        String moj = mapper != null ? mapper.interToMoj(owner) : owner;
        int slash = moj.lastIndexOf('/');
        String simple = slash >= 0 ? moj.substring(slash + 1) : moj;
        return simple + "." + name;
    }

    private static String formatMojangMethod(
            String targetInter,
            String methodSig,
            PatchManifest.ClassPatch cp,
            SrgToIntermediaryMapper mapper
    ) {
        String mojCls = mapper != null ? mapper.interToMoj(targetInter) : targetInter;
        if (cp != null) {
            int p = methodSig.indexOf('(');
            String mName = p > 0 ? methodSig.substring(0, p) : methodSig;
            String mDesc = p > 0 ? methodSig.substring(p) : "";
            for (PatchManifest.MethodEntry me : cp.methods()) {
                if (me.inter().equals(mName) && me.descInter().equals(mDesc)) {
                    return mojCls + "#" + me.srg() + me.descMoj();
                }
            }
        }
        return mojCls + "#" + methodSig;
    }

    private void replaceWithVanillaMethod(
            ClassNode currentCn,
            ClassNode vanillaCn,
            MethodNode vanillaMn,
            List<String> revertedOut
    ) {
        MethodNode copy = cloneMethod(vanillaMn);
        // Preserve any Forge access widening on this method so Forge callers stay binary-compatible
        MethodNode existing = AdaptModels.findMethod(currentCn, vanillaMn.name, vanillaMn.desc);
        if (existing != null) {
            copy.access = mergeWidenedAccess(copy.access, existing.access);
        }
        setOrAddMethod(currentCn, copy);
        revertedOut.add(currentCn.name + "#" + copy.name + copy.desc);

        // Restore any referenced vanilla private helpers / lambdas absent from currentCn
        Deque<MethodNode> work = new ArrayDeque<>();
        Set<String> seenHelpers = new HashSet<>();
        work.add(copy);
        while (!work.isEmpty()) {
            MethodNode cur = work.poll();
            if (cur.instructions == null) continue;
            for (AbstractInsnNode insn = cur.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode min && min.owner.equals(currentCn.name)) {
                    restoreHelperIfMissing(currentCn, vanillaCn, min.name, min.desc, work, seenHelpers, revertedOut);
                } else if (insn instanceof InvokeDynamicInsnNode indy && indy.bsmArgs != null) {
                    for (Object arg : indy.bsmArgs) {
                        if (arg instanceof Handle h && h.getOwner().equals(currentCn.name)) {
                            restoreHelperIfMissing(currentCn, vanillaCn, h.getName(), h.getDesc(), work, seenHelpers, revertedOut);
                        }
                    }
                }
            }
        }
    }

    private void restoreHelperIfMissing(
            ClassNode currentCn,
            ClassNode vanillaCn,
            String name,
            String desc,
            Deque<MethodNode> work,
            Set<String> seenHelpers,
            List<String> revertedOut
    ) {
        String sig = name + desc;
        if (!seenHelpers.add(sig)) return;
        if (AdaptModels.findMethod(currentCn, name, desc) != null) return;
        MethodNode vh = AdaptModels.findMethod(vanillaCn, name, desc);
        if (vh != null) {
            MethodNode copy = cloneMethod(vh);
            currentCn.methods.add(copy);
            work.add(copy);
            revertedOut.add(currentCn.name + "#" + sig);
        }
    }

    private void logAndRecordFallback(
            String layer,
            String modId,
            String mixinClass,
            String methodKey,
            String methodMoj,
            String reason,
            List<String> revertedList,
            List<String> missingFeatures
    ) {
        LOGGER.warn(
                "[ArtynisAdapt] FALLBACK layer={} mod={} mixin={} method={} ({}) reason={} reverted_methods={} missing_forge_features={}",
                layer, modId, mixinClass, methodMoj, methodKey, reason, revertedList, missingFeatures
        );
        if (report != null) {
            report.addFallback(new AdaptModels.FallbackRecord(
                    layer, modId, mixinClass, methodKey, methodMoj, reason,
                    List.copyOf(revertedList), List.copyOf(missingFeatures)
            ));
            report.writeIfConfigured();
        }
    }

    private byte[] writeClassBytes(ClassNode cn, boolean computeFrames) {
        ClassWriter cw = (computeFrames && byteSource != null)
                ? new SafeClassWriter(ClassWriter.COMPUTE_FRAMES, byteSource)
                : new ClassWriter(0);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private void evictClassInfo(String internalName, boolean repopulateCompressed) {
        if (internalName == null || internalName.isEmpty()) {
            return;
        }
        ArtynisPatchInstaller.evictStaleClassInfoHierarchy(
                Set.of(internalName),
                this.patchedClassesByDot,
                repopulateCompressed
        );
    }

    private static Set<String> referencedOwnFields(MethodNode mn, String ownerInter) {
        Set<String> out = new HashSet<>();
        if (mn == null || mn.instructions == null) return out;
        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof FieldInsnNode fin && ownerInter.equals(fin.owner)) {
                out.add(fin.name);
            }
        }
        return out;
    }

    private static boolean referencesExactField(MethodNode mn, String ownerInter, String fieldName, String fieldDesc) {
        if (mn == null || mn.instructions == null) return false;
        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof FieldInsnNode fin && ownerInter.equals(fin.owner)
                    && fieldName.equals(fin.name) && fieldDesc.equals(fin.desc)) {
                return true;
            }
        }
        return false;
    }

    private static String extractTargetMethodSig(String targetInter, String msg) {
        Matcher m = CLASS_COLON_METHOD_RE.matcher(msg);
        while (m.find()) {
            String owner = m.group(1).replace('.', '/');
            String name = m.group(2);
            String desc = m.group(3);
            if (targetInter.equals(owner) && desc != null && !desc.isEmpty()) {
                return name + desc;
            }
        }
        return null;
    }

    private static int mergeWidenedAccess(int vanillaAccess, int currentAccess) {
        int out = vanillaAccess;
        if ((currentAccess & Opcodes.ACC_PUBLIC) != 0) {
            out = (out & ~(Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED)) | Opcodes.ACC_PUBLIC;
        } else if ((currentAccess & Opcodes.ACC_PROTECTED) != 0 && (out & Opcodes.ACC_PUBLIC) == 0) {
            out = (out & ~Opcodes.ACC_PRIVATE) | Opcodes.ACC_PROTECTED;
        } else if ((out & Opcodes.ACC_PRIVATE) != 0
                && (currentAccess & (Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED | Opcodes.ACC_PUBLIC)) == 0) {
            out &= ~Opcodes.ACC_PRIVATE;
        }
        if ((currentAccess & Opcodes.ACC_FINAL) == 0) {
            out &= ~Opcodes.ACC_FINAL;
        }
        return out;
    }

    private static MethodNode cloneMethod(MethodNode src) {
        MethodNode copy = new MethodNode(Opcodes.ASM9, src.access, src.name, src.desc, src.signature,
                src.exceptions != null ? src.exceptions.toArray(new String[0]) : null);
        src.accept(copy);
        return copy;
    }

    private static FieldNode cloneField(FieldNode src) {
        FieldNode copy = new FieldNode(Opcodes.ASM9, src.access, src.name, src.desc, src.signature, src.value);
        if (src.visibleAnnotations != null) copy.visibleAnnotations = new ArrayList<>(src.visibleAnnotations);
        if (src.invisibleAnnotations != null) copy.invisibleAnnotations = new ArrayList<>(src.invisibleAnnotations);
        return copy;
    }

    private static void setOrAddMethod(ClassNode cn, MethodNode replacement) {
        for (int i = 0; i < cn.methods.size(); i++) {
            MethodNode existing = cn.methods.get(i);
            if (existing.name.equals(replacement.name) && existing.desc.equals(replacement.desc)) {
                cn.methods.set(i, replacement);
                return;
            }
        }
        cn.methods.add(replacement);
    }

    private static String fullMessage(Throwable th) {
        StringBuilder sb = new StringBuilder();
        Throwable cur = th;
        int depth = 0;
        while (cur != null && depth++ < 6) {
            if (cur.getMessage() != null && !cur.getMessage().isEmpty()) {
                if (!sb.isEmpty()) sb.append(" | ");
                sb.append(cur.getMessage());
            }
            for (Throwable sup : cur.getSuppressed()) {
                if (sup != null && sup.getMessage() != null && !sup.getMessage().isEmpty()) {
                    if (!sb.isEmpty()) sb.append(" | suppressed: ");
                    sb.append(sup.getClass().getSimpleName()).append(": ").append(sup.getMessage());
                    Throwable sc = sup.getCause();
                    int sDepth = 0;
                    while (sc != null && sDepth++ < 4) {
                        if (sc.getMessage() != null && !sc.getMessage().isEmpty()) {
                            sb.append(" -> ").append(sc.getClass().getSimpleName()).append(": ").append(sc.getMessage());
                        }
                        sc = sc.getCause();
                    }
                }
            }
            cur = cur.getCause();
        }
        return sb.toString();
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }
}
