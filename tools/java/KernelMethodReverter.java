import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

/**
 * Genuine bytecode-level single-fix reverter for Task 09 revert checks.
 * Copies a compiled jar and stubs out specific fix method(s) (specified as
 * {@code internal/ClassName#methodName} or {@code internal/ClassName#methodName:desc})
 * so CI can verify that reverting any single fix causes its repro test to fail,
 * without adding any bypass flags to production code.
 */
public final class KernelMethodReverter {
    public static void main(String[] args) throws Exception {
        if (args.length < 3) {
            System.err.println("Usage: KernelMethodReverter <srcJar> <dstJar> <cls#method[:desc]>...");
            System.exit(2);
        }
        Path srcJar = Path.of(args[0]);
        Path dstJar = Path.of(args[1]);
        Set<String> targets = new HashSet<>();
        for (int i = 2; i < args.length; i++) {
            targets.add(args[i]);
        }

        Set<String> matched = new HashSet<>();
        if (dstJar.getParent() != null) {
            Files.createDirectories(dstJar.getParent());
        }
        try (JarFile jf = new JarFile(srcJar.toFile());
             JarOutputStream jos = new JarOutputStream(Files.newOutputStream(dstJar))) {
            Enumeration<JarEntry> entries = jf.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                JarEntry outEntry = new JarEntry(entry.getName());
                jos.putNextEntry(outEntry);
                if (!entry.isDirectory()) {
                    try (InputStream in = jf.getInputStream(entry)) {
                        byte[] bytes = in.readAllBytes();
                        if (entry.getName().endsWith(".class")) {
                            String internalName = entry.getName().substring(0, entry.getName().length() - 6);
                            if (hasTargetForClass(targets, internalName)) {
                                bytes = revertMethods(bytes, internalName, targets, matched);
                            }
                        }
                        jos.write(bytes);
                    }
                }
                jos.closeEntry();
            }
        }

        for (String t : targets) {
            if (!matched.contains(t)) {
                throw new IllegalStateException("Revert target not found in " + srcJar + ": " + t);
            }
        }
        System.out.println("Reverted " + matched.size() + " target(s) into " + dstJar + ": " + matched);
    }

    private static boolean hasTargetForClass(Set<String> targets, String internalName) {
        String prefix = internalName + "#";
        for (String t : targets) {
            if (t.startsWith(prefix)) return true;
        }
        return false;
    }

    private static byte[] revertMethods(byte[] bytes, String internalName, Set<String> targets, Set<String> matched) {
        ClassReader cr = new ClassReader(bytes);
        ClassWriter cw = new ClassWriter(cr, ClassWriter.COMPUTE_MAXS);
        ClassVisitor cv = new ClassVisitor(Opcodes.ASM9, cw) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                String matchKey = findMatch(targets, internalName, name, descriptor);
                MethodVisitor mv = super.visitMethod(access, name, descriptor, signature, exceptions);
                if (matchKey == null) {
                    return mv;
                }
                matched.add(matchKey);
                mv.visitCode();
                Type ret = Type.getReturnType(descriptor);
                switch (ret.getSort()) {
                    case Type.VOID -> mv.visitInsn(Opcodes.RETURN);
                    case Type.BOOLEAN, Type.BYTE, Type.CHAR, Type.SHORT, Type.INT -> {
                        mv.visitInsn(Opcodes.ICONST_0);
                        mv.visitInsn(Opcodes.IRETURN);
                    }
                    case Type.LONG -> {
                        mv.visitInsn(Opcodes.LCONST_0);
                        mv.visitInsn(Opcodes.LRETURN);
                    }
                    case Type.FLOAT -> {
                        mv.visitInsn(Opcodes.FCONST_0);
                        mv.visitInsn(Opcodes.FRETURN);
                    }
                    case Type.DOUBLE -> {
                        mv.visitInsn(Opcodes.DCONST_0);
                        mv.visitInsn(Opcodes.DRETURN);
                    }
                    default -> {
                        mv.visitInsn(Opcodes.ACONST_NULL);
                        mv.visitInsn(Opcodes.ARETURN);
                    }
                }
                mv.visitMaxs(0, 0);
                mv.visitEnd();
                return null;
            }
        };
        cr.accept(cv, 0);
        return cw.toByteArray();
    }

    private static String findMatch(Set<String> targets, String internalName, String name, String desc) {
        String exact = internalName + "#" + name + ":" + desc;
        if (targets.contains(exact)) return exact;
        String byName = internalName + "#" + name;
        if (targets.contains(byName)) return byName;
        return null;
    }
}
