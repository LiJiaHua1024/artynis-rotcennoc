package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1184: {@code net/minecraft/world/level/block/BaseFireBlock#m_49269_} (isPortal).
 *
 * <p>Covers {@code BaseFireBlock.java.patch#2.1}: checking
 * {@code state.isPortalFrame(level, pos)} instead of {@code state.is(Blocks.OBSIDIAN)}.
 */
public final class Q1184Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_FRAME_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1184_portal_frame_block");
    private static final BlockPos BASE = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1184";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customFrame = getOrRegisterCustomFrame();
        try {
            // Case 1: Custom portal frame block (not obsidian) -> Forge builds portal, vanilla leaves fire.
            runFrameCase(ctx, level, "custom_frame_portal", customFrame.defaultBlockState());

            // Case 2: Vanilla obsidian portal frame -> both build portal.
            runFrameCase(ctx, level, "obsidian_frame_portal", Blocks.OBSIDIAN.defaultBlockState());

            // Case 3: Stone frame -> neither builds portal.
            runFrameCase(ctx, level, "stone_frame_no_portal", Blocks.STONE.defaultBlockState());
        } finally {
            clearPortal(level);
        }
    }

    private static void runFrameCase(ScenarioContext ctx, ServerLevel level, String caseName, BlockState frameBlock) {
        clearPortal(level);
        // Build 4x5 portal frame along X axis: x in [0..3], y in [0..4], z = 0.
        for (int dx = 0; dx <= 3; dx++) {
            for (int dy = 0; dy <= 4; dy++) {
                boolean border = dx == 0 || dx == 3 || dy == 0 || dy == 4;
                level.setBlock(BASE.offset(dx, dy, 0),
                        border ? frameBlock : Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        }
        // Place probe position in mid-air next to the left wall (dy=2, below is AIR) so canSurvive is false
        // and BaseFireBlock.canBePlacedAt must enter BaseFireBlock#isPortal.
        BlockPos probePos = BASE.offset(1, 2, 0);
        boolean canPlace = BaseFireBlock.canBePlacedAt(level, probePos, Direction.SOUTH);

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("canBePlacedAt", canPlace);
        ctx.recordReturn("BaseFireBlock.isPortal", out);
    }

    private static void clearPortal(ServerLevel level) {
        for (int dx = 0; dx <= 3; dx++) {
            for (int dy = 0; dy <= 4; dy++) {
                level.setBlock(BASE.offset(dx, dy, 0), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomFrame() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_FRAME_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_FRAME_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public boolean isPortalFrame(BlockState state, BlockGetter level, BlockPos pos) {
                    return true;
                }
            };
            blockReg.register(CUSTOM_FRAME_ID, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
