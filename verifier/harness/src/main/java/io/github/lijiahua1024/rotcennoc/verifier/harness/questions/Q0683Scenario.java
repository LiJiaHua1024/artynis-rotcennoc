package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraftforge.common.ForgeMod;
import net.minecraftforge.fluids.FluidType;

/**
 * Q0683: {@code net/minecraft/world/entity/Entity#m_20323_} (updateFluidOnEyes).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/Entity.java.patch#14.1} (clears
 * {@code forgeFluidTypeOnEyes}) and {@code #15.1} (sets {@code forgeFluidTypeOnEyes} to the fluid type at eye level).
 */
public final class Q0683Scenario implements QuestionScenario {
    private static final BlockPos EYE_POS = QuestionArena.ORIGIN.above(1);

    @Override
    public String questionId() {
        return "Q0683";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        TestablePig pig = new TestablePig(level);
        try {
            double eyeOffset = pig.getEyeHeight();

            // Case 1 (#15.1): eyes submerged in water -> sets forgeFluidTypeOnEyes to WATER_TYPE.
            level.setBlock(EYE_POS, Blocks.WATER.defaultBlockState(), 3);
            pig.setPos(EYE_POS.getX() + 0.5D, EYE_POS.getY() + 0.2D - eyeOffset, EYE_POS.getZ() + 0.5D);
            pig.callUpdateFluidOnEyes();
            record(ctx, "in_water", pig.getEyeInFluidType());

            // Case 2 (#14.1): move eyes into air -> resets forgeFluidTypeOnEyes to EMPTY_TYPE.
            level.setBlock(EYE_POS, Blocks.AIR.defaultBlockState(), 3);
            pig.callUpdateFluidOnEyes();
            record(ctx, "after_exit_air", pig.getEyeInFluidType());

            // Case 3: eyes above thin flowing water surface inside same block (d1 <= d0 branch).
            level.setBlock(EYE_POS, Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, 6), 3);
            pig.setPos(EYE_POS.getX() + 0.5D, EYE_POS.getY() + 0.65D - eyeOffset, EYE_POS.getZ() + 0.5D);
            pig.callUpdateFluidOnEyes();
            record(ctx, "above_water_surface", pig.getEyeInFluidType());
        } finally {
            level.setBlock(EYE_POS, Blocks.AIR.defaultBlockState(), 3);
            pig.discard();
        }
    }

    private static void record(ScenarioContext ctx, String caseName, FluidType eyeFluid) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("isEmpty", eyeFluid == ForgeMod.EMPTY_TYPE.get());
        out.addProperty("isWater", eyeFluid == ForgeMod.WATER_TYPE.get());
        ctx.recordReturn("Entity.updateFluidOnEyes", out);
    }

    private static final class TestablePig extends Pig {
        TestablePig(ServerLevel level) {
            super(EntityType.PIG, level);
        }

        void callUpdateFluidOnEyes() {
            this.updateFluidOnEyes();
        }
    }
}
