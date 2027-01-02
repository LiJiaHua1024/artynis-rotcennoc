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
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;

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
        GameRules rules = level.getGameRules();
        boolean origDoBlockDrops = rules.getBoolean(GameRules.RULE_DOBLOCKDROPS);
        final int[] orbJoinsTrue = new int[]{0};
        final int[] orbJoinsFalse = new int[]{0};
        final boolean[] inDropTrue = new boolean[]{false};
        final boolean[] capturing = new boolean[]{false};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((EntityJoinLevelEvent event) -> {
                if (capturing[0] && event.getLevel() == level && event.getEntity() instanceof ExperienceOrb) {
                    if (inDropTrue[0]) {
                        orbJoinsTrue[0]++;
                    } else {
                        orbJoinsFalse[0]++;
                    }
                }
            });
            rules.getRule(GameRules.RULE_DOBLOCKDROPS).set(true, server);
            clearOrbs(level);
            inDropTrue[0] = true;
            capturing[0] = true;
            Blocks.SPAWNER.spawnAfterBreak(
                    Blocks.SPAWNER.defaultBlockState(), level, QuestionArena.ORIGIN, ItemStack.EMPTY, true);
            capturing[0] = false;
            int orbsDropTrue = level.getEntitiesOfClass(ExperienceOrb.class, QuestionArena.ARENA_BOX).size();
            clearOrbs(level);

            inDropTrue[0] = false;
            capturing[0] = true;
            Blocks.SPAWNER.spawnAfterBreak(
                    Blocks.SPAWNER.defaultBlockState(), level, QuestionArena.ORIGIN, ItemStack.EMPTY, false);
            capturing[0] = false;
            int orbsDropFalse = level.getEntitiesOfClass(ExperienceOrb.class, QuestionArena.ARENA_BOX).size();
            clearOrbs(level);

            int expDrop = Blocks.SPAWNER.getExpDrop(
                    Blocks.SPAWNER.defaultBlockState(), level, RandomSource.create(42L), QuestionArena.ORIGIN, 0, 0);

            JsonObject out = new JsonObject();
            out.addProperty("orbsDropTrue", orbsDropTrue);
            out.addProperty("orbsDropFalse", orbsDropFalse);
            out.addProperty("orbJoinsTrue", orbJoinsTrue[0]);
            out.addProperty("orbJoinsFalse", orbJoinsFalse[0]);
            out.addProperty("expDropPositive", expDrop > 0);
            ctx.recordReturn("SpawnerBlock.spawnAfterBreak", out);
        } finally {
            capturing[0] = false;
            rules.getRule(GameRules.RULE_DOBLOCKDROPS).set(origDoBlockDrops, server);
            clearOrbs(level);
        }
    }

    private static void clearOrbs(ServerLevel level) {
        for (ExperienceOrb orb : level.getEntitiesOfClass(ExperienceOrb.class, QuestionArena.ARENA_BOX)) {
            orb.discard();
        }
    }
}
