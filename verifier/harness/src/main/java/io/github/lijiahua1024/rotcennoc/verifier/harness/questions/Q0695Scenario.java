package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.ForgeMod;
import net.minecraftforge.fluids.FluidType;

/**
 * Q0695: {@code net/minecraft/world/entity/Entity#baseTick}.
 *
 * <p>Covers {@code Entity.java.patch#7.1}: scaling {@code fallDistance} by
 * {@code getFluidFallDistanceModifier(ForgeMod.LAVA_TYPE.get())} instead of hardcoded {@code 0.5F}.
 */
public final class Q0695Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0695";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        BlockPos lavaPos = QuestionArena.ORIGIN.above();
        BlockState prev = level.getBlockState(lavaPos);

        Cow customCow = new Cow(EntityType.COW, level) {
            @Override
            public boolean isInLava() {
                return true;
            }

            @Override
            public float getFluidFallDistanceModifier(FluidType type) {
                if (type == ForgeMod.LAVA_TYPE.get()) {
                    return 0.125F;
                }
                return super.getFluidFallDistanceModifier(type);
            }
        };
        Cow vanillaCow = EntityType.COW.create(level);
        if (vanillaCow == null) {
            throw new IllegalStateException("Failed to create vanilla Cow for Q0695");
        }

        try {
            level.setBlock(lavaPos, Blocks.LAVA.defaultBlockState(), 2);

            // Custom modifier inside lava (catches #7.1: 16.0 * 0.125 = 2.0 vs vanilla 8.0).
            customCow.setPos(lavaPos.getX() + 0.5, lavaPos.getY(), lavaPos.getZ() + 0.5);
            customCow.fallDistance = 16.0F;
            customCow.baseTick();
            recordFall(ctx, "custom_in_lava", customCow.fallDistance, customCow.isInLava());

            // Vanilla modifier inside lava.
            vanillaCow.setPos(lavaPos.getX() + 0.5, lavaPos.getY(), lavaPos.getZ() + 0.5);
            vanillaCow.fallDistance = 16.0F;
            vanillaCow.baseTick();
            recordFall(ctx, "vanilla_in_lava", vanillaCow.fallDistance, vanillaCow.isInLava());

            // Outside lava branch.
            level.setBlock(lavaPos, Blocks.AIR.defaultBlockState(), 2);
            customCow.fallDistance = 10.0F;
            customCow.baseTick();
            recordFall(ctx, "custom_in_air", customCow.fallDistance, customCow.isInLava());
        } finally {
            customCow.discard();
            vanillaCow.discard();
            level.setBlock(lavaPos, prev, 2);
        }
    }

    private static void recordFall(ScenarioContext ctx, String caseName, float fallDistance, boolean inLava) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("fallDistance", NbtJson.f(fallDistance));
        out.addProperty("inLava", inLava);
        ctx.recordReturn("Entity.baseTick", out);
    }
}
