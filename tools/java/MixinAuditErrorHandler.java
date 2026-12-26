import org.spongepowered.asm.mixin.extensibility.IMixinConfig;
import org.spongepowered.asm.mixin.extensibility.IMixinErrorHandler;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Error handler registered only during Mixin audit runs (identical for baseline and engine)
 * to record every prepare/apply failure while letting audit continue through all target classes.
 */
public final class MixinAuditErrorHandler implements IMixinErrorHandler {

    public record Failure(
            String phase,
            String modId,
            String configName,
            String mixinClass,
            String targetClass,
            String exceptionClass,
            String message
    ) {}

    private static final List<Failure> FAILURES = new CopyOnWriteArrayList<>();

    public static List<Failure> failures() {
        return List.copyOf(FAILURES);
    }

    public static void clear() {
        FAILURES.clear();
    }

    @Override
    public ErrorAction onPrepareError(IMixinConfig config, Throwable th, IMixinInfo mixin, ErrorAction action) {
        record("prepare", config, th, mixin, null);
        return ErrorAction.WARN;
    }

    @Override
    public ErrorAction onApplyError(String targetClassName, Throwable th, IMixinInfo mixin, ErrorAction action) {
        IMixinConfig cfg = mixin != null ? mixin.getConfig() : null;
        record("apply", cfg, th, mixin, targetClassName);
        return ErrorAction.WARN;
    }

    private static void record(String phase, IMixinConfig cfg, Throwable th, IMixinInfo mixin, String targetClass) {
        String modId = resolveModId(cfg);
        String cfgName = cfg != null ? cfg.getName() : "<unknown>";
        String mixinCls = mixin != null ? mixin.getClassName() : "<unknown>";
        String tgt = targetClass != null ? targetClass : "<unknown>";
        String exCls = th != null ? th.getClass().getName() : "<none>";
        String msg = th != null ? String.valueOf(th.getMessage()) : "";
        FAILURES.add(new Failure(phase, modId, cfgName, mixinCls, tgt, exCls, msg));
    }

    public static String resolveModId(IMixinConfig config) {
        if (config == null) return "<unknown>";
        for (String key : new String[]{"fabric-modId", "fabric-mod-id", "modId"}) {
            try {
                Object dec = config.getDecoration(key);
                if (dec != null) return String.valueOf(dec);
            } catch (Throwable ignored) {}
        }
        return config.getName();
    }
}
