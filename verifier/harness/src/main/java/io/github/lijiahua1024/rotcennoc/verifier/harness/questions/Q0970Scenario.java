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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;

/**
 * Q0970: {@code net/minecraft/world/entity/vehicle/Boat#m_7840_} (checkFallDamage).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/vehicle/Boat.java.patch#6.1}:
 * {@code } else if (!this.canBoatInFluid(this.level().getFluidState(this.blockPosition().below())) && y < 0.0D) {}.
 */
public final class Q0970Scenario implements QuestionScenario {
    private static final BlockPos BOAT_POS = QuestionArena.ORIGIN.above(2);
    private static final BlockPos BELOW_POS = BOAT_POS.below();

    private static final class ExposedBoat extends Boat {
        ExposedBoat(ServerLevel level, Boat.Type type) {
            super(level, BOAT_POS.getX() + 0.5, BOAT_POS.getY(), BOAT_POS.getZ() + 0.5);
            this.setVariant(type);
        }

        @Override
        public boolean canBoatInFluid(FluidState state) {
            return this.getVariant() == Boat.Type.SPRUCE;
        }

        void callCheckFallDamage(double y, boolean onGround, BlockState state, BlockPos pos) {
            super.checkFallDamage(y, onGround, state, pos);
        }
    }

    @Override
    public String questionId() {
        return "Q0970";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        try {
            // Case 1: Water below, canBoatInFluid == false, y < 0 -> Forge accumulates fallDistance, vanilla does not.
            level.setBlock(BELOW_POS, Blocks.WATER.defaultBlockState(), 3);
            runCase(level, "water_below_cannot_boat_neg_y", Boat.Type.OAK, -2.0D, false,
                    Blocks.WATER.defaultBlockState(), ctx);

            // Case 2: Air below, canBoatInFluid == true, y < 0 -> Forge skips fallDistance, vanilla accumulates it.
            level.setBlock(BELOW_POS, Blocks.AIR.defaultBlockState(), 3);
            runCase(level, "air_below_can_boat_neg_y", Boat.Type.SPRUCE, -2.0D, false,
                    Blocks.AIR.defaultBlockState(), ctx);

            // Case 3: Air below, canBoatInFluid == false, y >= 0 -> does not accumulate fallDistance.
            level.setBlock(BELOW_POS, Blocks.AIR.defaultBlockState(), 3);
            runCase(level, "air_below_cannot_boat_pos_y", Boat.Type.OAK, 1.0D, false,
                    Blocks.AIR.defaultBlockState(), ctx);

            // Case 4: On ground -> takes the onGround branch and resets fallDistance.
            level.setBlock(BELOW_POS, Blocks.STONE.defaultBlockState(), 3);
            runCase(level, "on_ground_true", Boat.Type.OAK, -1.0D, true,
                    Blocks.STONE.defaultBlockState(), ctx);
        } finally {
            level.setBlock(BELOW_POS, Blocks.AIR.defaultBlockState(), 3);
            QuestionArena.clearArena(level);
        }
    }

    private static void runCase(ServerLevel level, String caseName, Boat.Type variant, double y,
                                boolean onGround, BlockState state, ScenarioContext ctx) {
        ExposedBoat boat = new ExposedBoat(level, variant);
        boat.fallDistance = 0.0f;
        try {
            boat.callCheckFallDamage(y, onGround, state, BELOW_POS);
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("fallDistance", NbtJson.f(boat.fallDistance));
            out.addProperty("removed", boat.isRemoved());
            ctx.recordReturn("Boat.checkFallDamage", out);
        } finally {
            boat.discard();
        }
    }
}
