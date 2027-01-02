package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.monster.CaveSpider;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.util.UUID;

/**
 * Q0804: {@code net/minecraft/world/entity/ai/navigation/WallClimberNavigation#m_7638_} (tick).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/ai/navigation/WallClimberNavigation.java.patch#1.1}:
 * clamping arrival tolerance to {@code Math.max(mob.getBbWidth(), 1.0D)} (MC-94054).
 */
public final class Q0804Scenario implements QuestionScenario {
    private static final UUID SPIDER_UUID = UUID.fromString("00000000-0000-4000-8000-000000000804");
    private static final UUID TARGET_UUID = UUID.fromString("00000000-0000-4000-8000-000000000805");
    private static final BlockPos TARGET_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q0804";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        for (int dx = -1; dx <= 5; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                level.setBlock(TARGET_POS.offset(dx, -1, dz), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                level.setBlock(TARGET_POS.offset(dx, 0, dz), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                level.setBlock(TARGET_POS.offset(dx, 1, dz), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        }

        CaveSpider spider = new CaveSpider(EntityType.CAVE_SPIDER, level);
        spider.setUUID(SPIDER_UUID);
        spider.setNoAi(true);
        Pig target = new Pig(EntityType.PIG, level);
        target.setUUID(TARGET_UUID);
        target.setNoAi(true);
        target.setPos(TARGET_POS.getX() + 0.5, TARGET_POS.getY(), TARGET_POS.getZ() + 0.5);

        try {
            // Case 1: distance 0.85 (> CaveSpider bbWidth 0.7, < 1.0).
            // Forge clears pathToPosition (hasWanted == false); reverted vanilla keeps moving (true).
            runCase(ctx, spider, target, "between_width_and_one",
                    TARGET_POS.getX() + 1.35, TARGET_POS.getY() + 0.5, TARGET_POS.getZ() + 0.5);

            // Case 2: above target Y, horizontal distance 0.85 -> covers vertical branch.
            runCase(ctx, spider, target, "above_between_width_and_one",
                    TARGET_POS.getX() + 1.35, TARGET_POS.getY() + 2.5, TARGET_POS.getZ() + 0.5);

            // Case 3: far away (distance 3.0 > 1.0) -> still moves towards target on both.
            runCase(ctx, spider, target, "far_away",
                    TARGET_POS.getX() + 3.5, TARGET_POS.getY(), TARGET_POS.getZ() + 0.5);

            // Case 4: active path (isDone() == false) -> calls super.tick(), covering branch#4 notTaken.
            spider.setPos(TARGET_POS.getX() + 4.5, TARGET_POS.getY(), TARGET_POS.getZ() + 0.5);
            spider.getNavigation().stop();
            boolean started = spider.getNavigation().moveTo(TARGET_POS.getX() + 0.5, TARGET_POS.getY(), TARGET_POS.getZ() + 0.5, 1.0D);
            boolean doneBefore = spider.getNavigation().isDone();
            spider.getNavigation().tick();
            JsonObject activeOut = new JsonObject();
            activeOut.addProperty("case", "active_path_ticks");
            activeOut.addProperty("started", started);
            activeOut.addProperty("doneBefore", doneBefore);
            activeOut.addProperty("hasWanted", spider.getMoveControl().hasWanted());
            ctx.recordReturn("WallClimberNavigation.tick", activeOut);
        } finally {
            spider.discard();
            target.discard();
            for (int dx = -1; dx <= 5; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    level.setBlock(TARGET_POS.offset(dx, -1, dz), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
            }
        }
    }

    private static void runCase(ScenarioContext ctx, CaveSpider spider, Pig target,
                                String caseName, double x, double y, double z) {
        spider.setPos(x, y, z);
        spider.getNavigation().moveTo(target, 1.0D);
        spider.getNavigation().stop();
        spider.getNavigation().tick();

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("hasWanted", spider.getMoveControl().hasWanted());
        ctx.recordReturn("WallClimberNavigation.tick", out);
    }
}