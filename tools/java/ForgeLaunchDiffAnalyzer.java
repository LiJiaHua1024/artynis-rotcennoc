import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Compares real Forge's post-ModLauncher dumped classes against the static base jars
 * (forge-patched overlaid on vanilla-srg, or forge-universal) to exhaustively list
 * EVERY launch-time bytecode transformation real Forge 47.4.32 performs, plus scans
 * FML/EventBus jars for ModLauncher / ModuleLayer / ServiceLoader references.
 */
public final class ForgeLaunchDiffAnalyzer {

    public static void main(String[] args) throws Exception {
        String mode = args[0];
        if ("diff".equals(mode)) {
            Path dumpedZip = Path.of(args[1]);
            Path outReport = Path.of(args[2]);
            String prefix = args[3];
            List<Path> baseJars = new ArrayList<>();
            for (int i = 4; i < args.length; i++) baseJars.add(Path.of(args[i]));
            runDiff(dumpedZip, baseJars, prefix, outReport);
        } else if ("scan-refs".equals(mode)) {
            Path outReport = Path.of(args[1]);
            List<Path> jars = new ArrayList<>();
            for (int i = 2; i < args.length; i++) jars.add(Path.of(args[i]));
            scanFmlRefs(jars, outReport);
        } else {
            throw new IllegalArgumentException("Unknown mode: " + mode);
        }
    }

    private static Map<String, byte[]> loadZipClasses(List<Path> jars, String prefix) throws IOException {
        Map<String, byte[]> map = new TreeMap<>();
        for (Path jar : jars) {
            if (!Files.isRegularFile(jar)) continue;
            try (ZipFile zf = new ZipFile(jar.toFile())) {
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    ZipEntry ze = en.nextElement();
                    String name = ze.getName();
                    if (!name.endsWith(".class")) continue;
                    String internal = name.substring(0, name.length() - 6);
                    if (!prefix.isEmpty() && !internal.startsWith(prefix)) continue;
                    if (!map.containsKey(internal)) {
                        try (InputStream is = zf.getInputStream(ze)) {
                            map.put(internal, is.readAllBytes());
                        }
                    }
                }
            }
        }
        return map;
    }

    private static ClassNode readNode(byte[] bytes) {
        ClassNode cn = new ClassNode();
        new ClassReader(bytes).accept(cn, 0);
        return cn;
    }

    private static void runDiff(Path dumpedZip, List<Path> baseJars, String prefix, Path outReport) throws IOException {
        Map<String, byte[]> dumped = loadZipClasses(List.of(dumpedZip), prefix);
        Map<String, byte[]> base = loadZipClasses(baseJars, prefix);

        int totalCompared = 0;
        int identicalBytes = 0;
        int identicalSemantic = 0;
        int changedClasses = 0;
        int onlyInDumped = 0;

        StringBuilder sb = new StringBuilder();
        List<String> changedDetails = new ArrayList<>();
        List<String> onlyDumpedList = new ArrayList<>();

        for (Map.Entry<String, byte[]> e : dumped.entrySet()) {
            String cls = e.getKey();
            byte[] dBytes = e.getValue();
            byte[] bBytes = base.get(cls);
            if (bBytes == null) {
                onlyInDumped++;
                onlyDumpedList.add(cls);
                continue;
            }
            totalCompared++;
            if (Arrays.equals(bBytes, dBytes)) {
                identicalBytes++;
                identicalSemantic++;
                continue;
            }
            ClassNode bcn = readNode(bBytes);
            ClassNode dcn = readNode(dBytes);
            List<String> diffs = diffClasses(bcn, dcn);
            if (diffs.isEmpty()) {
                identicalSemantic++;
            } else {
                changedClasses++;
                StringBuilder c = new StringBuilder();
                c.append("CLASS ").append(cls).append(" (").append(diffs.size()).append(" diffs):\n");
                for (String d : diffs) c.append("  - ").append(d).append('\n');
                changedDetails.add(c.toString());
            }
        }

        sb.append("=== REAL FORGE LAUNCH-TIME TRANSFORM DIFF (prefix='").append(prefix).append("') ===\n");
        sb.append("dumped_zip=").append(dumpedZip.getFileName()).append('\n');
        sb.append("dumped_total=").append(dumped.size()).append('\n');
        sb.append("base_total=").append(base.size()).append('\n');
        sb.append("compared=").append(totalCompared).append('\n');
        sb.append("only_in_dumped=").append(onlyInDumped).append('\n');
        sb.append("identical_bytes=").append(identicalBytes).append('\n');
        sb.append("identical_semantic=").append(identicalSemantic).append('\n');
        sb.append("changed_classes=").append(changedClasses).append("\n\n");

        if (!onlyDumpedList.isEmpty()) {
            sb.append("--- ONLY IN DUMPED (").append(onlyDumpedList.size()).append(") ---\n");
            for (String s : onlyDumpedList) sb.append("  ").append(s).append('\n');
            sb.append('\n');
        }

        for (String cd : changedDetails) sb.append(cd);

        Files.createDirectories(outReport.toAbsolutePath().getParent());
        Files.writeString(outReport, sb.toString(), StandardCharsets.UTF_8);
        System.out.println("[ForgeLaunchDiffAnalyzer] prefix=" + prefix + " compared=" + totalCompared
                + " changed=" + changedClasses + " -> " + outReport);
    }

    private static List<String> diffClasses(ClassNode b, ClassNode d) {
        List<String> diffs = new ArrayList<>();
        if (b.access != d.access) {
            diffs.add("class access: " + fmtAccess(b.access) + " -> " + fmtAccess(d.access));
        }
        if (!Objects.equals(b.superName, d.superName)) {
            diffs.add("super: " + b.superName + " -> " + d.superName);
        }
        Set<String> bIf = new LinkedHashSet<>(b.interfaces != null ? b.interfaces : List.of());
        Set<String> dIf = new LinkedHashSet<>(d.interfaces != null ? d.interfaces : List.of());
        if (!bIf.equals(dIf)) {
            Set<String> added = new LinkedHashSet<>(dIf); added.removeAll(bIf);
            Set<String> removed = new LinkedHashSet<>(bIf); removed.removeAll(dIf);
            if (!added.isEmpty()) diffs.add("added interfaces: " + added);
            if (!removed.isEmpty()) diffs.add("removed interfaces: " + removed);
        }

        // Annotations stripped (e.g. @OnlyIn by RuntimeDistCleaner)
        Set<String> bAnns = annDescs(b.visibleAnnotations);
        Set<String> dAnns = annDescs(d.visibleAnnotations);
        if (!bAnns.equals(dAnns)) {
            diffs.add("class visibleAnnotations: " + bAnns + " -> " + dAnns);
        }

        // Fields
        Map<String, FieldNode> bfMap = new LinkedHashMap<>();
        for (FieldNode fn : b.fields) bfMap.put(fn.name + ":" + fn.desc, fn);
        Map<String, FieldNode> dfMap = new LinkedHashMap<>();
        for (FieldNode fn : d.fields) dfMap.put(fn.name + ":" + fn.desc, fn);

        int definalizedSyntheticCount = 0;
        List<String> otherFieldDiffs = new ArrayList<>();
        for (String k : dfMap.keySet()) {
            if (!bfMap.containsKey(k)) otherFieldDiffs.add("added field " + k + " (" + fmtAccess(dfMap.get(k).access) + ")");
        }
        for (String k : bfMap.keySet()) {
            if (!dfMap.containsKey(k)) otherFieldDiffs.add("removed field " + k);
        }
        for (Map.Entry<String, FieldNode> fe : bfMap.entrySet()) {
            FieldNode df = dfMap.get(fe.getKey());
            if (df == null) continue;
            FieldNode bf = fe.getValue();
            if (bf.access != df.access) {
                int expectedDefinal = (bf.access & ~Opcodes.ACC_FINAL) | Opcodes.ACC_SYNTHETIC;
                if (df.access == expectedDefinal && (bf.access & (Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL)) == (Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL)) {
                    definalizedSyntheticCount++;
                } else {
                    otherFieldDiffs.add("field access " + fe.getKey() + ": " + fmtAccess(bf.access) + " -> " + fmtAccess(df.access));
                }
            }
        }
        if (definalizedSyntheticCount > 0) {
            diffs.add("ObjectHolderDefinalize: " + definalizedSyntheticCount + " public static final fields -> -final +synthetic");
        }
        diffs.addAll(otherFieldDiffs);

        // Methods
        Map<String, MethodNode> bmMap = new LinkedHashMap<>();
        for (MethodNode mn : b.methods) bmMap.put(mn.name + mn.desc, mn);
        Map<String, MethodNode> dmMap = new LinkedHashMap<>();
        for (MethodNode mn : d.methods) dmMap.put(mn.name + mn.desc, mn);

        for (String k : dmMap.keySet()) {
            if (!bmMap.containsKey(k)) {
                diffs.add("added method " + k + " (" + fmtAccess(dmMap.get(k).access) + ")");
            }
        }
        for (String k : bmMap.keySet()) {
            if (!dmMap.containsKey(k)) {
                diffs.add("removed method " + k);
            }
        }
        for (Map.Entry<String, MethodNode> me : bmMap.entrySet()) {
            MethodNode dm = dmMap.get(me.getKey());
            if (dm == null) continue;
            MethodNode bm = me.getValue();
            if (bm.access != dm.access) {
                diffs.add("method access " + me.getKey() + ": " + fmtAccess(bm.access) + " -> " + fmtAccess(dm.access));
            }
            String bodyDiff = compareMethodBodies(bm, dm);
            if (bodyDiff != null) {
                diffs.add("method body " + me.getKey() + ": " + bodyDiff);
            }
        }

        return diffs;
    }

    private static Set<String> annDescs(List<AnnotationNode> anns) {
        Set<String> s = new LinkedHashSet<>();
        if (anns != null) for (AnnotationNode a : anns) s.add(a.desc);
        return s;
    }

    private static String fmtAccess(int a) {
        List<String> parts = new ArrayList<>();
        if ((a & Opcodes.ACC_PUBLIC) != 0) parts.add("public");
        if ((a & Opcodes.ACC_PROTECTED) != 0) parts.add("protected");
        if ((a & Opcodes.ACC_PRIVATE) != 0) parts.add("private");
        if ((a & Opcodes.ACC_STATIC) != 0) parts.add("static");
        if ((a & Opcodes.ACC_FINAL) != 0) parts.add("final");
        if ((a & Opcodes.ACC_SYNCHRONIZED) != 0) parts.add("synchronized");
        if ((a & Opcodes.ACC_ABSTRACT) != 0) parts.add("abstract");
        if ((a & Opcodes.ACC_SYNTHETIC) != 0) parts.add("synthetic");
        if ((a & Opcodes.ACC_BRIDGE) != 0) parts.add("bridge");
        if ((a & Opcodes.ACC_ENUM) != 0) parts.add("enum");
        return String.join(" ", parts) + " (0x" + Integer.toHexString(a) + ")";
    }

    private static String compareMethodBodies(MethodNode bm, MethodNode dm) {
        List<AbstractInsnNode> bInsns = realInsns(bm.instructions);
        List<AbstractInsnNode> dInsns = realInsns(dm.instructions);
        if (bInsns.size() != dInsns.size()) {
            return "insn count " + bInsns.size() + " -> " + dInsns.size();
        }
        List<String> changes = new ArrayList<>();
        for (int i = 0; i < bInsns.size(); i++) {
            String bs = insnStr(bInsns.get(i));
            String ds = insnStr(dInsns.get(i));
            if (!bs.equals(ds)) {
                changes.add("[" + i + "] " + bs + " -> " + ds);
                if (changes.size() >= 6) {
                    changes.add("...");
                    break;
                }
            }
        }
        return changes.isEmpty() ? null : String.join("; ", changes);
    }

    private static List<AbstractInsnNode> realInsns(InsnList list) {
        List<AbstractInsnNode> out = new ArrayList<>();
        if (list == null) return out;
        for (AbstractInsnNode n = list.getFirst(); n != null; n = n.getNext()) {
            if (n.getOpcode() >= 0) out.add(n);
        }
        return out;
    }

    private static String insnStr(AbstractInsnNode n) {
        if (n instanceof MethodInsnNode m) return m.getOpcode() + ":" + m.owner + "#" + m.name + m.desc + (m.itf ? ":itf" : "");
        if (n instanceof FieldInsnNode f) return f.getOpcode() + ":" + f.owner + "." + f.name + ":" + f.desc;
        if (n instanceof TypeInsnNode t) return t.getOpcode() + ":" + t.desc;
        if (n instanceof VarInsnNode v) return v.getOpcode() + ":v" + v.var;
        if (n instanceof IntInsnNode i) return i.getOpcode() + ":" + i.operand;
        if (n instanceof LdcInsnNode l) return l.getOpcode() + ":" + String.valueOf(l.cst);
        if (n instanceof InvokeDynamicInsnNode id) return id.getOpcode() + ":" + id.name + id.desc;
        if (n instanceof JumpInsnNode) return "JUMP:" + n.getOpcode();
        return String.valueOf(n.getOpcode());
    }

    // ==================== FML / EVENTBUS DEPENDENCY SCANNER ====================

    private static void scanFmlRefs(List<Path> jars, Path outReport) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("=== FML / EVENTBUS / FORGE MODLAUNCHER & MODULELAYER REFERENCE SCAN ===\n\n");

        for (Path jar : jars) {
            if (!Files.isRegularFile(jar)) continue;
            sb.append("### JAR: ").append(jar.getFileName()).append(" ###\n");
            try (ZipFile zf = new ZipFile(jar.toFile())) {
                List<ZipEntry> entries = new ArrayList<>();
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    ZipEntry ze = en.nextElement();
                    if (ze.getName().endsWith(".class")) entries.add(ze);
                }
                entries.sort(Comparator.comparing(ZipEntry::getName));
                int hitClasses = 0;
                for (ZipEntry ze : entries) {
                    byte[] raw;
                    try (InputStream is = zf.getInputStream(ze)) {
                        raw = is.readAllBytes();
                    }
                    ClassNode cn = readNode(raw);
                    Set<String> hits = new TreeSet<>();
                    for (MethodNode mn : cn.methods) {
                        if (mn.instructions == null) continue;
                        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                            if (insn instanceof MethodInsnNode m) {
                                if (isInterestingOwner(m.owner) || ("java/util/ServiceLoader".equals(m.owner) && m.desc.contains("ModuleLayer"))
                                        || ("java/lang/Class".equals(m.owner) && m.desc.contains("java/lang/Module;"))) {
                                    hits.add(mn.name + " -> CALL " + m.owner + "#" + m.name + m.desc);
                                }
                            } else if (insn instanceof FieldInsnNode f) {
                                if (isInterestingOwner(f.owner)) {
                                    hits.add(mn.name + " -> FIELD " + f.owner + "." + f.name + ":" + f.desc);
                                }
                            }
                        }
                    }
                    if (!hits.isEmpty()) {
                        hitClasses++;
                        sb.append("  CLASS ").append(cn.name).append(" (").append(hits.size()).append(" refs):\n");
                        for (String h : hits) sb.append("    ").append(h).append('\n');
                    }
                }
                sb.append("  [Total classes with tracked refs in ").append(jar.getFileName()).append(": ").append(hitClasses).append("]\n\n");
            }
        }

        Files.createDirectories(outReport.toAbsolutePath().getParent());
        Files.writeString(outReport, sb.toString(), StandardCharsets.UTF_8);
        System.out.println("[ForgeLaunchDiffAnalyzer] Wrote FML ref scan -> " + outReport);
    }

    private static boolean isInterestingOwner(String owner) {
        return owner.startsWith("cpw/mods/modlauncher/")
                || owner.startsWith("cpw/mods/cl/")
                || owner.startsWith("cpw/mods/jarhandling/")
                || owner.equals("java/lang/ModuleLayer")
                || owner.equals("java/lang/Module")
                || owner.equals("net/minecraftforge/fml/loading/ImmediateWindowHandler")
                || owner.equals("net/minecraftforge/fml/loading/FMLLoader")
                || owner.equals("net/minecraftforge/eventbus/ModLauncherFactory");
    }
}
