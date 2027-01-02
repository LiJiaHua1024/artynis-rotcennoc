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
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.behavior.Swim;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.fluids.FluidType;

import java.util.function.BiPredicate;

/**
 * Q0785: {@code net/minecraft/world/entity/ai/behavior/Swim#m_6114_} (checkExtraStartConditions).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/ai/behavior/Swim.java.patch#1.1}:
 * checking {@code mob.isInFluidType((fluidType, height) -> mob.canSwimInFluidType(fluidType) && height > threshold)}.
 */
public final class Q0785Scenario implements QuestionScenario {
    private static final BlockPos POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q0785";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        var swim = new Swim(0.8f) {
            @Override
            public boolean checkExtraStartConditions(ServerLevel serverLevel, Mob mob) {
                return super.checkExtraStartConditions(serverLevel, mob);
            }
        };
        try {
            BlockState customFluidState = TestMod.TEST_EXTINGUISH_FLUID_BLOCK.get().defaultBlockState();
            boolean customFluid = runCase(level, swim::checkExtraStartConditions, customFluidState, customFluidState, 0.0, true);
            // Covers lambda branch#0 (IFEQ taken): canSwimInFluidType returns false in custom fluid.
            boolean customFluidNoSwim = runCase(level, swim::checkExtraStartConditions, customFluidState, customFluidState, 0.0, false);
            // Covers lambda branch#1 (IFLE taken): fluid height <= getFluidJumpThreshold() in custom fluid.
            boolean customFluidShallow = runCase(level, swim::checkExtraStartConditions, customFluidState, Blocks.AIR.defaultBlockState(), 0.8, true);
            // Covers m_6114_ branch#2 (IFNE taken): mob.isInLava().
            boolean lava = runCase(level, swim::checkExtraStartConditions, Blocks.LAVA.defaultBlockState(), Blocks.LAVA.defaultBlockState(), 0.0, true);
            boolean water = runCase(level, swim::checkExtraStartConditions, Blocks.WATER.defaultBlockState(), Blocks.WATER.defaultBlockState(), 0.0, true);
            boolean air = runCase(level, swim::checkExtraStartConditions, Blocks.AIR.defaultBlockState(), Blocks.AIR.defaultBlockState(), 0.0, true);

            JsonObject out = new JsonObject();
            out.addProperty("customFluidCanSwim", customFluid);
            out.addProperty("customFluidNoSwim", customFluidNoSwim);
            out.addProperty("customFluidShallow", customFluidShallow);
            out.addProperty("lavaCanSwim", lava);
            out.addProperty("waterCanSwim", water);
            out.addProperty("airCanSwim", air);
            ctx.recordReturn("Swim.checkExtraStartConditions", out);
        } finally {
            level.setBlock(POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(POS.above(), Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static boolean runCase(ServerLevel level, BiPredicate<ServerLevel, Mob> check,
                                   BlockState bottomState, BlockState topState, double yOffset, boolean allowCustomSwim) {
        level.setBlock(POS, bottomState, 2);
        level.setBlock(POS.above(), topState, 2);
        Pig pig = allowCustomSwim
                ? EntityType.PIG.create(level)
                : new Pig(EntityType.PIG, level) {
                    @Override
                    public boolean canSwimInFluidType(FluidType type) {
                        return false;
                    }
                };
        if (pig == null) {
            throw new IllegalStateException("Failed to create Pig");
        }
        try {
            pig.setPos(POS.getX() + 0.5, POS.getY() + yOffset, POS.getZ() + 0.5);
            pig.setNoAi(true);
            pig.setNoGravity(true);
            pig.baseTick();
            return check.test(level, pig);
        } finally {
            pig.discard();
        }
    }
}
