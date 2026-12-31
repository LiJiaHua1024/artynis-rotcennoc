package io.github.lijiahua1024.rotcennoc.compatprobe;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * Zero-dependency bootstrap runtime invoked by {@link CompatProbeAgent}-instrumented target-mod
 * Mixin handlers and Forge event listeners (D33, task 30 items 2 & 3).
 *
 * <p>Records per-handler execution counts (total and within active script runs) and run-length
 * encoded return / CallbackInfo outcomes so the judge can both verify checkpoint coverage and
 * compare mod-injected code behaviour across loaders.
 */
public final class CompatProbeRuntime {
    public static final int MAX_SLOTS = 4096;
    private static final int MAX_RUNS_PER_STEP = 256;

    private static final ConcurrentHashMap<String, Integer> KEY_TO_SLOT = new ConcurrentHashMap<>();
    private static final String[] SLOT_TO_KEY = new String[MAX_SLOTS];
    private static final AtomicInteger NEXT_SLOT = new AtomicInteger(0);
    private static final AtomicLongArray TOTAL_HITS = new AtomicLongArray(MAX_SLOTS);
    private static final AtomicLongArray SCRIPT_HITS = new AtomicLongArray(MAX_SLOTS);

    private static final Object LOCK = new Object();
    private static volatile boolean scriptActive = false;
    private static volatile String activeScriptName = "";
    private static volatile int activeStep = -1;
    private static volatile String outPath = "";

    // scriptName -> handlerKey -> stepIndex -> list of RleEntry
    private static final Map<String, Map<String, Map<Integer, List<RleEntry>>>> SCRIPT_RECORDS = new LinkedHashMap<>();
    private static final Map<String, Map<String, Long>> SCRIPT_HANDLER_HITS = new LinkedHashMap<>();
    private static final List<String> INSTRUMENTED = new ArrayList<>();
    private static final List<String> ERRORS = new ArrayList<>();

    private static final ConcurrentHashMap<Class<?>, Method> IS_CANCELLED_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, Method> GET_RETURN_CACHE = new ConcurrentHashMap<>();

    private static final class RleEntry {
        final String value;
        int count;

        RleEntry(String value) {
            this.value = value;
            this.count = 1;
        }
    }

    private CompatProbeRuntime() {
    }

    public static void setOutPath(String path) {
        outPath = path != null ? path : "";
    }

    public static int registerSlot(String key) {
        return KEY_TO_SLOT.computeIfAbsent(key, k -> {
            int slot = NEXT_SLOT.getAndIncrement();
            if (slot >= MAX_SLOTS) {
                throw new IllegalStateException("Exceeded CompatProbeRuntime.MAX_SLOTS (" + MAX_SLOTS + ")");
            }
            SLOT_TO_KEY[slot] = k;
            return slot;
        });
    }

    public static void recordInstrumented(String info) {
        synchronized (LOCK) {
            INSTRUMENTED.add(info);
        }
    }

    public static void recordError(String err) {
        synchronized (LOCK) {
            ERRORS.add(err);
        }
    }

    public static void beginScript(String scriptName) {
        synchronized (LOCK) {
            activeScriptName = scriptName != null ? scriptName : "script.json";
            activeStep = -1;
            scriptActive = true;
            SCRIPT_RECORDS.put(activeScriptName, new TreeMap<>());
            SCRIPT_HANDLER_HITS.put(activeScriptName, new TreeMap<>());
        }
    }

    public static void setStep(int stepIndex) {
        activeStep = stepIndex;
    }

    public static void endScript() {
        synchronized (LOCK) {
            scriptActive = false;
            activeStep = -1;
        }
    }

    public static void onEnter(int slot) {
        if (slot < 0 || slot >= MAX_SLOTS) {
            return;
        }
        TOTAL_HITS.incrementAndGet(slot);
        if (scriptActive) {
            SCRIPT_HITS.incrementAndGet(slot);
            String key = SLOT_TO_KEY[slot];
            if (key != null) {
                synchronized (LOCK) {
                    if (scriptActive) {
                        Map<String, Long> hits = SCRIPT_HANDLER_HITS.get(activeScriptName);
                        if (hits != null) {
                            hits.merge(key, 1L, Long::sum);
                        }
                    }
                }
            }
        }
    }

    public static void onReturnBoolean(int slot, boolean value) {
        recordReturn(slot, value ? "true" : "false");
    }

    public static void onReturnInt(int slot, int value) {
        recordReturn(slot, Integer.toString(value));
    }

    public static void onReturnFloat(int slot, float value) {
        recordReturn(slot, formatDouble(value));
    }

    public static void onReturnLong(long value, int slot) {
        recordReturn(slot, Long.toString(value));
    }

    public static void onReturnDouble(double value, int slot) {
        recordReturn(slot, formatDouble(value));
    }

    public static void onReturnObject(int slot, Object value) {
        recordReturn(slot, summarize(value));
    }

    public static void onReturnVoid(int slot) {
        recordReturn(slot, "void");
    }

    public static void onReturnCallback(int slot, Object callbackInfo) {
        if (!scriptActive || slot < 0 || slot >= MAX_SLOTS) {
            return;
        }
        if (callbackInfo == null) {
            recordReturn(slot, "cb(null)");
            return;
        }
        try {
            Class<?> cls = callbackInfo.getClass();
            Method isCancelled = IS_CANCELLED_CACHE.computeIfAbsent(cls, c -> findZeroArg(c, "isCancelled"));
            boolean cancelled = isCancelled != null && Boolean.TRUE.equals(isCancelled.invoke(callbackInfo));
            Method getRet = GET_RETURN_CACHE.computeIfAbsent(cls, c -> findZeroArg(c, "getReturnValue"));
            if (getRet != null) {
                Object ret = cancelled ? getRet.invoke(callbackInfo) : null;
                recordReturn(slot, "cb(cancelled=" + cancelled + ",ret=" + summarize(ret) + ")");
            } else {
                recordReturn(slot, "cb(cancelled=" + cancelled + ")");
            }
        } catch (Throwable t) {
            recordReturn(slot, "cb(err)");
        }
    }

    private static Method findZeroArg(Class<?> cls, String name) {
        try {
            Method m = cls.getMethod(name);
            m.setAccessible(true);
            return m;
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    private static void recordReturn(int slot, String summary) {
        if (!scriptActive || slot < 0 || slot >= MAX_SLOTS) {
            return;
        }
        String key = SLOT_TO_KEY[slot];
        if (key == null) {
            return;
        }
        int step = activeStep;
        synchronized (LOCK) {
            if (!scriptActive) {
                return;
            }
            Map<String, Map<Integer, List<RleEntry>>> byHandler = SCRIPT_RECORDS.get(activeScriptName);
            if (byHandler == null) {
                return;
            }
            Map<Integer, List<RleEntry>> byStep = byHandler.computeIfAbsent(key, k -> new TreeMap<>());
            List<RleEntry> runs = byStep.computeIfAbsent(step, k -> new ArrayList<>());
            if (!runs.isEmpty() && runs.get(runs.size() - 1).value.equals(summary)) {
                runs.get(runs.size() - 1).count++;
            } else if (runs.size() < MAX_RUNS_PER_STEP) {
                runs.add(new RleEntry(summary));
            }
        }
    }

    private static String formatDouble(double value) {
        if (Double.isNaN(value)) {
            return "NaN";
        }
        if (Double.isInfinite(value)) {
            return value > 0 ? "Infinity" : "-Infinity";
        }
        double rounded = Math.round(value * 1000.0) / 1000.0;
        if (rounded == (long) rounded) {
            return Long.toString((long) rounded);
        }
        return Double.toString(rounded);
    }

    private static String summarize(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof Boolean || value instanceof Integer || value instanceof Long
                || value instanceof Short || value instanceof Byte || value instanceof Character) {
            return value.toString();
        }
        if (value instanceof Float f) {
            return formatDouble(f);
        }
        if (value instanceof Double d) {
            return formatDouble(d);
        }
        if (value instanceof Enum<?> e) {
            return "enum:" + e.name();
        }
        if (value instanceof String s) {
            return s.length() > 120 ? "str:" + s.substring(0, 120) : "str:" + s;
        }
        if (value instanceof Optional<?> opt) {
            return opt.isPresent() ? "opt(" + summarize(opt.get()) + ")" : "opt(empty)";
        }
        if (value instanceof Collection<?> c) {
            return "collection(size=" + c.size() + ")";
        }
        if (value.getClass().isArray()) {
            return "array(len=" + java.lang.reflect.Array.getLength(value) + ")";
        }
        return "object";
    }

    /** Returns a deterministic JSON object for the named script's recorded mod-injected handler runs. */
    public static String snapshotScriptJson(String scriptName) {
        synchronized (LOCK) {
            String name = scriptName != null ? scriptName : activeScriptName;
            Map<String, Long> hits = SCRIPT_HANDLER_HITS.getOrDefault(name, Map.of());
            Map<String, Map<Integer, List<RleEntry>>> records = SCRIPT_RECORDS.getOrDefault(name, Map.of());
            return renderScriptJson(hits, records);
        }
    }

    public static void flush() {
        String path = outPath;
        if (path == null || path.isEmpty()) {
            return;
        }
        String json;
        synchronized (LOCK) {
            StringBuilder sb = new StringBuilder();
            sb.append("{\n");
            sb.append("  \"format\": 1,\n");
            sb.append("  \"totalHits\": ");
            Map<String, Long> totals = new TreeMap<>();
            Map<String, Long> scriptTotals = new TreeMap<>();
            int count = Math.min(NEXT_SLOT.get(), MAX_SLOTS);
            for (int i = 0; i < count; i++) {
                String k = SLOT_TO_KEY[i];
                if (k != null) {
                    totals.put(k, TOTAL_HITS.get(i));
                    scriptTotals.put(k, SCRIPT_HITS.get(i));
                }
            }
            appendLongMap(sb, totals);
            sb.append(",\n  \"scriptHits\": ");
            appendLongMap(sb, scriptTotals);
            sb.append(",\n  \"scripts\": {");
            boolean firstScript = true;
            for (String sName : SCRIPT_HANDLER_HITS.keySet()) {
                if (!firstScript) {
                    sb.append(',');
                }
                firstScript = false;
                sb.append("\n    ").append(quote(sName)).append(": ");
                sb.append(renderScriptJson(
                        SCRIPT_HANDLER_HITS.getOrDefault(sName, Map.of()),
                        SCRIPT_RECORDS.getOrDefault(sName, Map.of())));
            }
            sb.append("\n  },\n  \"instrumented\": ");
            appendStringList(sb, INSTRUMENTED);
            sb.append(",\n  \"errors\": ");
            appendStringList(sb, ERRORS);
            sb.append("\n}\n");
            json = sb.toString();
        }
        try {
            Path p = Path.of(path).toAbsolutePath();
            if (p.getParent() != null) {
                Files.createDirectories(p.getParent());
            }
            Files.writeString(p, json, StandardCharsets.UTF_8);
        } catch (IOException e) {
            System.err.println("[CompatProbeRuntime] Failed to write probe report: " + e);
        }
    }

    private static String renderScriptJson(Map<String, Long> hits, Map<String, Map<Integer, List<RleEntry>>> records) {
        StringBuilder sb = new StringBuilder();
        sb.append("{");
        Map<String, Boolean> allKeys = new TreeMap<>();
        for (String k : hits.keySet()) {
            allKeys.put(k, Boolean.TRUE);
        }
        for (String k : records.keySet()) {
            allKeys.put(k, Boolean.TRUE);
        }
        boolean firstKey = true;
        for (String k : allKeys.keySet()) {
            if (!firstKey) {
                sb.append(',');
            }
            firstKey = false;
            sb.append(quote(k)).append(":{\"hits\":").append(hits.getOrDefault(k, 0L)).append(",\"steps\":{");
            Map<Integer, List<RleEntry>> byStep = records.getOrDefault(k, Map.of());
            boolean firstStep = true;
            for (Map.Entry<Integer, List<RleEntry>> se : byStep.entrySet()) {
                if (!firstStep) {
                    sb.append(',');
                }
                firstStep = false;
                sb.append(quote(Integer.toString(se.getKey()))).append(":[");
                List<RleEntry> runs = se.getValue();
                for (int i = 0; i < runs.size(); i++) {
                    if (i > 0) {
                        sb.append(',');
                    }
                    RleEntry r = runs.get(i);
                    sb.append('[').append(quote(r.value)).append(',').append(r.count).append(']');
                }
                sb.append(']');
            }
            sb.append("}}");
        }
        sb.append("}");
        return sb.toString();
    }

    private static void appendLongMap(StringBuilder sb, Map<String, Long> map) {
        sb.append('{');
        boolean first = true;
        for (Map.Entry<String, Long> e : map.entrySet()) {
            if (!first) {
                sb.append(", ");
            }
            first = false;
            sb.append(quote(e.getKey())).append(": ").append(e.getValue());
        }
        sb.append('}');
    }

    private static void appendStringList(StringBuilder sb, List<String> list) {
        sb.append('[');
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(quote(list.get(i)));
        }
        sb.append(']');
    }

    private static String quote(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }
}
