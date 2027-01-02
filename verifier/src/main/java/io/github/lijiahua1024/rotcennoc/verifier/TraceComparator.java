package io.github.lijiahua1024.rotcennoc.verifier;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/** Compares a trace from the side under test with the trace of real Forge. */
public final class TraceComparator {
    private final List<Rule> rules;
    private final int[] hits;
    private final IntermediaryClassNames actualIntermediaryMappings;

    public TraceComparator(List<Rule> rules) {
        this(rules, IntermediaryClassNames.EMPTY);
    }

    TraceComparator(List<Rule> rules, IntermediaryClassNames actualIntermediaryMappings) {
        this.rules = List.copyOf(rules);
        this.hits = new int[rules.size()];
        this.actualIntermediaryMappings = actualIntermediaryMappings == null
                ? IntermediaryClassNames.EMPTY
                : actualIntermediaryMappings;
    }

    public Verdict compare(Trace forge, Trace actual) {
        String scenario = forge.scenario();
        if (forge.status() != Trace.Status.COMPLETED) {
            return Verdict.invalid(scenario, Verdict.Cause.CRASHED, "Forge run crashed: " + forge.error());
        }
        if (forge.entries().isEmpty()) {
            return Verdict.invalid(scenario, Verdict.Cause.EMPTY, "Forge run recorded nothing");
        }
        if (!scenario.equals(actual.scenario()) || forge.seed() != actual.seed()) {
            return Verdict.fail(scenario, Verdict.Cause.HEADER, "Different run: forge " + scenario + " seed " + forge.seed()
                    + ", actual " + actual.scenario() + " seed " + actual.seed());
        }

        // Only rewrite Fabric Intermediary names on the actual (Artynis) side during parity checks;
        // the real Forge side is never rewritten.
        Map<String, List<Trace.Entry>> left = Normalizer.normalize(forge, rules, hits, IntermediaryClassNames.EMPTY);
        Map<String, List<Trace.Entry>> right = Normalizer.normalize(actual, rules, hits, actualIntermediaryMappings);
        TreeSet<String> channels = new TreeSet<>(left.keySet());
        channels.addAll(right.keySet());

        // Channels are independent, so report the difference that Forge reached first.
        TreeMap<Integer, Verdict> found = new TreeMap<>();
        for (String channel : channels) {
            compareChannel(scenario, channel, left.getOrDefault(channel, List.of()),
                    right.getOrDefault(channel, List.of()), found);
        }
        Verdict first = found.isEmpty() ? null : found.firstEntry().getValue();
        if (actual.status() != Trace.Status.COMPLETED) {
            return Verdict.fail(scenario, Verdict.Cause.CRASHED, "Crashed: " + actual.error()
                    + (first == null ? "" : "\n" + first.detail()));
        }
        return first == null ? Verdict.pass(scenario) : first;
    }

    private static void compareChannel(String scenario, String channel, List<Trace.Entry> left, List<Trace.Entry> right,
                                       Map<Integer, Verdict> found) {
        for (int i = 0; i < Math.max(left.size(), right.size()); i++) {
            Trace.Entry l = at(left, i);
            Trace.Entry r = at(right, i);
            String difference = difference(l, r);
            if (difference == null) {
                continue;
            }
            Trace.Entry nextLeft = at(left, i + 1);
            Trace.Entry nextRight = at(right, i + 1);
            boolean forgeEntryComesNext = l != null && nextRight != null && difference(l, nextRight) == null;
            boolean actualEntryWasNext = r != null && nextLeft != null && difference(nextLeft, r) == null;
            Verdict.Cause cause;
            if (l == null) {
                cause = Verdict.Cause.EXTRA_ENTRY;
            } else if (r == null) {
                cause = Verdict.Cause.MISSING_ENTRY;
            } else if (forgeEntryComesNext && actualEntryWasNext) {
                cause = Verdict.Cause.SWAPPED;
            } else if (forgeEntryComesNext && right.size() > left.size()) {
                cause = Verdict.Cause.EXTRA_ENTRY;
            } else if (actualEntryWasNext && left.size() > right.size()) {
                cause = Verdict.Cause.MISSING_ENTRY;
            } else {
                cause = Verdict.Cause.VALUE;
            }
            String detail = "Channel " + channel + ", entry " + i + ": " + difference
                    + "\n  previous: " + (i == 0 ? "(start)" : describe(at(left, i - 1)))
                    + "\n  forge:    " + describe(l)
                    + "\n  actual:   " + describe(r);
            found.putIfAbsent(l != null ? l.index() : Integer.MAX_VALUE, Verdict.fail(scenario, cause, detail));
            return;
        }
    }

    private static Trace.Entry at(List<Trace.Entry> entries, int i) {
        return i < entries.size() ? entries.get(i) : null;
    }

    private static String describe(Trace.Entry entry) {
        return entry == null ? "(nothing)"
                : "line " + (entry.index() + 2) + ", tick " + entry.tick() + ", " + entry.label() + " " + entry.data();
    }

    /** Describes the first difference, or returns null when both entries match. */
    private static String difference(Trace.Entry left, Trace.Entry right) {
        if (left == null || right == null) {
            return left == null ? "not present in Forge" : "missing";
        }
        if (!left.kind().equals(right.kind()) || !left.name().equals(right.name())) {
            return left.label() + " became " + right.label();
        }
        if (left.tick() != right.tick()) {
            return left.label() + " moved from tick " + left.tick() + " to " + right.tick();
        }
        return difference("data", left.data(), right.data());
    }

    private static String difference(String path, JsonElement left, JsonElement right) {
        String leftType = Normalizer.type(left);
        String rightType = Normalizer.type(right);
        if (!leftType.equals(rightType)) {
            return path + ": " + leftType + " " + left + " became " + rightType + " " + right;
        }
        if (left.isJsonNull()) {
            return null;
        }
        if (left.isJsonObject()) {
            JsonObject l = left.getAsJsonObject();
            JsonObject r = right.getAsJsonObject();
            TreeSet<String> keys = new TreeSet<>(l.keySet());
            keys.addAll(r.keySet());
            for (String key : keys) {
                String child = path + "/" + key;
                if (!r.has(key)) {
                    return child + ": missing, Forge has " + l.get(key);
                }
                if (!l.has(key)) {
                    return child + ": not present in Forge, found " + r.get(key);
                }
                String found = difference(child, l.get(key), r.get(key));
                if (found != null) {
                    return found;
                }
            }
            return null;
        }
        if (left.isJsonArray()) {
            JsonArray l = left.getAsJsonArray();
            JsonArray r = right.getAsJsonArray();
            for (int i = 0; i < Math.min(l.size(), r.size()); i++) {
                String found = difference(path + "/" + i, l.get(i), r.get(i));
                if (found != null) {
                    return found;
                }
            }
            return l.size() == r.size() ? null : path + ": length " + l.size() + " became " + r.size();
        }
        // Compared as written: Gson's own equality treats 1 and 1.0 as equal and rounds large longs.
        return left.getAsString().equals(right.getAsString()) ? null : path + ": " + left + " became " + right;
    }

    /** How many fields each rule matched so far on both sides together, in rule order. */
    public int[] ruleHits() {
        return hits.clone();
    }
}
