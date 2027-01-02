package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.event.entity.living.MobSpawnEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Q1169: {@code net/minecraft/world/level/NaturalSpawner#m_46991_} (isValidPositionForMob).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/NaturalSpawner.java.patch#4.1}:
 * {@code return ForgeEventFactory.checkSpawnPosition(mob, level, MobSpawnType.NATURAL);}.
 */
public final class Q1169Scenario implements QuestionScenario {
    private static final BlockPos GROUND_POS = QuestionArena.ORIGIN.below();

    @Override
    public String questionId() {
        return "Q1169";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        level.setBlock(GROUND_POS, Blocks.GRASS_BLOCK.defaultBlockState(), 3);
        Pig pig = new Pig(EntityType.PIG, level);
        pig.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);

        final String[] currentCase = new String[]{""};
        final Event.Result[] forcedResult = new Event.Result[]{Event.Result.DEFAULT};
        final boolean[] eventFired = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((MobSpawnEvent.PositionCheck event) -> {
                if (event.getEntity() != pig) {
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

            runCase(level, pig, "deny_event", 10.0D, Event.Result.DENY, currentCase, forcedResult, eventFired, ctx);
            runCase(level, pig, "allow_event", 10.0D, Event.Result.ALLOW, currentCase, forcedResult, eventFired, ctx);
            runCase(level, pig, "default_event", 10.0D, Event.Result.DEFAULT, currentCase, forcedResult, eventFired, ctx);
            runCase(level, pig, "beyond_despawn", 20000.0D, Event.Result.ALLOW, currentCase, forcedResult, eventFired, ctx);
        } finally {
            pig.discard();
            level.setBlock(GROUND_POS, Blocks.STONE.defaultBlockState(), 3);
            QuestionArena.clearArena(level);
        }
    }

    private static void runCase(ServerLevel level, Pig pig, String caseName, double distSqr,
                                Event.Result result, String[] currentCase, Event.Result[] forcedResult,
                                boolean[] eventFired, ScenarioContext ctx) {
        currentCase[0] = caseName;
        forcedResult[0] = result;
        eventFired[0] = false;

        boolean valid = NaturalSpawner.isValidPositionForMob(level, pig, distSqr);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("eventFired", eventFired[0]);
        out.addProperty("valid", valid);
        ctx.recordReturn("NaturalSpawner.isValidPositionForMob", out);
    }
}
