package io.github.lijiahua1024.rotcennoc.kernel.adapt;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

import java.util.*;

/**
 * Rule 1 (R1_INVOKE_SAME_SITE_RETARGET):
 * When a vanilla INVOKE / INVOKE_ASSIGN / FIELD target disappears in Forge, locates the exact
 * replacement INVOKE or FIELD instruction inside the aligned diff hunk (matching return type,
 * consumer, and operands) and retargets the @At annotation.
 *
 * For signature-bearing injectors (@WrapOperation, @Redirect, @WrapWithCondition, @ModifyReceiver)
 * where the replacement call has different parameters, safely emits a linear bridge method inside
 * the Mixin class — forwarding matched parameters, cloned vanilla constants/GETSTATIC, or {@code this},
 * and wrapping MixinExtras Operation via ArtynisAdaptRuntime.bindOperation. Declines cleanly if
 * any parameter read by the handler cannot be validly supplied.
 */
public final class Rule1InvokeSameSiteRetarget {
    public static final String RULE_ID = "R1_INVOKE_SAME_SITE_RETARGET";

    private Rule1InvokeSameSiteRetarget() {}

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
        if ("@Overwrite".equals(annType) || "@WrapMethod".equals(annType) || "@ModifyConstant".equals(annType)) {
            return null;
        }
        Boolean annRemapObj = (Boolean) AdaptModels.getAnnValue(injectorAnn, "remap");
        boolean remap = annRemapObj != null ? annRemapObj : defaultRemap;

        Map<String, AdaptModels.SliceSpec> slices = AdaptModels.parseSlices(injectorAnn, refmap, mixinCn.name, remap);
        List<AdaptModels.AtSpec> ats = AdaptModels.parseAts(injectorAnn, refmap, mixinCn.name, remap);
        if (ats.isEmpty()) return null;

        boolean anyRetargeted = false;
        StringBuilder detail = new StringBuilder();
        String effHandlerName = handlerMn.name;
        String effHandlerDesc = handlerMn.desc;
        List<AnnotationNode> expandedAts = null;

        for (int atIdx = 0; atIdx < ats.size(); atIdx++) {
            AdaptModels.AtSpec at = ats.get(atIdx);
            if (!("INVOKE".equals(at.value) || "INVOKE_ASSIGN".equals(at.value) || "FIELD".equals(at.value))) {
                if (expandedAts != null) expandedAts.add(at.node);
                continue;
            }
            AdaptModels.SliceSpec sp = slices.get(at.sliceId);
            int[] vr = AdaptModels.resolveSliceRange(aligner.vanillaMn(), sp);
            int[] fr = AdaptModels.resolveSliceRange(aligner.forgeMn(), sp);
            if (vr == null || fr == null || vr[0] < 0 || fr[0] < 0) {
                if (expandedAts != null) expandedAts.add(at.node);
                continue;
            }

            List<Integer> vm = AdaptModels.findAtMatches(aligner.vanillaMn(), at, vr[0], vr[1]);
            List<Integer> fm = AdaptModels.findAtMatches(aligner.forgeMn(), at, fr[0], fr[1]);
            if (vm == null || fm == null || vm.isEmpty()) {
                if (expandedAts != null) expandedAts.add(at.node);
                continue;
            }

            // Determine whether the targeted vanilla occurrence(s) disappeared completely OR partially
            boolean fullDisappeared = fm.isEmpty();
            boolean partialDisappeared = false;
            if (!fullDisappeared && fm.size() < vm.size() && at.ordinal >= 0 && at.ordinal < vm.size()) {
                int[] mapped = aligner.alignOccurrences(vm, fm, false);
                if (mapped[at.ordinal] < 0) {
                    partialDisappeared = true;
                }
            }
            if (!fullDisappeared && !partialDisappeared) {
                if (expandedAts != null) expandedAts.add(at.node);
                continue;
            }

            // Handle multi-occurrence un-indexed @At (e.g. 2 vanished calls in vanilla, no ordinal):
            // Map EVERY vanilla occurrence so we never silently drop sites (2->1 bug!).
            if (fullDisappeared && at.ordinal < 0 && vm.size() > 1) {
                List<BytecodeAligner.ReplacementCandidate> cands = new ArrayList<>();
                for (int vSite : vm) {
                    BytecodeAligner.ReplacementCandidate c = aligner.findReplacementInHunk(vSite, fr[0], fr[1]);
                    if (c == null) return null;
                    if ("INVOKE_ASSIGN".equals(at.value) && !hasImmediateStoreAfter(aligner.forgeMn(), c.fRawIdx())) {
                        return null;
                    }
                    cands.add(c);
                }
                String firstTarget = formatTarget(cands.get(0).insn());
                boolean allSameTarget = true;
                for (BytecodeAligner.ReplacementCandidate c : cands) {
                    if (!firstTarget.equals(formatTarget(c.insn()))) {
                        allSameTarget = false;
                        break;
                    }
                }
                if (allSameTarget && cands.get(0).totalInSlice() == vm.size()) {
                    // All N vanilla occurrences mapped 1:1 to all N Forge occurrences of the same target!
                    int vIdx0 = vm.get(0);
                    AbstractInsnNode vInsn = aligner.vanillaMn().instructions.get(vIdx0);
                    AbstractInsnNode fInsn = cands.get(0).insn();
                    if ("@Inject".equals(annType) || "@ModifyExpressionValue".equals(annType) || "@ModifyVariable".equals(annType)) {
                        rewriteAtNode(at.node, at.value, fInsn, -1);
                        anyRetargeted = true;
                        appendDetail(detail, at.target, formatTarget(fInsn), -1, false);
                        if (expandedAts != null) expandedAts.add(at.node);
                        continue;
                    } else if ("@WrapOperation".equals(annType) || "@Redirect".equals(annType)
                            || "@WrapWithCondition".equals(annType) || "@ModifyReceiver".equals(annType)) {
                        if (ats.size() != 1) return null;
                        MethodNode adapted = adaptSignatureBearingInjector(
                                mixinCn, handlerMn, injectorAnn, annType, at, vIdx0, vInsn, cands.get(0).fRawIdx(), fInsn, -1, aligner, mixinExtrasAvailable
                        );
                        if (adapted == null) return null;
                        effHandlerName = adapted.name;
                        effHandlerDesc = adapted.desc;
                        anyRetargeted = true;
                        appendDetail(detail, at.target, formatTarget(fInsn), -1, adapted != handlerMn);
                        continue;
                    }
                } else if ("@Inject".equals(annType)) {
                    // Expand into explicit @At per mapped Forge site
                    if (expandedAts == null) {
                        expandedAts = new ArrayList<>();
                        for (int p = 0; p < atIdx; p++) expandedAts.add(ats.get(p).node);
                    }
                    for (BytecodeAligner.ReplacementCandidate c : cands) {
                        AnnotationNode cloned = AdaptModels.cloneAnnotation(at.node);
                        rewriteAtNode(cloned, at.value, c.insn(), c.totalInSlice() > 1 ? c.ordinalInSlice() : -1);
                        expandedAts.add(cloned);
                    }
                    anyRetargeted = true;
                    appendDetail(detail, at.target, firstTarget + "(x" + cands.size() + ")", -1, false);
                    continue;
                }
                return null;
            }

            // Pick the single vanilla occurrence to replace
            int vIdx = (at.ordinal >= 0 && at.ordinal < vm.size()) ? vm.get(at.ordinal) : vm.get(0);
            BytecodeAligner.ReplacementCandidate cand = aligner.findReplacementInHunk(vIdx, fr[0], fr[1]);
            if (cand == null) return null;
            if ("INVOKE_ASSIGN".equals(at.value) && !hasImmediateStoreAfter(aligner.forgeMn(), cand.fRawIdx())) {
                return null;
            }

            AbstractInsnNode vInsn = aligner.vanillaMn().instructions.get(vIdx);
            AbstractInsnNode fInsn = cand.insn();
            // Omit ordinal when the Forge replacement is unique in the slice and original @At had no ordinal
            int targetOrdinal = (at.ordinal < 0 && cand.totalInSlice() == 1) ? -1 : cand.ordinalInSlice();

            // Determine whether direct annotation rewrite or bridge adaptation is needed
            if ("@Inject".equals(annType) || "@ModifyExpressionValue".equals(annType) || "@ModifyVariable".equals(annType)) {
                rewriteAtNode(at.node, at.value, fInsn, targetOrdinal);
                anyRetargeted = true;
                appendDetail(detail, at.target, formatTarget(fInsn), targetOrdinal, false);
                if (expandedAts != null) expandedAts.add(at.node);
            } else if ("@ModifyArg".equals(annType)) {
                if (!adaptModifyArg(handlerMn, injectorAnn, at, vInsn, fInsn, targetOrdinal, aligner)) {
                    return null;
                }
                anyRetargeted = true;
                appendDetail(detail, at.target, formatTarget(fInsn), targetOrdinal, false);
                if (expandedAts != null) expandedAts.add(at.node);
            } else if ("@ModifyArgs".equals(annType)) {
                if (!adaptModifyArgs(handlerMn, at, vInsn, fInsn, targetOrdinal)) {
                    return null;
                }
                anyRetargeted = true;
                appendDetail(detail, at.target, formatTarget(fInsn), targetOrdinal, false);
                if (expandedAts != null) expandedAts.add(at.node);
            } else if ("@WrapOperation".equals(annType) || "@Redirect".equals(annType)
                    || "@WrapWithCondition".equals(annType) || "@ModifyReceiver".equals(annType)) {
                // Only bridge single-@At signature-bearing injectors cleanly
                if (ats.size() != 1) return null;
                MethodNode adapted = adaptSignatureBearingInjector(
                        mixinCn, handlerMn, injectorAnn, annType, at, vIdx, vInsn, cand.fRawIdx(), fInsn, targetOrdinal, aligner, mixinExtrasAvailable
                );
                if (adapted == null) return null;
                effHandlerName = adapted.name;
                effHandlerDesc = adapted.desc;
                anyRetargeted = true;
                appendDetail(detail, at.target, formatTarget(fInsn), targetOrdinal, adapted != handlerMn);
            } else {
                return null;
            }
        }

        if (!anyRetargeted) return null;
        if (expandedAts != null) {
            AdaptModels.setAnnValue(injectorAnn, "at", expandedAts);
        }
        return new AdaptModels.RuleOutcome(RULE_ID, detail.toString(), effHandlerName, effHandlerDesc);
    }

    private static boolean hasImmediateStoreAfter(MethodNode mn, int rawIdx) {
        int realSteps = 0;
        for (int i = rawIdx + 1; i < mn.instructions.size() && realSteps < 16; i++) {
            int op = mn.instructions.get(i).getOpcode();
            if (op < 0) continue;
            realSteps++;
            if (op >= Opcodes.ISTORE && op <= Opcodes.ASTORE) return true;
            if (op == Opcodes.RETURN || (op >= Opcodes.IRETURN && op <= Opcodes.ARETURN) || op == Opcodes.ATHROW) {
                return false;
            }
        }
        return false;
    }

    private static void rewriteAtNode(AnnotationNode atNode, String origAtValue, AbstractInsnNode fInsn, int fOrdinal) {
        if (fInsn instanceof MethodInsnNode fm) {
            String newVal = "INVOKE_ASSIGN".equals(origAtValue) ? "INVOKE_ASSIGN" : "INVOKE";
            AdaptModels.setAnnValue(atNode, "value", newVal);
            AdaptModels.setAnnValue(atNode, "target", AdaptModels.formatMethodTarget(fm));
            AdaptModels.removeAnnValue(atNode, "opcode");
        } else if (fInsn instanceof FieldInsnNode ff) {
            AdaptModels.setAnnValue(atNode, "value", "FIELD");
            AdaptModels.setAnnValue(atNode, "target", AdaptModels.formatFieldTarget(ff));
            AdaptModels.setAnnValue(atNode, "opcode", ff.getOpcode());
        }
        if (fOrdinal >= 0) {
            AdaptModels.setAnnValue(atNode, "ordinal", fOrdinal);
        } else {
            AdaptModels.removeAnnValue(atNode, "ordinal");
        }
        AdaptModels.setAnnValue(atNode, "remap", Boolean.FALSE);
    }

    private static boolean adaptModifyArg(
            MethodNode handlerMn,
            AnnotationNode injectorAnn,
            AdaptModels.AtSpec at,
            AbstractInsnNode vInsn,
            AbstractInsnNode fInsn,
            int fOrdinal,
            BytecodeAligner aligner
    ) {
        if (!(vInsn instanceof MethodInsnNode vm) || !(fInsn instanceof MethodInsnNode fm)) return false;
        Type modType = Type.getReturnType(handlerMn.desc);
        Type[] vArgs = Type.getArgumentTypes(vm.desc);
        Type[] fArgs = Type.getArgumentTypes(fm.desc);

        Integer explicitIdx = (Integer) AdaptModels.getAnnValue(injectorAnn, "index");
        int vArgIdx = -1;
        if (explicitIdx != null && explicitIdx >= 0 && explicitIdx < vArgs.length) {
            vArgIdx = explicitIdx;
        } else {
            for (int i = 0; i < vArgs.length; i++) {
                if (vArgs[i].equals(modType)) {
                    if (vArgIdx >= 0) return false; // ambiguous
                    vArgIdx = i;
                }
            }
        }
        if (vArgIdx < 0) return false;

        // Locate corresponding argument index in Forge call
        List<Integer> fMatches = new ArrayList<>();
        for (int i = 0; i < fArgs.length; i++) {
            if (fArgs[i].equals(modType) || aligner.isCompatibleType(fArgs[i].getDescriptor(), modType.getDescriptor())) {
                fMatches.add(i);
            }
        }
        if (fMatches.isEmpty()) return false;
        int fArgIdx;
        if (fMatches.size() == 1) {
            fArgIdx = fMatches.get(0);
        } else if (fMatches.contains(vArgIdx)) {
            fArgIdx = vArgIdx;
        } else {
            return false;
        }

        rewriteAtNode(at.node, at.value, fInsn, fOrdinal);
        if (explicitIdx != null || fMatches.size() > 1) {
            AdaptModels.setAnnValue(injectorAnn, "index", fArgIdx);
        }
        return true;
    }

    private static boolean adaptModifyArgs(
            MethodNode handlerMn,
            AdaptModels.AtSpec at,
            AbstractInsnNode vInsn,
            AbstractInsnNode fInsn,
            int fOrdinal
    ) {
        if (!(vInsn instanceof MethodInsnNode vm) || !(fInsn instanceof MethodInsnNode fm)) return false;
        Type[] vArgs = Type.getArgumentTypes(vm.desc);
        Type[] fArgs = Type.getArgumentTypes(fm.desc);
        if (fArgs.length < vArgs.length) return false;
        // Safe if the entire vanilla argument prefix matches Forge's leading arguments 1:1
        for (int i = 0; i < vArgs.length; i++) {
            if (!vArgs[i].equals(fArgs[i])) return false;
        }
        rewriteAtNode(at.node, at.value, fInsn, fOrdinal);
        return true;
    }

    private static MethodNode adaptSignatureBearingInjector(
            ClassNode mixinCn,
            MethodNode handlerMn,
            AnnotationNode injectorAnn,
            String annType,
            AdaptModels.AtSpec at,
            int vIdx,
            AbstractInsnNode vInsn,
            int fRawIdx,
            AbstractInsnNode fInsn,
            int fOrdinal,
            BytecodeAligner aligner,
            boolean mixinExtrasAvailable
    ) {
        // Compute full stack parameter lists (including receiver for non-static INVOKE / GETFIELD / PUTFIELD)
        List<Type> vCallParams = stackParamsOf(vInsn);
        List<Type> fCallParams = stackParamsOf(fInsn);
        Type vRet = returnTypeOf(vInsn);
        Type fRet = returnTypeOf(fInsn);
        if (vCallParams == null || fCallParams == null || vRet == null || fRet == null) return null;

        if ("@WrapWithCondition".equals(annType) && (vRet.getSort() != Type.VOID || fRet.getSort() != Type.VOID)) {
            return null;
        }
        if ("@ModifyReceiver".equals(annType)) {
            if (vCallParams.isEmpty() || fCallParams.isEmpty()) return null;
            if (!vCallParams.get(0).equals(fCallParams.get(0))) return null;
        }

        // Fast path: identical call signatures -> direct @At retarget, zero bridge needed!
        if (vCallParams.equals(fCallParams) && vRet.equals(fRet)) {
            rewriteAtNode(at.node, at.value, fInsn, fOrdinal);
            return handlerMn;
        }

        // Verify handler signature starts with vCallParams (+ Operation for @WrapOperation)
        Type[] hArgs = Type.getArgumentTypes(handlerMn.desc);
        boolean isWrapOp = "@WrapOperation".equals(annType);
        int expectedPrefixLen = vCallParams.size() + (isWrapOp ? 1 : 0);
        if (hArgs.length < expectedPrefixLen) return null;
        for (int i = 0; i < vCallParams.size(); i++) {
            if (!hArgs[i].equals(vCallParams.get(i))
                    && !aligner.isCompatibleType(vCallParams.get(i).getDescriptor(), hArgs[i].getDescriptor())) {
                return null;
            }
        }
        if (isWrapOp) {
            Type opType = hArgs[vCallParams.size()];
            if (opType.getSort() != Type.OBJECT || !AdaptModels.ME_OPERATION_INTERNAL.equals(opType.getInternalName())) {
                return null;
            }
        }

        // Map each vanilla call parameter vi to a source (Forge param, constant/GETSTATIC, this, or unused/forward-only)
        BytecodeAligner.ParamUsage[] usage = BytecodeAligner.analyzeHandlerParamUsage(handlerMn);
        List<BytecodeAligner.ArgProducer> producers = aligner.extractVanillaArgProducers(vIdx, vCallParams.size());
        boolean isBridgeInstance = (handlerMn.access & Opcodes.ACC_STATIC) == 0;
        boolean targetIsInstance = (aligner.vanillaMn().access & Opcodes.ACC_STATIC) == 0;

        int[] vToFParam = new int[vCallParams.size()];
        Arrays.fill(vToFParam, -1);
        int[] fToVParam = new int[fCallParams.size()];
        Arrays.fill(fToVParam, -1);
        boolean[] fUsed = new boolean[fCallParams.size()];

        // Pass 1: Exact type match (preferring same index first, then first unused match)
        for (int vi = 0; vi < vCallParams.size(); vi++) {
            Type vt = vCallParams.get(vi);
            if (vi < fCallParams.size() && !fUsed[vi] && fCallParams.get(vi).equals(vt)) {
                vToFParam[vi] = vi;
                fToVParam[vi] = vi;
                fUsed[vi] = true;
            }
        }
        for (int vi = 0; vi < vCallParams.size(); vi++) {
            if (vToFParam[vi] >= 0) continue;
            Type vt = vCallParams.get(vi);
            for (int fi = 0; fi < fCallParams.size(); fi++) {
                if (fUsed[fi]) continue;
                if (fCallParams.get(fi).equals(vt)
                        || aligner.isCompatibleType(fCallParams.get(fi).getDescriptor(), vt.getDescriptor())) {
                    vToFParam[vi] = fi;
                    fToVParam[fi] = vi;
                    fUsed[fi] = true;
                    break;
                }
            }
        }

        // Pass 1.5: Object-erased Forge parameter whose actual stack operand at fRawIdx is a subtype
        // of the expected vanilla parameter (e.g. Optional.ofNullable(blockState.getToolModifiedState(...))).
        List<String> fActualArgDescs = aligner.extractForgeCallStackArgDescs(fRawIdx, fCallParams.size());
        if (fActualArgDescs != null) {
            for (int vi = 0; vi < vCallParams.size(); vi++) {
                if (vToFParam[vi] >= 0) continue;
                Type vt = vCallParams.get(vi);
                if (vt.getSort() != Type.OBJECT && vt.getSort() != Type.ARRAY) continue;
                for (int fi = 0; fi < fCallParams.size(); fi++) {
                    if (fUsed[fi]) continue;
                    if (!"Ljava/lang/Object;".equals(fCallParams.get(fi).getDescriptor())) continue;
                    String actual = fActualArgDescs.get(fi);
                    if (actual != null && aligner.isCompatibleType(actual, vt.getDescriptor())) {
                        vToFParam[vi] = fi;
                        fToVParam[fi] = vi;
                        fUsed[fi] = true;
                        break;
                    }
                }
            }
        }

        // Check how every unmatched vanilla param can be supplied safely
        enum SupplyKind { FORGE_PARAM, PURE_CONST, THIS_REF, ZERO_UNUSED, LOCAL_SLOT }
        SupplyKind[] supply = new SupplyKind[vCallParams.size()];
        int[] vLocalForgeSlot = new int[vCallParams.size()];
        Arrays.fill(vLocalForgeSlot, -1);
        org.objectweb.asm.tree.analysis.Frame<org.objectweb.asm.tree.analysis.BasicValue>[] fFrames =
                mixinExtrasAvailable ? aligner.forgeFrames() : null;
        org.objectweb.asm.tree.analysis.Frame<org.objectweb.asm.tree.analysis.BasicValue> fFrameAtCall =
                (fFrames != null && fRawIdx >= 0 && fRawIdx < fFrames.length) ? fFrames[fRawIdx] : null;

        for (int vi = 0; vi < vCallParams.size(); vi++) {
            if (vToFParam[vi] >= 0) {
                supply[vi] = SupplyKind.FORGE_PARAM;
                continue;
            }
            BytecodeAligner.ArgProducer prod = producers.get(vi);
            if (prod.kind() == BytecodeAligner.ArgProducerKind.PURE_CONSTANT_OR_GETSTATIC) {
                supply[vi] = SupplyKind.PURE_CONST;
                continue;
            }
            if (prod.kind() == BytecodeAligner.ArgProducerKind.THIS_RECEIVER
                    && isBridgeInstance && targetIsInstance
                    && vCallParams.get(vi).getSort() == Type.OBJECT
                    && aligner.isSubtypeOf(aligner.ownerInter(), vCallParams.get(vi).getInternalName())) {
                supply[vi] = SupplyKind.THIS_REF;
                continue;
            }
            if (usage[vi] == BytecodeAligner.ParamUsage.UNUSED
                    || (isWrapOp && usage[vi] == BytecodeAligner.ParamUsage.FORWARD_ONLY_TO_OPERATION)) {
                supply[vi] = SupplyKind.ZERO_UNUSED;
                continue;
            }
            // Supply via MixinExtras @Local(index=slot) if the Forge frame at fRawIdx has an
            // unambiguous live local of the exact required type (e.g. BlockState/Item already in LVT).
            if (mixinExtrasAvailable && fFrameAtCall != null) {
                String wantDesc = vCallParams.get(vi).getDescriptor();
                List<Integer> cands = BytecodeAligner.matchingSlots(fFrameAtCall, wantDesc, 0);
                int chosenSlot = -1;
                if (cands.size() == 1) {
                    chosenSlot = cands.get(0);
                } else if (cands.size() > 1) {
                    int vSrcLocal = findVanillaArgLocalSlot(aligner, vIdx, vCallParams.size(), vi);
                    if (vSrcLocal >= 0) {
                        chosenSlot = aligner.matchLocalSlot(vIdx, fRawIdx, vSrcLocal, wantDesc);
                    }
                }
                if (chosenSlot >= 0) {
                    supply[vi] = SupplyKind.LOCAL_SLOT;
                    vLocalForgeSlot[vi] = chosenSlot;
                    continue;
                }
            }
            // Cannot validly supply a parameter that the handler actively reads -> decline safely!
            return null;
        }

        // Build new bridge descriptor: (fCallParams..., [Operation], trailingArgs..., [extra @Local params]) -> bridgeRet
        int trailingStart = expectedPrefixLen;
        int trailingCount = hArgs.length - trailingStart;
        List<Type> bridgeArgs = new ArrayList<>(fCallParams.size() + (isWrapOp ? 1 : 0) + trailingCount + 2);
        bridgeArgs.addAll(fCallParams);
        if (isWrapOp) {
            bridgeArgs.add(Type.getObjectType(AdaptModels.ME_OPERATION_INTERNAL));
        }
        for (int i = trailingStart; i < hArgs.length; i++) {
            bridgeArgs.add(hArgs[i]);
        }
        int[] vToBridgeLocalParamIdx = new int[vCallParams.size()];
        Arrays.fill(vToBridgeLocalParamIdx, -1);
        Map<Integer, Integer> bridgeParamToLocalIndex = new LinkedHashMap<>();
        for (int vi = 0; vi < vCallParams.size(); vi++) {
            if (supply[vi] == SupplyKind.LOCAL_SLOT) {
                int bi = bridgeArgs.size();
                vToBridgeLocalParamIdx[vi] = bi;
                bridgeArgs.add(hArgs[vi]);
                bridgeParamToLocalIndex.put(bi, vLocalForgeSlot[vi]);
            }
        }

        Type handlerRet = Type.getReturnType(handlerMn.desc);
        Type bridgeRet = handlerRet;
        boolean needReturnCast = false;
        if ((isWrapOp || "@Redirect".equals(annType)) && !handlerRet.equals(fRet)) {
            if ((fRet.getSort() == Type.OBJECT || fRet.getSort() == Type.ARRAY)
                    && aligner.isCompatibleType(fRet.getDescriptor(), handlerRet.getDescriptor())) {
                bridgeRet = fRet;
                needReturnCast = true;
            } else {
                return null;
            }
        }
        String bridgeDesc = Type.getMethodDescriptor(bridgeRet, bridgeArgs.toArray(new Type[0]));

        // Rewrite @At on the injector annotation BEFORE transferring it onto the bridge
        rewriteAtNode(at.node, at.value, fInsn, fOrdinal);

        String origName = handlerMn.name;
        String origDesc = handlerMn.desc;
        int origAccess = handlerMn.access;
        boolean annVisible = AdaptModels.isAnnotationVisible(handlerMn, injectorAnn);
        String renamedOrig = BridgeEmitter.allocateOrigName(mixinCn, origName, origDesc);

        // Preserve parameter annotations mapping BEFORE demoteOriginalToUniqueHelper clears them
        int[] bridgeToOrigParam = new int[bridgeArgs.size()];
        Arrays.fill(bridgeToOrigParam, -1);
        int bridgeTrailingStart = fCallParams.size() + (isWrapOp ? 1 : 0);
        for (int t = 0; t < trailingCount; t++) {
            bridgeToOrigParam[bridgeTrailingStart + t] = trailingStart + t;
        }

        MethodNode bridge = new MethodNode(Opcodes.ASM9, origAccess, "", bridgeDesc, null,
                handlerMn.exceptions != null ? handlerMn.exceptions.toArray(new String[0]) : null);
        BridgeEmitter.copyParameterAnnotations(handlerMn, bridge, bridgeToOrigParam);

        // Attach MixinExtras @Local(index = fSlot) on any synthetic local-supplied parameters
        if (!bridgeParamToLocalIndex.isEmpty()) {
            if (bridge.invisibleParameterAnnotations == null) {
                @SuppressWarnings("unchecked")
                List<AnnotationNode>[] invis = new List[bridgeArgs.size()];
                bridge.invisibleParameterAnnotations = invis;
                bridge.invisibleAnnotableParameterCount = bridgeArgs.size();
            } else if (bridge.invisibleParameterAnnotations.length < bridgeArgs.size()) {
                @SuppressWarnings("unchecked")
                List<AnnotationNode>[] expanded = new List[bridgeArgs.size()];
                System.arraycopy(bridge.invisibleParameterAnnotations, 0, expanded, 0, bridge.invisibleParameterAnnotations.length);
                bridge.invisibleParameterAnnotations = expanded;
                bridge.invisibleAnnotableParameterCount = bridgeArgs.size();
            }
            for (Map.Entry<Integer, Integer> e : bridgeParamToLocalIndex.entrySet()) {
                int bi = e.getKey();
                if (bridge.invisibleParameterAnnotations[bi] == null) {
                    bridge.invisibleParameterAnnotations[bi] = new ArrayList<>();
                }
                AnnotationNode localAnn = new AnnotationNode(Opcodes.ASM9, AdaptModels.ME_LOCAL_DESC);
                AdaptModels.setAnnValue(localAnn, "index", e.getValue());
                bridge.invisibleParameterAnnotations[bi].add(localAnn);
            }
        }

        // Demote original method to private @Unique helper and allocate bridge name
        BridgeEmitter.demoteOriginalToUniqueHelper(mixinCn, handlerMn, bridge, renamedOrig, injectorAnn);
        bridge.name = BridgeEmitter.allocateUniqueName(mixinCn, origName, bridgeDesc);
        AdaptModels.addAnnotation(bridge, injectorAnn, annVisible);

        // Compute local variable slots of bridge parameters
        int[] bSlots = new int[bridgeArgs.size()];
        int curSlot = ((bridge.access & Opcodes.ACC_STATIC) != 0) ? 0 : 1;
        for (int i = 0; i < bridgeArgs.size(); i++) {
            bSlots[i] = curSlot;
            curSlot += bridgeArgs.get(i).getSize();
        }

        InsnList insns = bridge.instructions;
        if ((bridge.access & Opcodes.ACC_STATIC) == 0) {
            insns.add(new VarInsnNode(Opcodes.ALOAD, 0));
        }

        // Push vanilla call parameters
        for (int vi = 0; vi < vCallParams.size(); vi++) {
            Type expectedHType = hArgs[vi];
            switch (supply[vi]) {
                case FORGE_PARAM -> {
                    int fi = vToFParam[vi];
                    BridgeEmitter.emitLoad(insns, fCallParams.get(fi), bSlots[fi]);
                    if (expectedHType.getSort() == Type.OBJECT && !fCallParams.get(fi).equals(expectedHType)) {
                        insns.add(new TypeInsnNode(Opcodes.CHECKCAST, expectedHType.getInternalName()));
                    }
                }
                case PURE_CONST -> BridgeEmitter.emitClonePureProducer(insns, producers.get(vi).insn());
                case THIS_REF -> {
                    insns.add(new VarInsnNode(Opcodes.ALOAD, 0));
                    if (expectedHType.getSort() == Type.OBJECT) {
                        insns.add(new TypeInsnNode(Opcodes.CHECKCAST, expectedHType.getInternalName()));
                    }
                }
                case ZERO_UNUSED -> BridgeEmitter.emitDefaultValue(insns, expectedHType);
                case LOCAL_SLOT -> {
                    int bi = vToBridgeLocalParamIdx[vi];
                    BridgeEmitter.emitLoad(insns, bridgeArgs.get(bi), bSlots[bi]);
                }
            }
        }

        // Push bound Operation if @WrapOperation
        if (isWrapOp) {
            int fOpParamIdx = fCallParams.size();
            insns.add(new VarInsnNode(Opcodes.ALOAD, bSlots[fOpParamIdx]));

            // Object[] forgeArgs
            BridgeEmitter.emitIntConst(insns, fCallParams.size());
            insns.add(new TypeInsnNode(Opcodes.ANEWARRAY, "java/lang/Object"));
            for (int fi = 0; fi < fCallParams.size(); fi++) {
                insns.add(new InsnNode(Opcodes.DUP));
                BridgeEmitter.emitIntConst(insns, fi);
                BridgeEmitter.emitLoad(insns, fCallParams.get(fi), bSlots[fi]);
                BridgeEmitter.emitBoxIfPrimitive(insns, fCallParams.get(fi));
                insns.add(new InsnNode(Opcodes.AASTORE));
            }

            // int[] forgeToVanillaIdx
            BridgeEmitter.emitIntConst(insns, fCallParams.size());
            insns.add(new IntInsnNode(Opcodes.NEWARRAY, Opcodes.T_INT));
            for (int fi = 0; fi < fCallParams.size(); fi++) {
                insns.add(new InsnNode(Opcodes.DUP));
                BridgeEmitter.emitIntConst(insns, fi);
                BridgeEmitter.emitIntConst(insns, fToVParam[fi]);
                insns.add(new InsnNode(Opcodes.IASTORE));
            }

            insns.add(new MethodInsnNode(
                    Opcodes.INVOKESTATIC,
                    "io/github/lijiahua1024/rotcennoc/kernel/adapt/ArtynisAdaptRuntime",
                    "bindOperation",
                    "(Ljava/lang/Object;[Ljava/lang/Object;[I)Ljava/lang/Object;",
                    false
            ));
            insns.add(new TypeInsnNode(Opcodes.CHECKCAST, AdaptModels.ME_OPERATION_INTERNAL));
        }

        // Forward trailing target/sugar parameters 1:1
        for (int t = 0; t < trailingCount; t++) {
            int bi = bridgeTrailingStart + t;
            BridgeEmitter.emitLoad(insns, bridgeArgs.get(bi), bSlots[bi]);
        }

        BridgeEmitter.emitCallHelper(insns, mixinCn, handlerMn);
        if (needReturnCast) {
            insns.add(new TypeInsnNode(Opcodes.CHECKCAST, bridgeRet.getInternalName()));
        }
        BridgeEmitter.emitReturn(insns, bridgeRet);

        mixinCn.methods.add(bridge);
        return bridge;
    }

    private static int findVanillaArgLocalSlot(BytecodeAligner aligner, int callRawIdx, int totalStackArgs, int argIdx) {
        try {
            org.objectweb.asm.tree.analysis.Analyzer<org.objectweb.asm.tree.analysis.SourceValue> an =
                    new org.objectweb.asm.tree.analysis.Analyzer<>(new org.objectweb.asm.tree.analysis.SourceInterpreter());
            org.objectweb.asm.tree.analysis.Frame<org.objectweb.asm.tree.analysis.SourceValue>[] frames =
                    an.analyze(aligner.ownerInter(), aligner.vanillaMn());
            if (callRawIdx < 0 || callRawIdx >= frames.length || frames[callRawIdx] == null) return -1;
            org.objectweb.asm.tree.analysis.Frame<org.objectweb.asm.tree.analysis.SourceValue> f = frames[callRawIdx];
            if (f.getStackSize() < totalStackArgs) return -1;
            org.objectweb.asm.tree.analysis.SourceValue sv = f.getStack(f.getStackSize() - totalStackArgs + argIdx);
            if (sv != null && sv.insns != null && sv.insns.size() == 1) {
                AbstractInsnNode src = sv.insns.iterator().next();
                if (src instanceof VarInsnNode vin && vin.getOpcode() >= Opcodes.ILOAD && vin.getOpcode() <= Opcodes.ALOAD) {
                    return vin.var;
                }
            }
        } catch (Throwable t) {
            return -1;
        }
        return -1;
    }

    private static List<Type> stackParamsOf(AbstractInsnNode insn) {
        List<Type> out = new ArrayList<>();
        if (insn instanceof MethodInsnNode m) {
            if (m.getOpcode() != Opcodes.INVOKESTATIC) {
                out.add(Type.getObjectType(m.owner));
            }
            out.addAll(Arrays.asList(Type.getArgumentTypes(m.desc)));
            return out;
        }
        if (insn instanceof FieldInsnNode f) {
            int op = f.getOpcode();
            if (op == Opcodes.GETFIELD || op == Opcodes.PUTFIELD) {
                out.add(Type.getObjectType(f.owner));
            }
            if (op == Opcodes.PUTFIELD || op == Opcodes.PUTSTATIC) {
                out.add(Type.getType(f.desc));
            }
            return out;
        }
        return null;
    }

    private static Type returnTypeOf(AbstractInsnNode insn) {
        if (insn instanceof MethodInsnNode m) return Type.getReturnType(m.desc);
        if (insn instanceof FieldInsnNode f) {
            int op = f.getOpcode();
            return (op == Opcodes.PUTFIELD || op == Opcodes.PUTSTATIC) ? Type.VOID_TYPE : Type.getType(f.desc);
        }
        return null;
    }

    private static String formatTarget(AbstractInsnNode insn) {
        if (insn instanceof MethodInsnNode m) return AdaptModels.formatMethodTarget(m);
        if (insn instanceof FieldInsnNode f) return AdaptModels.formatFieldTarget(f);
        return String.valueOf(insn.getOpcode());
    }

    private static void appendDetail(StringBuilder sb, String oldT, String newT, int ord, boolean bridged) {
        if (!sb.isEmpty()) sb.append("; ");
        sb.append(oldT).append(" -> ").append(newT).append(" [ordinal=").append(ord).append("]");
        if (bridged) sb.append(" (bridged)");
    }
}
