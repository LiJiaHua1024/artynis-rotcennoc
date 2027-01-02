package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Q1365: {@code net/minecraft/world/level/material/FlowingFluid#getNewLiquid}.
 *
 * <p>Covers {@code FlowingFluid.java.patch#1.1} ({@code ForgeEventFactory.canCreateFluidSource})
 * and {@code #2.1} (removing {@code canConvertToSource(level)} gate before {@code j >= 2}).
 */
public final class Q1365Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1365";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        BlockPos center = QuestionArena.ORIGIN.above();
        BlockPos below = center.below();
        BlockPos north = center.north();
        BlockPos south = center.south();
        BlockPos east = center.east();
        BlockPos west = center.west();
        BlockPos[] allPos = {below, center, north, south, east, west};
        BlockState[] prev = new BlockState[allPos.length];
        for (int i = 0; i < allPos.length; i++) {
            prev[i] = level.getBlockState(allPos[i]);
        }

        String[] currentCase = {""};
        Event.Result[] resultOverride = {Event.Result.DEFAULT};
        int[] eventCount = {0};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((BlockEvent.CreateFluidSourceEvent event) -> {
                if (event.getLevel() == level && event.getPos().getY() == center.getY()) {
                    eventCount[0]++;
                    event.setResult(resultOverride[0]);
                    JsonObject out = new JsonObject();
                    out.addProperty("case", currentCase[0]);
                    out.addProperty("override", resultOverride[0].name());
                    out.addProperty("dx", event.getPos().getX() - center.getX());
                    out.addProperty("dz", event.getPos().getZ() - center.getZ());
                    ctx.recordEvent("CreateFluidSourceEvent", out);
                }
            });

            // Solid floor under center so liquid conversion runs normally.
            level.setBlock(below, Blocks.STONE.defaultBlockState(), 2);
            clearSides(level, center, north, south, east, west);

            // Case 1: water with 2 adjacent sources, DEFAULT -> source.
            level.setBlock(north, Blocks.WATER.defaultBlockState(), 2);
            level.setBlock(south, Blocks.WATER.defaultBlockState(), 2);
            runCase(ctx, Blocks.WATER, level, center, currentCase, resultOverride, eventCount, "water_two_sources_default", Event.Result.DEFAULT);

            // Case 2: water with 2 adjacent sources, DENY -> flowing.
            runCase(ctx, Blocks.WATER, level, center, currentCase, resultOverride, eventCount, "water_two_sources_deny", Event.Result.DENY);

            // Case 3: water with only 1 adjacent source -> flowing.
            level.setBlock(south, Blocks.AIR.defaultBlockState(), 2);
            runCase(ctx, Blocks.WATER, level, center, currentCase, resultOverride, eventCount, "water_one_source_default", Event.Result.DEFAULT);

            // Case 4: water with flowing neighbors (not source).
            level.setBlock(north, Blocks.WATER.defaultBlockState().setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL, 1), 2);
            level.setBlock(south, Blocks.WATER.defaultBlockState().setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL, 1), 2);
            runCase(ctx, Blocks.WATER, level, center, currentCase, resultOverride, eventCount, "water_two_flowing_default", Event.Result.DEFAULT);

            // Case 5: lava with 2 adjacent sources, DEFAULT -> flowing.
            clearSides(level, center, north, south, east, west);
            level.setBlock(north, Blocks.LAVA.defaultBlockState(), 2);
            level.setBlock(south, Blocks.LAVA.defaultBlockState(), 2);
            runCase(ctx, Blocks.LAVA, level, center, currentCase, resultOverride, eventCount, "lava_two_sources_default", Event.Result.DEFAULT);

            // Case 6: lava with 2 adjacent sources, ALLOW -> source (catches #1.1 and #2.1!).
            runCase(ctx, Blocks.LAVA, level, center, currentCase, resultOverride, eventCount, "lava_two_sources_allow", Event.Result.ALLOW);

            // Case 7: lava with 2 adjacent sources, ALLOW, non-solid air below.
            level.setBlock(below, Blocks.AIR.defaultBlockState(), 2);
            runCase(ctx, Blocks.LAVA, level, center, currentCase, resultOverride, eventCount, "lava_two_sources_allow_air_below", Event.Result.ALLOW);

            // Case 8: lava with 2 adjacent sources, ALLOW, same fluid source below.
            level.setBlock(below, Blocks.LAVA.defaultBlockState(), 2);
            runCase(ctx, Blocks.LAVA, level, center, currentCase, resultOverride, eventCount, "lava_two_sources_allow_lava_below", Event.Result.ALLOW);
        } finally {
            for (int i = 0; i < allPos.length; i++) {
                level.setBlock(allPos[i], prev[i], 2);
            }
        }
    }

    private static void clearSides(ServerLevel level, BlockPos center, BlockPos north, BlockPos south, BlockPos east, BlockPos west) {
        level.setBlock(center, Blocks.AIR.defaultBlockState(), 2);
        for (BlockPos p : new BlockPos[]{north, south, east, west}) {
            level.setBlock(p, Blocks.AIR.defaultBlockState(), 2);
        }
    }

    private static void runCase(
            ScenarioContext ctx,
            net.minecraft.world.level.block.Block liquidBlock,
            ServerLevel level,
            BlockPos center,
            String[] currentCase,
            Event.Result[] resultOverride,
            int[] eventCount,
            String caseName,
            Event.Result override) {
        currentCase[0] = caseName;
        resultOverride[0] = override;
        eventCount[0] = 0;
        BlockState flowing = liquidBlock.defaultBlockState().setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL, 2);
        level.setBlock(center, flowing, 2);
        flowing.getFluidState().tick(level, center);
        FluidState result = level.getFluidState(center);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("isSource", result.isSource());
        out.addProperty("amount", result.getAmount());
        out.addProperty("isEmpty", result.isEmpty());
        out.addProperty("eventCount", eventCount[0]);
        ctx.recordReturn("FlowingFluid.getNewLiquid", out);
    }
}
