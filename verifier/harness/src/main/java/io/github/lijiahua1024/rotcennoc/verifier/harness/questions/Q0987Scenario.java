package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.common.ForgeMod;

/**
 * Q0987: {@code net/minecraft/world/inventory/AbstractContainerMenu#m_38889_} (stillValid).
 *
 * <p>Covers {@code patches/net/minecraft/world/inventory/AbstractContainerMenu.java.patch#1.1}:
 * uses {@code ForgeMod.BLOCK_REACH + 3.5} instead of fixed {@code 64.0} squared distance.
 */
public final class Q0987Scenario implements QuestionScenario {
    private static final BlockPos TABLE_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q0987";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0987Player", TABLE_POS, GameType.SURVIVAL, ctx);
        AttributeInstance reachAttr = player.getAttribute(ForgeMod.BLOCK_REACH.get());
        if (reachAttr == null) {
            throw new IllegalStateException("Player missing ForgeMod.BLOCK_REACH attribute");
        }
        double savedReach = reachAttr.getBaseValue();
        ContainerLevelAccess access = ContainerLevelAccess.create(level, TABLE_POS);

        try {
            level.setBlock(TABLE_POS, Blocks.CRAFTING_TABLE.defaultBlockState(), 3);

            // Case 1: reduced reach (2.0 + 3.5 = 5.5) at distance 6.5 -> Forge false, reverted vanilla true (6.5 <= 8.0).
            reachAttr.setBaseValue(2.0D);
            player.setPos(TABLE_POS.getX() + 0.5D + 6.5D, TABLE_POS.getY(), TABLE_POS.getZ() + 0.5D);
            record(ctx, "reduced_reach_out_of_range", MenuHelper.check(access, player, Blocks.CRAFTING_TABLE));

            // Case 2: extended reach (10.0 + 3.5 = 13.5) at distance 10.0 -> Forge true, reverted vanilla false (10.0 > 8.0).
            reachAttr.setBaseValue(10.0D);
            player.setPos(TABLE_POS.getX() + 0.5D + 10.0D, TABLE_POS.getY(), TABLE_POS.getZ() + 0.5D);
            record(ctx, "extended_reach_in_range", MenuHelper.check(access, player, Blocks.CRAFTING_TABLE));

            // Case 3: wrong block -> false.
            level.setBlock(TABLE_POS, Blocks.STONE.defaultBlockState(), 3);
            player.setPos(TABLE_POS.getX() + 0.5D, TABLE_POS.getY(), TABLE_POS.getZ() + 0.5D);
            record(ctx, "wrong_block", MenuHelper.check(access, player, Blocks.CRAFTING_TABLE));
        } finally {
            reachAttr.setBaseValue(savedReach);
            level.setBlock(TABLE_POS, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static void record(ScenarioContext ctx, String caseName, boolean valid) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("stillValid", valid);
        ctx.recordReturn("AbstractContainerMenu.stillValid", out);
    }

    private static final class MenuHelper extends AbstractContainerMenu {
        private MenuHelper() {
            super(null, 0);
        }

        static boolean check(ContainerLevelAccess access, Player player, Block block) {
            return stillValid(access, player, block);
        }

        @Override
        public ItemStack quickMoveStack(Player player, int index) {
            return ItemStack.EMPTY;
        }

        @Override
        public boolean stillValid(Player player) {
            return false;
        }
    }
}
