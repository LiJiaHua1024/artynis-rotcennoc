package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SculkSensorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.util.List;

/**
 * Q1271: {@code net/minecraft/world/level/block/SculkSensorBlock#spawnAfterBreak}.
 *
 * <p>Covers {@code SculkSensorBlock.java.patch#1.1}: moving XP drop from {@code spawnAfterBreak}
 * to {@code getExpDrop}.
 */
public final class Q1271Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1271";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        BlockPos pos = QuestionArena.ORIGIN.above();
        GameRules.BooleanValue tileDrops = level.getGameRules().getRule(GameRules.RULE_DOBLOCKDROPS);
        boolean prevDrops = tileDrops.get();
        SculkSensorBlock sensor = (SculkSensorBlock) Blocks.SCULK_SENSOR;
        BlockState state = sensor.defaultBlockState();

        try {
            tileDrops.set(true, server);
            cleanupOrbs(level, pos);

            // On Forge, spawnAfterBreak no longer spawns XP orbs directly (moved to getExpDrop).
            sensor.spawnAfterBreak(state, level, pos, ItemStack.EMPTY, true);
            int spawnedXp = countXp(level, pos);
            cleanupOrbs(level, pos);

            sensor.spawnAfterBreak(state, level, pos, ItemStack.EMPTY, false);
            int spawnedXpNoDrop = countXp(level, pos);
            cleanupOrbs(level, pos);

            int expNoSilk = sensor.getExpDrop(state, level, RandomSource.create(1L), pos, 0, 0);
            int expWithSilk = sensor.getExpDrop(state, level, RandomSource.create(1L), pos, 0, 1);

            JsonObject out = new JsonObject();
            out.addProperty("spawnedXpTrue", spawnedXp);
            out.addProperty("spawnedXpFalse", spawnedXpNoDrop);
            out.addProperty("expNoSilk", expNoSilk);
            out.addProperty("expWithSilk", expWithSilk);
            ctx.recordReturn("SculkSensorBlock.spawnAfterBreak", out);
        } finally {
            tileDrops.set(prevDrops, server);
            cleanupOrbs(level, pos);
        }
    }

    private static int countXp(ServerLevel level, BlockPos pos) {
        List<ExperienceOrb> orbs = level.getEntitiesOfClass(ExperienceOrb.class, new AABB(pos).inflate(3.0));
        int total = 0;
        for (ExperienceOrb orb : orbs) {
            total += orb.getValue();
        }
        return total;
    }

    private static void cleanupOrbs(ServerLevel level, BlockPos pos) {
        List<ExperienceOrb> orbs = level.getEntitiesOfClass(ExperienceOrb.class, new AABB(pos).inflate(3.0));
        for (ExperienceOrb orb : orbs) {
            orb.discard();
        }
    }
}
