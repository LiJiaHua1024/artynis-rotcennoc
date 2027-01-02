package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.RecordingPacketListener;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;

/**
 * Q0643: {@code net/minecraft/server/players/PlayerList#m_6765_} (save).
 *
 * <p>Covers {@code patches/net/minecraft/server/players/PlayerList.java.patch#6.1}:
 * {@code if (player.connection == null) return;}.
 */
public final class Q0643Scenario implements QuestionScenario {
    private static final UUID NO_CONN_UUID = UUID.fromString("00000000-0000-4000-8000-000000000643");
    private static final UUID WITH_CONN_UUID = UUID.fromString("00000000-0000-4000-8000-000000000644");

    @Override
    public String questionId() {
        return "Q0643";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final String[] currentCase = new String[]{""};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            // Case 1: player.connection == null -> Forge skips save; reverted vanilla calls addAdditionalSaveData.
            currentCase[0] = "save_null_connection";
            ServerPlayer playerNoConn = createObservedPlayer(server, level, NO_CONN_UUID, "Q0643NoConn");
            server.getPlayerList().remove(playerNoConn);
            recordMarker(ctx, currentCase[0], playerNoConn.connection != null);

            // Case 2: player.connection != null -> save proceeds and calls addAdditionalSaveData.
            currentCase[0] = "save_with_connection";
            ServerPlayer playerWithConn = createObservedPlayer(server, level, WITH_CONN_UUID, "Q0643WithConn");
            RecordingPacketListener.attach(server, playerWithConn, ctx, false);
            server.getPlayerList().remove(playerWithConn);
            recordMarker(ctx, currentCase[0], playerWithConn.connection != null);
        }
    }

    private static ServerPlayer createObservedPlayer(MinecraftServer server, ServerLevel level, UUID uuid, String name) {
        return new ServerPlayer(server, level, new GameProfile(uuid, name)) {
            @Override
            public void addAdditionalSaveData(CompoundTag tag) {
                super.addAdditionalSaveData(tag);
                TestHooks.emit(
                        "Q0643.saveCalled",
                        "player", this.getGameProfile().getName(),
                        "hasConnection", this.connection != null
                );
            }
        };
    }

    private static void recordMarker(ScenarioContext ctx, String caseName, boolean hasConnection) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("hasConnection", hasConnection);
        ctx.recordReturn("PlayerList.save", out);
    }
}
