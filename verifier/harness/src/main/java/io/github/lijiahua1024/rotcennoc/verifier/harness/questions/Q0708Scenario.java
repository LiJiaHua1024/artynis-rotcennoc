package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.player.PlayerXpEvent;

/**
 * Q0708: {@code net/minecraft/world/entity/ExperienceOrb#m_6123_} (playerTouch).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/ExperienceOrb.java.patch#3.1}:
 * posting {@code PlayerXpEvent.PickupXp} and returning early when canceled.
 */
public final class Q0708Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0708";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0708Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        final boolean[] cancelEvent = new boolean[]{false};
        final String[] currentCase = new String[]{""};
        ExperienceOrb orbCancel = null;
        ExperienceOrb orbAllow = null;

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayerXpEvent.PickupXp event) -> {
                if (event.getEntity() != player) {
                    return;
                }
                if (cancelEvent[0]) {
                    event.setCanceled(true);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("xpValue", event.getOrb().getValue());
                ev.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("PlayerXpEvent.PickupXp", ev);
            });

            // Case 1: canceled -> orb remains and player XP unchanged.
            player.totalExperience = 0;
            player.experienceLevel = 0;
            player.experienceProgress = 0.0f;
            player.takeXpDelay = 0;
            orbCancel = new ExperienceOrb(level, QuestionArena.ORIGIN.getX() + 0.5,
                    QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5, 7);
            currentCase[0] = "pickup_canceled";
            cancelEvent[0] = true;
            orbCancel.playerTouch(player);
            record(ctx, currentCase[0], orbCancel.isRemoved(), player.totalExperience, player.takeXpDelay);

            // Case 2: allowed -> orb consumed and player XP increased.
            player.totalExperience = 0;
            player.experienceLevel = 0;
            player.experienceProgress = 0.0f;
            player.takeXpDelay = 0;
            orbAllow = new ExperienceOrb(level, QuestionArena.ORIGIN.getX() + 0.5,
                    QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5, 7);
            currentCase[0] = "pickup_allowed";
            cancelEvent[0] = false;
            orbAllow.playerTouch(player);
            record(ctx, currentCase[0], orbAllow.isRemoved(), player.totalExperience, player.takeXpDelay);
        } finally {
            if (orbCancel != null && !orbCancel.isRemoved()) {
                orbCancel.discard();
            }
            if (orbAllow != null && !orbAllow.isRemoved()) {
                orbAllow.discard();
            }
            player.totalExperience = 0;
            player.experienceLevel = 0;
            player.experienceProgress = 0.0f;
            player.takeXpDelay = 0;
        }
    }

    private static void record(ScenarioContext ctx, String caseName, boolean orbRemoved,
                               int totalXp, int takeXpDelay) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("orbRemoved", orbRemoved);
        out.addProperty("totalXp", totalXp);
        out.addProperty("takeXpDelay", takeXpDelay);
        ctx.recordReturn("ExperienceOrb.playerTouch", out);
    }
}
