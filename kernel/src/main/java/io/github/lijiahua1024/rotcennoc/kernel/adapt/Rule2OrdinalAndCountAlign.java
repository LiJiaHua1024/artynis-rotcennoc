package io.github.lijiahua1024.rotcennoc.kernel.adapt;

import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.*;

/**
 * Rule 2 (R2_ORDINAL_AND_COUNT_ALIGN):
 * When an @At target (INVOKE, FIELD, RETURN, STORE, LOAD, CONSTANT, NEW, JUMP) still exists in
 * Forge but its occurrence count changed or its ordinal shifted, uses BytecodeAligner anchor
 * alignment to pin/update the exact Forge ordinal(s):
 * - Explicit ordinal out-of-range or context-shifted -> update to aligned Forge ordinal.
 * - Un-indexed @At with 1 vanilla match and >1 Forge matches -> pin exact aligned Forge ordinal.
 * - Un-indexed @Inject @At("RETURN") where Forge inserted early-cancel RETURN(s) (vCount < fCount)
 *   -> expand into explicit @At(value="RETURN", ordinal=k) array matching every original vanilla RETURN.
 */
public final class Rule2OrdinalAndCountAlign {
    public static final String RULE_ID = "R2_ORDINAL_AND_COUNT_ALIGN";

    private Rule2OrdinalAndCountAlign() {}

    public static AdaptModels.RuleOutcome apply(
            ClassNode mixinCn,
            MethodNode handlerMn,
            AnnotationNode injectorAnn,
            String annType,
            BytecodeAligner aligner,
            AdaptModels.Refmap refmap,
            boolean defaultRemap
    ) {
        if ("@Overwrite".equals(annType) || "@WrapMethod".equals(annType)) {
            return null;
        }
        Boolean annRemapObj = (Boolean) AdaptModels.getAnnValue(injectorAnn, "remap");
        boolean remap = annRemapObj != null ? annRemapObj : defaultRemap;
        Map<String, AdaptModels.SliceSpec> slices = AdaptModels.parseSlices(injectorAnn, refmap, mixinCn.name, remap);

        // Handle @ModifyConstant ordinal shift / count change
        if ("@ModifyConstant".equals(annType)) {
            return adaptConstants(injectorAnn, slices, aligner, handlerMn);
        }

        List<AdaptModels.AtSpec> ats = AdaptModels.parseAts(injectorAnn, refmap, mixinCn.name, remap);
        if (ats.isEmpty()) return null;

        boolean changed = false;
        StringBuilder detail = new StringBuilder();
        List<AnnotationNode> newAtList = null;

        for (int i = 0; i < ats.size(); i++) {
            AdaptModels.AtSpec at = ats.get(i);
            if ("HEAD".equals(at.value) || "TAIL".equals(at.value)) {
                if (newAtList != null) newAtList.add(at.node);
                continue;
            }
            AdaptModels.SliceSpec sp = slices.get(at.sliceId);
            int[] vr = AdaptModels.resolveSliceRange(aligner.vanillaMn(), sp);
            int[] fr = AdaptModels.resolveSliceRange(aligner.forgeMn(), sp);
            if (vr == null || fr == null || vr[0] < 0 || fr[0] < 0) {
                if (newAtList != null) newAtList.add(at.node);
                continue;
            }
            List<Integer> vm = AdaptModels.findAtMatches(
                    aligner.vanillaMn(), at, vr[0], vr[1], annType, handlerMn, injectorAnn, aligner.vanillaFrames()
            );
            List<Integer> fm = AdaptModels.findAtMatches(
                    aligner.forgeMn(), at, fr[0], fr[1], annType, handlerMn, injectorAnn, aligner.forgeFrames()
            );
            if (vm == null || fm == null || vm.isEmpty() || fm.isEmpty()) {
                if (newAtList != null) newAtList.add(at.node);
                continue;
            }
            if (vm.size() == fm.size()) {
                if (newAtList != null) newAtList.add(at.node);
                continue;
            }

            boolean isReturn = "RETURN".equals(at.value);
            int[] mapped = aligner.alignOccurrences(vm, fm, isReturn);

            if (at.ordinal >= 0) {
                if (at.ordinal >= vm.size()) {
                    if (newAtList != null) newAtList.add(at.node);
                    continue;
                }
                int fOrd = mapped[at.ordinal];
                if (fOrd < 0 || fOrd >= fm.size()) {
                    return null;
                }
                if (fOrd != at.ordinal) {
                    AdaptModels.setAnnValue(at.node, "ordinal", fOrd);
                    changed = true;
                    append(detail, at.value + " ordinal " + at.ordinal + "->" + fOrd + " (count " + vm.size() + "->" + fm.size() + ")");
                } else {
                    // Ordinal stayed at the same index even though total count changed: pin confirmed
                    // only when context genuinely needed verification (e.g. RETURN count changed with ordinal)
                    AdaptModels.setAnnValue(at.node, "ordinal", fOrd);
                    changed = true;
                    append(detail, at.value + " ordinal=" + fOrd + " verified (count " + vm.size() + "->" + fm.size() + ")");
                }
                if (newAtList != null) newAtList.add(at.node);
            } else if (vm.size() < fm.size()) {
                // Forge added extra matches (e.g., 1->2 INVOKE, or 5->6 early-cancel RETURN)
                List<Integer> fOrds = new ArrayList<>();
                boolean allMapped = true;
                for (int vi = 0; vi < vm.size(); vi++) {
                    if (mapped[vi] < 0) {
                        allMapped = false;
                        break;
                    }
                    fOrds.add(mapped[vi]);
                }
                if (!allMapped || fOrds.isEmpty()) return null;

                if (fOrds.size() == 1) {
                    AdaptModels.setAnnValue(at.node, "ordinal", fOrds.get(0));
                    changed = true;
                    append(detail, at.value + " pinned ordinal=" + fOrds.get(0) + " (count " + vm.size() + "->" + fm.size() + ")");
                    if (newAtList != null) newAtList.add(at.node);
                } else if ("@Inject".equals(annType) || "@ModifyReturnValue".equals(annType)) {
                    // @Inject and MixinExtras @ModifyReturnValue support At[] at() — expand to exact aligned ordinals!
                    if (newAtList == null) {
                        newAtList = new ArrayList<>();
                        for (int p = 0; p < i; p++) newAtList.add(ats.get(p).node);
                    }
                    for (int fOrd : fOrds) {
                        AnnotationNode cloned = AdaptModels.cloneAnnotation(at.node);
                        AdaptModels.setAnnValue(cloned, "ordinal", fOrd);
                        newAtList.add(cloned);
                    }
                    changed = true;
                    append(detail, at.value + " expanded to ordinals=" + fOrds + " (count " + vm.size() + "->" + fm.size() + ")");
                } else {
                    // Non-@Inject single-@At injector cannot take multiple ordinals
                    return null;
                }
            } else {
                // vm.size() > fm.size() with ordinal < 0: Forge collapsed occurrences (e.g. 2->1 RETURN)
                // Cannot synthesize missing return sites; only keep untouched (handled by R3 if delegate)
                if (newAtList != null) newAtList.add(at.node);
            }
        }

        if (!changed) return null;
        if (newAtList != null) {
            AdaptModels.setAnnValue(injectorAnn, "at", newAtList);
        }
        return new AdaptModels.RuleOutcome(RULE_ID, detail.toString(), handlerMn.name, handlerMn.desc);
    }

    private static AdaptModels.RuleOutcome adaptConstants(
            AnnotationNode injectorAnn,
            Map<String, AdaptModels.SliceSpec> slices,
            BytecodeAligner aligner,
            MethodNode handlerMn
    ) {
        List<AdaptModels.ConstantSpec> cspecs = new ArrayList<>();
        Object cObj = AdaptModels.getAnnValue(injectorAnn, "constant");
        if (cObj instanceof AnnotationNode can) cspecs.add(AdaptModels.parseConstant(can));
        else if (cObj instanceof List<?> list) {
            for (Object o : list) if (o instanceof AnnotationNode can) cspecs.add(AdaptModels.parseConstant(can));
        }
        if (cspecs.isEmpty()) return null;

        boolean changed = false;
        StringBuilder detail = new StringBuilder();
        for (AdaptModels.ConstantSpec cs : cspecs) {
            AdaptModels.SliceSpec sp = slices.get(cs.sliceId);
            int[] vr = AdaptModels.resolveSliceRange(aligner.vanillaMn(), sp);
            int[] fr = AdaptModels.resolveSliceRange(aligner.forgeMn(), sp);
            if (vr == null || fr == null || vr[0] < 0 || fr[0] < 0) continue;
            List<Integer> vm = AdaptModels.findConstantMatches(aligner.vanillaMn(), cs, vr[0], vr[1]);
            List<Integer> fm = AdaptModels.findConstantMatches(aligner.forgeMn(), cs, fr[0], fr[1]);
            if (vm == null || fm == null || vm.isEmpty() || fm.isEmpty() || vm.size() == fm.size()) continue;

            int[] mapped = aligner.alignOccurrences(vm, fm, false);
            if (cs.ordinal >= 0 && cs.ordinal < vm.size()) {
                int fOrd = mapped[cs.ordinal];
                if (fOrd < 0 || fOrd >= fm.size()) return null;
                AdaptModels.setAnnValue(cs.node, "ordinal", fOrd);
                changed = true;
                append(detail, "CONSTANT ordinal " + cs.ordinal + "->" + fOrd + " (count " + vm.size() + "->" + fm.size() + ")");
            } else if (cs.ordinal < 0 && vm.size() == 1 && fm.size() > 1 && mapped[0] >= 0) {
                AdaptModels.setAnnValue(cs.node, "ordinal", mapped[0]);
                changed = true;
                append(detail, "CONSTANT pinned ordinal=" + mapped[0] + " (count 1->" + fm.size() + ")");
            }
        }
        if (!changed) return null;
        return new AdaptModels.RuleOutcome(RULE_ID, detail.toString(), handlerMn.name, handlerMn.desc);
    }

    private static void append(StringBuilder sb, String s) {
        if (!sb.isEmpty()) sb.append("; ");
        sb.append(s);
    }
}
