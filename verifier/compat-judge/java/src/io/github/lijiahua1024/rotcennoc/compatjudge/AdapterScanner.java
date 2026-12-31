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
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Scans a compiled compat adapter jar. Runs the question judge's forbidden-call rules on every class
 * (nothing is grandfathered), the adapter-only limits of rules.json, and the generated client-only
 * class and sensitive Minecraft/Mojang member blocklists (task 30, item 1).
 *
 * <p>Usage: AdapterScanner forbidden-calls.json rules.json security-lists.json input.json adapter.jar out.json
 */
public final class AdapterScanner {
    private static final String MOD_VIEW = "io/github/lijiahua1024/rotcennoc/kernel/api/compat/CompatModView";
    private static final String CONTEXT = "io/github/lijiahua1024/rotcennoc/kernel/api/compat/CompatContext";
    private static final String TRANSFORM_CONTEXT =
            "io/github/lijiahua1024/rotcennoc/kernel/api/compat/CompatTransformContext";
    private static final Set<String> MOD_QUERIES =
            Set.of("isModLoaded", "isFabricModLoaded", "isForgeModLoaded", "getModVersion");

    static final class Input {
        List<String> targetClasses = new ArrayList<>();
        List<String> allowedModIds = new ArrayList<>();
        List<String> mixinConfigs = new ArrayList<>();
    }

    private final Rules rules;
    private final SecurityLists security;
    private final Input input;
    private final Set<String> own;
    private final Set<Map<String, String>> found = new LinkedHashSet<>();
    private String currentClass;
    private String currentMethod;

    private AdapterScanner(Rules rules, SecurityLists security, Input input, Set<String> own) {
        this.rules = rules;
        this.security = security;
        this.input = input;
        this.own = own;
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 6) {
            System.err.println("Usage: AdapterScanner forbidden.json rules.json security-lists.json input.json adapter.jar out.json");
            System.exit(2);
        }
        ForbiddenCallScanner base = new ForbiddenCallScanner(ForbiddenCallScanner.loadRules(Path.of(args[0])));
        Rules rules = Rules.load(Path.of(args[1]));
        SecurityLists security = SecurityLists.load(Path.of(args[2]));
        Input input = new Gson().fromJson(Files.readString(Path.of(args[3]), StandardCharsets.UTF_8), Input.class);
        Map<String, byte[]> classes = Classes.read(Path.of(args[4]));
        Set<String> own = classes.keySet();
        AdapterScanner scanner = new AdapterScanner(rules, security, input, own);
        for (Map.Entry<String, byte[]> entry : classes.entrySet()) {
            for (ForbiddenCallScanner.Violation v : base.scanClass(entry.getValue())) {
                boolean ownMixinTarget = v.rule().equals("disallowed_mixin_target")
                        && (input.targetClasses.contains(v.reference()) || own.contains(v.reference()));
                if (!ownMixinTarget) {
                    scanner.add(v.className(), v.method(), v.reference(), v.rule());
                }
            }
            scanner.scan(entry.getValue());
        }
        Files.writeString(Path.of(args[5]), new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()
                .toJson(scanner.found) + "\n", StandardCharsets.UTF_8);
        System.exit(scanner.found.isEmpty() ? 0 : 1);
    }

    private void add(String cls, String method, String reference, String rule) {
        Map<String, String> violation = new LinkedHashMap<>();
        violation.put("class", cls);
        violation.put("method", method);
        violation.put("reference", reference);
        violation.put("rule", rule);
        found.add(violation);
    }

    private void report(String reference, String rule) {
        add(currentClass, currentMethod, reference, rule);
    }

    private void scan(byte[] bytes) {
        ClassNode cn = new ClassNode();
        new ClassReader(bytes).accept(cn, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        currentClass = cn.name;
        currentMethod = "<class>";
        if (cn.superName != null) {
            owner(cn.superName);
        }
        cn.interfaces.forEach(this::owner);
        annotations(cn.visibleAnnotations);
        annotations(cn.invisibleAnnotations);
        for (FieldNode field : cn.fields) {
            currentMethod = "<field>:" + field.name;
            type(Type.getType(field.desc));
            if (field.value instanceof String s) {
                string(s);
            }
            annotations(field.visibleAnnotations);
            annotations(field.invisibleAnnotations);
        }
        for (MethodNode method : cn.methods) {
            currentMethod = method.name + method.desc;
            method(method);
        }
    }

    private void method(MethodNode method) {
        type(Type.getMethodType(method.desc));
        method.exceptions.forEach(this::owner);
        for (TryCatchBlockNode block : method.tryCatchBlocks) {
            if (block.type != null) {
                owner(block.type);
            }
        }
        annotations(method.visibleAnnotations);
        annotations(method.invisibleAnnotations);
        for (AbstractInsnNode insn : method.instructions) {
            instruction(insn);
        }
    }

    private void instruction(AbstractInsnNode insn) {
        if (insn instanceof MethodInsnNode call) {
            owner(call.owner);
            type(Type.getMethodType(call.desc));
            checkMemberAccess(call.owner, call.name, call.desc, true);
            if (call.owner.equals(MOD_VIEW) && MOD_QUERIES.contains(call.name)) {
                constantArgument(call, input.allowedModIds, "mod_query_not_a_declared_target");
            }
            if (call.owner.equals(CONTEXT) && call.name.equals("registerMixinConfig")) {
                constantArgument(call, input.mixinConfigs, "mixin_config_not_declared");
            }
            // Only the server is judged, so code may not behave differently on the client.
            if (call.name.equals("environment") && (call.owner.equals(CONTEXT) || call.owner.equals(TRANSFORM_CONTEXT))) {
                report(call.owner + "#environment", "environment_query");
            }
        } else if (insn instanceof FieldInsnNode field) {
            owner(field.owner);
            type(Type.getType(field.desc));
            checkMemberAccess(field.owner, field.name, field.desc, false);
        } else if (insn instanceof TypeInsnNode typeInsn) {
            owner(typeInsn.desc);
        } else if (insn instanceof MultiANewArrayInsnNode array) {
            type(Type.getType(array.desc));
        } else if (insn instanceof LdcInsnNode ldc) {
            constant(ldc.cst);
        } else if (insn instanceof InvokeDynamicInsnNode indy) {
            type(Type.getMethodType(indy.desc));
            for (Object argument : indy.bsmArgs) {
                constant(argument);
            }
        }
    }

    private void checkMemberAccess(String owner, String name, String desc, boolean isMethod) {
        if (owner.equals("java/lang/System") && !rules.allowedSystemMembers.contains(name)) {
            report("java/lang/System#" + name, "banned_system_member");
        }
        if (rules.bannedMembers.contains(owner + "#" + name)) {
            report(owner + "#" + name, "banned_member");
        }
        if (security.isSensitiveMember(owner, name)) {
            report(owner + "#" + name, "sensitive_member");
        }
        if (isMethod && desc != null && security.isClientOnlyMethod(owner, name, desc)) {
            report(owner + "#" + name + desc, "client_only_member");
        }
        if (!isMethod && security.isClientOnlyField(owner, name)) {
            report(owner + "#" + name, "client_only_member");
        }
    }

    /** The call's single argument must be a literal from {@code allowed}, so it cannot be computed. */
    private void constantArgument(MethodInsnNode call, List<String> allowed, String rule) {
        AbstractInsnNode previous = call.getPrevious();
        while (previous != null && previous.getOpcode() < 0) {
            previous = previous.getPrevious();
        }
        if (!(previous instanceof LdcInsnNode ldc && ldc.cst instanceof String s && allowed.contains(s))) {
            report(call.name, rule);
        }
    }

    private void constant(Object value) {
        if (value instanceof String s) {
            string(s);
        } else if (value instanceof Type t) {
            type(t);
        } else if (value instanceof Handle handle) {
            owner(handle.getOwner());
            type(Type.getType(handle.getDesc()));
            if (handle.getOwner().equals(MOD_VIEW) || handle.getName().equals("registerMixinConfig")
                    || handle.getName().equals("environment")) {
                report(handle.getOwner() + "#" + handle.getName(), "method_reference_not_allowed");
            }
            boolean isMethod = handle.getDesc().startsWith("(");
            checkMemberAccess(handle.getOwner(), handle.getName(), handle.getDesc(), isMethod);
        } else if (value instanceof ConstantDynamic) {
            report(value.toString(), "constant_dynamic_not_allowed");
        }
    }

    private void annotations(List<AnnotationNode> list) {
        if (list != null) {
            list.forEach(this::annotation);
        }
    }

    private void annotation(AnnotationNode node) {
        if (node.values == null) {
            return;
        }
        type(Type.getType(node.desc));
        boolean injector = node.desc.startsWith("Lorg/spongepowered/") || node.desc.startsWith("Lcom/llamalad7/");
        for (int i = 0; i + 1 < node.values.size(); i += 2) {
            String name = String.valueOf(node.values.get(i));
            Object value = node.values.get(i + 1);
            // A handler that is allowed to miss hides the failure the adapter exists to fix.
            if (injector && name.equals("require") && Integer.valueOf(0).equals(value)) {
                report(node.desc, "require_zero");
            }
            annotationValue(value);
        }
    }

    private void annotationValue(Object value) {
        if (value instanceof String s) {
            string(s);
        } else if (value instanceof Type t) {
            type(t);
        } else if (value instanceof AnnotationNode nested) {
            annotation(nested);
        } else if (value instanceof List<?> list) {
            list.forEach(this::annotationValue);
        }
    }

    private void string(String value) {
        String rule = rules.stringRule(value);
        if (rule != null) {
            report(value, rule);
        }
        String secRule = security.stringRule(value);
        if (secRule != null) {
            report(value, secRule);
        }
    }

    private void type(Type t) {
        if (t.getSort() == Type.OBJECT) {
            owner(t.getInternalName());
        } else if (t.getSort() == Type.ARRAY) {
            type(t.getElementType());
        } else if (t.getSort() == Type.METHOD) {
            type(t.getReturnType());
            for (Type argument : t.getArgumentTypes()) {
                type(argument);
            }
        }
    }

    private void owner(String internal) {
        if (internal.startsWith("[")) {
            type(Type.getType(internal));
            return;
        }
        if (own.contains(internal)) {
            return;
        }
        if (security.isClientOnlyClass(internal)) {
            report(internal, "client_only_class");
        } else if (security.isSensitiveOwner(internal)) {
            report(internal, "sensitive_owner");
        } else if (rules.bannedOwner(internal)) {
            report(internal, "banned_owner");
        } else if (!rules.allowedOwner(internal)) {
            report(internal, "owner_not_allowed");
        }
    }
}
