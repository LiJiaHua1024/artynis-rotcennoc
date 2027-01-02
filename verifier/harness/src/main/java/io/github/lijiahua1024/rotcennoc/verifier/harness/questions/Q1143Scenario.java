package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonObject;
import com.mojang.serialization.MapCodec;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;

/**
 * Q1143: {@code net/minecraft/world/level/BlockGetter#m_7146_} (getLightEmission).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/BlockGetter.java.patch#2.1}:
 * delegating {@code getLightEmission(BlockPos)} to position/level-sensitive
 * {@code BlockState#getLightEmission(BlockGetter, BlockPos)} instead of static {@code BlockState#getLightEmission()}.
 */
public final class Q1143Scenario implements QuestionScenario {
    private static final BlockPos POS_HIGH = new BlockPos(2000, 100, 2000);
    private static final BlockPos POS_LOW = new BlockPos(2000, 50, 2000);
    private static final BlockPos POS_GLOW = new BlockPos(2001, 100, 2000);
    private static final BlockPos POS_AIR = new BlockPos(2002, 100, 2000);

    @Override
    public String questionId() {
        return "Q1143";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final BlockState dynamicLightState = new BlockState(
                Blocks.STONE,
                ImmutableMap.of(),
                MapCodec.unit(Blocks.STONE.defaultBlockState())) {
            @Override
            public int getLightEmission(BlockGetter getter, BlockPos pos) {
                return pos.getY() >= 100 ? 13 : 4;
            }
        };

        BlockGetter customGetter = new BlockGetter() {
            @Override
            public BlockEntity getBlockEntity(BlockPos pos) {
                return null;
            }

            @Override
            public BlockState getBlockState(BlockPos pos) {
                if (POS_HIGH.equals(pos) || POS_LOW.equals(pos)) {
                    return dynamicLightState;
                }
                if (POS_GLOW.equals(pos)) {
                    return Blocks.GLOWSTONE.defaultBlockState();
                }
                return Blocks.AIR.defaultBlockState();
            }

            @Override
            public FluidState getFluidState(BlockPos pos) {
                return Fluids.EMPTY.defaultFluidState();
            }

            @Override
            public int getHeight() {
                return 256;
            }

            @Override
            public int getMinBuildHeight() {
                return 0;
            }
        };

        recordLight(ctx, "custom_getter_high", customGetter.getLightEmission(POS_HIGH));
        recordLight(ctx, "custom_getter_low", customGetter.getLightEmission(POS_LOW));
        recordLight(ctx, "custom_getter_glowstone", customGetter.getLightEmission(POS_GLOW));
        recordLight(ctx, "custom_getter_air", customGetter.getLightEmission(POS_AIR));

        BlockPos worldPos = QuestionArena.ORIGIN;
        try {
            level.setBlock(worldPos, Blocks.GLOWSTONE.defaultBlockState(), 3);
            recordLight(ctx, "server_level_glowstone", level.getLightEmission(worldPos));
            level.setBlock(worldPos, Blocks.STONE.defaultBlockState(), 3);
            recordLight(ctx, "server_level_stone", level.getLightEmission(worldPos));
        } finally {
            level.setBlock(worldPos, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static void recordLight(ScenarioContext ctx, String caseName, int light) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("light", light);
        ctx.recordReturn("BlockGetter.getLightEmission", out);
    }
}
