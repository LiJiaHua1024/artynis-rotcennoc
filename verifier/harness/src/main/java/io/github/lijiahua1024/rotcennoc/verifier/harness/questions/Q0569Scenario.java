package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.event.level.BlockEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Q0569: {@code net/minecraft/server/level/ServerLevel#m_46672_} (updateNeighborsAt).
 *
 * <p>Covers {@code ServerLevel.java.patch#16.1}:
 * {@code ForgeEventFactory.onNeighborNotify(this, pos, this.getBlockState(pos), EnumSet.allOf(Direction.class), false).isCanceled();}.
 */
public final class Q0569Scenario implements QuestionScenario {
    private static final BlockPos TARGET_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q0569";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final String[] currentCase = new String[]{""};
        final int[] notifyCount = new int[]{0};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            level.setBlock(TARGET_POS, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);

            events.on((BlockEvent.NeighborNotifyEvent event) -> {
                if (!TARGET_POS.equals(event.getPos())) {
                    return;
                }
                notifyCount[0]++;
                List<String> sides = new ArrayList<>();
                for (Direction d : event.getNotifiedSides()) {
                    sides.add(d.getName());
                }
                Collections.sort(sides);
                JsonArray sidesArr = new JsonArray();
                for (String s : sides) {
                    sidesArr.add(s);
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.add("pos", NbtJson.pos(event.getPos()));
                data.add("notifiedSides", sidesArr);
                data.addProperty("forceRedstoneUpdate", event.getForceRedstoneUpdate());
                ctx.recordEvent("BlockEvent.NeighborNotifyEvent", data);
            });

            currentCase[0] = "update_neighbors_stone";
            notifyCount[0] = 0;
            level.updateNeighborsAt(TARGET_POS, Blocks.STONE);

            JsonObject out = new JsonObject();
            out.addProperty("case", currentCase[0]);
            out.addProperty("notifyEvents", notifyCount[0]);
            ctx.recordReturn("ServerLevel.updateNeighborsAt", out);
        } finally {
            level.setBlock(TARGET_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }
}
