package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;

/**
 * Q0685: {@code net/minecraft/world/entity/Entity#isEyeInFluid}.
 *
 * <p>Covers {@code Entity.java.patch#17.3}:
 * <ul>
 *   <li>{@code p_204030_ == FluidTags.WATER} -> {@code isEyeInFluidType(ForgeMod.WATER_TYPE.get())}</li>
 *   <li>{@code p_204030_ == FluidTags.LAVA} -> {@code isEyeInFluidType(ForgeMod.LAVA_TYPE.get())}</li>
 *   <li>other {@link TagKey} -> fallback {@code fluidOnEyes.contains(tag)}</li>
 * </ul>
 */
public final class Q0685Scenario implements QuestionScenario {
    private static final BlockPos CENTER = QuestionArena.ORIGIN;
    private static final TagKey<Fluid> OTHER_FLUID_TAG =
            TagKey.create(Registries.FLUID, new ResourceLocation(TestMod.MOD_ID, "q0685_other_fluid"));

    @Override
    public String questionId() {
        return "Q0685";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Pig pig = new Pig(EntityType.PIG, level);
        pig.setInvulnerable(true);
        pig.setNoAi(true);
        pig.setNoGravity(true);

        try {
            buildTankWalls(level, Blocks.STONE.defaultBlockState());

            // Case 1: Eyes in air.
            probeFluid(ctx, level, pig, "air", Blocks.AIR.defaultBlockState());

            // Case 2: Eyes submerged in water -> WATER branch returns true on Forge, false when reverted.
            probeFluid(ctx, level, pig, "water", Blocks.WATER.defaultBlockState());

            // Case 3: Eyes submerged in lava -> LAVA branch returns true on Forge, false when reverted.
            probeFluid(ctx, level, pig, "lava", Blocks.LAVA.defaultBlockState());
        } finally {
            setTankInterior(level, Blocks.AIR.defaultBlockState());
            buildTankWalls(level, Blocks.AIR.defaultBlockState());
            pig.clearFire();
            pig.discard();
        }
    }

    private static void probeFluid(ScenarioContext ctx, ServerLevel level, Pig pig, String caseName, BlockState fill) {
        setTankInterior(level, fill);
        pig.setPos(CENTER.getX() + 0.5D, CENTER.getY(), CENTER.getZ() + 0.5D);
        pig.clearFire();
        pig.baseTick();

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("eyeInWater", pig.isEyeInFluid(FluidTags.WATER));
        out.addProperty("eyeInLava", pig.isEyeInFluid(FluidTags.LAVA));
        out.addProperty("eyeInOtherTag", pig.isEyeInFluid(OTHER_FLUID_TAG));
        ctx.recordReturn("Entity.isEyeInFluid", out);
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
