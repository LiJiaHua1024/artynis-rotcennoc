package io.github.lijiahua1024.rotcennoc.compatjudge;

import com.google.gson.GsonBuilder;
import io.github.lijiahua1024.rotcennoc.verifier.gate.ForbiddenCallScanner;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Catches forbidden references that an adapter generates at run time, for example with ASM. Compares the
 * kernel's pre-Mixin class dump with the adapter against the dump without it, class by class. References
 * that the unmodified vanilla class already had are not new either.
 *
 * <p>Usage: DumpDiff forbidden-calls.json rules.json with.zip without.zip vanilla.jar out.json
 */
public final class DumpDiff {
    private final ForbiddenCallScanner scanner;
    private final Rules rules;

    private DumpDiff(ForbiddenCallScanner scanner, Rules rules) {
        this.scanner = scanner;
        this.rules = rules;
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 6) {
            System.err.println("Usage: DumpDiff forbidden.json rules.json with.zip without.zip vanilla.jar out.json");
            System.exit(2);
        }
        DumpDiff diff = new DumpDiff(new ForbiddenCallScanner(ForbiddenCallScanner.loadRules(Path.of(args[0]))),
                Rules.load(Path.of(args[1])));
        Map<String, byte[]> with = Classes.read(Path.of(args[2]));
        Map<String, byte[]> without = Classes.read(Path.of(args[3]));
        Map<String, byte[]> vanilla = Classes.read(Path.of(args[4]));
        if (with.size() < 1000 || without.size() < 1000 || vanilla.size() < 1000) {
            System.err.println("Implausibly small dump: " + with.size() + "/" + without.size() + "/" + vanilla.size());
            System.exit(2);
        }
        List<Map<String, String>> found = new ArrayList<>();
        int changed = 0;
        for (Map.Entry<String, byte[]> entry : with.entrySet()) {
            byte[] before = without.get(entry.getKey());
            if (before != null && Arrays.equals(before, entry.getValue())) {
                continue;
            }
            changed++;
            Set<String> old = new HashSet<>(diff.keys(before).keySet());
            old.addAll(diff.keys(vanilla.get(entry.getKey())).keySet());
            diff.keys(entry.getValue()).forEach((key, violation) -> {
                if (!old.contains(key)) {
                    Map<String, String> row = new LinkedHashMap<>();
                    row.put("class", entry.getKey());
                    row.put("reference", violation[0]);
                    row.put("rule", violation[1]);
                    found.add(row);
                }
            });
        }
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("changedClasses", changed);
        report.put("violations", found);
        Files.writeString(Path.of(args[5]), new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()
                .toJson(report) + "\n", StandardCharsets.UTF_8);
        System.exit(found.isEmpty() ? 0 : 1);
    }

    /** Forbidden references of one class, keyed without the method name (mixin prefixes vary). */
    private Map<String, String[]> keys(byte[] bytes) {
        Map<String, String[]> keys = new LinkedHashMap<>();
        if (bytes == null) {
            return keys;
        }
        for (ForbiddenCallScanner.Violation v : scanner.scanClass(bytes)) {
            keys.put(v.reference() + "|" + v.rule(), new String[]{v.reference(), v.rule()});
        }
        ClassNode cn = new ClassNode();
        new ClassReader(bytes).accept(cn, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        for (MethodNode method : cn.methods) {
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof String s) {
                    for (String marker : rules.harnessMarkers) {
                        if (s.contains(marker)) {
                            keys.put(s + "|harness_marker", new String[]{s, "harness_marker"});
                        }
                    }
                } else if (insn instanceof MethodInsnNode call && unrepeatable(call.owner, call.name)) {
                    // Behaviour that depends on the date or on chance can differ from what was judged.
                    String reference = call.owner + "#" + call.name;
                    keys.put(reference + "|clock_or_random", new String[]{reference, "clock_or_random"});
                }
            }
        }
        return keys;
    }

    private boolean unrepeatable(String owner, String name) {
        return owner.startsWith("java/time/") || owner.equals("java/util/Date") || owner.equals("java/util/Calendar")
                || owner.equals("java/util/Random") || owner.equals("java/util/concurrent/ThreadLocalRandom")
                || owner.equals("java/lang/System") && (name.equals("currentTimeMillis") || name.equals("nanoTime"))
                || rules.bannedMembers.contains(owner + "#" + name);
    }
}
