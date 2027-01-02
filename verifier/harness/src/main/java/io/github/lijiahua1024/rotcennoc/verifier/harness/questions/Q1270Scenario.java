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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

import java.util.List;

/**
 * Q1270: {@code net/minecraft/world/level/block/SculkCatalystBlock#m_213646_} (spawnAfterBreak).
 *
 * <p>Covers {@code SculkCatalystBlock.java.patch#1.1}: removing direct {@code tryDropExperience}
 * from {@code spawnAfterBreak} (moved into {@code getExpDrop}).
 */
public final class Q1270Scenario implements QuestionScenario {
    private static final BlockPos POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1270";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        discardOrbs(level);
        try {
            Blocks.SCULK_CATALYST.defaultBlockState()
                    .spawnAfterBreak(level, POS, new ItemStack(Items.NETHERITE_PICKAXE), true);
            List<ExperienceOrb> orbs = level.getEntitiesOfClass(ExperienceOrb.class, scanBox());
            int totalXp = 0;
            for (ExperienceOrb orb : orbs) {
                totalXp += orb.getValue();
                orb.discard();
            }
            JsonObject out = new JsonObject();
            out.addProperty("orbCount", orbs.size());
            out.addProperty("totalXp", totalXp);
            ctx.recordReturn("SculkCatalystBlock.spawnAfterBreak", out);
        } finally {
            discardOrbs(level);
        }
    }

    private static AABB scanBox() {
        return new AABB(POS).inflate(6.0);
    }

    private static void discardOrbs(ServerLevel level) {
        for (ExperienceOrb orb : level.getEntitiesOfClass(ExperienceOrb.class, scanBox())) {
            orb.discard();
        }
    }
}
