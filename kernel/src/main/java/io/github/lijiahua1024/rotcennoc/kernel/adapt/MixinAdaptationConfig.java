package io.github.lijiahua1024.rotcennoc.kernel.adapt;

/**
 * Runtime configuration properties for Task 10 generic Mixin auto-adaptation and vanilla fallback (D24).
 */
public final class MixinAdaptationConfig {
    private MixinAdaptationConfig() {}

    public static boolean isAdaptEnabled() {
        return Boolean.parseBoolean(System.getProperty("artynis.adapt.enabled", "true"));
    }

    public static boolean isFallbackEnabled() {
        return Boolean.parseBoolean(System.getProperty("artynis.adapt.fallback.enabled", "true"));
    }

    public static String reportOutPath() {
        return System.getProperty("artynis.adapt.reportOut", "");
    }

    public static String traceOutPath() {
        return System.getProperty("artynis.adapt.traceOut", "");
    }

    public static boolean isTracingEnabled() {
        String p = traceOutPath();
        return p != null && !p.isBlank();
    }
}
