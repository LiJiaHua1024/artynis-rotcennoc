package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import net.minecraftforge.common.capabilities.ForgeCapabilities;

/**
 * Q1304: {@code net/minecraft/world/level/block/entity/BrewingStandBlockEntity#<init>}.
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/entity/BrewingStandBlockEntity.java.patch#4.1}:
 * initializing {@code SidedInvWrapper} handlers and exposing {@code getCapability}, {@code invalidateCaps},
 * and {@code reviveCaps}.
 */
public final class Q1304Scenario implements QuestionScenario {
    private static final BlockPos POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1304";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        level.setBlock(POS, Blocks.BREWING_STAND.defaultBlockState(), Block.UPDATE_CLIENTS);
        try {
            BrewingStandBlockEntity be = (BrewingStandBlockEntity) level.getBlockEntity(POS);
            JsonObject out = new JsonObject();
            out.addProperty("upPresent", be.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.UP).isPresent());
            out.addProperty("downPresent", be.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.DOWN).isPresent());
            out.addProperty("northPresent", be.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.NORTH).isPresent());
            out.addProperty("eastPresent", be.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.EAST).isPresent());
            out.addProperty("nullPresent", be.getCapability(ForgeCapabilities.ITEM_HANDLER, null).isPresent());
            out.addProperty("energyPresent", be.getCapability(ForgeCapabilities.ENERGY, Direction.UP).isPresent());

            be.invalidateCaps();
            out.addProperty("upAfterInvalidate", be.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.UP).isPresent());

            be.reviveCaps();
            out.addProperty("upAfterRevive", be.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.UP).isPresent());

            be.setRemoved();
            out.addProperty("upAfterRemoved", be.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.UP).isPresent());
            ctx.recordReturn("BrewingStandBlockEntity.<init>", out);
        } finally {
            level.setBlock(POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }
}
