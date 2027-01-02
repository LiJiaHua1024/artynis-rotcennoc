package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraftforge.event.entity.EntityMobGriefingEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Q0892: {@code net/minecraft/world/entity/monster/piglin/Piglin#m_7243_} (wantsToPickUp).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/monster/piglin/Piglin.java.patch#3.1}:
 * replacing {@code RULE_MOBGRIEFING} check with {@code ForgeEventFactory.getMobGriefingEvent}.
 */
public final class Q0892Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0892";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        GameRules rules = level.getGameRules();
        boolean origMobGriefing = rules.getBoolean(GameRules.RULE_MOBGRIEFING);
        Piglin piglin = EntityType.PIGLIN.create(level);
        if (piglin == null) {
            throw new IllegalStateException("Failed to create Piglin");
        }
        piglin.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        piglin.setCanPickUpLoot(true);
        final Event.Result[] griefResult = new Event.Result[]{Event.Result.DEFAULT};
        final String[] currentCase = new String[]{""};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((EntityMobGriefingEvent event) -> {
                if (event.getEntity() != piglin) {
                    return;
                }
                event.setResult(griefResult[0]);
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("result", event.getResult().name());
                ctx.recordEvent("EntityMobGriefingEvent", ev);
            });

            runCase(ctx, server, rules, piglin, griefResult, currentCase,
                    "rule_false_allow", false, Event.Result.ALLOW);
            runCase(ctx, server, rules, piglin, griefResult, currentCase,
                    "rule_true_deny", true, Event.Result.DENY);
            runCase(ctx, server, rules, piglin, griefResult, currentCase,
                    "rule_true_default", true, Event.Result.DEFAULT);
            runCase(ctx, server, rules, piglin, griefResult, currentCase,
                    "rule_false_default", false, Event.Result.DEFAULT);
        } finally {
            rules.getRule(GameRules.RULE_MOBGRIEFING).set(origMobGriefing, server);
            piglin.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, MinecraftServer server, GameRules rules,
                                Piglin piglin, Event.Result[] griefResult, String[] currentCase,
                                String caseName, boolean ruleVal, Event.Result result) {
        currentCase[0] = caseName;
        griefResult[0] = result;
        rules.getRule(GameRules.RULE_MOBGRIEFING).set(ruleVal, server);
        boolean wants = piglin.wantsToPickUp(new ItemStack(Items.GOLD_INGOT));
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("wants", wants);
        ctx.recordReturn("Piglin.wantsToPickUp", out);
    }
}
