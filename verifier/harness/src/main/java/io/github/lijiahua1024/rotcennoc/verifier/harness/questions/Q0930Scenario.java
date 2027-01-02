package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.player.PlayerXpEvent;

/**
 * Q0930: {@code net/minecraft/world/entity/player/Player#giveExperienceLevels}.
 *
 * <p>Covers {@code Player.java.patch#36.1}: firing {@link PlayerXpEvent.LevelChange}, respecting
 * cancellation, and applying {@link PlayerXpEvent.LevelChange#setLevels(int)}. Also covers all
 * vanilla branches inside {@code giveExperienceLevels}.
 */
public final class Q0930Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0930";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0930Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);

        final String[] currentCase = new String[]{""};
        final boolean[] cancelEvent = new boolean[]{false};
        final Integer[] overrideLevels = new Integer[]{null};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayerXpEvent.LevelChange event) -> {
                if (event.getEntity() != player) {
                    return;
                }
                int incoming = event.getLevels();
                if (overrideLevels[0] != null) {
                    event.setLevels(overrideLevels[0]);
                }
                if (cancelEvent[0]) {
                    event.setCanceled(true);
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("incomingLevels", incoming);
                data.addProperty("finalLevels", event.getLevels());
                data.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("PlayerXpEvent.LevelChange", data);
            });

            // Case 1: Normal positive gain (0 -> 4).
            runCase(ctx, player, currentCase, cancelEvent, overrideLevels,
                    "add_normal", 4, false, null, 0);

            // Case 2: Listener overrides delta (4 + 10 -> 4 + 1 = 5; triggers milestone sound <= 30).
            runCase(ctx, player, currentCase, cancelEvent, overrideLevels,
                    "add_modified_milestone_under_30", 10, false, 1, 200);

            // Case 3: Milestone hit while within 100-tick cooldown (5 -> 10).
            runCase(ctx, player, currentCase, cancelEvent, overrideLevels,
                    "add_milestone_cooldown", 5, false, null, 210);

            // Case 4: Canceled event leaves experienceLevel unchanged (10 -> 10).
            runCase(ctx, player, currentCase, cancelEvent, overrideLevels,
                    "add_canceled", 7, true, null, 220);

            // Case 5: Milestone > 30 after cooldown expires (10 -> 35).
            runCase(ctx, player, currentCase, cancelEvent, overrideLevels,
                    "add_milestone_over_30", 25, false, null, 400);

            // Case 6: Negative delta without underflow (35 -> 32).
            runCase(ctx, player, currentCase, cancelEvent, overrideLevels,
                    "sub_normal", -3, false, null, 410);

            // Case 7: Negative delta clamping to 0 and clearing progress/totalExperience.
            player.experienceProgress = 0.5F;
            player.totalExperience = 500;
            runCase(ctx, player, currentCase, cancelEvent, overrideLevels,
                    "sub_clamp_zero", -100, false, null, 420);
        } finally {
            player.experienceLevel = 0;
            player.experienceProgress = 0.0F;
            player.totalExperience = 0;
        }
    }

    private static void runCase(ScenarioContext ctx, ServerPlayer player, String[] currentCase,
                                boolean[] cancelEvent, Integer[] overrideLevels,
                                String caseName, int delta, boolean cancel, Integer override, int tickCount) {
        currentCase[0] = caseName;
        cancelEvent[0] = cancel;
        overrideLevels[0] = override;
        player.tickCount = tickCount;
        player.giveExperienceLevels(delta);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("experienceLevel", player.experienceLevel);
        out.addProperty("experienceProgress", player.experienceProgress);
        out.addProperty("totalExperience", player.totalExperience);
        ctx.recordReturn("Player.giveExperienceLevels", out);
    }
}
