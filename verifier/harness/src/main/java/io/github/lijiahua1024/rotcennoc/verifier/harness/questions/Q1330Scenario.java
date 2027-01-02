package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Q1330: {@code net/minecraft/world/level/chunk/ChunkAccess#m_284254_} (findBlockLightSources).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/chunk/ChunkAccess.java.patch#1.1}:
 * calling {@code state.getLightEmission(this, pos) != 0} via {@code findBlocks} instead of the
 * context-free {@code state.getLightEmission() != 0}.
 */
public final class Q1330Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1330_dynamic_light_block");
    private static final BlockPos LIT_POS = QuestionArena.ORIGIN;
    private static final BlockPos UNLIT_POS = QuestionArena.ORIGIN.east(1);
    private static final BlockPos GLOWSTONE_POS = QuestionArena.ORIGIN.east(2);
    private static final BlockPos STONE_POS = QuestionArena.ORIGIN.east(3);

    @Override
    public String questionId() {
        return "Q1330";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block dynamicLight = getOrRegisterDynamicLightBlock();
        try {
            level.setBlock(LIT_POS, dynamicLight.defaultBlockState(), 3);
            level.setBlock(UNLIT_POS, dynamicLight.defaultBlockState(), 3);
            level.setBlock(GLOWSTONE_POS, Blocks.GLOWSTONE.defaultBlockState(), 3);
            level.setBlock(STONE_POS, Blocks.STONE.defaultBlockState(), 3);

            ChunkAccess chunk = level.getChunk(LIT_POS);
            List<String> matched = new ArrayList<>();
            chunk.findBlockLightSources((pos, state) -> {
                BlockPos imm = pos.immutable();
                if (imm.equals(LIT_POS)) {
                    matched.add("dynamic_lit");
                } else if (imm.equals(UNLIT_POS)) {
                    matched.add("dynamic_unlit");
                } else if (imm.equals(GLOWSTONE_POS)) {
                    matched.add("vanilla_glowstone");
                } else if (imm.equals(STONE_POS)) {
                    matched.add("vanilla_stone");
                }
            });
            Collections.sort(matched);

            JsonObject out = new JsonObject();
            out.addProperty("case", "chunk_find_block_light_sources");
            JsonArray arr = new JsonArray();
            for (String tag : matched) {
                arr.add(tag);
            }
            out.add("found", arr);
            out.addProperty("foundCount", matched.size());
            ctx.recordReturn("ChunkAccess.findBlockLightSources", out);
        } finally {
            level.setBlock(LIT_POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(UNLIT_POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(GLOWSTONE_POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(STONE_POS, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterDynamicLightBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_BLOCK_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_BLOCK_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block custom = new DynamicLightBlock(BlockBehaviour.Properties.copy(Blocks.STONE));
            blockReg.register(CUSTOM_BLOCK_ID, custom);
            return custom;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    private static final class DynamicLightBlock extends Block {
        private DynamicLightBlock(BlockBehaviour.Properties properties) {
            super(properties);
        }

        @Override
        public int getLightEmission(BlockState state, BlockGetter level, BlockPos pos) {
            // Return non-zero for BlockPos.ZERO so LevelChunkSection#maybeHas keeps this section.
            if (pos.equals(BlockPos.ZERO) || pos.equals(LIT_POS)) {
                return 12;
            }
            return 0;
        }
    }
}
