package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.SnowGolem;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.event.entity.EntityMobGriefingEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Q0829: {@code net/minecraft/world/entity/animal/SnowGolem#m_8107_} (aiStep).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/animal/SnowGolem.java.patch#2.1}
 * ({@code ForgeEventFactory.getMobGriefingEvent}) and {@code #3.1} ({@code level.isEmptyBlock(pos)}).
 */
public final class Q0829Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0829";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        GameRules rules = level.getGameRules();
        boolean origMobGriefing = rules.getBoolean(GameRules.RULE_MOBGRIEFING);
        final SnowGolem[] golemHolder = new SnowGolem[]{null};
        final Event.Result[] griefResult = new Event.Result[]{Event.Result.DEFAULT};
        final String[] currentCase = new String[]{""};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((EntityMobGriefingEvent event) -> {
                if (golemHolder[0] == null || event.getEntity() != golemHolder[0]) {
                    return;
                }
                event.setResult(griefResult[0]);
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("result", event.getResult().name());
                ctx.recordEvent("EntityMobGriefingEvent", ev);
            });

            SnowGolem golem = EntityType.SNOW_GOLEM.create(level);
            if (golem == null) {
                throw new IllegalStateException("Failed to create SnowGolem");
            }
            golemHolder[0] = golem;
            golem.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
            golem.setNoAi(true);
            golem.setNoGravity(true);

            runCase(ctx, server, level, rules, golem, griefResult, currentCase,
                    "rule_false_allow", false, Event.Result.ALLOW);
            runCase(ctx, server, level, rules, golem, griefResult, currentCase,
                    "rule_true_deny", true, Event.Result.DENY);
            runCase(ctx, server, level, rules, golem, griefResult, currentCase,
                    "rule_true_default", true, Event.Result.DEFAULT);
        } finally {
            rules.getRule(GameRules.RULE_MOBGRIEFING).set(origMobGriefing, server);
            if (golemHolder[0] != null && !golemHolder[0].isRemoved()) {
                golemHolder[0].discard();
            }
            clearSnowArea(level);
        }
    }

    private static void runCase(ScenarioContext ctx, MinecraftServer server, ServerLevel level,
                                GameRules rules, SnowGolem golem,
                                Event.Result[] griefResult, String[] currentCase,
                                String caseName, boolean ruleVal, Event.Result result) {
        clearSnowArea(level);
        currentCase[0] = caseName;
        griefResult[0] = result;
        rules.getRule(GameRules.RULE_MOBGRIEFING).set(ruleVal, server);
        golem.aiStep();
        int snowCount = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                BlockPos p = QuestionArena.ORIGIN.offset(dx, 0, dz);
                if (level.getBlockState(p).is(Blocks.SNOW)) {
                    snowCount++;
                }
            }
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("snowCount", snowCount);
        ctx.recordReturn("SnowGolem.aiStep", out);
    }

    private static void clearSnowArea(ServerLevel level) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                BlockPos p = QuestionArena.ORIGIN.offset(dx, 0, dz);
                if (level.getBlockState(p).is(Blocks.SNOW)) {
                    level.setBlock(p, Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
    }
}
