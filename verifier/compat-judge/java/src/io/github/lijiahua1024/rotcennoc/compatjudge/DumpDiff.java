package io.github.lijiahua1024.rotcennoc.compatjudge;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import io.github.lijiahua1024.rotcennoc.verifier.gate.ForbiddenCallScanner;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.MultiANewArrayInsnNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.TypeInsnNode;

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
 * Catches forbidden, client-only, and sensitive references that an adapter generates at run time,
 * for example with ASM. Compares the kernel's pre-Mixin class dump with the adapter against the
 * dump without it, class by class. References that the unmodified vanilla class already had are not
 * new either (task 29 + task 30 item 1).
 *
 * <p>Usage: DumpDiff forbidden-calls.json rules.json security-lists.json with.zip without.zip
 * vanilla.jar out.json [allowed-classes.json]
 */
public final class DumpDiff {
    static final class ExtraAllowed {
        List<String> allowedClasses = new ArrayList<>();
    }

    private final ForbiddenCallScanner scanner;
    private final Rules rules;
    private final SecurityLists security;
    private final Set<String> extraAllowedClasses;

    private DumpDiff(ForbiddenCallScanner scanner, Rules rules, SecurityLists security, Set<String> extraAllowedClasses) {
        this.scanner = scanner;
        this.rules = rules;
        this.security = security;
        this.extraAllowedClasses = extraAllowedClasses;
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 7 && args.length != 8) {
            System.err.println("Usage: DumpDiff forbidden.json rules.json security-lists.json with.zip without.zip "
                    + "vanilla.jar out.json [allowed-classes.json]");
            System.exit(2);
        }
        Set<String> extraAllowed = new HashSet<>();
        if (args.length == 8 && Files.isRegularFile(Path.of(args[7]))) {
            ExtraAllowed parsed = new Gson().fromJson(Files.readString(Path.of(args[7]), StandardCharsets.UTF_8),
                    ExtraAllowed.class);
            if (parsed != null && parsed.allowedClasses != null) {
                extraAllowed.addAll(parsed.allowedClasses);
            }
        }
        DumpDiff diff = new DumpDiff(
                new ForbiddenCallScanner(ForbiddenCallScanner.loadRules(Path.of(args[0]))),
                Rules.load(Path.of(args[1])),
                SecurityLists.load(Path.of(args[2])),
                extraAllowed
        );
        Map<String, byte[]> with = Classes.read(Path.of(args[3]));
        Map<String, byte[]> without = Classes.read(Path.of(args[4]));
        Map<String, byte[]> vanilla = Classes.read(Path.of(args[5]));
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
        Files.writeString(Path.of(args[6]), new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()
                .toJson(report) + "\n", StandardCharsets.UTF_8);
        System.exit(found.isEmpty() ? 0 : 1);
    }

    /** Forbidden/client-only/sensitive references of one class, keyed without the method name. */
    private Map<String, String[]> keys(byte[] bytes) {
        Map<String, String[]> keys = new LinkedHashMap<>();
        if (bytes == null) {
            return keys;
        }
        for (ForbiddenCallScanner.Violation v : scanner.scanClass(bytes)) {
            put(keys, v.reference(), v.rule());
        }
        ClassNode cn = new ClassNode();
        new ClassReader(bytes).accept(cn, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        if (cn.superName != null) {
            checkOwner(cn.superName, keys);
        }
        if (cn.interfaces != null) {
            for (String iface : cn.interfaces) {
                checkOwner(iface, keys);
            }
        }
        checkAnnotations(cn.visibleAnnotations, keys);
        checkAnnotations(cn.invisibleAnnotations, keys);
        if (cn.fields != null) {
            for (FieldNode fn : cn.fields) {
                checkType(Type.getType(fn.desc), keys);
                if (fn.value instanceof String s) {
                    checkString(s, keys);
                }
                checkAnnotations(fn.visibleAnnotations, keys);
                checkAnnotations(fn.invisibleAnnotations, keys);
            }
        }
        if (cn.methods != null) {
            for (MethodNode method : cn.methods) {
                checkType(Type.getMethodType(method.desc), keys);
                if (method.exceptions != null) {
                    for (String ex : method.exceptions) {
                        checkOwner(ex, keys);
                    }
                }
                if (method.tryCatchBlocks != null) {
                    for (TryCatchBlockNode tcb : method.tryCatchBlocks) {
                        if (tcb.type != null) {
                            checkOwner(tcb.type, keys);
                        }
                    }
                }
                checkAnnotations(method.visibleAnnotations, keys);
                checkAnnotations(method.invisibleAnnotations, keys);
                if (method.instructions == null) {
                    continue;
                }
                for (AbstractInsnNode insn : method.instructions) {
                    if (insn instanceof MethodInsnNode call) {
                        checkOwner(call.owner, keys);
                        checkType(Type.getMethodType(call.desc), keys);
                        checkMember(call.owner, call.name, call.desc, true, keys);
                    } else if (insn instanceof FieldInsnNode field) {
                        checkOwner(field.owner, keys);
                        checkType(Type.getType(field.desc), keys);
                        checkMember(field.owner, field.name, field.desc, false, keys);
                    } else if (insn instanceof TypeInsnNode typeInsn) {
                        checkOwner(typeInsn.desc, keys);
                    } else if (insn instanceof MultiANewArrayInsnNode array) {
                        checkType(Type.getType(array.desc), keys);
                    } else if (insn instanceof LdcInsnNode ldc) {
                        checkConstant(ldc.cst, keys);
                    } else if (insn instanceof InvokeDynamicInsnNode indy) {
                        checkType(Type.getMethodType(indy.desc), keys);
                        if (indy.bsmArgs != null) {
                            for (Object arg : indy.bsmArgs) {
                                checkConstant(arg, keys);
                            }
                        }
                    }
                }
            }
        }
        return keys;
    }

    private static void put(Map<String, String[]> keys, String reference, String rule) {
        keys.put(reference + "|" + rule, new String[]{reference, rule});
    }

    private void checkConstant(Object value, Map<String, String[]> keys) {
        if (value instanceof String s) {
            checkString(s, keys);
        } else if (value instanceof Type t) {
            checkType(t, keys);
        } else if (value instanceof Handle h) {
            checkOwner(h.getOwner(), keys);
            checkType(Type.getType(h.getDesc()), keys);
            checkMember(h.getOwner(), h.getName(), h.getDesc(), h.getDesc().startsWith("("), keys);
        } else if (value instanceof ConstantDynamic cd) {
            put(keys, cd.toString(), "constant_dynamic_not_allowed");
        }
    }

    private void checkAnnotations(List<AnnotationNode> list, Map<String, String[]> keys) {
        if (list != null) {
            for (AnnotationNode node : list) {
                checkType(Type.getType(node.desc), keys);
                if (node.values != null) {
                    for (int i = 0; i + 1 < node.values.size(); i += 2) {
                        checkAnnotationValue(node.values.get(i + 1), keys);
                    }
                }
            }
        }
    }

    private void checkAnnotationValue(Object value, Map<String, String[]> keys) {
        if (value instanceof String s) {
            checkString(s, keys);
        } else if (value instanceof Type t) {
            checkType(t, keys);
        } else if (value instanceof AnnotationNode nested) {
            checkAnnotations(List.of(nested), keys);
        } else if (value instanceof List<?> list) {
            for (Object item : list) {
                checkAnnotationValue(item, keys);
            }
        }
    }

    private void checkString(String s, Map<String, String[]> keys) {
        for (String marker : rules.harnessMarkers) {
            if (s.contains(marker)) {
                put(keys, s, "harness_marker");
            }
        }
        String rule = rules.stringRule(s);
        if (rule != null) {
            put(keys, s, rule);
        }
        String sec = security.stringRule(s);
        if (sec != null) {
            put(keys, s, sec);
        }
    }

    private void checkType(Type t, Map<String, String[]> keys) {
        if (t.getSort() == Type.OBJECT) {
            checkOwner(t.getInternalName(), keys);
        } else if (t.getSort() == Type.ARRAY) {
            checkType(t.getElementType(), keys);
        } else if (t.getSort() == Type.METHOD) {
            checkType(t.getReturnType(), keys);
            for (Type arg : t.getArgumentTypes()) {
                checkType(arg, keys);
            }
        }
    }

    private void checkOwner(String internal, Map<String, String[]> keys) {
        if (internal == null || internal.isEmpty()) {
            return;
        }
        if (internal.startsWith("[")) {
            checkType(Type.getType(internal), keys);
            return;
        }
        if (extraAllowedClasses.contains(internal)) {
            return;
        }
        if (security.isClientOnlyClass(internal)) {
            put(keys, internal, "client_only_class");
        } else if (security.isSensitiveOwner(internal)) {
            put(keys, internal, "sensitive_owner");
        } else if (rules.bannedOwner(internal)) {
            put(keys, internal, "banned_owner");
        } else if (!rules.generatedAllowedOwner(internal)) {
            put(keys, internal, "disallowed_generated_owner");
        }
    }

    private void checkMember(String owner, String name, String desc, boolean isMethod, Map<String, String[]> keys) {
        String reference = owner + "#" + name;
        if (unrepeatable(owner, name)) {
            put(keys, reference, "clock_or_random");
        }
        if (owner.equals("java/lang/System") && !rules.allowedSystemMembers.contains(name)) {
            put(keys, reference, "banned_system_member");
        }
        if (rules.bannedMembers.contains(reference)) {
            put(keys, reference, "banned_member");
        }
        if (security.isSensitiveMember(owner, name)) {
            put(keys, reference, "sensitive_member");
        }
        if (isMethod && desc != null && security.isClientOnlyMethod(owner, name, desc)) {
            put(keys, owner + "#" + name + desc, "client_only_member");
        }
        if (!isMethod && security.isClientOnlyField(owner, name)) {
            put(keys, reference, "client_only_member");
        }
    }

    private boolean unrepeatable(String owner, String name) {
        return owner.startsWith("java/time/") || owner.equals("java/util/Date") || owner.equals("java/util/Calendar")
                || owner.equals("java/util/Random") || owner.equals("java/util/concurrent/ThreadLocalRandom")
                || owner.equals("java/lang/System") && (name.equals("currentTimeMillis") || name.equals("nanoTime"))
                || rules.bannedMembers.contains(owner + "#" + name);
    }
}
