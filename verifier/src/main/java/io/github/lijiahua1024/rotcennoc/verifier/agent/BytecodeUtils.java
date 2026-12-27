package io.github.lijiahua1024.rotcennoc.verifier.agent;

import io.github.lijiahua1024.rotcennoc.verifier.agent.boot.CoverageRuntime;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.util.Textifier;
import org.objectweb.asm.util.TraceMethodVisitor;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.Set;

/**
 * Pure ASM + JDK bytecode utilities used both inside the Forge agent JVM (where ASM 9.9.1 is
 * on the boot module path and Gson is not on AppClassLoader) and outside in the verifier CLI.
 */
public final class BytecodeUtils {
    private static final String COVERAGE_OWNER =
            "io/github/lijiahua1024/rotcennoc/verifier/agent/boot/CoverageRuntime";

    private BytecodeUtils() {
    }

    public static ClassNode parse(byte[] bytes) {
        ClassNode cn = new ClassNode(Opcodes.ASM9);
        new ClassReader(bytes).accept(cn, 0);
        return cn;
    }

    public static ClassNode parseCodeOnly(byte[] bytes) {
        ClassNode cn = new ClassNode(Opcodes.ASM9);
        new ClassReader(bytes).accept(cn, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return cn;
    }

    public static String methodKey(String internalClassName, String name, String desc) {
        return internalClassName + "#" + name + desc;
    }

    public static String methodSig(MethodNode mn) {
        return mn.name + mn.desc;
    }

    /**
     * Produces a deterministic text representation of a method's executable bytecode
     * (instructions + try-catch table), ignoring debug LineNumberNodes, FrameNodes, and
     * debug-only unreferenced LabelNodes so JVMTI reconstituted bytecode from HotSpot
     * matches startup-captured bytecode identically.
     */
    public static String methodBodySignature(MethodNode mn) {
        Textifier textifier = new Textifier();
        TraceMethodVisitor tmv = new TraceMethodVisitor(textifier);
        if (mn.tryCatchBlocks != null) {
            for (TryCatchBlockNode tcb : mn.tryCatchBlocks) {
                tcb.accept(tmv);
            }
        }
        if (mn.instructions != null) {
            Set<org.objectweb.asm.tree.LabelNode> usedLabels = collectReferencedLabels(mn);
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof LineNumberNode || insn instanceof FrameNode) {
                    continue;
                }
                if (insn instanceof org.objectweb.asm.tree.LabelNode ln && !usedLabels.contains(ln)) {
                    continue;
                }
                insn.accept(tmv);
            }
        }
        StringWriter sw = new StringWriter();
        textifier.print(new PrintWriter(sw));
        return sw.toString();
    }

    private static Set<org.objectweb.asm.tree.LabelNode> collectReferencedLabels(MethodNode mn) {
        Set<org.objectweb.asm.tree.LabelNode> used = new HashSet<>();
        if (mn.tryCatchBlocks != null) {
            for (TryCatchBlockNode tcb : mn.tryCatchBlocks) {
                if (tcb.start != null) used.add(tcb.start);
                if (tcb.end != null) used.add(tcb.end);
                if (tcb.handler != null) used.add(tcb.handler);
            }
        }
        if (mn.instructions != null) {
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof org.objectweb.asm.tree.JumpInsnNode ji && ji.label != null) {
                    used.add(ji.label);
                } else if (insn instanceof org.objectweb.asm.tree.TableSwitchInsnNode ts) {
                    if (ts.dflt != null) used.add(ts.dflt);
                    if (ts.labels != null) used.addAll(ts.labels);
                } else if (insn instanceof org.objectweb.asm.tree.LookupSwitchInsnNode ls) {
                    if (ls.dflt != null) used.add(ls.dflt);
                    if (ls.labels != null) used.addAll(ls.labels);
                }
            }
        }
        return used;
    }

    /**
     * SHA-256 fingerprint of a class's schema (super, interfaces, access, fields) and every
     * method's normalized bytecode body. Robust against constant-pool renumbering and debug-label
     * differences during HotSpot JVMTI classfile reconstitution.
     */
    public static String classBehaviorDigest(byte[] bytes) {
        ClassNode cn = parseCodeOnly(bytes);
        StringBuilder sb = new StringBuilder(4096);
        int normalizedClassAccess = (cn.access & 0xFFFF) & ~Opcodes.ACC_SUPER;
        sb.append("C:").append(cn.name)
                .append("|A:").append(normalizedClassAccess)
                .append("|S:").append(cn.superName)
                .append("|I:").append(cn.interfaces).append('\n');

        List<String> fields = new ArrayList<>();
        for (FieldNode fn : cn.fields) {
            // JVMTI ClassFileReconstituter can differ on ConstantValue / internal field access bits;
            // redefineClasses cannot mutate field metadata anyway, so hash field identity + all method bodies.
            fields.add(fn.name + ":" + fn.desc);
        }
        Collections.sort(fields);
        for (String f : fields) {
            sb.append("F:").append(f).append('\n');
        }

        List<MethodNode> methods = new ArrayList<>(cn.methods);
        methods.sort((a, b) -> methodSig(a).compareTo(methodSig(b)));
        for (MethodNode mn : methods) {
            sb.append("M:").append(mn.name).append(mn.desc).append(":").append(mn.access & 0xFFFF).append('\n');
            sb.append(methodBodySignature(mn)).append('\n');
        }
        return sha256Hex(sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** Returns a short human-readable description of the first structural or method diff, or null if equal. */
    public static String firstBehaviorDifference(byte[] expectedBytes, byte[] actualBytes) {
        ClassNode e = parseCodeOnly(expectedBytes);
        ClassNode a = parseCodeOnly(actualBytes);
        if (!Objects.equals(e.name, a.name)) return "name " + e.name + " vs " + a.name;
        if (((e.access & 0xFFFF) & ~Opcodes.ACC_SUPER) != ((a.access & 0xFFFF) & ~Opcodes.ACC_SUPER)) {
            return "class access " + e.access + " vs " + a.access;
        }
        if (!Objects.equals(e.superName, a.superName)) return "super " + e.superName + " vs " + a.superName;
        if (!Objects.equals(e.interfaces, a.interfaces)) return "interfaces " + e.interfaces + " vs " + a.interfaces;
        Map<String, String> ef = new LinkedHashMap<>();
        for (FieldNode f : e.fields) ef.put(f.name, f.desc);
        Map<String, String> af = new LinkedHashMap<>();
        for (FieldNode f : a.fields) af.put(f.name, f.desc);
        if (!ef.equals(af)) return "fields differ";
        Map<String, MethodNode> em = new LinkedHashMap<>();
        for (MethodNode m : e.methods) em.put(methodSig(m), m);
        Map<String, MethodNode> am = new LinkedHashMap<>();
        for (MethodNode m : a.methods) am.put(methodSig(m), m);
        if (!em.keySet().equals(am.keySet())) return "method keys differ";
        for (String sig : em.keySet()) {
            MethodNode m1 = em.get(sig);
            MethodNode m2 = am.get(sig);
            if ((m1.access & 0xFFFF) != (m2.access & 0xFFFF)) {
                return "method access " + sig + ": " + m1.access + " vs " + m2.access;
            }
            String b1 = methodBodySignature(m1);
            String b2 = methodBodySignature(m2);
            if (!b1.equals(b2)) {
                return "method body differs in " + sig + " (expected len=" + b1.length() + ", actual len=" + b2.length() + ")";
            }
        }
        return null;
    }

    public static Map<String, String> methodDigests(byte[] bytes) {
        ClassNode cn = parseCodeOnly(bytes);
        Map<String, String> out = new LinkedHashMap<>();
        List<MethodNode> methods = new ArrayList<>(cn.methods);
        methods.sort((a, b) -> methodSig(a).compareTo(methodSig(b)));
        for (MethodNode mn : methods) {
            out.put(methodSig(mn), sha256Hex(methodBodySignature(mn).getBytes(StandardCharsets.UTF_8)));
        }
        return out;
    }

    public record SpliceResult(
            boolean eligible,
            String reason,
            List<String> changedMethods,
            byte[] splicedBytes
    ) {
    }

    public static SpliceResult analyzeAndSplice(
            byte[] loadedOriginalBytes,
            byte[] cleanCompiledBytes,
            byte[] mutatedCompiledBytes,
            ClassLoader referenceLoader
    ) {
        return analyzeAndSplice(
                loadedOriginalBytes, cleanCompiledBytes, mutatedCompiledBytes,
                referenceLoader, Collections.emptyMap(), Collections.emptyMap());
    }

    /** Returns all inner-class internal names ({@code Outer$...}) referenced by instructions in {@code classBytes}. */
    public static Set<String> referencedInnerClasses(byte[] classBytes) {
        ClassNode cn = parseCodeOnly(classBytes);
        String prefix = cn.name + "$";
        Set<String> out = new LinkedHashSet<>();
        for (MethodNode mn : cn.methods) {
            if (mn.instructions == null) {
                continue;
            }
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof FieldInsnNode fi && fi.owner.startsWith(prefix)) {
                    out.add(fi.owner);
                } else if (insn instanceof MethodInsnNode mi && mi.owner.startsWith(prefix)) {
                    out.add(mi.owner);
                } else if (insn instanceof org.objectweb.asm.tree.TypeInsnNode ti && ti.desc.startsWith(prefix)) {
                    out.add(ti.desc);
                }
            }
        }
        return out;
    }

    private record SwitchMapSpec(
            String innerClass,
            String fieldName,
            String enumOwner,
            Map<String, Integer> constToCase
    ) {
    }

    /**
     * Determines whether a mutation can be safely hot-swapped into {@code loadedOriginalBytes} via
     * {@code Instrumentation.redefineClasses}, by diffing {@code cleanCompiledBytes} against
     * {@code mutatedCompiledBytes} (both already processed by Forge's live ClassTransformer) and
     * splicing ONLY the mutated method bodies into {@code loadedOriginalBytes}.
     *
     * Handles two sound compiler-synthetic remappings between Mojang/SRG-compiled {@code loadedOriginalBytes}
     * and recompiled SRG source:
     *   1. Private synthetic lambda/helper renames (e.g. {@code lambda$m_242674_$1} -> {@code m_242677_})
     *      when descriptor, static/private modifiers, and normalized bytecode body match uniquely.
     *   2. Synthetic enum {@code $SwitchMap$} fields in companion {@code Outer$N} classes
     *      (e.g. {@code AnvilMenu$1.$SwitchMap$...} -> {@code AnvilMenu$1.f_39024_}) when the
     *      enum owner and exact {@code EnumConstant -> switchCaseIndex} table in {@code <clinit>} match uniquely.
     *
     * Any structural change, {@code <clinit>} change, or ambiguous/unresolved reference is rejected
     * so the caller falls back cleanly to restart mode.
     */
    public static SpliceResult analyzeAndSplice(
            byte[] loadedOriginalBytes,
            byte[] cleanCompiledBytes,
            byte[] mutatedCompiledBytes,
            ClassLoader referenceLoader,
            Map<String, byte[]> cleanInnerClasses,
            Map<String, byte[]> origInnerClasses
    ) {
        ClassNode orig = parse(loadedOriginalBytes);
        ClassNode clean = parse(cleanCompiledBytes);
        ClassNode mut = parse(mutatedCompiledBytes);

        if (!Objects.equals(clean.name, mut.name) || !Objects.equals(orig.name, mut.name)) {
            return new SpliceResult(false, "class name mismatch", List.of(), null);
        }
        if (clean.access != mut.access) {
            return new SpliceResult(false, "class access modifiers changed", List.of(), null);
        }
        if (!Objects.equals(clean.superName, mut.superName)) {
            return new SpliceResult(false, "superclass changed: " + clean.superName + " -> " + mut.superName,
                    List.of(), null);
        }
        if (!Objects.equals(orig.superName, clean.superName)) {
            return new SpliceResult(false, "loaded superclass mismatch: " + orig.superName + " vs " + clean.superName,
                    List.of(), null);
        }
        if (!Objects.equals(new LinkedHashSet<>(clean.interfaces), new LinkedHashSet<>(mut.interfaces))) {
            return new SpliceResult(false, "implemented interfaces changed", List.of(), null);
        }
        if (!Objects.equals(new LinkedHashSet<>(orig.interfaces), new LinkedHashSet<>(clean.interfaces))) {
            return new SpliceResult(false, "loaded interfaces mismatch", List.of(), null);
        }

        // Check fields (name, desc, access, constant value)
        Map<String, FieldNode> cleanFields = new LinkedHashMap<>();
        for (FieldNode f : clean.fields) {
            cleanFields.put(f.name, f);
        }
        Map<String, FieldNode> mutFields = new LinkedHashMap<>();
        for (FieldNode f : mut.fields) {
            mutFields.put(f.name, f);
        }
        if (!cleanFields.keySet().equals(mutFields.keySet())) {
            return new SpliceResult(false, "field set changed (added/removed field)", List.of(), null);
        }
        for (String fname : cleanFields.keySet()) {
            FieldNode cf = cleanFields.get(fname);
            FieldNode mf = mutFields.get(fname);
            if (!Objects.equals(cf.desc, mf.desc)
                    || cf.access != mf.access
                    || !Objects.equals(cf.value, mf.value)) {
                return new SpliceResult(false, "field metadata/constant changed: " + fname, List.of(), null);
            }
        }

        // Check method table structure between clean and mutated
        Map<String, MethodNode> cleanMethods = new LinkedHashMap<>();
        for (MethodNode m : clean.methods) {
            cleanMethods.put(methodSig(m), m);
        }
        Map<String, MethodNode> mutMethods = new LinkedHashMap<>();
        for (MethodNode m : mut.methods) {
            mutMethods.put(methodSig(m), m);
        }
        if (!cleanMethods.keySet().equals(mutMethods.keySet())) {
            return new SpliceResult(false, "method set changed (added/removed method or synthetic lambda)",
                    List.of(), null);
        }

        List<String> changedCleanSigs = new ArrayList<>();
        for (String sig : cleanMethods.keySet()) {
            MethodNode cm = cleanMethods.get(sig);
            MethodNode mm = mutMethods.get(sig);
            if (cm.access != mm.access) {
                return new SpliceResult(false, "method access changed: " + sig, List.of(), null);
            }
            if (!methodBodySignature(cm).equals(methodBodySignature(mm))) {
                if ("<clinit>".equals(cm.name)) {
                    return new SpliceResult(false, "static initializer <clinit> changed", List.of(sig), null);
                }
                changedCleanSigs.add(sig);
            }
        }

        if (changedCleanSigs.isEmpty()) {
            return new SpliceResult(false, "no executable method body difference detected", List.of(), null);
        }

        Map<String, FieldNode> origFields = new HashMap<>();
        for (FieldNode f : orig.fields) {
            origFields.put(f.name + ":" + f.desc, f);
        }
        Map<String, MethodNode> origMethods = new HashMap<>();
        for (MethodNode m : orig.methods) {
            origMethods.put(methodSig(m), m);
        }

        // Pre-compute normalized bodies for orig methods only if needed for synthetic lambda matching
        Map<String, String> origBodyCache = new HashMap<>();
        Map<String, String> syntheticMethodRenames = new LinkedHashMap<>(); // cleanSig -> origMethodName
        Map<String, SwitchMapSpec> cleanSwitchMaps = extractSwitchMaps(cleanInnerClasses);
        Map<String, SwitchMapSpec> origSwitchMaps = extractSwitchMaps(origInnerClasses);
        Map<String, SwitchMapSpec> switchFieldRenames = new LinkedHashMap<>(); // "cleanInner.cleanField" -> origSpec

        // Map each changed clean method to its exact target method in loadedOrig
        Map<String, String> origSigToCleanSig = new LinkedHashMap<>();
        List<String> resolvedOrigChangedSigs = new ArrayList<>(changedCleanSigs.size());
        for (String cleanSig : changedCleanSigs) {
            MethodNode cm = cleanMethods.get(cleanSig);
            MethodNode mm = mutMethods.get(cleanSig);
            MethodNode om = origMethods.get(cleanSig);
            String resolvedOrigSig = cleanSig;
            if (om == null && (cm.access & (Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC)) == (Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC)) {
                MethodNode matched = findUniqueMatchingOrigMethod(cm, orig.methods, origBodyCache);
                if (matched != null) {
                    om = matched;
                    resolvedOrigSig = methodSig(matched);
                    syntheticMethodRenames.put(cleanSig, matched.name);
                }
            }
            if (om == null) {
                return new SpliceResult(false, "changed method missing in loaded class: " + cleanSig, changedCleanSigs, null);
            }
            if ((om.access & (Opcodes.ACC_STATIC | Opcodes.ACC_PRIVATE))
                    != (mm.access & (Opcodes.ACC_STATIC | Opcodes.ACC_PRIVATE))) {
                return new SpliceResult(false, "loaded method static/private mismatch: " + cleanSig, changedCleanSigs, null);
            }
            origSigToCleanSig.put(resolvedOrigSig, cleanSig);
            resolvedOrigChangedSigs.add(resolvedOrigSig);
        }

        Set<String> cleanFieldKeys = new HashSet<>();
        for (FieldNode f : clean.fields) {
            cleanFieldKeys.add(f.name + ":" + f.desc);
        }
        Set<String> changedCleanSet = new HashSet<>(changedCleanSigs);
        for (String cleanSig : changedCleanSigs) {
            MethodNode mm = mutMethods.get(cleanSig);
            String refErr = verifyAndResolveReferences(
                    orig.name, mm, cleanFieldKeys, origFields, origMethods, cleanMethods,
                    orig.methods, origBodyCache, changedCleanSet,
                    syntheticMethodRenames, cleanSwitchMaps, origSwitchMaps, switchFieldRenames);
            if (refErr != null) {
                return new SpliceResult(false, refErr, resolvedOrigChangedSigs, null);
            }
        }

        // Splice changed method bodies onto a fresh copy of loadedOriginalBytes
        ClassNode target = parse(loadedOriginalBytes);
        for (int i = 0; i < target.methods.size(); i++) {
            MethodNode existing = target.methods.get(i);
            String origSig = methodSig(existing);
            String cleanSig = origSigToCleanSig.get(origSig);
            if (cleanSig != null) {
                MethodNode replacement = mutMethods.get(cleanSig);
                // Preserve loaded class's exact header & access flags (e.g. AT-widened visibility, SRG lambda name)
                MethodNode copy = new MethodNode(
                        Opcodes.ASM9,
                        existing.access,
                        existing.name,
                        existing.desc,
                        existing.signature,
                        existing.exceptions == null ? null : existing.exceptions.toArray(String[]::new)
                );
                replacement.accept(copy);
                copy.access = existing.access;
                copy.name = existing.name;
                applySyntheticRemaps(orig.name, copy, syntheticMethodRenames, switchFieldRenames);
                target.methods.set(i, copy);
            }
        }

        ClassWriter cw = new ClassLoaderAwareClassWriter(ClassWriter.COMPUTE_MAXS, referenceLoader);
        target.accept(cw);
        return new SpliceResult(true, "method-body splice (" + resolvedOrigChangedSigs.size() + " method(s))",
                resolvedOrigChangedSigs, cw.toByteArray());
    }

    private static String verifyAndResolveReferences(
            String ownerName,
            MethodNode mutatedMethod,
            Set<String> cleanFieldKeys,
            Map<String, FieldNode> origFields,
            Map<String, MethodNode> origMethods,
            Map<String, MethodNode> cleanMethods,
            List<MethodNode> allOrigMethods,
            Map<String, String> origBodyCache,
            Set<String> changedCleanSigs,
            Map<String, String> syntheticMethodRenames,
            Map<String, SwitchMapSpec> cleanSwitchMaps,
            Map<String, SwitchMapSpec> origSwitchMaps,
            Map<String, SwitchMapSpec> switchFieldRenames
    ) {
        if (mutatedMethod.instructions == null) {
            return null;
        }
        String innerPrefix = ownerName + "$";
        for (AbstractInsnNode insn = mutatedMethod.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof FieldInsnNode fi) {
                if (ownerName.equals(fi.owner)) {
                    String fk = fi.name + ":" + fi.desc;
                    if (cleanFieldKeys.contains(fk) && !origFields.containsKey(fk)) {
                        return "mutated method references field missing in loaded class: " + fk;
                    }
                } else if (fi.owner.startsWith(innerPrefix) && "[I".equals(fi.desc)
                        && fi.getOpcode() == Opcodes.GETSTATIC) {
                    String key = fi.owner + "." + fi.name;
                    SwitchMapSpec cleanSpec = cleanSwitchMaps.get(key);
                    if (cleanSpec == null) {
                        if (fi.name.startsWith("$SwitchMap$")) {
                            return "unresolved synthetic switch map field: " + key;
                        }
                    } else {
                        SwitchMapSpec matched = findUniqueMatchingSwitchMap(cleanSpec, origSwitchMaps);
                        if (matched == null) {
                            return "unmatched synthetic switch map for enum " + cleanSpec.enumOwner() + " (" + key + ")";
                        }
                        if (!matched.innerClass().equals(fi.owner) || !matched.fieldName().equals(fi.name)) {
                            switchFieldRenames.put(key, matched);
                        }
                    }
                }
            } else if (insn instanceof MethodInsnNode mi && ownerName.equals(mi.owner)) {
                String targetSig = mi.name + mi.desc;
                String err = verifyAndResolveSelfMethodTarget(
                        targetSig, origMethods, cleanMethods, allOrigMethods, origBodyCache,
                        changedCleanSigs, syntheticMethodRenames);
                if (err != null) {
                    return err;
                }
            } else if (insn instanceof InvokeDynamicInsnNode indy) {
                if (indy.bsm != null && ownerName.equals(indy.bsm.getOwner())) {
                    String err = verifyAndResolveSelfMethodTarget(
                            indy.bsm.getName() + indy.bsm.getDesc(), origMethods, cleanMethods,
                            allOrigMethods, origBodyCache, changedCleanSigs, syntheticMethodRenames);
                    if (err != null) {
                        return err;
                    }
                }
                if (indy.bsmArgs != null) {
                    for (Object arg : indy.bsmArgs) {
                        if (arg instanceof Handle h && ownerName.equals(h.getOwner())) {
                            String err = verifyAndResolveSelfMethodTarget(
                                    h.getName() + h.getDesc(), origMethods, cleanMethods,
                                    allOrigMethods, origBodyCache, changedCleanSigs, syntheticMethodRenames);
                            if (err != null) {
                                return err;
                            }
                        }
                    }
                }
            }
        }
        return null;
    }

    private static String verifyAndResolveSelfMethodTarget(
            String targetSig,
            Map<String, MethodNode> origMethods,
            Map<String, MethodNode> cleanMethods,
            List<MethodNode> allOrigMethods,
            Map<String, String> origBodyCache,
            Set<String> changedCleanSigs,
            Map<String, String> syntheticMethodRenames
    ) {
        MethodNode cleanTarget = cleanMethods.get(targetSig);
        if (cleanTarget == null) {
            return null;
        }
        if (syntheticMethodRenames.containsKey(targetSig)) {
            return null;
        }
        MethodNode origTarget = origMethods.get(targetSig);
        if (origTarget == null) {
            if ((cleanTarget.access & (Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC))
                    == (Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC)) {
                MethodNode matched = findUniqueMatchingOrigMethod(cleanTarget, allOrigMethods, origBodyCache);
                if (matched != null) {
                    syntheticMethodRenames.put(targetSig, matched.name);
                    return null;
                }
            }
            return "mutated method references method missing in loaded class: " + targetSig;
        }
        if ((origTarget.access & Opcodes.ACC_SYNTHETIC) != 0 && !changedCleanSigs.contains(targetSig)) {
            if (!methodBodySignature(origTarget).equals(methodBodySignature(cleanTarget))) {
                MethodNode matched = findUniqueMatchingOrigMethod(cleanTarget, allOrigMethods, origBodyCache);
                if (matched != null) {
                    syntheticMethodRenames.put(targetSig, matched.name);
                    return null;
                }
                return "synthetic helper mismatch between loaded class and recompiled source: " + targetSig;
            }
        }
        return null;
    }

    private static MethodNode findUniqueMatchingOrigMethod(
            MethodNode cleanTarget,
            List<MethodNode> allOrigMethods,
            Map<String, String> origBodyCache
    ) {
        String cleanBody = methodBodySignature(cleanTarget);
        int reqMask = Opcodes.ACC_STATIC | Opcodes.ACC_PRIVATE;
        int cleanFlags = cleanTarget.access & reqMask;
        MethodNode found = null;
        int matches = 0;
        for (MethodNode cand : allOrigMethods) {
            if (!cand.desc.equals(cleanTarget.desc)) {
                continue;
            }
            if ((cand.access & reqMask) != cleanFlags) {
                continue;
            }
            String candSig = methodSig(cand);
            String candBody = origBodyCache.computeIfAbsent(candSig, k -> methodBodySignature(cand));
            if (cleanBody.equals(candBody)) {
                found = cand;
                matches++;
                if (matches > 1) {
                    return null;
                }
            }
        }
        return matches == 1 ? found : null;
    }

    private static void applySyntheticRemaps(
            String ownerName,
            MethodNode mn,
            Map<String, String> syntheticMethodRenames,
            Map<String, SwitchMapSpec> switchFieldRenames
    ) {
        if (mn.instructions == null || (syntheticMethodRenames.isEmpty() && switchFieldRenames.isEmpty())) {
            return;
        }
        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode mi && ownerName.equals(mi.owner)) {
                String renamed = syntheticMethodRenames.get(mi.name + mi.desc);
                if (renamed != null) {
                    mi.name = renamed;
                }
            } else if (insn instanceof InvokeDynamicInsnNode indy) {
                if (indy.bsm != null && ownerName.equals(indy.bsm.getOwner())) {
                    String renamed = syntheticMethodRenames.get(indy.bsm.getName() + indy.bsm.getDesc());
                    if (renamed != null) {
                        indy.bsm = new Handle(indy.bsm.getTag(), indy.bsm.getOwner(), renamed,
                                indy.bsm.getDesc(), indy.bsm.isInterface());
                    }
                }
                if (indy.bsmArgs != null) {
                    for (int k = 0; k < indy.bsmArgs.length; k++) {
                        if (indy.bsmArgs[k] instanceof Handle h && ownerName.equals(h.getOwner())) {
                            String renamed = syntheticMethodRenames.get(h.getName() + h.getDesc());
                            if (renamed != null) {
                                indy.bsmArgs[k] = new Handle(h.getTag(), h.getOwner(), renamed,
                                        h.getDesc(), h.isInterface());
                            }
                        }
                    }
                }
            } else if (insn instanceof FieldInsnNode fi && fi.getOpcode() == Opcodes.GETSTATIC
                    && "[I".equals(fi.desc)) {
                SwitchMapSpec target = switchFieldRenames.get(fi.owner + "." + fi.name);
                if (target != null) {
                    fi.owner = target.innerClass();
                    fi.name = target.fieldName();
                }
            }
        }
    }

    private static Map<String, SwitchMapSpec> extractSwitchMaps(Map<String, byte[]> innerClasses) {
        if (innerClasses == null || innerClasses.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, SwitchMapSpec> out = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> e : innerClasses.entrySet()) {
            byte[] bytes = e.getValue();
            if (bytes == null || bytes.length == 0) {
                continue;
            }
            ClassNode cn = parseCodeOnly(bytes);
            MethodNode clinit = null;
            for (MethodNode mn : cn.methods) {
                if ("<clinit>".equals(mn.name) && "()V".equals(mn.desc)) {
                    clinit = mn;
                    break;
                }
            }
            if (clinit == null || clinit.instructions == null) {
                continue;
            }
            List<AbstractInsnNode> ops = new ArrayList<>();
            for (AbstractInsnNode insn = clinit.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn.getOpcode() >= 0) {
                    ops.add(insn);
                }
            }
            Map<String, String> fieldToEnum = new LinkedHashMap<>();
            Map<String, Map<String, Integer>> fieldToCases = new LinkedHashMap<>();
            for (int i = 0; i < ops.size(); i++) {
                AbstractInsnNode a = ops.get(i);
                // Pattern A: INVOKESTATIC <Enum>.values()[L<Enum>; ARRAYLENGTH, NEWARRAY T_INT, PUTSTATIC <cn>.<f>:[I
                if (i + 3 < ops.size()
                        && a instanceof MethodInsnNode mi
                        && mi.getOpcode() == Opcodes.INVOKESTATIC
                        && "values".equals(mi.name)
                        && mi.desc.equals("()[L" + mi.owner + ";")
                        && ops.get(i + 1).getOpcode() == Opcodes.ARRAYLENGTH
                        && ops.get(i + 2) instanceof IntInsnNode ni
                        && ni.getOpcode() == Opcodes.NEWARRAY
                        && ni.operand == Opcodes.T_INT
                        && ops.get(i + 3) instanceof FieldInsnNode pfi
                        && pfi.getOpcode() == Opcodes.PUTSTATIC
                        && cn.name.equals(pfi.owner)
                        && "[I".equals(pfi.desc)) {
                    fieldToEnum.put(pfi.name, mi.owner);
                }
                // Pattern B: GETSTATIC <cn>.<f>:[I, GETSTATIC <Enum>.<C>:L<Enum>;, INVOKEVIRTUAL <Enum>.ordinal()I, <int K>, IASTORE
                if (i + 4 < ops.size()
                        && a instanceof FieldInsnNode arrGet
                        && arrGet.getOpcode() == Opcodes.GETSTATIC
                        && cn.name.equals(arrGet.owner)
                        && "[I".equals(arrGet.desc)
                        && ops.get(i + 1) instanceof FieldInsnNode enumGet
                        && enumGet.getOpcode() == Opcodes.GETSTATIC
                        && enumGet.desc.equals("L" + enumGet.owner + ";")
                        && ops.get(i + 2) instanceof MethodInsnNode ordCall
                        && ordCall.getOpcode() == Opcodes.INVOKEVIRTUAL
                        && "ordinal".equals(ordCall.name)
                        && "()I".equals(ordCall.desc)
                        && ops.get(i + 4).getOpcode() == Opcodes.IASTORE) {
                    Integer caseIdx = extractIntConstant(ops.get(i + 3));
                    if (caseIdx != null) {
                        fieldToEnum.putIfAbsent(arrGet.name, enumGet.owner);
                        fieldToCases.computeIfAbsent(arrGet.name, k -> new TreeMap<>()).put(enumGet.name, caseIdx);
                    }
                }
            }
            for (Map.Entry<String, String> fe : fieldToEnum.entrySet()) {
                String fname = fe.getKey();
                Map<String, Integer> cases = fieldToCases.getOrDefault(fname, Collections.emptyMap());
                out.put(cn.name + "." + fname, new SwitchMapSpec(cn.name, fname, fe.getValue(), cases));
            }
        }
        return out;
    }

    private static SwitchMapSpec findUniqueMatchingSwitchMap(
            SwitchMapSpec cleanSpec,
            Map<String, SwitchMapSpec> origSwitchMaps
    ) {
        if (cleanSpec.constToCase().isEmpty()) {
            return null;
        }
        SwitchMapSpec found = null;
        int matches = 0;
        for (SwitchMapSpec cand : origSwitchMaps.values()) {
            if (cleanSpec.enumOwner().equals(cand.enumOwner())
                    && cleanSpec.constToCase().equals(cand.constToCase())) {
                found = cand;
                matches++;
                if (matches > 1) {
                    return null;
                }
            }
        }
        return matches == 1 ? found : null;
    }

    private static Integer extractIntConstant(AbstractInsnNode insn) {
        int op = insn.getOpcode();
        if (op >= Opcodes.ICONST_M1 && op <= Opcodes.ICONST_5) {
            return op - Opcodes.ICONST_0;
        }
        if (insn instanceof IntInsnNode ii && (op == Opcodes.BIPUSH || op == Opcodes.SIPUSH)) {
            return ii.operand;
        }
        if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof Integer iv) {
            return iv;
        }
        return null;
    }

    /**
     * Instruments every concrete method (except {@code <clinit>}) in {@code classBytes} to invoke
     * {@code CoverageRuntime.hit(id)} at entry without altering StackMapTable frame validity.
     */
    public static byte[] instrumentForCoverage(String internalClassName, byte[] classBytes, ClassLoader loader) {
        ClassNode cn = parse(classBytes);
        boolean modified = false;
        for (MethodNode mn : cn.methods) {
            if ((mn.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0) {
                continue;
            }
            if (mn.instructions == null || mn.instructions.size() == 0) {
                continue;
            }
            if ("<clinit>".equals(mn.name)) {
                continue;
            }
            int id = CoverageRuntime.registerMethod(methodKey(internalClassName, mn.name, mn.desc));
            InsnList probe = new InsnList();
            pushInt(probe, id);
            probe.add(new MethodInsnNode(Opcodes.INVOKESTATIC, COVERAGE_OWNER, "hit", "(I)V", false));
            mn.instructions.insert(probe);
            if (mn.maxStack < 1) {
                mn.maxStack = 1;
            }
            modified = true;
        }
        if (!modified) {
            return classBytes;
        }
        ClassWriter cw = new ClassLoaderAwareClassWriter(ClassWriter.COMPUTE_MAXS, loader);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static void pushInt(InsnList list, int value) {
        if (value >= -1 && value <= 5) {
            list.add(new org.objectweb.asm.tree.InsnNode(Opcodes.ICONST_0 + value));
        } else if (value >= Byte.MIN_VALUE && value <= Byte.MAX_VALUE) {
            list.add(new IntInsnNode(Opcodes.BIPUSH, value));
        } else if (value >= Short.MIN_VALUE && value <= Short.MAX_VALUE) {
            list.add(new IntInsnNode(Opcodes.SIPUSH, value));
        } else {
            list.add(new LdcInsnNode(value));
        }
    }

    public static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(data);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >>> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static final class ClassLoaderAwareClassWriter extends ClassWriter {
        private final ClassLoader loader;

        ClassLoaderAwareClassWriter(int flags, ClassLoader loader) {
            super(flags);
            this.loader = loader;
        }

        @Override
        protected ClassLoader getClassLoader() {
            return loader != null ? loader : super.getClassLoader();
        }
    }
}
