package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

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
import net.minecraft.world.level.lighting.LightEngine;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1364: {@code net/minecraft/world/level/lighting/LightEngine#m_284387_} (hasDifferentLightProperties).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/lighting/LightEngine.java.patch#1.1}:
 * uses position-aware {@code getLightEmission(level, pos)} instead of static {@code getLightEmission()}.
 */
public final class Q1364Scenario implements QuestionScenario {
    private static final ResourceLocation DYNAMIC_LIGHT_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1364_dynamic_light");
    private static final ResourceLocation BASE_LIGHT_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1364_base_light");
    private static final BlockPos LIT_POS = QuestionArena.ORIGIN;
    private static final BlockPos DARK_POS = QuestionArena.ORIGIN.east();

    @Override
    public String questionId() {
        return "Q1364";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block dynamicLight = getOrRegisterDynamicLight();
        Block baseLight = getOrRegisterBaseLight();
        BlockState dynState = dynamicLight.defaultBlockState();
        BlockState baseState = baseLight.defaultBlockState();

        // Case 1: dynamic light at LIT_POS (emission 15 vs 0, identical lightBlock/occlusion) -> Forge true, vanilla false.
        record(ctx, "dynamic_vs_base_lit",
                LightEngine.hasDifferentLightProperties(level, LIT_POS, dynState, baseState));

        // Case 2: dynamic light at DARK_POS (emission 0 vs 0) -> false.
        record(ctx, "dynamic_vs_base_dark",
                LightEngine.hasDifferentLightProperties(level, DARK_POS, dynState, baseState));

        // Case 3: identical states -> false.
        record(ctx, "same_state",
                LightEngine.hasDifferentLightProperties(level, LIT_POS, dynState, dynState));

        // Case 4: vanilla glowstone vs glass -> true.
        record(ctx, "glowstone_vs_glass",
                LightEngine.hasDifferentLightProperties(level, LIT_POS,
                        Blocks.GLOWSTONE.defaultBlockState(), Blocks.GLASS.defaultBlockState()));
    }

    private static void record(ScenarioContext ctx, String caseName, boolean different) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("different", different);
        ctx.recordReturn("LightEngine.hasDifferentLightProperties", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterDynamicLight() {
        Block existing = ForgeRegistries.BLOCKS.getValue(DYNAMIC_LIGHT_ID);
        if (ForgeRegistries.BLOCKS.containsKey(DYNAMIC_LIGHT_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = new Block(BlockBehaviour.Properties.copy(Blocks.GLASS)) {
                @Override
                public int getLightEmission(BlockState state, BlockGetter getter, BlockPos pos) {
                    return pos.getX() == LIT_POS.getX() ? 15 : 0;
                }
            };
            blockReg.register(DYNAMIC_LIGHT_ID, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterBaseLight() {
        Block existing = ForgeRegistries.BLOCKS.getValue(BASE_LIGHT_ID);
        if (ForgeRegistries.BLOCKS.containsKey(BASE_LIGHT_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = new Block(BlockBehaviour.Properties.copy(Blocks.GLASS));
            blockReg.register(BASE_LIGHT_ID, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
