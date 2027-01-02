package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraftforge.common.util.DummySavedData;

/**
 * Q1375: {@code net/minecraft/world/level/storage/DimensionDataStorage#get}.
 *
 * <p>Covers both Forge changes:
 * <ul>
 *   <li>#1.1: {@code if (saveddata == DummySavedData.DUMMY) return null;}</li>
 *   <li>#1.2: {@code else if (saveddata == null) { cache.put(name, DummySavedData.DUMMY); return null; }}</li>
 * </ul>
 */
public final class Q1375Scenario implements QuestionScenario {
    private static final String KEY_MISSING = "q1375_missing_probe";
    private static final String KEY_PRESENT = "q1375_present_probe";

    @Override
    public String questionId() {
        return "Q1375";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerLevel targetLevel = server.getLevel(Level.END);
        if (targetLevel == null) {
            targetLevel = level;
        }
        DimensionDataStorage storage = targetLevel.getDataStorage();

        // Flush any dirty vanilla saved data first so save-probe observes only DummySavedData presence.
        DummySavedData.DUMMY.setDirty(false);
        storage.save();

        try {
            // Baseline probe before touching KEY_MISSING: DUMMY should not yet be in this dimension's cache.
            String preSaveExc = probeDummyInCacheViaSave(storage);

            // Case 1: 1st get on missing key -> reads disk (missing), caches null, returns null.
            SavedData r1 = storage.<SavedData>get(tag -> new ProbeSavedData(), KEY_MISSING);
            recordGet(ctx, "first_get_missing", r1, false);

            // Case 2: 2nd get on missing key -> hits #1.2 (else if saveddata == null) and caches DummySavedData.DUMMY.
            SavedData r2 = storage.<SavedData>get(tag -> new ProbeSavedData(), KEY_MISSING);
            recordGet(ctx, "second_get_missing", r2, false);

            // Case 3: Observe whether #1.2 placed DummySavedData.DUMMY into cache via save() with DUMMY marked dirty.
            // DummySavedData#save returns null, so CompoundTag#put("data", null) throws IllegalArgumentException
            // before touching disk whenever DUMMY is in the cache, whereas null entries are skipped by save().
            String postSaveExc = probeDummyInCacheViaSave(storage);
            JsonObject saveOut = new JsonObject();
            saveOut.addProperty("case", "cache_contains_dummy_probe");
            saveOut.addProperty("preSaveExc", preSaveExc);
            saveOut.addProperty("postSaveExc", postSaveExc);
            ctx.recordReturn("DimensionDataStorage.saveProbe", saveOut);

            // Case 4: 3rd get on missing key -> hits #1.1 (saveddata == DUMMY) and returns null on Forge,
            // whereas reverting #1.1 returns DummySavedData.DUMMY instead of null.
            SavedData r3 = storage.<SavedData>get(tag -> new ProbeSavedData(), KEY_MISSING);
            recordGet(ctx, "third_get_missing", r3, false);

            // Case 5: Get an existing non-null entry -> hits #1.1 false and #1.2 false branches.
            ProbeSavedData present = new ProbeSavedData();
            storage.set(KEY_PRESENT, present);
            SavedData r4 = storage.<SavedData>get(tag -> new ProbeSavedData(), KEY_PRESENT);
            recordGet(ctx, "get_present_entry", r4, r4 == present);
        } finally {
            DummySavedData.DUMMY.setDirty(false);
            storage.set(KEY_MISSING, null);
        }
    }

    private static String probeDummyInCacheViaSave(DimensionDataStorage storage) {
        DummySavedData.DUMMY.setDirty(true);
        try {
            storage.save();
            return "none";
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName() + ":" + e.getMessage();
        } finally {
            DummySavedData.DUMMY.setDirty(false);
        }
    }

    private static void recordGet(ScenarioContext ctx, String caseName, SavedData value, boolean matchedPresent) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("isNull", value == null);
        out.addProperty("isDummy", value == DummySavedData.DUMMY);
        out.addProperty("matchedPresent", matchedPresent);
        ctx.recordReturn("DimensionDataStorage.get", out);
    }

    private static final class ProbeSavedData extends SavedData {
        @Override
        public CompoundTag save(CompoundTag tag) {
            tag.putInt("probe", 1);
            return tag;
        }
    }
}
