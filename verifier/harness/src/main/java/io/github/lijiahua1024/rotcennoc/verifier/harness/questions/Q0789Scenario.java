package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.fluids.FluidType;

/**
 * Q0789: {@code net/minecraft/world/entity/ai/goal/FloatGoal#m_8036_} (canUse).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/ai/goal/FloatGoal.java.patch#1.1}:
 * {@code this.mob.isInFluidType((fluidType, height) -> this.mob.canSwimInFluidType(fluidType) && height > this.mob.getFluidJumpThreshold())}.
 */
public final class Q0789Scenario implements QuestionScenario {
    private static final BlockPos FLUID_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q0789";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        buildBasin(level);
        try {
            BlockState customFluid = TestMod.TEST_EXTINGUISH_FLUID_BLOCK.get().defaultBlockState();

            // Case 1: custom Forge fluid, canSwim=true, deep -> Forge true, reverted vanilla false.
            runCase(ctx, level, "custom_fluid_swim_deep", customFluid, new Pig(EntityType.PIG, level));

            // Case 2: custom Forge fluid, canSwim=false -> false (covers lambda left operand false).
            runCase(ctx, level, "custom_fluid_no_swim", customFluid, new Pig(EntityType.PIG, level) {
                @Override
                public boolean canSwimInFluidType(FluidType type) {
                    return false;
                }
            });

            // Case 3: custom Forge fluid, canSwim=true, height <= jump threshold -> false (covers lambda right operand false).
            runCase(ctx, level, "custom_fluid_shallow_threshold", customFluid, new Pig(EntityType.PIG, level) {
                @Override
                public double getFluidJumpThreshold() {
                    return 2.0D;
                }
            });

            // Case 4: vanilla water -> true.
            runCase(ctx, level, "vanilla_water", Blocks.WATER.defaultBlockState(), new Pig(EntityType.PIG, level));

            // Case 5: vanilla lava -> true.
            runCase(ctx, level, "vanilla_lava", Blocks.LAVA.defaultBlockState(), new Pig(EntityType.PIG, level));

            // Case 6: dry air -> false.
            runCase(ctx, level, "dry_air", Blocks.AIR.defaultBlockState(), new Pig(EntityType.PIG, level));
        } finally {
            clearBasin(level);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, String caseName, BlockState state, Pig mob) {
        level.setBlock(FLUID_POS, state, 3);
        mob.setPos(FLUID_POS.getX() + 0.5D, FLUID_POS.getY(), FLUID_POS.getZ() + 0.5D);
        mob.baseTick();
        boolean canUse = new FloatGoal(mob).canUse();
        mob.discard();

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("canUse", canUse);
        ctx.recordReturn("FloatGoal.canUse", out);
    }

    private static void buildBasin(ServerLevel level) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    level.setBlock(FLUID_POS.below(), Blocks.STONE.defaultBlockState(), 3);
                    level.setBlock(FLUID_POS, Blocks.AIR.defaultBlockState(), 3);
                } else {
                    level.setBlock(FLUID_POS.offset(dx, 0, dz), Blocks.STONE.defaultBlockState(), 3);
                }
            }
        }
    }

    private static void clearBasin(ServerLevel level) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                level.setBlock(FLUID_POS.offset(dx, 0, dz), Blocks.AIR.defaultBlockState(), 3);
            }
        }
    }
}
