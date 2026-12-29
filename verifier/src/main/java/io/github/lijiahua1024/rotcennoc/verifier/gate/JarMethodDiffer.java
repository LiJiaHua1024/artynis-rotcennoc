package io.github.lijiahua1024.rotcennoc.verifier.gate;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import io.github.lijiahua1024.rotcennoc.verifier.agent.BytecodeUtils;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Compares the base patches jar against a submission patches jar to identify:
 *   1. non-{@code @Mixin} classes/methods added or modified by the submission (for branch coverage), and
 *   2. {@code @Mixin} classes added by the submission (so their {@code @MixinMerged} methods are tracked).
 */
public final class JarMethodDiffer {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final String MIXIN_DESC = "Lorg/spongepowered/asm/mixin/Mixin;";

    public record DiffResult(
            List<String> diffMethods,
            List<String> addedMixinClasses
    ) {
    }

    private JarMethodDiffer() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 3) {
            System.err.println("Usage: JarMethodDiffer <base.jar> <submission.jar> <out.json>");
            System.exit(2);
        }
        DiffResult res = diff(Path.of(args[0]), Path.of(args[1]));
        Path out = Path.of(args[2]);
        if (out.getParent() != null) {
            Files.createDirectories(out.getParent());
        }
        Files.writeString(out, GSON.toJson(res) + "\n", StandardCharsets.UTF_8);
    }

    public static DiffResult diff(Path baseJar, Path submissionJar) throws IOException {
        if (Files.exists(baseJar) && Files.exists(submissionJar) && Files.isSameFile(baseJar, submissionJar)) {
            return new DiffResult(List.of(), List.of());
        }
        Map<String, ClassNode> baseClasses = readJarClasses(baseJar);
        Map<String, ClassNode> subClasses = readJarClasses(submissionJar);

        List<String> diffMethods = new ArrayList<>();
        List<String> addedMixins = new ArrayList<>();

        for (Map.Entry<String, ClassNode> entry : subClasses.entrySet()) {
            String internalName = entry.getKey();
            ClassNode subCn = entry.getValue();
            ClassNode baseCn = baseClasses.get(internalName);

            if (isMixinClass(subCn)) {
                if (baseCn == null) {
                    addedMixins.add(internalName.replace('/', '.'));
                }
                continue;
            }

            Map<String, String> baseMethodBodies = new HashMap<>();
            if (baseCn != null && baseCn.methods != null) {
                for (MethodNode bm : baseCn.methods) {
                    baseMethodBodies.put(bm.name + bm.desc, BytecodeUtils.methodBodySignature(bm));
                }
            }
            if (subCn.methods == null) {
                continue;
            }
            for (MethodNode sm : subCn.methods) {
                if ((sm.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0 || "<clinit>".equals(sm.name)) {
                    continue;
                }
                if (sm.instructions == null || sm.instructions.size() == 0) {
                    continue;
                }
                String sig = sm.name + sm.desc;
                String baseBody = baseMethodBodies.get(sig);
                if (baseBody == null || !baseBody.equals(BytecodeUtils.methodBodySignature(sm))) {
                    diffMethods.add(internalName + "#" + sig);
                }
            }
        }
        Collections.sort(diffMethods);
        Collections.sort(addedMixins);
        return new DiffResult(diffMethods, addedMixins);
    }

    private static boolean isMixinClass(ClassNode cn) {
        for (List<AnnotationNode> list : List.of(
                cn.visibleAnnotations != null ? cn.visibleAnnotations : List.of(),
                cn.invisibleAnnotations != null ? cn.invisibleAnnotations : List.of())) {
            for (AnnotationNode ann : list) {
                if (MIXIN_DESC.equals(ann.desc)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static Map<String, ClassNode> readJarClasses(Path jarPath) throws IOException {
        Map<String, ClassNode> out = new LinkedHashMap<>();
        try (ZipFile zf = new ZipFile(jarPath.toFile())) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (!ze.isDirectory() && ze.getName().endsWith(".class")) {
                    try (InputStream is = zf.getInputStream(ze)) {
                        ClassNode cn = new ClassNode(Opcodes.ASM9);
                        new ClassReader(is.readAllBytes()).accept(cn, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                        out.put(cn.name, cn);
                    }
                }
            }
        }
        return out;
    }
}
