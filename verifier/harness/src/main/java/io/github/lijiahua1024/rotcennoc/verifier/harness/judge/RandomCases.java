package io.github.lijiahua1024.rotcennoc.verifier.harness.judge;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * Runs generated cases (tools/judge_lib/cases.py). Executors only act and record; they hold no
 * expected values. Real Forge executing the same cases is the answer.
 */
public final class RandomCases {
    private RandomCases() {
    }

    public static void run(String generator, MinecraftServer server, ServerLevel level, ScenarioContext ctx,
                           JsonArray cases) {
        CaseRecorder rec = new CaseRecorder(ctx);
        CaseExecutor executor = switch (generator) {
            case "destroy_block" -> new DestroyBlockCases(server, level, rec);
            case "furnace_tick" -> new FurnaceTickCases(level, rec);
            case "tag_load" -> new TagLoadCases(rec);
            case "attr_modifiers" -> new AttributeModifierCases(rec);
            case "loot_pools" -> new LootPoolCases(level, rec);
            default -> throw new IllegalArgumentException("Unknown generator: " + generator);
        };
        try {
            executor.open();
            for (int i = 0; i < cases.size(); i++) {
                rec.begin(i);
                executor.run(cases.get(i).getAsJsonObject());
            }
        } finally {
            executor.close();
        }
        JsonObject done = new JsonObject();
        done.addProperty("count", cases.size());
        ctx.recordReturn("cases.done", done);
    }

    interface CaseExecutor {
        /** Registers event listeners. */
        default void open() {
        }

        void run(JsonObject testCase);

        /** Unregisters everything registered by {@link #open()}. */
        default void close() {
        }
    }
}
