package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.player.PlayerXpEvent;

/**
 * Q0931: {@code net/minecraft/world/entity/player/Player#m_6756_} (giveExperiencePoints).
 *
 * <p>Covers {@code Player.java.patch#34.1}: posting {@link PlayerXpEvent.XpChange}, aborting when
 * canceled, and applying {@code event.getAmount()}.
 */
public final class Q0931Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0931";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0931Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        final String[] currentCase = new String[]{""};
        final String[] mode = new String[]{"allow"};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayerXpEvent.XpChange event) -> {
                if (event.getEntity() != player) {
                    return;
                }
                if ("modify".equals(mode[0])) {
                    event.setAmount(event.getAmount() + 10);
                } else if ("cancel".equals(mode[0])) {
                    event.setCanceled(true);
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("amount", event.getAmount());
                data.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("PlayerXpEvent.XpChange", data);
            });

            runCase(ctx, player, currentCase, mode, "allow", 5);
            runCase(ctx, player, currentCase, mode, "modify", 5);
            runCase(ctx, player, currentCase, mode, "cancel", 5);
        } finally {
            resetXp(player);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerPlayer player, String[] currentCase,
                                String[] mode, String caseName, int points) {
        resetXp(player);
        currentCase[0] = caseName;
        mode[0] = caseName;
        player.giveExperiencePoints(points);

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("totalExperience", player.totalExperience);
        out.addProperty("experienceLevel", player.experienceLevel);
        out.addProperty("experienceProgress", NbtJson.f(player.experienceProgress));
        ctx.recordReturn("Player.giveExperiencePoints", out);
    }

    private static void resetXp(ServerPlayer player) {
        player.experienceLevel = 0;
        player.totalExperience = 0;
        player.experienceProgress = 0.0F;
    }
}
