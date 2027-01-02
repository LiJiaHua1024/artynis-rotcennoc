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
    private final IntermediaryClassNames intermediaryMappings;
    private final Map<String, Map<String, Integer>> aliases = new HashMap<>();

    private Normalizer(List<Rule> rules, int[] hits, IntermediaryClassNames intermediaryMappings) {
        this.rules = rules;
        this.hits = hits;
        this.intermediaryMappings = intermediaryMappings == null ? IntermediaryClassNames.EMPTY : intermediaryMappings;
    }

    /** @param hits incremented per rule for every field it matched */
    static Map<String, List<Trace.Entry>> normalize(Trace trace, List<Rule> rules, int[] hits) {
        return normalize(trace, rules, hits, IntermediaryClassNames.EMPTY);
    }

    /** @param hits incremented per rule for every field it matched */
    static Map<String, List<Trace.Entry>> normalize(
            Trace trace, List<Rule> rules, int[] hits, IntermediaryClassNames intermediaryMappings
    ) {
        Map<String, List<Trace.Entry>> channels = new TreeMap<>();
        for (Trace.Entry entry : trace.entries()) {
            channels.computeIfAbsent(entry.channel(), c -> new ArrayList<>()).add(entry);
        }
        // Aliases are numbered channel by channel, so interleaving between channels cannot change them.
        Normalizer normalizer = new Normalizer(rules, hits, intermediaryMappings);
        for (List<Trace.Entry> entries : channels.values()) {
            entries.replaceAll(e -> {
                String name = normalizer.intermediaryMappings.isEmpty()
                        ? e.name()
                        : normalizer.intermediaryMappings.remapText(e.name());
                return new Trace.Entry(e.index(), e.channel(), e.tick(), e.kind(), name,
                        (JsonObject) normalizer.rewrite(e, e.data(), new ArrayDeque<>()));
            });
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
            if (!intermediaryMappings.isEmpty()
                    && value instanceof JsonPrimitive p
                    && p.isString()) {
                String raw = p.getAsString();
                String mapped = intermediaryMappings.remapText(raw);
                if (!mapped.equals(raw)) {
                    return new JsonPrimitive(mapped);
                }
            }
        }
        if (value instanceof JsonObject object) {
            JsonObject copy = new JsonObject();
            // Sorted after optional key remapping so that field order never affects alias numbering.
            TreeMap<String, Map.Entry<String, JsonElement>> ordered = new TreeMap<>();
            for (Map.Entry<String, JsonElement> field : object.asMap().entrySet()) {
                String rawKey = field.getKey();
                String mappedKey = intermediaryMappings.isEmpty()
                        ? rawKey
                        : intermediaryMappings.remapText(rawKey);
                String targetKey = ordered.containsKey(mappedKey) ? rawKey : mappedKey;
                ordered.put(targetKey, field);
            }
            for (Map.Entry<String, Map.Entry<String, JsonElement>> field : ordered.entrySet()) {
                copy.add(field.getKey(), descend(entry, field.getValue().getValue(), path, field.getKey()));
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
