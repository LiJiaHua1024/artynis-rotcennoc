package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;

import java.util.UUID;

/**
 * Q0968: {@code net/minecraft/world/entity/vehicle/Boat#m_38394_} (isUnderwater).
 *
 * <p>Covers {@code Boat.java.patch#5.1}: checking {@code this.canBoatInFluid(fluidstate)} instead
 * of {@code fluidstate.is(FluidTags.WATER)}.
 */
public final class Q0968Scenario implements QuestionScenario {
    private static final BlockPos BASE = QuestionArena.ORIGIN;
    private static final UUID BOAT_LAVA_UUID = UUID.fromString("00000000-0000-4000-8000-000000000968");
    private static final UUID BOAT_AIR_UUID = UUID.fromString("00000000-0000-4000-8000-000000000969");
    private static final UUID BOAT_SHALLOW_UUID = UUID.fromString("00000000-0000-4000-8000-00000000096a");
    private static final UUID PIG_LAVA_UUID = UUID.fromString("00000000-0000-4000-8000-00000000096b");
    private static final UUID PIG_AIR_UUID = UUID.fromString("00000000-0000-4000-8000-00000000096c");
    private static final UUID PIG_SHALLOW_UUID = UUID.fromString("00000000-0000-4000-8000-00000000096d");

    @Override
    public String questionId() {
        return "Q0968";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        BlockPos lavaCenter = BASE;
        BlockPos airCenter = BASE.offset(6, 0, 0);
        BlockPos shallowCenter = BASE.offset(-6, 0, 0);

        try {
            // Enclosed lava pool 2 blocks tall so boat stays submerged (canBoatInFluid=true, d0 < height).
            fillBox(level, lavaCenter, Blocks.LAVA.defaultBlockState(), 2);
            runCase(ctx, level, lavaCenter, BOAT_LAVA_UUID, PIG_LAVA_UUID, "submerged_lava_can_boat");

            // Air chamber (canBoatInFluid=false).
            fillBox(level, airCenter, Blocks.AIR.defaultBlockState(), 2);
            runCase(ctx, level, airCenter, BOAT_AIR_UUID, PIG_AIR_UUID, "air_cannot_boat");

            // Shallow lava pool 1 block tall with boat slightly above top (canBoatInFluid=true, d0 >= height).
            fillBox(level, shallowCenter, Blocks.LAVA.defaultBlockState(), 1);
            runShallowCase(ctx, level, shallowCenter, BOAT_SHALLOW_UUID, PIG_SHALLOW_UUID, "shallow_lava_above_surface");
        } finally {
            clearBox(level, lavaCenter, 2);
            clearBox(level, airCenter, 2);
            clearBox(level, shallowCenter, 2);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, BlockPos center,
                                UUID boatId, UUID pigId, String caseName) {
        LavaBoat boat = new LavaBoat(level, center.getX() + 0.5, center.getY(), center.getZ() + 0.5);
        boat.setUUID(boatId);
        boat.setNoGravity(true);
        boat.setInvulnerable(true);
        Pig pig = EntityType.PIG.create(level);
        pig.setUUID(pigId);
        pig.setNoAi(true);
        pig.setInvulnerable(true);
        pig.moveTo(center.getX() + 0.5, center.getY(), center.getZ() + 0.5, 0.0F, 0.0F);
        level.addFreshEntity(boat);
        level.addFreshEntity(pig);
        try {
            pig.startRiding(boat, true);
            for (int i = 0; i < 65; i++) {
                boat.setPos(center.getX() + 0.5, center.getY(), center.getZ() + 0.5);
                boat.tick();
            }
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("stillRidingAfter65Ticks", boat.hasPassenger(pig));
            out.addProperty("passengerCount", boat.getPassengers().size());
            ctx.recordReturn("Boat.isUnderwater", out);
        } finally {
            pig.stopRiding();
            pig.discard();
            boat.discard();
        }
    }

    private static void runShallowCase(ScenarioContext ctx, ServerLevel level, BlockPos center,
                                       UUID boatId, UUID pigId, String caseName) {
        LavaBoat boat = new LavaBoat(level, center.getX() + 0.5, center.getY() + 0.9, center.getZ() + 0.5);
        boat.setUUID(boatId);
        boat.setNoGravity(true);
        boat.setInvulnerable(true);
        Pig pig = EntityType.PIG.create(level);
        pig.setUUID(pigId);
        pig.setNoAi(true);
        pig.setInvulnerable(true);
        pig.moveTo(center.getX() + 0.5, center.getY() + 0.9, center.getZ() + 0.5, 0.0F, 0.0F);
        level.addFreshEntity(boat);
        level.addFreshEntity(pig);
        try {
            pig.startRiding(boat, true);
            for (int i = 0; i < 65; i++) {
                boat.setPos(center.getX() + 0.5, center.getY() + 0.9, center.getZ() + 0.5);
                boat.tick();
            }
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("stillRidingAfter65Ticks", boat.hasPassenger(pig));
            out.addProperty("passengerCount", boat.getPassengers().size());
            ctx.recordReturn("Boat.isUnderwater", out);
        } finally {
            pig.stopRiding();
            pig.discard();
            boat.discard();
        }
    }

    private static void fillBox(ServerLevel level, BlockPos center, BlockState fill, int height) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dy = 0; dy < height; dy++) {
                    level.setBlock(center.offset(dx, dy, dz), fill, Block.UPDATE_CLIENTS);
                }
                for (int dy = height; dy <= 2; dy++) {
                    level.setBlock(center.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
            }
        }
    }

    private static void clearBox(ServerLevel level, BlockPos center, int height) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dy = 0; dy <= height; dy++) {
                    level.setBlock(center.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
            }
        }
    }

    private static final class LavaBoat extends Boat {
        LavaBoat(Level level, double x, double y, double z) {
            super(level, x, y, z);
        }

        @Override
        public boolean canBoatInFluid(FluidState state) {
            return state.is(FluidTags.WATER) || state.is(FluidTags.LAVA);
        }
    }
}
