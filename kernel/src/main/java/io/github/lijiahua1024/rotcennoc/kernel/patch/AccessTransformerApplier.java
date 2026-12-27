package io.github.lijiahua1024.rotcennoc.kernel.patch;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Applies Forge Access Transformer rules (public/protected/default/private and +f/-f)
 * onto Intermediary ClassNodes, including INVOKESPECIAL -> INVOKEVIRTUAL conversion when
 * widening private instance methods.
 */
public final class AccessTransformerApplier {
    private AccessTransformerApplier() {}

    public static boolean apply(ClassNode cn, List<PatchManifest.AccessTransformerEntry> entries) {
        if (entries == null || entries.isEmpty()) return false;
        boolean changed = false;
        Set<String> widenedPrivateInstanceMethods = new HashSet<>();

        for (PatchManifest.AccessTransformerEntry at : entries) {
            String kind = at.memberKind();
            if ("class".equals(kind)) {
                int next = transformAccess(cn.access, at.modifier());
                if (next != cn.access) {
                    cn.access = next;
                    changed = true;
                }
                if (cn.innerClasses != null) {
                    for (InnerClassNode icn : cn.innerClasses) {
                        if (cn.name.equals(icn.name)) {
                            int nextInner = transformAccess(icn.access, at.modifier());
                            if (nextInner != icn.access) {
                                icn.access = nextInner;
                                changed = true;
                            }
                        }
                    }
                }
            } else if ("field".equals(kind)) {
                boolean wildcard = "*".equals(at.interMember());
                for (FieldNode fn : cn.fields) {
                    if (wildcard || fn.name.equals(at.interMember())) {
                        int next = transformAccess(fn.access, at.modifier());
                        if (next != fn.access) {
                            fn.access = next;
                            changed = true;
                        }
                    }
                }
            } else if ("method".equals(kind)) {
                boolean wildcard = "*".equals(at.interMember());
                for (MethodNode mn : cn.methods) {
                    boolean matches = wildcard
                            ? !"<clinit>".equals(mn.name)
                            : (mn.name.equals(at.interMember()) && mn.desc.equals(at.descInter()));
                    if (matches) {
                        boolean wasPrivate = (mn.access & Opcodes.ACC_PRIVATE) != 0;
                        boolean isStatic = (mn.access & Opcodes.ACC_STATIC) != 0;
                        int next = transformAccess(mn.access, at.modifier());
                        if (next != mn.access) {
                            mn.access = next;
                            changed = true;
                            if (wasPrivate && !isStatic && !"<init>".equals(mn.name) && (next & Opcodes.ACC_PRIVATE) == 0) {
                                widenedPrivateInstanceMethods.add(mn.name + mn.desc);
                            }
                        }
                    }
                }
            }
        }

        // Convert self-calls to newly widened non-private instance methods from INVOKESPECIAL to INVOKEVIRTUAL
        if (!widenedPrivateInstanceMethods.isEmpty()) {
            for (MethodNode mn : cn.methods) {
                if (mn.instructions == null) continue;
                for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                    if (insn instanceof MethodInsnNode min && min.getOpcode() == Opcodes.INVOKESPECIAL
                            && cn.name.equals(min.owner) && widenedPrivateInstanceMethods.contains(min.name + min.desc)) {
                        min.setOpcode(Opcodes.INVOKEVIRTUAL);
                        changed = true;
                    }
                }
            }
        }
        return changed;
    }

    static int transformAccess(int current, String modifier) {
        int finalDelta = 0; // -1 = remove final, +1 = add final, 0 = keep
        String vis = modifier;
        if (modifier.endsWith("-f")) {
            finalDelta = -1;
            vis = modifier.substring(0, modifier.length() - 2);
        } else if (modifier.endsWith("+f")) {
            finalDelta = 1;
            vis = modifier.substring(0, modifier.length() - 2);
        }

        int curRank = visibilityRank(current);
        int targetRank = switch (vis) {
            case "public" -> 3;
            case "protected" -> 2;
            case "default" -> 1;
            case "private" -> 0;
            default -> curRank;
        };

        int out = current;
        // Never narrow visibility (only widen)
        if (targetRank > curRank) {
            out &= ~(Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED | Opcodes.ACC_PRIVATE);
            if (targetRank == 3) out |= Opcodes.ACC_PUBLIC;
            else if (targetRank == 2) out |= Opcodes.ACC_PROTECTED;
            // rank 1 = package-private (no flag)
        }

        // Never narrow extensibility by adding ACC_FINAL onto a non-final vanilla class/member
        // (Forge's sole +f AT is Ingredient#toNetwork, which Fabric API's CustomIngredientImpl overrides).
        if (finalDelta < 0) {
            out &= ~Opcodes.ACC_FINAL;
        }
        return out;
    }

    private static int visibilityRank(int acc) {
        if ((acc & Opcodes.ACC_PUBLIC) != 0) return 3;
        if ((acc & Opcodes.ACC_PROTECTED) != 0) return 2;
        if ((acc & Opcodes.ACC_PRIVATE) != 0) return 0;
        return 1;
    }
}
