package io.github.lijiahua1024.rotcennoc.verifier.gate;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.annotations.SerializedName;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.IincInsnNode;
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
import org.objectweb.asm.tree.RecordComponentNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Static bytecode scanner for the forbidden-calls gate (D29.4).
 *
 * <p>Compares a submitted patches jar against the trusted base patches jar using ASM. Every
 * disallowed owner, member, string constant, bootstrap method, Mixin target, or {@code native}
 * method is rejected unless the exact {@code (class, method, reference, rule)} tuple already
 * exists in the base jar or qualifies under {@code bridgeException}.
 */
public final class ForbiddenCallScanner {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final String MIXIN_ANNOTATION_DESC = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final Pattern MEMBER_NAME_RE = Pattern.compile("^[A-Za-z_$][A-Za-z0-9_$]*$");

    public static final class Rules {
        public List<String> allowedOwnerPrefixes = List.of();
        public List<String> forbiddenOwners = List.of();
        public List<String> forbiddenMembers = List.of();
        public List<String> forbiddenStringConstants = List.of();
        public List<String> allowedMixinTargetPrefixes = List.of();
        public List<String> allowedBootstraps = List.of();
        public BridgeException bridgeException = new BridgeException();
        public boolean checkDescriptorTypes = false;
        public boolean forbidNonFinalStaticFields = false;
        public boolean forbidInstanceFields = false;
        public boolean forbidAllMixins = false;
    }

    public record ScanResult(int scannedClasses, List<Violation> violations) {
    }

    public record QuestionScanResult(
            int scannedClasses,
            List<Violation> violations,
            List<String> unexpectedClasses,
            List<String> scannedClassNames
    ) {
    }

    private static final Set<String> IMMUTABLE_STATIC_TYPES = Set.of(
            "java/lang/String",
            "java/lang/Boolean",
            "java/lang/Byte",
            "java/lang/Character",
            "java/lang/Short",
            "java/lang/Integer",
            "java/lang/Long",
            "java/lang/Float",
            "java/lang/Double",
            "java/lang/Class",
            "java/util/UUID",
            "net/minecraft/resources/ResourceLocation",
            "net/minecraft/resources/ResourceKey",
            "net/minecraft/core/BlockPos",
            "net/minecraft/core/Vec3i",
            "net/minecraft/core/Direction",
            "net/minecraft/world/phys/Vec3",
            "net/minecraft/world/phys/AABB",
            "net/minecraft/world/level/ChunkPos",
            "net/minecraft/tags/TagKey"
    );

    public static final class BridgeException {
        public List<String> packages = List.of();
        public List<String> members = List.of();
        public List<String> constantTargetPrefixes = List.of();
    }

    public record Violation(
            @SerializedName("class") String className,
            String method,
            String reference,
            String rule
    ) {
    }

    private enum ValKind {
        CONST_STRING,
        ALLOWED_CLASS,
        OTHER
    }

    private record StackVal(ValKind kind, String text) {
        static final StackVal OTHER = new StackVal(ValKind.OTHER, null);
    }

    private final Rules rules;
    private final Set<String> allowedBootstrapSet;
    private final Set<String> bridgeMemberSet;
    private final Set<String> exemptOwners;

    public ForbiddenCallScanner(Rules rules) {
        this(rules, Set.of());
    }

    public ForbiddenCallScanner(Rules rules, Set<String> exemptOwners) {
        this.rules = rules;
        this.allowedBootstrapSet = new HashSet<>(rules.allowedBootstraps != null ? rules.allowedBootstraps : List.of());
        this.bridgeMemberSet = new HashSet<>(
                rules.bridgeException != null && rules.bridgeException.members != null
                        ? rules.bridgeException.members
                        : List.of()
        );
        Set<String> normalizedExempt = new HashSet<>();
        if (exemptOwners != null) {
            for (String raw : exemptOwners) {
                if (raw == null) {
                    continue;
                }
                String clean = raw.trim().replace('.', '/');
                if (clean.isEmpty()) {
                    continue;
                }
                if (clean.contains("*") || clean.endsWith("/")) {
                    throw new IllegalArgumentException(
                            "Per-question exempt owner must be an exact internal class name (no wildcards or package prefixes): " + raw);
                }
                normalizedExempt.add(clean);
            }
        }
        this.exemptOwners = Set.copyOf(normalizedExempt);
    }

    public static Rules loadRules(Path path) throws IOException {
        Rules loaded = GSON.fromJson(Files.readString(path, StandardCharsets.UTF_8), Rules.class);
        if (loaded == null) {
            throw new IllegalArgumentException("Empty forbidden-calls rules: " + path);
        }
        return loaded;
    }

    public static void main(String[] args) throws IOException {
        if (args.length == 5 && "--scan-jar".equals(args[0])) {
            Rules rules = loadRules(Path.of(args[1]));
            Path targetJar = Path.of(args[2]);
            List<String> prefixes = java.util.Arrays.stream(args[3].split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .toList();
            Path outFile = Path.of(args[4]);
            ForbiddenCallScanner scanner = new ForbiddenCallScanner(rules);
            ScanResult result = scanner.scanJarFiltered(targetJar, prefixes);
            if (outFile.getParent() != null) {
                Files.createDirectories(outFile.getParent());
            }
            Files.writeString(outFile, GSON.toJson(result) + "\n", StandardCharsets.UTF_8);
            if (result.scannedClasses() == 0) {
                System.err.println("No classes matched prefixes " + prefixes + " in " + targetJar);
                System.exit(2);
            }
            System.exit(result.violations().isEmpty() ? 0 : 1);
            return;
        }
        if ((args.length == 6 || (args.length == 8 && "--exempt-owners".equals(args[6]))) && "--scan-question".equals(args[0])) {
            Rules rules = loadRules(Path.of(args[1]));
            Path targetJar = Path.of(args[2]);
            String questionId = args[3].trim();
            String packageInternal = args[4].trim().replace('.', '/');
            Path outFile = Path.of(args[5]);
            Set<String> exemptOwners = new LinkedHashSet<>();
            if (args.length == 8) {
                for (String part : args[7].split(",")) {
                    String s = part.trim();
                    if (!s.isEmpty()) {
                        exemptOwners.add(s);
                    }
                }
            }
            ForbiddenCallScanner scanner = new ForbiddenCallScanner(rules, exemptOwners);
            QuestionScanResult result = scanner.scanQuestionJar(targetJar, questionId, packageInternal);
            if (outFile.getParent() != null) {
                Files.createDirectories(outFile.getParent());
            }
            Files.writeString(outFile, GSON.toJson(result) + "\n", StandardCharsets.UTF_8);
            if (result.scannedClasses() == 0) {
                System.err.println("No classes found for source " + questionId + "Scenario.java or "
                        + packageInternal + "/" + questionId + "Scenario in " + targetJar);
                System.exit(2);
            }
            System.exit(result.violations().isEmpty() && result.unexpectedClasses().isEmpty() ? 0 : 1);
            return;
        }
        if (args.length != 4) {
            System.err.println("Usage:");
            System.err.println("  ForbiddenCallScanner <rules.json> <base.jar> <submission.jar> <out.json>");
            System.err.println("  ForbiddenCallScanner --scan-jar <rules.json> <target.jar> <prefixes-csv> <out.json>");
            System.exit(2);
        }
        Rules rules = loadRules(Path.of(args[0]));
        Path baseJar = Path.of(args[1]);
        Path submissionJar = Path.of(args[2]);
        Path outFile = Path.of(args[3]);

        ForbiddenCallScanner scanner = new ForbiddenCallScanner(rules);
        List<Violation> violations = scanner.diffJars(baseJar, submissionJar);
        if (outFile.getParent() != null) {
            Files.createDirectories(outFile.getParent());
        }
        Files.writeString(outFile, GSON.toJson(violations) + "\n", StandardCharsets.UTF_8);
        System.exit(violations.isEmpty() ? 0 : 1);
    }

    /** Returns only violations present in {@code submissionJar} that are not already in {@code baseJar}. */
    public List<Violation> diffJars(Path baseJar, Path submissionJar) throws IOException {
        if (Files.exists(baseJar) && Files.exists(submissionJar) && Files.isSameFile(baseJar, submissionJar)) {
            return List.of();
        }
        Set<Violation> baseAllowed = new HashSet<>(scanJar(baseJar));
        List<Violation> subAll = scanJar(submissionJar);
        List<Violation> novel = new ArrayList<>();
        for (Violation v : subAll) {
            if (!baseAllowed.contains(v)) {
                novel.add(v);
            }
        }
        return novel;
    }

    public List<Violation> scanJar(Path jarPath) throws IOException {
        return scanJarFiltered(jarPath, List.of()).violations();
    }

    public ScanResult scanJarFiltered(Path jarPath, List<String> includePrefixes) throws IOException {
        List<Violation> out = new ArrayList<>();
        int scanned = 0;
        try (ZipFile zf = new ZipFile(jarPath.toFile())) {
            List<ZipEntry> entries = new ArrayList<>();
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (!ze.isDirectory() && ze.getName().endsWith(".class")) {
                    String internalName = ze.getName().substring(0, ze.getName().length() - 6);
                    if (matchesIncludePrefixes(internalName, includePrefixes)) {
                        entries.add(ze);
                    }
                }
            }
            entries.sort(Comparator.comparing(ZipEntry::getName));
            for (ZipEntry ze : entries) {
                scanned++;
                try (InputStream is = zf.getInputStream(ze)) {
                    out.addAll(scanClass(is.readAllBytes()));
                }
            }
        }
        return new ScanResult(scanned, out);
    }

    /**
     * Scans everything the question's scenario source file could have compiled to (Task 35 rework #3, D29.4):
     * every class whose {@code SourceFile} attribute is {@code <qid>Scenario.java}, the registered
     * {@code ...questions.<qid>Scenario} class and its inner classes ({@code QxxxxScenario$*}), plus any
     * stray helper class placed directly in the questions package (anything there that is not some
     * {@code QddddScenario} or its inner classes). All of them are scanned for forbidden calls, and any class
     * produced from the question's source file (or stray in the package) that is not {@code QxxxxScenario} or
     * an inner class of it is reported as unexpected and rejects the submission: authors only get one file.
     */
    public QuestionScanResult scanQuestionJar(Path jarPath, String questionId, String packageInternal) throws IOException {
        String pkg = packageInternal.replace('.', '/');
        String scenarioSimple = questionId + "Scenario";
        String scenarioInternal = pkg + "/" + scenarioSimple;
        String sourceFileName = scenarioSimple + ".java";
        Pattern otherQuestionClass = Pattern.compile("^" + Pattern.quote(pkg) + "/Q\\d{4}Scenario(\\$.*)?$");
        List<Violation> violations = new ArrayList<>();
        List<String> unexpected = new ArrayList<>();
        List<String> scannedNames = new ArrayList<>();
        try (ZipFile zf = new ZipFile(jarPath.toFile())) {
            List<String> entryNames = new ArrayList<>();
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (!ze.isDirectory() && ze.getName().endsWith(".class")) {
                    entryNames.add(ze.getName());
                }
            }
            java.util.Collections.sort(entryNames);
            for (String entryName : entryNames) {
                byte[] bytes;
                try (InputStream is = zf.getInputStream(zf.getEntry(entryName))) {
                    bytes = is.readAllBytes();
                }
                ClassNode header = new ClassNode(Opcodes.ASM9);
                new ClassReader(bytes).accept(header, ClassReader.SKIP_CODE | ClassReader.SKIP_FRAMES);
                String name = header.name;
                boolean fromSource = sourceFileName.equals(header.sourceFile);
                boolean scenarioOrInner = name.equals(scenarioInternal) || name.startsWith(scenarioInternal + "$");
                boolean directChildOfPkg = name.startsWith(pkg + "/")
                        && name.indexOf('/', pkg.length() + 1) < 0;
                boolean strayHelper = directChildOfPkg && !otherQuestionClass.matcher(name).matches();
                if (!fromSource && !scenarioOrInner && !strayHelper) {
                    continue;
                }
                if (!scenarioOrInner) {
                    if (fromSource) {
                        unexpected.add(name + " (compiled from " + sourceFileName + ")");
                    } else {
                        unexpected.add(name + " (helper class in " + pkg + ")");
                    }
                }
                scannedNames.add(name);
                violations.addAll(scanClass(bytes));
            }
        }
        return new QuestionScanResult(scannedNames.size(), violations, unexpected, scannedNames);
    }

    private static boolean matchesIncludePrefixes(String internalName, List<String> includePrefixes) {
        if (includePrefixes == null || includePrefixes.isEmpty()) {
            return true;
        }
        for (String raw : includePrefixes) {
            String p = raw.replace('.', '/');
            if (p.endsWith("/")) {
                if (internalName.startsWith(p)) return true;
            } else {
                if (internalName.equals(p) || internalName.startsWith(p + "$")) return true;
            }
        }
        return false;
    }

    private boolean hasAllowedOwnerPrefixes() {
        return rules.allowedOwnerPrefixes != null && !rules.allowedOwnerPrefixes.isEmpty();
    }

    private boolean checkAllReferencedTypes() {
        return rules.checkDescriptorTypes || hasAllowedOwnerPrefixes();
    }

    public List<Violation> scanClass(byte[] classBytes) {
        ClassNode cn = new ClassNode(Opcodes.ASM9);
        new ClassReader(classBytes).accept(cn, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        Set<Violation> found = new LinkedHashSet<>();
        boolean checkTypes = checkAllReferencedTypes();

        scanClassAnnotations(cn, found);
        if (cn.superName != null && checkTypes) {
            checkOwner(cn.name, "<class>", normalizeOwner(cn.superName), cn.superName, found);
        }
        if (cn.interfaces != null && checkTypes) {
            for (String iface : cn.interfaces) {
                checkOwner(cn.name, "<class>", normalizeOwner(iface), iface, found);
            }
        }
        if (cn.recordComponents != null) {
            for (RecordComponentNode rc : cn.recordComponents) {
                if (checkTypes && rc.descriptor != null) {
                    checkType(cn.name, "<record>:" + rc.name, Type.getType(rc.descriptor), found);
                }
                scanAnnotationsForConstants(cn.name, "<record>:" + rc.name, rc.visibleAnnotations, found);
                scanAnnotationsForConstants(cn.name, "<record>:" + rc.name, rc.invisibleAnnotations, found);
                scanAnnotationsForConstants(cn.name, "<record>:" + rc.name, rc.visibleTypeAnnotations, found);
                scanAnnotationsForConstants(cn.name, "<record>:" + rc.name, rc.invisibleTypeAnnotations, found);
            }
        }
        if (cn.fields != null) {
            for (FieldNode fn : cn.fields) {
                if (checkTypes && fn.desc != null) {
                    checkType(cn.name, "<field>:" + fn.name, Type.getType(fn.desc), found);
                }
                if (rules.forbidNonFinalStaticFields
                        && (fn.access & Opcodes.ACC_STATIC) != 0
                        && (fn.access & Opcodes.ACC_SYNTHETIC) == 0) {
                    checkStaticFieldMutability(cn.name, fn, found);
                }
                if (rules.forbidInstanceFields
                        && (fn.access & Opcodes.ACC_STATIC) == 0
                        && (fn.access & Opcodes.ACC_SYNTHETIC) == 0) {
                    // Instance fields would survive across daemon-mode swap-in / swap-back runs of the
                    // same scenario instance (or hold mutable containers); scenarios must be stateless.
                    found.add(new Violation(cn.name, "<field>:" + fn.name, cn.name + "#" + fn.name + ":" + fn.desc,
                            "forbidden_instance_field"));
                }
                if (fn.value instanceof String s) {
                    checkStringConstant(cn.name, "<field>:" + fn.name, s, found);
                }
                scanAnnotationsForConstants(cn.name, "<field>:" + fn.name, fn.visibleAnnotations, found);
                scanAnnotationsForConstants(cn.name, "<field>:" + fn.name, fn.invisibleAnnotations, found);
                scanAnnotationsForConstants(cn.name, "<field>:" + fn.name, fn.visibleTypeAnnotations, found);
                scanAnnotationsForConstants(cn.name, "<field>:" + fn.name, fn.invisibleTypeAnnotations, found);
            }
        }
        if (cn.methods != null) {
            for (MethodNode mn : cn.methods) {
                scanMethod(cn, mn, found);
            }
        }
        return new ArrayList<>(found);
    }

    private void scanClassAnnotations(ClassNode cn, Set<Violation> out) {
        List<AnnotationNode> all = new ArrayList<>();
        if (cn.visibleAnnotations != null) all.addAll(cn.visibleAnnotations);
        if (cn.invisibleAnnotations != null) all.addAll(cn.invisibleAnnotations);
        if (cn.visibleTypeAnnotations != null) all.addAll(cn.visibleTypeAnnotations);
        if (cn.invisibleTypeAnnotations != null) all.addAll(cn.invisibleTypeAnnotations);
        for (AnnotationNode ann : all) {
            if (MIXIN_ANNOTATION_DESC.equals(ann.desc)) {
                if (rules.forbidAllMixins) {
                    out.add(new Violation(cn.name, "<class>", MIXIN_ANNOTATION_DESC, "disallowed_mixin_in_scenario"));
                } else {
                    checkMixinAnnotation(cn.name, ann, out);
                }
            } else {
                scanAnnotation(cn.name, "<class>", ann, out);
            }
        }
    }

    private void checkMixinAnnotation(String className, AnnotationNode ann, Set<Violation> out) {
        if (ann.values == null) {
            return;
        }
        for (int i = 0; i + 1 < ann.values.size(); i += 2) {
            String key = String.valueOf(ann.values.get(i));
            Object val = ann.values.get(i + 1);
            if ("value".equals(key) && val instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof Type t) {
                        checkMixinTarget(className, t.getInternalName(), out);
                    }
                }
            } else if ("targets".equals(key) && val instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof String s) {
                        checkMixinTarget(className, normalizeMixinTargetString(s), out);
                    }
                }
            }
        }
    }

    private void checkMixinTarget(String className, String targetInternal, Set<Violation> out) {
        if (!matchesAnyPrefix(targetInternal, rules.allowedMixinTargetPrefixes)) {
            out.add(new Violation(className, "<class>", targetInternal, "disallowed_mixin_target"));
        }
    }

    private static String normalizeMixinTargetString(String raw) {
        String s = raw.trim();
        if (s.startsWith("L") && s.endsWith(";") && s.length() > 2) {
            s = s.substring(1, s.length() - 1);
        }
        return s.replace('.', '/');
    }

    private void scanAnnotationsForConstants(String className, String method,
                                             List<? extends AnnotationNode> anns, Set<Violation> out) {
        if (anns == null) return;
        for (AnnotationNode ann : anns) {
            scanAnnotation(className, method, ann, out);
        }
    }

    private void scanParameterAnnotations(String className, String method,
                                          List<AnnotationNode>[] paramAnns, Set<Violation> out) {
        if (paramAnns == null) return;
        for (List<AnnotationNode> list : paramAnns) {
            scanAnnotationsForConstants(className, method, list, out);
        }
    }

    private void scanAnnotation(String className, String method, AnnotationNode ann, Set<Violation> out) {
        if (ann == null) return;
        if (checkAllReferencedTypes() && ann.desc != null) {
            checkType(className, method, Type.getType(ann.desc), out);
        }
        scanAnnotationValues(className, method, ann.values, out);
    }

    private void scanAnnotationValues(String className, String method, List<Object> values, Set<Violation> out) {
        if (values == null) return;
        for (int i = 0; i + 1 < values.size(); i += 2) {
            scanAnnotationValue(className, method, values.get(i + 1), out);
        }
    }

    private void scanAnnotationValue(String className, String method, Object val, Set<Violation> out) {
        if (val instanceof String s) {
            checkStringConstant(className, method, s, out);
        } else if (val instanceof Type t) {
            checkType(className, method, t, out);
        } else if (val instanceof String[] enumVal && enumVal.length == 2) {
            if (checkAllReferencedTypes() && enumVal[0] != null && enumVal[0].startsWith("L")) {
                checkType(className, method, Type.getType(enumVal[0]), out);
            }
        } else if (val instanceof AnnotationNode nested) {
            scanAnnotation(className, method, nested, out);
        } else if (val instanceof List<?> list) {
            for (Object item : list) {
                scanAnnotationValue(className, method, item, out);
            }
        }
    }

    private void scanMethod(ClassNode cn, MethodNode mn, Set<Violation> out) {
        String mKey = mn.name + mn.desc;
        boolean checkTypes = checkAllReferencedTypes();
        if ((mn.access & Opcodes.ACC_NATIVE) != 0) {
            out.add(new Violation(cn.name, mKey, cn.name + "#" + mKey, "native_method"));
        }
        if (checkTypes && mn.desc != null) {
            checkType(cn.name, mKey, Type.getMethodType(mn.desc), foundOrOut(out));
        }
        if (checkTypes && mn.exceptions != null) {
            for (String ex : mn.exceptions) {
                if (ex != null) {
                    checkOwner(cn.name, mKey, normalizeOwner(ex), ex, out);
                }
            }
        }
        if (checkTypes && mn.tryCatchBlocks != null) {
            for (var tcb : mn.tryCatchBlocks) {
                if (tcb.type != null) {
                    checkOwner(cn.name, mKey, normalizeOwner(tcb.type), tcb.type, out);
                }
                scanAnnotationsForConstants(cn.name, mKey, tcb.visibleTypeAnnotations, out);
                scanAnnotationsForConstants(cn.name, mKey, tcb.invisibleTypeAnnotations, out);
            }
        }
        scanAnnotationsForConstants(cn.name, mKey, mn.visibleAnnotations, out);
        scanAnnotationsForConstants(cn.name, mKey, mn.invisibleAnnotations, out);
        scanAnnotationsForConstants(cn.name, mKey, mn.visibleTypeAnnotations, out);
        scanAnnotationsForConstants(cn.name, mKey, mn.invisibleTypeAnnotations, out);
        scanParameterAnnotations(cn.name, mKey, mn.visibleParameterAnnotations, out);
        scanParameterAnnotations(cn.name, mKey, mn.invisibleParameterAnnotations, out);
        if (mn.annotationDefault != null) {
            scanAnnotationValue(cn.name, mKey, mn.annotationDefault, out);
        }
        if (mn.instructions == null) {
            return;
        }

        Set<AbstractInsnNode> bridgeExempt = isInBridgePackage(cn.name)
                ? findBridgeExemptInstructions(mn)
                : Set.of();

        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode mi) {
                if (bridgeExempt.contains(mi)) {
                    continue;
                }
                String owner = normalizeOwner(mi.owner);
                checkOwner(cn.name, mKey, owner, owner + "#" + mi.name, out);
                checkMember(cn.name, mKey, owner, mi.name, out);
                if (checkTypes && mi.desc != null) {
                    checkDescriptorOwners(cn.name, mKey, Type.getMethodType(mi.desc), owner + "#" + mi.name + mi.desc, out);
                }
            } else if (insn instanceof FieldInsnNode fi) {
                String owner = normalizeOwner(fi.owner);
                checkOwner(cn.name, mKey, owner, owner + "#" + fi.name, out);
                checkMember(cn.name, mKey, owner, fi.name, out);
                if (checkTypes && fi.desc != null) {
                    checkDescriptorOwners(cn.name, mKey, Type.getType(fi.desc), owner + "#" + fi.name + ":" + fi.desc, out);
                }
            } else if (insn instanceof TypeInsnNode ti) {
                String owner = normalizeOwner(ti.desc);
                checkOwner(cn.name, mKey, owner, owner, out);
            } else if (insn instanceof MultiANewArrayInsnNode ma) {
                String owner = normalizeOwner(ma.desc);
                checkOwner(cn.name, mKey, owner, owner, out);
            } else if (insn instanceof LdcInsnNode ldc) {
                checkConstant(cn.name, mKey, ldc.cst, out);
            } else if (insn instanceof InvokeDynamicInsnNode indy) {
                if (indy.bsm != null) {
                    String bsmOwner = normalizeOwner(indy.bsm.getOwner());
                    if (!allowedBootstrapSet.contains(bsmOwner)) {
                        out.add(new Violation(cn.name, mKey, bsmOwner + "#" + indy.bsm.getName(), "disallowed_bootstrap"));
                    }
                }
                if (checkTypes && indy.desc != null) {
                    checkDescriptorOwners(cn.name, mKey, Type.getMethodType(indy.desc), indy.name + indy.desc, out);
                }
                if (indy.bsmArgs != null) {
                    for (Object arg : indy.bsmArgs) {
                        checkConstant(cn.name, mKey, arg, out);
                    }
                }
            }
        }
    }

    /**
     * Identifies reflection lookup calls in {@code patches/bridge/} that strictly satisfy
     * {@code bridgeException}: only whitelisted lookup methods, with immediate constant class
     * names (matching {@code constantTargetPrefixes}) and immediate constant member names.
     */
    private Set<AbstractInsnNode> findBridgeExemptInstructions(MethodNode mn) {
        Set<AbstractInsnNode> exempt = java.util.Collections.newSetFromMap(new IdentityHashMap<>());

        // Count stores per local variable slot so only single-assignment locals populated directly
        // from a validated Class.forName(...) call can flow into Lookup.findStatic/Virtual/Constructor.
        int paramSlots = ((mn.access & Opcodes.ACC_STATIC) != 0) ? 0 : 1;
        for (Type arg : Type.getArgumentTypes(mn.desc)) {
            paramSlots += arg.getSize();
        }
        Map<Integer, Integer> storeCounts = new HashMap<>();
        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof VarInsnNode vi && isStoreOpcode(vi.getOpcode())) {
                storeCounts.merge(vi.var, 1, Integer::sum);
            } else if (insn instanceof IincInsnNode ii) {
                storeCounts.merge(ii.var, 1, Integer::sum);
            }
        }

        Map<Integer, StackVal> singleAssignAllowedClass = new HashMap<>();
        Deque<StackVal> stack = new ArrayDeque<>();

        for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof LineNumberNode || insn instanceof FrameNode) {
                continue;
            }
            if (insn instanceof LabelNode || insn instanceof JumpInsnNode
                    || insn instanceof TableSwitchInsnNode || insn instanceof LookupSwitchInsnNode) {
                stack.clear();
                continue;
            }
            int op = insn.getOpcode();
            if (op < 0) {
                continue;
            }
            if (insn instanceof LdcInsnNode ldc) {
                if (ldc.cst instanceof String s) {
                    stack.push(new StackVal(ValKind.CONST_STRING, s));
                } else if (ldc.cst instanceof Type t && t.getSort() == Type.OBJECT) {
                    String dot = t.getClassName();
                    if (isAllowedBridgeTargetClass(dot)) {
                        stack.push(new StackVal(ValKind.ALLOWED_CLASS, dot));
                    } else {
                        stack.push(StackVal.OTHER);
                    }
                } else {
                    stack.push(StackVal.OTHER);
                }
                continue;
            }
            if (insn instanceof VarInsnNode vi) {
                if (op == Opcodes.ALOAD) {
                    StackVal known = singleAssignAllowedClass.get(vi.var);
                    stack.push(known != null ? known : StackVal.OTHER);
                } else if (op == Opcodes.ASTORE) {
                    StackVal top = popSafe(stack);
                    if (vi.var >= paramSlots
                            && storeCounts.getOrDefault(vi.var, 0) == 1
                            && top.kind == ValKind.ALLOWED_CLASS) {
                        singleAssignAllowedClass.put(vi.var, top);
                    }
                } else if (isLoadOpcode(op)) {
                    stack.push(StackVal.OTHER);
                } else if (isStoreOpcode(op)) {
                    popSafe(stack);
                }
                continue;
            }
            if (insn instanceof MethodInsnNode mi) {
                String owner = normalizeOwner(mi.owner);
                String memberRef = owner + "#" + mi.name;
                int argCount = Type.getArgumentTypes(mi.desc).length;
                boolean hasReceiver = op != Opcodes.INVOKESTATIC;
                List<StackVal> args = new ArrayList<>(argCount);
                for (int i = 0; i < argCount; i++) {
                    args.add(0, popSafe(stack));
                }
                if (hasReceiver) {
                    popSafe(stack);
                }
                StackVal retVal = StackVal.OTHER;
                if (bridgeMemberSet.contains(memberRef)) {
                    if ("java/lang/invoke/MethodHandles#publicLookup".equals(memberRef)
                            && "()Ljava/lang/invoke/MethodHandles$Lookup;".equals(mi.desc)) {
                        exempt.add(mi);
                    } else if ("java/lang/Class#forName".equals(memberRef)
                            && "(Ljava/lang/String;)Ljava/lang/Class;".equals(mi.desc)
                            && args.size() == 1
                            && args.get(0).kind == ValKind.CONST_STRING
                            && isAllowedBridgeTargetClass(args.get(0).text)) {
                        exempt.add(mi);
                        retVal = new StackVal(ValKind.ALLOWED_CLASS, args.get(0).text);
                    } else if (("java/lang/invoke/MethodHandles$Lookup#findVirtual".equals(memberRef)
                            || "java/lang/invoke/MethodHandles$Lookup#findStatic".equals(memberRef))
                            && "(Ljava/lang/Class;Ljava/lang/String;Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/MethodHandle;".equals(mi.desc)
                            && args.size() == 3
                            && args.get(0).kind == ValKind.ALLOWED_CLASS
                            && args.get(1).kind == ValKind.CONST_STRING
                            && isValidMemberName(args.get(1).text)) {
                        exempt.add(mi);
                    } else if ("java/lang/invoke/MethodHandles$Lookup#findConstructor".equals(memberRef)
                            && "(Ljava/lang/Class;Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/MethodHandle;".equals(mi.desc)
                            && args.size() == 2
                            && args.get(0).kind == ValKind.ALLOWED_CLASS) {
                        exempt.add(mi);
                    }
                }
                if (Type.getReturnType(mi.desc).getSort() != Type.VOID) {
                    stack.push(retVal);
                }
                continue;
            }
            if (insn instanceof FieldInsnNode fi) {
                switch (op) {
                    case Opcodes.GETSTATIC -> stack.push(StackVal.OTHER);
                    case Opcodes.PUTSTATIC -> popSafe(stack);
                    case Opcodes.GETFIELD -> {
                        popSafe(stack);
                        stack.push(StackVal.OTHER);
                    }
                    case Opcodes.PUTFIELD -> {
                        popSafe(stack);
                        popSafe(stack);
                    }
                    default -> stack.clear();
                }
                continue;
            }
            if (insn instanceof InvokeDynamicInsnNode indy) {
                int argCount = Type.getArgumentTypes(indy.desc).length;
                for (int i = 0; i < argCount; i++) {
                    popSafe(stack);
                }
                if (Type.getReturnType(indy.desc).getSort() != Type.VOID) {
                    stack.push(StackVal.OTHER);
                }
                continue;
            }
            if (insn instanceof TypeInsnNode) {
                if (op == Opcodes.NEW) {
                    stack.push(StackVal.OTHER);
                } else {
                    popSafe(stack);
                    stack.push(StackVal.OTHER);
                }
                continue;
            }
            if (insn instanceof MultiANewArrayInsnNode ma) {
                for (int i = 0; i < ma.dims; i++) {
                    popSafe(stack);
                }
                stack.push(StackVal.OTHER);
                continue;
            }
            if (insn instanceof IntInsnNode) {
                if (op == Opcodes.BIPUSH || op == Opcodes.SIPUSH) {
                    stack.push(StackVal.OTHER);
                } else {
                    // NEWARRAY pops count, pushes array
                    popSafe(stack);
                    stack.push(StackVal.OTHER);
                }
                continue;
            }
            if (insn instanceof InsnNode) {
                simulateSimpleInsn(op, stack);
                continue;
            }
            if (!(insn instanceof IincInsnNode)) {
                stack.clear();
            }
        }
        return exempt;
    }

    private static void simulateSimpleInsn(int op, Deque<StackVal> stack) {
        if (op == Opcodes.NOP) {
            return;
        }
        if (op >= Opcodes.ACONST_NULL && op <= Opcodes.DCONST_1) {
            stack.push(StackVal.OTHER);
            return;
        }
        if (op >= Opcodes.IALOAD && op <= Opcodes.SALOAD) {
            popSafe(stack);
            popSafe(stack);
            stack.push(StackVal.OTHER);
            return;
        }
        if (op >= Opcodes.IASTORE && op <= Opcodes.SASTORE) {
            popSafe(stack);
            popSafe(stack);
            popSafe(stack);
            return;
        }
        switch (op) {
            case Opcodes.POP -> popSafe(stack);
            case Opcodes.DUP -> {
                StackVal v = popSafe(stack);
                stack.push(v);
                stack.push(v);
            }
            case Opcodes.SWAP -> {
                StackVal a = popSafe(stack);
                StackVal b = popSafe(stack);
                stack.push(a);
                stack.push(b);
            }
            case Opcodes.ARRAYLENGTH, Opcodes.INEG, Opcodes.LNEG, Opcodes.FNEG, Opcodes.DNEG,
                    Opcodes.I2L, Opcodes.I2F, Opcodes.I2D, Opcodes.L2I, Opcodes.L2F, Opcodes.L2D,
                    Opcodes.F2I, Opcodes.F2L, Opcodes.F2D, Opcodes.D2I, Opcodes.D2L, Opcodes.D2F,
                    Opcodes.I2B, Opcodes.I2C, Opcodes.I2S -> {
                popSafe(stack);
                stack.push(StackVal.OTHER);
            }
            case Opcodes.IRETURN, Opcodes.LRETURN, Opcodes.FRETURN, Opcodes.DRETURN,
                    Opcodes.ARETURN, Opcodes.RETURN, Opcodes.ATHROW -> stack.clear();
            default -> {
                if ((op >= Opcodes.IADD && op <= Opcodes.LXOR)
                        || (op >= Opcodes.LCMP && op <= Opcodes.DCMPG)) {
                    popSafe(stack);
                    popSafe(stack);
                    stack.push(StackVal.OTHER);
                } else {
                    stack.clear();
                }
            }
        }
    }

    private static StackVal popSafe(Deque<StackVal> stack) {
        return stack.isEmpty() ? StackVal.OTHER : stack.pop();
    }

    private static boolean isLoadOpcode(int op) {
        return op >= Opcodes.ILOAD && op <= Opcodes.ALOAD;
    }

    private static boolean isStoreOpcode(int op) {
        return op >= Opcodes.ISTORE && op <= Opcodes.ASTORE;
    }

    private boolean isInBridgePackage(String internalClassName) {
        if (rules.bridgeException == null || rules.bridgeException.packages == null) {
            return false;
        }
        return matchesAnyPrefix(internalClassName, rules.bridgeException.packages);
    }

    private boolean isAllowedBridgeTargetClass(String dotClassName) {
        if (dotClassName == null || dotClassName.isEmpty()) {
            return false;
        }
        if (rules.bridgeException == null || rules.bridgeException.constantTargetPrefixes == null) {
            return false;
        }
        if (matchesForbiddenString(dotClassName)) {
            return false;
        }
        for (String prefix : rules.bridgeException.constantTargetPrefixes) {
            if (dotClassName.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private boolean isValidMemberName(String name) {
        return name != null && MEMBER_NAME_RE.matcher(name).matches() && !matchesForbiddenString(name);
    }

    private void checkConstant(String className, String method, Object cst, Set<Violation> out) {
        if (cst instanceof String s) {
            checkStringConstant(className, method, s, out);
        } else if (cst instanceof Type t) {
            checkType(className, method, t, out);
        } else if (cst instanceof Handle h) {
            String owner = normalizeOwner(h.getOwner());
            checkOwner(className, method, owner, owner + "#" + h.getName(), out);
            checkMember(className, method, owner, h.getName(), out);
            if (checkAllReferencedTypes() && h.getDesc() != null) {
                checkDescriptorOwners(className, method, Type.getType(h.getDesc()),
                        owner + "#" + h.getName() + h.getDesc(), out);
            }
        } else if (cst instanceof ConstantDynamic cd) {
            if (cd.getBootstrapMethod() != null) {
                String bsmOwner = normalizeOwner(cd.getBootstrapMethod().getOwner());
                if (!allowedBootstrapSet.contains(bsmOwner)) {
                    out.add(new Violation(className, method, bsmOwner + "#" + cd.getBootstrapMethod().getName(),
                            "disallowed_bootstrap"));
                }
            }
            if (checkAllReferencedTypes() && cd.getDescriptor() != null) {
                checkDescriptorOwners(className, method, Type.getType(cd.getDescriptor()),
                        cd.getName() + ":" + cd.getDescriptor(), out);
            }
            for (int i = 0; i < cd.getBootstrapMethodArgumentCount(); i++) {
                checkConstant(className, method, cd.getBootstrapMethodArgument(i), out);
            }
        }
    }

    private static Set<Violation> foundOrOut(Set<Violation> out) {
        return out;
    }

    private void checkStaticFieldMutability(String className, FieldNode fn, Set<Violation> out) {
        if ((fn.access & Opcodes.ACC_FINAL) == 0) {
            out.add(new Violation(className, "<field>:" + fn.name, className + "#" + fn.name + ":" + fn.desc,
                    "forbidden_mutable_static_field"));
            return;
        }
        if (fn.desc == null) {
            return;
        }
        if (fn.desc.startsWith("[")) {
            out.add(new Violation(className, "<field>:" + fn.name, className + "#" + fn.name + ":" + fn.desc,
                    "forbidden_mutable_static_container"));
            return;
        }
        Type t = Type.getType(fn.desc);
        if (t.getSort() == Type.OBJECT && !IMMUTABLE_STATIC_TYPES.contains(t.getInternalName())) {
            out.add(new Violation(className, "<field>:" + fn.name, className + "#" + fn.name + ":" + fn.desc,
                    "forbidden_mutable_static_container"));
        }
    }

    private void checkDescriptorOwners(String className, String method, Type t, String reference, Set<Violation> out) {
        if (t == null) return;
        switch (t.getSort()) {
            case Type.OBJECT -> checkOwner(className, method, t.getInternalName(), reference, out);
            case Type.ARRAY -> checkDescriptorOwners(className, method, t.getElementType(), reference, out);
            case Type.METHOD -> {
                checkDescriptorOwners(className, method, t.getReturnType(), reference, out);
                for (Type arg : t.getArgumentTypes()) {
                    checkDescriptorOwners(className, method, arg, reference, out);
                }
            }
            default -> {
            }
        }
    }

    private void checkType(String className, String method, Type t, Set<Violation> out) {
        if (t == null) return;
        switch (t.getSort()) {
            case Type.OBJECT -> {
                String owner = t.getInternalName();
                checkOwner(className, method, owner, owner, out);
            }
            case Type.ARRAY -> checkType(className, method, t.getElementType(), out);
            case Type.METHOD -> {
                checkType(className, method, t.getReturnType(), out);
                for (Type arg : t.getArgumentTypes()) {
                    checkType(className, method, arg, out);
                }
            }
            default -> {
            }
        }
    }

    private void checkOwner(String className, String method, String owner, String reference, Set<Violation> out) {
        if (owner == null || owner.isEmpty()) {
            return;
        }
        if (exemptOwners.contains(owner)) {
            return;
        }
        if (rules.forbiddenOwners != null) {
            for (String pat : rules.forbiddenOwners) {
                if (matchesPattern(owner, pat)) {
                    out.add(new Violation(className, method, reference, "forbidden_owner:" + pat));
                    return;
                }
            }
        }
        if (hasAllowedOwnerPrefixes() && !matchesAnyPrefix(owner, rules.allowedOwnerPrefixes)) {
            out.add(new Violation(className, method, reference, "disallowed_owner:" + owner));
        }
    }

    private void checkMember(String className, String method, String owner, String member, Set<Violation> out) {
        if (owner == null || member == null || rules.forbiddenMembers == null) {
            return;
        }
        for (String pat : rules.forbiddenMembers) {
            int hash = pat.indexOf('#');
            if (hash <= 0) continue;
            String ownerPat = pat.substring(0, hash);
            String memberPat = pat.substring(hash + 1);
            if (matchesPattern(owner, ownerPat) && matchesPattern(member, memberPat)) {
                out.add(new Violation(className, method, owner + "#" + member, "forbidden_member:" + pat));
                return;
            }
        }
    }

    private void checkStringConstant(String className, String method, String value, Set<Violation> out) {
        if (value == null || value.isEmpty() || rules.forbiddenStringConstants == null) {
            return;
        }
        String lower = value.toLowerCase(Locale.ROOT);
        for (String bad : rules.forbiddenStringConstants) {
            if (lower.contains(bad.toLowerCase(Locale.ROOT))) {
                out.add(new Violation(className, method, value, "forbidden_string:" + bad));
                return;
            }
        }
    }

    private boolean matchesForbiddenString(String value) {
        if (value == null || rules.forbiddenStringConstants == null) {
            return false;
        }
        String lower = value.toLowerCase(Locale.ROOT);
        for (String bad : rules.forbiddenStringConstants) {
            if (lower.contains(bad.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesAnyPrefix(String value, List<String> prefixes) {
        if (value == null || prefixes == null) {
            return false;
        }
        for (String pfx : prefixes) {
            if (value.startsWith(pfx)) {
                return true;
            }
        }
        return false;
    }

    static boolean matchesPattern(String value, String pattern) {
        if (value == null || pattern == null) {
            return false;
        }
        if (pattern.endsWith("*")) {
            return value.startsWith(pattern.substring(0, pattern.length() - 1));
        }
        if (pattern.endsWith("/")) {
            return value.startsWith(pattern);
        }
        return value.equals(pattern);
    }

    private static String normalizeOwner(String rawOwner) {
        if (rawOwner == null || rawOwner.isEmpty()) {
            return "";
        }
        if (rawOwner.startsWith("[")) {
            Type elem = Type.getType(rawOwner).getElementType();
            return elem.getSort() == Type.OBJECT ? elem.getInternalName() : "";
        }
        return rawOwner;
    }
}
