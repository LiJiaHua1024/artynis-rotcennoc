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
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.common.ForgeMod;

import java.util.UUID;

/**
 * Question Q1005:
 * {@code net/minecraft/world/inventory/ItemCombinerMenu#m_6875_} (stillValid).
 *
 * <p>Covers {@code patches/net/minecraft/world/inventory/ItemCombinerMenu.java.patch#1.1}:
 * replacing fixed 64.0 squared distance check with {@code (ForgeMod.BLOCK_REACH + 3.5)^2}, while
 * exercising both sides of {@code !isValidBlock(...)} and the distance comparison.
 */
public final class Q1005Scenario implements QuestionScenario {
    private static final UUID BOOST_REACH_UUID = UUID.fromString("00000000-0000-4000-8000-000000001005");
    private static final UUID REDUCE_REACH_UUID = UUID.fromString("00000000-0000-4000-8000-000000011005");

    @Override
    public String questionId() {
        return "Q1005";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        BlockPos anvilPos = QuestionArena.ORIGIN;
        level.setBlock(anvilPos, Blocks.ANVIL.defaultBlockState(), 3);

        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1005Player", anvilPos, GameType.SURVIVAL, ctx);
        AnvilMenu menu = new AnvilMenu(1, player.getInventory(), ContainerLevelAccess.create(level, anvilPos));
        AttributeInstance reachAttr = player.getAttribute(ForgeMod.BLOCK_REACH.get());

        try {
            if (reachAttr != null) {
                reachAttr.removeModifier(BOOST_REACH_UUID);
                reachAttr.removeModifier(REDUCE_REACH_UUID);
            }

            // Case 1: Valid block, default reach, player at block center (distSq = 0 <= 64).
            player.setPos(anvilPos.getX() + 0.5, anvilPos.getY() + 0.5, anvilPos.getZ() + 0.5);
            recordCase(ctx, "default_near", menu.stillValid(player));

            // Case 2: Valid block, default reach, player at distance 10 (distSq = 100 > 64).
            player.setPos(anvilPos.getX() + 10.5, anvilPos.getY() + 0.5, anvilPos.getZ() + 0.5);
            recordCase(ctx, "default_far_10", menu.stillValid(player));

            // Case 3: Boosted BLOCK_REACH (+4.0 -> reach = 12.0, reach^2 = 144) at distance 10 (distSq = 100).
            // Forge returns true; reverted vanilla (64.0) returns false.
            if (reachAttr != null) {
                reachAttr.addTransientModifier(new AttributeModifier(
                        BOOST_REACH_UUID, "q1005_boost", 4.0D, AttributeModifier.Operation.ADDITION));
            }
            recordCase(ctx, "boosted_far_10", menu.stillValid(player));
            if (reachAttr != null) {
                reachAttr.removeModifier(BOOST_REACH_UUID);
            }

            // Case 4: Reduced BLOCK_REACH (-2.0 -> reach = 6.0, reach^2 = 36) at distance 7 (distSq = 49).
            // Forge returns false; reverted vanilla (64.0) returns true.
            player.setPos(anvilPos.getX() + 7.5, anvilPos.getY() + 0.5, anvilPos.getZ() + 0.5);
            if (reachAttr != null) {
                reachAttr.addTransientModifier(new AttributeModifier(
                        REDUCE_REACH_UUID, "q1005_reduce", -2.0D, AttributeModifier.Operation.ADDITION));
            }
            recordCase(ctx, "reduced_mid_7", menu.stillValid(player));
            if (reachAttr != null) {
                reachAttr.removeModifier(REDUCE_REACH_UUID);
            }

            // Case 5: Invalid block (stone instead of anvil) at distance 0 -> !isValidBlock branch true.
            level.setBlock(anvilPos, Blocks.STONE.defaultBlockState(), 3);
            player.setPos(anvilPos.getX() + 0.5, anvilPos.getY() + 0.5, anvilPos.getZ() + 0.5);
            recordCase(ctx, "invalid_block_near", menu.stillValid(player));
        } finally {
            if (reachAttr != null) {
                reachAttr.removeModifier(BOOST_REACH_UUID);
                reachAttr.removeModifier(REDUCE_REACH_UUID);
            }
            QuestionArena.clearArena(level);
        }
    }

    private static void recordCase(ScenarioContext ctx, String caseName, boolean valid) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("stillValid", valid);
        ctx.recordReturn("ItemCombinerMenu.stillValid", out);
    }
}
