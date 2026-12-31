package io.github.lijiahua1024.rotcennoc.kernel.adapt;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

import java.util.*;

/**
 * Rule 3 (R3_DELEGATE_AND_OVERLOAD):
 * Handles two structural method-level Forge changes:
 * - 3A (Delegate redirect): When Forge turned a vanilla method into a thin delegate wrapper calling
 *   a same-class Forge overload/helper that contains the original body and Mixin injection target,
 *   retargets the Mixin's {@code method} selector to the delegate (emitting a parameter-forwarding
 *   bridge if the handler captures target method parameters). Also handles thin-delegating
 *   constructors ({@code <init> -> this(...)}) where {@code @Inject(RETURN/TAIL)} would otherwise
 *   remain on a bypassed thin overload (Task 24 B1).
 * - 3B (Overload disambiguation): When an un-descriptored or multi-entry {@code method} selector
 *   matched 1 method in vanilla but now matches >1 methods in Forge because Forge added a same-name
 *   delegate overload, pins {@code method} to the exact vanilla Intermediary descriptor so the
 *   injector does not fire twice.
 */
public final class Rule3DelegateAndOverload {
    public static final String RULE_ID = "R3_DELEGATE_AND_OVERLOAD";

    private Rule3DelegateAndOverload() {}

    public record DelegateInfo(MethodNode delegateMethod, int[] delegateArgFromVanillaArg) {}

    /**
     * Checks if {@code forgeMn} is a thin wrapper (<= 24 real instructions, no branches) delegating
     * directly to another method in {@code forgeCn} with matching staticness and return type.
     * Follows chained thin-delegating constructors (up to 3 hops) when intermediate overloads also
     * delegate unconditionally to a same-class {@code <init>}.
     */
    public static DelegateInfo findThinDelegate(ClassNode forgeCn, MethodNode vanillaMn, MethodNode forgeMn) {
        DelegateInfo first = findThinDelegateSingleHop(forgeCn, vanillaMn, forgeMn);
        if (first == null || !"<init>".equals(forgeMn.name) || !"<init>".equals(first.delegateMethod().name)) {
            return first;
        }
        DelegateInfo cur = first;
        Set<String> visited = new HashSet<>();
        visited.add(forgeMn.name + forgeMn.desc);
        visited.add(cur.delegateMethod().name + cur.delegateMethod().desc);
        for (int hop = 1; hop < 3; hop++) {
            MethodNode mid = cur.delegateMethod();
            DelegateInfo next = findThinDelegateSingleHop(forgeCn, mid, mid);
            if (next == null || !"<init>".equals(next.delegateMethod().name)) {
                break;
            }
            if (!visited.add(next.delegateMethod().name + next.delegateMethod().desc)) {
                break;
            }
            int[] nextMap = next.delegateArgFromVanillaArg();
            int[] curMap = cur.delegateArgFromVanillaArg();
            int[] composed = new int[nextMap.length];
            for (int i = 0; i < nextMap.length; i++) {
                int midIdx = nextMap[i];
                composed[i] = (midIdx >= 0 && midIdx < curMap.length) ? curMap[midIdx] : -1;
            }
            cur = new DelegateInfo(next.delegateMethod(), composed);
        }
        return cur;
    }

    private static DelegateInfo findThinDelegateSingleHop(ClassNode forgeCn, MethodNode vanillaMn, MethodNode forgeMn) {
        if (forgeCn == null || vanillaMn == null || forgeMn == null || forgeMn.instructions == null) return null;
        List<AbstractInsnNode> real = AdaptModels.realInsns(forgeMn.instructions);
        if (real.isEmpty() || real.size() > 24) return null;

        MethodInsnNode call = null;
        for (AbstractInsnNode insn : real) {
            if (insn instanceof JumpInsnNode) return null; // Not a simple unconditional delegate
            if (insn instanceof MethodInsnNode min) {
                if (min.owner.equals(forgeCn.name) && !(min.name.equals(forgeMn.name) && min.desc.equals(forgeMn.desc))) {
                    if (call != null) return null; // Multiple same-class calls -> not a simple thin delegate
                    call = min;
                }
            }
        }
        if (call == null) return null;
        MethodNode target = AdaptModels.findMethod(forgeCn, call.name, call.desc);
        if (target == null) return null;

        boolean origStatic = (forgeMn.access & Opcodes.ACC_STATIC) != 0;
        boolean tgtStatic = (target.access & Opcodes.ACC_STATIC) != 0;
        if (origStatic != tgtStatic) return null;
        if (!Type.getReturnType(forgeMn.desc).equals(Type.getReturnType(target.desc))) return null;

        // Verify all vanilla parameter types appear in order (prefix or subsequence) in delegate
        Type[] vParams = Type.getArgumentTypes(vanillaMn.desc);
        Type[] dParams = Type.getArgumentTypes(target.desc);
        if (dParams.length < vParams.length) return null;
        int[] map = new int[dParams.length];
        Arrays.fill(map, -1);
        int vi = 0;
        for (int di = 0; di < dParams.length && vi < vParams.length; di++) {
            if (dParams[di].equals(vParams[vi])) {
                map[di] = vi;
                vi++;
            }
        }
        if (vi != vParams.length) return null;
        return new DelegateInfo(target, map);
    }

    /**
     * Task 24 B1: Returns {@code true} when {@code vanillaMn} is a constructor ({@code <init>})
     * that Forge turned into a pure thin delegating constructor ({@code this(...)}, with zero
     * field writes of its own) calling a richer same-class {@code <init>} overload, and the Mixin
     * handler uses {@code @Inject} at {@code RETURN} or {@code TAIL}.
     */
    public static boolean isBypassedThinConstructorInject(
            ClassNode forgeCn,
            MethodNode vanillaMn,
            MethodNode forgeMn,
            String annType,
            List<AdaptModels.AtSpec> ats
    ) {
        if (forgeCn == null || vanillaMn == null || forgeMn == null || ats == null || ats.isEmpty()) {
            return false;
        }
        if (!"@Inject".equals(annType) || !"<init>".equals(vanillaMn.name)) {
            return false;
        }
        boolean hasReturnOrTail = false;
        for (AdaptModels.AtSpec at : ats) {
            if (at != null && ("RETURN".equals(at.value) || "TAIL".equals(at.value))) {
                hasReturnOrTail = true;
                break;
            }
        }
        if (!hasReturnOrTail) {
            return false;
        }
        for (AbstractInsnNode insn : AdaptModels.realInsns(forgeMn.instructions)) {
            if (insn.getOpcode() == Opcodes.PUTFIELD || insn.getOpcode() == Opcodes.PUTSTATIC) {
                return false;
            }
        }
        if (vanillaMn != forgeMn && vanillaMn.instructions != null && vanillaMn.instructions.size() > 0) {
            boolean vanillaWritesField = false;
            boolean vanillaSelfDelegates = false;
            for (AbstractInsnNode insn : AdaptModels.realInsns(vanillaMn.instructions)) {
                if (insn.getOpcode() == Opcodes.PUTFIELD || insn.getOpcode() == Opcodes.PUTSTATIC) {
                    vanillaWritesField = true;
                } else if (insn instanceof MethodInsnNode min
                        && min.getOpcode() == Opcodes.INVOKESPECIAL
                        && "<init>".equals(min.name)
                        && forgeCn.name.equals(min.owner)) {
                    vanillaSelfDelegates = true;
                }
            }
            if (vanillaSelfDelegates && !vanillaWritesField) {
                return false;
            }
        }
        DelegateInfo del = findThinDelegate(forgeCn, vanillaMn, forgeMn);
        if (del == null || !"<init>".equals(del.delegateMethod().name)) {
            return false;
        }
        MethodNode targetInit = del.delegateMethod();
        boolean delegateWritesField = false;
        for (AbstractInsnNode insn : AdaptModels.realInsns(targetInit.instructions)) {
            if (insn.getOpcode() == Opcodes.PUTFIELD || insn.getOpcode() == Opcodes.PUTSTATIC) {
                delegateWritesField = true;
                break;
            }
        }
        int fReal = AdaptModels.realInsns(forgeMn.instructions).size();
        int dReal = AdaptModels.realInsns(targetInit.instructions).size();
        return delegateWritesField || dReal >= fReal + 2;
    }

    public static AdaptModels.RuleOutcome apply(
            ClassNode mixinCn,
            MethodNode handlerMn,
            AnnotationNode injectorAnn,
            String annType,
            ClassNode vanillaCn,
            ClassNode forgeCn,
            MethodNode vanillaMn,
            MethodNode forgeMn,
            AdaptModels.Refmap refmap,
            boolean defaultRemap
    ) {
        if ("@Overwrite".equals(annType) || "@WrapMethod".equals(annType)) {
            return null;
        }
        Boolean annRemapObj = (Boolean) AdaptModels.getAnnValue(injectorAnn, "remap");
        boolean remap = annRemapObj != null ? annRemapObj : defaultRemap;

        List<String> rawSelectors = extractRawMethods(injectorAnn);
        Set<String> vanillaMatchedSigs = new LinkedHashSet<>();
        Set<String> forgeMatchedSigs = new LinkedHashSet<>();
        for (String raw : rawSelectors) {
            String sel = remap ? refmap.remap(mixinCn.name, raw) : raw;
            for (MethodNode vm : AdaptModels.resolveTargetMethods(vanillaCn, sel, null)) {
                vanillaMatchedSigs.add(vm.name + vm.desc);
            }
            for (MethodNode fm : AdaptModels.resolveTargetMethods(forgeCn, sel, null)) {
                forgeMatchedSigs.add(fm.name + fm.desc);
            }
        }

        // 3A: Thin delegate redirect when Forge turned a single matched vanillaMn into a thin wrapper calling an overload
        if (vanillaMatchedSigs.size() <= 1) {
            DelegateInfo del = findThinDelegate(forgeCn, vanillaMn, forgeMn);
            if (del != null && !hasExistingSiblingInjectorOnDelegate(
                    mixinCn, handlerMn, forgeCn, del.delegateMethod(), refmap, defaultRemap)) {
                if (hasOptionalSiblingDelegateBridge(mixinCn, handlerMn, injectorAnn, del.delegateMethod(), forgeCn, refmap, defaultRemap)) {
                    return null;
                }
                boolean needsDelegate = needsDelegateRedirect(
                        forgeCn, vanillaMn, forgeMn, del.delegateMethod(), injectorAnn, annType, handlerMn, refmap, mixinCn.name, remap
                );
                if (needsDelegate) {
                    return applyDelegateRedirect(mixinCn, handlerMn, injectorAnn, annType, vanillaMn, del, refmap, defaultRemap);
                }
            }
        }

        // 3B: Overload disambiguation — selector matched 1 (or N) method(s) in vanilla, >N in Forge
        if (rawSelectors.isEmpty()) return null;

        if (!vanillaMatchedSigs.isEmpty() && forgeMatchedSigs.size() > vanillaMatchedSigs.size()) {
            // Confirm all vanilla-matched signatures still exist in Forge and extra ones are Forge-added overloads
            boolean allExist = true;
            for (String vs : vanillaMatchedSigs) {
                if (!forgeMatchedSigs.contains(vs)) {
                    allExist = false;
                    break;
                }
            }
            if (allExist) {
                BridgeEmitter.resolveAllToIntermediaryAndDisableRemap(injectorAnn, refmap, mixinCn.name, defaultRemap);
                List<String> pinned = new ArrayList<>(vanillaMatchedSigs);
                AdaptModels.setAnnValue(injectorAnn, "method", pinned);
                return new AdaptModels.RuleOutcome(
                        RULE_ID,
                        "disambiguated overload selector: " + forgeMatchedSigs.size() + "->" + pinned.size() + " pinned=" + pinned,
                        handlerMn.name,
                        handlerMn.desc
                );
            }
        }
        return null;
    }

    private static boolean needsDelegateRedirect(
            ClassNode forgeCn,
            MethodNode vanillaMn,
            MethodNode forgeMn,
            MethodNode delegateMn,
            AnnotationNode injectorAnn,
            String annType,
            MethodNode handlerMn,
            AdaptModels.Refmap refmap,
            String mixinInternal,
            boolean remap
    ) {
        int fReal = AdaptModels.realInsns(forgeMn.instructions).size();
        int dReal = AdaptModels.realInsns(delegateMn.instructions).size();
        boolean delegateHoldsBody = dReal >= fReal + 4;

        Map<String, AdaptModels.SliceSpec> slices = AdaptModels.parseSlices(injectorAnn, refmap, mixinInternal, remap);
        if ("@ModifyConstant".equals(annType)) {
            Object cObj = AdaptModels.getAnnValue(injectorAnn, "constant");
            List<AdaptModels.ConstantSpec> csList = new ArrayList<>();
            if (cObj instanceof AnnotationNode can) csList.add(AdaptModels.parseConstant(can));
            else if (cObj instanceof List<?> l) for (Object o : l) if (o instanceof AnnotationNode can) csList.add(AdaptModels.parseConstant(can));
            for (AdaptModels.ConstantSpec cs : csList) {
                int[] vr = AdaptModels.resolveSliceRange(vanillaMn, slices.get(cs.sliceId));
                int[] fr = AdaptModels.resolveSliceRange(forgeMn, slices.get(cs.sliceId));
                int[] dr = AdaptModels.resolveSliceRange(delegateMn, slices.get(cs.sliceId));
                if (vr == null || vr[0] < 0) continue;
                List<Integer> vm = AdaptModels.findConstantMatches(vanillaMn, cs, vr[0], vr[1]);
                List<Integer> fm = (fr != null && fr[0] >= 0) ? AdaptModels.findConstantMatches(forgeMn, cs, fr[0], fr[1]) : List.of();
                List<Integer> dm = (dr != null && dr[0] >= 0) ? AdaptModels.findConstantMatches(delegateMn, cs, dr[0], dr[1]) : List.of();
                if (vm != null && !vm.isEmpty() && (fm == null || fm.isEmpty()) && ((dm != null && !dm.isEmpty()) || delegateHoldsBody)) {
                    return true;
                }
            }
            return false;
        }

        List<AdaptModels.AtSpec> ats = AdaptModels.parseAts(injectorAnn, refmap, mixinInternal, remap);
        if ("@ModifyReturnValue".equals(annType) && ats.isEmpty()) {
            AdaptModels.AtSpec retAt = new AdaptModels.AtSpec();
            retAt.value = "RETURN";
            ats.add(retAt);
        }
        if (isBypassedThinConstructorInject(forgeCn, vanillaMn, forgeMn, annType, ats)) {
            return true;
        }
        for (AdaptModels.AtSpec at : ats) {
            if ("HEAD".equals(at.value) || "TAIL".equals(at.value)) continue;
            AdaptModels.SliceSpec sp = slices.get(at.sliceId);
            int[] vr = AdaptModels.resolveSliceRange(vanillaMn, sp);
            int[] fr = AdaptModels.resolveSliceRange(forgeMn, sp);
            int[] dr = AdaptModels.resolveSliceRange(delegateMn, sp);
            if (vr == null || vr[0] < 0) continue;
            List<Integer> vm = AdaptModels.findAtMatches(vanillaMn, at, vr[0], vr[1], annType, handlerMn);
            List<Integer> fm = (fr != null && fr[0] >= 0) ? AdaptModels.findAtMatches(forgeMn, at, fr[0], fr[1], annType, handlerMn) : List.of();
            List<Integer> dm = (dr != null && dr[0] >= 0) ? AdaptModels.findAtMatches(delegateMn, at, dr[0], dr[1], annType, handlerMn) : List.of();
            if (vm == null || vm.isEmpty()) continue;
            if (fm == null || fm.isEmpty()) {
                if ((dm != null && !dm.isEmpty()) || delegateHoldsBody) return true;
            } else if ("RETURN".equals(at.value) && vm.size() != fm.size() && dm != null && dm.size() == vm.size()) {
                return true;
            }
        }
        return false;
    }

    private static AdaptModels.RuleOutcome applyDelegateRedirect(
            ClassNode mixinCn,
            MethodNode handlerMn,
            AnnotationNode injectorAnn,
            String annType,
            MethodNode vanillaMn,
            DelegateInfo del,
            AdaptModels.Refmap refmap,
            boolean defaultRemap
    ) {
        MethodNode delegateMn = del.delegateMethod();
        String newMethodSig = delegateMn.name + delegateMn.desc;

        Type[] vParams = Type.getArgumentTypes(vanillaMn.desc);
        Type[] dParams = Type.getArgumentTypes(delegateMn.desc);
        Type[] hArgs = Type.getArgumentTypes(handlerMn.desc);

        // Check if handler captures target method parameters
        boolean capturesTargetParams = false;
        int targetParamStart = -1;
        if ("@Inject".equals(annType)) {
            int ciIdx = findCallbackInfoIdx(hArgs);
            if (ciIdx == vParams.length && vParams.length > 0) {
                capturesTargetParams = true;
                targetParamStart = 0;
            } else if (ciIdx > 0 && ciIdx != vParams.length) {
                return null;
            }
        } else if ("@ModifyReturnValue".equals(annType) || "@ModifyExpressionValue".equals(annType)
                || "@ModifyConstant".equals(annType) || "@ModifyVariable".equals(annType) || "@ModifyArg".equals(annType)) {
            // Trailing target parameters after the first (modified) arg
            if (hArgs.length >= 1 + vParams.length && vParams.length > 0 && matchesAt(hArgs, 1, vParams)) {
                capturesTargetParams = true;
                targetParamStart = 1;
            }
        }

        // First resolve all targets on injectorAnn to Intermediary and point method to delegate
        BridgeEmitter.resolveAllToIntermediaryAndDisableRemap(injectorAnn, refmap, mixinCn.name, defaultRemap);
        AdaptModels.setAnnValue(injectorAnn, "method", Collections.singletonList(newMethodSig));

        if (!capturesTargetParams || Arrays.equals(vParams, dParams)) {
            return new AdaptModels.RuleOutcome(
                    RULE_ID,
                    "redirected thin delegate " + vanillaMn.name + vanillaMn.desc + " -> " + newMethodSig,
                    handlerMn.name,
                    handlerMn.desc
            );
        }

        // Build parameter-forwarding bridge accepting delegate's parameter list and forwarding vanilla's params
        List<Type> bridgeArgs = new ArrayList<>();
        List<Integer> bridgeToOrig = new ArrayList<>();
        for (int i = 0; i < targetParamStart; i++) {
            bridgeArgs.add(hArgs[i]);
            bridgeToOrig.add(i);
        }
        int[] vParamToBridgeIdx = new int[vParams.length];
        Arrays.fill(vParamToBridgeIdx, -1);
        for (int di = 0; di < dParams.length; di++) {
            int bi = bridgeArgs.size();
            bridgeArgs.add(dParams[di]);
            int mappedVi = del.delegateArgFromVanillaArg()[di];
            if (mappedVi >= 0) {
                vParamToBridgeIdx[mappedVi] = bi;
                bridgeToOrig.add(targetParamStart + mappedVi);
            } else {
                bridgeToOrig.add(-1);
            }
        }
        int origTailStart = targetParamStart + vParams.length;
        int bridgeTailStart = bridgeArgs.size();
        for (int i = origTailStart; i < hArgs.length; i++) {
            bridgeArgs.add(hArgs[i]);
            bridgeToOrig.add(i);
        }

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
        BridgeEmitter.demoteOriginalToUniqueHelper(mixinCn, handlerMn, bridge, renamedOrig, injectorAnn);
        bridge.name = BridgeEmitter.allocateUniqueName(mixinCn, origName, bridgeDesc);
        AdaptModels.addAnnotation(bridge, injectorAnn, annVisible);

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
        for (int i = 0; i < targetParamStart; i++) {
            BridgeEmitter.emitLoad(insns, bridgeArgs.get(i), bSlots[i]);
        }
        for (int vi = 0; vi < vParams.length; vi++) {
            int bi = vParamToBridgeIdx[vi];
            BridgeEmitter.emitLoad(insns, bridgeArgs.get(bi), bSlots[bi]);
        }
        for (int t = 0; t < hArgs.length - origTailStart; t++) {
            int bi = bridgeTailStart + t;
            BridgeEmitter.emitLoad(insns, bridgeArgs.get(bi), bSlots[bi]);
        }
        BridgeEmitter.emitCallHelper(insns, mixinCn, handlerMn);
        BridgeEmitter.emitReturn(insns, retType);
        mixinCn.methods.add(bridge);

        return new AdaptModels.RuleOutcome(
                RULE_ID,
                "redirected thin delegate " + vanillaMn.name + vanillaMn.desc + " -> " + newMethodSig + " (bridged)",
                bridge.name,
                bridge.desc
        );
    }

    private static boolean hasExistingSiblingInjectorOnDelegate(
            ClassNode mixinCn,
            MethodNode currentHandler,
            ClassNode forgeCn,
            MethodNode delegateMn,
            AdaptModels.Refmap refmap,
            boolean defaultRemap
    ) {
        if (mixinCn == null || mixinCn.methods == null || currentHandler == null
                || forgeCn == null || delegateMn == null) {
            return false;
        }
        for (MethodNode otherMn : mixinCn.methods) {
            if (otherMn == null || otherMn == currentHandler) continue;
            if (!methodInvokesIntraClassTarget(otherMn, mixinCn.name, currentHandler.name, currentHandler.desc)) {
                continue;
            }
            for (AnnotationNode otherAnn : AdaptModels.allAnnotations(otherMn)) {
                if (!AdaptModels.MIXIN_ANNS.containsKey(otherAnn.desc)) continue;
                Boolean otherRemapObj = (Boolean) AdaptModels.getAnnValue(otherAnn, "remap");
                boolean otherRemap = otherRemapObj != null ? otherRemapObj : defaultRemap;
                for (String raw : extractRawMethods(otherAnn)) {
                    String sel = otherRemap ? refmap.remap(mixinCn.name, raw) : raw;
                    for (MethodNode fm : AdaptModels.resolveTargetMethods(forgeCn, sel, null)) {
                        if (delegateMn.name.equals(fm.name) && delegateMn.desc.equals(fm.desc)) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private static boolean methodInvokesIntraClassTarget(
            MethodNode callerMn,
            String ownerInternal,
            String targetName,
            String targetDesc
    ) {
        if (callerMn.instructions == null) return false;
        for (AbstractInsnNode insn = callerMn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode min
                    && ownerInternal.equals(min.owner)
                    && targetName.equals(min.name)
                    && targetDesc.equals(min.desc)) {
                return true;
            }
        }
        return false;
    }

    private static int findCallbackInfoIdx(Type[] args) {
        for (int i = 0; i < args.length; i++) {
            if (args[i].getDescriptor().contains("CallbackInfo")) return i;
        }
        return -1;
    }

    private static boolean matchesAt(Type[] haystack, int offset, Type[] needle) {
        for (int i = 0; i < needle.length; i++) {
            if (!haystack[offset + i].equals(needle[i])) return false;
        }
        return true;
    }

    private static boolean hasOptionalSiblingDelegateBridge(
            ClassNode mixinCn,
            MethodNode handlerMn,
            AnnotationNode injectorAnn,
            MethodNode delegateMn,
            ClassNode forgeCn,
            AdaptModels.Refmap refmap,
            boolean defaultRemap
    ) {
        if (!Integer.valueOf(0).equals(AdaptModels.getAnnValue(injectorAnn, "require"))) {
            return false;
        }
        if (mixinCn == null || mixinCn.methods == null || delegateMn == null) {
            return false;
        }
        String delegateSig = delegateMn.name + delegateMn.desc;
        for (MethodNode other : mixinCn.methods) {
            if (other == handlerMn || other.instructions == null) continue;
            boolean callsHandler = false;
            for (AbstractInsnNode insn = other.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode min
                        && mixinCn.name.equals(min.owner)
                        && handlerMn.name.equals(min.name)
                        && handlerMn.desc.equals(min.desc)) {
                    callsHandler = true;
                    break;
                }
            }
            if (!callsHandler) continue;
            for (AnnotationNode ann : AdaptModels.allAnnotations(other)) {
                if (!AdaptModels.MIXIN_ANNS.containsKey(ann.desc)) continue;
                Boolean ar = (Boolean) AdaptModels.getAnnValue(ann, "remap");
                boolean rem = ar != null ? ar : defaultRemap;
                for (String raw : extractRawMethods(ann)) {
                    String sel = rem ? refmap.remap(mixinCn.name, raw) : raw;
                    for (MethodNode fm : AdaptModels.resolveTargetMethods(forgeCn, sel, null)) {
                        if (delegateSig.equals(fm.name + fm.desc)) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private static List<String> extractRawMethods(AnnotationNode ann) {
        List<String> out = new ArrayList<>();
        Object mObj = AdaptModels.getAnnValue(ann, "method");
        if (mObj instanceof String s && !s.isEmpty()) out.add(s);
        else if (mObj instanceof List<?> list) {
            for (Object o : list) if (o instanceof String s && !s.isEmpty()) out.add(s);
        }
        return out;
    }
}
