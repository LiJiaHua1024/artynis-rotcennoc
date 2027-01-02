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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RedStoneWireBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1268: {@code net/minecraft/world/level/block/RedStoneWireBlock#m_55522_} (getConnectingSide).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/RedStoneWireBlock.java.patch#1.1}
 * and {@code #2.1}: using {@code BlockState#canRedstoneConnectTo}.
 */
public final class Q1268Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_CONNECT_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1268_custom_redstone_connect");
    private static final BlockPos WIRE_POS = QuestionArena.ORIGIN;
    private static final BlockPos EAST_POS = WIRE_POS.east();

    @Override
    public String questionId() {
        return "Q1268";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customConnect = getOrRegisterCustomConnectBlock();
        level.setBlock(WIRE_POS.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(WIRE_POS, Blocks.REDSTONE_WIRE.defaultBlockState(), Block.UPDATE_CLIENTS);
        try {
            // Case 1 (#1.1): solid block east, custom connectable block above east -> UP on Forge, NONE on vanilla.
            clearEast(level);
            level.setBlock(EAST_POS, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(EAST_POS.above(), customConnect.defaultBlockState(), Block.UPDATE_CLIENTS);
            recordEastSide(level, ctx, "connect_above");

            // Case 2 (#2.1): custom connectable block directly east -> SIDE on Forge, NONE on vanilla.
            clearEast(level);
            level.setBlock(EAST_POS, customConnect.defaultBlockState(), Block.UPDATE_CLIENTS);
            recordEastSide(level, ctx, "connect_side");

            // Case 3 (#2.1 below): non-conductor (glass) east, custom connectable block below east -> SIDE on Forge.
            clearEast(level);
            level.setBlock(EAST_POS, Blocks.GLASS.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(EAST_POS.below(), customConnect.defaultBlockState(), Block.UPDATE_CLIENTS);
            recordEastSide(level, ctx, "connect_below");

            // Case 4: plain stone east -> NONE.
            clearEast(level);
            level.setBlock(EAST_POS, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            recordEastSide(level, ctx, "plain_stone");
        } finally {
            clearEast(level);
            level.setBlock(WIRE_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(WIRE_POS.below(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void clearEast(ServerLevel level) {
        level.setBlock(EAST_POS.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(EAST_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(EAST_POS.below(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
    }

    private static void recordEastSide(ServerLevel level, ScenarioContext ctx, String caseName) {
        BlockState updated = Blocks.REDSTONE_WIRE.updateShape(
                Blocks.REDSTONE_WIRE.defaultBlockState(),
                Direction.EAST,
                level.getBlockState(EAST_POS),
                level,
                WIRE_POS,
                EAST_POS
        );
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("eastSide", updated.getValue(RedStoneWireBlock.EAST).name());
        ctx.recordReturn("RedStoneWireBlock.getConnectingSide", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomConnectBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_CONNECT_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_CONNECT_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block custom = new Block(BlockBehaviour.Properties.copy(Blocks.GLASS)) {
                @Override
                public boolean canRedstoneConnectTo(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
                    return true;
                }
            };
            blockReg.register(CUSTOM_CONNECT_ID, custom);
            return custom;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
