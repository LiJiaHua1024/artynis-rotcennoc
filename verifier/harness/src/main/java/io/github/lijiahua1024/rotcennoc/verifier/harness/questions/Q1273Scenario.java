package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;

/**
 * Q1273: {@code net/minecraft/world/level/block/SpawnerBlock#m_213646_} (spawnAfterBreak).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/SpawnerBlock.java.patch#1.1}:
 * removing inline {@code popExperience} from {@code spawnAfterBreak} (moved to {@code getExpDrop}).
 */
public final class Q1273Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1273";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        try {
            clearOrbs(level);
            Blocks.SPAWNER.spawnAfterBreak(
                    Blocks.SPAWNER.defaultBlockState(), level, QuestionArena.ORIGIN, ItemStack.EMPTY, true);
            int orbsDropTrue = level.getEntitiesOfClass(ExperienceOrb.class, QuestionArena.ARENA_BOX).size();
            clearOrbs(level);

            Blocks.SPAWNER.spawnAfterBreak(
                    Blocks.SPAWNER.defaultBlockState(), level, QuestionArena.ORIGIN, ItemStack.EMPTY, false);
            int orbsDropFalse = level.getEntitiesOfClass(ExperienceOrb.class, QuestionArena.ARENA_BOX).size();
            clearOrbs(level);

            JsonObject out = new JsonObject();
            out.addProperty("orbsDropTrue", orbsDropTrue);
            out.addProperty("orbsDropFalse", orbsDropFalse);
            ctx.recordReturn("SpawnerBlock.spawnAfterBreak", out);
        } finally {
            clearOrbs(level);
        }
    }

    private static void clearOrbs(ServerLevel level) {
        for (ExperienceOrb orb : level.getEntitiesOfClass(ExperienceOrb.class, QuestionArena.ARENA_BOX)) {
            orb.discard();
        }
    }
}
