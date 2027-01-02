package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.level.BlockEvent;

/**
 * Q1367: {@code net/minecraft/world/level/material/LavaFluid#m_6364_} (spreadTo).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/material/LavaFluid.java.patch#5.1}:
 * {@code ForgeEventFactory.fireFluidPlaceBlockEvent(level, pos, pos, Blocks.STONE.defaultBlockState())}.
 */
public final class Q1367Scenario implements QuestionScenario {
    private static final BlockPos LAVA_POS = QuestionArena.ORIGIN.above(2);
    private static final BlockPos TARGET_POS = QuestionArena.ORIGIN.above(1);

    @Override
    public String questionId() {
        return "Q1367";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        final String[] currentCase = new String[]{""};
        final boolean[] replaceWithDiamond = new boolean[]{false};
        final boolean[] eventFired = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((BlockEvent.FluidPlaceBlockEvent event) -> {
                if (!TARGET_POS.equals(event.getPos())) {
                    return;
                }
                eventFired[0] = true;
                if (replaceWithDiamond[0]) {
                    event.setNewState(Blocks.DIAMOND_BLOCK.defaultBlockState());
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("originalBlock", BuiltInRegistries.BLOCK.getKey(event.getOriginalState().getBlock()).toString());
                ev.addProperty("newBlock", BuiltInRegistries.BLOCK.getKey(event.getNewState().getBlock()).toString());
                ctx.recordEvent("FluidPlaceBlockEvent", ev);
            });

            // Surround LAVA_POS horizontally with stone so lava ticks downward into TARGET_POS.
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                level.setBlock(LAVA_POS.relative(dir), Blocks.STONE.defaultBlockState(), 3);
            }

            // Case 1: event replaces STONE with DIAMOND_BLOCK -> Forge places DIAMOND_BLOCK, vanilla places STONE.
            runCase(level, "water_below_replaced", Blocks.WATER.defaultBlockState(), true,
                    currentCase, replaceWithDiamond, eventFired, ctx);

            // Case 2: event leaves default STONE.
            runCase(level, "water_below_default", Blocks.WATER.defaultBlockState(), false,
                    currentCase, replaceWithDiamond, eventFired, ctx);

            // Case 3: air below -> does not trigger FluidPlaceBlockEvent.
            runCase(level, "air_below", Blocks.AIR.defaultBlockState(), false,
                    currentCase, replaceWithDiamond, eventFired, ctx);
        } finally {
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                level.setBlock(LAVA_POS.relative(dir), Blocks.AIR.defaultBlockState(), 3);
            }
            level.setBlock(LAVA_POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(TARGET_POS, Blocks.AIR.defaultBlockState(), 3);
            QuestionArena.clearArena(level);
        }
    }

    private static void runCase(ServerLevel level, String caseName, BlockState targetInitial,
                                boolean replace, String[] currentCase, boolean[] replaceWithDiamond,
                                boolean[] eventFired, ScenarioContext ctx) {
        currentCase[0] = caseName;
        replaceWithDiamond[0] = replace;
        eventFired[0] = false;

        level.setBlock(TARGET_POS, targetInitial, 3);
        level.setBlock(LAVA_POS, Blocks.LAVA.defaultBlockState(), 3);
        try {
            level.getFluidState(LAVA_POS).tick(level, LAVA_POS);
            BlockState after = level.getBlockState(TARGET_POS);
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("eventFired", eventFired[0]);
            out.addProperty("resultBlock", BuiltInRegistries.BLOCK.getKey(after.getBlock()).toString());
            ctx.recordReturn("LavaFluid.spreadTo", out);
        } finally {
            level.setBlock(LAVA_POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(TARGET_POS, Blocks.AIR.defaultBlockState(), 3);
        }
    }
}
