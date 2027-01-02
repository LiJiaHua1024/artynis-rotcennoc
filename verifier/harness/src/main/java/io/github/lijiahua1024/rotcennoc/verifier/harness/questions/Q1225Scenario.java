package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.RepeaterBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.level.BlockEvent;

/**
 * Q1225: {@code net/minecraft/world/level/block/DiodeBlock#m_52580_} (updateNeighborsInFront).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/DiodeBlock.java.patch#1.1}:
 * firing {@code ForgeEventFactory.onNeighborNotify} and returning early if canceled.
 */
public final class Q1225Scenario implements QuestionScenario {
    private static final BlockPos DIODE_POS = QuestionArena.ORIGIN;
    private static final BlockPos LAMP_POS = QuestionArena.ORIGIN.south();

    @Override
    public String questionId() {
        return "Q1225";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final boolean[] cancelNotify = new boolean[]{false};
        final String[] currentCase = new String[]{""};
        final boolean[] listening = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((BlockEvent.NeighborNotifyEvent event) -> {
                if (!listening[0] || !DIODE_POS.equals(event.getPos())) {
                    return;
                }
                if (cancelNotify[0]) {
                    event.setCanceled(true);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("notifiesSouth", event.getNotifiedSides().contains(Direction.SOUTH));
                ev.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("NeighborNotifyEvent", ev);
            });

            BlockState repeater = Blocks.REPEATER.defaultBlockState()
                    .setValue(RepeaterBlock.FACING, Direction.NORTH)
                    .setValue(RepeaterBlock.POWERED, true);

            // Case 1: canceled -> redstone lamp in front stays unlit.
            level.setBlock(LAMP_POS, Blocks.REDSTONE_LAMP.defaultBlockState().setValue(RedstoneLampBlock.LIT, false), 2);
            level.setBlock(DIODE_POS, repeater, 2);
            currentCase[0] = "notify_canceled";
            cancelNotify[0] = true;
            listening[0] = true;
            Blocks.REPEATER.onPlace(repeater, level, DIODE_POS, Blocks.AIR.defaultBlockState(), false);
            listening[0] = false;
            record(ctx, currentCase[0], level.getBlockState(LAMP_POS).getValue(RedstoneLampBlock.LIT));

            // Case 2: allowed -> redstone lamp in front turns lit.
            level.setBlock(LAMP_POS, Blocks.REDSTONE_LAMP.defaultBlockState().setValue(RedstoneLampBlock.LIT, false), 2);
            level.setBlock(DIODE_POS, repeater, 2);
            currentCase[0] = "notify_allowed";
            cancelNotify[0] = false;
            listening[0] = true;
            Blocks.REPEATER.onPlace(repeater, level, DIODE_POS, Blocks.AIR.defaultBlockState(), false);
            listening[0] = false;
            record(ctx, currentCase[0], level.getBlockState(LAMP_POS).getValue(RedstoneLampBlock.LIT));
        } finally {
            listening[0] = false;
            level.setBlock(DIODE_POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(LAMP_POS, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static void record(ScenarioContext ctx, String caseName, boolean lampLit) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("lampLit", lampLit);
        ctx.recordReturn("DiodeBlock.updateNeighborsInFront", out);
    }
}
