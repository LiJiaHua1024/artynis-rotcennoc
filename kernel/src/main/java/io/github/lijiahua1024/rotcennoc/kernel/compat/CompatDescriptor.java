package io.github.lijiahua1024.rotcennoc.kernel.compat;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Immutable parsed representation of {@code META-INF/artynis-compat.json} (schema v1, D30).
 */
public record CompatDescriptor(
        int schemaVersion,
        String id,
        String version,
        String description,
        String environment,
        List<TargetMod> targets,
        List<RuleSpec> rules,
        List<String> mixins,
        List<String> entrypoints
) {
    public static final int SUPPORTED_SCHEMA_VERSION = 1;
    private static final Set<String> VALID_LOADERS = Set.of("any", "fabric", "forge");
    private static final Set<String> VALID_ENVS = Set.of("*", "client", "server");
    private static final Set<String> VALID_RENAME_KINDS = Set.of("class", "method", "field");
    private static final Set<String> VALID_AT_SHIFTS = Set.of("NONE", "BEFORE", "AFTER", "BY");
    private static final Set<String> VALID_EXPAND_ZERO_CONDITIONS = Set.of(
            "LESS_THAN_ZERO",
            "LESS_THAN_OR_EQUAL_TO_ZERO",
            "GREATER_THAN_OR_EQUAL_TO_ZERO",
            "GREATER_THAN_ZERO"
    );

    public record TargetMod(String modId, String loader, String versionRange) {}

    public sealed interface RuleSpec permits RetargetInjectionRule, SkipInjectionRule, KeepVanillaRule, RenameRule {
        String type();
    }

    public record AtData(
            String value,
            String target,
            Integer ordinal,
            Integer opcode,
            String shift,
            Integer by,
            String slice,
            List<String> args
    ) {}

    public record SliceData(String id, AtData from, AtData to) {}

    public record ConstantData(
            Integer intValue,
            Float floatValue,
            Long longValue,
            Double doubleValue,
            String stringValue,
            String classValue,
            Boolean nullValue,
            Integer ordinal,
            String slice,
            List<String> expandZeroConditions
    ) {}

    public record LocalParamData(int paramIndex, Integer index, Integer ordinal) {}

    public record RetargetInjectionRule(
            String mixin,
            String handler,
            String handlerDesc,
            String annotation,
            List<String> methods,
            List<AtData> ats,
            List<SliceData> slices,
            List<ConstantData> constants,
            String convertTo,
            Integer variableIndex,
            Integer variableOrdinal,
            List<LocalParamData> localParams,
            Boolean cancellable,
            Integer require
    ) implements RuleSpec {
        @Override public String type() { return "retarget_injection"; }
    }

    public record SkipInjectionRule(
            String mixin,
            String handler,
            String handlerDesc,
            String annotation,
            String reason
    ) implements RuleSpec {
        @Override public String type() { return "skip_injection"; }
    }

    public record KeepVanillaRule(
            String targetClass,
            String method,
            String field,
            String reason
    ) implements RuleSpec {
        @Override public String type() { return "keep_vanilla"; }
    }

    public record RenameRule(
            List<String> scope,
            String kind,
            String owner,
            String from,
            String desc,
            String to
    ) implements RuleSpec {
        @Override public String type() { return "rename"; }
    }

    public static CompatDescriptor parse(String jsonText, String sourceLabel) {
        if (jsonText == null || jsonText.isBlank()) {
            throw new IllegalArgumentException("Empty compat descriptor in " + sourceLabel);
        }
        JsonElement rootEl = JsonParser.parseString(jsonText);
        if (!rootEl.isJsonObject()) {
            throw new IllegalArgumentException("Compat descriptor root must be a JSON object in " + sourceLabel);
        }
        JsonObject root = rootEl.getAsJsonObject();

        int schemaVer = reqInt(root, "schema_version", sourceLabel);
        if (schemaVer != SUPPORTED_SCHEMA_VERSION) {
            throw new IllegalArgumentException("Unsupported schema_version " + schemaVer + " in " + sourceLabel
                    + " (supported: " + SUPPORTED_SCHEMA_VERSION + ")");
        }
        String id = reqNonBlankString(root, "id", sourceLabel);
        String version = optString(root, "version", "0.0.0");
        String description = optString(root, "description", "");
        String env = optString(root, "environment", "*").toLowerCase(Locale.ROOT);
        if (!VALID_ENVS.contains(env)) {
            throw new IllegalArgumentException("Invalid environment '" + env + "' in " + sourceLabel);
        }

        if (!root.has("targets") || !root.get("targets").isJsonArray()) {
            throw new IllegalArgumentException("Missing required 'targets' array in " + sourceLabel);
        }
        List<TargetMod> targets = new ArrayList<>();
        for (JsonElement el : root.getAsJsonArray("targets")) {
            if (!el.isJsonObject()) {
                throw new IllegalArgumentException("Each entry in 'targets' must be an object in " + sourceLabel);
            }
            JsonObject to = el.getAsJsonObject();
            String modId = reqNonBlankString(to, "mod_id", sourceLabel + ":targets");
            String loader = optString(to, "loader", "any").toLowerCase(Locale.ROOT);
            if (!VALID_LOADERS.contains(loader)) {
                throw new IllegalArgumentException("Invalid loader '" + loader + "' for target '" + modId + "' in " + sourceLabel);
            }
            String range = reqNonBlankString(to, "version_range", sourceLabel + ":targets[" + modId + "]");
            targets.add(new TargetMod(modId, loader, range));
        }
        if (targets.isEmpty()) {
            throw new IllegalArgumentException("'targets' must contain at least one target mod in " + sourceLabel);
        }

        List<RuleSpec> rules = new ArrayList<>();
        if (root.has("rules")) {
            if (!root.get("rules").isJsonArray()) {
                throw new IllegalArgumentException("'rules' must be an array in " + sourceLabel);
            }
            int idx = 0;
            for (JsonElement el : root.getAsJsonArray("rules")) {
                if (!el.isJsonObject()) {
                    throw new IllegalArgumentException("Rule #" + idx + " must be a JSON object in " + sourceLabel);
                }
                rules.add(parseRule(el.getAsJsonObject(), sourceLabel + ":rules[" + idx + "]"));
                idx++;
            }
        }

        List<String> mixins = readStringList(root, "mixins", sourceLabel);
        List<String> entrypoints = readStringList(root, "entrypoints", sourceLabel);

        return new CompatDescriptor(
                schemaVer,
                id,
                version,
                description,
                env,
                Collections.unmodifiableList(targets),
                Collections.unmodifiableList(rules),
                Collections.unmodifiableList(mixins),
                Collections.unmodifiableList(entrypoints)
        );
    }

    private static RuleSpec parseRule(JsonObject o, String ctx) {
        String type = reqNonBlankString(o, "type", ctx);
        return switch (type) {
            case "retarget_injection" -> parseRetargetRule(o, ctx);
            case "skip_injection" -> parseSkipRule(o, ctx);
            case "keep_vanilla" -> parseKeepVanillaRule(o, ctx);
            case "rename" -> parseRenameRule(o, ctx);
            default -> throw new IllegalArgumentException("Unknown compat rule type '" + type + "' at " + ctx);
        };
    }

    private static RetargetInjectionRule parseRetargetRule(JsonObject o, String ctx) {
        String mixin = reqNonBlankString(o, "mixin", ctx);
        String handler = reqNonBlankString(o, "handler", ctx);
        String handlerDesc = optNullableString(o, "handler_desc");
        String annotation = optNullableString(o, "annotation");
        if (annotation != null && !CompatRuleEngine.isValidInjectorAnnotationSpec(annotation)) {
            throw new IllegalArgumentException("Invalid injector 'annotation' value '" + annotation + "' at " + ctx);
        }
        List<String> methods = readStringOrList(o, "method", ctx);

        List<AtData> ats = null;
        if (o.has("at") && !o.get("at").isJsonNull()) {
            ats = new ArrayList<>();
            JsonElement ae = o.get("at");
            if (ae.isJsonObject()) {
                ats.add(parseAt(ae.getAsJsonObject(), ctx + ".at"));
            } else if (ae.isJsonArray()) {
                for (JsonElement item : ae.getAsJsonArray()) {
                    if (!item.isJsonObject()) {
                        throw new IllegalArgumentException("'at' array element must be an object at " + ctx);
                    }
                    ats.add(parseAt(item.getAsJsonObject(), ctx + ".at[]"));
                }
            } else {
                throw new IllegalArgumentException("'at' must be an object or array at " + ctx);
            }
            ats = Collections.unmodifiableList(ats);
        }

        List<SliceData> slices = null;
        if (o.has("slice") && !o.get("slice").isJsonNull()) {
            slices = new ArrayList<>();
            JsonElement se = o.get("slice");
            if (se.isJsonObject()) {
                slices.add(parseSlice(se.getAsJsonObject(), ctx + ".slice"));
            } else if (se.isJsonArray()) {
                for (JsonElement item : se.getAsJsonArray()) {
                    if (!item.isJsonObject()) {
                        throw new IllegalArgumentException("'slice' array element must be an object at " + ctx);
                    }
                    slices.add(parseSlice(item.getAsJsonObject(), ctx + ".slice[]"));
                }
            } else {
                throw new IllegalArgumentException("'slice' must be an object or array at " + ctx);
            }
            slices = Collections.unmodifiableList(slices);
        }

        List<ConstantData> constants = null;
        if (o.has("constant") && !o.get("constant").isJsonNull()) {
            constants = new ArrayList<>();
            JsonElement ce = o.get("constant");
            if (ce.isJsonObject()) {
                constants.add(parseConstant(ce.getAsJsonObject(), ctx + ".constant"));
            } else if (ce.isJsonArray()) {
                for (JsonElement item : ce.getAsJsonArray()) {
                    if (!item.isJsonObject()) {
                        throw new IllegalArgumentException("'constant' array element must be an object at " + ctx);
                    }
                    constants.add(parseConstant(item.getAsJsonObject(), ctx + ".constant[]"));
                }
            } else {
                throw new IllegalArgumentException("'constant' must be an object or array at " + ctx);
            }
            constants = Collections.unmodifiableList(constants);
        }

        String convertTo = optNullableString(o, "convert_to");
        if (convertTo != null && !CompatRuleEngine.isValidInjectorAnnotationSpec(convertTo)) {
            throw new IllegalArgumentException("Invalid 'convert_to' injector annotation '" + convertTo + "' at " + ctx);
        }
        Integer varIdx = optNullableInt(o, "variable_index");
        Integer varOrd = optNullableInt(o, "variable_ordinal");

        List<LocalParamData> localParams = null;
        if (o.has("local_params") && !o.get("local_params").isJsonNull()) {
            if (!o.get("local_params").isJsonArray()) {
                throw new IllegalArgumentException("'local_params' must be an array at " + ctx);
            }
            localParams = new ArrayList<>();
            for (JsonElement item : o.getAsJsonArray("local_params")) {
                JsonObject lo = item.getAsJsonObject();
                int pIdx = reqInt(lo, "param_index", ctx + ".local_params");
                localParams.add(new LocalParamData(pIdx, optNullableInt(lo, "index"), optNullableInt(lo, "ordinal")));
            }
            localParams = Collections.unmodifiableList(localParams);
        }

        Boolean cancellable = o.has("cancellable") && o.get("cancellable").isJsonPrimitive()
                ? o.get("cancellable").getAsBoolean() : null;
        Integer require = optNullableInt(o, "require");

        if (methods == null && ats == null && slices == null && constants == null
                && convertTo == null && varIdx == null && varOrd == null && localParams == null
                && cancellable == null && require == null) {
            throw new IllegalArgumentException("retarget_injection must specify at least one mutation field at " + ctx);
        }

        return new RetargetInjectionRule(
                mixin, handler, handlerDesc, annotation, methods, ats, slices, constants,
                convertTo, varIdx, varOrd, localParams, cancellable, require
        );
    }

    private static AtData parseAt(JsonObject o, String ctx) {
        String value = reqNonBlankString(o, "value", ctx);
        String target = optNullableString(o, "target");
        Integer ordinal = optNullableInt(o, "ordinal");
        Integer opcode = optNullableInt(o, "opcode");
        String shift = optNullableString(o, "shift");
        if (shift != null) {
            shift = shift.trim().toUpperCase(Locale.ROOT);
            if (!VALID_AT_SHIFTS.contains(shift)) {
                throw new IllegalArgumentException("Invalid At.Shift '" + shift + "' at " + ctx);
            }
        }
        Integer by = optNullableInt(o, "by");
        String slice = optNullableString(o, "slice");
        List<String> args = readStringList(o, "args", ctx);
        return new AtData(value, target, ordinal, opcode, shift, by, slice, Collections.unmodifiableList(args));
    }

    private static SliceData parseSlice(JsonObject o, String ctx) {
        String id = optString(o, "id", "");
        AtData from = o.has("from") && o.get("from").isJsonObject()
                ? parseAt(o.getAsJsonObject("from"), ctx + ".from") : null;
        AtData to = o.has("to") && o.get("to").isJsonObject()
                ? parseAt(o.getAsJsonObject("to"), ctx + ".to") : null;
        return new SliceData(id, from, to);
    }

    private static ConstantData parseConstant(JsonObject o, String ctx) {
        Integer iv = optNullableInt(o, "int_value");
        Float fv = o.has("float_value") && o.get("float_value").isJsonPrimitive()
                ? o.get("float_value").getAsFloat() : null;
        Long lv = o.has("long_value") && o.get("long_value").isJsonPrimitive()
                ? o.get("long_value").getAsLong() : null;
        Double dv = o.has("double_value") && o.get("double_value").isJsonPrimitive()
                ? o.get("double_value").getAsDouble() : null;
        String sv = optNullableString(o, "string_value");
        String cv = optNullableString(o, "class_value");
        Boolean nv = o.has("null_value") && o.get("null_value").isJsonPrimitive()
                ? o.get("null_value").getAsBoolean() : null;
        Integer ord = optNullableInt(o, "ordinal");
        String slice = optNullableString(o, "slice");
        List<String> rawEzc = readStringList(o, "expand_zero_conditions", ctx);
        List<String> ezc = new ArrayList<>(rawEzc.size());
        for (String c : rawEzc) {
            String norm = c.trim().toUpperCase(Locale.ROOT);
            if (!VALID_EXPAND_ZERO_CONDITIONS.contains(norm)) {
                throw new IllegalArgumentException("Invalid Constant.Condition '" + c + "' at " + ctx);
            }
            ezc.add(norm);
        }
        return new ConstantData(iv, fv, lv, dv, sv, cv, nv, ord, slice, Collections.unmodifiableList(ezc));
    }

    private static SkipInjectionRule parseSkipRule(JsonObject o, String ctx) {
        String mixin = reqNonBlankString(o, "mixin", ctx);
        String handler = optNullableString(o, "handler");
        String handlerDesc = optNullableString(o, "handler_desc");
        String annotation = optNullableString(o, "annotation");
        if (annotation != null && !CompatRuleEngine.isValidInjectorAnnotationSpec(annotation)) {
            throw new IllegalArgumentException("Invalid injector 'annotation' value '" + annotation + "' at " + ctx);
        }
        String reason = optString(o, "reason", "compat skip_injection");
        return new SkipInjectionRule(mixin, handler, handlerDesc, annotation, reason);
    }

    private static KeepVanillaRule parseKeepVanillaRule(JsonObject o, String ctx) {
        String targetClass = reqNonBlankString(o, "target_class", ctx);
        String method = optNullableString(o, "method");
        String field = optNullableString(o, "field");
        if ((method == null || method.isBlank()) && (field == null || field.isBlank())) {
            throw new IllegalArgumentException("keep_vanilla requires either 'method' or 'field' at " + ctx);
        }
        String reason = optString(o, "reason", "compat keep_vanilla");
        return new KeepVanillaRule(targetClass, method, field, reason);
    }

    private static RenameRule parseRenameRule(JsonObject o, String ctx) {
        List<String> scope = readStringOrList(o, "scope", ctx);
        if (scope == null || scope.isEmpty()) {
            throw new IllegalArgumentException("rename requires non-empty 'scope' at " + ctx);
        }
        String kind = reqNonBlankString(o, "kind", ctx).toLowerCase(Locale.ROOT);
        if (!VALID_RENAME_KINDS.contains(kind)) {
            throw new IllegalArgumentException("Invalid rename kind '" + kind + "' at " + ctx);
        }
        String owner = optNullableString(o, "owner");
        if (!"class".equals(kind) && (owner == null || owner.isBlank())) {
            throw new IllegalArgumentException("rename kind='" + kind + "' requires 'owner' at " + ctx);
        }
        String from = reqNonBlankString(o, "from", ctx);
        String desc = optNullableString(o, "desc");
        String to = reqNonBlankString(o, "to", ctx);
        return new RenameRule(Collections.unmodifiableList(scope), kind, owner, from, desc, to);
    }

    private static int reqInt(JsonObject o, String key, String ctx) {
        if (!o.has(key) || !o.get(key).isJsonPrimitive()) {
            throw new IllegalArgumentException("Missing required integer '" + key + "' at " + ctx);
        }
        return o.get(key).getAsInt();
    }

    private static Integer optNullableInt(JsonObject o, String key) {
        if (!o.has(key) || o.get(key).isJsonNull()) return null;
        return o.get(key).getAsInt();
    }

    private static String reqNonBlankString(JsonObject o, String key, String ctx) {
        if (!o.has(key) || !o.get(key).isJsonPrimitive()) {
            throw new IllegalArgumentException("Missing required string '" + key + "' at " + ctx);
        }
        String v = o.get(key).getAsString().trim();
        if (v.isEmpty()) {
            throw new IllegalArgumentException("String '" + key + "' must not be blank at " + ctx);
        }
        return v;
    }

    private static String optString(JsonObject o, String key, String def) {
        if (!o.has(key) || !o.get(key).isJsonPrimitive()) return def;
        return o.get(key).getAsString();
    }

    private static String optNullableString(JsonObject o, String key) {
        if (!o.has(key) || o.get(key).isJsonNull() || !o.get(key).isJsonPrimitive()) return null;
        String s = o.get(key).getAsString();
        return s.isEmpty() ? null : s;
    }

    private static List<String> readStringList(JsonObject o, String key, String ctx) {
        if (!o.has(key) || o.get(key).isJsonNull()) return List.of();
        if (!o.get(key).isJsonArray()) {
            throw new IllegalArgumentException("'" + key + "' must be an array at " + ctx);
        }
        List<String> out = new ArrayList<>();
        JsonArray arr = o.getAsJsonArray(key);
        for (JsonElement el : arr) {
            if (!el.isJsonPrimitive()) {
                throw new IllegalArgumentException("'" + key + "' elements must be strings at " + ctx);
            }
            String s = el.getAsString().trim();
            if (!s.isEmpty()) out.add(s);
        }
        return out;
    }

    private static List<String> readStringOrList(JsonObject o, String key, String ctx) {
        if (!o.has(key) || o.get(key).isJsonNull()) return null;
        JsonElement el = o.get(key);
        if (el.isJsonPrimitive()) {
            String s = el.getAsString().trim();
            return s.isEmpty() ? List.of() : List.of(s);
        }
        if (el.isJsonArray()) {
            return Collections.unmodifiableList(readStringList(o, key, ctx));
        }
        throw new IllegalArgumentException("'" + key + "' must be a string or string array at " + ctx);
    }
}
