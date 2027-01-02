package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.enchantment.FrostWalkerEnchantment;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.event.level.BlockEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Q1139: {@code net/minecraft/world/item/enchantment/FrostWalkerEnchantment#m_45018_} (onEntityMoved).
 *
 * <p>Covers {@code patches/net/minecraft/world/item/enchantment/FrostWalkerEnchantment.java.patch#1.1}:
 * gating frosted ice placement on {@code !ForgeEventFactory.onBlockPlace(living, BlockSnapshot.create(...), Direction.UP)}.
 */
public final class Q1139Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1139";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1139Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        player.setOnGround(true);

        final boolean[] cancelPlace = new boolean[]{false};
        final List<String> placedPositions = new ArrayList<>();

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((BlockEvent.EntityPlaceEvent event) -> {
                if (event.getEntity() != player) {
                    return;
                }
                BlockPos pos = event.getPos();
                placedPositions.add(pos.getX() + "," + pos.getY() + "," + pos.getZ());
                if (cancelPlace[0]) {
                    event.setCanceled(true);
                }
            });

            // Case 1: BlockPlace event canceled -> water stays water.
            fillWaterPool(level);
            placedPositions.clear();
            cancelPlace[0] = true;
            FrostWalkerEnchantment.onEntityMoved(player, level, QuestionArena.ORIGIN, 1);
            recordCase(ctx, level, "place_canceled", placedPositions);

            // Case 2: BlockPlace event allowed -> water turns into frosted ice.
            fillWaterPool(level);
            placedPositions.clear();
            cancelPlace[0] = false;
            FrostWalkerEnchantment.onEntityMoved(player, level, QuestionArena.ORIGIN, 1);
            recordCase(ctx, level, "place_allowed", placedPositions);
        } finally {
            for (int dx = -4; dx <= 4; dx++) {
                for (int dz = -4; dz <= 4; dz++) {
                    level.setBlock(new BlockPos(
                            QuestionArena.ORIGIN.getX() + dx,
                            QuestionArena.ORIGIN.getY() - 1,
                            QuestionArena.ORIGIN.getZ() + dz), Blocks.STONE.defaultBlockState(), 3);
                }
            }
        }
    }

    private static void fillWaterPool(ServerLevel level) {
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                level.setBlock(new BlockPos(
                        QuestionArena.ORIGIN.getX() + dx,
                        QuestionArena.ORIGIN.getY() - 1,
                        QuestionArena.ORIGIN.getZ() + dz), Blocks.WATER.defaultBlockState(), 3);
                level.setBlock(new BlockPos(
                        QuestionArena.ORIGIN.getX() + dx,
                        QuestionArena.ORIGIN.getY(),
                        QuestionArena.ORIGIN.getZ() + dz), Blocks.AIR.defaultBlockState(), 3);
            }
        }
    }

    private static void recordCase(ScenarioContext ctx, ServerLevel level, String caseName, List<String> eventCoords) {
        int frostedCount = 0;
        int waterCount = 0;
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                BlockPos p = new BlockPos(
                        QuestionArena.ORIGIN.getX() + dx,
                        QuestionArena.ORIGIN.getY() - 1,
                        QuestionArena.ORIGIN.getZ() + dz);
                if (level.getBlockState(p).is(Blocks.FROSTED_ICE)) {
                    frostedCount++;
                } else if (level.getBlockState(p).is(Blocks.WATER)) {
                    waterCount++;
                }
            }
        }
        Collections.sort(eventCoords);
        JsonArray arr = new JsonArray();
        for (String c : eventCoords) {
            arr.add(c);
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("frostedCount", frostedCount);
        out.addProperty("waterCount", waterCount);
        out.add("events", arr);
        ctx.recordReturn("FrostWalkerEnchantment.onEntityMoved", out);
    }
}
