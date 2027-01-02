package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.hoglin.Hoglin;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.entity.living.LivingConversionEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Q0887: {@code net/minecraft/world/entity/monster/hoglin/Hoglin#m_8024_} (customServerAiStep).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/monster/hoglin/Hoglin.java.patch#1.1}:
 * gating zombification with {@code ForgeEventFactory.canLivingConvert} and resetting timer via lambda.
 */
public final class Q0887Scenario implements QuestionScenario {
    private static final UUID ALLOW_UUID = UUID.fromString("00000000-0000-4000-8000-000000000887");
    private static final UUID CANCEL_UUID = UUID.fromString("00000000-0000-4000-8000-000000000888");

    @Override
    public String questionId() {
        return "Q0887";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        TestHoglin allowHoglin = createHoglin(level, ALLOW_UUID);
        TestHoglin cancelHoglin = createHoglin(level, CANCEL_UUID);
        List<Entity> spawned = new ArrayList<>();

        final String[] currentCase = new String[]{""};
        final boolean[] cancelNext = new boolean[]{false};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingConversionEvent.Pre event) -> {
                if ((event.getEntity() != allowHoglin && event.getEntity() != cancelHoglin) || currentCase[0].isEmpty()) {
                    return;
                }
                if (cancelNext[0]) {
                    event.setCanceled(true);
                    event.setConversionTimer(5);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("outcome", BuiltInRegistries.ENTITY_TYPE.getKey(event.getOutcome()).toString());
                ev.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("LivingConversionEvent.Pre", ev);
            });
            events.on((LivingConversionEvent.Post event) -> {
                if (event.getEntity() != allowHoglin && event.getEntity() != cancelHoglin) {
                    return;
                }
                spawned.add(event.getOutcome());
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("outcome", BuiltInRegistries.ENTITY_TYPE.getKey(event.getOutcome().getType()).toString());
                ctx.recordEvent("LivingConversionEvent.Post", ev);
            });

            // Case 1: TimeInOverworld 299 -> 300 (not > 300), no conversion.
            setTimeInOverworld(allowHoglin, 299);
            currentCase[0] = "still_counting";
            cancelNext[0] = false;
            allowHoglin.invokeCustomServerAiStep();
            recordHoglin(ctx, currentCase[0], allowHoglin);

            // Case 2: TimeInOverworld 300 -> 301 (> 300), allowed -> converts to Zoglin.
            currentCase[0] = "convert_allowed";
            cancelNext[0] = false;
            allowHoglin.invokeCustomServerAiStep();
            recordHoglin(ctx, currentCase[0], allowHoglin);

            // Case 3: TimeInOverworld 300 -> 301, canceled + setConversionTimer(5) -> lambda runs.
            setTimeInOverworld(cancelHoglin, 300);
            currentCase[0] = "convert_canceled_resets_timer";
            cancelNext[0] = true;
            cancelHoglin.invokeCustomServerAiStep();
            recordHoglin(ctx, currentCase[0], cancelHoglin);
        } finally {
            allowHoglin.discard();
            cancelHoglin.discard();
            for (Entity entity : spawned) {
                entity.discard();
            }
        }
    }

    private static TestHoglin createHoglin(ServerLevel level, UUID uuid) {
        TestHoglin h = new TestHoglin(level);
        h.setUUID(uuid);
        h.setNoGravity(true);
        h.setPersistenceRequired();
        h.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        level.addFreshEntity(h);
        return h;
    }

    private static void setTimeInOverworld(Hoglin h, int ticks) {
        CompoundTag tag = new CompoundTag();
        h.saveWithoutId(tag);
        tag.putInt("TimeInOverworld", ticks);
        tag.putBoolean("IsImmuneToZombification", false);
        h.load(tag);
    }

    private static void recordHoglin(ScenarioContext ctx, String caseName, Hoglin h) {
        CompoundTag after = new CompoundTag();
        h.saveWithoutId(after);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("removed", h.isRemoved());
        out.addProperty("timeInOverworld", after.getInt("TimeInOverworld"));
        ctx.recordReturn("Hoglin.customServerAiStep", out);
    }

    private static final class TestHoglin extends Hoglin {
        TestHoglin(Level level) {
            super(EntityType.HOGLIN, level);
        }

        void invokeCustomServerAiStep() {
            this.customServerAiStep();
        }
    }
}
