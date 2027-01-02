package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestCounterCapability;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * Q1302: {@code net/minecraft/world/level/block/entity/BlockEntity#m_142466_} (load)
 * and {@code #m_183515_} (saveAdditional).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/entity/BlockEntity.java.patch#3.1}
 * and {@code #3.2}: persisting {@code ForgeData} and {@code ForgeCaps}.
 */
public final class Q1302Scenario implements QuestionScenario {
    private static final BlockPos POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1302";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        level.setBlock(POS, TestMod.TEST_ENTITY_BLOCK.get().defaultBlockState(), Block.UPDATE_CLIENTS);
        try {
            BlockEntity be = level.getBlockEntity(POS);
            be.getPersistentData().putString("q1302_key", "persisted_val");
            be.getCapability(TestCounterCapability.CAPABILITY).ifPresent(c -> c.setValue(42));
            CompoundTag saved = be.saveWithoutMetadata();

            // Place a fresh BE to cover both load branches (with and without ForgeData/ForgeCaps).
            level.setBlock(POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(POS, TestMod.TEST_ENTITY_BLOCK.get().defaultBlockState(), Block.UPDATE_CLIENTS);
            BlockEntity fresh = level.getBlockEntity(POS);
            CompoundTag savedEmpty = fresh.saveWithoutMetadata();
            fresh.load(new CompoundTag());
            fresh.load(saved);

            int loadedCounter = fresh.getCapability(TestCounterCapability.CAPABILITY)
                    .map(TestCounterCapability.ITestCounter::getValue)
                    .orElse(-1);

            JsonObject out = new JsonObject();
            out.addProperty("savedEmptyHasForgeData", savedEmpty.contains("ForgeData"));
            out.addProperty("savedHasForgeData", saved.contains("ForgeData"));
            out.addProperty("savedHasForgeCaps", saved.contains("ForgeCaps"));
            out.addProperty("loadedKey", fresh.getPersistentData().getString("q1302_key"));
            out.addProperty("loadedCounter", loadedCounter);
            ctx.recordReturn("BlockEntity.loadAndSaveAdditional", out);
        } finally {
            level.setBlock(POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }
}
