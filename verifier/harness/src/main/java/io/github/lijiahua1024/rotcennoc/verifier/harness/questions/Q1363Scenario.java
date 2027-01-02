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
 * Q1363: {@code net/minecraft/world/level/lighting/BlockLightEngine#m_284436_} (getEmission).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/lighting/BlockLightEngine.java.patch#1.1}:
 * calling position-sensitive {@code BlockState#getLightEmission(BlockGetter, BlockPos)} instead of
 * {@code BlockState#getLightEmission()}.
 */
public final class Q1363Scenario implements QuestionScenario {
    private static final ResourceLocation LIGHT_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1363_dynamic_light");
    private static final BlockPos TARGET_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1363";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customLight = getOrRegisterLightBlock();
        try {
            BlockLightEngine engine = new BlockLightEngine(level.getChunkSource());
            ChunkPos cp = new ChunkPos(TARGET_POS);
            engine.setLightEnabled(cp, true);
            engine.updateSectionStatus(SectionPos.of(TARGET_POS), false);
            engine.runLightUpdates();

            level.setBlock(TARGET_POS, customLight.defaultBlockState(), 2);
            engine.checkBlock(TARGET_POS);
            engine.runLightUpdates();
            int customVal = engine.getLightValue(TARGET_POS);

            level.setBlock(TARGET_POS, Blocks.STONE.defaultBlockState(), 2);
            engine.checkBlock(TARGET_POS);
            engine.runLightUpdates();
            int stoneVal = engine.getLightValue(TARGET_POS);

            level.setBlock(TARGET_POS, Blocks.TORCH.defaultBlockState(), 2);
            engine.checkBlock(TARGET_POS);
            engine.runLightUpdates();
            int torchVal = engine.getLightValue(TARGET_POS);

            JsonObject out = new JsonObject();
            out.addProperty("customLight", customVal);
            out.addProperty("stoneLight", stoneVal);
            out.addProperty("torchLight", torchVal);
            ctx.recordReturn("BlockLightEngine.getEmission", out);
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
