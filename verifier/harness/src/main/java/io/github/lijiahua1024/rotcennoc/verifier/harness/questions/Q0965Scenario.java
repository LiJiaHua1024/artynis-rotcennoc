package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;

/**
 * Q0965: {@code net/minecraft/world/entity/vehicle/Boat#m_38371_} (getWaterLevelAbove).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/vehicle/Boat.java.patch#2.1}:
 * checks {@code this.canBoatInFluid(fluidstate)} instead of {@code fluidstate.is(FluidTags.WATER)}.
 */
public final class Q0965Scenario implements QuestionScenario {
    private static final BlockPos FLUID_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q0965";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        buildBasin(level);
        try {
            BlockState customFluid = TestMod.TEST_EXTINGUISH_FLUID_BLOCK.get().defaultBlockState();

            // Case 1: custom non-water fluid with canBoatInFluid=true -> Forge detects fluid height, vanilla ignores it.
            runCase(ctx, level, "custom_fluid_boatable", customFluid, new CustomBoat(level));

            // Case 2: vanilla boat in water -> detects water height.
            runCase(ctx, level, "vanilla_water", Blocks.WATER.defaultBlockState(), new Boat(EntityType.BOAT, level));

            // Case 3: vanilla boat in air -> returns baseline floor.
            runCase(ctx, level, "dry_air", Blocks.AIR.defaultBlockState(), new Boat(EntityType.BOAT, level));
        } finally {
            clearBasin(level);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, String caseName, BlockState state, Boat boat) {
        level.setBlock(FLUID_POS, state, 3);
        try {
            boat.setPos(FLUID_POS.getX() + 0.5D, FLUID_POS.getY(), FLUID_POS.getZ() + 0.5D);
            float waterLevel = boat.getWaterLevelAbove();
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("waterLevelAbove", NbtJson.f(waterLevel));
            ctx.recordReturn("Boat.getWaterLevelAbove", out);
        } finally {
            boat.discard();
        }
    }

    private static void buildBasin(ServerLevel level) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    level.setBlock(FLUID_POS.below(), Blocks.STONE.defaultBlockState(), 3);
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

    private static final class CustomBoat extends Boat {
        CustomBoat(ServerLevel level) {
            super(EntityType.BOAT, level);
        }

        @Override
        public boolean canBoatInFluid(FluidState state) {
            return state.getType() == TestMod.TEST_EXTINGUISH_FLUID.get();
        }
    }
}
