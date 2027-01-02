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
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.GameType;

import java.util.UUID;

/**
 * Q0934: {@code net/minecraft/world/entity/player/Player#m_7594_} (updatePlayerPose).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/player/Player.java.patch#7.1}:
 * {@code if (forcedPose != null) { this.setPose(forcedPose); return; }}.
 */
public final class Q0934Scenario implements QuestionScenario {
    private static final UUID PLAYER_UUID = UUID.fromString("00000000-0000-4000-8000-000000000934");

    @Override
    public String questionId() {
        return "Q0934";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        TestPlayer player = new TestPlayer(server, level, new GameProfile(PLAYER_UUID, "Q0934Player"));
        RecordingPacketListener.attach(server, player, ctx, false);
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        player.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        try {
            player.setForcedPose(Pose.SLEEPING);
            player.invokeUpdatePlayerPose();
            String forcedResult = player.getPose().name();

            player.setForcedPose(null);
            player.invokeUpdatePlayerPose();
            String clearedResult = player.getPose().name();

            JsonObject out = new JsonObject();
            out.addProperty("forcedPoseResult", forcedResult);
            out.addProperty("clearedPoseResult", clearedResult);
            ctx.recordReturn("Player.updatePlayerPose", out);
        } finally {
            player.setForcedPose(null);
        }
    }

    private static final class TestPlayer extends ServerPlayer {
        TestPlayer(MinecraftServer server, ServerLevel level, GameProfile profile) {
            super(server, level, profile);
        }

        void invokeUpdatePlayerPose() {
            this.updatePlayerPose();
        }
    }
}
