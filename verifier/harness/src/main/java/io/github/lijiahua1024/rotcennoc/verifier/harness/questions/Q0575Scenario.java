package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.RecordingPacketListener;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;

import java.util.UUID;

/**
 * Q0575: {@code net/minecraft/server/level/ServerLevel#m_8853_} (addPlayer).
 *
 * <p>Covers both Forge edits in {@code ServerLevel.java.patch}:
 * <ul>
 *   <li>#11.1: posting {@link EntityJoinLevelEvent} and returning early if canceled</li>
 *   <li>#12.1: calling {@code addNewEntityWithoutEvent} and {@code player.onAddedToWorld()}</li>
 * </ul>
 */
public final class Q0575Scenario implements QuestionScenario {
    private static final UUID PLAYER_ALLOW_UUID = UUID.fromString("00000000-0000-4000-8000-000000000575");
    private static final UUID PLAYER_CANCEL_UUID = UUID.fromString("00000000-0000-4000-8000-000000000576");

    @Override
    public String questionId() {
        return "Q0575";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final String[] currentCase = new String[]{""};
        final boolean[] cancelJoin = new boolean[]{false};
        final ServerPlayer[] activePlayer = new ServerPlayer[]{null};
        final int[] addedToWorldCalls = new int[]{0};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((EntityJoinLevelEvent event) -> {
                if (activePlayer[0] == null || event.getEntity() != activePlayer[0]) {
                    return;
                }
                if (cancelJoin[0]) {
                    event.setCanceled(true);
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("EntityJoinLevelEvent", data);
            });

            runCase(server, level, ctx, currentCase, cancelJoin, activePlayer, addedToWorldCalls,
                    "allow_join", PLAYER_ALLOW_UUID, "Q0575Allow", false);
            runCase(server, level, ctx, currentCase, cancelJoin, activePlayer, addedToWorldCalls,
                    "cancel_join", PLAYER_CANCEL_UUID, "Q0575Cancel", true);
        } finally {
            activePlayer[0] = null;
        }
    }

    private static void runCase(MinecraftServer server, ServerLevel level, ScenarioContext ctx,
                                String[] currentCase, boolean[] cancelJoin, ServerPlayer[] activePlayer,
                                int[] addedToWorldCalls, String caseName, UUID uuid, String name, boolean cancel) {
        ServerPlayer player = new ServerPlayer(server, level, new GameProfile(uuid, name)) {
            @Override
            public void onAddedToWorld() {
                super.onAddedToWorld();
                addedToWorldCalls[0]++;
            }
        };
        RecordingPacketListener.attach(server, player, ctx, false);
        player.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);

        currentCase[0] = caseName;
        cancelJoin[0] = cancel;
        activePlayer[0] = player;
        addedToWorldCalls[0] = 0;
        try {
            level.addNewPlayer(player);
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("presentInLevel", level.players().contains(player));
            out.addProperty("onAddedToWorldCalls", addedToWorldCalls[0]);
            ctx.recordReturn("ServerLevel.addPlayer", out);
        } finally {
            activePlayer[0] = null;
            level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
        }
    }
}
