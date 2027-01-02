package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.BlockLightEngine;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1362: {@code net/minecraft/world/level/lighting/BlockLightEngine#m_284192_} (propagateLightSources).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/lighting/BlockLightEngine.java.patch#2.1}:
 * calling position-sensitive {@code BlockState#getLightEmission(BlockGetter, BlockPos)} instead of
 * {@code BlockState#getLightEmission()}.
 */
public final class Q1362Scenario implements QuestionScenario {
    private static final ResourceLocation LIGHT_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1362_dynamic_light");
    private static final BlockPos TARGET_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1362";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customLight = getOrRegisterLightBlock();
        try {
            level.setBlock(TARGET_POS, customLight.defaultBlockState(), 2);
            BlockLightEngine engine = new BlockLightEngine(level.getChunkSource());
            ChunkPos cp = new ChunkPos(TARGET_POS);
            engine.setLightEnabled(cp, true);
            engine.updateSectionStatus(SectionPos.of(TARGET_POS), false);
            engine.runLightUpdates();

            engine.propagateLightSources(cp);
            engine.propagateLightSources(new ChunkPos(10000, 10000));
            engine.runLightUpdates();

            JsonObject out = new JsonObject();
            out.addProperty("originLight", engine.getLightValue(TARGET_POS));
            out.addProperty("eastLight", engine.getLightValue(TARGET_POS.east()));
            ctx.recordReturn("BlockLightEngine.propagateLightSources", out);
        } finally {
            level.setBlock(TARGET_POS, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterLightBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(LIGHT_BLOCK_ID);
        if (ForgeRegistries.BLOCKS.containsKey(LIGHT_BLOCK_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<Block> builtinBlocks = (MappedRegistry<Block>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = new Block(BlockBehaviour.Properties.of().lightLevel(s -> 0)) {
                @Override
                public int getLightEmission(BlockState state, BlockGetter level, BlockPos pos) {
                    return 12;
                }
            };
            Registry.register(builtinBlocks, LIGHT_BLOCK_ID, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
