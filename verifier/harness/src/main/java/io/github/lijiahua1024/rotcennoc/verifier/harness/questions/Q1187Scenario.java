package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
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
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RailBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1187: {@code net/minecraft/world/level/block/BaseRailBlock#m_6810_} (onRemove).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/BaseRailBlock.java.patch#4.1}:
 * {@code if (getRailDirection(state, level, pos, null).isAscending()) level.updateNeighborsAt(pos.above(), this);}.
 */
public final class Q1187Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_RAIL_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1187_ascending_rail");
    private static final ResourceLocation PROBE_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1187_neighbor_probe");
    private static final BlockPos RAIL_POS = QuestionArena.ORIGIN;
    private static final BlockPos PROBE_POS = QuestionArena.ORIGIN.above(2);

    @Override
    public String questionId() {
        return "Q1187";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        RailBlock customRail = getOrRegisterCustomRail();
        Block probeBlock = getOrRegisterProbeBlock();
        // Place probe at RAIL_POS.above(2) so it receives updateNeighborsAt(RAIL_POS.above(), rail)
        // when calling rail.onRemove directly.
        level.setBlock(PROBE_POS, probeBlock.defaultBlockState(), 2);

        final String[] currentCase = new String[]{""};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            BlockState customFlatState = customRail.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.NORTH_SOUTH);
            BlockState vanillaFlatState = Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.NORTH_SOUTH);

            // Case 1: flat state property, getRailDirection returns ASCENDING_EAST -> Forge notifies pos.above().
            currentCase[0] = "custom_rail_ascending_override";
            level.setBlock(RAIL_POS, customFlatState, 2);
            customRail.onRemove(customFlatState, level, RAIL_POS, Blocks.AIR.defaultBlockState(), false);
            recordCase(ctx, currentCase[0]);

            // Case 2: vanilla flat rail -> does not notify pos.above().
            currentCase[0] = "vanilla_flat_rail";
            level.setBlock(RAIL_POS, vanillaFlatState, 2);
            Blocks.RAIL.onRemove(vanillaFlatState, level, RAIL_POS, Blocks.AIR.defaultBlockState(), false);
            recordCase(ctx, currentCase[0]);

            // Case 3: isMoving == true -> skips notification.
            currentCase[0] = "custom_rail_moving";
            customRail.onRemove(customFlatState, level, RAIL_POS, Blocks.AIR.defaultBlockState(), true);
            recordCase(ctx, currentCase[0]);
        } finally {
            level.setBlock(PROBE_POS, Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(RAIL_POS, Blocks.AIR.defaultBlockState(), 2);
            QuestionArena.clearArena(level);
        }
    }

    private static void recordCase(ScenarioContext ctx, String caseName) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("done", true);
        ctx.recordReturn("BaseRailBlock.onRemove", out);
    }

    @SuppressWarnings("unchecked")
    private static RailBlock getOrRegisterCustomRail() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_RAIL_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_RAIL_ID) && existing instanceof RailBlock rail) {
            return rail;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            RailBlock rail = new RailBlock(BlockBehaviour.Properties.copy(Blocks.RAIL)) {
                @Override
                public RailShape getRailDirection(BlockState state, BlockGetter world, BlockPos pos,
                                                  AbstractMinecart cart) {
                    return RailShape.ASCENDING_EAST;
                }
            };
            blockReg.register(CUSTOM_RAIL_ID, rail);
            return rail;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterProbeBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(PROBE_BLOCK_ID);
        if (ForgeRegistries.BLOCKS.containsKey(PROBE_BLOCK_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block probe = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public void neighborChanged(BlockState state, Level level, BlockPos pos,
                                            Block block, BlockPos fromPos, boolean isMoving) {
                    TestHooks.emit("Q1187.neighborChanged",
                            "fromBlock", BuiltInRegistries.BLOCK.getKey(block).toString(),
                            "dy", fromPos.getY() - RAIL_POS.getY());
                }
            };
            blockReg.register(PROBE_BLOCK_ID, probe);
            return probe;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
