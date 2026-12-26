package io.github.lijiahua1024.rotcennoc.kernel.patch;

import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Core bytecode patch engine applying Forge 47.4.32 changes onto Fabric vanilla Intermediary classes
 * strictly according to patches/manifest.json and patches/conflicts.json (D7, D8, D16).
 */
public final class PatchEngine {
    public static final Logger LOGGER = LoggerFactory.getLogger("artynis-patch-engine");
    public static final String LAMBDA_PREFIX = "artynis$forge$";

    private final PatchManifest manifest;
    private final SrgToIntermediaryMapper mapper;
    private final Remapper remapper;
    private final Map<String, ClassNode> remappedForgeClasses = new HashMap<>();

    public PatchEngine(PatchManifest manifest, SrgToIntermediaryMapper mapper, Remapper remapper) throws IOException {
        this.manifest = manifest;
        this.mapper = mapper;
        this.remapper = remapper;
        loadRemappedForgeClasses();
    }

    private void loadRemappedForgeClasses() throws IOException {
        long t0 = System.currentTimeMillis();
        Set<String> neededMoj = new LinkedHashSet<>();
        for (PatchManifest.ClassPatch cp : manifest.classesByInter().values()) {
            neededMoj.add(cp.moj());
        }
        try (ZipFile zf = new ZipFile(KernelConfig.forgeClientJar().toFile())) {
            for (String moj : neededMoj) {
                ZipEntry ze = zf.getEntry(moj + ".class");
                if (ze == null) {
                    throw new IllegalStateException("Missing Forge patched class in jar: " + moj);
                }
                byte[] raw;
                try (InputStream is = zf.getInputStream(ze)) {
                    raw = is.readAllBytes();
                }
                ClassNode remapped = mapper.remapClassToNode(raw, remapper);
                remappedForgeClasses.put(remapped.name, remapped);
            }
        }
        LOGGER.info("Loaded and remapped {} Forge patched classes in {}ms",
                remappedForgeClasses.size(), System.currentTimeMillis() - t0);
    }

    public PatchManifest manifest() { return manifest; }
    public SrgToIntermediaryMapper mapper() { return mapper; }
    public Remapper remapper() { return remapper; }
    public ClassNode getRemappedForgeClass(String interInternalName) { return remappedForgeClasses.get(interInternalName); }

    public Set<String> targetInternalClasses() {
        return manifest.allTargetInterClasses();
    }

    /**
     * Transforms the given vanilla Intermediary ClassNode in-place according to manifest.json.
     * Returns true if any modification was made.
     */
    public boolean transformClassNode(ClassNode target) {
        boolean changed = false;
        String interName = target.name;
        PatchManifest.ClassPatch cp = manifest.classesByInter().get(interName);

        if (cp != null) {
            ClassNode forge = remappedForgeClasses.get(interName);
            if (forge == null) {
                throw new IllegalStateException("Missing remapped Forge ClassNode for " + interName);
            }

            // 1. Class-level access widening (never narrow)
            if (cp.forgeAccess() != null) {
                int merged = mergeClassAccess(target.access, cp.forgeAccess());
                if (merged != target.access) {
                    target.access = merged;
                    changed = true;
                }
            }

            // 2. Superclass change (5 CapabilityProvider / PartEntity classes)
            if (cp.superChange() != null && "replace".equals(cp.superChange().action())) {
                target.superName = forge.superName;
                if (forge.signature != null) {
                    target.signature = forge.signature;
                }
                changed = true;
            } else if (cp.copySignature() && forge.signature != null && !hasConflictingChangedField(cp)) {
                target.signature = forge.signature;
                changed = true;
            }

            // 3. Added interfaces (preserve all vanilla interfaces)
            for (PatchManifest.InterfaceEntry ie : cp.addedInterfaces()) {
                if ("add".equals(ie.action())) {
                    if (target.interfaces == null) target.interfaces = new ArrayList<>();
                    if (!target.interfaces.contains(ie.inter())) {
                        target.interfaces.add(ie.inter());
                        changed = true;
                    }
                }
            }

            // 4. Merge InnerClasses metadata from Forge so newly referenced inner classes stay valid
            if (forge.innerClasses != null && !forge.innerClasses.isEmpty()) {
                if (target.innerClasses == null) target.innerClasses = new ArrayList<>();
                Set<String> existingInners = new HashSet<>();
                for (InnerClassNode icn : target.innerClasses) existingInners.add(icn.name);
                for (InnerClassNode ficn : forge.innerClasses) {
                    if (existingInners.add(ficn.name)) {
                        target.innerClasses.add(new InnerClassNode(ficn.name, ficn.outerName, ficn.innerName, ficn.access));
                        changed = true;
                    }
                }
            }

            // 5. Added fields
            for (PatchManifest.FieldEntry fe : cp.addedFields()) {
                if (!"add".equals(fe.action())) continue;
                FieldNode forgeField = findField(forge, fe.inter(), fe.forgeDescInter());
                if (forgeField == null) {
                    throw new IllegalStateException("Missing added field in Forge class " + interName + ": " + fe.inter() + ":" + fe.forgeDescInter());
                }
                if (findField(target, fe.inter(), fe.forgeDescInter()) == null) {
                    target.fields.add(cloneField(forgeField));
                    changed = true;
                }
            }

            // 6. Changed-descriptor fields (only when action == "replace")
            boolean anyFieldDescReplaced = false;
            for (PatchManifest.FieldEntry fe : cp.changedFields()) {
                if (!"replace".equals(fe.action())) continue;
                FieldNode forgeField = findField(forge, fe.inter(), fe.forgeDescInter());
                if (forgeField == null) {
                    throw new IllegalStateException("Missing changed field in Forge class " + interName + ": " + fe.inter() + ":" + fe.forgeDescInter());
                }
                boolean replaced = false;
                for (int i = 0; i < target.fields.size(); i++) {
                    FieldNode existing = target.fields.get(i);
                    if (existing.name.equals(fe.inter())) {
                        target.fields.set(i, cloneField(forgeField));
                        replaced = true;
                        break;
                    }
                }
                if (!replaced) {
                    target.fields.add(cloneField(forgeField));
                }
                anyFieldDescReplaced = true;
                changed = true;
            }

            // 7. Remove superseded vanilla methods that referenced an old replaced field descriptor
            if (anyFieldDescReplaced && !cp.supersededVanillaMethods().isEmpty()) {
                Set<String> toRemove = new HashSet<>(cp.supersededVanillaMethods());
                if (target.methods.removeIf(mn -> toRemove.contains(mn.name + mn.desc))) {
                    changed = true;
                }
            }

            // 8. Methods: apply "replace" and "add"; keep "conflict" strictly vanilla
            for (PatchManifest.MethodEntry me : cp.methods()) {
                String action = me.action();
                if ("conflict".equals(action)) {
                    continue;
                }
                if ("replace".equals(action) || "add".equals(action)) {
                    replaceOrAddMethod(target, forge, me.inter(), me.descInter(), "replace".equals(action));
                    changed = true;
                } else {
                    throw new IllegalStateException("Unknown manifest action '" + action + "' on " + interName + "#" + me.inter() + me.descInter());
                }
            }
        }

        // 9. Apply Forge Access Transformer rules for this class
        List<PatchManifest.AccessTransformerEntry> ats = manifest.atsByInterClass().get(interName);
        if (ats != null && !ats.isEmpty()) {
            if (AccessTransformerApplier.apply(target, ats)) {
                changed = true;
            }
        }

        return changed;
    }

    private static boolean hasConflictingChangedField(PatchManifest.ClassPatch cp) {
        for (PatchManifest.FieldEntry fe : cp.changedFields()) {
            if ("conflict".equals(fe.action())) return true;
        }
        return false;
    }

    private static int mergeClassAccess(int vanillaAccess, int forgeAccess) {
        int out = vanillaAccess;
        // Widen visibility if Forge widened it
        if ((forgeAccess & Opcodes.ACC_PUBLIC) != 0) {
            out = (out & ~(Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED)) | Opcodes.ACC_PUBLIC;
        } else if ((forgeAccess & Opcodes.ACC_PROTECTED) != 0 && (out & Opcodes.ACC_PUBLIC) == 0) {
            out = (out & ~Opcodes.ACC_PRIVATE) | Opcodes.ACC_PROTECTED;
        }
        // Remove final if Forge removed final
        if ((forgeAccess & Opcodes.ACC_FINAL) == 0 && (out & Opcodes.ACC_FINAL) != 0) {
            out &= ~Opcodes.ACC_FINAL;
        }
        return out;
    }

    private static FieldNode findField(ClassNode cn, String name, String desc) {
        for (FieldNode fn : cn.fields) {
            if (fn.name.equals(name) && fn.desc.equals(desc)) return fn;
        }
        return null;
    }

    private static FieldNode cloneField(FieldNode src) {
        FieldNode copy = new FieldNode(Opcodes.ASM9, src.access, src.name, src.desc, src.signature, src.value);
        if (src.visibleAnnotations != null) {
            copy.visibleAnnotations = new ArrayList<>(src.visibleAnnotations);
        }
        if (src.invisibleAnnotations != null) {
            copy.invisibleAnnotations = new ArrayList<>(src.invisibleAnnotations);
        }
        if (src.visibleTypeAnnotations != null) {
            copy.visibleTypeAnnotations = new ArrayList<>(src.visibleTypeAnnotations);
        }
        if (src.invisibleTypeAnnotations != null) {
            copy.invisibleTypeAnnotations = new ArrayList<>(src.invisibleTypeAnnotations);
        }
        if (src.attrs != null) {
            copy.attrs = new ArrayList<>(src.attrs);
        }
        return copy;
    }

    public static MethodNode findMethod(ClassNode cn, String name, String desc) {
        for (MethodNode mn : cn.methods) {
            if (mn.name.equals(name) && mn.desc.equals(desc)) return mn;
        }
        return null;
    }

    private static MethodNode cloneMethod(MethodNode src, String newName) {
        MethodNode copy = new MethodNode(Opcodes.ASM9, src.access, newName, src.desc, src.signature,
                src.exceptions != null ? src.exceptions.toArray(new String[0]) : null);
        src.accept(copy);
        return copy;
    }

    /**
     * Replaces (or adds) a method from Forge onto target, recursively copying and safely renaming
     * any class-local Forge lambdas or missing synthetic helpers referenced by its bytecode.
     */
    private static void replaceOrAddMethod(ClassNode target, ClassNode forge, String name, String desc, boolean mustReplaceExisting) {
        MethodNode src = findMethod(forge, name, desc);
        if (src == null) {
            throw new IllegalStateException("Method not found in Forge class " + forge.name + ": " + name + desc);
        }
        MethodNode copy = cloneMethod(src, src.name);

        // Recursively carry over Forge-local lambdas and missing synthetic helpers
        Deque<MethodNode> worklist = new ArrayDeque<>();
        worklist.add(copy);
        Set<String> processedHelpers = new HashSet<>();

        while (!worklist.isEmpty()) {
            MethodNode current = worklist.poll();
            if (current.instructions == null) continue;
            for (AbstractInsnNode insn = current.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof InvokeDynamicInsnNode indy && indy.bsmArgs != null) {
                    for (int i = 0; i < indy.bsmArgs.length; i++) {
                        if (indy.bsmArgs[i] instanceof Handle h && h.getOwner().equals(forge.name)) {
                            String rewritten = ensureHelperPresent(target, forge, h.getName(), h.getDesc(), worklist, processedHelpers);
                            if (rewritten != null && !rewritten.equals(h.getName())) {
                                indy.bsmArgs[i] = new Handle(h.getTag(), h.getOwner(), rewritten, h.getDesc(), h.isInterface());
                            }
                        }
                    }
                } else if (insn instanceof MethodInsnNode min && min.owner.equals(forge.name)) {
                    String rewritten = ensureHelperPresent(target, forge, min.name, min.desc, worklist, processedHelpers);
                    if (rewritten != null && !rewritten.equals(min.name)) {
                        min.name = rewritten;
                    }
                }
            }
        }

        for (int i = 0; i < target.methods.size(); i++) {
            MethodNode existing = target.methods.get(i);
            if (existing.name.equals(name) && existing.desc.equals(desc)) {
                target.methods.set(i, copy);
                return;
            }
        }
        if (mustReplaceExisting) {
            LOGGER.warn("Method marked 'replace' was not present on target {}, adding instead: {}{}", target.name, name, desc);
        }
        target.methods.add(copy);
    }

    private static String ensureHelperPresent(
            ClassNode target, ClassNode forge, String refName, String refDesc,
            Deque<MethodNode> worklist, Set<String> processedHelpers
    ) {
        if ("<init>".equals(refName) || "<clinit>".equals(refName)) return refName;
        boolean isLambda = refName.startsWith("lambda$");
        boolean isSyntheticAccess = refName.startsWith("access$");
        boolean missingInTarget = findMethod(target, refName, refDesc) == null;

        if (!isLambda && !missingInTarget) {
            return refName;
        }
        MethodNode helperSrc = findMethod(forge, refName, refDesc);
        if (helperSrc == null) {
            return refName; // Inherited method from superclass/interface
        }

        String safeName = (isLambda || (isSyntheticAccess && !missingInTarget)) ? (LAMBDA_PREFIX + refName) : refName;
        String key = safeName + refDesc;
        if (processedHelpers.add(key) && findMethod(target, safeName, refDesc) == null) {
            MethodNode helperCopy = cloneMethod(helperSrc, safeName);
            target.methods.add(helperCopy);
            worklist.add(helperCopy);
        }
        return safeName;
    }
}
