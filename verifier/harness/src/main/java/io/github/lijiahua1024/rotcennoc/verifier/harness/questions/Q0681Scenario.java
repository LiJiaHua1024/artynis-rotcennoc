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
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.fluids.FluidType;

/**
 * Q0681: {@code net/minecraft/world/entity/Entity#m_20143_} (isVisuallyCrawling).
 *
 * <p>Covers {@code Entity.java.patch#26.1}: adding
 * {@code !this.isInFluidType((fluidType, height) -> this.canSwimInFluidType(fluidType))}.
 */
public final class Q0681Scenario implements QuestionScenario {
    private static final BlockPos CENTER = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q0681";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Pig pig = new Pig(EntityType.PIG, level);
        Pig noSwimPig = new Pig(EntityType.PIG, level) {
            @Override
            public boolean canSwimInFluidType(FluidType type) {
                return false;
            }
        };
        prepare(pig);
        prepare(noSwimPig);

        try {
            buildTankWalls(level, Blocks.STONE.defaultBlockState());
            BlockState customFluid = TestMod.TEST_EXTINGUISH_FLUID_BLOCK.get().defaultBlockState();

            // Key discriminator: SWIMMING pose in non-water swimmable Forge fluid.
            // Forge returns false; reverted vanilla returns true.
            probe(ctx, level, pig, customFluid, "custom_swimmable_pose_swimming", Pose.SWIMMING);
            probe(ctx, level, noSwimPig, customFluid, "custom_noswim_pose_swimming", Pose.SWIMMING);
            probe(ctx, level, pig, Blocks.WATER.defaultBlockState(), "water_pose_swimming", Pose.SWIMMING);
            probe(ctx, level, pig, Blocks.AIR.defaultBlockState(), "air_pose_swimming", Pose.SWIMMING);
            probe(ctx, level, pig, Blocks.AIR.defaultBlockState(), "air_pose_standing", Pose.STANDING);
        } finally {
            setTankInterior(level, Blocks.AIR.defaultBlockState());
            buildTankWalls(level, Blocks.AIR.defaultBlockState());
            pig.discard();
            noSwimPig.discard();
        }
    }

    private static void prepare(Pig pig) {
        pig.setInvulnerable(true);
        pig.setNoAi(true);
        pig.setNoGravity(true);
    }

    private static void probe(ScenarioContext ctx, ServerLevel level, Pig pig, BlockState fill,
                              String caseName, Pose pose) {
        setTankInterior(level, fill);
        pig.setPos(CENTER.getX() + 0.5D, CENTER.getY(), CENTER.getZ() + 0.5D);
        pig.baseTick();
        pig.setPose(pose);

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("pose", pose.name());
        out.addProperty("inWater", pig.isInWater());
        out.addProperty("visuallyCrawling", pig.isVisuallyCrawling());
        ctx.recordReturn("Entity.isVisuallyCrawling", out);
    }

    private static void setTankInterior(ServerLevel level, BlockState state) {
        level.setBlock(CENTER, state, Block.UPDATE_CLIENTS);
        level.setBlock(CENTER.above(), state, Block.UPDATE_CLIENTS);
    }

    private static void buildTankWalls(ServerLevel level, BlockState wall) {
        for (int dy = 0; dy <= 1; dy++) {
            level.setBlock(CENTER.offset(1, dy, 0), wall, Block.UPDATE_CLIENTS);
            level.setBlock(CENTER.offset(-1, dy, 0), wall, Block.UPDATE_CLIENTS);
            level.setBlock(CENTER.offset(0, dy, 1), wall, Block.UPDATE_CLIENTS);
            level.setBlock(CENTER.offset(0, dy, -1), wall, Block.UPDATE_CLIENTS);
        }
    }
}
