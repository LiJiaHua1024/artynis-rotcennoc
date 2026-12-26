package io.github.lijiahua1024.rotcennoc.verifier.agent;

import io.github.lijiahua1024.rotcennoc.verifier.agent.boot.CoverageRuntime;

import java.lang.instrument.ClassDefinition;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryUsage;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Verifier Java agent attached to resident Forge 47.4.32 server processes.
 *
 * Uses only JDK + boot-layer ASM classes (no Gson) so it runs cleanly on AppClassLoader
 * alongside ModLauncher/JPMS without split packages or extra module exports.
 */
public final class VerifierAgent {
    private static volatile Instrumentation instrumentation;
    private static final ConcurrentHashMap<String, byte[]> ORIGINAL_BYTES = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, String> ORIGINAL_DIGESTS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Class<?>> LOADED_CLASSES = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, ClassLoader> LOADED_LOADERS = new ConcurrentHashMap<>();

    // Readback capture map used during JVMTI retransformClasses verification
    private static final ConcurrentHashMap<String, byte[]> READBACK_CAPTURE = new ConcurrentHashMap<>();
    private static volatile boolean readbackActive = false;

    // Coverage instrumentation toggle used during one-shot coverage profiling
    private static volatile Set<String> coverageTargets = Collections.emptySet();
    private static volatile boolean coverageTransformActive = false;

    // Cached ModLauncher ClassTransformer reflection handles
    private static volatile Object modLauncherClassTransformer;
    private static volatile Method modLauncherTransformMethod;

    private VerifierAgent() {
    }

    public static void premain(String agentArgs, Instrumentation inst) {
        instrumentation = inst;
        inst.addTransformer(new ClassFileTransformer() {
            @Override
            public byte[] transform(ClassLoader loader, String className, Class<?> classBeingRedefined,
                                    ProtectionDomain protectionDomain, byte[] classfileBuffer) {
                if (className == null || classfileBuffer == null) {
                    return null;
                }
                if (classBeingRedefined == null) {
                    if (isTrackedClass(className)) {
                        ORIGINAL_BYTES.putIfAbsent(className, classfileBuffer.clone());
                        if (loader != null) {
                            LOADED_LOADERS.putIfAbsent(className, loader);
                        }
                    }
                    return null;
                }
                if (readbackActive && READBACK_CAPTURE.containsKey(className)) {
                    READBACK_CAPTURE.put(className, classfileBuffer.clone());
                    return null;
                }
                if (coverageTransformActive && coverageTargets.contains(className)) {
                    ensureReadsBootstrapUnnamed(classBeingRedefined);
                    return BytecodeUtils.instrumentForCoverage(className, classfileBuffer, loader);
                }
                return null;
            }
        }, true);
    }

    private static boolean isTrackedClass(String internalName) {
        return internalName.startsWith("net/minecraft/")
                || internalName.startsWith("net/minecraftforge/")
                || internalName.startsWith("com/mojang/");
    }

    public static boolean isInstalled() {
        return instrumentation != null;
    }

    public static Instrumentation instrumentation() {
        return instrumentation;
    }

    public static int trackedClassCount() {
        return ORIGINAL_BYTES.size();
    }

    public static Class<?> findLoadedClass(String internalName) {
        Class<?> cached = LOADED_CLASSES.get(internalName);
        if (cached != null) {
            return cached;
        }
        String dotName = internalName.replace('/', '.');
        Instrumentation inst = instrumentation;
        if (inst == null) {
            return null;
        }
        for (Class<?> c : inst.getAllLoadedClasses()) {
            if (dotName.equals(c.getName())) {
                LOADED_CLASSES.put(internalName, c);
                return c;
            }
        }
        return null;
    }

    public static byte[] getOriginalBytes(String internalName) {
        byte[] b = ORIGINAL_BYTES.get(internalName);
        return b == null ? null : b.clone();
    }

    public static String getOriginalDigest(String internalName) {
        return ORIGINAL_DIGESTS.computeIfAbsent(internalName, k -> {
            byte[] b = ORIGINAL_BYTES.get(k);
            return b == null ? null : BytecodeUtils.classBehaviorDigest(b);
        });
    }

    /**
     * Locates Forge ModLauncher's live {@code ClassTransformer} from a Minecraft class's classloader
     * and returns diagnostic details for verification.
     */
    public static synchronized Map<String, Object> initAndInspectModLauncher(Class<?> sampleMcClass) {
        Map<String, Object> info = new LinkedHashMap<>();
        ClassLoader cl = sampleMcClass.getClassLoader();
        info.put("sampleClass", sampleMcClass.getName());
        info.put("classLoaderClass", cl == null ? "bootstrap" : cl.getClass().getName());
        info.put("sampleModule", sampleMcClass.getModule().getName());
        info.put("trackedClasses", ORIGINAL_BYTES.size());
        info.put("canRedefine", instrumentation != null && instrumentation.isRedefineClassesSupported());
        info.put("canRetransform", instrumentation != null && instrumentation.isRetransformClassesSupported());

        if (cl == null) {
            info.put("error", "sampleMcClass loaded by bootstrap classloader");
            return info;
        }

        List<String> clFields = new ArrayList<>();
        Object transformerObj = null;
        for (Class<?> cur = cl.getClass(); cur != null; cur = cur.getSuperclass()) {
            for (Field f : cur.getDeclaredFields()) {
                clFields.add(cur.getSimpleName() + "." + f.getName() + ":" + f.getType().getName());
                if (f.getType().getName().endsWith("ClassTransformer") || "classTransformer".equals(f.getName())) {
                    try {
                        openModuleForField(cur);
                        f.setAccessible(true);
                        Object val = f.get(cl);
                        if (val != null) {
                            transformerObj = val;
                        }
                    } catch (Throwable t) {
                        info.put("fieldAccessError", t.toString());
                    }
                }
            }
        }
        info.put("classLoaderFields", clFields);

        if (transformerObj != null) {
            modLauncherClassTransformer = transformerObj;
            info.put("transformerClass", transformerObj.getClass().getName());
            List<String> tMethods = new ArrayList<>();
            openModuleForField(transformerObj.getClass());
            for (Method m : transformerObj.getClass().getDeclaredMethods()) {
                tMethods.add(m.getName() + parameterTypesDesc(m) + "->" + m.getReturnType().getSimpleName());
                if ("transform".equals(m.getName())
                        && m.getParameterCount() == 3
                        && m.getParameterTypes()[0] == byte[].class
                        && m.getParameterTypes()[1] == String.class
                        && m.getParameterTypes()[2] == String.class
                        && m.getReturnType() == byte[].class) {
                    m.setAccessible(true);
                    modLauncherTransformMethod = m;
                }
            }
            info.put("transformerMethods", tMethods);
            info.put("transformMethodFound", modLauncherTransformMethod != null);
        } else {
            info.put("transformerFound", false);
        }
        return info;
    }

    private static void openModuleForField(Class<?> targetClass) {
        Instrumentation inst = instrumentation;
        if (inst == null) {
            return;
        }
        Module targetMod = targetClass.getModule();
        Module agentMod = VerifierAgent.class.getModule();
        if (targetMod.isNamed() && targetClass.getPackageName() != null && !targetClass.getPackageName().isEmpty()) {
            inst.redefineModule(
                    targetMod,
                    Collections.emptySet(),
                    Collections.emptyMap(),
                    Map.of(targetClass.getPackageName(), Set.of(agentMod)),
                    Collections.emptySet(),
                    Collections.emptyMap()
            );
        }
    }

    private static void ensureReadsBootstrapUnnamed(Class<?> loadedClass) {
        Instrumentation inst = instrumentation;
        if (inst == null || loadedClass == null) {
            return;
        }
        Module targetMod = loadedClass.getModule();
        Module bootUnnamed = CoverageRuntime.class.getModule();
        if (targetMod.isNamed() && !targetMod.canRead(bootUnnamed)) {
            inst.redefineModule(
                    targetMod,
                    Set.of(bootUnnamed),
                    Collections.emptyMap(),
                    Collections.emptyMap(),
                    Collections.emptySet(),
                    Collections.emptyMap()
            );
        }
    }

    private static String parameterTypesDesc(Method m) {
        StringBuilder sb = new StringBuilder("(");
        Class<?>[] pts = m.getParameterTypes();
        for (int i = 0; i < pts.length; i++) {
            if (i > 0) {
                sb.append(",");
            }
            sb.append(pts[i].getSimpleName());
        }
        sb.append(")");
        return sb.toString();
    }

    /**
     * Runs Forge's live ModLauncher {@code ClassTransformer.transform(rawBytes, dotName, "classloading")}
     * so redefined classes receive identical AccessTransformer, CoreMod (field_to_method.js,
     * method_redirector.js), and FML launch-plugin transformations as startup-loaded classes.
     */
    public static byte[] transformWithForge(String internalName, byte[] rawClassBytes) throws Exception {
        if (modLauncherClassTransformer == null || modLauncherTransformMethod == null) {
            Class<?> sample = findLoadedClass("net/minecraft/server/MinecraftServer");
            if (sample != null) {
                initAndInspectModLauncher(sample);
            }
        }
        if (modLauncherClassTransformer == null || modLauncherTransformMethod == null) {
            throw new IllegalStateException("ModLauncher ClassTransformer handle not initialized");
        }
        String dotName = internalName.replace('/', '.');
        Object res = modLauncherTransformMethod.invoke(
                modLauncherClassTransformer, rawClassBytes, dotName, "classloading");
        return (byte[]) res;
    }

    /**
     * Redefines one or more already-loaded classes atomically via JVMTI {@code redefineClasses}.
     */
    public static void redefine(Map<String, byte[]> classBytesByInternalName) throws Exception {
        Instrumentation inst = requireInst();
        ClassDefinition[] defs = new ClassDefinition[classBytesByInternalName.size()];
        int idx = 0;
        for (Map.Entry<String, byte[]> e : classBytesByInternalName.entrySet()) {
            Class<?> c = findLoadedClass(e.getKey());
            if (c == null) {
                throw new IllegalStateException("Target class not loaded in JVM: " + e.getKey());
            }
            if (!inst.isModifiableClass(c)) {
                throw new UnsupportedOperationException("Class is not modifiable: " + e.getKey());
            }
            defs[idx++] = new ClassDefinition(c, e.getValue());
        }
        inst.redefineClasses(defs);
    }

    /**
     * Restores classes to their exact startup-captured post-ModLauncher bytecode in batches.
     */
    public static void restoreOriginals(List<String> internalNames) throws Exception {
        if (internalNames == null || internalNames.isEmpty()) {
            return;
        }
        int batchSize = 64;
        for (int i = 0; i < internalNames.size(); i += batchSize) {
            int end = Math.min(i + batchSize, internalNames.size());
            Map<String, byte[]> restoreMap = new LinkedHashMap<>();
            for (int j = i; j < end; j++) {
                String name = internalNames.get(j);
                byte[] orig = ORIGINAL_BYTES.get(name);
                if (orig == null) {
                    throw new IllegalStateException("No captured original bytecode for " + name);
                }
                restoreMap.put(name, orig);
            }
            redefine(restoreMap);
        }
    }

    /**
     * Reads back the live JVM bytecode of each class via JVMTI {@code retransformClasses} and
     * verifies its normalized ASM behavior digest matches the startup-captured original.
     * Returns a list of mismatch descriptions (empty when all classes match).
     */
    public static synchronized List<String> verifyRestoredBytecode(List<String> internalNames) throws Exception {
        Instrumentation inst = requireInst();
        List<String> mismatches = new ArrayList<>();
        Class<?>[] targets = new Class<?>[internalNames.size()];
        READBACK_CAPTURE.clear();
        for (int i = 0; i < internalNames.size(); i++) {
            String name = internalNames.get(i);
            Class<?> c = findLoadedClass(name);
            if (c == null) {
                mismatches.add(name + ": class not loaded");
                continue;
            }
            targets[i] = c;
            READBACK_CAPTURE.put(name, new byte[0]);
        }
        if (!mismatches.isEmpty()) {
            READBACK_CAPTURE.clear();
            return mismatches;
        }
        int reconstituterQuirks = 0;
        readbackActive = true;
        try {
            int batchSize = 32;
            for (int i = 0; i < targets.length; i += batchSize) {
                int end = Math.min(i + batchSize, targets.length);
                Class<?>[] batch = java.util.Arrays.copyOfRange(targets, i, end);
                try {
                    inst.retransformClasses(batch);
                } catch (Throwable batchErr) {
                    for (int j = i; j < end; j++) {
                        String name = internalNames.get(j);
                        try {
                            inst.retransformClasses(targets[j]);
                        } catch (Throwable singleErr) {
                            byte[] captured = READBACK_CAPTURE.get(name);
                            if (singleErr instanceof ClassFormatError && captured != null && captured.length > 0) {
                                // HotSpot 17 JvmtiClassFileReconstituter already passed live bytecode to
                                // ClassFileLoadHook before self-parsing failed; keep validating captured digest below.
                                reconstituterQuirks++;
                                System.err.println("[VerifierAgent] Note: JVMTI readback self-parse ClassFormatError "
                                        + "after capturing live bytecode (" + captured.length + " B) for " + name);
                            } else {
                                mismatches.add(name + ": JVMTI readback threw " + singleErr);
                            }
                        }
                    }
                }
            }
        } finally {
            readbackActive = false;
        }
        if (reconstituterQuirks > 0) {
            System.err.println("[VerifierAgent] JVMTI readback encountered " + reconstituterQuirks
                    + " HotSpot reconstituter self-parse quirk(s); all captured live digests still verified.");
        }
        for (String name : internalNames) {
            byte[] live = READBACK_CAPTURE.remove(name);
            if (live == null || live.length == 0) {
                mismatches.add(name + ": JVMTI readback returned empty bytecode");
                continue;
            }
            String expectedDigest = getOriginalDigest(name);
            String liveDigest = BytecodeUtils.classBehaviorDigest(live);
            if (!expectedDigest.equals(liveDigest)) {
                byte[] orig = ORIGINAL_BYTES.get(name);
                String detail = orig != null ? BytecodeUtils.firstBehaviorDifference(orig, live) : "no orig";
                mismatches.add(name + ": live digest " + liveDigest + " != original digest " + expectedDigest
                        + " (" + detail + ")");
            }
        }
        READBACK_CAPTURE.clear();
        return mismatches;
    }

    /** Returns heap and Metaspace memory stats (bytes) for leak tracking across swaps. */
    public static Map<String, Long> memoryStats(boolean runGc) {
        if (runGc) {
            System.gc();
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        Map<String, Long> stats = new LinkedHashMap<>();
        MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        stats.put("heapUsedBytes", heap.getUsed());
        stats.put("heapCommittedBytes", heap.getCommitted());
        stats.put("heapMaxBytes", heap.getMax());
        long metaUsed = -1L;
        long metaCommitted = -1L;
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if ("Metaspace".equals(pool.getName())) {
                MemoryUsage u = pool.getUsage();
                metaUsed = u.getUsed();
                metaCommitted = u.getCommitted();
                break;
            }
        }
        stats.put("metaspaceUsedBytes", metaUsed);
        stats.put("metaspaceCommittedBytes", metaCommitted);
        stats.put("loadedClassCount", (long) ManagementFactory.getClassLoadingMXBean().getLoadedClassCount());
        return stats;
    }

    /** Diagnostic helper to read private fields on Minecraft internals via agent module-open. */
    public static Map<String, String> inspectFields(Object target, Set<String> typeOrNameHints) {
        Map<String, String> out = new LinkedHashMap<>();
        if (target == null) {
            return out;
        }
        for (Class<?> cur = target.getClass(); cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            openModuleForField(cur);
            for (Field f : cur.getDeclaredFields()) {
                try {
                    f.setAccessible(true);
                    Object v = f.get(target);
                    String key = cur.getSimpleName() + "." + f.getName() + "(" + f.getType().getSimpleName() + ")";
                    if (typeOrNameHints.isEmpty() || typeOrNameHints.contains(f.getName())
                            || typeOrNameHints.contains(f.getType().getSimpleName())) {
                        if (v instanceof java.util.Map<?, ?> m) {
                            out.put(key, "Map(size=" + m.size() + ")");
                        } else if (v instanceof java.util.Collection<?> c) {
                            out.put(key, "Collection(size=" + c.size() + ")");
                        } else {
                            out.put(key, String.valueOf(v));
                        }
                    }
                } catch (Throwable t) {
                    out.put(f.getName(), "ERR:" + t);
                }
            }
        }
        return out;
    }

    public static Object readFieldByTypeOrName(Object target, String nameOrSimpleType) throws Exception {
        for (Class<?> cur = target.getClass(); cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            openModuleForField(cur);
            for (Field f : cur.getDeclaredFields()) {
                if (f.getName().equals(nameOrSimpleType) || f.getType().getSimpleName().equals(nameOrSimpleType)) {
                    f.setAccessible(true);
                    return f.get(target);
                }
            }
        }
        return null;
    }

    /** Clears all {@link Map}-typed instance fields on {@code target}; returns number of maps cleared. */
    public static int clearMapFields(Object target) throws Exception {
        if (target == null) {
            return 0;
        }
        int cleared = 0;
        for (Class<?> cur = target.getClass(); cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            openModuleForField(cur);
            for (Field f : cur.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                if (Map.class.isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    Object val = f.get(target);
                    if (val instanceof Map<?, ?> m) {
                        m.clear();
                        cleared++;
                    }
                }
            }
        }
        return cleared;
    }

    /**
     * Temporarily instruments the specified loaded classes with {@code CoverageRuntime.hit(id)}
     * entry probes using JVMTI {@code retransformClasses}. Processes in small batches and isolates
     * any single non-retransformable class so HotSpot reconstituter edge cases on unrelated classes
     * do not block coverage profiling.
     */
    public static synchronized List<String> enableCoverageInstrumentation(Set<String> targetInternalNames)
            throws Exception {
        Instrumentation inst = requireInst();
        List<Class<?>> candidates = new ArrayList<>();
        List<String> candidateNames = new ArrayList<>();
        for (String name : targetInternalNames) {
            if (!ORIGINAL_BYTES.containsKey(name)) {
                continue;
            }
            Class<?> c = findLoadedClass(name);
            if (c == null || !inst.isModifiableClass(c) || c.isArray() || c.isPrimitive()) {
                continue;
            }
            ensureReadsBootstrapUnnamed(c);
            candidates.add(c);
            candidateNames.add(name);
        }
        if (candidates.isEmpty()) {
            return List.of();
        }
        List<String> succeeded = new ArrayList<>(candidates.size());
        coverageTargets = Set.copyOf(candidateNames);
        coverageTransformActive = true;
        try {
            int batchSize = 32;
            for (int i = 0; i < candidates.size(); i += batchSize) {
                int end = Math.min(i + batchSize, candidates.size());
                Class<?>[] batch = candidates.subList(i, end).toArray(Class<?>[]::new);
                try {
                    inst.retransformClasses(batch);
                    for (int j = i; j < end; j++) {
                        succeeded.add(candidateNames.get(j));
                    }
                } catch (Throwable batchErr) {
                    // Narrow down per-class so any single JVM-unretransformable class is cleanly isolated
                    for (int j = i; j < end; j++) {
                        try {
                            inst.retransformClasses(candidates.get(j));
                            succeeded.add(candidateNames.get(j));
                        } catch (Throwable singleErr) {
                            System.err.println("[VerifierAgent] Skipping non-retransformable coverage class "
                                    + candidateNames.get(j) + ": " + singleErr);
                        }
                    }
                }
            }
        } finally {
            coverageTransformActive = false;
            coverageTargets = Collections.emptySet();
        }
        return succeeded;
    }

    /**
     * Removes all coverage probes by redefining instrumented classes directly back to their exact
     * startup-captured post-ModLauncher bytecode (avoids HotSpot 17 JvmtiClassFileReconstituter
     * self-parse ClassFormatError when retransformClasses returns null on some complex classes).
     */
    public static synchronized void disableCoverageInstrumentation(List<String> instrumentedNames) throws Exception {
        coverageTransformActive = false;
        coverageTargets = Collections.emptySet();
        if (instrumentedNames == null || instrumentedNames.isEmpty()) {
            return;
        }
        restoreOriginals(instrumentedNames);
    }

    private static Instrumentation requireInst() {
        Instrumentation inst = instrumentation;
        if (inst == null) {
            throw new IllegalStateException("VerifierAgent is not installed (-javaagent missing)");
        }
        return inst;
    }
}
