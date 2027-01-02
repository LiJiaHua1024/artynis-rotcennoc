package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.event.level.BlockEvent;

/**
 * Q1155: {@code net/minecraft/world/level/Level#m_46672_} (updateNeighborsAt).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/Level.java.patch#5.1}:
 * firing {@code ForgeEventFactory.onNeighborNotify} for all directions.
 */
public final class Q1155Scenario implements QuestionScenario {
    private static final BlockPos TARGET_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1155";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final int[] eventCount = new int[]{0};
        final boolean[] capturing = new boolean[]{false};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((BlockEvent.NeighborNotifyEvent event) -> {
                if (!capturing[0] || !TARGET_POS.equals(event.getPos())) {
                    return;
                }
                eventCount[0]++;
                JsonObject ev = new JsonObject();
                ev.addProperty("sideCount", event.getNotifiedSides().size());
                ev.addProperty("forceRedstoneUpdate", event.getForceRedstoneUpdate());
                ctx.recordEvent("NeighborNotifyEvent", ev);
            });

            level.setBlock(TARGET_POS, Blocks.STONE.defaultBlockState(), 2);
            capturing[0] = true;
            level.updateNeighborsAt(TARGET_POS, Blocks.STONE);
            capturing[0] = false;

            JsonObject out = new JsonObject();
            out.addProperty("eventCount", eventCount[0]);
            ctx.recordReturn("Level.updateNeighborsAt", out);
        } finally {
            capturing[0] = false;
            level.setBlock(TARGET_POS, Blocks.AIR.defaultBlockState(), 3);
        }
    }
}
