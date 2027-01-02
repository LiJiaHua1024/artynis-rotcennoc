package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.EnderMan;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.living.LivingChangeTargetEvent;

import java.util.UUID;

/**
 * Q0861: {@code net/minecraft/world/entity/monster/EnderMan#setTarget}.
 *
 * <p>Covers {@code EnderMan.java.patch#1.1} and {@code #2.1}: moving {@code super.setTarget(target)}
 * to the end of {@code setTarget} so event listeners observe updated creepy state and speed modifier
 * and {@code super.setTarget} is only called once.
 */
public final class Q0861Scenario implements QuestionScenario {
    private static final UUID SPEED_MODIFIER_ATTACKING_UUID =
            UUID.fromString("020E0DFB-87AE-4653-9556-831010E291A0");

    @Override
    public String questionId() {
        return "Q0861";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        EnderMan enderman = EntityType.ENDERMAN.create(level);
        if (enderman == null) {
            throw new IllegalStateException("Failed to create enderman for Q0861");
        }
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0861Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);

        final String[] currentCase = new String[]{""};
        final int[] eventCount = new int[]{0};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingChangeTargetEvent event) -> {
                if (event.getEntity() != enderman) {
                    return;
                }
                eventCount[0]++;
                AttributeInstance speed = enderman.getAttribute(Attributes.MOVEMENT_SPEED);
                boolean hasModifier = speed != null && speed.getModifier(SPEED_MODIFIER_ATTACKING_UUID) != null;
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("eventIndex", eventCount[0]);
                ev.addProperty("isCreepyDuringEvent", enderman.isCreepy());
                ev.addProperty("hasAttackSpeedModifierDuringEvent", hasModifier);
                ev.addProperty("newTargetIsNull", event.getNewTarget() == null);
                ctx.recordEvent("LivingChangeTargetEvent", ev);
            });

            currentCase[0] = "set_player_target";
            eventCount[0] = 0;
            enderman.setTarget(player);
            JsonObject setOut = new JsonObject();
            setOut.addProperty("case", currentCase[0]);
            setOut.addProperty("eventCount", eventCount[0]);
            setOut.addProperty("targetIsPlayer", enderman.getTarget() == player);
            setOut.addProperty("isCreepyAfter", enderman.isCreepy());
            ctx.recordReturn("EnderMan.setTarget", setOut);

            currentCase[0] = "clear_target";
            eventCount[0] = 0;
            enderman.setTarget(null);
            JsonObject clearOut = new JsonObject();
            clearOut.addProperty("case", currentCase[0]);
            clearOut.addProperty("eventCount", eventCount[0]);
            clearOut.addProperty("targetIsNull", enderman.getTarget() == null);
            clearOut.addProperty("isCreepyAfter", enderman.isCreepy());
            ctx.recordReturn("EnderMan.setTarget", clearOut);
        } finally {
            enderman.discard();
        }
    }
}
