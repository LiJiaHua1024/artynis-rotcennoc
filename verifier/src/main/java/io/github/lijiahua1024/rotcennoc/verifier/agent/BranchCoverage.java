package io.github.lijiahua1024.rotcennoc.verifier.agent;

import io.github.lijiahua1024.rotcennoc.verifier.agent.boot.CoverageRuntime;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.IincInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.MultiANewArrayInsnNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Branch-level coverage instrumentation and reporting for the D29.3 coverage gate.
 *
 * <p>Zero third-party dependencies beyond ASM 9.x (no Gson), so it executes safely inside
 * {@link VerifierAgent} on both Forge's ModLauncher/JPMS and Fabric's KnotClassLoader.
 */
public final class BranchCoverage {
    private static final String COVERAGE_OWNER =
            "io/github/lijiahua1024/rotcennoc/verifier/agent/boot/CoverageRuntime";
    private static final String MIXIN_MERGED_DESC =
            "Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;";
    private static final String KERNEL_CONFIG_OWNER =
            "io/github/lijiahua1024/rotcennoc/kernel/KernelConfig";
    private static final byte[] MIXIN_MERGED_MARKER =
            "MixinMerged".getBytes(StandardCharsets.US_ASCII);
    private static final Pattern HUNK_HEADER = Pattern.compile("^@@ -(\\d+)(?:,(\\d+))? \\+(\\d+)(?:,(\\d+))? @@");

    private BranchCoverage() {
    }

    public record SwitchCaseRecord(int caseIndex, boolean isDefault, int edgeId) {
    }

    public record BranchRecord(
            int index,
            String opcode,
            int line,
            String exempt,
            int takenEdgeId,
            int notTakenEdgeId,
            List<SwitchCaseRecord> switchCases
    ) {
        public boolean isSwitch() {
            return switchCases != null && !switchCases.isEmpty();
        }
    }

    public record MethodRecord(
            String key,
            String mixinClass,
            int methodHitEdgeId,
            List<BranchRecord> branches,
            List<String> targets,
            List<String> calledBy
    ) {
        public MethodRecord(String key, String mixinClass, int methodHitEdgeId, List<BranchRecord> branches) {
            this(key, mixinClass, methodHitEdgeId, branches, List.of(), List.of());
        }
    }

    public static final class Session {
        private final String side;
        private final Path outFile;
        private final Set<String> mixinClasses;
        private final Map<String, Set<String>> diffMethodsByClass;
        private final Map<String, Set<String>> forgeTargetsByClass;
        private final Map<String, String> supersededVanillaByForgeKey;
        private final Path vanillaSrgJar;
        private final Path userdevJar;

        private final ConcurrentHashMap<String, MethodRecord> recordedMethods = new ConcurrentHashMap<>();
        private final List<String> errors = Collections.synchronizedList(new ArrayList<>());

        public Session(
                String side,
                Path outFile,
                Set<String> mixinClasses,
                Map<String, Set<String>> diffMethodsByClass,
                Map<String, Set<String>> forgeTargetsByClass,
                Path vanillaSrgJar,
                Path userdevJar
        ) {
            this(side, outFile, mixinClasses, diffMethodsByClass, forgeTargetsByClass, Map.of(), vanillaSrgJar, userdevJar);
        }

        public Session(
                String side,
                Path outFile,
                Set<String> mixinClasses,
                Map<String, Set<String>> diffMethodsByClass,
                Map<String, Set<String>> forgeTargetsByClass,
                Map<String, String> supersededVanillaByForgeKey,
                Path vanillaSrgJar,
                Path userdevJar
        ) {
            this.side = side;
            this.outFile = outFile;
            this.mixinClasses = Set.copyOf(mixinClasses);
            this.diffMethodsByClass = diffMethodsByClass;
            this.forgeTargetsByClass = forgeTargetsByClass;
            this.supersededVanillaByForgeKey = supersededVanillaByForgeKey == null ? Map.of() : Map.copyOf(supersededVanillaByForgeKey);
            this.vanillaSrgJar = vanillaSrgJar;
            this.userdevJar = userdevJar;
        }

        public static Session fromPropertiesFile(Path specFile) throws IOException {
            Properties props = new Properties();
            try (InputStream is = Files.newInputStream(specFile)) {
                props.load(is);
            }
            String side = props.getProperty("side", "").trim();
            String outStr = props.getProperty("out", "").trim();
            if (side.isEmpty() || outStr.isEmpty()) {
                throw new IllegalArgumentException("Branch coverage spec requires 'side' and 'out': " + specFile);
            }
            Set<String> mixinClasses = parseCsvSet(props.getProperty("mixinClasses", ""));
            Map<String, Set<String>> diffMethods = parseClassMemberMap(props.getProperty("diffMethods", ""));
            Map<String, Set<String>> forgeTargets = parseClassMemberMap(props.getProperty("targets", ""));
            Map<String, String> supersededVanilla = parseSupersededTargetMap(props.getProperty("supersededTargets", ""));
            String vanillaProp = props.getProperty("vanillaSrgJar", "").trim();
            String userdevProp = props.getProperty("userdevJar", "").trim();
            return new Session(
                    side,
                    Path.of(outStr),
                    mixinClasses,
                    diffMethods,
                    forgeTargets,
                    supersededVanilla,
                    vanillaProp.isEmpty() ? null : Path.of(vanillaProp),
                    userdevProp.isEmpty() ? null : Path.of(userdevProp)
            );
        }

        public boolean mightInterest(String className, byte[] classBytes) {
            if (className == null || classBytes == null) {
                return false;
            }
            if ("forge".equals(side)) {
                return forgeTargetsByClass.containsKey(className);
            }
            if (diffMethodsByClass.containsKey(className)) {
                return true;
            }
            if (!mixinClasses.isEmpty() && containsAscii(classBytes, MIXIN_MERGED_MARKER)) {
                return true;
            }
            return false;
        }

        public byte[] transform(ClassLoader loader, String className, byte[] classBytes) {
            if (!mightInterest(className, classBytes)) {
                return null;
            }
            try {
                if ("forge".equals(side)) {
                    return instrumentForgeClass(loader, className, classBytes);
                }
                return instrumentActualClass(loader, className, classBytes);
            } catch (Throwable t) {
                String msg = "Failed to instrument " + className + " (" + side + "): " + t;
                errors.add(msg);
                System.err.println("[BranchCoverage] " + msg);
                t.printStackTrace(System.err);
                return null;
            }
        }

        private byte[] instrumentActualClass(ClassLoader loader, String className, byte[] classBytes) {
            ClassNode cn = parseSkipFrames(classBytes);
            Set<String> wantedDiffSigs = diffMethodsByClass.getOrDefault(className, Set.of());
            Map<MethodNode, String> targetMethods = new LinkedHashMap<>();

            for (MethodNode mn : cn.methods) {
                if (!isInstrumentable(mn)) {
                    continue;
                }
                String mergedMixin = extractMixinMergedOwner(mn);
                if (mergedMixin != null && mixinClasses.contains(mergedMixin)) {
                    targetMethods.put(mn, mergedMixin);
                } else if (wantedDiffSigs.contains(mn.name + mn.desc) || wantedDiffSigs.contains(mn.name)) {
                    targetMethods.put(mn, "");
                }
            }
            if (targetMethods.isEmpty()) {
                return null;
            }
            Map<MethodNode, List<String>> calledByMap = computeActualCallers(cn, targetMethods);
            for (Map.Entry<MethodNode, String> entry : targetMethods.entrySet()) {
                MethodNode mn = entry.getKey();
                MethodRecord rec = instrumentMethodBranches(
                        cn.name, mn, entry.getValue(), null, List.of(), calledByMap.getOrDefault(mn, List.of()));
                recordedMethods.put(rec.key(), rec);
            }
            return writeClass(cn, loader, className, classBytes);
        }

        private static Map<MethodNode, List<String>> computeActualCallers(
                ClassNode cn,
                Map<MethodNode, String> targetMethods
        ) {
            Map<String, MethodNode> bySig = new HashMap<>();
            for (MethodNode m : cn.methods) {
                bySig.put(m.name + m.desc, m);
            }
            Map<MethodNode, List<MethodNode>> sameClassCallees = new IdentityHashMap<>();
            for (MethodNode m : cn.methods) {
                if (m.instructions == null) {
                    continue;
                }
                List<MethodNode> callees = new ArrayList<>();
                for (AbstractInsnNode insn = m.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                    if (insn instanceof MethodInsnNode mi && cn.name.equals(mi.owner)) {
                        MethodNode callee = bySig.get(mi.name + mi.desc);
                        if (callee != null && callee != m) {
                            callees.add(callee);
                        }
                    } else if (insn instanceof InvokeDynamicInsnNode indy && indy.bsmArgs != null) {
                        for (Object arg : indy.bsmArgs) {
                            if (arg instanceof Handle h && cn.name.equals(h.getOwner())) {
                                MethodNode callee = bySig.get(h.getName() + h.getDesc());
                                if (callee != null && callee != m) {
                                    callees.add(callee);
                                }
                            }
                        }
                    }
                }
                if (!callees.isEmpty()) {
                    sameClassCallees.put(m, callees);
                }
            }

            Map<MethodNode, LinkedHashSet<String>> callersByTarget = new IdentityHashMap<>();
            for (MethodNode root : cn.methods) {
                if (targetMethods.containsKey(root) || extractMixinMergedOwner(root) != null) {
                    continue;
                }
                List<MethodNode> direct = sameClassCallees.get(root);
                if (direct == null || direct.isEmpty()) {
                    continue;
                }
                String rootSig = root.name + root.desc;
                Set<MethodNode> visited = Collections.newSetFromMap(new IdentityHashMap<>());
                Deque<MethodNode> queue = new ArrayDeque<>();
                for (MethodNode c : direct) {
                    if (targetMethods.containsKey(c) && visited.add(c)) {
                        queue.add(c);
                    }
                }
                while (!queue.isEmpty()) {
                    MethodNode cur = queue.poll();
                    callersByTarget.computeIfAbsent(cur, k -> new LinkedHashSet<>()).add(rootSig);
                    String curMixin = targetMethods.get(cur);
                    List<MethodNode> nexts = sameClassCallees.get(cur);
                    if (nexts == null) {
                        continue;
                    }
                    for (MethodNode nxt : nexts) {
                        if (targetMethods.containsKey(nxt)
                                && Objects.equals(curMixin, targetMethods.get(nxt))
                                && visited.add(nxt)) {
                            queue.add(nxt);
                        }
                    }
                }
            }

            Map<MethodNode, List<String>> out = new IdentityHashMap<>();
            for (Map.Entry<MethodNode, LinkedHashSet<String>> e : callersByTarget.entrySet()) {
                List<String> sorted = new ArrayList<>(e.getValue());
                Collections.sort(sorted);
                out.put(e.getKey(), List.copyOf(sorted));
            }
            return out;
        }

        private byte[] instrumentForgeClass(ClassLoader loader, String className, byte[] classBytes) throws IOException {
            Set<String> targetMethodNames = forgeTargetsByClass.get(className);
            if (targetMethodNames == null || targetMethodNames.isEmpty()) {
                return null;
            }
            ClassNode cn = parseSkipFrames(classBytes);
            ClassNode vanillaCn = loadVanillaClass(className);
            Set<Integer> patchChangedLines = loadPatchChangedLines(className);

            Map<String, MethodNode> vanillaBySig = new HashMap<>();
            if (vanillaCn != null && vanillaCn.methods != null) {
                for (MethodNode vm : vanillaCn.methods) {
                    vanillaBySig.put(vm.name + vm.desc, vm);
                }
            }
            Map<String, MethodNode> forgeBySig = new LinkedHashMap<>();
            for (MethodNode fm : cn.methods) {
                forgeBySig.put(fm.name + fm.desc, fm);
            }

            // Primary target methods matching the question's method specifier
            Map<MethodNode, Set<AbstractInsnNode>> methodChangedBranches = new LinkedHashMap<>();
            Map<MethodNode, LinkedHashSet<String>> methodTargetOwners = new LinkedHashMap<>();
            Map<String, LinkedHashSet<String>> helperOwnersBySig = new HashMap<>();
            Deque<MethodNode> newHelperQueue = new ArrayDeque<>();

            for (MethodNode fm : cn.methods) {
                if (!isInstrumentable(fm)) {
                    continue;
                }
                String sig = fm.name + fm.desc;
                LinkedHashSet<String> matchedOwners = new LinkedHashSet<>();
                if (targetMethodNames.contains(fm.name)) {
                    matchedOwners.add(className + "#" + fm.name);
                }
                if (targetMethodNames.contains(sig)) {
                    matchedOwners.add(className + "#" + sig);
                }
                if (matchedOwners.isEmpty()) {
                    continue;
                }
                methodTargetOwners.computeIfAbsent(fm, k -> new LinkedHashSet<>()).addAll(matchedOwners);
                MethodNode vm = vanillaBySig.get(sig);
                if (vm == null) {
                    String supersededVanillaSig = supersededVanillaByForgeKey.get(className + "#" + sig);
                    if (supersededVanillaSig != null) {
                        vm = vanillaBySig.get(supersededVanillaSig);
                    }
                }
                if (vm == null) {
                    // Entire method added by Forge (e.g. LootTable#addPool): track all branches.
                    methodChangedBranches.put(fm, null);
                    enqueueNewSelfHelpers(cn.name, fm, null, vanillaBySig, forgeBySig,
                            matchedOwners, helperOwnersBySig, newHelperQueue);
                } else {
                    Set<AbstractInsnNode> changedInsns = findForgeChangedInstructions(vm, fm, patchChangedLines);
                    Set<AbstractInsnNode> changedBranches = selectChangedBranches(fm, changedInsns, patchChangedLines);
                    methodChangedBranches.put(fm, changedBranches);
                    enqueueNewSelfHelpers(cn.name, fm, changedInsns, vanillaBySig, forgeBySig,
                            matchedOwners, helperOwnersBySig, newHelperQueue);
                }
            }

            // Recursively include patch-added helper methods and synthetic lambdas invoked from changed instructions
            while (!newHelperQueue.isEmpty()) {
                MethodNode helper = newHelperQueue.poll();
                if (!isInstrumentable(helper)) {
                    continue;
                }
                String helperSig = helper.name + helper.desc;
                Set<String> owners = helperOwnersBySig.getOrDefault(helperSig, new LinkedHashSet<>());
                methodTargetOwners.computeIfAbsent(helper, k -> new LinkedHashSet<>()).addAll(owners);
                methodChangedBranches.putIfAbsent(helper, null);
                enqueueNewSelfHelpers(cn.name, helper, null, vanillaBySig, forgeBySig,
                        owners, helperOwnersBySig, newHelperQueue);
            }

            if (methodChangedBranches.isEmpty()) {
                return null;
            }
            for (Map.Entry<MethodNode, Set<AbstractInsnNode>> entry : methodChangedBranches.entrySet()) {
                MethodNode mn = entry.getKey();
                List<String> owners = new ArrayList<>(methodTargetOwners.getOrDefault(mn, new LinkedHashSet<>()));
                Collections.sort(owners);
                MethodRecord rec = instrumentMethodBranches(
                        cn.name, mn, null, entry.getValue(), List.copyOf(owners), List.of());
                recordedMethods.put(rec.key(), rec);
            }
            return writeClass(cn, loader, className, classBytes);
        }

        private ClassNode loadVanillaClass(String internalName) throws IOException {
            if (vanillaSrgJar == null || !Files.isRegularFile(vanillaSrgJar)) {
                return null;
            }
            try (ZipFile zf = new ZipFile(vanillaSrgJar.toFile())) {
                ZipEntry entry = zf.getEntry(internalName + ".class");
                if (entry == null) {
                    return null;
                }
                try (InputStream is = zf.getInputStream(entry)) {
                    return parseSkipFrames(is.readAllBytes());
                }
            }
        }

        private Set<Integer> loadPatchChangedLines(String internalName) throws IOException {
            if (userdevJar == null || !Files.isRegularFile(userdevJar)) {
                return Set.of();
            }
            String topLevel = internalName.contains("$")
                    ? internalName.substring(0, internalName.indexOf('$'))
                    : internalName;
            try (ZipFile zf = new ZipFile(userdevJar.toFile())) {
                ZipEntry entry = zf.getEntry("patches/" + topLevel + ".java.patch");
                if (entry == null) {
                    return Set.of();
                }
                try (InputStream is = zf.getInputStream(entry)) {
                    String patchText = new String(is.readAllBytes(), StandardCharsets.UTF_8);
                    return parsePatchChangedLines(patchText);
                }
            }
        }

        public String toJson() {
            List<MethodRecord> sorted = new ArrayList<>(recordedMethods.values());
            sorted.sort(Comparator.comparing(MethodRecord::key));

            StringBuilder sb = new StringBuilder(4096);
            sb.append("{\n  \"side\": ").append(jsonStr(side)).append(",\n");
            if (!errors.isEmpty()) {
                sb.append("  \"errors\": [");
                synchronized (errors) {
                    for (int i = 0; i < errors.size(); i++) {
                        if (i > 0) sb.append(", ");
                        sb.append(jsonStr(errors.get(i)));
                    }
                }
                sb.append("],\n");
            }
            sb.append("  \"methods\": [\n");
            for (int i = 0; i < sorted.size(); i++) {
                MethodRecord m = sorted.get(i);
                sb.append("    {\n");
                sb.append("      \"key\": ").append(jsonStr(m.key())).append(",\n");
                if (m.mixinClass() != null && !m.mixinClass().isEmpty()) {
                    sb.append("      \"mixin\": ").append(jsonStr(m.mixinClass())).append(",\n");
                }
                if (m.targets() != null && !m.targets().isEmpty()) {
                    sb.append("      \"targets\": [");
                    for (int t = 0; t < m.targets().size(); t++) {
                        if (t > 0) sb.append(", ");
                        sb.append(jsonStr(m.targets().get(t)));
                    }
                    sb.append("],\n");
                }
                if (m.calledBy() != null && !m.calledBy().isEmpty()) {
                    sb.append("      \"calledBy\": [");
                    for (int c = 0; c < m.calledBy().size(); c++) {
                        if (c > 0) sb.append(", ");
                        sb.append(jsonStr(m.calledBy().get(c)));
                    }
                    sb.append("],\n");
                }
                sb.append("      \"hit\": ").append(CoverageRuntime.isBranchHit(m.methodHitEdgeId())).append(",\n");
                sb.append("      \"branches\": [");
                List<BranchRecord> brs = m.branches();
                if (!brs.isEmpty()) {
                    sb.append('\n');
                    for (int j = 0; j < brs.size(); j++) {
                        BranchRecord b = brs.get(j);
                        sb.append("        {\"index\": ").append(b.index())
                                .append(", \"opcode\": ").append(jsonStr(b.opcode()));
                        if (b.line() > 0) {
                            sb.append(", \"line\": ").append(b.line());
                        }
                        if (b.exempt() != null) {
                            sb.append(", \"exempt\": ").append(jsonStr(b.exempt()));
                        }
                        if (b.isSwitch()) {
                            boolean allNonDefault = true;
                            boolean defaultHit = false;
                            sb.append(", \"cases\": [");
                            for (int k = 0; k < b.switchCases().size(); k++) {
                                SwitchCaseRecord sc = b.switchCases().get(k);
                                boolean hit = CoverageRuntime.isBranchHit(sc.edgeId());
                                if (sc.isDefault()) {
                                    defaultHit = hit;
                                } else if (!hit) {
                                    allNonDefault = false;
                                }
                                if (k > 0) sb.append(", ");
                                sb.append("{\"caseIndex\": ").append(sc.caseIndex())
                                        .append(", \"isDefault\": ").append(sc.isDefault())
                                        .append(", \"hit\": ").append(hit).append('}');
                            }
                            sb.append("], \"taken\": ").append(allNonDefault)
                                    .append(", \"notTaken\": ").append(defaultHit).append('}');
                        } else {
                            sb.append(", \"taken\": ").append(CoverageRuntime.isBranchHit(b.takenEdgeId()))
                                    .append(", \"notTaken\": ").append(CoverageRuntime.isBranchHit(b.notTakenEdgeId()))
                                    .append('}');
                        }
                        if (j + 1 < brs.size()) sb.append(',');
                        sb.append('\n');
                    }
                    sb.append("      ]");
                } else {
                    sb.append(']');
                }
                sb.append("\n    }");
                if (i + 1 < sorted.size()) sb.append(',');
                sb.append('\n');
            }
            sb.append("  ]\n}\n");
            return sb.toString();
        }

        public void writeReport() {
            try {
                if (outFile.getParent() != null) {
                    Files.createDirectories(outFile.getParent());
                }
                Path tmp = outFile.resolveSibling(outFile.getFileName() + ".tmp");
                Files.writeString(tmp, toJson(), StandardCharsets.UTF_8);
                Files.move(tmp, outFile, StandardCopyOption.REPLACE_EXISTING);
            } catch (Throwable t) {
                System.err.println("[BranchCoverage] Failed to write report " + outFile + ": " + t);
            }
        }
    }

    static Set<Integer> parsePatchChangedLines(String patchText) {
        Set<Integer> changed = new HashSet<>();
        List<String> lines = Arrays.asList(patchText.replace("\r\n", "\n").split("\n", -1));
        int idx = 0;
        while (idx < lines.size()) {
            Matcher m = HUNK_HEADER.matcher(lines.get(idx));
            if (!m.find()) {
                idx++;
                continue;
            }
            int curNewLine = Integer.parseInt(m.group(3));
            idx++;
            while (idx < lines.size()
                    && !lines.get(idx).startsWith("@@ ")
                    && !lines.get(idx).startsWith("--- ")) {
                String l = lines.get(idx);
                if (l.startsWith("+")) {
                    changed.add(curNewLine);
                    curNewLine++;
                } else if (l.startsWith("-")) {
                    changed.add(curNewLine);
                } else if (l.startsWith(" ")) {
                    curNewLine++;
                }
                idx++;
            }
        }
        return changed;
    }

    /**
     * Aligns vanilla and Forge method bytecode via instruction-token LCS (ignoring local slot index
     * shifts so an inserted local variable in Forge does not mark the entire method as changed).
     */
    static Set<AbstractInsnNode> findForgeChangedInstructions(
            MethodNode vanillaMn,
            MethodNode forgeMn,
            Set<Integer> patchChangedLines
    ) {
        List<AbstractInsnNode> vInsns = executableInstructions(vanillaMn);
        List<AbstractInsnNode> fInsns = executableInstructions(forgeMn);
        List<String> vTokens = new ArrayList<>(vInsns.size());
        for (AbstractInsnNode insn : vInsns) vTokens.add(insnToken(insn));
        List<String> fTokens = new ArrayList<>(fInsns.size());
        for (AbstractInsnNode insn : fInsns) fTokens.add(insnToken(insn));

        boolean[] inLcs = lcsMatchedInSecond(vTokens, fTokens);
        Set<AbstractInsnNode> changed = Collections.newSetFromMap(new IdentityHashMap<>());
        int curLine = -1;
        Map<AbstractInsnNode, Integer> insnLines = mapInstructionLines(forgeMn);
        for (int i = 0; i < fInsns.size(); i++) {
            AbstractInsnNode insn = fInsns.get(i);
            curLine = insnLines.getOrDefault(insn, curLine);
            boolean lineAllowed = patchChangedLines.isEmpty()
                    || (curLine > 0 && patchChangedLines.contains(curLine));
            if (!inLcs[i] && lineAllowed) {
                changed.add(insn);
            }
        }
        return changed;
    }

    static Set<AbstractInsnNode> selectChangedBranches(
            MethodNode forgeMn,
            Set<AbstractInsnNode> changedInsns,
            Set<Integer> patchChangedLines
    ) {
        Set<AbstractInsnNode> selected = Collections.newSetFromMap(new IdentityHashMap<>());
        int curLine = -1;
        boolean blockHasChangedEval = false;
        for (AbstractInsnNode insn = forgeMn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof LineNumberNode ln) {
                curLine = ln.line;
                continue;
            }
            if (insn instanceof LabelNode) {
                blockHasChangedEval = false;
                continue;
            }
            int op = insn.getOpcode();
            if (op < 0) {
                continue;
            }
            if (isBranchInstruction(insn)) {
                boolean lineAllowed = patchChangedLines.isEmpty()
                        || (curLine > 0 && patchChangedLines.contains(curLine));
                if (lineAllowed && (changedInsns.contains(insn) || blockHasChangedEval)) {
                    selected.add(insn);
                }
                blockHasChangedEval = false;
            } else if (isStatementBoundary(insn)) {
                blockHasChangedEval = false;
            } else if (changedInsns.contains(insn)) {
                blockHasChangedEval = true;
            }
        }
        return selected;
    }

    private static boolean isStatementBoundary(AbstractInsnNode insn) {
        int op = insn.getOpcode();
        if (insn instanceof JumpInsnNode || op == Opcodes.ATHROW
                || (op >= Opcodes.IRETURN && op <= Opcodes.RETURN)
                || op == Opcodes.POP || op == Opcodes.POP2
                || (op >= Opcodes.IASTORE && op <= Opcodes.SASTORE)) {
            return true;
        }
        if (insn instanceof VarInsnNode vi && isStore(vi.getOpcode())) {
            return true;
        }
        if (insn instanceof FieldInsnNode fi && (op == Opcodes.PUTFIELD || op == Opcodes.PUTSTATIC)) {
            return true;
        }
        if (insn instanceof MethodInsnNode mi && Type.getReturnType(mi.desc).getSort() == Type.VOID) {
            return true;
        }
        return false;
    }

    private static void enqueueNewSelfHelpers(
            String className,
            MethodNode mn,
            Set<AbstractInsnNode> scopeInsns,
            Map<String, MethodNode> vanillaBySig,
            Map<String, MethodNode> forgeBySig,
            Set<String> callerOwners,
            Map<String, LinkedHashSet<String>> helperOwnersBySig,
            Deque<MethodNode> queue
    ) {
        if (mn.instructions == null) {
            return;
        }
        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (scopeInsns != null && !scopeInsns.contains(insn)) {
                continue;
            }
            if (insn instanceof MethodInsnNode mi && className.equals(mi.owner)) {
                String sig = mi.name + mi.desc;
                if (!vanillaBySig.containsKey(sig)) {
                    LinkedHashSet<String> owners = helperOwnersBySig.computeIfAbsent(sig, k -> new LinkedHashSet<>());
                    if (owners.addAll(callerOwners)) {
                        MethodNode target = forgeBySig.get(sig);
                        if (target != null) {
                            queue.add(target);
                        }
                    }
                }
            } else if (insn instanceof InvokeDynamicInsnNode indy && indy.bsmArgs != null) {
                for (Object arg : indy.bsmArgs) {
                    if (arg instanceof Handle h && className.equals(h.getOwner())) {
                        String sig = h.getName() + h.getDesc();
                        if (!vanillaBySig.containsKey(sig)) {
                            LinkedHashSet<String> owners = helperOwnersBySig.computeIfAbsent(sig, k -> new LinkedHashSet<>());
                            if (owners.addAll(callerOwners)) {
                                MethodNode target = forgeBySig.get(sig);
                                if (target != null) {
                                    queue.add(target);
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Instruments {@code mn} in place with a method-entry hit probe and branch-edge hit probes.
     *
     * @param allowedBranches if non-null, only branch instructions in this identity set are instrumented
     *                        (while branch indices still match 0-based order across all branches in {@code mn}).
     */
    public static MethodRecord instrumentMethodBranches(
            String internalClassName,
            MethodNode mn,
            String mixinClass,
            Set<AbstractInsnNode> allowedBranches
    ) {
        return instrumentMethodBranches(internalClassName, mn, mixinClass, allowedBranches, List.of(), List.of());
    }

    public static MethodRecord instrumentMethodBranches(
            String internalClassName,
            MethodNode mn,
            String mixinClass,
            Set<AbstractInsnNode> allowedBranches,
            List<String> targets,
            List<String> calledBy
    ) {
        int methodHitId = CoverageRuntime.allocateBranchEdges(1);
        List<BranchRecord> records = new ArrayList<>();

        // Collect branches first so mutations to mn.instructions do not perturb iteration or indices.
        record PendingBranch(AbstractInsnNode insn, int index, int line, String exempt) {
        }
        List<PendingBranch> pending = new ArrayList<>();
        int curLine = -1;
        int branchIndex = 0;
        AbstractInsnNode prevReal = null;
        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof LineNumberNode ln) {
                curLine = ln.line;
                continue;
            }
            if (insn.getOpcode() < 0) {
                continue;
            }
            if (isBranchInstruction(insn)) {
                if (allowedBranches == null || allowedBranches.contains(insn)) {
                    String exempt = isKernelConfigEnabledJump(prevReal, insn) ? "KernelConfig.isEnabled" : null;
                    pending.add(new PendingBranch(insn, branchIndex, curLine, exempt));
                }
                branchIndex++;
            }
            prevReal = insn;
        }

        // Insert method entry hit probe (safe for constructors and loops starting at bci 0).
        InsnList entryProbe = new InsnList();
        emitBranchHit(entryProbe, methodHitId);
        mn.instructions.insert(entryProbe);

        for (PendingBranch pb : pending) {
            if (pb.insn instanceof JumpInsnNode ji) {
                int baseId = CoverageRuntime.allocateBranchEdges(2);
                int takenId = baseId;
                int notTakenId = baseId + 1;
                LabelNode origTarget = ji.label;
                LabelNode takenTramp = new LabelNode();
                LabelNode fallthrough = new LabelNode();
                ji.label = takenTramp;

                InsnList after = new InsnList();
                emitBranchHit(after, notTakenId);
                after.add(new JumpInsnNode(Opcodes.GOTO, fallthrough));
                after.add(takenTramp);
                emitBranchHit(after, takenId);
                after.add(new JumpInsnNode(Opcodes.GOTO, origTarget));
                after.add(fallthrough);
                mn.instructions.insert(ji, after);

                records.add(new BranchRecord(
                        pb.index, opcodeName(ji.getOpcode()), pb.line, pb.exempt,
                        takenId, notTakenId, List.of()));
            } else if (pb.insn instanceof TableSwitchInsnNode ts) {
                records.add(instrumentSwitch(mn.instructions, ts, ts.dflt, ts.labels,
                        pb.index, "TABLESWITCH", pb.line, lbl -> ts.dflt = lbl));
            } else if (pb.insn instanceof LookupSwitchInsnNode ls) {
                records.add(instrumentSwitch(mn.instructions, ls, ls.dflt, ls.labels,
                        pb.index, "LOOKUPSWITCH", pb.line, lbl -> ls.dflt = lbl));
            }
        }

        return new MethodRecord(
                BytecodeUtils.methodKey(internalClassName, mn.name, mn.desc),
                mixinClass,
                methodHitId,
                records,
                targets,
                calledBy
        );
    }

    private interface LabelSetter {
        void set(LabelNode label);
    }

    private static BranchRecord instrumentSwitch(
            InsnList insns,
            AbstractInsnNode switchInsn,
            LabelNode dflt,
            List<LabelNode> labels,
            int branchIndex,
            String opcode,
            int line,
            LabelSetter setDefault
    ) {
        // Deduplicate switch targets while keeping default first so gap entries in TABLESWITCH
        // pointing to dflt are not double-counted as unreachable cases.
        List<LabelNode> uniqueTargets = new ArrayList<>();
        Map<LabelNode, LabelNode> origToTramp = new IdentityHashMap<>();
        uniqueTargets.add(dflt);
        origToTramp.put(dflt, new LabelNode());
        for (LabelNode lbl : labels) {
            if (!origToTramp.containsKey(lbl)) {
                uniqueTargets.add(lbl);
                origToTramp.put(lbl, new LabelNode());
            }
        }

        int baseId = CoverageRuntime.allocateBranchEdges(uniqueTargets.size());
        setDefault.set(origToTramp.get(dflt));
        for (int i = 0; i < labels.size(); i++) {
            labels.set(i, origToTramp.get(labels.get(i)));
        }

        List<SwitchCaseRecord> caseRecords = new ArrayList<>(uniqueTargets.size());
        InsnList trampolines = new InsnList();
        for (int i = 0; i < uniqueTargets.size(); i++) {
            LabelNode orig = uniqueTargets.get(i);
            LabelNode tramp = origToTramp.get(orig);
            int edgeId = baseId + i;
            trampolines.add(tramp);
            emitBranchHit(trampolines, edgeId);
            trampolines.add(new JumpInsnNode(Opcodes.GOTO, orig));
            caseRecords.add(new SwitchCaseRecord(i, orig == dflt, edgeId));
        }
        insns.insert(switchInsn, trampolines);

        return new BranchRecord(branchIndex, opcode, line, null, -1, -1, caseRecords);
    }

    private static void emitBranchHit(InsnList list, int edgeId) {
        if (edgeId >= -1 && edgeId <= 5) {
            list.add(new InsnNode(Opcodes.ICONST_0 + edgeId));
        } else if (edgeId >= Byte.MIN_VALUE && edgeId <= Byte.MAX_VALUE) {
            list.add(new IntInsnNode(Opcodes.BIPUSH, edgeId));
        } else if (edgeId >= Short.MIN_VALUE && edgeId <= Short.MAX_VALUE) {
            list.add(new IntInsnNode(Opcodes.SIPUSH, edgeId));
        } else {
            list.add(new LdcInsnNode(edgeId));
        }
        list.add(new MethodInsnNode(Opcodes.INVOKESTATIC, COVERAGE_OWNER, "hitBranch", "(I)V", false));
    }

    static boolean isBranchInstruction(AbstractInsnNode insn) {
        if (insn instanceof JumpInsnNode ji) {
            int op = ji.getOpcode();
            return (op >= Opcodes.IFEQ && op <= Opcodes.IF_ACMPNE)
                    || op == Opcodes.IFNULL
                    || op == Opcodes.IFNONNULL;
        }
        return insn instanceof TableSwitchInsnNode || insn instanceof LookupSwitchInsnNode;
    }

    private static boolean isKernelConfigEnabledJump(AbstractInsnNode prevReal, AbstractInsnNode jump) {
        if (!(jump instanceof JumpInsnNode ji)) {
            return false;
        }
        int op = ji.getOpcode();
        if (op != Opcodes.IFEQ && op != Opcodes.IFNE) {
            return false;
        }
        return prevReal instanceof MethodInsnNode mi
                && mi.getOpcode() == Opcodes.INVOKESTATIC
                && KERNEL_CONFIG_OWNER.equals(mi.owner)
                && "isEnabled".equals(mi.name)
                && "()Z".equals(mi.desc);
    }

    private static boolean isInstrumentable(MethodNode mn) {
        return (mn.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) == 0
                && mn.instructions != null
                && mn.instructions.size() > 0;
    }

    private static String extractMixinMergedOwner(MethodNode mn) {
        for (List<AnnotationNode> list : Arrays.asList(mn.visibleAnnotations, mn.invisibleAnnotations)) {
            if (list == null) continue;
            for (AnnotationNode ann : list) {
                if (MIXIN_MERGED_DESC.equals(ann.desc) && ann.values != null) {
                    for (int i = 0; i + 1 < ann.values.size(); i += 2) {
                        if ("mixin".equals(ann.values.get(i)) && ann.values.get(i + 1) instanceof String s) {
                            return s;
                        }
                    }
                }
            }
        }
        return null;
    }

    private static ClassNode parseSkipFrames(byte[] bytes) {
        ClassNode cn = new ClassNode(Opcodes.ASM9);
        new ClassReader(bytes).accept(cn, ClassReader.SKIP_FRAMES);
        return cn;
    }

    static byte[] writeClass(ClassNode cn, ClassLoader loader, String selfName, byte[] selfBytes) {
        ResourceOnlyClassWriter cw = new ResourceOnlyClassWriter(loader, selfName, selfBytes);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static List<AbstractInsnNode> executableInstructions(MethodNode mn) {
        List<AbstractInsnNode> out = new ArrayList<>();
        if (mn.instructions == null) return out;
        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn.getOpcode() >= 0) {
                out.add(insn);
            }
        }
        return out;
    }

    private static Map<AbstractInsnNode, Integer> mapInstructionLines(MethodNode mn) {
        Map<AbstractInsnNode, Integer> map = new IdentityHashMap<>();
        if (mn.instructions == null) return map;
        int cur = -1;
        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof LineNumberNode ln) {
                cur = ln.line;
            } else if (insn.getOpcode() >= 0 && cur > 0) {
                map.put(insn, cur);
            }
        }
        return map;
    }

    private static String insnToken(AbstractInsnNode insn) {
        int op = insn.getOpcode();
        if (insn instanceof MethodInsnNode mi) {
            return op + ":M:" + mi.owner + "#" + mi.name + mi.desc;
        }
        if (insn instanceof FieldInsnNode fi) {
            return op + ":F:" + fi.owner + "#" + fi.name + ":" + fi.desc;
        }
        if (insn instanceof TypeInsnNode ti) {
            return op + ":T:" + ti.desc;
        }
        if (insn instanceof MultiANewArrayInsnNode ma) {
            return op + ":MA:" + ma.desc + ":" + ma.dims;
        }
        if (insn instanceof IntInsnNode ii) {
            return op + ":I:" + ii.operand;
        }
        if (insn instanceof LdcInsnNode ldc) {
            return op + ":LDC:" + ldc.cst;
        }
        if (insn instanceof InvokeDynamicInsnNode indy) {
            return op + ":INDY:" + indy.name + indy.desc + ":" + (indy.bsm == null ? "" : indy.bsm.getOwner());
        }
        if (insn instanceof VarInsnNode) {
            // Ignore local slot index so inserting a local in Forge does not shift all vanilla instructions out of LCS.
            return op + ":V";
        }
        if (insn instanceof IincInsnNode ii) {
            return op + ":IINC:" + ii.incr;
        }
        if (insn instanceof TableSwitchInsnNode ts) {
            return op + ":TS:" + ts.min + ":" + ts.max;
        }
        if (insn instanceof LookupSwitchInsnNode ls) {
            return op + ":LS:" + ls.keys;
        }
        return String.valueOf(op);
    }

    /**
     * Matches vanilla and Forge token sequences by recursively locking the longest contiguous
     * matching block (SequenceMatcher / Ratcliff-Obershelp). Unlike naive LCS, this keeps intact
     * vanilla blocks together instead of letting an inserted prefix steal a single {@code ILOAD}.
     */
    private static boolean[] lcsMatchedInSecond(List<String> a, List<String> b) {
        boolean[] matched = new boolean[b.size()];
        if (a.isEmpty() || b.isEmpty()) {
            return matched;
        }
        matchBlocks(a, 0, a.size(), b, 0, b.size(), matched);
        return matched;
    }

    private static void matchBlocks(
            List<String> a, int aLo, int aHi,
            List<String> b, int bLo, int bHi,
            boolean[] matchedB
    ) {
        if (aLo >= aHi || bLo >= bHi) {
            return;
        }
        int bestA = aLo;
        int bestB = bLo;
        int bestLen = 0;
        int bSpan = bHi - bLo;
        int[] prevRow = new int[bSpan + 1];
        int[] curRow = new int[bSpan + 1];

        for (int i = aLo; i < aHi; i++) {
            String ai = a.get(i);
            Arrays.fill(curRow, 0);
            for (int j = bLo; j < bHi; j++) {
                if (ai.equals(b.get(j))) {
                    int len = prevRow[j - bLo] + 1;
                    curRow[j - bLo + 1] = len;
                    if (len > bestLen) {
                        bestLen = len;
                        bestA = i - len + 1;
                        bestB = j - len + 1;
                    }
                }
            }
            int[] tmp = prevRow;
            prevRow = curRow;
            curRow = tmp;
        }
        if (bestLen == 0) {
            return;
        }
        for (int k = 0; k < bestLen; k++) {
            matchedB[bestB + k] = true;
        }
        matchBlocks(a, aLo, bestA, b, bLo, bestB, matchedB);
        matchBlocks(a, bestA + bestLen, aHi, b, bestB + bestLen, bHi, matchedB);
    }

    private static boolean isStore(int op) {
        return op >= Opcodes.ISTORE && op <= Opcodes.ASTORE;
    }

    private static Set<String> parseCsvSet(String csv) {
        Set<String> out = new LinkedHashSet<>();
        if (csv == null) return out;
        for (String part : csv.split(",")) {
            String s = part.trim();
            if (!s.isEmpty()) out.add(s);
        }
        return out;
    }

    private static Map<String, Set<String>> parseClassMemberMap(String csv) {
        Map<String, Set<String>> out = new LinkedHashMap<>();
        if (csv == null) return out;
        for (String part : csv.split(",")) {
            String s = part.trim();
            int hash = s.indexOf('#');
            if (hash > 0 && hash + 1 < s.length()) {
                out.computeIfAbsent(s.substring(0, hash), k -> new LinkedHashSet<>()).add(s.substring(hash + 1));
            }
        }
        return out;
    }

    private static Map<String, String> parseSupersededTargetMap(String csv) {
        Map<String, String> out = new LinkedHashMap<>();
        if (csv == null) return out;
        for (String part : csv.split(",")) {
            String s = part.trim();
            int arrow = s.indexOf("->");
            if (arrow > 0 && arrow + 2 < s.length()) {
                String forgeKey = s.substring(0, arrow).trim();
                String vanillaSig = s.substring(arrow + 2).trim();
                if (!forgeKey.isEmpty() && !vanillaSig.isEmpty()) {
                    out.put(forgeKey, vanillaSig);
                }
            }
        }
        return out;
    }

    private static boolean containsAscii(byte[] haystack, byte[] needle) {
        if (needle.length == 0 || haystack.length < needle.length) {
            return false;
        }
        outer:
        for (int i = 0; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    private static String opcodeName(int op) {
        return switch (op) {
            case Opcodes.IFEQ -> "IFEQ";
            case Opcodes.IFNE -> "IFNE";
            case Opcodes.IFLT -> "IFLT";
            case Opcodes.IFGE -> "IFGE";
            case Opcodes.IFGT -> "IFGT";
            case Opcodes.IFLE -> "IFLE";
            case Opcodes.IF_ICMPEQ -> "IF_ICMPEQ";
            case Opcodes.IF_ICMPNE -> "IF_ICMPNE";
            case Opcodes.IF_ICMPLT -> "IF_ICMPLT";
            case Opcodes.IF_ICMPGE -> "IF_ICMPGE";
            case Opcodes.IF_ICMPGT -> "IF_ICMPGT";
            case Opcodes.IF_ICMPLE -> "IF_ICMPLE";
            case Opcodes.IF_ACMPEQ -> "IF_ACMPEQ";
            case Opcodes.IF_ACMPNE -> "IF_ACMPNE";
            case Opcodes.IFNULL -> "IFNULL";
            case Opcodes.IFNONNULL -> "IFNONNULL";
            default -> "OP_" + op;
        };
    }

    private static String jsonStr(String s) {
        if (s == null) return "null";
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    /**
     * ClassWriter that computes StackMapTable frames by inspecting class hierarchy purely from
     * bytecode resources, never triggering {@code Class.forName} during {@code ClassFileTransformer}.
     */
    private static final class ResourceOnlyClassWriter extends ClassWriter {
        private record TypeInfo(String superName, boolean isInterface, Set<String> interfaces) {
        }

        private final ClassLoader loader;
        private final String selfName;
        private final byte[] selfBytes;
        private final Map<String, TypeInfo> cache = new HashMap<>();

        ResourceOnlyClassWriter(ClassLoader loader, String selfName, byte[] selfBytes) {
            super(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
            this.loader = loader;
            this.selfName = selfName;
            this.selfBytes = selfBytes;
        }

        @Override
        protected String getCommonSuperClass(String type1, String type2) {
            if (type1.equals(type2)) {
                return type1;
            }
            if ("java/lang/Object".equals(type1) || "java/lang/Object".equals(type2)) {
                return "java/lang/Object";
            }
            TypeInfo i1 = info(type1);
            TypeInfo i2 = info(type2);
            if (i1 == null || i2 == null || i1.isInterface() || i2.isInterface()) {
                return "java/lang/Object";
            }
            Set<String> ancestors = new HashSet<>();
            String cur = type1;
            while (cur != null) {
                ancestors.add(cur);
                TypeInfo ti = info(cur);
                cur = ti == null ? null : ti.superName();
            }
            cur = type2;
            while (cur != null) {
                if (ancestors.contains(cur)) {
                    return cur;
                }
                TypeInfo ti = info(cur);
                cur = ti == null ? null : ti.superName();
            }
            return "java/lang/Object";
        }

        private TypeInfo info(String internalName) {
            if (cache.containsKey(internalName)) {
                return cache.get(internalName);
            }
            byte[] bytes = readBytes(internalName);
            if (bytes == null) {
                cache.put(internalName, null);
                return null;
            }
            ClassReader cr = new ClassReader(bytes);
            boolean isIface = (cr.getAccess() & Opcodes.ACC_INTERFACE) != 0;
            Set<String> ifaces = Set.of(cr.getInterfaces());
            TypeInfo ti = new TypeInfo(cr.getSuperName(), isIface, ifaces);
            cache.put(internalName, ti);
            return ti;
        }

        private byte[] readBytes(String internalName) {
            if (internalName.equals(selfName)) {
                return selfBytes;
            }
            byte[] captured = VerifierAgent.getOriginalBytes(internalName);
            if (captured != null) {
                return captured;
            }
            String res = internalName + ".class";
            if (loader != null) {
                byte[] b = readStream(loader.getResourceAsStream(res));
                if (b != null) return b;
            }
            byte[] sys = readStream(ClassLoader.getSystemResourceAsStream(res));
            if (sys != null) return sys;
            return readStream(Object.class.getResourceAsStream("/" + res));
        }

        private static byte[] readStream(InputStream is) {
            if (is == null) return null;
            try (InputStream closeable = is) {
                return closeable.readAllBytes();
            } catch (IOException ignored) {
                return null;
            }
        }
    }
}
