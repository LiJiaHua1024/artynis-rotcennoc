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
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.entity.living.LivingConversionEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Q0888: {@code net/minecraft/world/entity/monster/piglin/AbstractPiglin#m_8024_} (customServerAiStep).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/monster/piglin/AbstractPiglin.java.patch#1.1}
 * and {@code #1.2}: {@code ForgeEventFactory.canLivingConvert} gate and timer reset lambda.
 */
public final class Q0888Scenario implements QuestionScenario {
    private static final UUID ALLOW_UUID = UUID.fromString("00000000-0000-4000-8000-000000000888");
    private static final UUID CANCEL_UUID = UUID.fromString("00000000-0000-4000-8000-000000000889");
    private static final UUID IMMUNE_UUID = UUID.fromString("00000000-0000-4000-8000-000000000890");

    @Override
    public String questionId() {
        return "Q0888";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        TestPiglin allowPiglin = createPiglin(level, ALLOW_UUID);
        TestPiglin cancelPiglin = createPiglin(level, CANCEL_UUID);
        TestPiglin immunePiglin = createPiglin(level, IMMUNE_UUID);
        immunePiglin.setImmuneToZombification(true);
        List<Entity> spawned = new ArrayList<>();

        final String[] currentCase = new String[]{""};
        final boolean[] cancelNext = new boolean[]{false};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingConversionEvent.Pre event) -> {
                if ((event.getEntity() != allowPiglin && event.getEntity() != cancelPiglin) || currentCase[0].isEmpty()) {
                    return;
                }
                if (cancelNext[0]) {
                    event.setCanceled(true);
                    event.setConversionTimer(10);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("outcome", BuiltInRegistries.ENTITY_TYPE.getKey(event.getOutcome()).toString());
                ev.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("LivingConversionEvent.Pre", ev);
            });
            events.on((LivingConversionEvent.Post event) -> {
                if (event.getEntity() != allowPiglin && event.getEntity() != cancelPiglin) {
                    return;
                }
                spawned.add(event.getOutcome());
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("outcome", BuiltInRegistries.ENTITY_TYPE.getKey(event.getOutcome().getType()).toString());
                ctx.recordEvent("LivingConversionEvent.Post", ev);
            });

            // Case 1: TimeInOverworld = 299 -> increments to 300 (not > 300).
            setTimeInOverworld(allowPiglin, 299);
            currentCase[0] = "below_threshold";
            cancelNext[0] = false;
            allowPiglin.invokeCustomServerAiStep();
            recordState(ctx, currentCase[0], allowPiglin);

            // Case 2: TimeInOverworld = 300 -> increments to 301, allowed -> converts.
            currentCase[0] = "convert_allowed";
            cancelNext[0] = false;
            allowPiglin.invokeCustomServerAiStep();
            recordState(ctx, currentCase[0], allowPiglin);

            // Case 3: TimeInOverworld = 300, canceled + timer reset to 10 -> lambda executes.
            setTimeInOverworld(cancelPiglin, 300);
            currentCase[0] = "convert_canceled_resets_timer";
            cancelNext[0] = true;
            cancelPiglin.invokeCustomServerAiStep();
            recordState(ctx, currentCase[0], cancelPiglin);

            // Case 4: immune piglin with TimeInOverworld = 50 -> resets to 0 on Forge (#1.1).
            setTimeInOverworld(immunePiglin, 50);
            currentCase[0] = "immune_resets_timer";
            cancelNext[0] = false;
            immunePiglin.invokeCustomServerAiStep();
            recordState(ctx, currentCase[0], immunePiglin);
        } finally {
            allowPiglin.discard();
            cancelPiglin.discard();
            immunePiglin.discard();
            for (Entity entity : spawned) {
                entity.discard();
            }
        }
    }

    private static TestPiglin createPiglin(ServerLevel level, UUID uuid) {
        TestPiglin p = new TestPiglin(level);
        p.setUUID(uuid);
        p.setNoGravity(true);
        p.setImmuneToZombification(false);
        p.setBaby(false);
        p.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        level.addFreshEntity(p);
        return p;
    }

    private static void setTimeInOverworld(Piglin p, int ticks) {
        CompoundTag tag = new CompoundTag();
        p.saveWithoutId(tag);
        tag.putInt("TimeInOverworld", ticks);
        p.load(tag);
    }

    private static void recordState(ScenarioContext ctx, String caseName, Piglin p) {
        CompoundTag tag = new CompoundTag();
        p.saveWithoutId(tag);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("removed", p.isRemoved());
        out.addProperty("timeInOverworld", tag.getInt("TimeInOverworld"));
        ctx.recordReturn("AbstractPiglin.customServerAiStep", out);
    }

    private static final class TestPiglin extends Piglin {
        TestPiglin(Level level) {
            super(EntityType.PIGLIN, level);
        }

        void invokeCustomServerAiStep() {
            this.customServerAiStep();
        }
    }
}