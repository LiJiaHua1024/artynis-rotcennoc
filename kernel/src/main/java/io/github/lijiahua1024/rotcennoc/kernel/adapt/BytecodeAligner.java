package io.github.lijiahua1024.rotcennoc.kernel.adapt;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;

import java.util.*;

/**
 * Structural bytecode aligner comparing a vanilla Intermediary MethodNode against its
 * Forge-patched Intermediary MethodNode. Provides:
 * - Anchored LCS instruction alignment and diff-hunk extraction
 * - Same-hunk replacement INVOKE/FIELD/constant discovery
 * - Occurrence alignment for RETURN/INVOKE/FIELD/STORE/LOAD
 * - Exact-type ASM LVT frame analysis and def-site local slot matching
 * - Vanilla call argument constant extraction and Mixin handler parameter usage analysis
 *
 * Strictly structural: contains zero third-party mod IDs or class names.
 */
public final class BytecodeAligner {

    public record Hunk(int vRawLo, int vRawHi, int fRawLo, int fRawHi, int vRealLo, int vRealHi, int fRealLo, int fRealHi) {}

    public record ReplacementCandidate(
            int fRawIdx,
            AbstractInsnNode insn,
            boolean isField,
            int score,
            int ordinalInSlice,
            int totalInSlice,
            int conversionOpcode
    ) {
        public ReplacementCandidate(int fRawIdx, AbstractInsnNode insn, boolean isField, int score, int ordinalInSlice) {
            this(fRawIdx, insn, isField, score, ordinalInSlice, 1, 0);
        }
    }

    public enum ArgProducerKind {
        PURE_CONSTANT_OR_GETSTATIC,
        THIS_RECEIVER,
        DYNAMIC
    }

    public record ArgProducer(ArgProducerKind kind, AbstractInsnNode insn) {}

    public enum ParamUsage {
        UNUSED,
        FORWARD_ONLY_TO_OPERATION,
        READ
    }

    private final String ownerInter;
    private final MethodNode vanillaMn;
    private final MethodNode forgeMn;
    private final Map<String, List<String>> hierarchyParents;

    private final List<Integer> vRealToRaw = new ArrayList<>();
    private final List<Integer> fRealToRaw = new ArrayList<>();
    private final Map<Integer, Integer> vRawToReal = new HashMap<>();
    private final Map<Integer, Integer> fRawToReal = new HashMap<>();
    private final String[] vTokens;
    private final String[] fTokens;

    private final int[] vToFReal;
    private final int[] fToVReal;

    private Frame<BasicValue>[] vFrames;
    private Frame<BasicValue>[] fFrames;
    private boolean framesComputed = false;

    public BytecodeAligner(
            String ownerInter,
            MethodNode vanillaMn,
            MethodNode forgeMn,
            Map<String, List<String>> hierarchyParents
    ) {
        this.ownerInter = ownerInter;
        this.vanillaMn = vanillaMn;
        this.forgeMn = forgeMn;
        this.hierarchyParents = hierarchyParents != null ? hierarchyParents : Collections.emptyMap();

        for (int i = 0; i < vanillaMn.instructions.size(); i++) {
            if (vanillaMn.instructions.get(i).getOpcode() >= 0) {
                vRawToReal.put(i, vRealToRaw.size());
                vRealToRaw.add(i);
            }
        }
        for (int i = 0; i < forgeMn.instructions.size(); i++) {
            if (forgeMn.instructions.get(i).getOpcode() >= 0) {
                fRawToReal.put(i, fRealToRaw.size());
                fRealToRaw.add(i);
            }
        }

        this.vTokens = new String[vRealToRaw.size()];
        for (int i = 0; i < vTokens.length; i++) {
            vTokens[i] = insnToken(vanillaMn.instructions.get(vRealToRaw.get(i)));
        }
        this.fTokens = new String[fRealToRaw.size()];
        for (int i = 0; i < fTokens.length; i++) {
            fTokens[i] = insnToken(forgeMn.instructions.get(fRealToRaw.get(i)));
        }

        this.vToFReal = new int[vTokens.length];
        this.fToVReal = new int[fTokens.length];
        Arrays.fill(vToFReal, -1);
        Arrays.fill(fToVReal, -1);
        computeAlignment(0, vTokens.length, 0, fTokens.length);
    }

    public MethodNode vanillaMn() { return vanillaMn; }
    public MethodNode forgeMn() { return forgeMn; }
    public String ownerInter() { return ownerInter; }

    private void computeAlignment(int vLo, int vHi, int fLo, int fHi) {
        int vn = vHi - vLo;
        int fn = fHi - fLo;
        if (vn <= 0 || fn <= 0) return;

        // Trim identical prefix & suffix immediately
        while (vLo < vHi && fLo < fHi && vTokens[vLo].equals(fTokens[fLo])) {
            vToFReal[vLo] = fLo;
            fToVReal[fLo] = vLo;
            vLo++;
            fLo++;
        }
        while (vLo < vHi && fLo < fHi && vTokens[vHi - 1].equals(fTokens[fHi - 1])) {
            vToFReal[vHi - 1] = fHi - 1;
            fToVReal[fHi - 1] = vHi - 1;
            vHi--;
            fHi--;
        }
        vn = vHi - vLo;
        fn = fHi - fLo;
        if (vn <= 0 || fn <= 0) return;

        if ((long) vn * (long) fn <= 600_000L) {
            computeExactLcs(vLo, vHi, fLo, fHi);
            return;
        }

        // Patience-style unique anchor split for large methods (> ~775 instructions)
        Map<String, Integer> vCount = new HashMap<>();
        Map<String, Integer> fCount = new HashMap<>();
        for (int i = vLo; i < vHi; i++) vCount.merge(vTokens[i], 1, Integer::sum);
        for (int j = fLo; j < fHi; j++) fCount.merge(fTokens[j], 1, Integer::sum);

        Map<String, Integer> fUniquePos = new HashMap<>();
        for (int j = fLo; j < fHi; j++) {
            if (fCount.get(fTokens[j]) == 1 && vCount.getOrDefault(fTokens[j], 0) == 1) {
                fUniquePos.put(fTokens[j], j);
            }
        }
        List<int[]> anchors = new ArrayList<>();
        for (int i = vLo; i < vHi; i++) {
            Integer j = fUniquePos.get(vTokens[i]);
            if (j != null) anchors.add(new int[]{i, j});
        }
        if (anchors.isEmpty()) {
            // Banded greedy alignment fallback
            computeBandedGreedy(vLo, vHi, fLo, fHi);
            return;
        }
        List<int[]> lis = longestIncreasingBySecond(anchors);
        int curV = vLo;
        int curF = fLo;
        for (int[] a : lis) {
            vToFReal[a[0]] = a[1];
            fToVReal[a[1]] = a[0];
            computeAlignment(curV, a[0], curF, a[1]);
            curV = a[0] + 1;
            curF = a[1] + 1;
        }
        computeAlignment(curV, vHi, curF, fHi);
    }

    private void computeExactLcs(int vLo, int vHi, int fLo, int fHi) {
        int vn = vHi - vLo;
        int fn = fHi - fLo;
        int[][] dp = new int[vn + 1][fn + 1];
        for (int i = vn - 1; i >= 0; i--) {
            String vt = vTokens[vLo + i];
            int[] cur = dp[i];
            int[] nxt = dp[i + 1];
            for (int j = fn - 1; j >= 0; j--) {
                if (vt.equals(fTokens[fLo + j])) {
                    cur[j] = nxt[j + 1] + 1;
                } else {
                    cur[j] = Math.max(nxt[j], cur[j + 1]);
                }
            }
        }
        int i = 0, j = 0;
        while (i < vn && j < fn) {
            if (vTokens[vLo + i].equals(fTokens[fLo + j])) {
                vToFReal[vLo + i] = fLo + j;
                fToVReal[fLo + j] = vLo + i;
                i++;
                j++;
            } else if (dp[i + 1][j] >= dp[i][j + 1]) {
                i++;
            } else {
                j++;
            }
        }
    }

    private void computeBandedGreedy(int vLo, int vHi, int fLo, int fHi) {
        int fCursor = fLo;
        for (int i = vLo; i < vHi; i++) {
            String vt = vTokens[i];
            int lim = Math.min(fHi, fCursor + 80);
            for (int j = fCursor; j < lim; j++) {
                if (vt.equals(fTokens[j])) {
                    vToFReal[i] = j;
                    fToVReal[j] = i;
                    fCursor = j + 1;
                    break;
                }
            }
        }
    }

    private static List<int[]> longestIncreasingBySecond(List<int[]> pairs) {
        int n = pairs.size();
        int[] tails = new int[n];
        int[] prev = new int[n];
        int len = 0;
        for (int i = 0; i < n; i++) {
            int val = pairs.get(i)[1];
            int lo = 0, hi = len;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (pairs.get(tails[mid])[1] < val) lo = mid + 1;
                else hi = mid;
            }
            prev[i] = lo > 0 ? tails[lo - 1] : -1;
            tails[lo] = i;
            if (lo == len) len++;
        }
        List<int[]> res = new ArrayList<>(len);
        for (int k = tails[len - 1]; k >= 0; k = prev[k]) res.add(pairs.get(k));
        Collections.reverse(res);
        return res;
    }

    private static String insnToken(AbstractInsnNode insn) {
        if (insn instanceof MethodInsnNode m) return "M:" + m.owner + "#" + m.name + m.desc;
        if (insn instanceof FieldInsnNode f) return "F:" + f.getOpcode() + ":" + f.owner + "." + f.name + ":" + f.desc;
        if (insn instanceof TypeInsnNode t) return "T:" + t.getOpcode() + ":" + t.desc;
        if (insn instanceof LdcInsnNode l) return "L:" + l.cst;
        if (insn instanceof IntInsnNode i) return "C:" + i.getOpcode() + ":" + i.operand;
        if (insn instanceof JumpInsnNode j) return "J:" + j.getOpcode();
        if (insn instanceof VarInsnNode v) return v.var == 0 ? ("V:" + v.getOpcode() + ":0") : ("V:" + v.getOpcode());
        if (insn instanceof InvokeDynamicInsnNode d) return "IDY:" + d.name + d.desc;
        return "I:" + insn.getOpcode();
    }

    public int mapVanillaRawToForgeRaw(int vRawIdx) {
        Integer vr = vRawToReal.get(vRawIdx);
        if (vr == null) return -1;
        int fr = vToFReal[vr];
        return fr >= 0 ? fRealToRaw.get(fr) : -1;
    }

    public Hunk hunkForVanillaRawIdx(int vRawIdx) {
        Integer vrObj = vRawToReal.get(vRawIdx);
        int vr = vrObj != null ? vrObj : nearestRealIndex(vanillaMn, vRawIdx, vRawToReal);
        if (vr < 0 || vTokens.length == 0) {
            return new Hunk(0, Math.max(0, vanillaMn.instructions.size() - 1),
                    0, Math.max(0, forgeMn.instructions.size() - 1),
                    0, Math.max(0, vTokens.length - 1),
                    0, Math.max(0, fTokens.length - 1));
        }
        int prevAnchorV = -1, prevAnchorF = -1;
        for (int i = vr - 1; i >= 0; i--) {
            if (vToFReal[i] >= 0) {
                prevAnchorV = i;
                prevAnchorF = vToFReal[i];
                break;
            }
        }
        int nextAnchorV = vTokens.length, nextAnchorF = fTokens.length;
        for (int i = vr + 1; i < vTokens.length; i++) {
            if (vToFReal[i] >= 0) {
                nextAnchorV = i;
                nextAnchorF = vToFReal[i];
                break;
            }
        }
        int vRealLo = Math.min(prevAnchorV + 1, Math.max(0, vTokens.length - 1));
        int vRealHi = Math.max(vRealLo, nextAnchorV - 1);
        int fRealLo = Math.min(prevAnchorF + 1, Math.max(0, fTokens.length - 1));
        int fRealHi = Math.max(fRealLo, nextAnchorF - 1);
        if (prevAnchorF + 1 > nextAnchorF - 1) {
            // Pure deletion hunk with no Forge insns strictly between anchors
            fRealLo = Math.max(0, prevAnchorF);
            fRealHi = Math.min(Math.max(0, fTokens.length - 1), nextAnchorF);
        }
        int vRawLo = vRealToRaw.isEmpty() ? 0 : vRealToRaw.get(vRealLo);
        int vRawHi = vRealToRaw.isEmpty() ? 0 : vRealToRaw.get(Math.min(vRealHi, vRealToRaw.size() - 1));
        int fRawLo = fRealToRaw.isEmpty() ? 0 : fRealToRaw.get(fRealLo);
        int fRawHi = fRealToRaw.isEmpty() ? 0 : fRealToRaw.get(Math.min(fRealHi, fRealToRaw.size() - 1));
        return new Hunk(vRawLo, vRawHi, fRawLo, fRawHi, vRealLo, vRealHi, fRealLo, fRealHi);
    }

    private static int nearestRealIndex(MethodNode mn, int rawIdx, Map<Integer, Integer> rawToReal) {
        for (int d = 0; d < 20; d++) {
            Integer r = rawToReal.get(rawIdx + d);
            if (r != null) return r;
            r = rawToReal.get(rawIdx - d);
            if (r != null) return r;
        }
        return -1;
    }

    /**
     * Finds the best Forge replacement INVOKE or FIELD instruction inside the same diff hunk as a
     * vanished vanilla INVOKE or FIELD instruction.
     */
    public ReplacementCandidate findReplacementInHunk(int vRawIdx, int fSliceLo, int fSliceHi) {
        AbstractInsnNode vInsn = vanillaMn.instructions.get(vRawIdx);
        String vRetDesc;
        boolean vIsVoidOrPut;
        String vOwner;
        String vName;
        if (vInsn instanceof MethodInsnNode vm) {
            vRetDesc = Type.getReturnType(vm.desc).getDescriptor();
            vIsVoidOrPut = "V".equals(vRetDesc);
            vOwner = vm.owner;
            vName = vm.name;
        } else if (vInsn instanceof FieldInsnNode vf) {
            vOwner = vf.owner;
            vName = vf.name;
            boolean isPut = vf.getOpcode() == Opcodes.PUTFIELD || vf.getOpcode() == Opcodes.PUTSTATIC;
            vIsVoidOrPut = isPut;
            vRetDesc = isPut ? "V" : vf.desc;
        } else {
            return null;
        }

        Hunk h = hunkForVanillaRawIdx(vRawIdx);
        int strictLo = Math.max(fSliceLo, h.fRawLo());
        int strictHi = Math.min(fSliceHi, h.fRawHi());

        int expFRealLo = Math.max(0, h.fRealLo() - 18);
        int expFRealHi = Math.min(Math.max(0, fRealToRaw.size() - 1), h.fRealHi() + 18);
        int searchLo = fRealToRaw.isEmpty() ? fSliceLo : Math.max(fSliceLo, fRealToRaw.get(expFRealLo));
        int searchHi = fRealToRaw.isEmpty() ? fSliceHi : Math.min(fSliceHi, fRealToRaw.get(expFRealHi));

        String vConsumer = immediateConsumerSignature(vanillaMn, vRawIdx);
        Set<String> vArgTypes = recentLoadedTypeHints(vanillaMn, vRawIdx);
        Set<String> vNameStems = camelStems(vName);
        double vRelPos = h.vRealHi() > h.vRealLo()
                ? (double) (vRawToReal.getOrDefault(vRawIdx, h.vRealLo()) - h.vRealLo()) / (double) (h.vRealHi() - h.vRealLo())
                : 0.5;

        ReplacementCandidate best = null;
        int secondBestScore = -1;

        for (int fi = searchLo; fi <= searchHi; fi++) {
            AbstractInsnNode fInsn = forgeMn.instructions.get(fi);
            boolean fIsField;
            String fRetDesc;
            boolean fIsVoidOrPut;
            String fOwner;
            String fName;

            if (fInsn instanceof MethodInsnNode fm) {
                fIsField = false;
                fRetDesc = Type.getReturnType(fm.desc).getDescriptor();
                fIsVoidOrPut = "V".equals(fRetDesc);
                fOwner = fm.owner;
                fName = fm.name;
            } else if (fInsn instanceof FieldInsnNode ff) {
                fIsField = true;
                boolean isPut = ff.getOpcode() == Opcodes.PUTFIELD || ff.getOpcode() == Opcodes.PUTSTATIC;
                fIsVoidOrPut = isPut;
                fRetDesc = isPut ? "V" : ff.desc;
                fOwner = ff.owner;
                fName = ff.name;
            } else {
                continue;
            }

            // Skip instructions that are unchanged LCS anchors matched elsewhere in vanilla
            Integer fReal = fRawToReal.get(fi);
            if (fReal != null && fToVReal[fReal] >= 0) {
                continue;
            }

            // Hard return-type compatibility check
            if (vIsVoidOrPut != fIsVoidOrPut) continue;
            int typeScore;
            if (vRetDesc.equals(fRetDesc)) {
                typeScore = 45;
            } else if (!vIsVoidOrPut && isCompatibleType(fRetDesc, vRetDesc)) {
                typeScore = 25;
            } else {
                continue;
            }

            int score = typeScore;
            boolean inStrict = fi >= strictLo && fi <= strictHi;
            if (inStrict) score += 15;

            if (vName.equals(fName)) {
                score += 35;
            } else {
                Set<String> fStems = camelStems(fName);
                fStems.retainAll(vNameStems);
                if (!fStems.isEmpty()) score += 14;
            }

            String fConsumer = immediateConsumerSignature(forgeMn, fi);
            if (!vConsumer.isEmpty() && vConsumer.equals(fConsumer)) {
                score += 28;
            } else if (!vConsumer.isEmpty() && consumerCategoryMatch(vConsumer, fConsumer)) {
                score += 14;
            }

            Set<String> fArgTypes = recentLoadedTypeHints(forgeMn, fi);
            if (!vArgTypes.isEmpty() && !fArgTypes.isEmpty()) {
                int overlap = 0;
                for (String t : vArgTypes) if (fArgTypes.contains(t)) overlap++;
                if (overlap > 0) score += Math.min(24, overlap * 10);
            }

            boolean isForgeMcExtension = !fIsField
                    && fOwner.startsWith("net/minecraft/")
                    && !fName.startsWith("method_")
                    && !fName.startsWith("<");
            if (fOwner.startsWith("net/minecraftforge/") || isForgeMcExtension) {
                score += 20;
            }
            if (fOwner.equals(vOwner) || isRelatedOwner(fOwner, vOwner)) {
                score += 18;
            }
            // Same-owner overload replacement producing the same reference type into a store
            // (e.g. MapItem.getSavedData(Integer, Level) -> MapItem.getSavedData(ItemStack, Level))
            if (!fIsField && fOwner.equals(vOwner) && vRetDesc.equals(fRetDesc)
                    && vRetDesc.startsWith("L") && vConsumer.startsWith("ST:") && fConsumer.startsWith("ST:")) {
                score += 15;
            }

            if (fReal != null && h.fRealHi() > h.fRealLo()) {
                double fRelPos = (double) (fReal - h.fRealLo()) / (double) (h.fRealHi() - h.fRealLo());
                int posBonus = (int) Math.round(10.0 * Math.max(0.0, 1.0 - Math.abs(vRelPos - fRelPos)));
                score += posBonus;
            }

            // Avoid matching trivial Object/utility calls (e.g. Objects.requireNonNull, StringBuilder) when score is marginal
            if (fOwner.startsWith("java/lang/StringBuilder") || fOwner.equals("java/util/Objects")) {
                score -= 25;
            }

            if (best == null || score > best.score()) {
                if (best != null) secondBestScore = best.score();
                int ord = computeOrdinalInSlice(forgeMn, fInsn, fi, fSliceLo, fSliceHi);
                int total = countMatchesInSlice(forgeMn, fInsn, fSliceLo, fSliceHi);
                best = new ReplacementCandidate(fi, fInsn, fIsField, score, ord, total, 0);
            } else if (score > secondBestScore) {
                secondBestScore = score;
            }
        }

        if (best == null || best.score() < 65) {
            return null;
        }
        // If two completely different instructions tied closely with low confidence, decline safely
        if (secondBestScore >= best.score() && best.score() < 90) {
            return null;
        }
        return best;
    }

    /**
     * Finds a Forge GETSTATIC / GETFIELD / INVOKE expression replacing a disappeared vanilla constant
     * (Rule 6: @ModifyConstant -> @ModifyExpressionValue).
     */
    public ReplacementCandidate findConstantReplacementInHunk(int vRawIdx, String constDesc, int fSliceLo, int fSliceHi) {
        if (constDesc == null) return null;
        Hunk h = hunkForVanillaRawIdx(vRawIdx);
        int strictLo = Math.max(fSliceLo, h.fRawLo());
        int strictHi = Math.min(fSliceHi, h.fRawHi());

        int expFRealLo = Math.max(0, h.fRealLo() - 16);
        int expFRealHi = Math.min(Math.max(0, fRealToRaw.size() - 1), h.fRealHi() + 16);
        int searchLo = fRealToRaw.isEmpty() ? fSliceLo : Math.max(fSliceLo, fRealToRaw.get(expFRealLo));
        int searchHi = fRealToRaw.isEmpty() ? fSliceHi : Math.min(fSliceHi, fRealToRaw.get(expFRealHi));

        String vConsumer = immediateConsumerSignature(vanillaMn, vRawIdx);

        ReplacementCandidate best = null;
        for (int fi = searchLo; fi <= searchHi; fi++) {
            AbstractInsnNode fInsn = forgeMn.instructions.get(fi);
            boolean isField;
            String producedDesc;
            String owner;
            String fName;
            if (fInsn instanceof FieldInsnNode ff
                    && (ff.getOpcode() == Opcodes.GETSTATIC || ff.getOpcode() == Opcodes.GETFIELD)) {
                isField = true;
                producedDesc = ff.desc;
                owner = ff.owner;
                fName = ff.name;
            } else if (fInsn instanceof MethodInsnNode fm) {
                isField = false;
                producedDesc = Type.getReturnType(fm.desc).getDescriptor();
                owner = fm.owner;
                fName = fm.name;
            } else {
                continue;
            }

            int convOp = 0;
            int consumerFromIdx = fi;
            if (!constDesc.equals(producedDesc)) {
                // Support numeric widening/narrowing right after a Forge getter (e.g. (float) player.getBlockReach() -> D2F)
                int nextReal = nextRealInsnIdx(forgeMn, fi);
                if (nextReal >= 0) {
                    int nop = forgeMn.instructions.get(nextReal).getOpcode();
                    if ("F".equals(constDesc) && "D".equals(producedDesc) && nop == Opcodes.D2F) {
                        convOp = Opcodes.D2F;
                        consumerFromIdx = nextReal;
                    } else if ("D".equals(constDesc) && "F".equals(producedDesc) && nop == Opcodes.F2D) {
                        convOp = Opcodes.F2D;
                        consumerFromIdx = nextReal;
                    } else {
                        continue;
                    }
                } else {
                    continue;
                }
            }

            Integer fReal = fRawToReal.get(fi);
            if (fReal != null && fToVReal[fReal] >= 0) continue;

            int score = 50;
            if (fi >= strictLo && fi <= strictHi) score += 18;

            String fConsumer = immediateConsumerSignature(forgeMn, consumerFromIdx);
            if (!vConsumer.isEmpty() && vConsumer.equals(fConsumer)) {
                score += 32;
            } else if (!vConsumer.isEmpty() && consumerCategoryMatch(vConsumer, fConsumer)) {
                score += 18;
            } else if (fConsumer.startsWith("ST:")) {
                // Forge frequently stores a computed attribute/reach value into a local before use
                score += 14;
            }

            if (isField && fInsn.getOpcode() == Opcodes.GETSTATIC) {
                score += 18;
            }
            boolean isForgeMcExt = !isField && owner.startsWith("net/minecraft/")
                    && !fName.startsWith("method_") && !fName.startsWith("<");
            if (owner.startsWith("net/minecraftforge/") || owner.equals(ownerInter) || isForgeMcExt
                    || (!isField && hasRecentForgeSymbolArg(forgeMn, fi))) {
                score += 18;
            }

            if (best == null || score > best.score()) {
                int ord = computeOrdinalInSlice(forgeMn, fInsn, fi, fSliceLo, fSliceHi);
                int total = countMatchesInSlice(forgeMn, fInsn, fSliceLo, fSliceHi);
                best = new ReplacementCandidate(fi, fInsn, isField, score, ord, total, convOp);
            }
        }

        if (best == null || best.score() < 70) return null;
        return best;
    }

    public record StringArgConsumer(
            int fRawIdx,
            MethodInsnNode consumerInsn,
            int argIndex,
            int ordinalInSlice,
            int totalInSlice
    ) {}

    /**
     * When a vanished vanilla {@code String} constant was replaced by Java string concatenation
     * ({@code INVOKEDYNAMIC makeConcatWithConstants} or {@code StringBuilder#toString}) in Forge
     * and the concatenated String flows directly into a unique {@code String} argument of a
     * downstream call (e.g. an exception constructor), returns that consumer call for @ModifyArg.
     */
    public StringArgConsumer findStringConcatConsumerInHunk(int vRawIdx, int fSliceLo, int fSliceHi) {
        Hunk h = hunkForVanillaRawIdx(vRawIdx);
        int expFRealLo = Math.max(0, h.fRealLo() - 16);
        int expFRealHi = Math.min(Math.max(0, fRealToRaw.size() - 1), h.fRealHi() + 16);
        int searchLo = fRealToRaw.isEmpty() ? fSliceLo : Math.max(fSliceLo, fRealToRaw.get(expFRealLo));
        int searchHi = fRealToRaw.isEmpty() ? fSliceHi : Math.min(fSliceHi, fRealToRaw.get(expFRealHi));

        // Identify vanilla consumer call right after the String LDC (if any) for exact alignment
        String vConsumerCall = "";
        int vSteps = 0;
        for (int i = vRawIdx + 1; i < vanillaMn.instructions.size() && vSteps < 8; i++) {
            AbstractInsnNode insn = vanillaMn.instructions.get(i);
            if (insn.getOpcode() < 0) continue;
            vSteps++;
            if (insn instanceof MethodInsnNode vm) {
                vConsumerCall = vm.owner + "#" + vm.name + vm.desc;
                break;
            }
        }

        StringArgConsumer best = null;
        int bestScore = Integer.MIN_VALUE;

        for (int fi = searchLo; fi <= searchHi; fi++) {
            AbstractInsnNode fInsn = forgeMn.instructions.get(fi);
            boolean isConcat = false;
            if (fInsn instanceof InvokeDynamicInsnNode indy
                    && "makeConcatWithConstants".equals(indy.name)
                    && indy.desc.endsWith(")Ljava/lang/String;")) {
                isConcat = true;
            } else if (fInsn instanceof MethodInsnNode fm
                    && "java/lang/StringBuilder".equals(fm.owner)
                    && "toString".equals(fm.name)
                    && "()Ljava/lang/String;".equals(fm.desc)) {
                isConcat = true;
            }
            if (!isConcat) continue;

            // Find immediate consumer MethodInsnNode accepting that String on stack
            int fSteps = 0;
            for (int j = fi + 1; j <= Math.min(fSliceHi, forgeMn.instructions.size() - 1) && fSteps < 6; j++) {
                AbstractInsnNode next = forgeMn.instructions.get(j);
                if (next.getOpcode() < 0) continue;
                fSteps++;
                if (next instanceof MethodInsnNode cm) {
                    Type[] cArgs = Type.getArgumentTypes(cm.desc);
                    List<Integer> strIdxs = new ArrayList<>();
                    for (int a = 0; a < cArgs.length; a++) {
                        if ("Ljava/lang/String;".equals(cArgs[a].getDescriptor())) strIdxs.add(a);
                    }
                    if (strIdxs.size() == 1) {
                        int score = 50;
                        if (j >= h.fRawLo() && j <= h.fRawHi()) score += 20;
                        String fConsumerCall = cm.owner + "#" + cm.name + cm.desc;
                        if (!vConsumerCall.isEmpty() && vConsumerCall.equals(fConsumerCall)) score += 40;
                        if (score > bestScore) {
                            bestScore = score;
                            int ord = computeOrdinalInSlice(forgeMn, cm, j, fSliceLo, fSliceHi);
                            int tot = countMatchesInSlice(forgeMn, cm, fSliceLo, fSliceHi);
                            best = new StringArgConsumer(j, cm, strIdxs.get(0), ord, tot);
                        }
                    }
                    break;
                }
                if (next instanceof JumpInsnNode || next.getOpcode() == Opcodes.RETURN
                        || next.getOpcode() == Opcodes.ARETURN || next.getOpcode() == Opcodes.ATHROW) {
                    break;
                }
            }
        }
        return bestScore >= 70 ? best : null;
    }

    private static boolean hasRecentForgeSymbolArg(MethodNode mn, int callRawIdx) {
        int steps = 0;
        for (int i = callRawIdx - 1; i >= 0 && steps < 10; i--) {
            AbstractInsnNode insn = mn.instructions.get(i);
            if (insn.getOpcode() < 0) continue;
            steps++;
            if (insn instanceof FieldInsnNode f && f.owner.startsWith("net/minecraftforge/")) return true;
            if (insn instanceof MethodInsnNode m && m.owner.startsWith("net/minecraftforge/")) return true;
            if (insn instanceof JumpInsnNode || insn.getOpcode() == Opcodes.RETURN || insn.getOpcode() == Opcodes.ATHROW) {
                break;
            }
        }
        return false;
    }

    /**
     * Returns the exact ASM stack types (or null per slot if unavailable) for the top
     * {@code totalStackArgs} operands immediately before {@code callRawIdx} in {@code forgeMn}.
     */
    public List<String> extractForgeCallStackArgDescs(int callRawIdx, int totalStackArgs) {
        ensureFrames();
        if (fFrames == null || callRawIdx < 0 || callRawIdx >= fFrames.length || fFrames[callRawIdx] == null) {
            return null;
        }
        Frame<BasicValue> f = fFrames[callRawIdx];
        int sz = f.getStackSize();
        if (sz < totalStackArgs) return null;
        List<String> out = new ArrayList<>(totalStackArgs);
        for (int k = 0; k < totalStackArgs; k++) {
            BasicValue bv = f.getStack(sz - totalStackArgs + k);
            out.add((bv != null && bv.getType() != null) ? bv.getType().getDescriptor() : null);
        }
        return out;
    }

    /**
     * Maps each vanilla occurrence index in {@code vMatches} to its corresponding ordinal index
     * (`0..fMatches.size()-1`) in {@code fMatches}, or `-1` if no confident match exists.
     */
    public int[] alignOccurrences(List<Integer> vMatches, List<Integer> fMatches, boolean isReturn) {
        int vn = vMatches.size();
        int fn = fMatches.size();
        int[] result = new int[vn];
        Arrays.fill(result, -1);
        if (vn == 0 || fn == 0) return result;

        boolean[] fUsed = new boolean[fn];

        // Pass 1: Direct LCS matches
        for (int vi = 0; vi < vn; vi++) {
            int fRaw = mapVanillaRawToForgeRaw(vMatches.get(vi));
            if (fRaw >= 0) {
                int fi = fMatches.indexOf(fRaw);
                if (fi >= 0 && !fUsed[fi]) {
                    result[vi] = fi;
                    fUsed[fi] = true;
                }
            }
        }

        // Pass 2: Context-anchored + hunk-guided scoring for remaining unmatched occurrences
        for (int vi = 0; vi < vn; vi++) {
            if (result[vi] >= 0) continue;
            int vRaw = vMatches.get(vi);
            Hunk h = hunkForVanillaRawIdx(vRaw);
            String vPrev = nearestMemberAnchor(vanillaMn, vRaw, -1);
            String vNext = nearestMemberAnchor(vanillaMn, vRaw, 1);
            String vProd = isReturn ? returnProducerFingerprint(vanillaMn, vRaw) : "";

            // Respect monotone bounds from already-matched neighbors
            int fMin = 0;
            for (int p = vi - 1; p >= 0; p--) if (result[p] >= 0) { fMin = result[p] + 1; break; }
            int fMax = fn - 1;
            for (int p = vi + 1; p < vn; p++) if (result[p] >= 0) { fMax = result[p] - 1; break; }

            int bestFi = -1;
            int bestScore = Integer.MIN_VALUE;
            double vFrac = vanillaMn.instructions.size() > 1 ? (double) vRaw / vanillaMn.instructions.size() : 0.0;

            for (int fi = fMin; fi <= fMax; fi++) {
                if (fUsed[fi]) continue;
                int fRaw = fMatches.get(fi);
                int score = 0;
                if (fRaw >= h.fRawLo() && fRaw <= h.fRawHi()) score += 30;
                String fPrev = nearestMemberAnchor(forgeMn, fRaw, -1);
                String fNext = nearestMemberAnchor(forgeMn, fRaw, 1);
                if (!vPrev.isEmpty() && vPrev.equals(fPrev)) score += 35;
                if (!vNext.isEmpty() && vNext.equals(fNext)) score += 35;
                if (isReturn) {
                    String fProd = returnProducerFingerprint(forgeMn, fRaw);
                    if (!vProd.isEmpty() && vProd.equals(fProd)) score += 40;
                    // Penalize Forge early-cancel returns whose immediately preceding call is a Forge hook
                    if (isForgeEventReturn(forgeMn, fRaw) && !isForgeEventReturn(vanillaMn, vRaw)) {
                        score -= 60;
                    }
                }
                double fFrac = forgeMn.instructions.size() > 1 ? (double) fRaw / forgeMn.instructions.size() : 0.0;
                score += (int) Math.round(15.0 * Math.max(0.0, 1.0 - Math.abs(vFrac - fFrac)));

                if (score > bestScore) {
                    bestScore = score;
                    bestFi = fi;
                }
            }
            if (bestFi >= 0 && bestScore >= 15) {
                result[vi] = bestFi;
                fUsed[bestFi] = true;
            }
        }

        // Pass 3: Monotone pigeonhole completion when Forge inserted exactly one extra RETURN (e.g. 29->30)
        // and every remaining unmatched vanilla RETURN uniquely pairs with a non-Forge-event unused RETURN.
        if (isReturn && vn > 0 && fn == vn + 1) {
            List<Integer> unmatchedV = new ArrayList<>();
            for (int vi = 0; vi < vn; vi++) if (result[vi] < 0) unmatchedV.add(vi);
            List<Integer> unusedF = new ArrayList<>();
            for (int fi = 0; fi < fn; fi++) if (!fUsed[fi]) unusedF.add(fi);
            if (!unmatchedV.isEmpty() && unusedF.size() == unmatchedV.size() + 1) {
                // Identify the single Forge-added return (preferring Forge event return or non-matching producer)
                int dropFIdx = -1;
                int forgeRetHits = 0;
                for (int fi : unusedF) {
                    if (isForgeEventReturn(forgeMn, fMatches.get(fi))) {
                        dropFIdx = fi;
                        forgeRetHits++;
                    }
                }
                if (forgeRetHits != 1) {
                    // Fall back: pick the unusedF that has no matching return producer among unmatchedV, or sits inside a Forge-only hunk
                    dropFIdx = -1;
                    int nonLcsHits = 0;
                    for (int fi : unusedF) {
                        Integer fReal = fRawToReal.get(fMatches.get(fi));
                        if (fReal != null && fToVReal[fReal] < 0) {
                            dropFIdx = fi;
                            nonLcsHits++;
                        }
                    }
                    if (nonLcsHits != 1) dropFIdx = -1;
                }
                if (dropFIdx >= 0) {
                    List<Integer> remainingF = new ArrayList<>();
                    for (int fi : unusedF) if (fi != dropFIdx) remainingF.add(fi);
                    if (remainingF.size() == unmatchedV.size()) {
                        boolean monotoneOk = true;
                        for (int k = 0; k < unmatchedV.size(); k++) {
                            int vi = unmatchedV.get(k);
                            int fi = remainingF.get(k);
                            for (int p = vi - 1; p >= 0; p--) if (result[p] >= 0 && result[p] >= fi) monotoneOk = false;
                            for (int p = vi + 1; p < vn; p++) if (result[p] >= 0 && result[p] <= fi) monotoneOk = false;
                        }
                        if (monotoneOk) {
                            for (int k = 0; k < unmatchedV.size(); k++) {
                                result[unmatchedV.get(k)] = remainingF.get(k);
                                fUsed[remainingF.get(k)] = true;
                            }
                        }
                    }
                }
            }
        }
        return result;
    }

    private static boolean isForgeEventReturn(MethodNode mn, int retRawIdx) {
        int steps = 0;
        for (int i = retRawIdx - 1; i >= 0 && steps < 12; i--) {
            AbstractInsnNode insn = mn.instructions.get(i);
            if (insn.getOpcode() < 0) continue;
            steps++;
            if (insn instanceof MethodInsnNode m && m.owner.startsWith("net/minecraftforge/")) {
                return true;
            }
        }
        return false;
    }

    private static String returnProducerFingerprint(MethodNode mn, int retRawIdx) {
        AbstractInsnNode ret = mn.instructions.get(retRawIdx);
        if (ret.getOpcode() == Opcodes.RETURN) return "VOID";
        int steps = 0;
        StringBuilder sb = new StringBuilder();
        for (int i = retRawIdx - 1; i >= 0 && steps < 3; i--) {
            AbstractInsnNode insn = mn.instructions.get(i);
            if (insn.getOpcode() < 0) continue;
            steps++;
            sb.append(insnToken(insn)).append('|');
            if (steps == 1 && (insn.getOpcode() == Opcodes.ICONST_0 || insn.getOpcode() == Opcodes.ICONST_1
                    || insn.getOpcode() == Opcodes.ACONST_NULL || insn instanceof LdcInsnNode
                    || insn instanceof MethodInsnNode || insn instanceof FieldInsnNode)) {
                break;
            }
        }
        return sb.toString();
    }

    // ---- Vanilla argument producer extraction & handler parameter usage analysis ----

    /**
     * Traces the instructions producing each stack argument consumed by the call/field access at
     * {@code callRawIdx} in {@code vanillaMn}.
     */
    public List<ArgProducer> extractVanillaArgProducers(int callRawIdx, int totalStackArgs) {
        List<ArgProducer> fallback = new ArrayList<>(totalStackArgs);
        for (int i = 0; i < totalStackArgs; i++) fallback.add(new ArgProducer(ArgProducerKind.DYNAMIC, null));
        if (totalStackArgs == 0) return fallback;

        try {
            Analyzer<SourceValue> analyzer = new Analyzer<>(new SourceInterpreter());
            Frame<SourceValue>[] frames = analyzer.analyze(ownerInter, vanillaMn);
            if (callRawIdx < 0 || callRawIdx >= frames.length || frames[callRawIdx] == null) {
                return fallback;
            }
            Frame<SourceValue> f = frames[callRawIdx];
            int stackSize = f.getStackSize();
            if (stackSize < totalStackArgs) return fallback;

            List<ArgProducer> out = new ArrayList<>(totalStackArgs);
            boolean isInstance = (vanillaMn.access & Opcodes.ACC_STATIC) == 0;
            for (int k = 0; k < totalStackArgs; k++) {
                SourceValue sv = f.getStack(stackSize - totalStackArgs + k);
                if (sv != null && sv.insns != null && sv.insns.size() == 1) {
                    AbstractInsnNode src = sv.insns.iterator().next();
                    if (isPureConstantOrGetStatic(src)) {
                        out.add(new ArgProducer(ArgProducerKind.PURE_CONSTANT_OR_GETSTATIC, src));
                        continue;
                    }
                    if (isInstance && src instanceof VarInsnNode vin && vin.getOpcode() == Opcodes.ALOAD && vin.var == 0) {
                        out.add(new ArgProducer(ArgProducerKind.THIS_RECEIVER, src));
                        continue;
                    }
                }
                out.add(new ArgProducer(ArgProducerKind.DYNAMIC, null));
            }
            return out;
        } catch (Throwable t) {
            return fallback;
        }
    }

    private static boolean isPureConstantOrGetStatic(AbstractInsnNode insn) {
        if (insn == null) return false;
        int op = insn.getOpcode();
        if (op >= Opcodes.ACONST_NULL && op <= Opcodes.DCONST_1) return true;
        if (op == Opcodes.BIPUSH || op == Opcodes.SIPUSH || op == Opcodes.LDC) return true;
        return insn instanceof FieldInsnNode fin && fin.getOpcode() == Opcodes.GETSTATIC;
    }

    /**
     * Classifies how each parameter of {@code handlerMn} is used by its bytecode:
     * UNUSED, FORWARD_ONLY_TO_OPERATION (only packed into Object[] for Operation.call), or READ.
     */
    public static ParamUsage[] analyzeHandlerParamUsage(MethodNode handlerMn) {
        Type[] args = Type.getArgumentTypes(handlerMn.desc);
        ParamUsage[] res = new ParamUsage[args.length];
        Arrays.fill(res, ParamUsage.UNUSED);
        if (handlerMn.instructions == null || args.length == 0) return res;

        int[] paramSlots = new int[args.length];
        int slot = ((handlerMn.access & Opcodes.ACC_STATIC) != 0) ? 0 : 1;
        for (int i = 0; i < args.length; i++) {
            paramSlots[i] = slot;
            slot += args[i].getSize();
        }
        Map<Integer, Integer> slotToParamIdx = new HashMap<>();
        for (int i = 0; i < args.length; i++) slotToParamIdx.put(paramSlots[i], i);

        // Identify Operation parameter slot if present
        int opParamSlot = -1;
        for (int i = 0; i < args.length; i++) {
            if (args[i].getSort() == Type.OBJECT && AdaptModels.ME_OPERATION_INTERNAL.equals(args[i].getInternalName())) {
                opParamSlot = paramSlots[i];
                break;
            }
        }

        // First mark any param ever loaded or stored/incremented
        boolean[] everLoaded = new boolean[args.length];
        boolean[] readOutsideOp = new boolean[args.length];

        for (int i = 0; i < handlerMn.instructions.size(); i++) {
            AbstractInsnNode insn = handlerMn.instructions.get(i);
            if (insn instanceof VarInsnNode vin) {
                int op = vin.getOpcode();
                if (op >= Opcodes.ILOAD && op <= Opcodes.ALOAD) {
                    Integer pIdx = slotToParamIdx.get(vin.var);
                    if (pIdx != null) {
                        everLoaded[pIdx] = true;
                        if (opParamSlot < 0 || !isLoadOnlyFeedingOpCallArray(handlerMn, i)) {
                            readOutsideOp[pIdx] = true;
                        }
                    }
                }
            } else if (insn instanceof IincInsnNode iinc) {
                Integer pIdx = slotToParamIdx.get(iinc.var);
                if (pIdx != null) {
                    everLoaded[pIdx] = true;
                    readOutsideOp[pIdx] = true;
                }
            }
        }

        for (int i = 0; i < args.length; i++) {
            if (!everLoaded[i]) res[i] = ParamUsage.UNUSED;
            else if (!readOutsideOp[i]) res[i] = ParamUsage.FORWARD_ONLY_TO_OPERATION;
            else res[i] = ParamUsage.READ;
        }
        return res;
    }

    /**
     * Conservative check: returns true only when a parameter load at {@code loadIdx} is immediately
     * stored into an Object[] (optionally after primitive boxing) that feeds directly into
     * {@code Operation.call(Object[])}.
     */
    private static boolean isLoadOnlyFeedingOpCallArray(MethodNode mn, int loadIdx) {
        int steps = 0;
        boolean sawAastore = false;
        for (int i = loadIdx + 1; i < mn.instructions.size() && steps < 18; i++) {
            AbstractInsnNode insn = mn.instructions.get(i);
            if (insn.getOpcode() < 0) continue;
            steps++;
            if (!sawAastore) {
                if (insn.getOpcode() == Opcodes.AASTORE) {
                    sawAastore = true;
                    continue;
                }
                // Allow primitive boxing valueOf right before AASTORE
                if (insn instanceof MethodInsnNode m && m.getOpcode() == Opcodes.INVOKESTATIC
                        && "valueOf".equals(m.name) && m.owner.startsWith("java/lang/")) {
                    continue;
                }
                return false;
            } else {
                if (insn instanceof MethodInsnNode m
                        && AdaptModels.ME_OPERATION_INTERNAL.equals(m.owner)
                        && "call".equals(m.name)) {
                    return true;
                }
            }
        }
        return false;
    }

    // ---- Exact-type ASM LVT frame analysis & local slot matching (Rule 4) ----

    public void ensureFrames() {
        if (framesComputed) return;
        framesComputed = true;
        this.vFrames = analyzeFrames(ownerInter, vanillaMn, hierarchyParents);
        this.fFrames = analyzeFrames(ownerInter, forgeMn, hierarchyParents);
    }

    public Frame<BasicValue>[] vanillaFrames() {
        ensureFrames();
        return vFrames;
    }

    public Frame<BasicValue>[] forgeFrames() {
        ensureFrames();
        return fFrames;
    }

    public static Frame<BasicValue>[] analyzeFrames(
            String owner,
            MethodNode mn,
            Map<String, List<String>> parentsMap
    ) {
        try {
            return new Analyzer<>(new ExactTypeInterpreter(parentsMap)).analyze(owner, mn);
        } catch (Throwable t) {
            return null;
        }
    }

    public static int frameIndexForAt(MethodNode mn, Frame<BasicValue>[] frames, int rawIdx, String atValue, String shift) {
        if (frames == null) return rawIdx;
        if ("INVOKE_ASSIGN".equals(atValue)) {
            int realSteps = 0;
            for (int i = rawIdx + 1; i < mn.instructions.size() && realSteps < 8; i++) {
                int op = mn.instructions.get(i).getOpcode();
                if (op < 0) continue;
                realSteps++;
                if (op >= Opcodes.ISTORE && op <= Opcodes.ASTORE) {
                    return nextFrameIndex(frames, i);
                }
                if (op == Opcodes.RETURN || (op >= Opcodes.IRETURN && op <= Opcodes.ARETURN) || op == Opcodes.ATHROW) {
                    break;
                }
            }
            return nextFrameIndex(frames, rawIdx);
        }
        if ("STORE".equals(atValue) || "AFTER".equals(shift)) {
            return nextFrameIndex(frames, rawIdx);
        }
        return rawIdx;
    }

    public static int nextFrameIndex(Frame<BasicValue>[] frames, int idx) {
        for (int i = idx + 1; i < frames.length; i++) {
            if (frames[i] != null) return i;
        }
        return idx;
    }

    public static String slotType(Frame<BasicValue> f, int slot) {
        if (f == null || slot < 0 || slot >= f.getLocals()) return "OOB";
        BasicValue v = f.getLocal(slot);
        if (v == null || v == BasicValue.UNINITIALIZED_VALUE) return "TOP";
        return v.getType() != null ? v.getType().getDescriptor() : "REF";
    }

    public static boolean localTypeMatches(String frameDesc, String wantedDesc) {
        if (frameDesc == null || wantedDesc == null) return false;
        if (frameDesc.equals(wantedDesc)) return true;
        if ("I".equals(frameDesc) && ("Z".equals(wantedDesc) || "B".equals(wantedDesc)
                || "C".equals(wantedDesc) || "S".equals(wantedDesc))) {
            return true;
        }
        return false;
    }

    public static List<Integer> matchingSlots(Frame<BasicValue> f, String wantedDesc, int minSlot) {
        List<Integer> out = new ArrayList<>();
        if (f == null) return out;
        for (int s = minSlot; s < f.getLocals(); s++) {
            BasicValue v = f.getLocal(s);
            if (v == null || v == BasicValue.UNINITIALIZED_VALUE) continue;
            Type t = v.getType();
            if (t != null) {
                if (localTypeMatches(t.getDescriptor(), wantedDesc)) {
                    out.add(s);
                }
                if (v.getSize() == 2) s++;
            }
        }
        return out;
    }

    /**
     * Maps a live vanilla LVT slot {@code vSlot} of type {@code wantedDesc} at {@code vFrameIdx}
     * to its corresponding live Forge LVT slot at {@code fFrameIdx}, using parameter identity,
     * unique type matching, and def-site store-producer alignment. Returns -1 if ambiguous.
     */
    public int matchLocalSlot(int vFrameIdx, int fFrameIdx, int vSlot, String wantedDesc) {
        ensureFrames();
        if (vFrames == null || fFrames == null
                || vFrameIdx < 0 || vFrameIdx >= vFrames.length || vFrames[vFrameIdx] == null
                || fFrameIdx < 0 || fFrameIdx >= fFrames.length || fFrames[fFrameIdx] == null) {
            return -1;
        }
        int firstLocal = AdaptModels.firstNonParamSlot(vanillaMn);
        if (vSlot < firstLocal) {
            // Parameter slot: guaranteed identical in same-descriptor Forge method
            String ft = slotType(fFrames[fFrameIdx], vSlot);
            return localTypeMatches(ft, wantedDesc) ? vSlot : -1;
        }

        List<Integer> vSlots = matchingSlots(vFrames[vFrameIdx], wantedDesc, firstLocal);
        List<Integer> fSlots = matchingSlots(fFrames[fFrameIdx], wantedDesc, firstLocal);
        if (fSlots.isEmpty()) return -1;
        if (fSlots.size() == 1) {
            return fSlots.get(0);
        }

        // Def-site alignment: compare reaching *STORE instructions and their RHS producer signatures
        int vStoreIdx = findNearestStoreBefore(vanillaMn, vFrameIdx, vSlot);
        String vStoreRhs = vStoreIdx >= 0 ? storeProducerSignature(vanillaMn, vStoreIdx) : "";
        int vOrd = vSlots.indexOf(vSlot);

        int bestSlot = -1;
        int bestScore = Integer.MIN_VALUE;
        int secondBest = Integer.MIN_VALUE;

        for (int idx = 0; idx < fSlots.size(); idx++) {
            int fSlot = fSlots.get(idx);
            int score = 0;
            int fStoreIdx = findNearestStoreBefore(forgeMn, fFrameIdx, fSlot);

            if (vStoreIdx >= 0 && fStoreIdx >= 0) {
                int mappedFStore = mapVanillaRawToForgeRaw(vStoreIdx);
                if (mappedFStore == fStoreIdx) {
                    score += 80;
                } else {
                    Hunk sh = hunkForVanillaRawIdx(vStoreIdx);
                    if (fStoreIdx >= sh.fRawLo() && fStoreIdx <= sh.fRawHi()) {
                        score += 35;
                    } else {
                        double vFrac = vanillaMn.instructions.size() > 1 ? (double) vStoreIdx / vanillaMn.instructions.size() : 0.0;
                        double fFrac = forgeMn.instructions.size() > 1 ? (double) fStoreIdx / forgeMn.instructions.size() : 0.0;
                        if (Math.abs(vFrac - fFrac) <= 0.12) {
                            score += 18;
                        }
                    }
                }
                String fStoreRhs = storeProducerSignature(forgeMn, fStoreIdx);
                if (!vStoreRhs.isEmpty() && vStoreRhs.equals(fStoreRhs)) {
                    score += 50;
                } else if (!vStoreRhs.isEmpty() && !fStoreRhs.isEmpty() && sharedMemberPrefix(vStoreRhs, fStoreRhs)) {
                    score += 25;
                }
            }
            if (fSlot == vSlot) score += 12;
            if (vOrd >= 0 && idx == vOrd) score += 10;
            if (vOrd >= 0 && vSlots.size() > 0 && fSlots.size() > 0) {
                // Distance from end of list (handles locals inserted earlier in method)
                int vFromEnd = vSlots.size() - 1 - vOrd;
                int fFromEnd = fSlots.size() - 1 - idx;
                if (vFromEnd == fFromEnd) score += 10;
            }

            if (score > bestScore) {
                secondBest = bestScore;
                bestScore = score;
                bestSlot = fSlot;
            } else if (score > secondBest) {
                secondBest = score;
            }
        }

        if (bestSlot < 0 || bestScore < 25) return -1;
        if (secondBest == bestScore && bestScore < 60) return -1;
        return bestSlot;
    }

    private static int findNearestStoreBefore(MethodNode mn, int beforeIdx, int slot) {
        for (int i = Math.min(beforeIdx - 1, mn.instructions.size() - 1); i >= 0; i--) {
            AbstractInsnNode insn = mn.instructions.get(i);
            if (insn instanceof VarInsnNode vin) {
                int op = vin.getOpcode();
                if (op >= Opcodes.ISTORE && op <= Opcodes.ASTORE && vin.var == slot) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static String storeProducerSignature(MethodNode mn, int storeIdx) {
        int steps = 0;
        StringBuilder arith = new StringBuilder();
        for (int i = storeIdx - 1; i >= 0 && steps < 10; i--) {
            AbstractInsnNode insn = mn.instructions.get(i);
            int op = insn.getOpcode();
            if (op < 0) continue;
            steps++;
            if (insn instanceof MethodInsnNode m) return "M:" + m.owner + "#" + m.name + m.desc;
            if (insn instanceof FieldInsnNode f) return "F:" + f.owner + "." + f.name + ":" + f.desc;
            if (insn instanceof TypeInsnNode t) return "T:" + t.getOpcode() + ":" + t.desc;
            if (insn instanceof LdcInsnNode l) return "L:" + l.cst;
            if (op >= Opcodes.IADD && op <= Opcodes.D2F) {
                if (arith.length() < 24) arith.append(op).append(',');
            }
        }
        return arith.length() > 0 ? ("A:" + arith) : "";
    }

    private static boolean sharedMemberPrefix(String a, String b) {
        int ha = a.indexOf('#');
        int hb = b.indexOf('#');
        if (ha > 0 && hb > 0) {
            int pa = a.indexOf('(', ha);
            int pb = b.indexOf('(', hb);
            String na = pa > ha ? a.substring(ha + 1, pa) : a.substring(ha + 1);
            String nb = pb > hb ? b.substring(hb + 1, pb) : b.substring(hb + 1);
            return na.equals(nb);
        }
        return false;
    }

    // ---- Internal scoring helpers ----

    private static int computeOrdinalInSlice(MethodNode mn, AbstractInsnNode targetInsn, int targetRawIdx, int lo, int hi) {
        int ord = 0;
        for (int i = Math.max(0, lo); i < targetRawIdx && i <= hi; i++) {
            AbstractInsnNode cur = mn.instructions.get(i);
            if (sameTargetMemberInsn(targetInsn, cur)) ord++;
        }
        return ord;
    }

    public static int countMatchesInSlice(MethodNode mn, AbstractInsnNode targetInsn, int lo, int hi) {
        int cnt = 0;
        int end = Math.min(hi, mn.instructions.size() - 1);
        for (int i = Math.max(0, lo); i <= end; i++) {
            if (sameTargetMemberInsn(targetInsn, mn.instructions.get(i))) cnt++;
        }
        return cnt;
    }

    private static boolean sameTargetMemberInsn(AbstractInsnNode a, AbstractInsnNode b) {
        if (a instanceof MethodInsnNode tm && b instanceof MethodInsnNode cm) {
            return tm.owner.equals(cm.owner) && tm.name.equals(cm.name) && tm.desc.equals(cm.desc);
        }
        if (a instanceof FieldInsnNode tf && b instanceof FieldInsnNode cf) {
            return tf.getOpcode() == cf.getOpcode() && tf.owner.equals(cf.owner)
                    && tf.name.equals(cf.name) && tf.desc.equals(cf.desc);
        }
        return false;
    }

    private static int nextRealInsnIdx(MethodNode mn, int rawIdx) {
        for (int i = rawIdx + 1; i < mn.instructions.size(); i++) {
            if (mn.instructions.get(i).getOpcode() >= 0) return i;
        }
        return -1;
    }

    private static String immediateConsumerSignature(MethodNode mn, int rawIdx) {
        int steps = 0;
        for (int i = rawIdx + 1; i < mn.instructions.size() && steps < 4; i++) {
            AbstractInsnNode insn = mn.instructions.get(i);
            int op = insn.getOpcode();
            if (op < 0) continue;
            steps++;
            if (insn instanceof JumpInsnNode) return "J:" + op;
            if (op >= Opcodes.ISTORE && op <= Opcodes.ASTORE) return "ST:" + op;
            if (op >= Opcodes.IRETURN && op <= Opcodes.RETURN) return "RET:" + op;
            if (insn instanceof MethodInsnNode m) return "M:" + m.owner + "#" + m.name + m.desc;
            if (insn instanceof FieldInsnNode f) return "F:" + op + ":" + f.owner + "." + f.name;
            if (op >= Opcodes.IADD && op <= Opcodes.DREM) return "ARITH:" + op;
            if (op == Opcodes.DCMPL || op == Opcodes.DCMPG || op == Opcodes.FCMPL || op == Opcodes.FCMPG || op == Opcodes.LCMP) {
                return "CMP:" + op;
            }
        }
        return "";
    }

    private static boolean consumerCategoryMatch(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) return false;
        if (a.startsWith("J:") && b.startsWith("J:")) return true;
        if (a.startsWith("CMP:") && b.startsWith("CMP:")) return true;
        if (a.startsWith("ST:") && b.startsWith("ST:")) return true;
        if (a.startsWith("RET:") && b.startsWith("RET:")) return true;
        return false;
    }

    private static Set<String> recentLoadedTypeHints(MethodNode mn, int rawIdx) {
        Set<String> hints = new HashSet<>();
        int steps = 0;
        for (int i = rawIdx - 1; i >= 0 && steps < 10; i--) {
            AbstractInsnNode insn = mn.instructions.get(i);
            if (insn.getOpcode() < 0) continue;
            steps++;
            if (insn instanceof FieldInsnNode f) hints.add("F:" + f.desc);
            else if (insn instanceof MethodInsnNode m) {
                String ret = Type.getReturnType(m.desc).getDescriptor();
                if (!"V".equals(ret)) hints.add("R:" + ret);
            } else if (insn instanceof VarInsnNode v && v.getOpcode() == Opcodes.ALOAD && v.var == 0) {
                hints.add("THIS");
            }
        }
        return hints;
    }

    private static String nearestMemberAnchor(MethodNode mn, int idx, int dir) {
        int steps = 0;
        for (int i = idx + dir; i >= 0 && i < mn.instructions.size() && steps < 25; i += dir) {
            AbstractInsnNode insn = mn.instructions.get(i);
            if (insn.getOpcode() < 0) continue;
            steps++;
            if (insn instanceof MethodInsnNode mi) return "M:" + mi.owner + "#" + mi.name + mi.desc;
            if (insn instanceof FieldInsnNode fi) return "F:" + fi.owner + "." + fi.name + ":" + fi.desc;
        }
        return "";
    }

    private static Set<String> camelStems(String name) {
        Set<String> out = new HashSet<>();
        if (name == null || name.isEmpty() || name.startsWith("method_") || name.startsWith("field_")) return out;
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '_' || c == '$') {
                addStem(out, cur);
            } else if (Character.isUpperCase(c) && cur.length() > 0) {
                addStem(out, cur);
                cur.append(Character.toLowerCase(c));
            } else {
                cur.append(Character.toLowerCase(c));
            }
        }
        addStem(out, cur);
        return out;
    }

    private static void addStem(Set<String> out, StringBuilder cur) {
        if (cur.length() >= 4) {
            String s = cur.toString();
            if (!s.equals("get") && !s.equals("set") && !s.equals("with") && !s.equals("from")) {
                out.add(s);
            }
        }
        cur.setLength(0);
    }

    public boolean isCompatibleType(String actualDesc, String expectedDesc) {
        if (actualDesc.equals(expectedDesc)) return true;
        if (expectedDesc.equals("Ljava/lang/Object;") && (actualDesc.startsWith("L") || actualDesc.startsWith("["))) {
            return true;
        }
        if (actualDesc.startsWith("L") && actualDesc.endsWith(";")
                && expectedDesc.startsWith("L") && expectedDesc.endsWith(";")) {
            String a = actualDesc.substring(1, actualDesc.length() - 1);
            String e = expectedDesc.substring(1, expectedDesc.length() - 1);
            return isSubtypeOf(a, e);
        }
        return false;
    }

    private boolean isRelatedOwner(String a, String b) {
        return isSubtypeOf(a, b) || isSubtypeOf(b, a);
    }

    public boolean isSubtypeOf(String sub, String sup) {
        if (sub.equals(sup)) return true;
        if ("java/lang/Object".equals(sup)) return true;
        Deque<String> q = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        q.add(sub);
        while (!q.isEmpty()) {
            String cur = q.poll();
            if (!seen.add(cur)) continue;
            if (cur.equals(sup)) return true;
            List<String> ps = hierarchyParents.get(cur);
            if (ps != null) q.addAll(ps);
        }
        return false;
    }

    public static final class ExactTypeInterpreter extends BasicInterpreter {
        private final Map<String, List<String>> parentsMap;

        public ExactTypeInterpreter(Map<String, List<String>> parentsMap) {
            super(Opcodes.ASM9);
            this.parentsMap = parentsMap != null ? parentsMap : Collections.emptyMap();
        }

        @Override
        public BasicValue newValue(Type type) {
            if (type == null) return BasicValue.UNINITIALIZED_VALUE;
            if (type.getSort() == Type.VOID) return null;
            if (type.getSort() == Type.OBJECT || type.getSort() == Type.ARRAY) return new BasicValue(type);
            return super.newValue(type);
        }

        @Override
        public BasicValue newOperation(AbstractInsnNode insn) throws AnalyzerException {
            if (insn.getOpcode() == Opcodes.NEW) return newValue(Type.getObjectType(((TypeInsnNode) insn).desc));
            if (insn.getOpcode() == Opcodes.ACONST_NULL) return new BasicValue(Type.getObjectType("null"));
            if (insn.getOpcode() == Opcodes.LDC) {
                Object cst = ((LdcInsnNode) insn).cst;
                if (cst instanceof String) return newValue(Type.getObjectType("java/lang/String"));
                if (cst instanceof Type) return newValue(Type.getObjectType("java/lang/Class"));
            }
            return super.newOperation(insn);
        }

        @Override
        public BasicValue unaryOperation(AbstractInsnNode insn, BasicValue value) throws AnalyzerException {
            if (insn.getOpcode() == Opcodes.CHECKCAST) return newValue(Type.getObjectType(((TypeInsnNode) insn).desc));
            if (insn.getOpcode() == Opcodes.NEWARRAY) {
                return switch (((IntInsnNode) insn).operand) {
                    case Opcodes.T_BOOLEAN -> newValue(Type.getType("[Z"));
                    case Opcodes.T_CHAR -> newValue(Type.getType("[C"));
                    case Opcodes.T_BYTE -> newValue(Type.getType("[B"));
                    case Opcodes.T_SHORT -> newValue(Type.getType("[S"));
                    case Opcodes.T_INT -> newValue(Type.getType("[I"));
                    case Opcodes.T_FLOAT -> newValue(Type.getType("[F"));
                    case Opcodes.T_DOUBLE -> newValue(Type.getType("[D"));
                    case Opcodes.T_LONG -> newValue(Type.getType("[J"));
                    default -> super.unaryOperation(insn, value);
                };
            }
            if (insn.getOpcode() == Opcodes.ANEWARRAY) {
                String d = ((TypeInsnNode) insn).desc;
                return newValue(Type.getType("[" + (d.startsWith("[") ? d : "L" + d + ";")));
            }
            return super.unaryOperation(insn, value);
        }

        @Override
        public BasicValue binaryOperation(AbstractInsnNode insn, BasicValue v1, BasicValue v2) throws AnalyzerException {
            if (insn.getOpcode() == Opcodes.AALOAD && v1 != null && v1.getType() != null && v1.getType().getSort() == Type.ARRAY) {
                String d = v1.getType().getDescriptor();
                if (d.length() > 1) return newValue(Type.getType(d.substring(1)));
            }
            return super.binaryOperation(insn, v1, v2);
        }

        @Override
        public BasicValue merge(BasicValue v1, BasicValue v2) {
            if (v1 == null) return v2;
            if (v2 == null) return v1;
            if (v1.equals(v2)) return v1;
            Type t1 = v1.getType(), t2 = v2.getType();
            if (t1 != null && t2 != null) {
                if ("null".equals(t1.getInternalName()) && (t2.getSort() == Type.OBJECT || t2.getSort() == Type.ARRAY)) return v2;
                if ("null".equals(t2.getInternalName()) && (t1.getSort() == Type.OBJECT || t1.getSort() == Type.ARRAY)) return v1;
                if (t1.getSort() == Type.OBJECT && t2.getSort() == Type.OBJECT) {
                    return new BasicValue(Type.getObjectType(findCommonSuper(t1.getInternalName(), t2.getInternalName())));
                }
                if ((t1.getSort() == Type.OBJECT || t1.getSort() == Type.ARRAY)
                        && (t2.getSort() == Type.OBJECT || t2.getSort() == Type.ARRAY)) return BasicValue.REFERENCE_VALUE;
            }
            return super.merge(v1, v2);
        }

        private String findCommonSuper(String a, String b) {
            if (a.equals(b)) return a;
            Set<String> ancA = new LinkedHashSet<>();
            Deque<String> q = new ArrayDeque<>();
            q.add(a);
            while (!q.isEmpty()) {
                String cur = q.poll();
                if (!ancA.add(cur)) continue;
                List<String> ps = parentsMap.get(cur);
                if (ps != null && !ps.isEmpty()) q.add(ps.get(0));
            }
            q.add(b);
            Set<String> seenB = new HashSet<>();
            while (!q.isEmpty()) {
                String cur = q.poll();
                if (!seenB.add(cur)) continue;
                if (ancA.contains(cur)) return cur;
                List<String> ps = parentsMap.get(cur);
                if (ps != null && !ps.isEmpty()) q.add(ps.get(0));
            }
            return "java/lang/Object";
        }
    }
}
