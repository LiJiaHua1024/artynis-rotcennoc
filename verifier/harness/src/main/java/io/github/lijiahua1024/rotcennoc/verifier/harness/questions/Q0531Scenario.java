package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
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
import net.minecraftforge.event.entity.player.AdvancementEvent;

/**
 * Sample question Q0531 (single-change):
 * {@code net/minecraft/server/PlayerAdvancements#m_135998_} (revoke).
 *
 * <p>Covers {@code patches/net/minecraft/server/PlayerAdvancements.java.patch#3.1}:
 * {@code ForgeEventFactory.onAdvancementProgressedEvent(..., ProgressType.REVOKE)}.
 */
public final class Q0531Scenario implements QuestionScenario {
    private static final ResourceLocation ADV_ID = new ResourceLocation(TestMod.MOD_ID, "q0531_revoke_sample");

    @Override
    public String questionId() {
        return "Q0531";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0531Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        Advancement adv = Advancement.Builder.advancement()
                .addCriterion("step_a", new ImpossibleTrigger.TriggerInstance())
                .addCriterion("step_b", new ImpossibleTrigger.TriggerInstance())
                .build(ADV_ID);

        // Start from a clean state, then grant both criteria before listening to REVOKE events.
        player.getAdvancements().revoke(adv, "step_a");
        player.getAdvancements().revoke(adv, "step_b");
        player.getAdvancements().award(adv, "step_a");
        player.getAdvancements().award(adv, "step_b");

        final String[] currentCase = new String[]{""};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((AdvancementEvent.AdvancementProgressEvent event) -> {
                if (event.getEntity() != player || !ADV_ID.equals(event.getAdvancement().getId())) {
                    return;
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("advancement", event.getAdvancement().getId().toString());
                data.addProperty("criterion", event.getCriterionName());
                data.addProperty("progressType", event.getProgressType().name());
                data.addProperty("done", event.getAdvancementProgress().isDone());
                ctx.recordEvent("AdvancementProgressEvent", data);
            });

            // Case 1: Revoke a granted criterion -> returns true and fires REVOKE progress event.
            currentCase[0] = "revoke_granted_a";
            boolean revokedA = player.getAdvancements().revoke(adv, "step_a");
            recordResult(ctx, currentCase[0], revokedA, player.getAdvancements().getOrStartProgress(adv).isDone());

            // Case 2: Revoke an already-revoked criterion -> returns false and fires no event.
            currentCase[0] = "revoke_missing_a";
            boolean revokedAgain = player.getAdvancements().revoke(adv, "step_a");
            recordResult(ctx, currentCase[0], revokedAgain, player.getAdvancements().getOrStartProgress(adv).isDone());

            // Case 3: Revoke the remaining granted criterion -> returns true and fires REVOKE progress event.
            currentCase[0] = "revoke_granted_b";
            boolean revokedB = player.getAdvancements().revoke(adv, "step_b");
            recordResult(ctx, currentCase[0], revokedB, player.getAdvancements().getOrStartProgress(adv).isDone());
        } finally {
            player.getAdvancements().revoke(adv, "step_a");
            player.getAdvancements().revoke(adv, "step_b");
        }
    }

    private static void recordResult(ScenarioContext ctx, String caseName, boolean returned, boolean done) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("returned", returned);
        out.addProperty("done", done);
        ctx.recordReturn("PlayerAdvancements.revoke", out);
    }
}
