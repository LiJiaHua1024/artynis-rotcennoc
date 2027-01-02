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
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1195: {@code net/minecraft/world/level/block/Block#shouldRenderFace}.
 *
 * <p>Covers {@code Block.java.patch#3.1}: {@code supportsExternalFaceHiding() &&
 * hidesNeighborFace(...)}.
 */
public final class Q1195Scenario implements QuestionScenario {
    private static final ResourceLocation EXT_TRUE_ID = new ResourceLocation(TestMod.MOD_ID, "q1195_ext_true");
    private static final ResourceLocation EXT_FALSE_ID = new ResourceLocation(TestMod.MOD_ID, "q1195_ext_false");
    private static final ResourceLocation HIDER_TRUE_ID = new ResourceLocation(TestMod.MOD_ID, "q1195_hider_true");
    private static final ResourceLocation HIDER_FALSE_ID = new ResourceLocation(TestMod.MOD_ID, "q1195_hider_false");
    private static final ResourceLocation SKIP_TRUE_ID = new ResourceLocation(TestMod.MOD_ID, "q1195_skip_true");

    @Override
    public String questionId() {
        return "Q1195";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block extTrue = getOrRegister(EXT_TRUE_ID, 0);
        Block extFalse = getOrRegister(EXT_FALSE_ID, 1);
        Block hiderTrue = getOrRegister(HIDER_TRUE_ID, 2);
        Block hiderFalse = getOrRegister(HIDER_FALSE_ID, 3);
        Block skipTrue = getOrRegister(SKIP_TRUE_ID, 4);

        BlockPos pos = QuestionArena.ORIGIN.above();
        BlockPos neighborPos = pos.east();
        BlockState prevPos = level.getBlockState(pos);
        BlockState prevNeighbor = level.getBlockState(neighborPos);

        try {
            recordFace(ctx, level, pos, neighborPos, "skip_rendering_true", skipTrue.defaultBlockState(), hiderFalse.defaultBlockState());
            recordFace(ctx, level, pos, neighborPos, "ext_true_hider_true", extTrue.defaultBlockState(), hiderTrue.defaultBlockState());
            recordFace(ctx, level, pos, neighborPos, "ext_true_hider_false", extTrue.defaultBlockState(), hiderFalse.defaultBlockState());
            recordFace(ctx, level, pos, neighborPos, "ext_false_hider_true", extFalse.defaultBlockState(), hiderTrue.defaultBlockState());
            recordFace(ctx, level, pos, neighborPos, "ext_false_hider_false", extFalse.defaultBlockState(), hiderFalse.defaultBlockState());
        } finally {
            level.setBlock(neighborPos, prevNeighbor, 2);
            level.setBlock(pos, prevPos, 2);
        }
    }

    private static void recordFace(
            ScenarioContext ctx,
            ServerLevel level,
            BlockPos pos,
            BlockPos neighborPos,
            String caseName,
            BlockState selfState,
            BlockState neighborState) {
        level.setBlock(pos, selfState, 2);
        level.setBlock(neighborPos, neighborState, 2);
        boolean shouldRender = Block.shouldRenderFace(selfState, level, pos, Direction.EAST, neighborPos);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("shouldRender", shouldRender);
        ctx.recordReturn("Block.shouldRenderFace", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegister(ResourceLocation id, int kind) {
        Block existing = ForgeRegistries.BLOCKS.getValue(id);
        if (ForgeRegistries.BLOCKS.containsKey(id) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            BlockBehaviour.Properties props = BlockBehaviour.Properties.of().noOcclusion();
            Block block = switch (kind) {
                case 0 -> new Block(props) {
                    @Override
                    public boolean supportsExternalFaceHiding(BlockState state) {
                        return true;
                    }
                };
                case 1 -> new Block(props) {
                    @Override
                    public boolean supportsExternalFaceHiding(BlockState state) {
                        return false;
                    }
                };
                case 2 -> new Block(props) {
                    @Override
                    public boolean supportsExternalFaceHiding(BlockState state) {
                        return false;
                    }

                    @Override
                    public boolean hidesNeighborFace(BlockGetter lvl, BlockPos p, BlockState s, BlockState n, Direction dir) {
                        return true;
                    }
                };
                case 3 -> new Block(props) {
                    @Override
                    public boolean supportsExternalFaceHiding(BlockState state) {
                        return false;
                    }

                    @Override
                    public boolean hidesNeighborFace(BlockGetter lvl, BlockPos p, BlockState s, BlockState n, Direction dir) {
                        return false;
                    }
                };
                default -> new Block(props) {
                    @Override
                    public boolean skipRendering(BlockState s, BlockState n, Direction dir) {
                        return true;
                    }
                };
            };
            blockReg.register(id, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
