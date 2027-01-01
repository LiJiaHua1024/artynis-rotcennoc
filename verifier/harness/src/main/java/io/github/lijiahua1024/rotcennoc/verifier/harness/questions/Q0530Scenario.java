package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.critereon.ImpossibleTrigger;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.event.entity.player.AdvancementEvent;

import java.util.UUID;

/**
 * Sample question Q0530 (multi-change, 3 changes):
 * {@code net/minecraft/server/PlayerAdvancements#m_135988_} (award).
 *
 * <p>Covers all 3 Forge changes:
 * <ul>
 *   <li>#1.1: {@code if (this.player instanceof FakePlayer) return false;}</li>
 *   <li>#2.1: {@code ForgeEventFactory.onAdvancementProgressedEvent(..., ProgressType.GRANT)}</li>
 *   <li>#2.2: {@code ForgeEventFactory.onAdvancementEarnedEvent(...)}</li>
 * </ul>
 */
public final class Q0530Scenario implements QuestionScenario {
    private static final ResourceLocation ADV_ID = new ResourceLocation(TestMod.MOD_ID, "q0530_award_sample");
    private static final UUID FAKE_PLAYER_UUID = UUID.fromString("00000000-0000-4000-8000-000000000530");

    @Override
    public String questionId() {
        return "Q0530";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0530RealPlayer", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        FakePlayer fakePlayer = FakePlayerFactory.get(level, new GameProfile(FAKE_PLAYER_UUID, "Q0530FakePlayer"));
        Advancement adv = Advancement.Builder.advancement()
                .addCriterion("step_a", new ImpossibleTrigger.TriggerInstance())
                .addCriterion("step_b", new ImpossibleTrigger.TriggerInstance())
                .build(ADV_ID);

        // Ensure clean starting progress for repeated daemon runs.
        clearProgress(player, fakePlayer, adv);

        final String[] currentCase = new String[]{""};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((AdvancementEvent.AdvancementProgressEvent event) -> {
                if (!ADV_ID.equals(event.getAdvancement().getId())) {
                    return;
                }
                if (event.getEntity() != player && event.getEntity() != fakePlayer) {
                    return;
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("player", event.getEntity().getGameProfile().getName());
                data.addProperty("criterion", event.getCriterionName());
                data.addProperty("progressType", event.getProgressType().name());
                data.addProperty("done", event.getAdvancementProgress().isDone());
                ctx.recordEvent("AdvancementProgressEvent", data);
            });

            events.on((AdvancementEvent.AdvancementEarnEvent event) -> {
                if (!ADV_ID.equals(event.getAdvancement().getId())) {
                    return;
                }
                if (event.getEntity() != player && event.getEntity() != fakePlayer) {
                    return;
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("player", event.getEntity().getGameProfile().getName());
                data.addProperty("advancement", event.getAdvancement().getId().toString());
                ctx.recordEvent("AdvancementEarnEvent", data);
            });

            // Case 1 (#1.1): FakePlayer must be blocked from receiving advancements.
            currentCase[0] = "fake_player_blocked";
            boolean fakeAwarded = fakePlayer.getAdvancements().award(adv, "step_a");
            recordResult(ctx, currentCase[0], fakeAwarded,
                    fakePlayer.getAdvancements().getOrStartProgress(adv).hasProgress(),
                    fakePlayer.getAdvancements().getOrStartProgress(adv).isDone());

            // Case 2 (#2.1): Partial award grants step_a and fires GRANT progress event without earn event.
            currentCase[0] = "real_player_partial";
            boolean partAwarded = player.getAdvancements().award(adv, "step_a");
            recordResult(ctx, currentCase[0], partAwarded,
                    player.getAdvancements().getOrStartProgress(adv).hasProgress(),
                    player.getAdvancements().getOrStartProgress(adv).isDone());

            // Case 3 (#2.1 + #2.2): Completing step_b fires GRANT progress event and AdvancementEarnEvent.
            currentCase[0] = "real_player_complete";
            boolean fullAwarded = player.getAdvancements().award(adv, "step_b");
            recordResult(ctx, currentCase[0], fullAwarded,
                    player.getAdvancements().getOrStartProgress(adv).hasProgress(),
                    player.getAdvancements().getOrStartProgress(adv).isDone());
        } finally {
            clearProgress(player, fakePlayer, adv);
        }
    }

    private static void clearProgress(ServerPlayer player, FakePlayer fakePlayer, Advancement adv) {
        player.getAdvancements().revoke(adv, "step_a");
        player.getAdvancements().revoke(adv, "step_b");
        fakePlayer.getAdvancements().revoke(adv, "step_a");
        fakePlayer.getAdvancements().revoke(adv, "step_b");
    }

    private static void recordResult(ScenarioContext ctx, String caseName, boolean returned,
                                     boolean hasProgress, boolean done) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("returned", returned);
        out.addProperty("hasProgress", hasProgress);
        out.addProperty("done", done);
        ctx.recordReturn("PlayerAdvancements.award", out);
    }
}
