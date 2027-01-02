package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;

import java.util.List;

/**
 * Q1272: {@code net/minecraft/world/level/block/SculkShriekerBlock#m_213646_} (spawnAfterBreak).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/SculkShriekerBlock.java.patch#1.1}:
 * Forge removes {@code tryDropExperience} from {@code spawnAfterBreak} (XP moves to {@code getExpDrop}).
 */
public final class Q1272Scenario implements QuestionScenario {
    private static final BlockPos POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1272";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        BlockState state = Blocks.SCULK_SHRIEKER.defaultBlockState();
        GameRules.BooleanValue doBlockDrops = level.getGameRules().getRule(GameRules.RULE_DOBLOCKDROPS);
        boolean origDoBlockDrops = doBlockDrops.get();
        doBlockDrops.set(true, server);

        final int[] joinedXp = new int[]{0};
        final int[] joinedCount = new int[]{0};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((EntityJoinLevelEvent e) -> {
                if (e.getEntity() instanceof ExperienceOrb orb) {
                    joinedCount[0]++;
                    joinedXp[0] += orb.getValue();
                }
            });
            runCase(level, state, "drop_exp_true_pickaxe", new ItemStack(Items.DIAMOND_PICKAXE), true, joinedCount, joinedXp, ctx);
            runCase(level, state, "drop_exp_true_empty", ItemStack.EMPTY, true, joinedCount, joinedXp, ctx);
            runCase(level, state, "drop_exp_false", new ItemStack(Items.DIAMOND_PICKAXE), false, joinedCount, joinedXp, ctx);

            JsonObject expDrop = new JsonObject();
            expDrop.addProperty("noSilk", state.getExpDrop(level, level.random, POS, 0, 0));
            expDrop.addProperty("withSilk", state.getExpDrop(level, level.random, POS, 0, 1));
            ctx.recordReturn("SculkShriekerBlock.getExpDrop", expDrop);
        } finally {
            doBlockDrops.set(origDoBlockDrops, server);
            for (ExperienceOrb orb : level.getEntitiesOfClass(ExperienceOrb.class, QuestionArena.ARENA_BOX)) {
                orb.discard();
            }
            QuestionArena.clearArena(level);
        }
    }

    private static void runCase(ServerLevel level, BlockState state, String caseName, ItemStack tool,
                                boolean dropExperience, int[] joinedCount, int[] joinedXp, ScenarioContext ctx) {
        for (ExperienceOrb orb : level.getEntitiesOfClass(ExperienceOrb.class, QuestionArena.ARENA_BOX)) {
            orb.discard();
        }
        joinedCount[0] = 0;
        joinedXp[0] = 0;
        state.spawnAfterBreak(level, POS, tool, dropExperience);
        List<ExperienceOrb> orbs = level.getEntitiesOfClass(ExperienceOrb.class, QuestionArena.ARENA_BOX);
        int totalXp = 0;
        for (ExperienceOrb orb : orbs) {
            totalXp += orb.getValue();
            orb.discard();
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("orbCount", orbs.size());
        out.addProperty("totalXp", totalXp);
        out.addProperty("joinedOrbCount", joinedCount[0]);
        out.addProperty("joinedXp", joinedXp[0]);
        ctx.recordReturn("SculkShriekerBlock.spawnAfterBreak", out);
    }
}
