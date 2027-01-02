package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.fluids.FluidType;
import net.minecraftforge.registries.ForgeRegistries;

/**
 * Q0969: {@code net/minecraft/world/entity/vehicle/Boat#m_7310_} (canAddPassenger).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/vehicle/Boat.java.patch#7.1}:
 * {@code return this.getPassengers().size() < this.getMaxPassengers() && !this.canBoatInFluid(this.getEyeInFluidType());}.
 */
public final class Q0969Scenario implements QuestionScenario {
    private static final BlockPos BOAT_POS = QuestionArena.ORIGIN;
    private static final BlockPos EYE_POS = QuestionArena.ORIGIN.above();

    private static final class ExposedBoat extends Boat {
        ExposedBoat(ServerLevel level, Boat.Type variant) {
            super(level, BOAT_POS.getX() + 0.5, BOAT_POS.getY(), BOAT_POS.getZ() + 0.5);
            this.setVariant(variant);
        }

        @Override
        public boolean canBoatInFluid(FluidType type) {
            return this.getVariant() == Boat.Type.SPRUCE;
        }

        boolean callCanAddPassenger(Entity passenger) {
            return super.canAddPassenger(passenger);
        }
    }

    @Override
    public String questionId() {
        return "Q0969";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        Pig probe = new Pig(EntityType.PIG, level);
        Pig rider1 = new Pig(EntityType.PIG, level);
        Pig rider2 = new Pig(EntityType.PIG, level);
        try {
            // Case 1: eye submerged in water, canBoatInFluid == false -> Forge allows passenger, vanilla rejects.
            level.setBlock(BOAT_POS, Blocks.WATER.defaultBlockState(), 3);
            level.setBlock(EYE_POS, Blocks.WATER.defaultBlockState(), 3);
            runCase(level, "water_eye_cannot_boat", Boat.Type.OAK, probe, null, null, ctx);

            // Case 2: eye in air, canBoatInFluid == true -> Forge rejects passenger, vanilla allows.
            level.setBlock(BOAT_POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(EYE_POS, Blocks.AIR.defaultBlockState(), 3);
            runCase(level, "air_eye_can_boat", Boat.Type.SPRUCE, probe, null, null, ctx);

            // Case 3: eye in air, canBoatInFluid == false -> both allow.
            runCase(level, "air_eye_cannot_boat", Boat.Type.OAK, probe, null, null, ctx);

            // Case 4: max passengers reached -> both reject.
            runCase(level, "max_passengers_full", Boat.Type.OAK, probe, rider1, rider2, ctx);
        } finally {
            rider2.discard();
            rider1.discard();
            probe.discard();
            level.setBlock(EYE_POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(BOAT_POS, Blocks.AIR.defaultBlockState(), 3);
            QuestionArena.clearArena(level);
        }
    }

    @SuppressWarnings("deprecation")
    private static void runCase(ServerLevel level, String caseName, Boat.Type variant,
                                Pig probe, Pig rider1, Pig rider2, ScenarioContext ctx) {
        ExposedBoat boat = new ExposedBoat(level, variant);
        try {
            boat.baseTick();
            if (rider1 != null) {
                rider1.startRiding(boat, true);
            }
            if (rider2 != null) {
                rider2.startRiding(boat, true);
            }
            boolean canAdd = boat.callCanAddPassenger(probe);
            var eyeFluidKey = ForgeRegistries.FLUID_TYPES.get().getKey(boat.getEyeInFluidType());
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("eyeInWaterTag", boat.isEyeInFluid(FluidTags.WATER));
            out.addProperty("eyeFluidType", eyeFluidKey == null ? "null" : eyeFluidKey.toString());
            out.addProperty("passengerCount", boat.getPassengers().size());
            out.addProperty("canAddPassenger", canAdd);
            ctx.recordReturn("Boat.canAddPassenger", out);
        } finally {
            boat.ejectPassengers();
            boat.discard();
        }
    }
}
