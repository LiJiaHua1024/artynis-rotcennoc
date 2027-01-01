package io.github.lijiahua1024.rotcennoc.kernel.adapt;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.Frame;

import java.util.*;

/**
 * Rule 4 (R4_LOCAL_CAPTURE_AND_LVT):
 * Adapts LVT/local-variable conflicts caused by Forge adding, removing, or shifting local variables:
 * - 4A (@Inject LocalCapture -> MixinExtras @Local bridge): Converts broken LocalCapture
 *   (CAPTURE_FAILHARD/FAILSOFT/FAILEXCEPTION/PRINT) into NO_CAPTURE + bridge method that drops
 *   unread captured locals and binds every actually-read captured local via @Local(index = fSlot).
 * - 4B (@ModifyVariable & MixinExtras @Local slot/ordinal pinning): Remaps shifted or newly
 *   ambiguous @ModifyVariable / @Local targets onto the exact aligned Forge LVT slot index.
 */
public final class Rule4LocalCaptureAndLvt {
    public static final String RULE_ID = "R4_LOCAL_CAPTURE_AND_LVT";

    private static final Map<String, String> LOCAL_REF_TO_PRIMITIVE = Map.of(
            "Lcom/llamalad7/mixinextras/sugar/ref/LocalBooleanRef;", "Z",
            "Lcom/llamalad7/mixinextras/sugar/ref/LocalByteRef;", "B",
            "Lcom/llamalad7/mixinextras/sugar/ref/LocalCharRef;", "C",
            "Lcom/llamalad7/mixinextras/sugar/ref/LocalShortRef;", "S",
            "Lcom/llamalad7/mixinextras/sugar/ref/LocalIntRef;", "I",
            "Lcom/llamalad7/mixinextras/sugar/ref/LocalLongRef;", "J",
            "Lcom/llamalad7/mixinextras/sugar/ref/LocalFloatRef;", "F",
            "Lcom/llamalad7/mixinextras/sugar/ref/LocalDoubleRef;", "D"
    );

    private Rule4LocalCaptureAndLvt() {}

    public static AdaptModels.RuleOutcome apply(
            ClassNode mixinCn,
            MethodNode handlerMn,
            AnnotationNode injectorAnn,
            String annType,
            BytecodeAligner aligner,
            AdaptModels.Refmap refmap,
            boolean defaultRemap,
            boolean mixinExtrasAvailable,
            int vAnchorRawIdx,
            int fAnchorRawIdx,
            String anchorAtValue,
            String anchorShift
    ) {
        if ("@Overwrite".equals(annType) || "@WrapMethod".equals(annType) || "@ModifyConstant".equals(annType)) {
            return null;
        }
        if (vAnchorRawIdx < 0 || fAnchorRawIdx < 0) return null;

        Frame<BasicValue>[] vFrames = aligner.vanillaFrames();
        Frame<BasicValue>[] fFrames = aligner.forgeFrames();
        if (vFrames == null || fFrames == null) return null;

        int vi = BytecodeAligner.frameIndexForAt(aligner.vanillaMn(), vFrames, vAnchorRawIdx, anchorAtValue, anchorShift);
        int fi = BytecodeAligner.frameIndexForAt(aligner.forgeMn(), fFrames, fAnchorRawIdx, anchorAtValue, anchorShift);
        if (vi < 0 || vi >= vFrames.length || vFrames[vi] == null
                || fi < 0 || fi >= fFrames.length || fFrames[fi] == null) {
            return null;
        }

        // 4A: @Inject with broken LocalCapture
        if ("@Inject".equals(annType) && mixinExtrasAvailable) {
            Object locObj = AdaptModels.getAnnValue(injectorAnn, "locals");
            if (locObj instanceof String[] arr && arr.length == 2 && !"NO_CAPTURE".equals(arr[1])) {
                AdaptModels.RuleOutcome lcRes = adaptLocalCapture(
                        mixinCn, handlerMn, injectorAnn, aligner, vFrames[vi], fFrames[fi], vi, fi
                );
                if (lcRes != null) {
                    return lcRes;
                }
            }
        }

        // 4B-1: @ModifyVariable index/ordinal/count adaptation
        if ("@ModifyVariable".equals(annType)) {
            AdaptModels.RuleOutcome mvRes = adaptModifyVariable(
                    handlerMn, injectorAnn, aligner, vFrames[vi], fFrames[fi], vi, fi, vAnchorRawIdx, fAnchorRawIdx, anchorAtValue
            );
            if (mvRes != null) {
                return mvRes;
            }
        }

        // 4B-2: MixinExtras @Local parameter adaptation
        AdaptModels.RuleOutcome localRes = adaptLocalParams(handlerMn, aligner, vFrames[vi], fFrames[fi], vi, fi);
        if (localRes != null) {
            return localRes;
        }

        return null;
    }

    private static AdaptModels.RuleOutcome adaptLocalCapture(
            ClassNode mixinCn,
            MethodNode handlerMn,
            AnnotationNode injectorAnn,
            BytecodeAligner aligner,
            Frame<BasicValue> vFrame,
            Frame<BasicValue> fFrame,
            int vFrameIdx,
            int fFrameIdx
    ) {
        Type[] hArgs = Type.getArgumentTypes(handlerMn.desc);
        int ciIdx = -1;
        for (int p = 0; p < hArgs.length; p++) {
            if (hArgs[p].getDescriptor().contains("CallbackInfo")) {
                ciIdx = p;
                break;
            }
        }
        if (ciIdx < 0) return null;

        // Captured locals sit right after CallbackInfo, stopping before any MixinExtras sugar param
        int capStart = ciIdx + 1;
        int capEnd = capStart;
        while (capEnd < hArgs.length && !hasMixinExtrasSugarParamAnn(handlerMn, capEnd)) {
            capEnd++;
        }
        int capCount = capEnd - capStart;
        if (capCount <= 0) return null;

        int firstLocal = AdaptModels.firstNonParamSlot(aligner.vanillaMn());
        List<Integer> vLiveSlots = liveNonTopSlots(vFrame, firstLocal);
        List<Integer> fLiveSlots = liveNonTopSlots(fFrame, firstLocal);

        // Check if LVT prefix actually changed — either in types OR in slot indices (a Forge-inserted
        // local in a sibling branch can push live slot indices upward even while appearing TOP here).
        List<String> vPrefix = slotTypes(vFrame, vLiveSlots, capCount);
        List<String> fPrefix = slotTypes(fFrame, fLiveSlots, capCount);
        boolean sameSlots = vLiveSlots.size() >= capCount && fLiveSlots.size() >= capCount
                && vLiveSlots.subList(0, capCount).equals(fLiveSlots.subList(0, capCount));
        if (vPrefix.equals(fPrefix) && sameSlots) {
            return null;
        }
        if (vLiveSlots.size() < capCount) {
            return null;
        }

        BytecodeAligner.ParamUsage[] usage = BytecodeAligner.analyzeHandlerParamUsage(handlerMn);

        // For each captured local param, resolve its Forge slot if READ, or mark dropped if UNUSED
        int[] mappedForgeSlot = new int[capCount];
        Arrays.fill(mappedForgeSlot, -1);
        int droppedCount = 0;
        int boundCount = 0;
        for (int c = 0; c < capCount; c++) {
            int pIdx = capStart + c;
            if (usage[pIdx] == BytecodeAligner.ParamUsage.UNUSED) {
                droppedCount++;
                continue;
            }
            int vSlot = vLiveSlots.get(c);
            String wantedDesc = hArgs[pIdx].getDescriptor();
            int fSlot = aligner.matchLocalSlot(vFrameIdx, fFrameIdx, vSlot, wantedDesc);
            if (fSlot < 0) {
                // An actually-read captured local has no unambiguous Forge slot -> decline safely!
                return null;
            }
            mappedForgeSlot[c] = fSlot;
            boundCount++;
        }

        // Build bridge method signature:
        // [0..ciIdx] + [one @Local(index=fSlot) per bound captured local] + [capEnd..hArgs.length-1]
        List<Type> bridgeArgs = new ArrayList<>();
        List<Integer> bridgeToOrig = new ArrayList<>();
        Map<Integer, Integer> bridgeParamToLocalIndex = new LinkedHashMap<>();

        for (int i = 0; i <= ciIdx; i++) {
            bridgeArgs.add(hArgs[i]);
            bridgeToOrig.add(i);
        }
        int[] capToBridgeParamIdx = new int[capCount];
        Arrays.fill(capToBridgeParamIdx, -1);
        for (int c = 0; c < capCount; c++) {
            if (mappedForgeSlot[c] >= 0) {
                int bi = bridgeArgs.size();
                capToBridgeParamIdx[c] = bi;
                bridgeArgs.add(hArgs[capStart + c]);
                bridgeToOrig.add(-1);
                bridgeParamToLocalIndex.put(bi, mappedForgeSlot[c]);
            }
        }
        int bridgeSugarStart = bridgeArgs.size();
        for (int i = capEnd; i < hArgs.length; i++) {
            bridgeArgs.add(hArgs[i]);
            bridgeToOrig.add(i);
        }

        // Update @Inject annotation to locals = NO_CAPTURE
        AdaptModels.setAnnValue(injectorAnn, "locals", new String[]{AdaptModels.LOCAL_CAPTURE_DESC, "NO_CAPTURE"});

        Type retType = Type.getReturnType(handlerMn.desc);
        String bridgeDesc = Type.getMethodDescriptor(retType, bridgeArgs.toArray(new Type[0]));
        String origName = handlerMn.name;
        int origAccess = handlerMn.access;
        boolean annVisible = AdaptModels.isAnnotationVisible(handlerMn, injectorAnn);
        String renamedOrig = BridgeEmitter.allocateOrigName(mixinCn, origName, handlerMn.desc);

        MethodNode bridge = new MethodNode(Opcodes.ASM9, origAccess, "", bridgeDesc, null,
                handlerMn.exceptions != null ? handlerMn.exceptions.toArray(new String[0]) : null);
        int[] b2o = bridgeToOrig.stream().mapToInt(Integer::intValue).toArray();
        BridgeEmitter.copyParameterAnnotations(handlerMn, bridge, b2o);

        // Attach @Local(index = fSlot) on every bound local parameter.
        // MixinExtras @Local has @Retention(RetentionPolicy.CLASS), and SugarInjector reads
        // MethodNode.invisibleParameterAnnotations exclusively (never visibleParameterAnnotations).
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

        BridgeEmitter.demoteOriginalToUniqueHelper(mixinCn, handlerMn, bridge, renamedOrig, injectorAnn);
        bridge.name = BridgeEmitter.allocateUniqueName(mixinCn, origName, bridgeDesc);
        AdaptModels.addAnnotation(bridge, injectorAnn, annVisible);

        // Emit bridge instructions
        int[] bSlots = new int[bridgeArgs.size()];
        int slot = ((bridge.access & Opcodes.ACC_STATIC) != 0) ? 0 : 1;
        for (int i = 0; i < bridgeArgs.size(); i++) {
            bSlots[i] = slot;
            slot += bridgeArgs.get(i).getSize();
        }

        InsnList insns = bridge.instructions;
        if ((bridge.access & Opcodes.ACC_STATIC) == 0) {
            insns.add(new VarInsnNode(Opcodes.ALOAD, 0));
        }
        for (int i = 0; i <= ciIdx; i++) {
            BridgeEmitter.emitLoad(insns, bridgeArgs.get(i), bSlots[i]);
        }
        for (int c = 0; c < capCount; c++) {
            int bi = capToBridgeParamIdx[c];
            if (bi >= 0) {
                BridgeEmitter.emitLoad(insns, bridgeArgs.get(bi), bSlots[bi]);
            } else {
                BridgeEmitter.emitDefaultValue(insns, hArgs[capStart + c]);
            }
        }
        for (int t = 0; t < hArgs.length - capEnd; t++) {
            int bi = bridgeSugarStart + t;
            BridgeEmitter.emitLoad(insns, bridgeArgs.get(bi), bSlots[bi]);
        }
        BridgeEmitter.emitCallHelper(insns, mixinCn, handlerMn);
        BridgeEmitter.emitReturn(insns, retType);
        mixinCn.methods.add(bridge);

        return new AdaptModels.RuleOutcome(
                RULE_ID,
                "LocalCapture -> @Local bridge (bound=" + boundCount + " droppedUnread=" + droppedCount + " slots=" + bridgeParamToLocalIndex.values() + ")",
                bridge.name,
                bridge.desc
        );
    }

    private static AdaptModels.RuleOutcome adaptModifyVariable(
            MethodNode handlerMn,
            AnnotationNode injectorAnn,
            BytecodeAligner aligner,
            Frame<BasicValue> vFrame,
            Frame<BasicValue> fFrame,
            int vFrameIdx,
            int fFrameIdx,
            int vAnchorRawIdx,
            int fAnchorRawIdx,
            String anchorAtValue
    ) {
        Boolean argsOnly = (Boolean) AdaptModels.getAnnValue(injectorAnn, "argsOnly");
        if (Boolean.TRUE.equals(argsOnly)) return null;
        if (AdaptModels.getAnnValue(injectorAnn, "name") != null) return null;

        Type targetType = Type.getReturnType(handlerMn.desc);
        String targetDesc = targetType.getDescriptor();
        Integer varIndex = (Integer) AdaptModels.getAnnValue(injectorAnn, "index");
        Integer varOrdinal = (Integer) AdaptModels.getAnnValue(injectorAnn, "ordinal");

        // Special high-precision case: implicit @ModifyVariable (no index/ordinal) targeting
        // INVOKE_ASSIGN. Sponge Mixin's Locals.getLocalsAt can see multiple candidate slots of
        // the same type across sibling branches (even when ASM frames show 1 live slot), whereas
        // the variable assigned by INVOKE_ASSIGN is unambiguously the immediate *STORE after fAnchorRawIdx.
        if ((varIndex == null || varIndex < 0) && (varOrdinal == null || varOrdinal < 0) && "INVOKE_ASSIGN".equals(anchorAtValue)) {
            int storeSlot = findImmediateStoreSlotAfter(aligner.forgeMn(), fAnchorRawIdx, targetType);
            if (storeSlot >= 0 && BytecodeAligner.localTypeMatches(BytecodeAligner.slotType(fFrame, storeSlot), targetDesc)) {
                List<Integer> fAll = BytecodeAligner.matchingSlots(fFrame, targetDesc, 0);
                int vStoreSlot = findImmediateStoreSlotAfter(aligner.vanillaMn(), vAnchorRawIdx, targetType);
                int distinctForgeSlots = countDistinctTypedSlotsInMethod(aligner.forgeMn(), targetType);
                if (fAll.size() != 1 || storeSlot != vStoreSlot || distinctForgeSlots > 1) {
                    AdaptModels.setAnnValue(injectorAnn, "index", storeSlot);
                    AdaptModels.removeAnnValue(injectorAnn, "ordinal");
                    return new AdaptModels.RuleOutcome(
                            RULE_ID,
                            "@ModifyVariable INVOKE_ASSIGN pinned to assigned slot " + storeSlot + " (" + targetDesc
                                    + ", frameCandidates=" + fAll.size() + ", methodSlots=" + distinctForgeSlots + ")",
                            handlerMn.name,
                            handlerMn.desc
                    );
                }
            }
        }

        int vSlot = -1;
        boolean needsAdapt = false;
        if (varIndex != null && varIndex >= 0) {
            String vt = BytecodeAligner.slotType(vFrame, varIndex);
            String ft = BytecodeAligner.slotType(fFrame, varIndex);
            if (!Objects.equals(vt, ft) && BytecodeAligner.localTypeMatches(vt, targetDesc)) {
                vSlot = varIndex;
                needsAdapt = true;
            }
        } else {
            List<Integer> vAll = BytecodeAligner.matchingSlots(vFrame, targetDesc, 0);
            List<Integer> fAll = BytecodeAligner.matchingSlots(fFrame, targetDesc, 0);
            if (varOrdinal != null && varOrdinal >= 0) {
                // Skip if the same ordinal already resolves to the exact same slot in Forge
                if (varOrdinal < vAll.size() && varOrdinal < fAll.size() && vAll.get(varOrdinal).equals(fAll.get(varOrdinal))) {
                    return null;
                }
                if (varOrdinal < vAll.size() && (vAll.size() != fAll.size() || varOrdinal >= fAll.size())) {
                    vSlot = vAll.get(varOrdinal);
                    needsAdapt = true;
                }
            } else if (vAll.size() == 1 && fAll.size() != 1) {
                vSlot = vAll.get(0);
                needsAdapt = true;
            }
        }
        if (!needsAdapt || vSlot < 0) return null;

        int fSlot = aligner.matchLocalSlot(vFrameIdx, fFrameIdx, vSlot, targetDesc);
        if (fSlot < 0) return null;

        // Avoid pinning a single index when the @At has no ordinal and matches multiple sites in the
        // target method (different sites may store into different LVT slots, causing 2->1 drops).
        if (varIndex == null) {
            List<AdaptModels.AtSpec> ats = AdaptModels.parseAts(injectorAnn, AdaptModels.Refmap.empty(), "", false);
            if (ats.size() == 1 && ats.get(0).ordinal < 0) {
                List<Integer> fAtSites = AdaptModels.findAtMatches(
                        aligner.forgeMn(), ats.get(0), 0, aligner.forgeMn().instructions.size() - 1, "@ModifyVariable", handlerMn
                );
                if (fAtSites != null && fAtSites.size() > 1) {
                    // Only pin if fSlot has the target type at EVERY matching injection site in Forge
                    Frame<BasicValue>[] fFramesAll = aligner.forgeFrames();
                    if (fFramesAll != null) {
                        for (int siteRaw : fAtSites) {
                            int fiSite = BytecodeAligner.frameIndexForAt(aligner.forgeMn(), fFramesAll, siteRaw, ats.get(0).value, ats.get(0).shift);
                            if (fiSite < 0 || fiSite >= fFramesAll.length || fFramesAll[fiSite] == null
                                    || !BytecodeAligner.localTypeMatches(BytecodeAligner.slotType(fFramesAll[fiSite], fSlot), targetDesc)) {
                                return null;
                            }
                        }
                    }
                }
            }
        }

        AdaptModels.setAnnValue(injectorAnn, "index", fSlot);
        AdaptModels.removeAnnValue(injectorAnn, "ordinal");
        return new AdaptModels.RuleOutcome(
                RULE_ID,
                "@ModifyVariable slot " + vSlot + "->" + fSlot + " (" + targetDesc + ")",
                handlerMn.name,
                handlerMn.desc
        );
    }

    private static AdaptModels.RuleOutcome adaptLocalParams(
            MethodNode handlerMn,
            BytecodeAligner aligner,
            Frame<BasicValue> vFrame,
            Frame<BasicValue> fFrame,
            int vFrameIdx,
            int fFrameIdx
    ) {
        Type[] hArgs = Type.getArgumentTypes(handlerMn.desc);
        boolean changed = false;
        StringBuilder detail = new StringBuilder();

        for (int p = 0; p < hArgs.length; p++) {
            AnnotationNode lann = findParamAnnotation(handlerMn, p, AdaptModels.ME_LOCAL_DESC);
            if (lann == null) continue;
            Boolean argsOnly = (Boolean) AdaptModels.getAnnValue(lann, "argsOnly");
            if (Boolean.TRUE.equals(argsOnly)) continue;

            String pDesc = hArgs[p].getDescriptor();
            String wantedDesc = pDesc;
            if (LOCAL_REF_TO_PRIMITIVE.containsKey(pDesc)) {
                wantedDesc = LOCAL_REF_TO_PRIMITIVE.get(pDesc);
            } else if (pDesc.contains("mixinextras/sugar/ref/")) {
                // Generic LocalRef<T> without primitive specialization: skip unless explicit index
                Integer idx = (Integer) AdaptModels.getAnnValue(lann, "index");
                if (idx == null || idx < 0) continue;
                String vt = BytecodeAligner.slotType(vFrame, idx);
                if ("TOP".equals(vt) || "OOB".equals(vt) || "REF".equals(vt)) continue;
                wantedDesc = vt;
            }

            Integer lIndex = (Integer) AdaptModels.getAnnValue(lann, "index");
            Integer lOrd = (Integer) AdaptModels.getAnnValue(lann, "ordinal");
            int vSlot = -1;
            boolean needsAdapt = false;

            if (lIndex != null && lIndex >= 0) {
                String vt = BytecodeAligner.slotType(vFrame, lIndex);
                String ft = BytecodeAligner.slotType(fFrame, lIndex);
                if (!Objects.equals(vt, ft) && BytecodeAligner.localTypeMatches(vt, wantedDesc)) {
                    vSlot = lIndex;
                    needsAdapt = true;
                }
            } else {
                List<Integer> vAll = BytecodeAligner.matchingSlots(vFrame, wantedDesc, 0);
                List<Integer> fAll = BytecodeAligner.matchingSlots(fFrame, wantedDesc, 0);
                if (vAll.size() != fAll.size()) {
                    if (lOrd != null && lOrd >= 0 && lOrd < vAll.size()) {
                        int candV = vAll.get(lOrd);
                        int candF = (lOrd < fAll.size()) ? fAll.get(lOrd) : -1;
                        int firstLocal = AdaptModels.firstNonParamSlot(aligner.vanillaMn());
                        if (!(candV == candF && candV < firstLocal)) {
                            vSlot = candV;
                            needsAdapt = true;
                        }
                    } else if (vAll.size() == 1 && fAll.size() != 1) {
                        vSlot = vAll.get(0);
                        needsAdapt = true;
                    }
                }
            }

            if (!needsAdapt || vSlot < 0) continue;
            int fSlot = aligner.matchLocalSlot(vFrameIdx, fFrameIdx, vSlot, wantedDesc);
            if (fSlot < 0) return null;

            AdaptModels.setAnnValue(lann, "index", fSlot);
            AdaptModels.removeAnnValue(lann, "ordinal");
            changed = true;
            if (!detail.isEmpty()) detail.append("; ");
            detail.append("@Local param#").append(p).append(" slot ").append(vSlot).append("->").append(fSlot);
        }

        if (!changed) return null;
        return new AdaptModels.RuleOutcome(RULE_ID, detail.toString(), handlerMn.name, handlerMn.desc);
    }

    private static int findImmediateStoreSlotAfter(MethodNode mn, int rawIdx, Type targetType) {
        if (mn == null || targetType == null || targetType.getSort() == Type.VOID) return -1;
        int wantOp = targetType.getOpcode(Opcodes.ISTORE);
        int realSteps = 0;
        for (int i = rawIdx + 1; i < mn.instructions.size() && realSteps < 16; i++) {
            AbstractInsnNode insn = mn.instructions.get(i);
            int op = insn.getOpcode();
            if (op < 0) continue;
            realSteps++;
            if (insn instanceof VarInsnNode vin && op == wantOp) {
                return vin.var;
            }
            if (op == Opcodes.RETURN || (op >= Opcodes.IRETURN && op <= Opcodes.ARETURN) || op == Opcodes.ATHROW) {
                return -1;
            }
        }
        return -1;
    }

    private static int countDistinctTypedSlotsInMethod(MethodNode mn, Type targetType) {
        if (mn == null || mn.instructions == null || targetType == null || targetType.getSort() == Type.VOID) return 0;
        int storeOp = targetType.getOpcode(Opcodes.ISTORE);
        Set<Integer> slots = new HashSet<>();
        int slot = ((mn.access & Opcodes.ACC_STATIC) != 0) ? 0 : 1;
        for (Type pt : Type.getArgumentTypes(mn.desc)) {
            if (BytecodeAligner.localTypeMatches(pt.getDescriptor(), targetType.getDescriptor())) {
                slots.add(slot);
            }
            slot += pt.getSize();
        }
        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof VarInsnNode vin && vin.getOpcode() == storeOp) {
                slots.add(vin.var);
            }
        }
        return slots.size();
    }

    private static List<Integer> liveNonTopSlots(Frame<BasicValue> f, int firstLocal) {
        List<Integer> out = new ArrayList<>();
        for (int s = firstLocal; s < f.getLocals(); s++) {
            BasicValue v = f.getLocal(s);
            if (v == null || v == BasicValue.UNINITIALIZED_VALUE) continue;
            out.add(s);
            if (v.getSize() == 2) s++;
        }
        return out;
    }

    private static List<String> slotTypes(Frame<BasicValue> f, List<Integer> slots, int limit) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < Math.min(limit, slots.size()); i++) {
            out.add(BytecodeAligner.slotType(f, slots.get(i)));
        }
        return out;
    }

    private static boolean hasMixinExtrasSugarParamAnn(MethodNode mn, int paramIdx) {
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

    private static AnnotationNode findParamAnnotation(MethodNode mn, int paramIdx, String desc) {
        if (mn.visibleParameterAnnotations != null && paramIdx < mn.visibleParameterAnnotations.length
                && mn.visibleParameterAnnotations[paramIdx] != null) {
            for (AnnotationNode an : mn.visibleParameterAnnotations[paramIdx]) {
                if (desc.equals(an.desc)) return an;
            }
        }
        if (mn.invisibleParameterAnnotations != null && paramIdx < mn.invisibleParameterAnnotations.length
                && mn.invisibleParameterAnnotations[paramIdx] != null) {
            for (AnnotationNode an : mn.invisibleParameterAnnotations[paramIdx]) {
                if (desc.equals(an.desc)) return an;
            }
        }
        return null;
    }
}
