package io.github.lijiahua1024.rotcennoc.compatrunner;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.lang.reflect.Method;

/**
 * Optional reflective bridge into bootstrap {@code CompatProbeRuntime} when the compat judge
 * attaches {@code CompatProbeAgent}. Keeps compat-runner free of any compile-time agent dependency.
 */
final class CompatProbeBridge {
    private static boolean initialized;
    private static Method beginScriptMethod;
    private static Method setStepMethod;
    private static Method endScriptMethod;
    private static Method snapshotScriptJsonMethod;
    private static Method flushMethod;

    private CompatProbeBridge() {
    }

    private static void init() {
        if (initialized) {
            return;
        }
        initialized = true;
        try {
            Class<?> cls = Class.forName("io.github.lijiahua1024.rotcennoc.compatprobe.CompatProbeRuntime", false, null);
            beginScriptMethod = cls.getMethod("beginScript", String.class);
            setStepMethod = cls.getMethod("setStep", int.class);
            endScriptMethod = cls.getMethod("endScript");
            snapshotScriptJsonMethod = cls.getMethod("snapshotScriptJson", String.class);
            flushMethod = cls.getMethod("flush");
        } catch (Throwable ignored) {
            // Probe agent is optional (e.g., idle mismatch/dump runs without probe).
        }
    }

    static void beginScript(String name) {
        init();
        if (beginScriptMethod != null) {
            try {
                beginScriptMethod.invoke(null, name);
            } catch (Throwable ignored) {
            }
        }
    }

    static void setStep(int stepIndex) {
        init();
        if (setStepMethod != null) {
            try {
                setStepMethod.invoke(null, stepIndex);
            } catch (Throwable ignored) {
            }
        }
    }

    static void endScript() {
        init();
        if (endScriptMethod != null) {
            try {
                endScriptMethod.invoke(null);
            } catch (Throwable ignored) {
            }
        }
    }

    static JsonObject snapshotScript(String name) {
        init();
        if (snapshotScriptJsonMethod != null) {
            try {
                String raw = (String) snapshotScriptJsonMethod.invoke(null, name);
                if (raw != null && !raw.isEmpty()) {
                    return JsonParser.parseString(raw).getAsJsonObject();
                }
            } catch (Throwable ignored) {
            }
        }
        return new JsonObject();
    }

    static void flush() {
        init();
        if (flushMethod != null) {
            try {
                flushMethod.invoke(null);
            } catch (Throwable ignored) {
            }
        }
    }
}
