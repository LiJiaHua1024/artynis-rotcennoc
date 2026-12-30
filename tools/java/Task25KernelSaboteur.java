import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.BasicVerifier;
import org.objectweb.asm.util.CheckClassAdapter;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Task 25 Criterion 2 temporary bytecode saboteur.
 *
 * Applies a single, localized bytecode sabotage onto a built kernel JAR (never touching
 * kernel/src/main/ sources) and validates the mutated class with ASM CheckClassAdapter +
 * BasicVerifier so tests always exercise behavioral failures rather than malformed bytecode.
 */
public final class Task25KernelSaboteur {
    private static final String COMPAT_MATCH_RESULT_INTERNAL =
            "io/github/lijiahua1024/rotcennoc/kernel/compat/CompatVersionMatcher$MatchResult";

    public static void main(String[] args) throws Exception {
        if (args.length < 7) {
            System.err.println(
                    "Usage: Task25KernelSaboteur <srcJar> <dstJar> <classInternal> <methodName> <methodDescOrStar> <op> <metaJson>"
            );
            System.exit(2);
        }
        Path srcJar = Path.of(args[0]);
        Path dstJar = Path.of(args[1]);
        String targetClass = args[2];
        String targetMethod = args[3];
        String targetDesc = args[4];
        String op = args[5];
        Path metaJson = Path.of(args[6]);

        String targetEntry = targetClass + ".class";
        boolean foundClass = false;
        String appliedDesc = null;
        String mutationDetail = null;

        Path tmpJar = dstJar.resolveSibling(dstJar.getFileName() + ".t25tmp");
        Files.createDirectories(tmpJar.toAbsolutePath().getParent());

        try (ZipFile zf = new ZipFile(srcJar.toFile());
             JarOutputStream jos = new JarOutputStream(Files.newOutputStream(tmpJar))) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (ze.isDirectory()) {
                    continue;
                }
                byte[] raw;
                try (InputStream is = zf.getInputStream(ze)) {
                    raw = is.readAllBytes();
                }
                if (targetEntry.equals(ze.getName())) {
                    foundClass = true;
                    ClassNode cn = new ClassNode();
                    new ClassReader(raw).accept(cn, 0);

                    List<MethodNode> matched = new ArrayList<>();
                    for (MethodNode mn : cn.methods) {
                        if (targetMethod.equals(mn.name)
                                && ("*".equals(targetDesc) || targetDesc.equals(mn.desc))) {
                            matched.add(mn);
                        }
                    }
                    if (matched.size() != 1) {
                        throw new IllegalStateException(
                                "Expected exactly 1 method matching " + targetClass + "#" + targetMethod
                                        + "(" + targetDesc + "), found " + matched.size()
                        );
                    }
                    MethodNode mn = matched.get(0);
                    appliedDesc = mn.desc;
                    MutationResult mr = applyMutation(cn, mn, op);
                    mutationDetail = mr.detail();

                    int writerFlags = mr.recomputeFrames()
                            ? (ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS)
                            : ClassWriter.COMPUTE_MAXS;
                    ClassWriter cw = new ClassWriter(writerFlags);
                    cn.accept(cw);
                    raw = cw.toByteArray();

                    verifyMutatedClass(targetClass, mn.name, mn.desc, raw);
                }

                JarEntry outEntry = new JarEntry(ze.getName());
                jos.putNextEntry(outEntry);
                jos.write(raw);
                jos.closeEntry();
            }
        }

        if (!foundClass) {
            Files.deleteIfExists(tmpJar);
            throw new IllegalStateException("Target class not found in jar " + srcJar + ": " + targetEntry);
        }

        Files.move(tmpJar, dstJar, StandardCopyOption.REPLACE_EXISTING);

        JsonObject meta = new JsonObject();
        meta.addProperty("target_class", targetClass);
        meta.addProperty("target_method", targetMethod);
        meta.addProperty("target_desc", appliedDesc);
        meta.addProperty("op", op);
        meta.addProperty("detail", mutationDetail);
        Files.createDirectories(metaJson.toAbsolutePath().getParent());
        Files.writeString(
                metaJson,
                new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(meta),
                StandardCharsets.UTF_8
        );
    }

    private record MutationResult(boolean recomputeFrames, String detail) {}

    private static MutationResult applyMutation(ClassNode cn, MethodNode mn, String op) {
        if ("STUB_DEFAULT".equals(op)) {
            clearMethodBody(mn);
            Type ret = Type.getReturnType(mn.desc);
            switch (ret.getSort()) {
                case Type.VOID -> mn.instructions.add(new InsnNode(Opcodes.RETURN));
                case Type.BOOLEAN, Type.BYTE, Type.CHAR, Type.SHORT, Type.INT -> {
                    mn.instructions.add(new InsnNode(Opcodes.ICONST_0));
                    mn.instructions.add(new InsnNode(Opcodes.IRETURN));
                }
                case Type.LONG -> {
                    mn.instructions.add(new InsnNode(Opcodes.LCONST_0));
                    mn.instructions.add(new InsnNode(Opcodes.LRETURN));
                }
                case Type.FLOAT -> {
                    mn.instructions.add(new InsnNode(Opcodes.FCONST_0));
                    mn.instructions.add(new InsnNode(Opcodes.FRETURN));
                }
                case Type.DOUBLE -> {
                    mn.instructions.add(new InsnNode(Opcodes.DCONST_0));
                    mn.instructions.add(new InsnNode(Opcodes.DRETURN));
                }
                default -> {
                    mn.instructions.add(new InsnNode(Opcodes.ACONST_NULL));
                    mn.instructions.add(new InsnNode(Opcodes.ARETURN));
                }
            }
            return new MutationResult(true, "Replaced body with default return for " + ret.getDescriptor());
        }

        if ("STUB_TRUE".equals(op)) {
            if (Type.getReturnType(mn.desc).getSort() != Type.BOOLEAN) {
                throw new IllegalArgumentException("STUB_TRUE requires boolean return type: " + mn.desc);
            }
            clearMethodBody(mn);
            mn.instructions.add(new InsnNode(Opcodes.ICONST_1));
            mn.instructions.add(new InsnNode(Opcodes.IRETURN));
            return new MutationResult(true, "Replaced body with constant return true");
        }

        if ("STUB_EMPTY_LIST".equals(op)) {
            clearMethodBody(mn);
            mn.instructions.add(new MethodInsnNode(
                    Opcodes.INVOKESTATIC, "java/util/Collections", "emptyList", "()Ljava/util/List;", false
            ));
            mn.instructions.add(new InsnNode(Opcodes.ARETURN));
            return new MutationResult(true, "Replaced body with Collections.emptyList()");
        }

        if ("STUB_EMPTY_MAP".equals(op)) {
            clearMethodBody(mn);
            mn.instructions.add(new MethodInsnNode(
                    Opcodes.INVOKESTATIC, "java/util/Collections", "emptyMap", "()Ljava/util/Map;", false
            ));
            mn.instructions.add(new InsnNode(Opcodes.ARETURN));
            return new MutationResult(true, "Replaced body with Collections.emptyMap()");
        }

        if ("RETURN_ARG0".equals(op) || "RETURN_ARG1".equals(op)) {
            Type[] args = Type.getArgumentTypes(mn.desc);
            int argIndex = "RETURN_ARG0".equals(op) ? 0 : 1;
            if (args.length <= argIndex) {
                throw new IllegalArgumentException(op + " out of bounds for " + mn.desc);
            }
            int slot = ((mn.access & Opcodes.ACC_STATIC) != 0) ? 0 : 1;
            for (int i = 0; i < argIndex; i++) {
                slot += args[i].getSize();
            }
            clearMethodBody(mn);
            Type argType = args[argIndex];
            mn.instructions.add(new VarInsnNode(argType.getOpcode(Opcodes.ILOAD), slot));
            mn.instructions.add(new InsnNode(Type.getReturnType(mn.desc).getOpcode(Opcodes.IRETURN)));
            return new MutationResult(true, "Replaced body with unmodified return of arg" + argIndex + " (slot " + slot + ")");
        }

        if (op.startsWith("STUB_CONSTANT_STR:")) {
            String literal = op.substring("STUB_CONSTANT_STR:".length());
            clearMethodBody(mn);
            mn.instructions.add(new LdcInsnNode(literal));
            mn.instructions.add(new InsnNode(Opcodes.ARETURN));
            return new MutationResult(true, "Replaced body with constant String \"" + literal + "\"");
        }

        if ("STUB_COMPAT_MATCH_TRUE".equals(op)) {
            clearMethodBody(mn);
            mn.instructions.add(new TypeInsnNode(Opcodes.NEW, COMPAT_MATCH_RESULT_INTERNAL));
            mn.instructions.add(new InsnNode(Opcodes.DUP));
            mn.instructions.add(new InsnNode(Opcodes.ICONST_1));
            mn.instructions.add(new InsnNode(Opcodes.ICONST_1));
            mn.instructions.add(new LdcInsnNode("t25_sabotage_unconditional_match"));
            mn.instructions.add(new MethodInsnNode(
                    Opcodes.INVOKESPECIAL,
                    COMPAT_MATCH_RESULT_INTERNAL,
                    "<init>",
                    "(ZZLjava/lang/String;)V",
                    false
            ));
            mn.instructions.add(new InsnNode(Opcodes.ARETURN));
            return new MutationResult(true, "Replaced CompatVersionMatcher.matches with unconditional MatchResult(true, true)");
        }

        if (op.startsWith("NOP_CALL:")) {
            String spec = op.substring("NOP_CALL:".length());
            int hash = spec.indexOf('#');
            if (hash <= 0) {
                throw new IllegalArgumentException("Invalid NOP_CALL spec: " + op);
            }
            String wantedOwner = spec.substring(0, hash);
            String wantedName = spec.substring(hash + 1);
            List<MethodInsnNode> hits = new ArrayList<>();
            for (AbstractInsnNode n = mn.instructions.getFirst(); n != null; n = n.getNext()) {
                if (n instanceof MethodInsnNode mi
                        && wantedOwner.equals(mi.owner)
                        && wantedName.equals(mi.name)) {
                    hits.add(mi);
                }
            }
            if (hits.size() != 1) {
                throw new IllegalStateException(
                        "Expected 1 call to " + spec + " in " + cn.name + "#" + mn.name + ", found " + hits.size()
                );
            }
            MethodInsnNode targetCall = hits.get(0);
            if (Type.getReturnType(targetCall.desc).getSort() != Type.VOID) {
                throw new IllegalStateException("NOP_CALL requires void return method: " + targetCall.desc);
            }
            InsnList pops = new InsnList();
            Type[] callArgs = Type.getArgumentTypes(targetCall.desc);
            for (int i = callArgs.length - 1; i >= 0; i--) {
                pops.add(new InsnNode(callArgs[i].getSize() == 2 ? Opcodes.POP2 : Opcodes.POP));
            }
            if (targetCall.getOpcode() != Opcodes.INVOKESTATIC) {
                pops.add(new InsnNode(Opcodes.POP));
            }
            mn.instructions.insertBefore(targetCall, pops);
            mn.instructions.remove(targetCall);
            return new MutationResult(false, "Removed void call " + wantedOwner + "#" + wantedName + targetCall.desc);
        }

        if (op.startsWith("REPLACE_INT_OPERAND:")) {
            String[] parts = op.split(":");
            if (parts.length != 3) {
                throw new IllegalArgumentException("Invalid REPLACE_INT_OPERAND spec: " + op);
            }
            int oldVal = Integer.parseInt(parts[1]);
            int newVal = Integer.parseInt(parts[2]);
            int replaced = 0;
            for (AbstractInsnNode n = mn.instructions.getFirst(); n != null; n = n.getNext()) {
                Integer cur = extractIntConstant(n);
                if (cur != null && cur == oldVal) {
                    AbstractInsnNode repl = makeIntConstantInsn(newVal);
                    mn.instructions.set(n, repl);
                    n = repl;
                    replaced++;
                }
            }
            if (replaced == 0) {
                throw new IllegalStateException(
                        "No int operand " + oldVal + " found in " + cn.name + "#" + mn.name
                );
            }
            return new MutationResult(false, "Replaced " + replaced + " int constant(s) " + oldVal + " -> " + newVal);
        }

        if (op.startsWith("REPLACE_LDC:")) {
            String rest = op.substring("REPLACE_LDC:".length());
            int sep = rest.indexOf(':');
            if (sep <= 0) {
                throw new IllegalArgumentException("Invalid REPLACE_LDC spec: " + op);
            }
            String oldStr = rest.substring(0, sep);
            String newStr = rest.substring(sep + 1);
            int replaced = 0;
            for (AbstractInsnNode n = mn.instructions.getFirst(); n != null; n = n.getNext()) {
                if (n instanceof LdcInsnNode ldc && oldStr.equals(ldc.cst)) {
                    ldc.cst = newStr;
                    replaced++;
                }
            }
            if (replaced != 1) {
                throw new IllegalStateException(
                        "Expected 1 LDC \"" + oldStr + "\" in " + cn.name + "#" + mn.name + ", found " + replaced
                );
            }
            return new MutationResult(false, "Replaced LDC \"" + oldStr + "\" -> \"" + newStr + "\"");
        }

        if ("BYPASS_SHA256_EQUALS".equals(op)) {
            boolean sawSha256 = false;
            MethodInsnNode equalsCall = null;
            for (AbstractInsnNode n = mn.instructions.getFirst(); n != null; n = n.getNext()) {
                if (n instanceof MethodInsnNode mi && "sha256File".equals(mi.name)) {
                    sawSha256 = true;
                } else if (sawSha256
                        && n instanceof MethodInsnNode mi
                        && "java/lang/String".equals(mi.owner)
                        && "equals".equals(mi.name)
                        && "(Ljava/lang/Object;)Z".equals(mi.desc)) {
                    equalsCall = mi;
                    break;
                }
            }
            if (equalsCall == null) {
                throw new IllegalStateException("Could not locate post-sha256File String#equals in " + cn.name + "#" + mn.name);
            }
            InsnList bypass = new InsnList();
            bypass.add(new InsnNode(Opcodes.POP));
            bypass.add(new InsnNode(Opcodes.POP));
            bypass.add(new InsnNode(Opcodes.ICONST_1));
            mn.instructions.insertBefore(equalsCall, bypass);
            mn.instructions.remove(equalsCall);
            return new MutationResult(false, "Replaced post-sha256File String#equals with constant true");
        }

        throw new IllegalArgumentException("Unsupported mutation op: " + op);
    }

    private static void clearMethodBody(MethodNode mn) {
        mn.instructions.clear();
        if (mn.tryCatchBlocks != null) mn.tryCatchBlocks.clear();
        if (mn.localVariables != null) mn.localVariables.clear();
        if (mn.visibleLocalVariableAnnotations != null) mn.visibleLocalVariableAnnotations.clear();
        if (mn.invisibleLocalVariableAnnotations != null) mn.invisibleLocalVariableAnnotations.clear();
    }

    private static Integer extractIntConstant(AbstractInsnNode n) {
        int op = n.getOpcode();
        if (op >= Opcodes.ICONST_M1 && op <= Opcodes.ICONST_5) {
            return op - Opcodes.ICONST_0;
        }
        if (n instanceof IntInsnNode ii && (op == Opcodes.BIPUSH || op == Opcodes.SIPUSH)) {
            return ii.operand;
        }
        if (n instanceof LdcInsnNode ldc && ldc.cst instanceof Integer iv) {
            return iv;
        }
        return null;
    }

    private static AbstractInsnNode makeIntConstantInsn(int v) {
        if (v >= -1 && v <= 5) {
            return new InsnNode(Opcodes.ICONST_0 + v);
        }
        if (v >= Byte.MIN_VALUE && v <= Byte.MAX_VALUE) {
            return new IntInsnNode(Opcodes.BIPUSH, v);
        }
        if (v >= Short.MIN_VALUE && v <= Short.MAX_VALUE) {
            return new IntInsnNode(Opcodes.SIPUSH, v);
        }
        return new LdcInsnNode(v);
    }

    private static void verifyMutatedClass(String clsName, String methodName, String methodDesc, byte[] bytes) throws Exception {
        ClassNode cn = new ClassNode();
        ClassReader cr = new ClassReader(bytes);
        cr.accept(new CheckClassAdapter(new ClassWriter(0), false), 0);
        cr.accept(cn, 0);
        for (MethodNode mn : cn.methods) {
            if (methodName.equals(mn.name) && methodDesc.equals(mn.desc)) {
                Analyzer<BasicValue> analyzer = new Analyzer<>(new BasicVerifier());
                analyzer.analyze(clsName, mn);
                return;
            }
        }
        throw new IllegalStateException("Mutated method disappeared: " + clsName + "#" + methodName + methodDesc);
    }
}
