package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Blaze;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.EntityMobGriefingEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Q0945: {@code net/minecraft/world/entity/projectile/Projectile#m_142265_} (mayInteract).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/projectile/Projectile.java.patch#1.1}:
 * uses {@code ForgeEventFactory.getMobGriefingEvent(level, owner)} instead of reading {@code RULE_MOBGRIEFING}.
 */
public final class Q0945Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0945";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        GameRules.BooleanValue mobGriefing = level.getGameRules().getRule(GameRules.RULE_MOBGRIEFING);
        boolean savedRule = mobGriefing.get();
        Blaze blaze = new Blaze(EntityType.BLAZE, level);
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0945Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        final String[] currentCase = new String[]{""};
        final Event.Result[] forcedResult = new Event.Result[]{Event.Result.DEFAULT};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((EntityMobGriefingEvent event) -> {
                if (event.getEntity() != blaze) {
                    return;
                }
                if (forcedResult[0] != Event.Result.DEFAULT) {
                    event.setResult(forcedResult[0]);
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("result", event.getResult().name());
                ctx.recordEvent("EntityMobGriefingEvent", data);
            });

            runCase(ctx, server, level, mobGriefing, currentCase, forcedResult,
                    "mob_rule_true_deny", blaze, true, Event.Result.DENY);
            runCase(ctx, server, level, mobGriefing, currentCase, forcedResult,
                    "mob_rule_false_allow", blaze, false, Event.Result.ALLOW);
            runCase(ctx, server, level, mobGriefing, currentCase, forcedResult,
                    "mob_rule_true_default", blaze, true, Event.Result.DEFAULT);
            runCase(ctx, server, level, mobGriefing, currentCase, forcedResult,
                    "null_owner", null, false, Event.Result.DENY);
            runCase(ctx, server, level, mobGriefing, currentCase, forcedResult,
                    "player_owner", player, false, Event.Result.DENY);
        } finally {
            mobGriefing.set(savedRule, server);
            blaze.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, MinecraftServer server, ServerLevel level,
                                GameRules.BooleanValue mobGriefing, String[] currentCase,
                                Event.Result[] forcedResult, String caseName, Entity owner,
                                boolean ruleValue, Event.Result override) {
        currentCase[0] = caseName;
        forcedResult[0] = override;
        mobGriefing.set(ruleValue, server);
        Arrow arrow = new Arrow(EntityType.ARROW, level);
        try {
            arrow.setOwner(owner);
            boolean mayInteract = arrow.mayInteract(level, QuestionArena.ORIGIN);
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("mayInteract", mayInteract);
            ctx.recordReturn("Projectile.mayInteract", out);
        } finally {
            arrow.discard();
        }
    }
}
