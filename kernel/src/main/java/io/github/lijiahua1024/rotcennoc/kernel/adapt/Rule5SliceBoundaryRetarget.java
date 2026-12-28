package io.github.lijiahua1024.rotcennoc.kernel.adapt;

import org.objectweb.asm.tree.*;

import java.util.List;
import java.util.Map;

/**
 * Rule 5 (R5_SLICE_BOUNDARY_RETARGET):
 * When a @Slice's {@code from} or {@code to} @At boundary disappears or shifts ordinal in Forge,
 * locates its replacement INVOKE/FIELD (or aligned ordinal) inside the Forge method and rewrites
 * the boundary @At with {@code remap = false}, allowing inner @At / @Constant injectors to resolve
 * cleanly (or chain into R1/R2/R4/R6).
 */
public final class Rule5SliceBoundaryRetarget {
    public static final String RULE_ID = "R5_SLICE_BOUNDARY_RETARGET";

    private Rule5SliceBoundaryRetarget() {}

    public static AdaptModels.RuleOutcome apply(
            ClassNode mixinCn,
            MethodNode handlerMn,
            AnnotationNode injectorAnn,
            String annType,
            BytecodeAligner aligner,
            AdaptModels.Refmap refmap,
            boolean defaultRemap
    ) {
        if ("@Overwrite".equals(annType) || "@WrapMethod".equals(annType)) return null;
        Boolean annRemapObj = (Boolean) AdaptModels.getAnnValue(injectorAnn, "remap");
        boolean remap = annRemapObj != null ? annRemapObj : defaultRemap;

        Map<String, AdaptModels.SliceSpec> slices = AdaptModels.parseSlices(injectorAnn, refmap, mixinCn.name, remap);
        if (slices.isEmpty()) return null;

        boolean changed = false;
        StringBuilder detail = new StringBuilder();
        int fMaxIdx = Math.max(0, aligner.forgeMn().instructions.size() - 1);
        int vMaxIdx = Math.max(0, aligner.vanillaMn().instructions.size() - 1);

        for (AdaptModels.SliceSpec sp : slices.values()) {
            if (sp.from != null) {
                String d = repairBoundary(sp.from, aligner, 0, vMaxIdx, 0, fMaxIdx, "from");
                if (d != null) {
                    changed = true;
                    if (!detail.isEmpty()) detail.append("; ");
                    detail.append(d);
                }
            }
            if (sp.to != null) {
                int vLo = 0;
                int fLo = 0;
                if (sp.from != null) {
                    List<Integer> vm = AdaptModels.findAtMatches(aligner.vanillaMn(), sp.from, 0, vMaxIdx);
                    if (vm != null && !vm.isEmpty()) {
                        vLo = vm.get(sp.from.ordinal >= 0 && sp.from.ordinal < vm.size() ? sp.from.ordinal : 0);
                    }
                    // Re-parse updated from boundary on Forge
                    AdaptModels.AtSpec updatedFrom = AdaptModels.parseAt(sp.from.node, refmap, mixinCn.name, remap);
                    List<Integer> fm = AdaptModels.findAtMatches(aligner.forgeMn(), updatedFrom, 0, fMaxIdx);
                    if (fm != null && !fm.isEmpty()) {
                        fLo = fm.get(updatedFrom.ordinal >= 0 && updatedFrom.ordinal < fm.size() ? updatedFrom.ordinal : 0);
                    }
                }
                String d = repairBoundary(sp.to, aligner, vLo, vMaxIdx, fLo, fMaxIdx, "to");
                if (d != null) {
                    changed = true;
                    if (!detail.isEmpty()) detail.append("; ");
                    detail.append(d);
                }
            }
        }

        if (!changed) return null;
        return new AdaptModels.RuleOutcome(RULE_ID, detail.toString(), handlerMn.name, handlerMn.desc);
    }

    private static String repairBoundary(
            AdaptModels.AtSpec boundary,
            BytecodeAligner aligner,
            int vLo, int vHi,
            int fLo, int fHi,
            String which
    ) {
        List<Integer> vm = AdaptModels.findAtMatches(aligner.vanillaMn(), boundary, vLo, vHi);
        List<Integer> fm = AdaptModels.findAtMatches(aligner.forgeMn(), boundary, fLo, fHi);
        if (vm == null || fm == null || vm.isEmpty()) return null;

        int vPickOrd = (boundary.ordinal >= 0 && boundary.ordinal < vm.size()) ? boundary.ordinal : 0;
        int vIdx = vm.get(vPickOrd);

        if (fm.isEmpty()) {
            // Target disappeared in Forge: retarget to same-hunk replacement
            BytecodeAligner.ReplacementCandidate cand = aligner.findReplacementInHunk(vIdx, fLo, fHi);
            if (cand == null) return null;
            AbstractInsnNode fInsn = cand.insn();
            if (fInsn instanceof MethodInsnNode m) {
                AdaptModels.setAnnValue(boundary.node, "value", "INVOKE");
                AdaptModels.setAnnValue(boundary.node, "target", AdaptModels.formatMethodTarget(m));
                AdaptModels.removeAnnValue(boundary.node, "opcode");
            } else if (fInsn instanceof FieldInsnNode f) {
                AdaptModels.setAnnValue(boundary.node, "value", "FIELD");
                AdaptModels.setAnnValue(boundary.node, "target", AdaptModels.formatFieldTarget(f));
                AdaptModels.setAnnValue(boundary.node, "opcode", f.getOpcode());
            } else {
                return null;
            }
            AdaptModels.setAnnValue(boundary.node, "ordinal", cand.ordinalInSlice());
            AdaptModels.setAnnValue(boundary.node, "remap", Boolean.FALSE);
            return "slice." + which + " " + boundary.target + " -> " + AdaptModels.getAnnValue(boundary.node, "target")
                    + " [ordinal=" + cand.ordinalInSlice() + "]";
        }

        if (boundary.ordinal >= 0 && boundary.ordinal >= fm.size()) {
            int[] mapped = aligner.alignOccurrences(vm, fm, "RETURN".equals(boundary.value));
            int fOrd = mapped[vPickOrd];
            if (fOrd < 0 || fOrd >= fm.size()) return null;
            AdaptModels.setAnnValue(boundary.node, "ordinal", fOrd);
            return "slice." + which + " ordinal " + boundary.ordinal + "->" + fOrd;
        }
        return null;
    }
}
