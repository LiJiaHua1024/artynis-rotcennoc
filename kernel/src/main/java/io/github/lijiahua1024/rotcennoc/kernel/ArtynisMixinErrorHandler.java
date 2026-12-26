package io.github.lijiahua1024.rotcennoc.kernel;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.extensibility.IMixinConfig;
import org.spongepowered.asm.mixin.extensibility.IMixinErrorHandler;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reports exact failing mod, mixin class, target class, and target method whenever any Mixin
 * fails to prepare or apply (D8). Never suppresses errors during normal runs.
 */
public final class ArtynisMixinErrorHandler implements IMixinErrorHandler {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-mixin-error");
    private static final Pattern TARGET_METHOD_RE = Pattern.compile("in ([^\\s:]+::[^\\s]+|net/minecraft/[^\\s]+)");

    public record MixinFailureRecord(
            String phase,
            String modId,
            String mixinConfig,
            String mixinClass,
            String targetClass,
            String targetMethodHint,
            String exceptionClass,
            String message
    ) {}

    private static final List<MixinFailureRecord> RECORDED = new CopyOnWriteArrayList<>();

    public static List<MixinFailureRecord> recordedFailures() {
        return List.copyOf(RECORDED);
    }

    public static void clearRecorded() {
        RECORDED.clear();
    }

    @Override
    public ErrorAction onPrepareError(IMixinConfig config, Throwable th, IMixinInfo mixin, ErrorAction action) {
        recordAndLog("prepare", config, th, mixin, null);
        if (isAuditCollectAllMode()) {
            return ErrorAction.WARN;
        }
        return action;
    }

    @Override
    public ErrorAction onApplyError(String targetClassName, Throwable th, IMixinInfo mixin, ErrorAction action) {
        IMixinConfig cfg = mixin != null ? mixin.getConfig() : null;
        recordAndLog("apply", cfg, th, mixin, targetClassName);
        if (isAuditCollectAllMode()) {
            return ErrorAction.WARN;
        }
        return action;
    }

    private static boolean isAuditCollectAllMode() {
        return Boolean.parseBoolean(System.getProperty("artynis.audit.collectAll", "false"));
    }

    private static void recordAndLog(String phase, IMixinConfig config, Throwable th, IMixinInfo mixin, String targetClassName) {
        String modId = resolveModId(config);
        String cfgName = config != null ? config.getName() : "<unknown-config>";
        String mixinCls = mixin != null ? mixin.getClassName() : "<unknown-mixin>";
        String targetCls = targetClassName != null ? targetClassName : "<unknown-target>";
        String msg = th != null ? String.valueOf(th.getMessage()) : "";
        String methodHint = extractMethodHint(msg);
        String exName = th != null ? th.getClass().getName() : "<none>";

        RECORDED.add(new MixinFailureRecord(phase, modId, cfgName, mixinCls, targetCls, methodHint, exName, msg));
        LOGGER.error("[ArtynisRotcennoc] MIXIN_FAILURE phase={} mod={} config={} mixin={} target={} method={} error={}: {}",
                phase, modId, cfgName, mixinCls, targetCls, methodHint, exName, msg);
    }

    private static String resolveModId(IMixinConfig config) {
        if (config == null) return "<unknown-mod>";
        try {
            Object dec = config.getDecoration("fabric-mod-id");
            if (dec != null) return String.valueOf(dec);
        } catch (Throwable ignored) {}
        try {
            Object dec = config.getDecoration("modId");
            if (dec != null) return String.valueOf(dec);
        } catch (Throwable ignored) {}
        return config.getName();
    }

    private static String extractMethodHint(String msg) {
        if (msg == null || msg.isEmpty()) return "";
        Matcher m = TARGET_METHOD_RE.matcher(msg);
        if (m.find()) return m.group(1);
        return "";
    }
}
