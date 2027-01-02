package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.network.protocol.game.ServerboundClientInformationPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.ChatVisiblity;
import net.minecraft.world.level.GameType;

/**
 * Q0589: {@code net/minecraft/server/level/ServerPlayer#m_9156_} (updateOptions).
 *
 * <p>Covers {@code patches/net/minecraft/server/level/ServerPlayer.java.patch#14.1}:
 * storing {@code packet.language()} in {@code this.language}.
 */
public final class Q0589Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0589";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0589Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        try {
            String before = player.getLanguage();
            ServerboundClientInformationPacket packet = new ServerboundClientInformationPacket(
                    "ja_jp", 8, ChatVisiblity.FULL, true, 0, HumanoidArm.RIGHT, false, true);
            player.updateOptions(packet);
            String after = player.getLanguage();

            JsonObject out = new JsonObject();
            out.addProperty("languageBefore", before);
            out.addProperty("languageAfter", after);
            ctx.recordReturn("ServerPlayer.updateOptions", out);
        } finally {
            player.discard();
        }
    }
}
