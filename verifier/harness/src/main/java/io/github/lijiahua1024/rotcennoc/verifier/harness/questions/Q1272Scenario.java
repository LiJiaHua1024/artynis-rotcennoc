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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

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
        try {
            runCase(level, state, "drop_exp_true", true, ctx);
            runCase(level, state, "drop_exp_false", false, ctx);
        } finally {
            for (ExperienceOrb orb : level.getEntitiesOfClass(ExperienceOrb.class, QuestionArena.ARENA_BOX)) {
                orb.discard();
            }
            QuestionArena.clearArena(level);
        }
    }

    private static void runCase(ServerLevel level, BlockState state, String caseName,
                                boolean dropExperience, ScenarioContext ctx) {
        for (ExperienceOrb orb : level.getEntitiesOfClass(ExperienceOrb.class, QuestionArena.ARENA_BOX)) {
            orb.discard();
        }
        state.spawnAfterBreak(level, POS, ItemStack.EMPTY, dropExperience);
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
        ctx.recordReturn("SculkShriekerBlock.spawnAfterBreak", out);
    }
}
