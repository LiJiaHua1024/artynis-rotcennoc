import java.io.*;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.ProtectionDomain;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Non-invasive Java agent that captures final ModLauncher-transformed bytecode of vanilla/Forge classes
 * from real Forge 47.4.32 (client or server). On JVM shutdown (after ModLauncher is fully active and
 * Main has exited), force-loads remaining candidate classes with initialize=false so every class goes
 * through real Forge's transformation pipeline without triggering any static initializers.
 */
public final class ForgeClassDumpAgent {
    private static final ConcurrentHashMap<String, byte[]> CAPTURED = new ConcurrentHashMap<>();
    private static final AtomicReference<ClassLoader> TRIGGER_LOADER = new AtomicReference<>();
    private static final AtomicReference<ClassLoader> FALLBACK_LOADER = new AtomicReference<>();

    public static void premain(String agentArgs, Instrumentation inst) {
        String outZip = System.getProperty("artynis.dump.out", "");
        String summaryOut = System.getProperty("artynis.dump.summary", "");
        String trigger = System.getProperty("artynis.dump.trigger", "");
        String jarsProp = System.getProperty("artynis.dump.jars", "");
        String prefixesProp = System.getProperty("artynis.dump.prefixes", "net/minecraft/,com/mojang/");

        if (outZip.isBlank()) {
            System.err.println("[ForgeClassDumpAgent] Missing -Dartynis.dump.out; agent inactive");
            return;
        }

        List<String> prefixes = new ArrayList<>();
        for (String p : prefixesProp.split(",")) {
            String trimmed = p.trim();
            if (!trimmed.isEmpty()) prefixes.add(trimmed);
        }

        inst.addTransformer(new ClassFileTransformer() {
            @Override
            public byte[] transform(
                    ClassLoader loader,
                    String className,
                    Class<?> classBeingRedefined,
                    ProtectionDomain protectionDomain,
                    byte[] classfileBuffer
            ) {
                if (className != null && classfileBuffer != null) {
                    if (matchesPrefix(className, prefixes)) {
                        CAPTURED.put(className, classfileBuffer.clone());
                    }
                    if (!trigger.isEmpty() && className.equals(trigger) && loader != null) {
                        TRIGGER_LOADER.compareAndSet(null, loader);
                    }
                    if (loader != null && loader.getClass().getName().contains("ModuleClassLoader")) {
                        FALLBACK_LOADER.compareAndSet(null, loader);
                    }
                }
                return null;
            }
        }, false);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                dumpAll(Path.of(outZip), summaryOut.isBlank() ? null : Path.of(summaryOut), jarsProp, prefixes);
            } catch (Throwable t) {
                System.err.println("[ForgeClassDumpAgent] Shutdown dump failed: " + t);
                t.printStackTrace(System.err);
            }
        }, "Artynis-ForgeClassDump"));
    }

    private static boolean matchesPrefix(String internalName, List<String> prefixes) {
        for (String p : prefixes) {
            if (internalName.startsWith(p)) return true;
        }
        return false;
    }

    private static void dumpAll(Path outZip, Path summaryOut, String jarsProp, List<String> prefixes) throws IOException {
        long t0 = System.currentTimeMillis();
        int naturalCount = CAPTURED.size();
        ClassLoader loader = TRIGGER_LOADER.get();
        String loaderSource = "trigger";
        if (loader == null) {
            loader = FALLBACK_LOADER.get();
            loaderSource = "fallback-ModuleClassLoader";
        }

        TreeSet<String> candidates = new TreeSet<>();
        if (jarsProp != null && !jarsProp.isBlank()) {
            for (String jarStr : jarsProp.split(File.pathSeparator)) {
                String trimmed = jarStr.trim();
                if (trimmed.isEmpty()) continue;
                Path jp = Path.of(trimmed);
                if (!Files.isRegularFile(jp)) continue;
                try (ZipFile zf = new ZipFile(jp.toFile())) {
                    Enumeration<? extends ZipEntry> en = zf.entries();
                    while (en.hasMoreElements()) {
                        ZipEntry ze = en.nextElement();
                        String name = ze.getName();
                        if (!name.endsWith(".class")) continue;
                        if (name.equals("module-info.class") || name.endsWith("/package-info.class")) continue;
                        String internal = name.substring(0, name.length() - 6);
                        if (matchesPrefix(internal, prefixes)) {
                            candidates.add(internal);
                        }
                    }
                }
            }
        }

        int forcedLoaded = 0;
        List<String> loadErrors = new ArrayList<>();
        if (loader != null) {
            ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
            Thread.currentThread().setContextClassLoader(loader);
            try {
                for (String internal : candidates) {
                    if (CAPTURED.containsKey(internal)) continue;
                    try {
                        Class.forName(internal.replace('/', '.'), false, loader);
                        if (CAPTURED.containsKey(internal)) {
                            forcedLoaded++;
                        }
                    } catch (Throwable t) {
                        loadErrors.add(internal + " -> " + t.getClass().getName() + ": " + t.getMessage());
                    }
                }
            } finally {
                Thread.currentThread().setContextClassLoader(prevTccl);
            }
        } else {
            loadErrors.add("FATAL: No game ClassLoader captured (trigger never loaded)");
        }

        Files.createDirectories(outZip.toAbsolutePath().getParent());
        TreeMap<String, byte[]> sorted = new TreeMap<>(CAPTURED);
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(outZip))) {
            for (Map.Entry<String, byte[]> e : sorted.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey() + ".class"));
                zos.write(e.getValue());
                zos.closeEntry();
            }
        }

        long elapsed = System.currentTimeMillis() - t0;
        StringBuilder sb = new StringBuilder();
        sb.append("loader=").append(loader != null ? loader.getClass().getName() : "NULL")
                .append(" (source=").append(loaderSource).append(")\n");
        sb.append("natural_captured=").append(naturalCount).append('\n');
        sb.append("candidates_total=").append(candidates.size()).append('\n');
        sb.append("forced_loaded=").append(forcedLoaded).append('\n');
        sb.append("total_dumped=").append(sorted.size()).append('\n');
        sb.append("load_errors=").append(loadErrors.size()).append('\n');
        sb.append("elapsed_ms=").append(elapsed).append('\n');
        if (!loadErrors.isEmpty()) {
            sb.append("\n--- LOAD ERRORS (first 200) ---\n");
            for (int i = 0; i < Math.min(200, loadErrors.size()); i++) {
                sb.append("  ").append(loadErrors.get(i)).append('\n');
            }
        }
        if (summaryOut != null) {
            Files.createDirectories(summaryOut.toAbsolutePath().getParent());
            Files.writeString(summaryOut, sb.toString(), StandardCharsets.UTF_8);
        }
        System.out.println("[ForgeClassDumpAgent] Dumped " + sorted.size() + " classes (natural="
                + naturalCount + ", forced=" + forcedLoaded + ", errors=" + loadErrors.size()
                + ") in " + elapsed + "ms -> " + outZip);
    }
}
