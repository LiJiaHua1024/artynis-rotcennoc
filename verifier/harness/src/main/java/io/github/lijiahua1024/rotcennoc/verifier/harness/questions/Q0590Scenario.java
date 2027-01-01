package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.entity.player.PlayerSetSpawnEvent;

/**
 * Sample question Q0590 (conditional branches):
 * {@code net/minecraft/server/level/ServerPlayer#m_9158_} (setRespawnPosition).
 *
 * <p>Covers {@code patches/net/minecraft/server/level/ServerPlayer.java.patch#18.1}:
 * {@code if (ForgeEventFactory.onPlayerSpawnSet(this, pos == null ? Level.OVERWORLD : dim, pos, forced)) return;}
 * exercising both conditional branches:
 * <ol>
 *   <li>{@code pos == null} (remaps dimension to OVERWORLD) vs {@code pos != null} (keeps dim)</li>
 *   <li>event canceled (early return, respawn state unchanged) vs allowed (respawn state updated)</li>
 * </ol>
 */
public final class Q0590Scenario implements QuestionScenario {
    private static final BlockPos NETHER_SPAWN = new BlockPos(2001, 100, 2001);
    private static final BlockPos END_SPAWN = new BlockPos(2005, 100, 2005);

    @Override
    public String questionId() {
        return "Q0590";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0590Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);

        // Reset baseline respawn state before attaching listener.
        player.setRespawnPosition(Level.OVERWORLD, null, 0.0f, false, false);

        final String[] currentCase = new String[]{""};
        final boolean[] cancelEvent = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayerSetSpawnEvent event) -> {
                if (event.getEntity() != player) {
                    return;
                }
                if (cancelEvent[0]) {
                    event.setCanceled(true);
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("spawnLevel", event.getSpawnLevel().location().toString());
                if (event.getNewSpawn() != null) {
                    data.add("newSpawn", NbtJson.pos(event.getNewSpawn()));
                } else {
                    data.add("newSpawn", JsonNull.INSTANCE);
                }
                data.addProperty("forced", event.isForced());
                data.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("PlayerSetSpawnEvent", data);
            });

            // Case 1: Non-null pos + allowed -> passes NETHER dimension and updates respawn state.
            currentCase[0] = "set_nether_allowed";
            cancelEvent[0] = false;
            player.setRespawnPosition(Level.NETHER, NETHER_SPAWN, 45.0f, true, false);
            recordRespawnState(ctx, currentCase[0], player);

            // Case 2: Non-null pos + canceled -> early return; respawn state stays at NETHER_SPAWN.
            currentCase[0] = "set_end_canceled";
            cancelEvent[0] = true;
            player.setRespawnPosition(Level.END, END_SPAWN, 90.0f, false, false);
            recordRespawnState(ctx, currentCase[0], player);

            // Case 3: Null pos + allowed -> ternary forces OVERWORLD in event and clears respawn pos.
            currentCase[0] = "clear_null_allowed";
            cancelEvent[0] = false;
            player.setRespawnPosition(Level.NETHER, null, 0.0f, false, false);
            recordRespawnState(ctx, currentCase[0], player);

            // Case 4: Restore non-null pos, then cancel null clear -> null ternary + canceled branch.
            currentCase[0] = "restore_before_cancel_clear";
            cancelEvent[0] = false;
            player.setRespawnPosition(Level.NETHER, NETHER_SPAWN, 30.0f, true, false);
            currentCase[0] = "clear_null_canceled";
            cancelEvent[0] = true;
            player.setRespawnPosition(Level.NETHER, null, 0.0f, false, false);
            recordRespawnState(ctx, currentCase[0], player);
        } finally {
            player.setRespawnPosition(Level.OVERWORLD, null, 0.0f, false, false);
        }
    }

    private static void recordRespawnState(ScenarioContext ctx, String caseName, ServerPlayer player) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("dimension", player.getRespawnDimension().location().toString());
        BlockPos pos = player.getRespawnPosition();
        if (pos != null) {
            out.add("pos", NbtJson.pos(pos));
        } else {
            out.add("pos", JsonNull.INSTANCE);
        }
        out.addProperty("angle", NbtJson.f(player.getRespawnAngle()));
        out.addProperty("forced", player.isRespawnForced());
        ctx.recordReturn("ServerPlayer.setRespawnPosition", out);
    }
}
