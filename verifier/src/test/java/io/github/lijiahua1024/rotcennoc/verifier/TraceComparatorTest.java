package io.github.lijiahua1024.rotcennoc.verifier;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TraceComparatorTest {
    private static final Rule UUID_ALIAS = new Rule("event", "Hurt", "uuid", Rule.Mode.ALIAS, "entity", "random per run");

    private static Trace.Entry entry(String channel, long tick, String name, String data) {
        return new Trace.Entry(0, channel, tick, "event", name, JsonParser.parseString(data).getAsJsonObject());
    }

    private static Trace trace(Trace.Status status, List<Trace.Entry> entries) {
        List<Trace.Entry> indexed = new ArrayList<>();
        for (Trace.Entry e : entries) {
            indexed.add(new Trace.Entry(indexed.size(), e.channel(), e.tick(), e.kind(), e.name(), e.data()));
        }
        return new Trace("s", 1, "side", indexed, status, status == Trace.Status.CRASHED ? "boom" : null);
    }

    private static Trace trace(Trace.Entry... entries) {
        return trace(Trace.Status.COMPLETED, List.of(entries));
    }

    private static Trace hurt(String... data) {
        return trace(Trace.Status.COMPLETED, List.of(data).stream().map(d -> entry("server", 0, "Hurt", d)).toList());
    }

    private static Verdict compare(Trace forge, Trace actual, Rule... rules) {
        return new TraceComparator(List.of(rules)).compare(forge, actual);
    }

    private static void assertFails(Verdict.Cause cause, String detailPart, Verdict verdict) {
        assertEquals(Verdict.Outcome.FAIL, verdict.outcome(), verdict.detail());
        assertEquals(cause, verdict.cause(), verdict.detail());
        assertTrue(verdict.detail().contains(detailPart), verdict.detail());
    }

    @Test
    void identicalTracesPass() {
        assertEquals(Verdict.Outcome.PASS, compare(hurt("{\"a\":1}"), hurt("{\"a\":1}")).outcome());
    }

    @Test
    void fieldOrderDoesNotMatter() {
        assertEquals(Verdict.Outcome.PASS, compare(hurt("{\"a\":1,\"b\":2}"), hurt("{\"b\":2,\"a\":1}")).outcome());
    }

    @Test
    void locatesChangedValue() {
        assertFails(Verdict.Cause.VALUE, "entry 1: data/pos/2: 5 became 6",
                compare(hurt("{}", "{\"pos\":[1,2,5]}"), hurt("{}", "{\"pos\":[1,2,6]}")));
    }

    @Test
    void numbersAreComparedAsWritten() {
        assertFails(Verdict.Cause.VALUE, "data/a", compare(hurt("{\"a\":1}"), hurt("{\"a\":1.0}")));
        assertFails(Verdict.Cause.VALUE, "data/a",
                compare(hurt("{\"a\":9007199254740993}"), hurt("{\"a\":9007199254740992}")));
        assertFails(Verdict.Cause.VALUE, "data/a", compare(hurt("{\"a\":1}"), hurt("{\"a\":\"1\"}")));
    }

    @Test
    void absentAndNullDiffer() {
        assertFails(Verdict.Cause.VALUE, "data/a: missing", compare(hurt("{\"a\":null}"), hurt("{}")));
        assertFails(Verdict.Cause.VALUE, "data/a: not present in Forge", compare(hurt("{}"), hurt("{\"a\":null}")));
    }

    @Test
    void locatesMissingExtraAndSwappedEntries() {
        Trace forge = hurt("{\"a\":1}", "{\"a\":2}", "{\"a\":3}");
        assertFails(Verdict.Cause.MISSING_ENTRY, "entry 1", compare(forge, hurt("{\"a\":1}", "{\"a\":3}")));
        assertFails(Verdict.Cause.MISSING_ENTRY, "entry 2", compare(forge, hurt("{\"a\":1}", "{\"a\":2}")));
        assertFails(Verdict.Cause.EXTRA_ENTRY, "entry 1",
                compare(forge, hurt("{\"a\":1}", "{\"a\":1}", "{\"a\":2}", "{\"a\":3}")));
        assertFails(Verdict.Cause.EXTRA_ENTRY, "entry 3",
                compare(forge, hurt("{\"a\":1}", "{\"a\":2}", "{\"a\":3}", "{\"a\":4}")));
        assertFails(Verdict.Cause.SWAPPED, "entry 0", compare(forge, hurt("{\"a\":2}", "{\"a\":1}", "{\"a\":3}")));
    }

    @Test
    void tickAndNameAreCompared() {
        Trace forge = trace(entry("server", 3, "Hurt", "{}"));
        assertFails(Verdict.Cause.VALUE, "from tick 3 to 4", compare(forge, trace(entry("server", 4, "Hurt", "{}"))));
        assertFails(Verdict.Cause.VALUE, "event:Death", compare(forge, trace(entry("server", 3, "Death", "{}"))));
    }

    @Test
    void orderIsOnlyComparedWithinAChannel() {
        Trace.Entry server = entry("server", 0, "Hurt", "{\"uuid\":\"x\"}");
        Trace.Entry network = entry("network", 0, "Hurt", "{\"uuid\":\"y\"}");
        assertEquals(Verdict.Outcome.PASS, compare(trace(server, network), trace(network, server), UUID_ALIAS).outcome());
        assertFails(Verdict.Cause.MISSING_ENTRY, "Channel network", compare(trace(server, network), trace(server)));
        assertFails(Verdict.Cause.EXTRA_ENTRY, "Channel network", compare(trace(server), trace(server, network)));
    }

    @Test
    void aliasKeepsIdentity() {
        Trace forge = hurt("{\"uuid\":\"a\"}", "{\"uuid\":\"b\"}", "{\"uuid\":\"a\"}");
        assertEquals(Verdict.Outcome.PASS,
                compare(forge, hurt("{\"uuid\":\"x\"}", "{\"uuid\":\"y\"}", "{\"uuid\":\"x\"}"), UUID_ALIAS).outcome());
        assertFails(Verdict.Cause.VALUE, "entry 2: data/uuid",
                compare(forge, hurt("{\"uuid\":\"x\"}", "{\"uuid\":\"y\"}", "{\"uuid\":\"y\"}"), UUID_ALIAS));
        assertFails(Verdict.Cause.VALUE, "entry 1: data/uuid",
                compare(forge, hurt("{\"uuid\":\"x\"}", "{\"uuid\":\"x\"}", "{\"uuid\":\"x\"}"), UUID_ALIAS));
    }

    @Test
    void ignoredFieldMustStillExistWithTheSameType() {
        Rule rule = new Rule("event", "Hurt", "items/*/time", Rule.Mode.IGNORE, null, "wall clock");
        Trace forge = hurt("{\"items\":[{\"time\":1,\"n\":1}]}");
        TraceComparator comparator = new TraceComparator(List.of(rule));
        assertEquals(Verdict.Outcome.PASS, comparator.compare(forge, hurt("{\"items\":[{\"time\":2,\"n\":1}]}")).outcome());
        assertArrayEquals(new int[]{2}, comparator.ruleHits());
        assertFails(Verdict.Cause.VALUE, "items/0/n", compare(forge, hurt("{\"items\":[{\"time\":2,\"n\":2}]}"), rule));
        assertFails(Verdict.Cause.VALUE, "time: missing", compare(forge, hurt("{\"items\":[{\"n\":1}]}"), rule));
        assertFails(Verdict.Cause.VALUE, "items/0/time", compare(forge, hurt("{\"items\":[{\"time\":\"2\",\"n\":1}]}"), rule));
    }

    @Test
    void ruleDoesNotReachOtherEntries() {
        Rule rule = new Rule("event", "Death", "a", Rule.Mode.IGNORE, null, "test");
        assertFails(Verdict.Cause.VALUE, "data/a", compare(hurt("{\"a\":1}"), hurt("{\"a\":2}"), rule));
    }

    @Test
    void broadOrUnexplainedRulesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new Rule("*", "Hurt", "a", Rule.Mode.IGNORE, null, "r"));
        assertThrows(IllegalArgumentException.class, () -> new Rule("event", "*", "a", Rule.Mode.IGNORE, null, "r"));
        assertThrows(IllegalArgumentException.class, () -> new Rule("event", "Hurt", "*", Rule.Mode.IGNORE, null, "r"));
        assertThrows(IllegalArgumentException.class, () -> new Rule("event", "Hurt", "*/*", Rule.Mode.IGNORE, null, "r"));
        assertThrows(IllegalArgumentException.class, () -> new Rule("event", "Hurt", "a", Rule.Mode.IGNORE, null, " "));
        assertThrows(IllegalArgumentException.class, () -> new Rule("event", "Hurt", "a", Rule.Mode.ALIAS, null, "r"));
    }

    @Test
    void crashIsNeverAPass() {
        List<Trace.Entry> entries = List.of(entry("server", 0, "Hurt", "{}"));
        Trace ok = trace(Trace.Status.COMPLETED, entries);
        Trace crashed = trace(Trace.Status.CRASHED, entries);
        assertFails(Verdict.Cause.CRASHED, "boom", compare(ok, crashed));
        assertEquals(Verdict.Outcome.INVALID, compare(crashed, ok).outcome());
        assertEquals(Verdict.Outcome.INVALID, compare(crashed, crashed).outcome());
    }

    @Test
    void emptyForgeTraceProvesNothing() {
        assertEquals(Verdict.Outcome.INVALID, compare(trace(), trace()).outcome());
    }

    @Test
    void differentSeedFails() {
        Trace forge = hurt("{}");
        Trace other = new Trace("s", 2, "side", forge.entries(), Trace.Status.COMPLETED, null);
        assertFails(Verdict.Cause.HEADER, "seed 2", compare(forge, other));
    }

    @Test
    void intermediaryNamesMapInLogsAndScenarioDataAndStillCompareStrictly() {
        IntermediaryClassNames mappings = IntermediaryClassNames.of(
                java.util.Map.of(
                        "net.minecraft.class_1863", "net.minecraft.world.item.crafting.RecipeManager",
                        "net.minecraft.class_1937", "net.minecraft.world.level.Level",
                        "net.minecraft.class_5579", "net.minecraft.world.level.entity.PersistentEntitySectionManager",
                        "net.minecraft.class_6335", "net.minecraft.world.entity.Marker",
                        "net.minecraft.class_1707", "net.minecraft.world.inventory.ChestMenu",
                        "net.minecraft.class_3218$class_5526", "net.minecraft.server.level.ServerLevel$EntityCallbacks"
                ),
                java.util.Map.of("method_20705", "apply"),
                java.util.Map.of("field_44006", "LOGGER")
        );

        // 1. Log logger name (Q1112 / Q1341) maps to Mojang and still compares strictly.
        Trace.Entry forgeLog = new Trace.Entry(0, "server", 1, "log", "ERROR",
                JsonParser.parseString("{\"logger\":\"net.minecraft.world.item.crafting.RecipeManager\",\"level\":\"ERROR\",\"message\":\"bad\",\"thrown\":null}").getAsJsonObject());
        Trace.Entry actualMatching = new Trace.Entry(0, "server", 1, "log", "ERROR",
                JsonParser.parseString("{\"logger\":\"net.minecraft.class_1863\",\"level\":\"ERROR\",\"message\":\"bad\",\"thrown\":null}").getAsJsonObject());
        Trace.Entry actualWrongClass = new Trace.Entry(0, "server", 1, "log", "ERROR",
                JsonParser.parseString("{\"logger\":\"net.minecraft.class_1937\",\"level\":\"ERROR\",\"message\":\"bad\",\"thrown\":null}").getAsJsonObject());

        TraceComparator cmp = new TraceComparator(List.of(), mappings);
        assertEquals(Verdict.Outcome.PASS, cmp.compare(trace(forgeLog), trace(actualMatching)).outcome());
        assertFails(Verdict.Cause.VALUE, "net.minecraft.world.level.Level",
                cmp.compare(trace(forgeLog), trace(actualWrongClass)));

        // 2. Log message body with simple class_NNNN name (Q0576) and anonymous inner suffix.
        Trace.Entry forgeMsg = new Trace.Entry(0, "server", 1, "log", "WARN",
                JsonParser.parseString("{\"logger\":\"net.minecraft.world.level.entity.PersistentEntitySectionManager\",\"level\":\"WARN\",\"message\":\"UUID of added entity already exists: Marker['Marker'/2] in RecipeManager$1\",\"thrown\":null}").getAsJsonObject());
        Trace.Entry actualMsg = new Trace.Entry(0, "server", 1, "log", "WARN",
                JsonParser.parseString("{\"logger\":\"net.minecraft.class_5579\",\"level\":\"WARN\",\"message\":\"UUID of added entity already exists: class_6335['Marker'/2] in class_1863$1\",\"thrown\":null}").getAsJsonObject());
        assertEquals(Verdict.Outcome.PASS, cmp.compare(trace(forgeMsg), trace(actualMsg)).outcome());

        // 3. Scenario recorded strings: runtime class name (Q0582), inner class, slash/descriptor, method_, field_.
        Trace forgeData = hurt("{\"containerClass\":\"net.minecraft.world.inventory.ChestMenu\",\"inner\":\"net.minecraft.server.level.ServerLevel$EntityCallbacks\",\"ref\":\"(Lnet/minecraft/world/inventory/ChestMenu;)V apply LOGGER\",\"leaf\":\"EntityCallbacks\"}");
        Trace actualData = hurt("{\"containerClass\":\"net.minecraft.class_1707\",\"inner\":\"net.minecraft.class_3218$class_5526\",\"ref\":\"(Lnet/minecraft/class_1707;)V method_20705 field_44006\",\"leaf\":\"class_5526\"}");
        assertEquals(Verdict.Outcome.PASS, cmp.compare(forgeData, actualData).outcome());

        // Wrong method/field/class still fails after remapping (never ignored).
        Trace actualWrongData = hurt("{\"containerClass\":\"net.minecraft.class_1937\",\"inner\":\"net.minecraft.class_3218$class_5526\",\"ref\":\"(Lnet/minecraft/class_1707;)V method_20705 field_44006\",\"leaf\":\"class_5526\"}");
        assertFails(Verdict.Cause.VALUE, "net.minecraft.world.level.Level", cmp.compare(forgeData, actualWrongData));

        // 4. Forge side (left) is never rewritten, and default comparator (used by revert checks) never rewrites either side.
        Trace forgeWithInter = hurt("{\"containerClass\":\"net.minecraft.class_1707\"}");
        Trace actualWithMoj = hurt("{\"containerClass\":\"net.minecraft.world.inventory.ChestMenu\"}");
        assertFails(Verdict.Cause.VALUE, "data/containerClass", cmp.compare(forgeWithInter, actualWithMoj));
        assertFails(Verdict.Cause.VALUE, "data/containerClass",
                new TraceComparator(List.of()).compare(forgeData, actualData));
    }

    /** Any single change to a random trace must be caught. */
    @Test
    void randomSingleChangesAreCaught() {
        Random random = new Random(20261226);
        for (int round = 0; round < 5000; round++) {
            List<Trace.Entry> entries = new ArrayList<>();
            int size = 1 + random.nextInt(8);
            for (int i = 0; i < size; i++) {
                JsonObject data = new JsonObject();
                data.add("v", randomValue(random, 3));
                data.addProperty("n", i);
                entries.add(new Trace.Entry(0, random.nextBoolean() ? "server" : "network", random.nextInt(3), "event",
                        random.nextBoolean() ? "Hurt" : "Death", data));
            }
            Trace forge = trace(Trace.Status.COMPLETED, entries);
            assertEquals(Verdict.Outcome.PASS, compare(forge, trace(Trace.Status.COMPLETED, entries), UUID_ALIAS).outcome());

            int target = random.nextInt(size);
            Trace.Entry old = entries.get(target);
            switch (random.nextInt(4)) {
                case 0 -> entries.remove(target);
                case 1 -> entries.add(target, old);
                case 2 -> entries.set(target, new Trace.Entry(0, old.channel(), old.tick() + 1, old.kind(), old.name(), old.data()));
                default -> {
                    JsonObject data = old.data().deepCopy();
                    data.add("v", mutate(random, data.get("v")));
                    entries.set(target, new Trace.Entry(0, old.channel(), old.tick(), old.kind(), old.name(), data));
                }
            }
            Verdict verdict = compare(forge, trace(Trace.Status.COMPLETED, entries), UUID_ALIAS);
            assertEquals(Verdict.Outcome.FAIL, verdict.outcome(), "round " + round);
        }
    }

    private static JsonElement randomValue(Random random, int depth) {
        switch (random.nextInt(depth == 0 ? 3 : 5)) {
            case 0:
                return new JsonPrimitive(random.nextLong());
            case 1:
                return new JsonPrimitive(random.nextFloat() + "f");
            case 2:
                return new JsonPrimitive(random.nextBoolean());
            case 3:
                JsonArray array = new JsonArray();
                for (int i = 0; i <= random.nextInt(3); i++) {
                    array.add(randomValue(random, depth - 1));
                }
                return array;
            default:
                JsonObject object = new JsonObject();
                for (int i = 0; i <= random.nextInt(3); i++) {
                    object.add("k" + i, randomValue(random, depth - 1));
                }
                return object;
        }
    }

    private static JsonElement mutate(Random random, JsonElement value) {
        if (value.isJsonArray()) {
            JsonArray array = value.getAsJsonArray();
            int i = random.nextInt(array.size());
            array.set(i, mutate(random, array.get(i)));
            return array;
        }
        if (value.isJsonObject()) {
            JsonObject object = value.getAsJsonObject();
            String key = List.copyOf(object.keySet()).get(random.nextInt(object.size()));
            object.add(key, mutate(random, object.get(key)));
            return object;
        }
        JsonPrimitive primitive = value.getAsJsonPrimitive();
        if (primitive.isBoolean()) {
            return new JsonPrimitive(!primitive.getAsBoolean());
        }
        return primitive.isNumber() ? new JsonPrimitive(primitive.getAsLong() + 1) : new JsonPrimitive(primitive.getAsString() + "0");
    }
}
