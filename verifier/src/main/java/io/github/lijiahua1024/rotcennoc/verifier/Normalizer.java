package io.github.lijiahua1024.rotcennoc.verifier;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Applies the rules to one trace and groups its entries by channel. */
final class Normalizer {
    private final List<Rule> rules;
    private final int[] hits;
    private final Map<String, String> loggerClassMap;
    private final Map<String, Map<String, Integer>> aliases = new HashMap<>();

    private Normalizer(List<Rule> rules, int[] hits, Map<String, String> loggerClassMap) {
        this.rules = rules;
        this.hits = hits;
        this.loggerClassMap = loggerClassMap == null ? Map.of() : loggerClassMap;
    }

    /** @param hits incremented per rule for every field it matched */
    static Map<String, List<Trace.Entry>> normalize(Trace trace, List<Rule> rules, int[] hits) {
        return normalize(trace, rules, hits, Map.of());
    }

    /** @param hits incremented per rule for every field it matched */
    static Map<String, List<Trace.Entry>> normalize(
            Trace trace, List<Rule> rules, int[] hits, Map<String, String> loggerClassMap
    ) {
        Map<String, List<Trace.Entry>> channels = new TreeMap<>();
        for (Trace.Entry entry : trace.entries()) {
            channels.computeIfAbsent(entry.channel(), c -> new ArrayList<>()).add(entry);
        }
        // Aliases are numbered channel by channel, so interleaving between channels cannot change them.
        Normalizer normalizer = new Normalizer(rules, hits, loggerClassMap);
        for (List<Trace.Entry> entries : channels.values()) {
            entries.replaceAll(e -> new Trace.Entry(e.index(), e.channel(), e.tick(), e.kind(), e.name(),
                    (JsonObject) normalizer.rewrite(e, e.data(), new ArrayDeque<>())));
        }
        return channels;
    }

    private JsonElement rewrite(Trace.Entry entry, JsonElement value, Deque<String> path) {
        if (!path.isEmpty()) {
            List<String> fieldPath = List.copyOf(path);
            for (int i = 0; i < rules.size(); i++) {
                if (rules.get(i).matches(entry, fieldPath)) {
                    hits[i]++;
                    return replacement(rules.get(i), value);
                }
            }
            if ("log".equals(entry.kind())
                    && fieldPath.size() == 1
                    && "logger".equals(fieldPath.get(0))
                    && value instanceof JsonPrimitive p
                    && p.isString()) {
                String raw = p.getAsString();
                String mapped = IntermediaryClassNames.toMojang(raw, loggerClassMap);
                if (!mapped.equals(raw)) {
                    return new JsonPrimitive(mapped);
                }
            }
        }
        if (value instanceof JsonObject object) {
            JsonObject copy = new JsonObject();
            // Sorted, so that field order never affects alias numbering.
            for (Map.Entry<String, JsonElement> field : new TreeMap<>(object.asMap()).entrySet()) {
                copy.add(field.getKey(), descend(entry, field.getValue(), path, field.getKey()));
            }
            return copy;
        }
        if (value instanceof JsonArray array) {
            JsonArray copy = new JsonArray();
            for (int i = 0; i < array.size(); i++) {
                copy.add(descend(entry, array.get(i), path, Integer.toString(i)));
            }
            return copy;
        }
        return value;
    }

    private JsonElement descend(Trace.Entry entry, JsonElement value, Deque<String> path, String step) {
        path.addLast(step);
        JsonElement result = rewrite(entry, value, path);
        path.removeLast();
        return result;
    }

    private JsonElement replacement(Rule rule, JsonElement value) {
        JsonObject marker = new JsonObject();
        marker.addProperty("$type", type(value));
        if (rule.mode() == Rule.Mode.ALIAS) {
            Map<String, Integer> known = aliases.computeIfAbsent(rule.domain(), d -> new HashMap<>());
            marker.addProperty("$alias", rule.domain() + "#" + known.computeIfAbsent(value.toString(), v -> known.size()));
        }
        return marker;
    }

    static String type(JsonElement value) {
        if (value instanceof JsonPrimitive p) {
            return p.isString() ? "string" : p.isBoolean() ? "boolean" : "number";
        }
        return value.isJsonObject() ? "object" : value.isJsonArray() ? "array" : "null";
    }
}
