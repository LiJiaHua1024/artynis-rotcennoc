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

    /**
     * Determines whether a mutation can be safely hot-swapped into {@code loadedOriginalBytes} via
     * {@code Instrumentation.redefineClasses}, by diffing {@code cleanCompiledBytes} against
     * {@code mutatedCompiledBytes} (both already processed by Forge's live ClassTransformer) and
     * splicing ONLY the mutated method bodies into {@code loadedOriginalBytes}.
     *
     * Any structural change (superclass, interfaces, class access, fields, field constants,
     * added/removed methods, method signature/access changes, {@code <clinit>} changes, or
     * unresolved self-references) is conservatively rejected so the caller falls back to restart.
     */
    public static SpliceResult analyzeAndSplice(
            byte[] loadedOriginalBytes,
            byte[] cleanCompiledBytes,
            byte[] mutatedCompiledBytes,
            ClassLoader referenceLoader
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

        List<String> changedSigs = new ArrayList<>();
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
                changedSigs.add(sig);
            }
        }

        if (changedSigs.isEmpty()) {
            return new SpliceResult(false, "no executable method body difference detected", List.of(), null);
        }

        // Verify every changed method exists in orig with matching signature & compatible access,
        // and every self-reference inside mutated method body exists in orig.
        Map<String, FieldNode> origFields = new HashMap<>();
        for (FieldNode f : orig.fields) {
            origFields.put(f.name + ":" + f.desc, f);
        }
        Map<String, MethodNode> origMethods = new HashMap<>();
        for (MethodNode m : orig.methods) {
            origMethods.put(methodSig(m), m);
        }

        Set<String> cleanFieldKeys = new HashSet<>();
        for (FieldNode f : clean.fields) {
            cleanFieldKeys.add(f.name + ":" + f.desc);
        }
        Set<String> changedSet = new HashSet<>(changedSigs);
        for (String sig : changedSigs) {
            MethodNode om = origMethods.get(sig);
            MethodNode mm = mutMethods.get(sig);
            if (om == null) {
                return new SpliceResult(false, "changed method missing in loaded class: " + sig, changedSigs, null);
            }
            if ((om.access & (Opcodes.ACC_STATIC | Opcodes.ACC_PRIVATE))
                    != (mm.access & (Opcodes.ACC_STATIC | Opcodes.ACC_PRIVATE))) {
                return new SpliceResult(false, "loaded method static/private mismatch: " + sig, changedSigs, null);
            }
            String refErr = verifySelfReferences(orig.name, mm, cleanFieldKeys, origFields, origMethods, cleanMethods, changedSet);
            if (refErr != null) {
                return new SpliceResult(false, refErr, changedSigs, null);
            }
        }

        // Splice changed method bodies onto a fresh copy of loadedOriginalBytes
        ClassNode target = parse(loadedOriginalBytes);
        for (int i = 0; i < target.methods.size(); i++) {
            MethodNode existing = target.methods.get(i);
            String sig = methodSig(existing);
            if (changedSet.contains(sig)) {
                MethodNode replacement = mutMethods.get(sig);
                // Preserve loaded class's exact access flags (e.g. AT-widened visibility) on the method header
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
                target.methods.set(i, copy);
            }
        }

        ClassWriter cw = new ClassLoaderAwareClassWriter(ClassWriter.COMPUTE_MAXS, referenceLoader);
        target.accept(cw);
        return new SpliceResult(true, "method-body splice (" + changedSigs.size() + " method(s))",
                changedSigs, cw.toByteArray());
    }

    private static String verifySelfReferences(
            String ownerName,
            MethodNode mutatedMethod,
            Set<String> cleanFieldKeys,
            Map<String, FieldNode> origFields,
            Map<String, MethodNode> origMethods,
            Map<String, MethodNode> cleanMethods,
            Set<String> changedSigs
    ) {
        if (mutatedMethod.instructions == null) {
            return null;
        }
        for (AbstractInsnNode insn = mutatedMethod.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof FieldInsnNode fi && ownerName.equals(fi.owner)) {
                String fk = fi.name + ":" + fi.desc;
                // Only validate fields declared on this class; inherited superclass/interface fields
                // are resolved by javac against the verified identical superclass/interface hierarchy.
                if (cleanFieldKeys.contains(fk) && !origFields.containsKey(fk)) {
                    return "mutated method references field missing in loaded class: " + fk;
                }
            } else if (insn instanceof MethodInsnNode mi && ownerName.equals(mi.owner)) {
                String targetSig = mi.name + mi.desc;
                String err = verifySelfMethodTarget(targetSig, origMethods, cleanMethods, changedSigs);
                if (err != null) {
                    return err;
                }
            } else if (insn instanceof InvokeDynamicInsnNode indy) {
                if (indy.bsm != null && ownerName.equals(indy.bsm.getOwner())) {
                    String err = verifySelfMethodTarget(indy.bsm.getName() + indy.bsm.getDesc(),
                            origMethods, cleanMethods, changedSigs);
                    if (err != null) {
                        return err;
                    }
                }
                if (indy.bsmArgs != null) {
                    for (Object arg : indy.bsmArgs) {
                        if (arg instanceof Handle h && ownerName.equals(h.getOwner())) {
                            String err = verifySelfMethodTarget(h.getName() + h.getDesc(),
                                    origMethods, cleanMethods, changedSigs);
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

    private static String verifySelfMethodTarget(
            String targetSig,
            Map<String, MethodNode> origMethods,
            Map<String, MethodNode> cleanMethods,
            Set<String> changedSigs
    ) {
        // javac emits owner=SubClass for inherited superclass/interface calls (e.g. LivingEntity -> Entity,
        // BlockEntity -> CapabilityProvider). If the target is not declared in cleanMethods, it is inherited
        // through the verified identical superclass/interface hierarchy and needs no local declaration in orig.
        MethodNode cleanTarget = cleanMethods.get(targetSig);
        if (cleanTarget == null) {
            return null;
        }
        MethodNode origTarget = origMethods.get(targetSig);
        if (origTarget == null) {
            return "mutated method references method missing in loaded class: " + targetSig;
        }
        // Synthetic lambdas/accessors may have shifted numbering between Mojang binary and ForgeFlower recompile.
        if ((origTarget.access & Opcodes.ACC_SYNTHETIC) != 0 && !changedSigs.contains(targetSig)) {
            if (!methodBodySignature(origTarget).equals(methodBodySignature(cleanTarget))) {
                return "synthetic helper mismatch between loaded class and recompiled source: " + targetSig;
            }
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
