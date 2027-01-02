package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;

/**
 * Q1227: {@code net/minecraft/world/level/block/DropExperienceBlock#m_213646_} (spawnAfterBreak).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/DropExperienceBlock.java.patch#1.1}:
 * removing inline {@code tryDropExperience} from {@code spawnAfterBreak} (moved to {@code getExpDrop}).
 */
public final class Q1227Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1227";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        try {
            clearOrbs(level);
            Blocks.COAL_ORE.spawnAfterBreak(
                    Blocks.COAL_ORE.defaultBlockState(), level, QuestionArena.ORIGIN, ItemStack.EMPTY, true);
            int orbsDropTrue = level.getEntitiesOfClass(ExperienceOrb.class, QuestionArena.ARENA_BOX).size();
            clearOrbs(level);

            Blocks.COAL_ORE.spawnAfterBreak(
                    Blocks.COAL_ORE.defaultBlockState(), level, QuestionArena.ORIGIN, ItemStack.EMPTY, false);
            int orbsDropFalse = level.getEntitiesOfClass(ExperienceOrb.class, QuestionArena.ARENA_BOX).size();
            clearOrbs(level);

            // Forge moved XP drop logic out of spawnAfterBreak into getExpDrop (super.spawnAfterBreak invokes it).
            int emeraldExpNoSilk = Blocks.EMERALD_ORE.getExpDrop(
                    Blocks.EMERALD_ORE.defaultBlockState(), level, RandomSource.create(42L), QuestionArena.ORIGIN, 0, 0);
            int emeraldExpSilk = Blocks.EMERALD_ORE.getExpDrop(
                    Blocks.EMERALD_ORE.defaultBlockState(), level, RandomSource.create(42L), QuestionArena.ORIGIN, 0, 1);

            JsonObject out = new JsonObject();
            out.addProperty("orbsDropTrue", orbsDropTrue);
            out.addProperty("orbsDropFalse", orbsDropFalse);
            out.addProperty("emeraldExpNoSilkPositive", emeraldExpNoSilk > 0);
            out.addProperty("emeraldExpSilk", emeraldExpSilk);
            ctx.recordReturn("DropExperienceBlock.spawnAfterBreak", out);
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
