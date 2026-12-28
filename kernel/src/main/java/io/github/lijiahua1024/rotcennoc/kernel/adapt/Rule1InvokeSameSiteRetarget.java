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
            boolean defaultRemap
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

        for (AdaptModels.AtSpec at : ats) {
            if (!("INVOKE".equals(at.value) || "INVOKE_ASSIGN".equals(at.value) || "FIELD".equals(at.value))) {
                continue;
            }
            AdaptModels.SliceSpec sp = slices.get(at.sliceId);
            int[] vr = AdaptModels.resolveSliceRange(aligner.vanillaMn(), sp);
            int[] fr = AdaptModels.resolveSliceRange(aligner.forgeMn(), sp);
            if (vr == null || fr == null || vr[0] < 0 || fr[0] < 0) continue;

            List<Integer> vm = AdaptModels.findAtMatches(aligner.vanillaMn(), at, vr[0], vr[1]);
            List<Integer> fm = AdaptModels.findAtMatches(aligner.forgeMn(), at, fr[0], fr[1]);
            if (vm == null || fm == null || vm.isEmpty() || !fm.isEmpty()) continue;

            // Pick the vanilla occurrence(s) to replace
            int vIdx = (at.ordinal >= 0 && at.ordinal < vm.size()) ? vm.get(at.ordinal) : vm.get(0);
            BytecodeAligner.ReplacementCandidate cand = aligner.findReplacementInHunk(vIdx, fr[0], fr[1]);
            if (cand == null) return null;

            AbstractInsnNode vInsn = aligner.vanillaMn().instructions.get(vIdx);
            AbstractInsnNode fInsn = cand.insn();

            // Determine whether direct annotation rewrite or bridge adaptation is needed
            if ("@Inject".equals(annType) || "@ModifyExpressionValue".equals(annType) || "@ModifyVariable".equals(annType)) {
                rewriteAtNode(at.node, at.value, fInsn, cand.ordinalInSlice());
                anyRetargeted = true;
                appendDetail(detail, at.target, formatTarget(fInsn), cand.ordinalInSlice(), false);
            } else if ("@ModifyArg".equals(annType)) {
                if (!adaptModifyArg(handlerMn, injectorAnn, at, vInsn, fInsn, cand.ordinalInSlice(), aligner)) {
                    return null;
                }
                anyRetargeted = true;
                appendDetail(detail, at.target, formatTarget(fInsn), cand.ordinalInSlice(), false);
            } else if ("@ModifyArgs".equals(annType)) {
                if (!adaptModifyArgs(handlerMn, at, vInsn, fInsn, cand.ordinalInSlice())) {
                    return null;
                }
                anyRetargeted = true;
                appendDetail(detail, at.target, formatTarget(fInsn), cand.ordinalInSlice(), false);
            } else if ("@WrapOperation".equals(annType) || "@Redirect".equals(annType)
                    || "@WrapWithCondition".equals(annType) || "@ModifyReceiver".equals(annType)) {
                // Only bridge single-@At signature-bearing injectors cleanly
                if (ats.size() != 1) return null;
                MethodNode adapted = adaptSignatureBearingInjector(
                        mixinCn, handlerMn, injectorAnn, annType, at, vIdx, vInsn, fInsn, cand.ordinalInSlice(), aligner
                );
                if (adapted == null) return null;
                effHandlerName = adapted.name;
                effHandlerDesc = adapted.desc;
                anyRetargeted = true;
                appendDetail(detail, at.target, formatTarget(fInsn), cand.ordinalInSlice(), adapted != handlerMn);
            } else {
                return null;
            }
        }

        if (!anyRetargeted) return null;
        return new AdaptModels.RuleOutcome(RULE_ID, detail.toString(), effHandlerName, effHandlerDesc);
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
        AdaptModels.setAnnValue(atNode, "ordinal", fOrdinal);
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
            AbstractInsnNode fInsn,
            int fOrdinal,
            BytecodeAligner aligner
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

        // Check how every unmatched vanilla param can be supplied safely
        enum SupplyKind { FORGE_PARAM, PURE_CONST, THIS_REF, ZERO_UNUSED }
        SupplyKind[] supply = new SupplyKind[vCallParams.size()];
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
            // Cannot validly supply a parameter that the handler actively reads -> decline safely!
            return null;
        }

        // For @Redirect (no Operation), if handler ignores ALL Forge extra args and Forge call has
        // side-effect-critical extra parameters? Still fine because @Redirect replaces the call with the handler's body.
        // Build new bridge descriptor: (fCallParams..., [Operation], trailingArgs...) -> handlerReturnType
        int trailingStart = expectedPrefixLen;
        int trailingCount = hArgs.length - trailingStart;
        List<Type> bridgeArgs = new ArrayList<>(fCallParams.size() + (isWrapOp ? 1 : 0) + trailingCount);
        bridgeArgs.addAll(fCallParams);
        if (isWrapOp) {
            bridgeArgs.add(Type.getObjectType(AdaptModels.ME_OPERATION_INTERNAL));
        }
        for (int i = trailingStart; i < hArgs.length; i++) {
            bridgeArgs.add(hArgs[i]);
        }

        Type bridgeRet = Type.getReturnType(handlerMn.desc);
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

        // Demote original method to private @Unique helper and allocate bridge name
        BridgeEmitter.demoteOriginalToUniqueHelper(handlerMn, renamedOrig, injectorAnn);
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
        BridgeEmitter.emitReturn(insns, bridgeRet);

        mixinCn.methods.add(bridge);
        return bridge;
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
