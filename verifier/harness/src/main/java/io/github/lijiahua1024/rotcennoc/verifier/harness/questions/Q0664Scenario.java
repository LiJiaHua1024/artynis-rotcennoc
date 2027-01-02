package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.SpawnUtil;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraftforge.event.entity.living.MobSpawnEvent;
import net.minecraftforge.eventbus.api.Event;

import java.util.Optional;

/**
 * Q0664: {@code net/minecraft/util/SpawnUtil#m_216403_} (trySpawnMob).
 *
 * <p>Covers {@code patches/net/minecraft/util/SpawnUtil.java.patch#1.1}:
 * {@code if (ForgeEventFactory.checkSpawnPosition(mob, level, spawnType))}.
 */
public final class Q0664Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0664";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        final String[] currentCase = new String[]{""};
        final Event.Result[] forcedResult = new Event.Result[]{Event.Result.DEFAULT};
        final boolean[] eventFired = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((MobSpawnEvent.PositionCheck event) -> {
                if (!(event.getEntity() instanceof Pig)) {
                    return;
                }
                eventFired[0] = true;
                event.setResult(forcedResult[0]);
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("spawnType", event.getSpawnType().name());
                ev.addProperty("result", event.getResult().name());
                ctx.recordEvent("MobSpawnEvent.PositionCheck", ev);
            });

            runCase(level, "deny", Event.Result.DENY, currentCase, forcedResult, eventFired, ctx);
            runCase(level, "allow", Event.Result.ALLOW, currentCase, forcedResult, eventFired, ctx);
            runCase(level, "default", Event.Result.DEFAULT, currentCase, forcedResult, eventFired, ctx);
        } finally {
            for (Pig p : level.getEntitiesOfClass(Pig.class, QuestionArena.ARENA_BOX)) {
                p.discard();
            }
            QuestionArena.clearArena(level);
        }
    }

    private static void runCase(ServerLevel level, String caseName, Event.Result result,
                                String[] currentCase, Event.Result[] forcedResult,
                                boolean[] eventFired, ScenarioContext ctx) {
        currentCase[0] = caseName;
        forcedResult[0] = result;
        eventFired[0] = false;

        Optional<Pig> spawned = SpawnUtil.trySpawnMob(
                EntityType.PIG, MobSpawnType.SPAWN_EGG, level, QuestionArena.ORIGIN,
                1, 1, 1, SpawnUtil.Strategy.ON_TOP_OF_COLLIDER);
        try {
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("eventFired", eventFired[0]);
            out.addProperty("spawned", spawned.isPresent());
            ctx.recordReturn("SpawnUtil.trySpawnMob", out);
        } finally {
            spawned.ifPresent(Pig::discard);
        }
    }
}
