import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Produces a mutated Real Forge server jar in which ONLY the explicitly listed active D8
 * conflict methods are reverted back to vanilla SRG bytecode from server-srg.jar.
 * Used for Task 07 Criterion 3 experimental proof.
 *
 * Usage:
 *   java -cp <asm+this> RevertConflictMethodsTool <forge-server.jar> <vanilla-srg-server.jar> <out.jar> <mojClass#srgMethodDesc> [...]
 */
public final class RevertConflictMethodsTool {
    public static void main(String[] args) throws IOException {
        if (args.length < 4) {
            System.err.println("Usage: RevertConflictMethodsTool <forgeServerJar> <vanillaSrgServerJar> <outJar> <class#methodDesc>...");
            System.exit(2);
        }
        Path forgeJar = Path.of(args[0]);
        Path vanillaJar = Path.of(args[1]);
        Path outJar = Path.of(args[2]);

        Map<String, Set<String>> targetsByClass = new HashMap<>();
        for (int i = 3; i < args.length; i++) {
            String spec = args[i].trim();
            int hash = spec.indexOf('#');
            if (hash <= 0) {
                throw new IllegalArgumentException("Invalid method spec (expected mojClass#srgMethodDesc): " + spec);
            }
            String cls = spec.substring(0, hash);
            String sig = spec.substring(hash + 1);
            targetsByClass.computeIfAbsent(cls, k -> new HashSet<>()).add(sig);
        }

        Map<String, byte[]> vanillaBytes = new HashMap<>();
        try (ZipFile vzf = new ZipFile(vanillaJar.toFile())) {
            for (String cls : targetsByClass.keySet()) {
                ZipEntry ze = vzf.getEntry(cls + ".class");
                if (ze == null) {
                    throw new IllegalStateException("Vanilla class not found in " + vanillaJar + ": " + cls);
                }
                try (InputStream is = vzf.getInputStream(ze)) {
                    vanillaBytes.put(cls, is.readAllBytes());
                }
            }
        }

        Files.createDirectories(outJar.getParent());
        int revertedCount = 0;
        Set<String> appliedSpecs = new HashSet<>();
        try (ZipFile fzf = new ZipFile(forgeJar.toFile());
             JarOutputStream jos = new JarOutputStream(Files.newOutputStream(outJar))) {
            Enumeration<? extends ZipEntry> en = fzf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (ze.isDirectory()) continue;
                String name = ze.getName();
                byte[] data;
                try (InputStream is = fzf.getInputStream(ze)) {
                    data = is.readAllBytes();
                }
                if (name.endsWith(".class")) {
                    String cls = name.substring(0, name.length() - 6);
                    Set<String> methodsToRevert = targetsByClass.get(cls);
                    if (methodsToRevert != null) {
                        ClassNode forgeCn = new ClassNode();
                        new ClassReader(data).accept(forgeCn, 0);
                        ClassNode vanillaCn = new ClassNode();
                        new ClassReader(vanillaBytes.get(cls)).accept(vanillaCn, 0);

                        Map<String, MethodNode> vanillaMethodMap = new HashMap<>();
                        for (MethodNode vmn : vanillaCn.methods) {
                            vanillaMethodMap.put(vmn.name + vmn.desc, vmn);
                        }

                        for (String sig : methodsToRevert) {
                            MethodNode vmn = vanillaMethodMap.get(sig);
                            if (vmn == null) {
                                throw new IllegalStateException("Vanilla method not found: " + cls + "#" + sig);
                            }
                            boolean replaced = false;
                            for (int idx = 0; idx < forgeCn.methods.size(); idx++) {
                                MethodNode fmn = forgeCn.methods.get(idx);
                                if ((fmn.name + fmn.desc).equals(sig)) {
                                    forgeCn.methods.set(idx, vmn);
                                    replaced = true;
                                    break;
                                }
                            }
                            if (!replaced) {
                                throw new IllegalStateException("Forge method not found to revert: " + cls + "#" + sig);
                            }
                            revertedCount++;
                            appliedSpecs.add(cls + "#" + sig);
                        }
                        ClassWriter cw = new ClassWriter(0);
                        forgeCn.accept(cw);
                        data = cw.toByteArray();
                    }
                }
                jos.putNextEntry(new JarEntry(name));
                jos.write(data);
                jos.closeEntry();
            }
        }

        int expectedTotal = targetsByClass.values().stream().mapToInt(Set::size).sum();
        if (revertedCount != expectedTotal) {
            throw new IllegalStateException("Expected to revert " + expectedTotal + " methods, reverted " + revertedCount + ": " + appliedSpecs);
        }
        System.out.println("[RevertConflictMethodsTool] Reverted " + revertedCount + " active conflict method(s): " + appliedSpecs);
    }
}
