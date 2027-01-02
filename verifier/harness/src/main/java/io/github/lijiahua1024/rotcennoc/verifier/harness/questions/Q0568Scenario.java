package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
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
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraftforge.event.level.BlockEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Q0568: {@code net/minecraft/server/level/ServerLevel#m_46590_} (updateNeighborsAtExceptFromFacing).
 *
 * <p>Covers {@code patches/net/minecraft/server/level/ServerLevel.java.patch#16.2}:
 * firing cancelable {@code BlockEvent.NeighborNotifyEvent} with the excluded facing removed.
 */
public final class Q0568Scenario implements QuestionScenario {
    private static final BlockPos CENTER = QuestionArena.ORIGIN;
    private static final BlockPos LAMP_POS = CENTER.east();
    private static final BlockPos POWER_POS = LAMP_POS.east();

    @Override
    public String questionId() {
        return "Q0568";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final String[] currentCase = new String[]{""};
        final boolean[] cancelEvent = new boolean[]{false};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((BlockEvent.NeighborNotifyEvent event) -> {
                if (currentCase[0].isEmpty() || !event.getPos().equals(CENTER)) {
                    return;
                }
                if (cancelEvent[0]) {
                    event.setCanceled(true);
                }
                List<String> sides = new ArrayList<>();
                for (Direction d : event.getNotifiedSides()) {
                    sides.add(d.getName());
                }
                Collections.sort(sides);
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                JsonArray arr = new JsonArray();
                for (String s : sides) {
                    arr.add(s);
                }
                ev.add("sides", arr);
                ev.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("NeighborNotifyEvent", ev);
            });

            runCase(level, ctx, currentCase, cancelEvent, "canceled_blocks_lamp", true);
            runCase(level, ctx, currentCase, cancelEvent, "allowed_lights_lamp", false);
        } finally {
            level.setBlock(LAMP_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(POWER_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void runCase(ServerLevel level, ScenarioContext ctx, String[] currentCase,
                                boolean[] cancelEvent, String caseName, boolean doCancel) {
        level.setBlock(POWER_POS, Blocks.REDSTONE_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(LAMP_POS, Blocks.REDSTONE_LAMP.defaultBlockState().setValue(RedstoneLampBlock.LIT, false),
                Block.UPDATE_CLIENTS);
        cancelEvent[0] = doCancel;
        currentCase[0] = caseName;
        level.updateNeighborsAtExceptFromFacing(CENTER, Blocks.STONE, Direction.UP);
        currentCase[0] = "";

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("lampLit", level.getBlockState(LAMP_POS).getValue(RedstoneLampBlock.LIT));
        ctx.recordReturn("ServerLevel.updateNeighborsAtExceptFromFacing", out);
    }
}
