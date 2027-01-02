package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.level.BlockEvent;

/**
 * Q1185: {@code net/minecraft/world/level/block/BaseFireBlock#onPlace}.
 *
 * <p>Covers {@code BaseFireBlock.java.patch#1.1}: {@code ForgeEventFactory.onTrySpawnPortal}.
 */
public final class Q1185Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1185";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        BlockPos base = QuestionArena.ORIGIN.above();
        // Build a 4x5 obsidian portal frame along the X axis (height 5, width 4).
        BlockState[] saved = new BlockState[20];
        for (int dx = 0; dx < 4; dx++) {
            for (int dy = 0; dy < 5; dy++) {
                saved[dx * 5 + dy] = level.getBlockState(base.offset(dx, dy, 0));
            }
        }

        String[] currentCase = {""};
        boolean[] cancelEvent = {false};
        int[] eventCount = {0};
        BlockPos firePos = base.offset(1, 1, 0);

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((BlockEvent.PortalSpawnEvent event) -> {
                if (event.getLevel() == level && event.getPos().equals(firePos)) {
                    eventCount[0]++;
                    if (cancelEvent[0]) {
                        event.setCanceled(true);
                    }
                    JsonObject out = new JsonObject();
                    out.addProperty("case", currentCase[0]);
                    out.addProperty("canceled", cancelEvent[0]);
                    out.addProperty("isCancelable", event.isCancelable());
                    out.addProperty("isValid", event.getPortalSize().isValid());
                    ctx.recordEvent("PortalSpawnEvent", out);
                }
            });

            // Case 1: complete frame, allow PortalSpawnEvent -> portal created.
            buildFrame(level, base, true);
            runCase(ctx, level, firePos, currentCase, cancelEvent, eventCount, "allow_portal", false);

            // Case 2: complete frame, cancel PortalSpawnEvent -> portal NOT created (catches #1.1).
            buildFrame(level, base, true);
            runCase(ctx, level, firePos, currentCase, cancelEvent, eventCount, "cancel_portal", true);

            // Case 3: incomplete frame -> no portal.
            buildFrame(level, base, false);
            runCase(ctx, level, firePos, currentCase, cancelEvent, eventCount, "incomplete_frame", false);
        } finally {
            for (int dx = 0; dx < 4; dx++) {
                for (int dy = 0; dy < 5; dy++) {
                    level.setBlock(base.offset(dx, dy, 0), saved[dx * 5 + dy], 2);
                }
            }
        }
    }

    private static void buildFrame(ServerLevel level, BlockPos base, boolean complete) {
        for (int dx = 0; dx < 4; dx++) {
            for (int dy = 0; dy < 5; dy++) {
                boolean border = dx == 0 || dx == 3 || dy == 0 || dy == 4;
                if (border && (complete || !(dx == 3 && dy == 4))) {
                    level.setBlock(base.offset(dx, dy, 0), Blocks.OBSIDIAN.defaultBlockState(), 2);
                } else {
                    level.setBlock(base.offset(dx, dy, 0), Blocks.AIR.defaultBlockState(), 2);
                }
            }
        }
    }

    private static void runCase(
            ScenarioContext ctx,
            ServerLevel level,
            BlockPos firePos,
            String[] currentCase,
            boolean[] cancelEvent,
            int[] eventCount,
            String caseName,
            boolean cancel) {
        currentCase[0] = caseName;
        cancelEvent[0] = cancel;
        eventCount[0] = 0;
        BlockState fire = BaseFireBlock.getState(level, firePos);
        level.setBlock(firePos, fire, 2);
        fire.onPlace(level, firePos, Blocks.AIR.defaultBlockState(), false);
        boolean createdPortal = level.getBlockState(firePos).is(Blocks.NETHER_PORTAL);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("eventCount", eventCount[0]);
        out.addProperty("createdPortal", createdPortal);
        out.addProperty("portalAxis", Direction.Axis.X.getName());
        ctx.recordReturn("BaseFireBlock.onPlace", out);
    }
}
