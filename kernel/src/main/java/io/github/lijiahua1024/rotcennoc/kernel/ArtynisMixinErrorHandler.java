package io.github.lijiahua1024.rotcennoc.kernel;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.extensibility.IMixinConfig;
import org.spongepowered.asm.mixin.extensibility.IMixinErrorHandler;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reports exact failing mod, mixin class, target class, target method, and failure category
 * (CONFLICT_METHOD vs OTHER) whenever any Mixin fails to prepare or apply (D8, Task 07 Req 3).
 * Never suppresses errors during normal runs.
 */
public final class ArtynisMixinErrorHandler implements IMixinErrorHandler {
    private static final Logger LOGGER = LoggerFactory.getLogger("artynis-mixin-error");

    public static final String CATEGORY_CONFLICT_METHOD = "CONFLICT_METHOD";
    public static final String CATEGORY_OTHER = "OTHER";

    // Matches Sponge Mixin target references in failure messages:
    //   "in net/minecraft/class_3225::method_14266(Lnet/minecraft/class_2338;)Z"
    //   "in net.minecraft.class_3225::method_14266(Lnet/minecraft/class_2338;)Z"
    //   "target method method_14266(Lnet/minecraft/class_2338;)Z in net/minecraft/class_3225"
    //   "@Shadow method method_14266" / "@Shadow field field_1234"
    private static final Pattern CLASS_COLON_METHOD_RE =
            Pattern.compile("([a-zA-Z0-9_/$\\.]+)::([a-zA-Z0-9_$<>]+)(\\([^)]*\\)[^\\s\\],;'\"]*)?");
    private static final Pattern TARGET_METHOD_QUOTE_RE =
            Pattern.compile("(?:target|method|@Shadow method|@Invoker)\\s+'?([a-zA-Z0-9_$<>]+(?:\\([^)]*\\)[^\\s\\],;'\"]*)?)'?");
    private static final Pattern TARGET_CLASS_NOT_FOUND_RE =
            Pattern.compile("Target class '([^']+)'");

    public record FailureClassification(String category, String matchedConflict, String targetMethodHint) {}

    public record MixinFailureRecord(
            String phase,
            String category,
            String matchedConflict,
            String modId,
            String mixinConfig,
            String mixinClass,
            String targetClass,
            String targetMethodHint,
            String exceptionClass,
            String message
    ) {}

    private static final List<MixinFailureRecord> RECORDED = new CopyOnWriteArrayList<>();
    private static volatile Set<String> activeConflictMethods = Collections.emptySet();
    private static final Map<String, String> CONFIG_TO_MOD_ID = new ConcurrentHashMap<>();

    public static void setActiveConflictMethods(Set<String> conflicts) {
        activeConflictMethods = conflicts != null ? Set.copyOf(conflicts) : Collections.emptySet();
    }

    public static void registerForgeMixinConfig(String configName, String modId) {
        if (configName != null && modId != null) {
            CONFIG_TO_MOD_ID.put(configName, modId);
        }
    }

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
        String msg = fullThrowableMessage(th);
        String targetCls = targetClassName;
        if (targetCls == null || targetCls.isEmpty()) {
            targetCls = extractTargetClass(msg, mixin);
        }
        if (targetCls == null || targetCls.isEmpty()) {
            targetCls = "<unknown-target>";
        }
        String exName = th != null ? th.getClass().getName() : "<none>";

        FailureClassification cls = classifyFailure(targetCls, msg, activeConflictMethods);

        RECORDED.add(new MixinFailureRecord(
                phase, cls.category(), cls.matchedConflict(), modId, cfgName, mixinCls,
                targetCls, cls.targetMethodHint(), exName, msg
        ));
        LOGGER.error("[ArtynisRotcennoc] MIXIN_FAILURE category={} phase={} mod={} config={} mixin={} target={} method={} conflict={} error={}: {}",
                cls.category(), phase, modId, cfgName, mixinCls, targetCls,
                cls.targetMethodHint(), cls.matchedConflict().isEmpty() ? "none" : cls.matchedConflict(),
                exName, msg);
    }

    public static FailureClassification classifyFailure(
            String targetClassName,
            String message,
            Set<String> conflicts
    ) {
        String msg = message != null ? message : "";
        String targetInternal = (targetClassName != null && !targetClassName.startsWith("<"))
                ? targetClassName.replace('.', '/') : "";

        // 1. Look for explicit Class::method[desc] inside error message
        Matcher m1 = CLASS_COLON_METHOD_RE.matcher(msg);
        while (m1.find()) {
            String owner = m1.group(1).replace('.', '/');
            String method = m1.group(2);
            String desc = m1.group(3) != null ? m1.group(3) : "";
            String hint = owner + "#" + method + desc;
            String match = findMatchingConflict(owner, method, desc, conflicts);
            if (!match.isEmpty()) {
                return new FailureClassification(CATEGORY_CONFLICT_METHOD, match, hint);
            }
            return new FailureClassification(CATEGORY_OTHER, "", hint);
        }

        // 2. Fallback: method name/signature mentioned alongside known targetClassName
        Matcher m2 = TARGET_METHOD_QUOTE_RE.matcher(msg);
        if (m2.find()) {
            String token = m2.group(1);
            int paren = token.indexOf('(');
            String method = paren >= 0 ? token.substring(0, paren) : token;
            String desc = paren >= 0 ? token.substring(paren) : "";
            String hint = targetInternal.isEmpty() ? token : (targetInternal + "#" + token);
            if (!targetInternal.isEmpty()) {
                String match = findMatchingConflict(targetInternal, method, desc, conflicts);
                if (!match.isEmpty()) {
                    return new FailureClassification(CATEGORY_CONFLICT_METHOD, match, hint);
                }
            }
            return new FailureClassification(CATEGORY_OTHER, "", hint);
        }

        return new FailureClassification(CATEGORY_OTHER, "", "");
    }

    private static String findMatchingConflict(
            String ownerInternal,
            String methodName,
            String desc,
            Set<String> conflicts
    ) {
        if (conflicts == null || conflicts.isEmpty() || ownerInternal.isEmpty() || methodName.isEmpty()) {
            return "";
        }
        if (desc != null && !desc.isEmpty()) {
            String exact = ownerInternal + "#" + methodName + desc;
            if (conflicts.contains(exact)) {
                return exact;
            }
        }
        String prefix = ownerInternal + "#" + methodName + "(";
        for (String c : conflicts) {
            if (c.startsWith(prefix)) {
                return c;
            }
        }
        return "";
    }

    private static String resolveModId(IMixinConfig config) {
        if (config == null) return "<unknown-mod>";
        String reg = CONFIG_TO_MOD_ID.get(config.getName());
        if (reg != null && !reg.isEmpty()) {
            return reg;
        }
        for (String key : new String[]{"fabric-modId", "fabric-mod-id", "modId"}) {
            try {
                Object dec = config.getDecoration(key);
                if (dec != null) return String.valueOf(dec);
            } catch (Throwable ignored) {}
        }
        return config.getName();
    }

    private static String extractTargetClass(String msg, IMixinInfo mixin) {
        if (msg != null) {
            Matcher m = TARGET_CLASS_NOT_FOUND_RE.matcher(msg);
            if (m.find()) {
                return m.group(1).replace('/', '.');
            }
            Matcher m2 = CLASS_COLON_METHOD_RE.matcher(msg);
            if (m2.find()) {
                return m2.group(1).replace('/', '.');
            }
        }
        if (mixin != null) {
            try {
                List<String> targets = mixin.getTargetClasses();
                if (targets != null && !targets.isEmpty()) {
                    return targets.get(0).replace('/', '.');
                }
            } catch (Throwable ignored) {}
        }
        return "";
    }

    private static String fullThrowableMessage(Throwable th) {
        if (th == null) return "";
        StringBuilder sb = new StringBuilder();
        Throwable cur = th;
        int depth = 0;
        while (cur != null && depth < 5) {
            if (cur.getMessage() != null && !cur.getMessage().isEmpty()) {
                if (!sb.isEmpty()) sb.append(" | caused by: ");
                sb.append(cur.getMessage());
            }
            cur = cur.getCause();
            depth++;
        }
        return sb.toString();
    }
}
