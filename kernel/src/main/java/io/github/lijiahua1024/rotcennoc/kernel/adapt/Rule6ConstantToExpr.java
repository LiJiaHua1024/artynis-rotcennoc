package io.github.lijiahua1024.rotcennoc.kernel.adapt;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

import java.util.*;

/**
 * Rule 6 (R6_CONSTANT_TO_FIELD_OR_CALL):
 * When a vanilla hardcoded constant targeted by {@code @ModifyConstant} disappears because Forge
 * replaced it with a static/instance field read or getter call of the exact same type in the same
 * diff hunk (e.g. {@code 3 -> ShapedRecipe.MAX_WIDTH}, {@code 5.0D -> player.getBlockReach()}),
 * converts the injector into MixinExtras {@code @ModifyExpressionValue} targeting that FIELD or
 * INVOKE instruction, annotating any trailing target method parameters with {@code @Local(index=...)}.
 */
public final class Rule6ConstantToExpr {
    public static final String RULE_ID = "R6_CONSTANT_TO_FIELD_OR_CALL";

    private Rule6ConstantToExpr() {}

    public static AdaptModels.RuleOutcome apply(
            ClassNode mixinCn,
            MethodNode handlerMn,
            AnnotationNode injectorAnn,
            String annType,
            BytecodeAligner aligner,
            AdaptModels.Refmap refmap,
            boolean defaultRemap,
            boolean mixinExtrasAvailable
    ) {
        if (!mixinExtrasAvailable || !"@ModifyConstant".equals(annType)) return null;

        Boolean annRemapObj = (Boolean) AdaptModels.getAnnValue(injectorAnn, "remap");
        boolean remap = annRemapObj != null ? annRemapObj : defaultRemap;

        Map<String, AdaptModels.SliceSpec> slices = AdaptModels.parseSlices(injectorAnn, refmap, mixinCn.name, remap);
        List<AdaptModels.ConstantSpec> cspecs = new ArrayList<>();
        Object cObj = AdaptModels.getAnnValue(injectorAnn, "constant");
        if (cObj instanceof AnnotationNode can) cspecs.add(AdaptModels.parseConstant(can));
        else if (cObj instanceof List<?> list) {
            for (Object o : list) if (o instanceof AnnotationNode can) cspecs.add(AdaptModels.parseConstant(can));
        }
        if (cspecs.isEmpty()) return null;

        List<AnnotationNode> newAtNodes = new ArrayList<>();
        StringBuilder detail = new StringBuilder();
        boolean anyConverted = false;

        for (AdaptModels.ConstantSpec cs : cspecs) {
            // Do not rewrite branch-folding expandZeroConditions (hooks IFLE/IFGE jump, not value push)
            if (!cs.expandZeroConditions.isEmpty()) return null;
            String constDesc = cs.typeDescriptor();
            if (constDesc == null) return null;

            AdaptModels.SliceSpec sp = slices.get(cs.sliceId);
            int[] vr = AdaptModels.resolveSliceRange(aligner.vanillaMn(), sp);
            int[] fr = AdaptModels.resolveSliceRange(aligner.forgeMn(), sp);
            if (vr == null || fr == null || vr[0] < 0 || fr[0] < 0) return null;

            List<Integer> vm = AdaptModels.findConstantMatches(aligner.vanillaMn(), cs, vr[0], vr[1]);
            List<Integer> fm = AdaptModels.findConstantMatches(aligner.forgeMn(), cs, fr[0], fr[1]);
            if (vm == null || fm == null || vm.isEmpty()) return null;

            if (!fm.isEmpty()) {
                // Constant still present (not a disappeared constant)
                return null;
            }

            List<Integer> pickedVanilla = new ArrayList<>();
            if (cs.ordinal >= 0 && cs.ordinal < vm.size()) {
                pickedVanilla.add(vm.get(cs.ordinal));
            } else {
                pickedVanilla.addAll(vm);
            }

            for (int vIdx : pickedVanilla) {
                BytecodeAligner.ReplacementCandidate cand = aligner.findConstantReplacementInHunk(vIdx, constDesc, fr[0], fr[1]);
                if (cand == null) return null;

                AnnotationNode atNode = new AnnotationNode(Opcodes.ASM9, AdaptModels.AT_DESC);
                if (cand.insn() instanceof FieldInsnNode ff) {
                    AdaptModels.setAnnValue(atNode, "value", "FIELD");
                    AdaptModels.setAnnValue(atNode, "target", AdaptModels.formatFieldTarget(ff));
                    AdaptModels.setAnnValue(atNode, "opcode", ff.getOpcode());
                } else if (cand.insn() instanceof MethodInsnNode fmInsn) {
                    AdaptModels.setAnnValue(atNode, "value", "INVOKE");
                    AdaptModels.setAnnValue(atNode, "target", AdaptModels.formatMethodTarget(fmInsn));
                } else {
                    return null;
                }
                AdaptModels.setAnnValue(atNode, "ordinal", cand.ordinalInSlice());
                AdaptModels.setAnnValue(atNode, "remap", Boolean.FALSE);
                if (cs.sliceId != null && !cs.sliceId.isEmpty()) {
                    AdaptModels.setAnnValue(atNode, "slice", cs.sliceId);
                }
                newAtNodes.add(atNode);
                anyConverted = true;
                if (!detail.isEmpty()) detail.append("; ");
                detail.append("const(").append(constDesc).append(") -> ")
                        .append(AdaptModels.getAnnValue(atNode, "value")).append(" ")
                        .append(AdaptModels.getAnnValue(atNode, "target"))
                        .append(" [ordinal=").append(cand.ordinalInSlice()).append("]");
            }
        }

        if (!anyConverted || newAtNodes.isEmpty()) return null;

        // Verify handler signature compatibility with @ModifyExpressionValue:
        // First param must match return type; any trailing target method params must be annotated with @Local(index=slot)
        Type[] hArgs = Type.getArgumentTypes(handlerMn.desc);
        Type hRet = Type.getReturnType(handlerMn.desc);
        if (hArgs.length < 1 || !hArgs[0].equals(hRet)) return null;

        if (hArgs.length > 1) {
            Type[] tParams = Type.getArgumentTypes(aligner.vanillaMn().desc);
            int[] tSlots = new int[tParams.length];
            int slot = ((aligner.vanillaMn().access & Opcodes.ACC_STATIC) != 0) ? 0 : 1;
            for (int i = 0; i < tParams.length; i++) {
                tSlots[i] = slot;
                slot += tParams[i].getSize();
            }

            // Ensure every un-annotated trailing parameter matches the target method's parameter list in order
            List<Integer> unannotatedTrailing = new ArrayList<>();
            for (int p = 1; p < hArgs.length; p++) {
                if (!hasSugarParamAnn(handlerMn, p)) {
                    unannotatedTrailing.add(p);
                }
            }
            if (!unannotatedTrailing.isEmpty()) {
                if (unannotatedTrailing.size() != tParams.length) return null;
                for (int i = 0; i < tParams.length; i++) {
                    if (!hArgs[unannotatedTrailing.get(i)].equals(tParams[i])) return null;
                }
                // Annotate those trailing target params with @Local(index = paramSlot) for MixinExtras
                if (handlerMn.visibleParameterAnnotations == null) {
                    @SuppressWarnings("unchecked")
                    List<AnnotationNode>[] vis = new List[hArgs.length];
                    handlerMn.visibleParameterAnnotations = vis;
                    handlerMn.visibleAnnotableParameterCount = hArgs.length;
                }
                for (int i = 0; i < tParams.length; i++) {
                    int pIdx = unannotatedTrailing.get(i);
                    if (handlerMn.visibleParameterAnnotations[pIdx] == null) {
                        handlerMn.visibleParameterAnnotations[pIdx] = new ArrayList<>();
                    }
                    AnnotationNode localAnn = new AnnotationNode(Opcodes.ASM9, AdaptModels.ME_LOCAL_DESC);
                    AdaptModels.setAnnValue(localAnn, "index", tSlots[i]);
                    handlerMn.visibleParameterAnnotations[pIdx].add(localAnn);
                }
            }
        }

        // Build replacement @ModifyExpressionValue annotation
        AnnotationNode mev = new AnnotationNode(Opcodes.ASM9, AdaptModels.ME_MODIFY_EXPR_DESC);
        // Resolve method and slice to Intermediary first
        AnnotationNode clonedOrig = AdaptModels.cloneAnnotation(injectorAnn);
        BridgeEmitter.resolveAllToIntermediaryAndDisableRemap(clonedOrig, refmap, mixinCn.name, defaultRemap);

        Object mVal = AdaptModels.getAnnValue(clonedOrig, "method");
        if (mVal instanceof String s) {
            AdaptModels.setAnnValue(mev, "method", Collections.singletonList(s));
        } else if (mVal instanceof List<?> l) {
            AdaptModels.setAnnValue(mev, "method", new ArrayList<>(l));
        }
        Object sliceVal = AdaptModels.getAnnValue(clonedOrig, "slice");
        if (sliceVal instanceof AnnotationNode san) {
            AdaptModels.setAnnValue(mev, "slice", Collections.singletonList(san));
        } else if (sliceVal instanceof List<?> l) {
            AdaptModels.setAnnValue(mev, "slice", new ArrayList<>(l));
        }
        for (String keepKey : new String[]{"require", "expect", "allow"}) {
            Object kv = AdaptModels.getAnnValue(clonedOrig, keepKey);
            if (kv != null) AdaptModels.setAnnValue(mev, keepKey, kv);
        }
        AdaptModels.setAnnValue(mev, "at", newAtNodes);
        AdaptModels.setAnnValue(mev, "remap", Boolean.FALSE);

        AdaptModels.removeAnnotation(handlerMn, injectorAnn);
        AdaptModels.addAnnotation(handlerMn, mev, true);

        return new AdaptModels.RuleOutcome(RULE_ID, detail.toString(), handlerMn.name, handlerMn.desc);
    }

    private static boolean hasSugarParamAnn(MethodNode mn, int paramIdx) {
        if (mn.visibleParameterAnnotations != null && paramIdx < mn.visibleParameterAnnotations.length
                && mn.visibleParameterAnnotations[paramIdx] != null) {
            for (AnnotationNode an : mn.visibleParameterAnnotations[paramIdx]) {
                if (an.desc != null && an.desc.contains("/mixinextras/sugar/")) return true;
            }
        }
        if (mn.invisibleParameterAnnotations != null && paramIdx < mn.invisibleParameterAnnotations.length
                && mn.invisibleParameterAnnotations[paramIdx] != null) {
            for (AnnotationNode an : mn.invisibleParameterAnnotations[paramIdx]) {
                if (an.desc != null && an.desc.contains("/mixinextras/sugar/")) return true;
            }
        }
        return false;
    }
}
