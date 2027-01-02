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
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;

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
        GameRules.BooleanValue doBlockDrops = level.getGameRules().getRule(GameRules.RULE_DOBLOCKDROPS);
        boolean origDoBlockDrops = doBlockDrops.get();
        boolean origRestoring = level.restoringBlockSnapshots;
        final int[] joinedOrbs = new int[]{0};
        final int[] joinedXp = new int[]{0};
        discardOrbs(level);
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((EntityJoinLevelEvent event) -> {
                if (event.getEntity() instanceof ExperienceOrb orb && event.getLevel() == level) {
                    joinedOrbs[0]++;
                    joinedXp[0] += orb.getValue();
                }
            });
            doBlockDrops.set(true, server);
            level.restoringBlockSnapshots = false;
            BlockState state = Blocks.SCULK_CATALYST.defaultBlockState();
            int expDropNoSilk = state.getExpDrop(level, level.random, POS, 0, 0);
            int expDropSilk = state.getExpDrop(level, level.random, POS, 0, 1);
            state.spawnAfterBreak(level, POS, new ItemStack(Items.NETHERITE_PICKAXE), true);
            List<ExperienceOrb> orbs = level.getEntitiesOfClass(ExperienceOrb.class, scanBox());
            int totalXp = 0;
            for (ExperienceOrb orb : orbs) {
                totalXp += orb.getValue();
                orb.discard();
            }
            JsonObject out = new JsonObject();
            out.addProperty("origDoBlockDrops", origDoBlockDrops);
            out.addProperty("origRestoring", origRestoring);
            out.addProperty("expDropNoSilk", expDropNoSilk);
            out.addProperty("expDropSilk", expDropSilk);
            out.addProperty("joinedOrbs", joinedOrbs[0]);
            out.addProperty("joinedXp", joinedXp[0]);
            out.addProperty("orbCount", orbs.size());
            out.addProperty("totalXp", totalXp);
            ctx.recordReturn("SculkCatalystBlock.spawnAfterBreak", out);
        } finally {
            doBlockDrops.set(origDoBlockDrops, server);
            level.restoringBlockSnapshots = origRestoring;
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
