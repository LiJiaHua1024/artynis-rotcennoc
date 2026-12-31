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
        Set<Integer> usedForgeInsns = new HashSet<>();
        StringBuilder detail = new StringBuilder();
        boolean anyConverted = false;
        int commonConvOp = -1; // -1 = unset, 0 = exact type match, Opcodes.D2F / Opcodes.F2D = bridged conversion
        int totalVanillaPicked = 0;

        // Fast structural subcase: single disappeared String constant replaced by dynamic string
        // concatenation (INVOKEDYNAMIC makeConcatWithConstants / StringBuilder#toString) feeding
        // directly into a unique String argument of a downstream call -> convert to @ModifyArg!
        if (cspecs.size() == 1 && "Ljava/lang/String;".equals(cspecs.get(0).typeDescriptor())
                && cspecs.get(0).expandZeroConditions.isEmpty()) {
            AdaptModels.RuleOutcome strArgOut = tryConvertStringConcatToModifyArg(
                    mixinCn, handlerMn, injectorAnn, cspecs.get(0), slices, aligner, refmap, defaultRemap
            );
            if (strArgOut != null) {
                return strArgOut;
            }
        }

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
                totalVanillaPicked++;
                BytecodeAligner.ReplacementCandidate cand = aligner.findConstantReplacementInHunk(vIdx, constDesc, fr[0], fr[1]);
                if (cand == null) return null;
                if (commonConvOp == -1) {
                    commonConvOp = cand.conversionOpcode();
                } else if (commonConvOp != cand.conversionOpcode()) {
                    return null;
                }
                // Deduplicate when multiple vanilla constants collapsed onto a single Forge getter
                // (e.g. creative?5.0F:4.5F -> single player.getBlockReach(), or 4x 5.0D -> 1x getAttributeValue).
                if (!usedForgeInsns.add(cand.fRawIdx())) {
                    continue;
                }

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
                if (cand.totalInSlice() > 1 || cs.ordinal >= 0) {
                    AdaptModels.setAnnValue(atNode, "ordinal", cand.ordinalInSlice());
                }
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
                if (cand.conversionOpcode() != 0) {
                    detail.append(" (conv=").append(cand.conversionOpcode() == Opcodes.D2F ? "D2F" : "F2D").append(")");
                }
            }
        }

        if (!anyConverted || newAtNodes.isEmpty()) return null;

        // Verify handler signature compatibility with @ModifyExpressionValue:
        // First param must match return type; any trailing target method params may be any prefix of
        // the enclosing method's parameters, bound via @Local(index=slot) in invisibleParameterAnnotations.
        Type[] hArgs = Type.getArgumentTypes(handlerMn.desc);
        Type hRet = Type.getReturnType(handlerMn.desc);
        if (hArgs.length < 1 || !hArgs[0].equals(hRet)) return null;

        List<Integer> unannotatedTrailing = new ArrayList<>();
        int[] trailingLocalSlots = null;
        if (hArgs.length > 1) {
            Type[] tParams = Type.getArgumentTypes(aligner.vanillaMn().desc);
            int[] tSlots = new int[tParams.length];
            int slot = ((aligner.vanillaMn().access & Opcodes.ACC_STATIC) != 0) ? 0 : 1;
            for (int i = 0; i < tParams.length; i++) {
                tSlots[i] = slot;
                slot += tParams[i].getSize();
            }

            for (int p = 1; p < hArgs.length; p++) {
                if (!hasSugarParamAnn(handlerMn, p)) {
                    unannotatedTrailing.add(p);
                }
            }
            if (!unannotatedTrailing.isEmpty()) {
                // Sponge Mixin allows receiving any leading prefix of enclosing method parameters
                if (unannotatedTrailing.size() > tParams.length) return null;
                trailingLocalSlots = new int[unannotatedTrailing.size()];
                for (int i = 0; i < unannotatedTrailing.size(); i++) {
                    if (!hArgs[unannotatedTrailing.get(i)].equals(tParams[i])) return null;
                    trailingLocalSlots[i] = tSlots[i];
                }
            }
        }

        // Build replacement @ModifyExpressionValue annotation
        AnnotationNode mev = new AnnotationNode(Opcodes.ASM9, AdaptModels.ME_MODIFY_EXPR_DESC);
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
            if (kv instanceof Integer iv) {
                // If multiple vanilla constants collapsed onto fewer Forge getter sites, clamp
                // require/expect to the deduplicated Forge site count so Mixin does not fail (1/2).
                if (("require".equals(keepKey) || "expect".equals(keepKey))
                        && totalVanillaPicked > newAtNodes.size() && iv > newAtNodes.size()) {
                    AdaptModels.setAnnValue(mev, keepKey, newAtNodes.size());
                } else {
                    AdaptModels.setAnnValue(mev, keepKey, iv);
                }
            } else if (kv != null) {
                AdaptModels.setAnnValue(mev, keepKey, kv);
            }
        }
        AdaptModels.setAnnValue(mev, "at", newAtNodes);
        AdaptModels.setAnnValue(mev, "remap", Boolean.FALSE);

        // Case 1: Conversion bridge needed (e.g. float @ModifyConstant on (float) player.getBlockReach()D -> D2F)
        if (commonConvOp == Opcodes.D2F || commonConvOp == Opcodes.F2D) {
            Type exprType = (commonConvOp == Opcodes.D2F) ? Type.DOUBLE_TYPE : Type.FLOAT_TYPE;
            int backConvOp = (commonConvOp == Opcodes.D2F) ? Opcodes.F2D : Opcodes.D2F;
            Type[] bridgeArgs = hArgs.clone();
            bridgeArgs[0] = exprType;
            String bridgeDesc = Type.getMethodDescriptor(exprType, bridgeArgs);

            String origName = handlerMn.name;
            int origAccess = handlerMn.access;
            String renamedOrig = BridgeEmitter.allocateOrigName(mixinCn, origName, handlerMn.desc);

            MethodNode bridge = new MethodNode(Opcodes.ASM9, origAccess, "", bridgeDesc, null,
                    handlerMn.exceptions != null ? handlerMn.exceptions.toArray(new String[0]) : null);
            int[] b2o = new int[bridgeArgs.length];
            for (int i = 0; i < b2o.length; i++) b2o[i] = i;
            BridgeEmitter.copyParameterAnnotations(handlerMn, bridge, b2o);
            attachInvisibleLocalAnns(bridge, bridgeArgs.length, unannotatedTrailing, trailingLocalSlots);

            BridgeEmitter.demoteOriginalToUniqueHelper(mixinCn, handlerMn, bridge, renamedOrig, injectorAnn);
            bridge.name = BridgeEmitter.allocateUniqueName(mixinCn, origName, bridgeDesc);
            AdaptModels.addAnnotation(bridge, mev, true);

            int[] bSlots = new int[bridgeArgs.length];
            int slot = ((bridge.access & Opcodes.ACC_STATIC) != 0) ? 0 : 1;
            for (int i = 0; i < bridgeArgs.length; i++) {
                bSlots[i] = slot;
                slot += bridgeArgs[i].getSize();
            }
            InsnList insns = bridge.instructions;
            if ((bridge.access & Opcodes.ACC_STATIC) == 0) {
                insns.add(new VarInsnNode(Opcodes.ALOAD, 0));
            }
            BridgeEmitter.emitLoad(insns, exprType, bSlots[0]);
            insns.add(new InsnNode(commonConvOp));
            for (int i = 1; i < bridgeArgs.length; i++) {
                BridgeEmitter.emitLoad(insns, bridgeArgs[i], bSlots[i]);
            }
            BridgeEmitter.emitCallHelper(insns, mixinCn, handlerMn);
            insns.add(new InsnNode(backConvOp));
            BridgeEmitter.emitReturn(insns, exprType);
            mixinCn.methods.add(bridge);

            return new AdaptModels.RuleOutcome(RULE_ID, detail.toString(), bridge.name, bridge.desc);
        }

        // Case 2: Exact type match — mutate handler annotations in place
        attachInvisibleLocalAnns(handlerMn, hArgs.length, unannotatedTrailing, trailingLocalSlots);
        AdaptModels.removeAnnotation(handlerMn, injectorAnn);
        AdaptModels.addAnnotation(handlerMn, mev, true);

        return new AdaptModels.RuleOutcome(RULE_ID, detail.toString(), handlerMn.name, handlerMn.desc);
    }

    private static void attachInvisibleLocalAnns(
            MethodNode mn,
            int paramCount,
            List<Integer> unannotatedTrailing,
            int[] trailingLocalSlots
    ) {
        if (unannotatedTrailing == null || unannotatedTrailing.isEmpty() || trailingLocalSlots == null) return;
        if (mn.invisibleParameterAnnotations == null) {
            @SuppressWarnings("unchecked")
            List<AnnotationNode>[] invis = new List[paramCount];
            mn.invisibleParameterAnnotations = invis;
            mn.invisibleAnnotableParameterCount = paramCount;
        } else if (mn.invisibleParameterAnnotations.length < paramCount) {
            @SuppressWarnings("unchecked")
            List<AnnotationNode>[] expanded = new List[paramCount];
            System.arraycopy(mn.invisibleParameterAnnotations, 0, expanded, 0, mn.invisibleParameterAnnotations.length);
            mn.invisibleParameterAnnotations = expanded;
            mn.invisibleAnnotableParameterCount = paramCount;
        }
        for (int i = 0; i < unannotatedTrailing.size(); i++) {
            int pIdx = unannotatedTrailing.get(i);
            if (mn.invisibleParameterAnnotations[pIdx] == null) {
                mn.invisibleParameterAnnotations[pIdx] = new ArrayList<>();
            }
            AnnotationNode localAnn = new AnnotationNode(Opcodes.ASM9, AdaptModels.ME_LOCAL_DESC);
            AdaptModels.setAnnValue(localAnn, "index", trailingLocalSlots[i]);
            mn.invisibleParameterAnnotations[pIdx].add(localAnn);
        }
    }

    private static AdaptModels.RuleOutcome tryConvertStringConcatToModifyArg(
            ClassNode mixinCn,
            MethodNode handlerMn,
            AnnotationNode injectorAnn,
            AdaptModels.ConstantSpec cs,
            Map<String, AdaptModels.SliceSpec> slices,
            BytecodeAligner aligner,
            AdaptModels.Refmap refmap,
            boolean defaultRemap
    ) {
        AdaptModels.SliceSpec sp = slices.get(cs.sliceId);
        int[] vr = AdaptModels.resolveSliceRange(aligner.vanillaMn(), sp);
        int[] fr = AdaptModels.resolveSliceRange(aligner.forgeMn(), sp);
        if (vr == null || fr == null || vr[0] < 0 || fr[0] < 0) return null;

        List<Integer> vm = AdaptModels.findConstantMatches(aligner.vanillaMn(), cs, vr[0], vr[1]);
        List<Integer> fm = AdaptModels.findConstantMatches(aligner.forgeMn(), cs, fr[0], fr[1]);
        if (vm == null || fm == null || vm.isEmpty() || !fm.isEmpty()) return null;
        if (vm.size() != 1 && cs.ordinal < 0) return null;
        int vIdx = (cs.ordinal >= 0 && cs.ordinal < vm.size()) ? vm.get(cs.ordinal) : vm.get(0);

        BytecodeAligner.StringArgConsumer cons = aligner.findStringConcatConsumerInHunk(vIdx, fr[0], fr[1]);
        if (cons == null) return null;

        // Verify handler signature is compatible with @ModifyArg (takes String, optionally trailing target params, returns String)
        Type[] hArgs = Type.getArgumentTypes(handlerMn.desc);
        Type hRet = Type.getReturnType(handlerMn.desc);
        if (hArgs.length != 1 || !"Ljava/lang/String;".equals(hArgs[0].getDescriptor())
                || !"Ljava/lang/String;".equals(hRet.getDescriptor())) {
            return null;
        }

        AnnotationNode clonedOrig = AdaptModels.cloneAnnotation(injectorAnn);
        BridgeEmitter.resolveAllToIntermediaryAndDisableRemap(clonedOrig, refmap, mixinCn.name, defaultRemap);

        AnnotationNode ma = new AnnotationNode(Opcodes.ASM9, AdaptModels.MODIFY_ARG_DESC);
        Object mVal = AdaptModels.getAnnValue(clonedOrig, "method");
        if (mVal instanceof String s) AdaptModels.setAnnValue(ma, "method", Collections.singletonList(s));
        else if (mVal instanceof List<?> l) AdaptModels.setAnnValue(ma, "method", new ArrayList<>(l));

        Object sliceVal = AdaptModels.getAnnValue(clonedOrig, "slice");
        if (sliceVal instanceof AnnotationNode san) AdaptModels.setAnnValue(ma, "slice", san);
        else if (sliceVal instanceof List<?> l && l.size() == 1 && l.get(0) instanceof AnnotationNode san) {
            AdaptModels.setAnnValue(ma, "slice", san);
        }

        AnnotationNode atNode = new AnnotationNode(Opcodes.ASM9, AdaptModels.AT_DESC);
        AdaptModels.setAnnValue(atNode, "value", "INVOKE");
        AdaptModels.setAnnValue(atNode, "target", AdaptModels.formatMethodTarget(cons.consumerInsn()));
        if (cons.totalInSlice() > 1 || cs.ordinal >= 0) {
            AdaptModels.setAnnValue(atNode, "ordinal", cons.ordinalInSlice());
        }
        AdaptModels.setAnnValue(atNode, "remap", Boolean.FALSE);
        if (cs.sliceId != null && !cs.sliceId.isEmpty()) {
            AdaptModels.setAnnValue(atNode, "slice", cs.sliceId);
        }
        AdaptModels.setAnnValue(ma, "at", atNode);
        AdaptModels.setAnnValue(ma, "index", cons.argIndex());
        AdaptModels.setAnnValue(ma, "remap", Boolean.FALSE);
        for (String keepKey : new String[]{"require", "expect", "allow"}) {
            Object kv = AdaptModels.getAnnValue(clonedOrig, keepKey);
            if (kv != null) AdaptModels.setAnnValue(ma, keepKey, kv);
        }

        AdaptModels.removeAnnotation(handlerMn, injectorAnn);
        AdaptModels.addAnnotation(handlerMn, ma, true);

        String detail = "const(Ljava/lang/String;) concat -> @ModifyArg INVOKE "
                + AdaptModels.formatMethodTarget(cons.consumerInsn())
                + " [ordinal=" + cons.ordinalInSlice() + ", index=" + cons.argIndex() + "]";
        return new AdaptModels.RuleOutcome(RULE_ID, detail, handlerMn.name, handlerMn.desc);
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
