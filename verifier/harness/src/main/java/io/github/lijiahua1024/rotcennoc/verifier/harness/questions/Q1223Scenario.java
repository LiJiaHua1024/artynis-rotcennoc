package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.entity.vehicle.Minecart;
import net.minecraft.world.entity.vehicle.MinecartChest;
import net.minecraft.world.entity.vehicle.MinecartCommandBlock;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DetectorRailBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Q1223: {@code net/minecraft/world/level/block/DetectorRailBlock#m_6782_} (getAnalogOutputSignal).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/DetectorRailBlock.java.patch#2.1}:
 * checking {@code carts.get(0).getComparatorLevel() > -1} before falling back to container signal.
 */
public final class Q1223Scenario implements QuestionScenario {
    private static final BlockPos RAIL_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1223";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        DetectorRailBlock rail = (DetectorRailBlock) Blocks.DETECTOR_RAIL;
        BlockState powered = rail.defaultBlockState().setValue(DetectorRailBlock.POWERED, true);
        BlockState unpowered = rail.defaultBlockState().setValue(DetectorRailBlock.POWERED, false);

        try {
            level.setBlock(RAIL_POS, powered, 2);

            // Case 1: custom comparator level (> -1) on non-container minecart.
            Minecart custom = new Minecart(level, RAIL_POS.getX() + 0.5, RAIL_POS.getY() + 0.0625,
                    RAIL_POS.getZ() + 0.5) {
                @Override
                public int getComparatorLevel() {
                    return 11;
                }
            };
            recordWithCart(level, rail, powered, "custom_comparator_level", custom, ctx);

            // Case 2: container minecart (getComparatorLevel == -1 -> falls through to container signal).
            MinecartChest chestCart = new MinecartChest(level, RAIL_POS.getX() + 0.5, RAIL_POS.getY() + 0.0625,
                    RAIL_POS.getZ() + 0.5);
            chestCart.setItem(0, new ItemStack(Items.COBBLESTONE, 64));
            recordWithCart(level, rail, powered, "chest_minecart_container", chestCart, ctx);

            // Case 3: command block minecart (early return branch).
            MinecartCommandBlock cmdCart = new MinecartCommandBlock(level, RAIL_POS.getX() + 0.5,
                    RAIL_POS.getY() + 0.0625, RAIL_POS.getZ() + 0.5);
            cmdCart.getCommandBlock().setSuccessCount(7);
            recordWithCart(level, rail, powered, "command_block_minecart", cmdCart, ctx);

            // Case 4: powered rail with no minecart.
            recordSignal(ctx, "powered_empty", rail.getAnalogOutputSignal(powered, level, RAIL_POS));

            // Case 5: unpowered rail.
            level.setBlock(RAIL_POS, unpowered, 2);
            recordSignal(ctx, "unpowered", rail.getAnalogOutputSignal(unpowered, level, RAIL_POS));
        } finally {
            for (AbstractMinecart cart : level.getEntitiesOfClass(AbstractMinecart.class, QuestionArena.ARENA_BOX)) {
                cart.discard();
            }
            level.setBlock(RAIL_POS, Blocks.AIR.defaultBlockState(), 2);
            QuestionArena.clearArena(level);
        }
    }

    private static void recordWithCart(ServerLevel level, DetectorRailBlock rail, BlockState state,
                                       String caseName, AbstractMinecart cart, ScenarioContext ctx) {
        level.addFreshEntity(cart);
        try {
            recordSignal(ctx, caseName, rail.getAnalogOutputSignal(state, level, RAIL_POS));
        } finally {
            cart.discard();
        }
    }

    private static void recordSignal(ScenarioContext ctx, String caseName, int signal) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("signal", signal);
        ctx.recordReturn("DetectorRailBlock.getAnalogOutputSignal", out);
    }
}
