package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.goal.RunAroundLikeCrazyGoal;
import net.minecraft.world.entity.animal.horse.Horse;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.living.AnimalTameEvent;

/**
 * Q0802: {@code net/minecraft/world/entity/ai/goal/RunAroundLikeCrazyGoal#m_8037_} (tick).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/ai/goal/RunAroundLikeCrazyGoal.java.patch#1.1}:
 * checks {@code !ForgeEventFactory.onAnimalTame(horse, player)} before taming.
 */
public final class Q0802Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0802";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0802Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        final String[] currentCase = new String[]{""};
        final boolean[] cancelTame = new boolean[]{false};
        final boolean[] eventFired = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((AnimalTameEvent event) -> {
                if (event.getTamer() != player) {
                    return;
                }
                eventFired[0] = true;
                if (cancelTame[0]) {
                    event.setCanceled(true);
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("AnimalTameEvent", data);
            });

            // Case 1: cancel AnimalTameEvent -> Forge keeps horse untamed; reverted vanilla tames it.
            runCase(ctx, level, player, currentCase, cancelTame, eventFired, "tame_canceled", true);

            // Case 2: allow AnimalTameEvent -> horse becomes tamed and event fires.
            runCase(ctx, level, player, currentCase, cancelTame, eventFired, "tame_allowed", false);
        } finally {
            player.stopRiding();
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, ServerPlayer player,
                                String[] currentCase, boolean[] cancelTame, boolean[] eventFired,
                                String caseName, boolean cancel) {
        currentCase[0] = caseName;
        cancelTame[0] = cancel;
        eventFired[0] = false;
        Horse horse = new Horse(EntityType.HORSE, level);
        try {
            horse.setPos(QuestionArena.ORIGIN.getX() + 0.5D, QuestionArena.ORIGIN.getY(),
                    QuestionArena.ORIGIN.getZ() + 0.5D);
            horse.setTamed(false);
            horse.setTemper(100);
            player.startRiding(horse, true);
            RunAroundLikeCrazyGoal goal = new RunAroundLikeCrazyGoal(horse, 1.0D);
            for (int i = 0; i < 1500 && !eventFired[0] && !horse.isTamed(); i++) {
                if (horse.getFirstPassenger() != player) {
                    player.startRiding(horse, true);
                }
                goal.tick();
            }

            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("eventFired", eventFired[0]);
            out.addProperty("tamed", horse.isTamed());
            ctx.recordReturn("RunAroundLikeCrazyGoal.tick", out);
        } finally {
            player.stopRiding();
            horse.discard();
        }
    }
}
