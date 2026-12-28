import org.spongepowered.asm.mixin.extensibility.IMixinConfig;
import org.spongepowered.asm.mixin.extensibility.IMixinErrorHandler;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Mixin error handler used identically on pure Fabric baseline and Fabric + Artynis during Task 10
 * audits. Records every prepare/apply failure together with Sponge Mixin's original ErrorAction.
 *
 * When -Dartynis.audit.strictErrors=true (used to measure real crash rate with adaptation+fallback ON),
 * returns Sponge Mixin's original ErrorAction untouched (zero error suppression).
 * When -Dartynis.audit.strictErrors=false (used for complete conflict inventory with adaptation OFF),
 * returns ErrorAction.WARN after recording originalAction so all remaining mixins/classes are audited.
 */
public final class Task10AuditErrorHandler implements IMixinErrorHandler {

    public record Failure(
            String phase,
            String modId,
            String configName,
            String mixinClass,
            String targetClass,
            String exceptionClass,
            String message,
            String originalAction
    ) {}

    private static final List<Failure> FAILURES = new CopyOnWriteArrayList<>();

    public static List<Failure> failures() {
        return List.copyOf(FAILURES);
    }

    public static void clear() {
        FAILURES.clear();
    }

    private static boolean isStrictErrors() {
        return Boolean.parseBoolean(System.getProperty("artynis.audit.strictErrors", "false"));
    }

    @Override
    public ErrorAction onPrepareError(IMixinConfig config, Throwable th, IMixinInfo mixin, ErrorAction action) {
        record("prepare", config, th, mixin, null, action);
        return isStrictErrors() ? action : ErrorAction.WARN;
    }

    @Override
    public ErrorAction onApplyError(String targetClassName, Throwable th, IMixinInfo mixin, ErrorAction action) {
        IMixinConfig cfg = mixin != null ? mixin.getConfig() : null;
        record("apply", cfg, th, mixin, targetClassName, action);
        return isStrictErrors() ? action : ErrorAction.WARN;
    }

    private static void record(
            String phase,
            IMixinConfig cfg,
            Throwable th,
            IMixinInfo mixin,
            String targetClass,
            ErrorAction originalAction
    ) {
        String modId = resolveModId(cfg);
        String cfgName = cfg != null ? cfg.getName() : "<unknown>";
        String mixinCls = mixin != null ? mixin.getClassName() : "<unknown>";
        String tgt = targetClass != null ? targetClass : "<unknown>";
        String exCls = th != null ? th.getClass().getName() : "<none>";
        String msg = fullMessage(th);
        String act = originalAction != null ? originalAction.name() : "NONE";
        FAILURES.add(new Failure(phase, modId, cfgName, mixinCls, tgt, exCls, msg, act));
    }

    private static String fullMessage(Throwable th) {
        if (th == null) return "";
        StringBuilder sb = new StringBuilder();
        Throwable cur = th;
        int depth = 0;
        while (cur != null && depth++ < 6) {
            if (cur.getMessage() != null && !cur.getMessage().isEmpty()) {
                if (!sb.isEmpty()) sb.append(" | caused by: ");
                sb.append(cur.getMessage());
            }
            cur = cur.getCause();
        }
        return sb.toString();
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
