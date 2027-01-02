package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;

/**
 * Q1292: {@code net/minecraft/world/level/block/entity/AbstractFurnaceBlockEntity#m_142466_} (load).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/entity/AbstractFurnaceBlockEntity.java.patch#3.1}:
 * reading {@code BurnTime}, {@code CookTime}, and {@code CookTimeTotal} as {@code int} instead of {@code short}.
 */
public final class Q1292Scenario implements QuestionScenario {
    private static final BlockPos POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1292";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        level.setBlock(POS, Blocks.FURNACE.defaultBlockState(), Block.UPDATE_CLIENTS);
        try {
            FurnaceBlockEntity be = (FurnaceBlockEntity) level.getBlockEntity(POS);
            CompoundTag input = new CompoundTag();
            input.putInt("BurnTime", 40000);
            input.putInt("CookTime", 35000);
            input.putInt("CookTimeTotal", 50000);
            be.load(input);

            CompoundTag saved = be.saveWithoutMetadata();
            JsonObject out = new JsonObject();
            out.addProperty("burnTime", saved.getInt("BurnTime"));
            out.addProperty("cookTime", saved.getInt("CookTime"));
            out.addProperty("cookTimeTotal", saved.getInt("CookTimeTotal"));
            ctx.recordReturn("AbstractFurnaceBlockEntity.load", out);
        } finally {
            level.setBlock(POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }
}
