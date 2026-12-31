package io.github.lijiahua1024.rotcennoc.kernel.verify;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchEngine;
import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchManifest;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;
import org.objectweb.asm.util.CheckClassAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Verifies Task 02 Criterion 2 immediately after PatchEngine installs pre-Mixin bytecode into GameTransformer:
 *   1. Every "replace" method in GameTransformer matches the remapped Forge method instruction-for-instruction,
 *      allowing only safe Forge lambda renames (lambda$... -> artynis$forge$lambda$...).
 *   2. Every transformed class (and all Forge-added MC classes) passes ASM CheckClassAdapter + SimpleVerifier
 *      type/stack-frame verification using a no-clinit bytecode hierarchy resolver, plus same-class field checks.
 */
public final class BytecodeVerifier {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-bytecode-verify");

    public record VerifyReport(
            int totalClassesChecked,
            int totalAddedClassesChecked,
            int replaceMethodsChecked,
            int replaceMethodsMatched,
            List<String> instructionMismatches,
            List<String> asmVerifyErrors,
            List<String> fieldRefErrors
    ) {
        public boolean passed() {
            return instructionMismatches.isEmpty() && asmVerifyErrors.isEmpty() && fieldRefErrors.isEmpty();
        }
    }

    public static VerifyReport verify(
            PatchEngine engine,
            Map<String, byte[]> patchedClassesByDotName,
            ClassLoader classLoader,
            Path reportOutPath
    ) throws IOException {
        long t0 = System.currentTimeMillis();
        PatchManifest manifest = engine.manifest();
        BytecodeHierarchyResolver hierarchy = new BytecodeHierarchyResolver(patchedClassesByDotName, classLoader);

        int classesChecked = 0;
        int addedClassesChecked = 0;
        int replaceChecked = 0;
        int replaceMatched = 0;
        List<String> insnMismatches = new ArrayList<>();
        List<String> asmErrors = new ArrayList<>();
        List<String> fieldErrors = new ArrayList<>();

        // 1. Check all transformed classes in patchedClasses
        for (String interName : engine.targetInternalClasses()) {
            String dotName = interName.replace('/', '.');
            byte[] bytes = patchedClassesByDotName.get(dotName);
            if (bytes == null) continue; // e.g., client-only class when running dedicated server
            classesChecked++;

            // 1a. ASM structural CheckClassAdapter check
            try {
                new ClassReader(bytes).accept(new CheckClassAdapter(new ClassWriter(0), false), 0);
            } catch (Throwable t) {
                asmErrors.add(interName + " [CheckClassAdapter]: " + t);
                continue;
            }

            ClassNode actualCn = new ClassNode();
            new ClassReader(bytes).accept(actualCn, 0);

            // 1b. Instruction-level equality check for every "replace" method
            PatchManifest.ClassPatch cp = manifest.classesByInter().get(interName);
            if (cp != null) {
                for (PatchManifest.MethodEntry me : cp.methods()) {
                    if (!"replace".equals(me.action())) continue;
                    replaceChecked++;
                    MethodNode actualMn = PatchEngine.findMethod(actualCn, me.inter(), me.descInter());
                    MethodNode forgeMn = engine.getExpectedMethodNode(interName, me.inter(), me.descInter(), me.source());
                    if (actualMn == null || forgeMn == null) {
                        insnMismatches.add(interName + "#" + me.inter() + me.descInter() + ": missing method node");
                        continue;
                    }
                    String diff = compareMethodInstructions(interName, actualMn, forgeMn);
                    if (diff == null) {
                        replaceMatched++;
                    } else {
                        insnMismatches.add(interName + "#" + me.inter() + me.descInter() + " (" + cp.moj() + "#" + me.srg() + "): " + diff);
                    }
                }
            }

            // 1c. ASM SimpleVerifier analysis + same-class field existence check
            verifyClassMethods(actualCn, hierarchy, asmErrors, fieldErrors);
        }

        // 2. Also ASM-verify all Forge-added MC classes
        for (PatchManifest.AddedClassEntry ac : manifest.addedClasses()) {
            byte[] bytes = hierarchy.loadClassBytes(ac.inter());
            if (bytes == null) {
                asmErrors.add(ac.inter() + " [AddedClass]: not loadable from classpath");
                continue;
            }
            addedClassesChecked++;
            int dollar = ac.inter().indexOf('$');
            if (dollar >= 0) {
                String host = ac.inter().substring(0, dollar);
                byte[] hostBytes = hierarchy.loadClassBytes(host);
                ClassNode hostCn = new ClassNode();
                if (hostBytes != null) new ClassReader(hostBytes).accept(hostCn, 0);
                if (hostCn.nestMembers == null || !hostCn.nestMembers.contains(ac.inter())) {
                    asmErrors.add(ac.inter() + " [NestMembers]: host " + host + " does not list it");
                }
            }
            try {
                new ClassReader(bytes).accept(new CheckClassAdapter(new ClassWriter(0), false), 0);
                ClassNode cn = new ClassNode();
                new ClassReader(bytes).accept(cn, 0);
                verifyClassMethods(cn, hierarchy, asmErrors, fieldErrors);
            } catch (Throwable t) {
                asmErrors.add(ac.inter() + " [AddedClass Check]: " + t);
            }
        }

        VerifyReport report = new VerifyReport(
                classesChecked, addedClassesChecked, replaceChecked, replaceMatched,
                insnMismatches, asmErrors, fieldErrors
        );

        if (reportOutPath != null) {
            Files.createDirectories(reportOutPath.getParent());
            JsonObject root = new JsonObject();
            root.addProperty("passed", report.passed());
            root.addProperty("elapsed_ms", System.currentTimeMillis() - t0);
            root.addProperty("classes_checked", classesChecked);
            root.addProperty("added_classes_checked", addedClassesChecked);
            root.addProperty("replace_methods_checked", replaceChecked);
            root.addProperty("replace_methods_matched", replaceMatched);
            root.addProperty("instruction_mismatch_count", insnMismatches.size());
            root.addProperty("asm_verify_error_count", asmErrors.size());
            root.addProperty("field_ref_error_count", fieldErrors.size());
            root.add("instruction_mismatches", toJsonArray(insnMismatches));
            root.add("asm_verify_errors", toJsonArray(asmErrors));
            root.add("field_ref_errors", toJsonArray(fieldErrors));
            Files.writeString(reportOutPath, new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root), StandardCharsets.UTF_8);
        }

        LOGGER.info("BytecodeVerifier finished in {}ms: classes={}, added={}, replaceMatched={}/{}, insnMismatches={}, asmErrors={}, fieldErrors={}",
                System.currentTimeMillis() - t0, classesChecked, addedClassesChecked, replaceMatched, replaceChecked,
                insnMismatches.size(), asmErrors.size(), fieldErrors.size());
        return report;
    }

    private static JsonArray toJsonArray(List<String> list) {
        JsonArray arr = new JsonArray();
        list.forEach(arr::add);
        return arr;
    }

    private static void verifyClassMethods(
            ClassNode cn, BytecodeHierarchyResolver hierarchy, List<String> asmErrors, List<String> fieldErrors
    ) {
        // Check duplicate fields or methods (would cause JVM ClassFormatError)
        Set<String> seenFields = new HashSet<>();
        for (FieldNode fn : cn.fields) {
            if (!seenFields.add(fn.name + ":" + fn.desc)) {
                asmErrors.add(cn.name + ": duplicate field " + fn.name + ":" + fn.desc);
            }
        }
        Set<String> seenMethods = new HashSet<>();
        for (MethodNode mn : cn.methods) {
            if (!seenMethods.add(mn.name + mn.desc)) {
                asmErrors.add(cn.name + ": duplicate method " + mn.name + mn.desc);
            }
        }

        // Build full set of field name:desc available on cn and its superclass chain
        Set<String> knownFields = hierarchy.collectVisibleFields(cn.name);

        for (MethodNode mn : cn.methods) {
            if ((mn.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0 || mn.instructions == null || mn.instructions.size() == 0) {
                continue;
            }
            // Same-class field reference check
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof FieldInsnNode fi && fi.owner.equals(cn.name)) {
                    String key = fi.name + ":" + fi.desc;
                    if (!knownFields.contains(key)) {
                        fieldErrors.add(cn.name + "#" + mn.name + mn.desc + " references missing field " + key);
                    }
                }
            }
            // ASM SimpleVerifier check
            try {
                HierarchyVerifier verifier = new HierarchyVerifier(cn, hierarchy);
                Analyzer<BasicValue> analyzer = new Analyzer<>(verifier);
                analyzer.analyze(cn.name, mn);
            } catch (Throwable t) {
                asmErrors.add(cn.name + "#" + mn.name + mn.desc + ": " + t.getMessage());
            }
        }
    }

    /**
     * Compares actual transformed method instructions against remapped Forge method instructions,
     * allowing ONLY safe Forge lambda renames (artynis$forge$lambda$... == lambda$...).
     */
    private static String compareMethodInstructions(String owner, MethodNode actual, MethodNode expected) {
        List<AbstractInsnNode> aList = realInstructions(actual.instructions);
        List<AbstractInsnNode> eList = realInstructions(expected.instructions);
        if (aList.size() != eList.size()) {
            return "instruction count mismatch: actual=" + aList.size() + " expected=" + eList.size();
        }
        Map<LabelNode, Integer> aLabels = labelOrdinals(actual.instructions);
        Map<LabelNode, Integer> eLabels = labelOrdinals(expected.instructions);

        for (int i = 0; i < aList.size(); i++) {
            AbstractInsnNode a = aList.get(i);
            AbstractInsnNode e = eList.get(i);
            if (a.getOpcode() != e.getOpcode()) {
                return "insn[" + i + "] opcode mismatch: actual=" + a.getOpcode() + " expected=" + e.getOpcode();
            }
            if (!insnOperandEquals(owner, a, e, aLabels, eLabels)) {
                return "insn[" + i + "] operand mismatch: actual=" + describeInsn(a) + " expected=" + describeInsn(e);
            }
        }

        // Compare try-catch blocks
        int aTc = actual.tryCatchBlocks == null ? 0 : actual.tryCatchBlocks.size();
        int eTc = expected.tryCatchBlocks == null ? 0 : expected.tryCatchBlocks.size();
        if (aTc != eTc) {
            return "tryCatchBlocks size mismatch: actual=" + aTc + " expected=" + eTc;
        }
        for (int i = 0; i < aTc; i++) {
            TryCatchBlockNode at = actual.tryCatchBlocks.get(i);
            TryCatchBlockNode et = expected.tryCatchBlocks.get(i);
            if (!Objects.equals(at.type, et.type)) {
                return "tryCatch[" + i + "] type mismatch: " + at.type + " vs " + et.type;
            }
        }
        return null;
    }

    private static List<AbstractInsnNode> realInstructions(InsnList list) {
        List<AbstractInsnNode> out = new ArrayList<>();
        if (list == null) return out;
        for (AbstractInsnNode n = list.getFirst(); n != null; n = n.getNext()) {
            if (n.getOpcode() >= 0) out.add(n);
        }
        return out;
    }

    private static Map<LabelNode, Integer> labelOrdinals(InsnList list) {
        Map<LabelNode, Integer> map = new IdentityHashMap<>();
        int idx = 0;
        if (list == null) return map;
        for (AbstractInsnNode n = list.getFirst(); n != null; n = n.getNext()) {
            if (n instanceof LabelNode ln) map.put(ln, idx);
            else if (n.getOpcode() >= 0) idx++;
        }
        return map;
    }

    private static boolean isAllowedLambdaRename(String owner, String refOwner, String actualName, String expectedName) {
        if (Objects.equals(actualName, expectedName)) return true;
        if (owner.equals(refOwner) && actualName.startsWith(PatchEngine.LAMBDA_PREFIX)) {
            String stripped = actualName.substring(PatchEngine.LAMBDA_PREFIX.length());
            return stripped.equals(expectedName)
                    && (expectedName.startsWith("lambda$") || expectedName.startsWith("access$") || expectedName.startsWith("method_"));
        }
        return false;
    }

    private static boolean insnOperandEquals(
            String owner, AbstractInsnNode a, AbstractInsnNode e,
            Map<LabelNode, Integer> aLabels, Map<LabelNode, Integer> eLabels
    ) {
        if (a.getType() != e.getType()) return false;
        return switch (a.getType()) {
            case AbstractInsnNode.INSN -> true;
            case AbstractInsnNode.INT_INSN -> ((IntInsnNode) a).operand == ((IntInsnNode) e).operand;
            case AbstractInsnNode.VAR_INSN -> ((VarInsnNode) a).var == ((VarInsnNode) e).var;
            case AbstractInsnNode.TYPE_INSN -> Objects.equals(((TypeInsnNode) a).desc, ((TypeInsnNode) e).desc);
            case AbstractInsnNode.FIELD_INSN -> {
                FieldInsnNode fa = (FieldInsnNode) a, fe = (FieldInsnNode) e;
                yield Objects.equals(fa.owner, fe.owner) && Objects.equals(fa.name, fe.name) && Objects.equals(fa.desc, fe.desc);
            }
            case AbstractInsnNode.METHOD_INSN -> {
                MethodInsnNode ma = (MethodInsnNode) a, me = (MethodInsnNode) e;
                yield Objects.equals(ma.owner, me.owner)
                        && isAllowedLambdaRename(owner, ma.owner, ma.name, me.name)
                        && Objects.equals(ma.desc, me.desc)
                        && ma.itf == me.itf;
            }
            case AbstractInsnNode.INVOKE_DYNAMIC_INSN -> {
                InvokeDynamicInsnNode ia = (InvokeDynamicInsnNode) a, ie = (InvokeDynamicInsnNode) e;
                if (!Objects.equals(ia.name, ie.name) || !Objects.equals(ia.desc, ie.desc) || !Objects.equals(ia.bsm, ie.bsm)) {
                    yield false;
                }
                if (ia.bsmArgs.length != ie.bsmArgs.length) yield false;
                for (int i = 0; i < ia.bsmArgs.length; i++) {
                    Object oa = ia.bsmArgs[i], oe = ie.bsmArgs[i];
                    if (oa instanceof Handle ha && oe instanceof Handle he) {
                        if (ha.getTag() != he.getTag() || !Objects.equals(ha.getOwner(), he.getOwner())
                                || !Objects.equals(ha.getDesc(), he.getDesc()) || ha.isInterface() != he.isInterface()
                                || !isAllowedLambdaRename(owner, ha.getOwner(), ha.getName(), he.getName())) {
                            yield false;
                        }
                    } else if (!Objects.equals(oa, oe)) {
                        yield false;
                    }
                }
                yield true;
            }
            case AbstractInsnNode.JUMP_INSN ->
                    Objects.equals(aLabels.get(((JumpInsnNode) a).label), eLabels.get(((JumpInsnNode) e).label));
            case AbstractInsnNode.LDC_INSN -> Objects.equals(((LdcInsnNode) a).cst, ((LdcInsnNode) e).cst);
            case AbstractInsnNode.IINC_INSN -> {
                IincInsnNode ia = (IincInsnNode) a, ie = (IincInsnNode) e;
                yield ia.var == ie.var && ia.incr == ie.incr;
            }
            case AbstractInsnNode.TABLESWITCH_INSN -> {
                TableSwitchInsnNode ta = (TableSwitchInsnNode) a, te = (TableSwitchInsnNode) e;
                if (ta.min != te.min || ta.max != te.max
                        || !Objects.equals(aLabels.get(ta.dflt), eLabels.get(te.dflt))
                        || ta.labels.size() != te.labels.size()) yield false;
                for (int i = 0; i < ta.labels.size(); i++) {
                    if (!Objects.equals(aLabels.get(ta.labels.get(i)), eLabels.get(te.labels.get(i)))) yield false;
                }
                yield true;
            }
            case AbstractInsnNode.LOOKUPSWITCH_INSN -> {
                LookupSwitchInsnNode la = (LookupSwitchInsnNode) a, le = (LookupSwitchInsnNode) e;
                if (!Objects.equals(la.keys, le.keys)
                        || !Objects.equals(aLabels.get(la.dflt), eLabels.get(le.dflt))
                        || la.labels.size() != le.labels.size()) yield false;
                for (int i = 0; i < la.labels.size(); i++) {
                    if (!Objects.equals(aLabels.get(la.labels.get(i)), eLabels.get(le.labels.get(i)))) yield false;
                }
                yield true;
            }
            case AbstractInsnNode.MULTIANEWARRAY_INSN -> {
                MultiANewArrayInsnNode ma = (MultiANewArrayInsnNode) a, me = (MultiANewArrayInsnNode) e;
                yield Objects.equals(ma.desc, me.desc) && ma.dims == me.dims;
            }
            default -> true;
        };
    }

    private static String describeInsn(AbstractInsnNode n) {
        if (n instanceof MethodInsnNode m) return "METHOD(" + m.getOpcode() + " " + m.owner + "#" + m.name + m.desc + ")";
        if (n instanceof FieldInsnNode f) return "FIELD(" + f.getOpcode() + " " + f.owner + "." + f.name + ":" + f.desc + ")";
        if (n instanceof InvokeDynamicInsnNode i) return "INDY(" + i.name + i.desc + " " + Arrays.toString(i.bsmArgs) + ")";
        if (n instanceof TypeInsnNode t) return "TYPE(" + t.getOpcode() + " " + t.desc + ")";
        return n.getClass().getSimpleName() + "(" + n.getOpcode() + ")";
    }

    // ==================== PURE-BYTECODE CLASS HIERARCHY SIMPLEVERIFIER ====================

    private static final class BytecodeHierarchyResolver {
        record ClassMeta(String name, String superName, List<String> interfaces, boolean isInterface, Set<String> fields) {}

        private final Map<String, byte[]> patchedByDot;
        private final ClassLoader cl;
        private final Map<String, Optional<ClassMeta>> cache = new HashMap<>();

        BytecodeHierarchyResolver(Map<String, byte[]> patchedByDot, ClassLoader cl) {
            this.patchedByDot = patchedByDot;
            this.cl = cl;
        }

        byte[] loadClassBytes(String internalName) {
            String dot = internalName.replace('/', '.');
            byte[] patched = patchedByDot.get(dot);
            if (patched != null) return patched;
            String res = internalName + ".class";
            try (InputStream is = cl.getResourceAsStream(res)) {
                if (is != null) return is.readAllBytes();
            } catch (IOException e) {
                LOGGER.debug("Failed to load {} from classloader {}: {}", res, cl, e.toString());
            }
            try (InputStream is = ClassLoader.getSystemResourceAsStream(res)) {
                if (is != null) return is.readAllBytes();
            } catch (IOException e) {
                LOGGER.debug("Failed to load {} from system classloader: {}", res, e.toString());
            }
            return null;
        }

        ClassMeta getMeta(String internalName) {
            if (internalName == null) return null;
            return cache.computeIfAbsent(internalName, name -> {
                byte[] bytes = loadClassBytes(name);
                if (bytes == null) return Optional.empty();
                ClassReader cr = new ClassReader(bytes);
                Set<String> fields = new HashSet<>();
                cr.accept(new ClassVisitor(Opcodes.ASM9) {
                    @Override
                    public FieldVisitor visitField(int access, String fname, String fdesc, String sig, Object val) {
                        fields.add(fname + ":" + fdesc);
                        return null;
                    }
                }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                List<String> ifaces = cr.getInterfaces() != null ? Arrays.asList(cr.getInterfaces()) : List.of();
                return Optional.of(new ClassMeta(cr.getClassName(), cr.getSuperName(), ifaces, (cr.getAccess() & Opcodes.ACC_INTERFACE) != 0, fields));
            }).orElse(null);
        }

        boolean isInterface(String internalName) {
            ClassMeta m = getMeta(internalName);
            return m != null && m.isInterface();
        }

        String getSuperName(String internalName) {
            ClassMeta m = getMeta(internalName);
            return m != null ? m.superName() : "java/lang/Object";
        }

        boolean isAssignableFrom(String targetInternal, String sourceInternal) {
            if (targetInternal.equals(sourceInternal)) return true;
            if ("java/lang/Object".equals(targetInternal)) return true;
            Deque<String> q = new ArrayDeque<>();
            Set<String> seen = new HashSet<>();
            q.add(sourceInternal);
            while (!q.isEmpty()) {
                String cur = q.poll();
                if (!seen.add(cur)) continue;
                if (cur.equals(targetInternal)) return true;
                ClassMeta m = getMeta(cur);
                if (m == null) continue;
                if (m.superName() != null) q.add(m.superName());
                q.addAll(m.interfaces());
            }
            return false;
        }

        Set<String> collectVisibleFields(String internalName) {
            Set<String> out = new HashSet<>();
            Deque<String> q = new ArrayDeque<>();
            Set<String> seen = new HashSet<>();
            q.add(internalName);
            while (!q.isEmpty()) {
                String cur = q.poll();
                if (!seen.add(cur)) continue;
                ClassMeta m = getMeta(cur);
                if (m == null) continue;
                out.addAll(m.fields());
                if (m.superName() != null) q.add(m.superName());
                q.addAll(m.interfaces());
            }
            return out;
        }
    }

    private static final class HierarchyVerifier extends SimpleVerifier {
        private final BytecodeHierarchyResolver resolver;

        HierarchyVerifier(ClassNode cn, BytecodeHierarchyResolver resolver) {
            super(
                    Opcodes.ASM9,
                    Type.getObjectType(cn.name),
                    cn.superName != null ? Type.getObjectType(cn.superName) : null,
                    cn.interfaces != null ? cn.interfaces.stream().map(Type::getObjectType).toList() : List.of(),
                    (cn.access & Opcodes.ACC_INTERFACE) != 0
            );
            this.resolver = resolver;
        }

        @Override
        protected boolean isInterface(Type type) {
            if (type.getSort() != Type.OBJECT) return false;
            return resolver.isInterface(type.getInternalName());
        }

        @Override
        protected Type getSuperClass(Type type) {
            if (type.getSort() == Type.ARRAY) return Type.getObjectType("java/lang/Object");
            if (type.getSort() != Type.OBJECT) return null;
            String sup = resolver.getSuperName(type.getInternalName());
            return sup != null ? Type.getObjectType(sup) : null;
        }

        @Override
        protected boolean isAssignableFrom(Type type1, Type type2) {
            if (type1.equals(type2)) return true;
            if ("Ljava/lang/Object;".equals(type1.getDescriptor())) return true;
            if (type1.getSort() == Type.ARRAY && type2.getSort() == Type.ARRAY) {
                Type e1 = type1.getElementType(), e2 = type2.getElementType();
                if (type1.getDimensions() == type2.getDimensions()) {
                    if (e1.getSort() == Type.OBJECT && e2.getSort() == Type.OBJECT) {
                        return isAssignableFrom(e1, e2);
                    }
                    return e1.equals(e2);
                }
                if (type1.getDimensions() < type2.getDimensions()) {
                    return "Ljava/lang/Object;".equals(e1.getDescriptor())
                            || "Ljava/lang/Cloneable;".equals(e1.getDescriptor())
                            || "Ljava/io/Serializable;".equals(e1.getDescriptor());
                }
                return false;
            }
            if (type1.getSort() == Type.OBJECT && type2.getSort() == Type.ARRAY) {
                String n1 = type1.getInternalName();
                return "java/lang/Object".equals(n1) || "java/lang/Cloneable".equals(n1) || "java/io/Serializable".equals(n1);
            }
            if (type1.getSort() == Type.OBJECT && type2.getSort() == Type.OBJECT) {
                return resolver.isAssignableFrom(type1.getInternalName(), type2.getInternalName());
            }
            return false;
        }
    }
}
