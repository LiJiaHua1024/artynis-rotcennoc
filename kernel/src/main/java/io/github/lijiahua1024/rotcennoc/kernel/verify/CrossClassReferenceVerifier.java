package io.github.lijiahua1024.rotcennoc.kernel.verify;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.lijiahua1024.rotcennoc.kernel.KernelConfig;
import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchEngine;
import io.github.lijiahua1024.rotcennoc.kernel.patch.PatchManifest;
import io.github.lijiahua1024.rotcennoc.kernel.remap.SrgToIntermediaryMapper;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.impl.FabricLoaderImpl;
import net.fabricmc.loader.impl.launch.FabricLauncher;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Task 05 Criterion 2 verifier:
 * Scans ALL pre-Mixin vanilla classes (patched + unpatched on the active side), all 8 Forge-added MC
 * classes, and all remapped Forge universal API classes for every cross-class type, method, field,
 * and InvokeDynamic handle reference, verifying both existence (full superclass/interface resolution)
 * and JVM accessibility (JVMS §5.4.4 + JEP 181 Nestmates) via pure bytecode without triggering <clinit>.
 */
public final class CrossClassReferenceVerifier {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-crossref-verify");

    private static final Set<String> METHOD_HANDLE_POLY_NAMES = Set.of("invoke", "invokeExact");
    private static final Set<String> VAR_HANDLE_POLY_NAMES = Set.of(
            "get", "set", "getVolatile", "setVolatile", "getOpaque", "setOpaque", "getAcquire", "setRelease",
            "compareAndSet", "compareAndExchange", "compareAndExchangeAcquire", "compareAndExchangeRelease",
            "weakCompareAndSetPlain", "weakCompareAndSet", "weakCompareAndSetAcquire", "weakCompareAndSetRelease",
            "getAndSet", "getAndSetAcquire", "getAndSetRelease", "getAndAdd", "getAndAddAcquire", "getAndAddRelease",
            "getAndBitwiseOr", "getAndBitwiseOrAcquire", "getAndBitwiseOrRelease",
            "getAndBitwiseAnd", "getAndBitwiseAndAcquire", "getAndBitwiseAndRelease",
            "getAndBitwiseXor", "getAndBitwiseXorAcquire", "getAndBitwiseXorRelease"
    );

    public record Issue(
            String sourceGroup,
            String kind,
            String callerClass,
            String callerMethod,
            String targetKey,
            String detail
    ) {}

    public record Report(
            int patchedVanillaScanned,
            int unpatchedVanillaScanned,
            int addedMcScanned,
            int forgeUniversalScanned,
            List<String> postMixinPatchTargets,
            long totalRefsChecked,
            List<Issue> issues
    ) {}

    public static Report verify(
            PatchEngine engine,
            Map<String, byte[]> patchedByDot,
            FabricLauncher launcher,
            Path remappedForgeUniversalJar,
            Path remappedAddedMcJar,
            Path jsonOut,
            Path txtOut
    ) throws IOException {
        long t0 = System.currentTimeMillis();
        Map<String, byte[]> addedMcBytes = loadJarClasses(remappedAddedMcJar);
        Map<String, byte[]> forgeUnivBytes = loadJarClasses(remappedForgeUniversalJar);

        // Apply Fabric's ClassTweaker (AccessWideners) first and then Mixin bytecode for targets of our
        // hand-written patches/ Mixin config, mirroring KnotClassDelegate (GameTransformer -> ClassTweaker -> Mixin).
        Map<String, byte[]> effectivePatchedByDot = new HashMap<>(patchedByDot.size());
        for (Map.Entry<String, byte[]> e : patchedByDot.entrySet()) {
            effectivePatchedByDot.put(e.getKey(), applyClassTweakerIfNeeded(e.getKey().replace('.', '/'), e.getValue()));
        }
        List<String> appliedPostMixinTargets = new ArrayList<>();
        Set<String> patchMixinTargets = discoverPatchMixinTargetInternals(launcher.getTargetClassLoader());
        if (!patchMixinTargets.isEmpty()) {
            Object activeTransformer = MixinEnvironment.getCurrentEnvironment().getActiveTransformer();
            if (!(activeTransformer instanceof IMixinTransformer mixinTransformer)) {
                throw new IllegalStateException("Active Mixin transformer unavailable during CrossClassReferenceVerifier: " + activeTransformer);
            }
            for (String targetInter : patchMixinTargets) {
                String dot = targetInter.replace('/', '.');
                byte[] preMixin = effectivePatchedByDot.get(dot);
                if (preMixin == null) {
                    preMixin = launcher.getClassByteArray(dot, true);
                }
                if (preMixin == null) continue;
                byte[] postMixin = mixinTransformer.transformClassBytes(dot, dot, preMixin);
                if (postMixin == null) {
                    throw new IllegalStateException("Mixin transformer returned null bytecode for " + dot);
                }
                effectivePatchedByDot.put(dot, postMixin);
                appliedPostMixinTargets.add(targetInter);
            }
        }
        if (!appliedPostMixinTargets.isEmpty()) {
            LOGGER.info("Loaded post-Mixin bytecode for {} hand-written patch target(s): {}",
                    appliedPostMixinTargets.size(), appliedPostMixinTargets);
        }

        Resolver resolver = new Resolver(effectivePatchedByDot, addedMcBytes, forgeUnivBytes, launcher, launcher.getTargetClassLoader());

        // Collect all vanilla classes present on this side
        SrgToIntermediaryMapper mapper = engine.mapper();
        PatchManifest manifest = engine.manifest();
        TreeSet<String> allVanillaInter = new TreeSet<>();
        for (String dot : effectivePatchedByDot.keySet()) {
            String internal = dot.replace('.', '/');
            if (isVanillaPrefix(internal)) allVanillaInter.add(internal);
        }
        Path[] srgJars = new Path[]{KernelConfig.vanillaSrgClientJar(), KernelConfig.vanillaSrgServerJar()};
        for (Path jar : srgJars) {
            if (jar == null || !Files.exists(jar)) continue;
            try (ZipFile zf = new ZipFile(jar.toFile())) {
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    ZipEntry ze = en.nextElement();
                    String name = ze.getName();
                    if (!name.endsWith(".class")) continue;
                    String moj = name.substring(0, name.length() - 6);
                    if (!isVanillaPrefix(moj)) continue;
                    String inter = mapper.mapClass(moj);
                    if (isVanillaPrefix(inter)) allVanillaInter.add(inter);
                }
            }
        }
        // Remove added MC classes from vanilla list so they are counted once under added_mc
        for (PatchManifest.AddedClassEntry ac : manifest.addedClasses()) {
            allVanillaInter.remove(ac.inter());
        }

        List<Issue> issues = new ArrayList<>();
        long[] refsChecked = new long[1];
        int patchedScanned = 0;
        int unpatchedScanned = 0;
        int addedScanned = 0;
        int forgeScanned = 0;

        for (String inter : allVanillaInter) {
            String dot = inter.replace('/', '.');
            byte[] patched = effectivePatchedByDot.get(dot);
            if (patched != null) {
                scanClassBytes(patched, "patched_vanilla", resolver, issues, refsChecked);
                patchedScanned++;
            } else {
                byte[] vanilla = launcher.getClassByteArray(dot, false);
                if (vanilla != null) {
                    scanClassBytes(applyClassTweakerIfNeeded(inter, vanilla), "unpatched_vanilla", resolver, issues, refsChecked);
                    unpatchedScanned++;
                }
            }
        }

        for (Map.Entry<String, byte[]> e : new TreeMap<>(addedMcBytes).entrySet()) {
            scanClassBytes(e.getValue(), "added_mc", resolver, issues, refsChecked);
            addedScanned++;
        }

        for (Map.Entry<String, byte[]> e : new TreeMap<>(forgeUnivBytes).entrySet()) {
            scanClassBytes(e.getValue(), "forge_universal", resolver, issues, refsChecked);
            forgeScanned++;
        }

        long elapsed = System.currentTimeMillis() - t0;
        Report report = new Report(patchedScanned, unpatchedScanned, addedScanned, forgeScanned,
                List.copyOf(appliedPostMixinTargets), refsChecked[0], issues);
        writeReports(report, elapsed, jsonOut, txtOut);
        LOGGER.info("CrossClassReferenceVerifier finished in {}ms: scanned(patched={}, unpatched={}, added={}, forge={}, postMixinTargets={}), refs={}, issues={}",
                elapsed, patchedScanned, unpatchedScanned, addedScanned, forgeScanned, appliedPostMixinTargets.size(), refsChecked[0], issues.size());
        return report;
    }

    private static byte[] applyClassTweakerIfNeeded(String internalName, byte[] bytes) {
        if (bytes == null) return null;
        var classTweaker = FabricLoaderImpl.INSTANCE.getClassTweaker();
        if (classTweaker == null || !classTweaker.getTargets().contains(internalName)) {
            return bytes;
        }
        ClassReader cr = new ClassReader(bytes);
        ClassWriter cw = new ClassWriter(cr, 0);
        ClassVisitor cv = classTweaker.createClassVisitor(FabricLoaderImpl.ASM_VERSION, cw, null);
        cr.accept(cv, 0);
        return cw.toByteArray();
    }

    private static Set<String> discoverPatchMixinTargetInternals(ClassLoader cl) throws IOException {
        TreeSet<String> targets = new TreeSet<>();
        if (cl == null) return targets;
        try (InputStream is = cl.getResourceAsStream("artynis_rotcennoc_patches.mixins.json")) {
            if (is == null) return targets;
            JsonObject cfg = JsonParser.parseString(new String(is.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            String pkg = cfg.has("package") ? cfg.get("package").getAsString() : "";
            String pkgPrefix = pkg.isEmpty() ? "" : pkg.replace('.', '/') + "/";
            List<String> mixinEntries = new ArrayList<>();
            collectJsonStrings(cfg.getAsJsonArray("mixins"), mixinEntries);
            EnvType env = FabricLoader.getInstance().getEnvironmentType();
            if (env == EnvType.CLIENT) {
                collectJsonStrings(cfg.getAsJsonArray("client"), mixinEntries);
            } else {
                collectJsonStrings(cfg.getAsJsonArray("server"), mixinEntries);
            }
            for (String entry : mixinEntries) {
                String res = pkgPrefix + entry.replace('.', '/') + ".class";
                try (InputStream mis = cl.getResourceAsStream(res)) {
                    if (mis == null) {
                        throw new IllegalStateException("Declared patches mixin class missing on classpath: " + res);
                    }
                    ClassReader cr = new ClassReader(mis.readAllBytes());
                    cr.accept(new ClassVisitor(Opcodes.ASM9) {
                        @Override
                        public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                            if (!"Lorg/spongepowered/asm/mixin/Mixin;".equals(descriptor)) return null;
                            return new AnnotationVisitor(Opcodes.ASM9) {
                                @Override
                                public AnnotationVisitor visitArray(String name) {
                                    if ("value".equals(name)) {
                                        return new AnnotationVisitor(Opcodes.ASM9) {
                                            @Override
                                            public void visit(String n, Object value) {
                                                if (value instanceof Type t) {
                                                    targets.add(t.getInternalName());
                                                }
                                            }
                                        };
                                    }
                                    if ("targets".equals(name)) {
                                        return new AnnotationVisitor(Opcodes.ASM9) {
                                            @Override
                                            public void visit(String n, Object value) {
                                                if (value instanceof String s && !s.isBlank()) {
                                                    targets.add(s.replace('.', '/'));
                                                }
                                            }
                                        };
                                    }
                                    return null;
                                }
                            };
                        }
                    }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                }
            }
        }
        return targets;
    }

    private static void collectJsonStrings(JsonArray arr, List<String> out) {
        if (arr == null) return;
        for (JsonElement el : arr) {
            if (el.isJsonPrimitive()) out.add(el.getAsString());
        }
    }

    private static void scanClassBytes(
            byte[] bytes, String sourceGroup, Resolver resolver, List<Issue> issues, long[] refsChecked
    ) {
        ClassNode cn = new ClassNode();
        new ClassReader(bytes).accept(cn, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        ClassMeta caller = resolver.metaFromNode(cn);

        if (cn.superName != null) {
            refsChecked[0]++;
            checkClassAccessible(caller, "<class>", cn.superName, sourceGroup, resolver, issues);
        }
        if (cn.interfaces != null) {
            for (String iface : cn.interfaces) {
                refsChecked[0]++;
                checkClassAccessible(caller, "<class>", iface, sourceGroup, resolver, issues);
            }
        }

        for (MethodNode mn : cn.methods) {
            if (mn.instructions == null || mn.instructions.size() == 0) continue;
            String callerMethod = mn.name + mn.desc;
            for (AbstractInsnNode insn = mn.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof TypeInsnNode ti) {
                    String internal = extractObjectInternal(ti.desc);
                    if (internal != null) {
                        refsChecked[0]++;
                        checkClassAccessible(caller, callerMethod, internal, sourceGroup, resolver, issues);
                    }
                } else if (insn instanceof FieldInsnNode fi) {
                    refsChecked[0]++;
                    boolean isStatic = fi.getOpcode() == Opcodes.GETSTATIC || fi.getOpcode() == Opcodes.PUTSTATIC;
                    checkFieldRef(caller, callerMethod, fi.owner, fi.name, fi.desc, isStatic, sourceGroup, resolver, issues);
                } else if (insn instanceof MethodInsnNode mi) {
                    refsChecked[0]++;
                    checkMethodRef(caller, callerMethod, mi.owner, mi.name, mi.desc, mi.getOpcode(), sourceGroup, resolver, issues);
                } else if (insn instanceof InvokeDynamicInsnNode indy) {
                    if (indy.bsm != null) {
                        refsChecked[0]++;
                        checkHandleRef(caller, callerMethod, indy.bsm, sourceGroup, resolver, issues);
                    }
                    if (indy.bsmArgs != null) {
                        for (Object arg : indy.bsmArgs) {
                            if (arg instanceof Handle h) {
                                refsChecked[0]++;
                                checkHandleRef(caller, callerMethod, h, sourceGroup, resolver, issues);
                            }
                        }
                    }
                }
            }
        }
    }

    private static void checkHandleRef(
            ClassMeta caller, String callerMethod, Handle h, String sourceGroup, Resolver resolver, List<Issue> issues
    ) {
        switch (h.getTag()) {
            case Opcodes.H_GETFIELD, Opcodes.H_PUTFIELD ->
                    checkFieldRef(caller, callerMethod, h.getOwner(), h.getName(), h.getDesc(), false, sourceGroup, resolver, issues);
            case Opcodes.H_GETSTATIC, Opcodes.H_PUTSTATIC ->
                    checkFieldRef(caller, callerMethod, h.getOwner(), h.getName(), h.getDesc(), true, sourceGroup, resolver, issues);
            case Opcodes.H_INVOKEVIRTUAL ->
                    checkMethodRef(caller, callerMethod, h.getOwner(), h.getName(), h.getDesc(), Opcodes.INVOKEVIRTUAL, sourceGroup, resolver, issues);
            case Opcodes.H_INVOKESTATIC ->
                    checkMethodRef(caller, callerMethod, h.getOwner(), h.getName(), h.getDesc(), Opcodes.INVOKESTATIC, sourceGroup, resolver, issues);
            case Opcodes.H_INVOKESPECIAL, Opcodes.H_NEWINVOKESPECIAL ->
                    checkMethodRef(caller, callerMethod, h.getOwner(), h.getName(), h.getDesc(), Opcodes.INVOKESPECIAL, sourceGroup, resolver, issues);
            case Opcodes.H_INVOKEINTERFACE ->
                    checkMethodRef(caller, callerMethod, h.getOwner(), h.getName(), h.getDesc(), Opcodes.INVOKEINTERFACE, sourceGroup, resolver, issues);
            default -> {}
        }
    }

    private static ClassMeta checkClassAccessible(
            ClassMeta caller, String callerMethod, String targetInternal,
            String sourceGroup, Resolver resolver, List<Issue> issues
    ) {
        ClassMeta target = resolver.getMeta(targetInternal);
        if (target == null) {
            issues.add(new Issue(sourceGroup, "MISSING_CLASS", caller.name, callerMethod, targetInternal, "Class not found on classpath"));
            return null;
        }
        if (!isClassAccessible(caller, target, resolver)) {
            issues.add(new Issue(sourceGroup, "INACCESSIBLE_CLASS", caller.name, callerMethod, targetInternal,
                    "Target class access=0x" + Integer.toHexString(target.access) + " not accessible from " + caller.name));
        }
        return target;
    }

    private static void checkFieldRef(
            ClassMeta caller, String callerMethod, String owner, String name, String desc,
            boolean isStatic, String sourceGroup, Resolver resolver, List<Issue> issues
    ) {
        ClassMeta ownerMeta = checkClassAccessible(caller, callerMethod, owner, sourceGroup, resolver, issues);
        if (ownerMeta == null) return;
        MemberHit hit = resolver.resolveField(ownerMeta, name, desc);
        String targetKey = owner + "." + name + ":" + desc;
        if (hit == null) {
            issues.add(new Issue(sourceGroup, "MISSING_FIELD", caller.name, callerMethod, targetKey,
                    "Field not found in hierarchy of " + owner));
            return;
        }
        boolean targetStatic = (hit.access & Opcodes.ACC_STATIC) != 0;
        if (isStatic != targetStatic) {
            issues.add(new Issue(sourceGroup, "STATIC_MISMATCH", caller.name, callerMethod, targetKey,
                    "Instruction static=" + isStatic + " but field in " + hit.declaringClass.name + " static=" + targetStatic));
            return;
        }
        if (!isMemberAccessible(caller, hit.declaringClass, ownerMeta, hit.access, resolver)) {
            issues.add(new Issue(sourceGroup, "INACCESSIBLE_FIELD", caller.name, callerMethod, targetKey,
                    "Declared in " + hit.declaringClass.name + " access=0x" + Integer.toHexString(hit.access) + " from " + caller.name));
        }
    }

    private static void checkMethodRef(
            ClassMeta caller, String callerMethod, String owner, String name, String desc,
            int opcode, String sourceGroup, Resolver resolver, List<Issue> issues
    ) {
        if (owner.startsWith("[")) {
            // Array receiver: clone() is public on arrays; all other methods resolve on java/lang/Object
            if ("clone".equals(name) && "()Ljava/lang/Object;".equals(desc)) return;
            owner = "java/lang/Object";
        }
        ClassMeta ownerMeta = checkClassAccessible(caller, callerMethod, owner, sourceGroup, resolver, issues);
        if (ownerMeta == null) return;

        // Polymorphic signature methods on MethodHandle / VarHandle
        if ("java/lang/invoke/MethodHandle".equals(owner) && METHOD_HANDLE_POLY_NAMES.contains(name)) return;
        if ("java/lang/invoke/VarHandle".equals(owner) && VAR_HANDLE_POLY_NAMES.contains(name)) return;

        String targetKey = owner + "#" + name + desc;
        MemberHit hit = "<init>".equals(name)
                ? resolver.resolveDirectMethod(ownerMeta, name, desc)
                : resolver.resolveMethod(ownerMeta, name, desc, opcode == Opcodes.INVOKEINTERFACE);
        if (hit == null) {
            issues.add(new Issue(sourceGroup, "MISSING_METHOD", caller.name, callerMethod, targetKey,
                    "Method not found in hierarchy of " + owner + " (opcode=" + opcode + ")"));
            return;
        }
        boolean isStatic = opcode == Opcodes.INVOKESTATIC;
        boolean targetStatic = (hit.access & Opcodes.ACC_STATIC) != 0;
        if (isStatic != targetStatic) {
            issues.add(new Issue(sourceGroup, "STATIC_MISMATCH", caller.name, callerMethod, targetKey,
                    "Instruction static=" + isStatic + " but method in " + hit.declaringClass.name + " static=" + targetStatic));
            return;
        }
        if (!isMemberAccessible(caller, hit.declaringClass, ownerMeta, hit.access, resolver)) {
            issues.add(new Issue(sourceGroup, "INACCESSIBLE_METHOD", caller.name, callerMethod, targetKey,
                    "Declared in " + hit.declaringClass.name + " access=0x" + Integer.toHexString(hit.access) + " from " + caller.name));
        }
    }

    private static boolean isClassAccessible(ClassMeta caller, ClassMeta target, Resolver resolver) {
        if ((target.access & Opcodes.ACC_PUBLIC) != 0) return true;
        if (caller.name.equals(target.name)) return true;
        if (packageOf(caller.name).equals(packageOf(target.name))) return true;
        // Inner class with protected/private inner access in same nest or subclass
        if (resolver.sameNest(caller, target)) return true;
        if ((target.access & Opcodes.ACC_PROTECTED) != 0 && target.outerClass != null) {
            return resolver.isSubclassOf(caller.name, target.outerClass);
        }
        // In JVM bytecode, top-level/inner non-public classes in bytecode access flags often have ACC_PUBLIC cleared
        // only when package-private; note protected inner classes have ACC_PUBLIC in classfile access_flags!
        return false;
    }

    private static boolean isMemberAccessible(
            ClassMeta caller, ClassMeta declaring, ClassMeta resolvedOwner, int access, Resolver resolver
    ) {
        if ((access & Opcodes.ACC_PUBLIC) != 0) return true;
        if (caller.name.equals(declaring.name)) return true;
        if (resolver.sameNest(caller, declaring)) return true;
        if ((access & Opcodes.ACC_PRIVATE) != 0) return false;
        if (packageOf(caller.name).equals(packageOf(declaring.name))) return true;
        if ((access & Opcodes.ACC_PROTECTED) != 0) {
            if (resolver.isSubclassOf(caller.name, declaring.name)) return true;
            // Enclosing/nested subclass access within same nest
            ClassMeta callerNest = resolver.getMeta(resolver.nestHostOf(caller));
            if (callerNest != null && resolver.isSubclassOf(callerNest.name, declaring.name)) return true;
        }
        return false;
    }

    private static String packageOf(String internalName) {
        int slash = internalName.lastIndexOf('/');
        return slash >= 0 ? internalName.substring(0, slash) : "";
    }

    private static String extractObjectInternal(String typeDesc) {
        if (typeDesc == null || typeDesc.isEmpty()) return null;
        if (typeDesc.startsWith("[")) {
            int i = 0;
            while (i < typeDesc.length() && typeDesc.charAt(i) == '[') i++;
            if (i < typeDesc.length() && typeDesc.charAt(i) == 'L' && typeDesc.endsWith(";")) {
                return typeDesc.substring(i + 1, typeDesc.length() - 1);
            }
            return null;
        }
        return typeDesc;
    }

    private static boolean isVanillaPrefix(String internal) {
        return internal.startsWith("net/minecraft/") || internal.startsWith("com/mojang/");
    }

    private static Map<String, byte[]> loadJarClasses(Path jarPath) throws IOException {
        Map<String, byte[]> map = new HashMap<>();
        if (jarPath == null || !Files.exists(jarPath)) return map;
        try (ZipFile zf = new ZipFile(jarPath.toFile())) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                String name = ze.getName();
                if (!name.endsWith(".class") || name.equals("module-info.class")) continue;
                String internal = name.substring(0, name.length() - 6);
                try (InputStream is = zf.getInputStream(ze)) {
                    map.put(internal, is.readAllBytes());
                }
            }
        }
        return map;
    }

    private static void writeReports(Report report, long elapsedMs, Path jsonOut, Path txtOut) throws IOException {
        // Group issues by (sourceGroup, kind, targetKey)
        record GroupKey(String sourceGroup, String kind, String targetKey) {}
        Map<GroupKey, List<Issue>> grouped = new LinkedHashMap<>();
        Map<String, Integer> byKind = new TreeMap<>();
        Map<String, Integer> byGroup = new TreeMap<>();
        for (Issue is : report.issues()) {
            byKind.merge(is.kind(), 1, Integer::sum);
            byGroup.merge(is.sourceGroup(), 1, Integer::sum);
            grouped.computeIfAbsent(new GroupKey(is.sourceGroup(), is.kind(), is.targetKey()), k -> new ArrayList<>()).add(is);
        }

        if (jsonOut != null) {
            Files.createDirectories(jsonOut.toAbsolutePath().getParent());
            JsonObject root = new JsonObject();
            root.addProperty("passed", report.issues().isEmpty());
            root.addProperty("elapsed_ms", elapsedMs);
            root.addProperty("patched_vanilla_scanned", report.patchedVanillaScanned());
            root.addProperty("unpatched_vanilla_scanned", report.unpatchedVanillaScanned());
            root.addProperty("added_mc_scanned", report.addedMcScanned());
            root.addProperty("forge_universal_scanned", report.forgeUniversalScanned());
            JsonArray pmArr = new JsonArray();
            report.postMixinPatchTargets().forEach(pmArr::add);
            root.add("post_mixin_patch_targets", pmArr);
            root.addProperty("total_refs_checked", report.totalRefsChecked());
            root.addProperty("total_issues", report.issues().size());
            root.addProperty("unique_issue_targets", grouped.size());

            JsonObject kindsObj = new JsonObject();
            byKind.forEach(kindsObj::addProperty);
            root.add("issues_by_kind", kindsObj);
            JsonObject groupsObj = new JsonObject();
            byGroup.forEach(groupsObj::addProperty);
            root.add("issues_by_source_group", groupsObj);

            JsonArray arr = new JsonArray();
            for (Map.Entry<GroupKey, List<Issue>> e : grouped.entrySet()) {
                GroupKey k = e.getKey();
                List<Issue> list = e.getValue();
                JsonObject o = new JsonObject();
                o.addProperty("source_group", k.sourceGroup());
                o.addProperty("kind", k.kind());
                o.addProperty("target", k.targetKey());
                o.addProperty("count", list.size());
                o.addProperty("detail", list.get(0).detail());
                JsonArray callers = new JsonArray();
                JsonObject callerCountsObj = new JsonObject();
                Map<String, Integer> callerCounts = new LinkedHashMap<>();
                for (Issue is : list) {
                    callerCounts.merge(is.callerClass() + "#" + is.callerMethod(), 1, Integer::sum);
                }
                callerCounts.forEach((c, cnt) -> {
                    callers.add(c);
                    callerCountsObj.addProperty(c, cnt);
                });
                o.add("callers", callers);
                o.add("caller_counts", callerCountsObj);
                JsonArray sampleCallers = new JsonArray();
                int sampleCount = 0;
                for (String c : callerCounts.keySet()) {
                    sampleCallers.add(c);
                    if (++sampleCount >= 10) break;
                }
                o.add("sample_callers", sampleCallers);
                arr.add(o);
            }
            root.add("grouped_issues", arr);
            Files.writeString(jsonOut, new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root), StandardCharsets.UTF_8);
        }

        if (txtOut != null) {
            Files.createDirectories(txtOut.toAbsolutePath().getParent());
            StringBuilder sb = new StringBuilder();
            sb.append("=== CRITERION 2: CROSS-CLASS REFERENCE & VISIBILITY CHECK ===\n");
            sb.append("elapsed_ms=").append(elapsedMs).append('\n');
            sb.append("patched_vanilla_scanned=").append(report.patchedVanillaScanned()).append('\n');
            sb.append("unpatched_vanilla_scanned=").append(report.unpatchedVanillaScanned()).append('\n');
            sb.append("added_mc_scanned=").append(report.addedMcScanned()).append('\n');
            sb.append("forge_universal_scanned=").append(report.forgeUniversalScanned()).append('\n');
            sb.append("post_mixin_patch_targets=").append(report.postMixinPatchTargets()).append('\n');
            sb.append("total_refs_checked=").append(report.totalRefsChecked()).append('\n');
            sb.append("total_issues=").append(report.issues().size()).append(" (unique_targets=").append(grouped.size()).append(")\n");
            sb.append("by_kind=").append(byKind).append('\n');
            sb.append("by_source_group=").append(byGroup).append("\n\n");
            for (Map.Entry<GroupKey, List<Issue>> e : grouped.entrySet()) {
                GroupKey k = e.getKey();
                List<Issue> list = e.getValue();
                sb.append("[").append(k.sourceGroup()).append("] ").append(k.kind()).append(" ")
                        .append(k.targetKey()).append(" (x").append(list.size()).append(") -- ")
                        .append(list.get(0).detail()).append('\n');
                int shown = 0;
                Set<String> seenC = new LinkedHashSet<>();
                for (Issue is : list) {
                    if (seenC.add(is.callerClass() + "#" + is.callerMethod())) {
                        sb.append("    caller: ").append(is.callerClass()).append('#').append(is.callerMethod()).append('\n');
                        if (++shown >= 5) break;
                    }
                }
            }
            Files.writeString(txtOut, sb.toString(), StandardCharsets.UTF_8);
        }
    }

    // ==================== PURE-BYTECODE CLASS & HIERARCHY RESOLVER ====================

    private record MemberHit(ClassMeta declaringClass, int access) {}

    private static final class ClassMeta {
        final String name;
        final String superName;
        final List<String> interfaces;
        final int access;
        final String nestHost;
        final String outerClass;
        final Map<String, Integer> fields;  // name:desc -> access
        final Map<String, Integer> methods; // name+desc -> access

        ClassMeta(String name, String superName, List<String> interfaces, int access,
                  String nestHost, String outerClass, Map<String, Integer> fields, Map<String, Integer> methods) {
            this.name = name;
            this.superName = superName;
            this.interfaces = interfaces;
            this.access = access;
            this.nestHost = nestHost;
            this.outerClass = outerClass;
            this.fields = fields;
            this.methods = methods;
        }
    }

    private static final class Resolver {
        private final Map<String, byte[]> patchedByDot;
        private final Map<String, byte[]> addedMcBytes;
        private final Map<String, byte[]> forgeUnivBytes;
        private final FabricLauncher launcher;
        private final ClassLoader cl;
        private final Map<String, Optional<ClassMeta>> cache = new HashMap<>();

        Resolver(Map<String, byte[]> patchedByDot, Map<String, byte[]> addedMcBytes,
                 Map<String, byte[]> forgeUnivBytes, FabricLauncher launcher, ClassLoader cl) {
            this.patchedByDot = patchedByDot;
            this.addedMcBytes = addedMcBytes;
            this.forgeUnivBytes = forgeUnivBytes;
            this.launcher = launcher;
            this.cl = cl;
        }

        ClassMeta metaFromNode(ClassNode cn) {
            return cache.computeIfAbsent(cn.name, k -> {
                Map<String, Integer> f = new HashMap<>();
                for (FieldNode fn : cn.fields) f.put(fn.name + ":" + fn.desc, fn.access);
                Map<String, Integer> m = new HashMap<>();
                for (MethodNode mn : cn.methods) m.put(mn.name + mn.desc, mn.access);
                List<String> ifaces = cn.interfaces != null ? List.copyOf(cn.interfaces) : List.of();
                String outer = cn.outerClass;
                if (outer == null && cn.innerClasses != null) {
                    for (InnerClassNode icn : cn.innerClasses) {
                        if (cn.name.equals(icn.name)) { outer = icn.outerName; break; }
                    }
                }
                return Optional.of(new ClassMeta(cn.name, cn.superName, ifaces, cn.access, cn.nestHostClass, outer, f, m));
            }).orElse(null);
        }

        ClassMeta getMeta(String internalName) {
            if (internalName == null) return null;
            return cache.computeIfAbsent(internalName, name -> {
                byte[] bytes = loadBytes(name);
                if (bytes == null) return Optional.empty();
                ClassReader cr = new ClassReader(bytes);
                Map<String, Integer> fields = new HashMap<>();
                Map<String, Integer> methods = new HashMap<>();
                String[] nestHost = new String[1];
                String[] outer = new String[1];
                cr.accept(new ClassVisitor(Opcodes.ASM9) {
                    @Override public void visitNestHost(String nh) { nestHost[0] = nh; }
                    @Override public void visitOuterClass(String owner, String n, String d) { outer[0] = owner; }
                    @Override public void visitInnerClass(String n, String o, String inner, int acc) {
                        if (name.equals(n) && outer[0] == null) outer[0] = o;
                    }
                    @Override public FieldVisitor visitField(int acc, String fn, String fd, String sig, Object val) {
                        fields.put(fn + ":" + fd, acc);
                        return null;
                    }
                    @Override public MethodVisitor visitMethod(int acc, String mn, String md, String sig, String[] ex) {
                        methods.put(mn + md, acc);
                        return null;
                    }
                }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                List<String> ifaces = cr.getInterfaces() != null ? Arrays.asList(cr.getInterfaces()) : List.of();
                return Optional.of(new ClassMeta(cr.getClassName(), cr.getSuperName(), ifaces, cr.getAccess(),
                        nestHost[0], outer[0], fields, methods));
            }).orElse(null);
        }

        private byte[] loadBytes(String internalName) {
            String dot = internalName.replace('/', '.');
            byte[] b = patchedByDot.get(dot);
            if (b != null) return b;
            b = addedMcBytes.get(internalName);
            if (b != null) return b;
            b = forgeUnivBytes.get(internalName);
            if (b != null) return b;
            try {
                b = launcher.getClassByteArray(dot, false);
                if (b != null) return applyClassTweakerIfNeeded(internalName, b);
            } catch (IOException e) {
                LOGGER.debug("Launcher getClassByteArray failed for {}: {}", dot, e.toString());
            }
            String res = internalName + ".class";
            if (cl != null) {
                try (InputStream is = cl.getResourceAsStream(res)) {
                    if (is != null) return applyClassTweakerIfNeeded(internalName, is.readAllBytes());
                } catch (IOException e) {
                    LOGGER.debug("Failed to load {} from classloader {}: {}", res, cl, e.toString());
                }
            }
            try (InputStream is = ClassLoader.getSystemResourceAsStream(res)) {
                if (is != null) return is.readAllBytes();
            } catch (IOException e) {
                LOGGER.debug("Failed to load {} from system classloader: {}", res, e.toString());
            }
            return null;
        }

        String nestHostOf(ClassMeta cm) {
            return cm.nestHost != null ? cm.nestHost : cm.name;
        }

        boolean sameNest(ClassMeta a, ClassMeta b) {
            return nestHostOf(a).equals(nestHostOf(b));
        }

        boolean isSubclassOf(String sub, String target) {
            if (sub.equals(target)) return true;
            if ("java/lang/Object".equals(target)) return true;
            Deque<String> q = new ArrayDeque<>();
            Set<String> seen = new HashSet<>();
            q.add(sub);
            while (!q.isEmpty()) {
                String cur = q.poll();
                if (!seen.add(cur)) continue;
                if (cur.equals(target)) return true;
                ClassMeta m = getMeta(cur);
                if (m == null) continue;
                if (m.superName != null) q.add(m.superName);
                q.addAll(m.interfaces);
            }
            return false;
        }

        MemberHit resolveDirectMethod(ClassMeta owner, String name, String desc) {
            Integer acc = owner.methods.get(name + desc);
            return acc != null ? new MemberHit(owner, acc) : null;
        }

        MemberHit resolveField(ClassMeta owner, String name, String desc) {
            String key = name + ":" + desc;
            return resolveFieldRec(owner, key, new HashSet<>());
        }

        private MemberHit resolveFieldRec(ClassMeta cur, String key, Set<String> seen) {
            if (cur == null || !seen.add(cur.name)) return null;
            Integer acc = cur.fields.get(key);
            if (acc != null) return new MemberHit(cur, acc);
            for (String iface : cur.interfaces) {
                MemberHit h = resolveFieldRec(getMeta(iface), key, seen);
                if (h != null) return h;
            }
            if (cur.superName != null) {
                return resolveFieldRec(getMeta(cur.superName), key, seen);
            }
            return null;
        }

        MemberHit resolveMethod(ClassMeta owner, String name, String desc, boolean isInterfaceCall) {
            String key = name + desc;
            // 1. Search class and superclass chain first (JVMS §5.4.3.3)
            ClassMeta cur = owner;
            Set<String> seen = new HashSet<>();
            Deque<String> ifaceQueue = new ArrayDeque<>();
            while (cur != null && seen.add(cur.name)) {
                Integer acc = cur.methods.get(key);
                if (acc != null) return new MemberHit(cur, acc);
                ifaceQueue.addAll(cur.interfaces);
                cur = cur.superName != null ? getMeta(cur.superName) : null;
            }
            // 2. Search all superinterfaces (BFS)
            Set<String> seenIf = new HashSet<>();
            while (!ifaceQueue.isEmpty()) {
                String ifName = ifaceQueue.poll();
                if (!seenIf.add(ifName)) continue;
                ClassMeta ifMeta = getMeta(ifName);
                if (ifMeta == null) continue;
                Integer acc = ifMeta.methods.get(key);
                if (acc != null) return new MemberHit(ifMeta, acc);
                ifaceQueue.addAll(ifMeta.interfaces);
            }
            // 3. For INVOKEINTERFACE, java/lang/Object public methods are implicitly valid
            if (isInterfaceCall) {
                ClassMeta obj = getMeta("java/lang/Object");
                if (obj != null) {
                    Integer acc = obj.methods.get(key);
                    if (acc != null) return new MemberHit(obj, acc);
                }
            }
            return null;
        }
    }
}
