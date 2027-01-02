package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.player.PermissionsChangedEvent;

/**
 * Q0641: {@code net/minecraft/server/players/PlayerList#m_5749_} (op).
 *
 * <p>Covers {@code patches/net/minecraft/server/players/PlayerList.java.patch#9.1}:
 * firing {@link PermissionsChangedEvent} via {@code ForgeEventFactory.onPermissionChanged}
 * for an online player in {@link PlayerList} and aborting {@code op} when canceled.
 */
public final class Q0641Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0641";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        PlayerList playerList = server.getPlayerList();
        try (QuestionArena.ConnectedPlayer connected = QuestionArena.joinPlayer(
                server, level, "Q0641Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx)) {
            ServerPlayer player = connected.player();
            GameProfile profile = player.getGameProfile();
            if (playerList.isOp(profile)) {
                playerList.deop(profile);
            }

            final String[] currentCase = new String[]{""};
            final boolean[] cancelEvent = new boolean[]{false};
            try (QuestionArena.EventScope events = QuestionArena.events()) {
                events.on((PermissionsChangedEvent event) -> {
                    if (event.getEntity() != player) {
                        return;
                    }
                    boolean shouldCancel = cancelEvent[0];
                    if (shouldCancel) {
                        event.setCanceled(true);
                    }
                    JsonObject ev = new JsonObject();
                    ev.addProperty("case", currentCase[0]);
                    ev.addProperty("oldLevel", event.getOldLevel());
                    ev.addProperty("newLevel", event.getNewLevel());
                    ev.addProperty("canceled", event.isCanceled());
                    ctx.recordEvent("PermissionsChangedEvent", ev);
                });

                // Case 1 (branch taken): cancel PermissionsChangedEvent -> player is not added to ops.
                currentCase[0] = "op_canceled";
                cancelEvent[0] = true;
                playerList.op(profile);
                recordCase(ctx, currentCase[0], playerList.isOp(profile),
                        playerList.getPlayer(profile.getId()) == player);

                // Case 2 (branch notTaken): allow PermissionsChangedEvent -> player is added to ops.
                currentCase[0] = "op_allowed";
                cancelEvent[0] = false;
                playerList.op(profile);
                recordCase(ctx, currentCase[0], playerList.isOp(profile),
                        playerList.getPlayer(profile.getId()) == player);
            } finally {
                if (playerList.isOp(profile)) {
                    playerList.deop(profile);
                }
            }
        }
    }

    private static void recordCase(ScenarioContext ctx, String caseName, boolean isOpAfter, boolean listedOnline) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("isOpAfter", isOpAfter);
        out.addProperty("listedOnline", listedOnline);
        ctx.recordReturn("PlayerList.op", out);
    }
}
