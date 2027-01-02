package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.allay.Allay;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraftforge.event.entity.EntityMobGriefingEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Q0832: {@code net/minecraft/world/entity/animal/allay/Allay#m_7243_} (wantsToPickUp).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/animal/allay/Allay.java.patch#1.1}:
 * checking {@code ForgeEventFactory.getMobGriefingEvent(level, this)} instead of
 * {@code GameRules.RULE_MOBGRIEFING}.
 */
public final class Q0832Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0832";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        GameRules rules = level.getGameRules();
        boolean origMobGriefing = rules.getBoolean(GameRules.RULE_MOBGRIEFING);
        final Allay[] allayHolder = new Allay[]{null};
        final Event.Result[] griefResult = new Event.Result[]{Event.Result.DEFAULT};
        final String[] currentCase = new String[]{""};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((EntityMobGriefingEvent event) -> {
                if (allayHolder[0] == null || event.getEntity() != allayHolder[0]) {
                    return;
                }
                event.setResult(griefResult[0]);
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("result", event.getResult().name());
                ctx.recordEvent("EntityMobGriefingEvent", ev);
            });

            Allay allay = EntityType.ALLAY.create(level);
            if (allay == null) {
                throw new IllegalStateException("Failed to create Allay");
            }
            allayHolder[0] = allay;
            allay.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
            allay.setNoAi(true);
            allay.setNoGravity(true);
            allay.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.APPLE));

            runCase(ctx, server, rules, allay, griefResult, currentCase,
                    "rule_false_allow", false, Event.Result.ALLOW, new ItemStack(Items.APPLE));
            runCase(ctx, server, rules, allay, griefResult, currentCase,
                    "rule_true_deny", true, Event.Result.DENY, new ItemStack(Items.APPLE));
            runCase(ctx, server, rules, allay, griefResult, currentCase,
                    "rule_true_default", true, Event.Result.DEFAULT, new ItemStack(Items.APPLE));
            runCase(ctx, server, rules, allay, griefResult, currentCase,
                    "mismatch_item", true, Event.Result.DEFAULT, new ItemStack(Items.STICK));
            allay.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            runCase(ctx, server, rules, allay, griefResult, currentCase,
                    "empty_hand", true, Event.Result.DEFAULT, new ItemStack(Items.APPLE));
        } finally {
            rules.getRule(GameRules.RULE_MOBGRIEFING).set(origMobGriefing, server);
            if (allayHolder[0] != null && !allayHolder[0].isRemoved()) {
                allayHolder[0].discard();
            }
        }
    }

    private static void runCase(ScenarioContext ctx, MinecraftServer server, GameRules rules,
                                Allay allay, Event.Result[] griefResult, String[] currentCase,
                                String caseName, boolean ruleVal, Event.Result result, ItemStack stack) {
        currentCase[0] = caseName;
        griefResult[0] = result;
        rules.getRule(GameRules.RULE_MOBGRIEFING).set(ruleVal, server);
        boolean wants = allay.wantsToPickUp(stack);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("wants", wants);
        ctx.recordReturn("Allay.wantsToPickUp", out);
    }
}
