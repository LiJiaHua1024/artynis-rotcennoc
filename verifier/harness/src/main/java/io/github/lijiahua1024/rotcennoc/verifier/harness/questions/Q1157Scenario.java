package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ComparatorBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Q1157: {@code net/minecraft/world/level/Level#m_46747_} (removeBlockEntity).
 *
 * <p>Covers {@code Level.java.patch#10.1}: calling
 * {@code this.updateNeighbourForOutputSignal(pos, getBlockState(pos).getBlock())} after removing
 * a block entity.
 */
public final class Q1157Scenario implements QuestionScenario {
    private static final BlockPos CHEST_POS = QuestionArena.ORIGIN;
    private static final BlockPos WALL_POS = CHEST_POS.east();
    private static final BlockPos COMP_POS = CHEST_POS.east(2);

    @Override
    public String questionId() {
        return "Q1157";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        try {
            level.setBlock(CHEST_POS, Blocks.CHEST.defaultBlockState(), Block.UPDATE_CLIENTS);
            ChestBlockEntity chest = (ChestBlockEntity) level.getBlockEntity(CHEST_POS);
            chest.setItem(0, new ItemStack(Items.DIAMOND, 64));

            level.setBlock(WALL_POS, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            BlockState poweredComp = Blocks.COMPARATOR.defaultBlockState()
                    .setValue(ComparatorBlock.FACING, Direction.WEST)
                    .setValue(ComparatorBlock.POWERED, true);
            level.setBlock(COMP_POS, poweredComp, Block.UPDATE_CLIENTS);

            boolean scheduledBefore = level.getBlockTicks().hasScheduledTick(COMP_POS, Blocks.COMPARATOR);
            boolean poweredBefore = level.getBlockState(COMP_POS).getValue(ComparatorBlock.POWERED);

            // Directly remove block entity without replacing blockstate; Forge notifies neighbors.
            level.removeBlockEntity(CHEST_POS);

            boolean scheduledAfter = level.getBlockTicks().hasScheduledTick(COMP_POS, Blocks.COMPARATOR);
            boolean poweredAfterTick = level.getBlockState(COMP_POS).getValue(ComparatorBlock.POWERED);
            if (scheduledAfter) {
                BlockState compState = level.getBlockState(COMP_POS);
                compState.tick(level, COMP_POS, RandomSource.create(1157L));
                poweredAfterTick = level.getBlockState(COMP_POS).getValue(ComparatorBlock.POWERED);
            }

            JsonObject out = new JsonObject();
            out.addProperty("scheduledBefore", scheduledBefore);
            out.addProperty("poweredBefore", poweredBefore);
            out.addProperty("scheduledAfter", scheduledAfter);
            out.addProperty("poweredAfterTick", poweredAfterTick);
            out.addProperty("beNullAfter", level.getBlockEntity(CHEST_POS) == null);
            ctx.recordReturn("Level.removeBlockEntity", out);
        } finally {
            level.setBlock(COMP_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(WALL_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(CHEST_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }
}
