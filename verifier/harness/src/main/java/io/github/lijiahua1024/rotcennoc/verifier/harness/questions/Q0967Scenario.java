package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;

/**
 * Q0967: {@code net/minecraft/world/entity/vehicle/Boat#checkInWater}.
 *
 * <p>Covers {@code Boat.java.patch#4.1}: calling {@code this.canBoatInFluid(fluidstate)} instead
 * of {@code fluidstate.is(FluidTags.WATER)}.
 */
public final class Q0967Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0967";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        BlockPos origin = QuestionArena.ORIGIN;
        double x = origin.getX() + 0.5;
        // Position boat partially above fluid surface so getStatus() reaches checkInWater() instead of returning UNDER_WATER.
        double y = origin.getY() + 0.5;
        double z = origin.getZ() + 0.5;

        try {
            fillPool(level, origin, Blocks.WATER);

            Boat normalWater = new Boat(level, x, y, z);
            runTickCase(ctx, "water_normal_boat", normalWater, null);

            final int[] blockedCalls = new int[]{0};
            Boat blockedWater = new Boat(level, x, y, z) {
                @Override
                public boolean canBoatInFluid(FluidState state) {
                    blockedCalls[0]++;
                    return false;
                }
            };
            runTickCase(ctx, "water_blocked_boat", blockedWater, blockedCalls);

            fillPool(level, origin, Blocks.LAVA);

            final int[] lavaCalls = new int[]{0};
            Boat lavaAllowed = new Boat(level, x, y, z) {
                @Override
                public boolean canBoatInFluid(FluidState state) {
                    lavaCalls[0]++;
                    return state.is(Fluids.LAVA) || state.is(Fluids.FLOWING_LAVA);
                }
            };
            runTickCase(ctx, "lava_allowed_boat", lavaAllowed, lavaCalls);

            fillPool(level, origin, Blocks.AIR);
            Boat airBoat = new Boat(level, x, y, z);
            runTickCase(ctx, "air_normal_boat", airBoat, null);
        } finally {
            fillPool(level, origin, Blocks.AIR);
        }
    }

    private static void fillPool(ServerLevel level, BlockPos origin, Block block) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                level.setBlock(origin.offset(dx, 0, dz), block.defaultBlockState(), 3);
            }
        }
    }

    private static void runTickCase(ScenarioContext ctx, String caseName, Boat boat, int[] overrideCalls) {
        double beforeY = boat.getY();
        boat.tick();
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("dy", NbtJson.d(boat.getY() - beforeY));
        out.addProperty("motionY", NbtJson.d(boat.getDeltaMovement().y));
        out.addProperty("onGround", boat.onGround());
        out.addProperty("overrideSeen", overrideCalls != null && overrideCalls[0] > 0);
        ctx.recordReturn("Boat.checkInWater", out);
        boat.discard();
    }
}
