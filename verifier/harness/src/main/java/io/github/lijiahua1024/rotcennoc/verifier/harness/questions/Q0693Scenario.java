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
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.fluids.FluidType;

/**
 * Q0693: {@code net/minecraft/world/entity/Entity#m_5844_} (updateSwimming).
 *
 * <p>Covers both Forge edits in {@code Entity.java.patch}:
 * <ul>
 *   <li>#13.1: staying swimming when {@code isInFluidType((ft, h) -> canSwimInFluidType(ft))} is true</li>
 *   <li>#13.2: starting swimming when {@code canStartSwimming()} is true (including non-water Forge fluids)</li>
 * </ul>
 */
public final class Q0693Scenario implements QuestionScenario {
    private static final BlockPos CENTER = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q0693";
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
        Boat boat = new Boat(EntityType.BOAT, level);
        prepareEntity(pig);
        prepareEntity(noSwimPig);
        boat.setPos(CENTER.getX() + 0.5D, CENTER.getY(), CENTER.getZ() + 0.5D);
        boat.setNoGravity(true);

        try {
            buildTankWalls(level, Blocks.STONE.defaultBlockState());

            // Custom swimmable Forge fluid (not tagged minecraft:water).
            BlockState customFluid = TestMod.TEST_EXTINGUISH_FLUID_BLOCK.get().defaultBlockState();
            probe(ctx, level, pig, customFluid, "custom_stay_swimming", true, true, null);
            probe(ctx, level, pig, customFluid, "custom_start_swimming", false, true, null);
            probe(ctx, level, pig, customFluid, "custom_not_sprinting_stay", true, false, null);
            probe(ctx, level, pig, customFluid, "custom_not_sprinting_start", false, false, null);
            probe(ctx, level, pig, customFluid, "custom_passenger_stay", true, true, boat);
            probe(ctx, level, pig, customFluid, "custom_passenger_start", false, true, boat);

            // Disallowed custom fluid covers canSwimInFluidType == false and canStartSwimming == false.
            probe(ctx, level, noSwimPig, customFluid, "custom_noswim_stay", true, true, null);
            probe(ctx, level, noSwimPig, customFluid, "custom_noswim_start", false, true, null);

            // Vanilla water covers isInWater == true and isUnderWater == true branches.
            probe(ctx, level, pig, Blocks.WATER.defaultBlockState(), "water_stay_swimming", true, true, null);
            probe(ctx, level, pig, Blocks.WATER.defaultBlockState(), "water_start_swimming", false, true, null);

            // Air covers false fluid branches.
            probe(ctx, level, pig, Blocks.AIR.defaultBlockState(), "air_stay_swimming", true, true, null);
            probe(ctx, level, pig, Blocks.AIR.defaultBlockState(), "air_start_swimming", false, true, null);
        } finally {
            pig.stopRiding();
            noSwimPig.stopRiding();
            setTankInterior(level, Blocks.AIR.defaultBlockState());
            buildTankWalls(level, Blocks.AIR.defaultBlockState());
            pig.discard();
            noSwimPig.discard();
            boat.discard();
        }
    }

    private static void prepareEntity(Pig entity) {
        entity.setInvulnerable(true);
        entity.setNoAi(true);
        entity.setNoGravity(true);
    }

    private static void probe(ScenarioContext ctx, ServerLevel level, Pig pig, BlockState fill,
                              String caseName, boolean initialSwimming, boolean sprinting, Boat mount) {
        pig.stopRiding();
        setTankInterior(level, fill);
        pig.setPos(CENTER.getX() + 0.5D, CENTER.getY(), CENTER.getZ() + 0.5D);
        pig.baseTick();
        if (mount != null) {
            pig.startRiding(mount, true);
        }
        pig.setSwimming(initialSwimming);
        pig.setSprinting(sprinting);

        pig.updateSwimming();

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("inWater", pig.isInWater());
        out.addProperty("underWater", pig.isUnderWater());
        out.addProperty("canStartSwimming", pig.canStartSwimming());
        out.addProperty("swimmingAfter", pig.isSwimming());
        ctx.recordReturn("Entity.updateSwimming", out);

        pig.stopRiding();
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
